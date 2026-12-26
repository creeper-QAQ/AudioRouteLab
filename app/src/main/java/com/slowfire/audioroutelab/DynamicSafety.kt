package com.slowfire.audioroutelab

/** Strictly distinguish live registrations from the historical event log. */
object DynamicSafety {
    private val configHead=Regex("(?m)^android\\.media\\.audiopolicy\\.AudioPolicyConfig:[ \\t]*$")
    private val mixHead=Regex("(?m)^([0-9]+) AudioMix, reg:([^\\r\\n]+)[ \\t]*$")
    private fun registry(audio:String):List<Pair<String,Pair<Int,String>>>? {
        val b=Regex("(?ms)^Audio policies:[ \\t]*\\r?\\n(.*?)(?=^Events log: dynamic policy events)").findAll(audio).toList().singleOrNull()?.groupValues?.get(1)?:return null
        val heads=configHead.findAll(b).toList()
        if(heads.isEmpty())return if(b.isBlank()) emptyList() else null
        if(b.substring(0,heads.first().range.first).isNotBlank())return null
        val out=mutableListOf<Pair<String,Pair<Int,String>>>()
        for((i,h) in heads.withIndex()){
            val body=b.substring(h.range.last+1,heads.getOrNull(i+1)?.range?.first?:b.length)
            val m=mixHead.findAll(body).toList().singleOrNull()?:return null
            val n=m.groupValues[1].toIntOrNull()?:return null
            out+=m.groupValues[2].trim() to (n to body)
        }
        if(out.map{it.first}.distinct().size!=out.size)return null
        return out
    }
    fun nativeMixBlock(policy:String):String?=Regex("(?ms)^[ \\t]*Audio Policy Mix:[ \\t]*\\r?\\n(.*?)(?=^[ \\t]*Audio sources \\([0-9]+\\):)").findAll(policy).toList().singleOrNull()?.groupValues?.get(1)
    fun noMixes(audio:String,policy:String):Boolean {
        val reg=registry(audio)?:return false
        return reg.all{it.second.first==0}&&nativeMixBlock(policy)?.isBlank()==true
    }
    fun ownRegistered(audio:String,id:String,uid:Int):Boolean{
        val reg=registry(audio)?:return false
        val own=reg.singleOrNull{it.first==id}?:return false
        if(own.second.first!=1 || reg.any{it.first!=id&&it.second.first!=0})return false
        val lines=own.second.second.lines().map{it.trim()}
        return lines.filter{it.startsWith("* route flags=")}==listOf("* route flags=0x1") &&
            lines.filter{it.startsWith("match usage ")}==listOf("match usage USAGE_MEDIA") &&
            lines.filter{it.startsWith("exclude UID ")}==listOf("exclude UID $uid") &&
            lines.none{it.startsWith("allow voice communication capture=true")||it.startsWith("ignore playback capture opt out=true")||it.startsWith("match capture preset")||it.startsWith("exclude capture preset")}
    }
    fun wechatUid(audio:String):Int?{
        val block=Regex("(?ms)^[ \\t]*- Mode owner:[ \\t]*\\r?\\n(.*?)(?=^[ \\t]*- Mode owner stack:)").findAll(audio).toList().singleOrNull()?.groupValues?.get(1)?:return null
        if(!Regex("(?m)^[ \\t]*- Actual mode = MODE_IN_COMMUNICATION[ \\t]*$").containsMatchIn(audio)||
            !Regex("(?m)^[ \\t]*- Package: com\\.tencent\\.mm[ \\t]*$").containsMatchIn(block))return null
        return Regex("(?m)^[ \\t]*- Uid: ([0-9]+)[ \\t]*$").findAll(block).toList().singleOrNull()?.groupValues?.get(1)?.toIntOrNull()?.takeIf{it%100000 in 10000..19999}
    }
    private data class Active(val profile:String,val device:String,val uid:Int,val usage:String)
    private fun activeTracks(policy:String):List<Active>?{
        val outBlock=Regex("(?ms)^[ \\t]*Outputs \\(([0-9]+)\\):[ \\t]*\\r?\\n(.*?)(?=^[ \\t]*(?:Inputs|Audio Patches) \\([0-9]+\\):)").findAll(policy).toList().singleOrNull()?:return null
        val b=outBlock.groupValues[2]
        val h=Regex("(?m)^[ \\t]*[0-9]+\\. Port ID: [0-9]+; I/O handle: [0-9]+; IOProfile name:([^;]+);").findAll(b).toList()
        if(h.size!=outBlock.groupValues[1].toIntOrNull())return null
        val result=mutableListOf<Active>()
        for((i,m) in h.withIndex()){
            val body=b.substring(m.range.last+1,h.getOrNull(i+1)?.range?.first?:b.length)
            val dev=Regex("(?m)^[ \\t]*Devices:[ \\t]*([^\\r\\n]+)").find(body)?.groupValues?.get(1).orEmpty()
            val device=Regex("AUDIO_DEVICE_OUT_[A-Z0-9_]+").findAll(dev).map{it.value}.distinct().toList().singleOrNull()?: "unknown"
            val activeHead=Regex("(?m)^[ \\t]*- AudioTrack active \\(stream\\) clients \\(([0-9]+)\\):").findAll(body).toList()
            if(activeHead.isEmpty())continue
            if(activeHead.size!=1)return null
            val ah=activeHead.single()
            val section=body.substring(ah.range.last+1)
            val tracks=Regex("(?m)^[ \\t]*id [0-9]+:[^\\r\\n]*?\\buid ([0-9]+); State: Active[ \\t]*$").findAll(section).toList()
            if(tracks.size!=ah.groupValues[1].toIntOrNull())return null
            for((j,t) in tracks.withIndex()){
                val details=section.substring(t.range.last+1,tracks.getOrNull(j+1)?.range?.first?:section.length)
                val usage=Regex("\\bUsage: (AUDIO_USAGE_[A-Z0-9_]+)\\b").find(details)?.groupValues?.get(1)?:return null
                val uid=t.groupValues[1].toIntOrNull()?:return null
                result+=Active(m.groupValues[1].trim(),device,uid,usage)
            }
        }
        return result
    }
    fun separateVoice(policy:String,uid:Int):Boolean{
        val active=activeTracks(policy)?:return false
        val voice=active.filter{it.usage=="AUDIO_USAGE_VOICE_COMMUNICATION"}
        return voice.any{it.uid==uid}&&voice.all{it.profile=="voip_rx"&&it.device=="AUDIO_DEVICE_OUT_EARPIECE"}&&active.none{it.usage=="AUDIO_USAGE_MEDIA"&&it.profile=="voip_rx"}
    }
    fun activeUsageRoute(policy:String,usage:String):String{
        val routes=activeTracks(policy)?.filter{it.usage==usage}?.map{it.device}?.distinct()?:return "未知"
        return when(routes.singleOrNull()){
            "AUDIO_DEVICE_OUT_BLUETOOTH_A2DP"->"蓝牙 A2DP"
            "AUDIO_DEVICE_OUT_EARPIECE"->"手机听筒"
            "AUDIO_DEVICE_OUT_SPEAKER"->"手机扬声器"
            "AUDIO_DEVICE_OUT_BLUETOOTH_SCO_HEADSET"->"蓝牙 SCO/HFP"
            else->if(routes.size>1)"多路/无法唯一判断" else "未知"
        }
    }
}
