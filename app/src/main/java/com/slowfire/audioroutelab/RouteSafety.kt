package com.slowfire.audioroutelab

/** Pure, strict parser for observed ColorOS/AOSP log format. Unknown or ambiguous -> no change. */
data class RouteTarget(val strategy:Int,val address:String)
data class DevicePreference(val role:Int,val type:Int,val address:String)
enum class RestoreDecision { ALREADY_EMPTY, REMOVE_OURS, CONFLICT }
object RouteSafety {
    private val strategyHead=Regex("(?m)^[ \\t]*-STRATEGY_MEDIA \\(id: ([0-9]+)\\)[ \\t]*$")
    private val nextStrategy=Regex("(?m)^[ \\t]*-STRATEGY_[A-Z0-9_]+ \\(id: [0-9]+\\)")
    private val addr=Regex("(?i)AUDIO_DEVICE_OUT_BLUETOOTH_A2DP,\\s*@:((?:[0-9A-F]{2}:){5}[0-9A-F]{2})\\b")
    private val mac=Regex("(?i)(?:[0-9A-F]{2}:){5}[0-9A-F]{2}")
    private fun mediaBlock(policy:String):Pair<Int,String>{
        val m=strategyHead.findAll(policy).toList().singleOrNull()?:throw IllegalArgumentException("未唯一识别 MEDIA 策略")
        val id=m.groupValues[1].toIntOrNull()?:throw IllegalArgumentException("MEDIA ID 无效")
        val end=nextStrategy.find(policy,m.range.last+1)?.range?.first?:policy.length
        val block=policy.substring(m.range.last+1,end)
        require(Regex("\\bUsage: AUDIO_USAGE_MEDIA\\b").containsMatchIn(block)){"未识别 MEDIA Usage"}
        require(!Regex("\\bUsage: AUDIO_USAGE_VOICE_COMMUNICATION\\b").containsMatchIn(block)){"MEDIA 策略包含通话，拒绝修改"}
        return id to block
    }
    fun mediaStrategy(policy:String)=mediaBlock(policy).first
    fun selectedMedia(policy:String):String{
        val block=runCatching{mediaBlock(policy).second}.getOrNull()?:return "未知"
        val selected=Regex("(?m)^[ \\t]*Selected Device[s]?:[ \\t]*([^\\r\\n]+)").findAll(block).toList().singleOrNull()?.groupValues?.get(1)?:return "未知"
        val types=Regex("AUDIO_DEVICE_OUT_[A-Z0-9_]+").findAll(selected).map{it.value}.distinct().toList()
        return when(types.singleOrNull()){
            "AUDIO_DEVICE_OUT_BLUETOOTH_A2DP"->"蓝牙 A2DP"
            "AUDIO_DEVICE_OUT_EARPIECE"->"手机听筒"
            "AUDIO_DEVICE_OUT_SPEAKER"->"手机扬声器"
            "AUDIO_DEVICE_OUT_BLUETOOTH_SCO_HEADSET"->"蓝牙 SCO/HFP"
            else->"未知/多设备"
        }
    }
    fun preflight(audio:String,policy:String):RouteTarget{
        val parsed=Diagnosis.parse(audio)
        require(parsed["通信模式申请者"]=="微信"){"未确认微信持有通信模式"}
        require(parsed["SCO 活动"]=="不活动"){"SCO 未明确停止；先切手机听筒"}
        val actual=Regex("(?m)^[ \\t]*- Actual mode[ \\t]*=[ \\t]*(MODE_[A-Z_]+)").findAll(audio).map{it.groupValues[1]}.distinct().toList()
        require(actual.isEmpty()||actual==listOf("MODE_IN_COMMUNICATION")){"当前不是微信通信模式"}
        val comm=Regex("(?m)^[ \\t]*Active communication device:[^\\r\\n]*?\\btype:([A-Za-z0-9_]+)\\b").findAll(audio).map{it.groupValues[1]}.distinct().toList()
        require(comm==listOf("earpiece")){"未确认通信设备为手机听筒"}
        val id=mediaStrategy(policy)
        val avail=Regex("(?ms)^[ \\t]*Available output devices \\([0-9]+\\):[ \\t]*\\r?\\n(.*?)(?=^[ \\t]*Available input devices \\(|\\z)").findAll(policy).toList().singleOrNull()?.groupValues?.get(1)
            ?:throw IllegalArgumentException("未识别输出设备清单")
        val devices=addr.findAll(avail).map{it.groupValues[1].uppercase()}.distinct().toList()
        require(devices.size==1){"A2DP 设备不存在或不唯一，拒绝修改"}
        require(mac.matches(devices[0])){"蓝牙地址格式不支持"}
        return RouteTarget(id,devices[0])
    }
    fun canApply(current:List<DevicePreference>)=current.isEmpty()
    fun validTarget(t:RouteTarget)=t.strategy>=0 && mac.matches(t.address)
    fun restoreDecision(t:RouteTarget,current:List<DevicePreference>):RestoreDecision{
        if(current.isEmpty())return RestoreDecision.ALREADY_EMPTY
        val one=current.singleOrNull()
        return if(one!=null&&one.role==2&&one.type==8&&one.address.equals(t.address,true)) RestoreDecision.REMOVE_OURS else RestoreDecision.CONFLICT
    }
    /** Active MEDIA tracks on output thread; route proof separate from preference. */
    fun observedMedia(flinger:String):String {
        val blocks=Regex("(?ms)^Output thread [^\\r\\n]*\\r?\\n(.*?)(?=^(?:Output|Input) thread |\\z)").findAll(flinger)
        val found=mutableSetOf<String>()
        for(m in blocks){
            val b=m.groupValues[1]
            if(!Regex("(?m)^[ \\t]*Standby:[ \\t]*no[ \\t]*$").containsMatchIn(b))continue
            // AOSP rows: track ID, active, pid/uid, session, port, state, flags, format, channel mask, rate, stream, usage, content
            val track=Regex("(?m)^[ \\t]*(?:[A-Z][ \\t]+)?[0-9]+[ \\t]+yes[ \\t]+[0-9]+/[ \\t]*[0-9]+[ \\t]+[0-9]+[ \\t]+[0-9]+[ \\t]+[A-Z][ \\t]+0x[0-9a-fA-F]+[ \\t]+[0-9a-fA-F]+[ \\t]+[0-9a-fA-F]+[ \\t]+[0-9]+[ \\t]+3[ \\t]+1[ \\t]+[0-9]+\\b")
            if(!track.containsMatchIn(b))continue
            val dev=Regex("(?m)^[ \\t]*Output devices:[^\\r\\n]*?\\((AUDIO_DEVICE_OUT_[A-Z0-9_]+)\\)").findAll(b).map{it.groupValues[1]}.distinct().toList().singleOrNull()
            found+=when(dev){"AUDIO_DEVICE_OUT_BLUETOOTH_A2DP"->"蓝牙 A2DP";"AUDIO_DEVICE_OUT_EARPIECE"->"手机听筒";"AUDIO_DEVICE_OUT_SPEAKER"->"手机扬声器";"AUDIO_DEVICE_OUT_BLUETOOTH_SCO_HEADSET"->"蓝牙 SCO/HFP";else->"未知"}
        }
        return if(found.size==1)found.first() else if(found.size>1)"多路/无法唯一判断" else "未知"
    }
}
