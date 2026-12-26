package com.slowfire.audioroutelab

object Commands {
    private val values = listOf(
        listOf("/system/bin/id"),
        listOf("/system/bin/cmd","audio","help"),
        listOf("/system/bin/cmd","bluetooth_manager","help"),
        listOf("/system/bin/dumpsys","-t","8","package","com.android.shell"),
        listOf("/system/bin/dumpsys","-t","8","audio"),
        listOf("/system/bin/dumpsys","-t","8","media.audio_policy"),
        listOf("/system/bin/dumpsys","-t","8","media.audio_flinger"),
        listOf("/system/bin/dumpsys","-t","8","bluetooth_manager")
    )
    val size get()=values.size
    fun args(index:Int):List<String>?=values.getOrNull(index)?.toList()
    fun label(index:Int):String=values.getOrNull(index)?.joinToString(" ") ?: "invalid"
    fun fileName(i:Int)=listOf("id","audio_help","bluetooth_help","shell_package","audio","audio_policy","audio_flinger","bluetooth_manager").getOrElse(i){"unknown"}
}
object Diagnosis {
    const val UNKNOWN="未知"
    private val sco=Regex("(?im)^\\s*mScoAudioState\\s*[:=]\\s*(SCO_STATE_[A-Z_]+)\\b")
    private val inlineOwner=Regex("(?im)^\\s*(?:audio\\s+)?(?:mode owner|mModeOwner)[ \\t]*[:=][ \\t]*([^\\r\\n]+)$")
    private val modeBlock=Regex("(?ims)^\\s*- Mode owner:[ \\t]*\\r?\\n(.*?)(?=^[ \\t]*- Mode owner stack:|\\z)")
    private val playing=Regex("(?im)^\\s*(?:A2DP|A2dpStateMachine)[^\\r\\n]{0,100}?\\b(?:isPlaying|playing)\\s*[:=]\\s*(true|false)\\b")
    private val a2dpBlock=Regex("(?ims)^\\s*=== A2dpStateMachine for [^\\r\\n]+? \\(Active\\) ===[ \\t]*\\r?\\n(.*?)(?=^\\s*===|\\z)")
    private val pl=Regex("(?im)^[ \\t]*mIsPlaying:[ \\t]*(true|false)\\b")
    private val config=Regex("(?im)^[ \\t]*mCodecConfig:[ \\t]*([^\\r\\n]+)")
    private val codec=Regex("(?i)\\b(?:m?codecName|codec_name)\\s*[:=]\\s*(SBC|AAC|aptX HD|aptX Adaptive|aptX|LDAC|LC3|LHDC|Opus)\\b")
    private val rate=Regex("(?i)\\bm?SampleRate\\s*[:=]\\s*(?:0x[0-9a-f]+\\s*\\()?([0-9]{4,6})\\b")
    private val chan=Regex("(?i)\\bm?ChannelMode\\s*[:=]\\s*(?:0x[0-9a-f]+\\s*\\()?\\s*(MONO|STEREO)\\b")
    private val outThread=Regex("(?ims)^Output thread [^\\r\\n]*?type [0-9]+ \\(([A-Z_]+)\\):\\s*(.*?)(?=^\\s*(?:Output|Input) thread |\\z)")
    private fun unique(regex:Regex,src:String,group:Int=1)=regex.findAll(src).map{it.groupValues[group]}.distinct().toList().singleOrNull()
    fun parse(raw:String):Map<String,String>{
        val explicitSco=when(unique(sco,raw)){
            "SCO_STATE_ACTIVE_INTERNAL"->"活动（内部）"
            "SCO_STATE_ACTIVE_EXTERNAL"->"活动（外部）"
            "SCO_STATE_INACTIVE"->"不活动"
            "SCO_STATE_ACTIVATE_REQ"->"请求建立中"
            "SCO_STATE_DEACTIVATING"->"断开中"
            else->UNKNOWN
        }
        val ownerBlocks=modeBlock.findAll(raw).map{it.groupValues[1]}.toList()
        val blockOwner=ownerBlocks.singleOrNull()
        val packageName=blockOwner?.let{unique(Regex("(?im)^[ \\t]*- Package:[ \\t]*([A-Za-z0-9_.$:]+)"),it)}
        val inline=unique(inlineOwner,raw)
        val own=when {
            packageName=="com.tencent.mm"||packageName?.startsWith("com.tencent.mm:")==true->"微信"
            packageName!=null->"其他（已隐藏包名）"
            blockOwner?.trim()?.equals("None",true)==true->"无"
            inline!=null && Regex("(?<![\\w.])com\\.tencent\\.mm(?=\\b|:)").containsMatchIn(inline)->"微信"
            inline?.trim()?.lowercase() in listOf("none","null","no owner")->"无"
            inline!=null->"其他或未识别（原始日志中核对）"
            else->UNKNOWN
        }
        val ownerId=if(own=="微信"&&blockOwner!=null){
            val pid=unique(Regex("(?im)^[ \\t]*- Pid:[ \\t]*([0-9]+)"),blockOwner)
            val uid=unique(Regex("(?im)^[ \\t]*- Uid:[ \\t]*([0-9]+)"),blockOwner)
            if(pid!=null&&uid!=null)"PID $pid / UID $uid" else UNKNOWN
        }else UNKNOWN
        val activeBlocks=a2dpBlock.findAll(raw).map{it.groupValues[1]}.toList()
        val activeBlock=activeBlocks.singleOrNull()
        val activePlaying=activeBlock?.let{unique(pl,it)}?.lowercase() ?: unique(playing,raw)?.lowercase()
        val cfg=activeBlock?.let{unique(config,it)}
        val codecValue=cfg?.let{unique(codec,it)}
        val rateValue=cfg?.let{unique(rate,it)}?.toIntOrNull()?.takeIf{it in 8000..384000}
        val channelValue=cfg?.let{unique(chan,it)}
        val mixers=outThread.findAll(raw).mapNotNull{
            val type=it.groupValues[1];val block=it.groupValues[2]
            if(type!="MIXER" || unique(Regex("(?im)^[ \\t]*Standby:[ \\t]*(yes|no)"),block)!="no")return@mapNotNull null
            val r=unique(Regex("(?im)^[ \\t]*Sample rate:[ \\t]*([0-9]+)[ \\t]*Hz"),block)?.toIntOrNull()?.takeIf{v->v in 8000..384000}?:return@mapNotNull null
            val channels=unique(Regex("(?im)^[ \\t]*Channel count:[ \\t]*([0-9]+)"),block)?.toIntOrNull()?.takeIf{v->v in 1..64}
            "$r Hz"+(channels?.let{c->" / $c 声道"}?:"")
        }.distinct().take(8).toList()
        return linkedMapOf("通信模式申请者" to own,"申请者 PID/UID（微信）" to ownerId,"SCO 活动" to explicitSco,
            "A2DP 传输" to when(activePlaying){"true"->"日志报告播放";"false"->"日志报告未播放";else->UNKNOWN},
            "A2DP 选中设备" to if(activeBlock!=null)"日志报告已选中（不等于实际传输）" else UNKNOWN,
            "LE Audio 传输" to UNKNOWN,"媒体实际路由" to UNKNOWN,
            "蓝牙链路编码" to (codecValue?.let{"$it（A2DP 当前配置）"}?:UNKNOWN),
            "蓝牙链路声道" to (channelValue?.let{"$it（A2DP 当前配置）"}?:UNKNOWN),
            "混音器采样率" to (if(mixers.isNotEmpty())mixers.joinToString("；")+"（非待机 MIXER 线程，不代表指定媒体）" else UNKNOWN),
            "媒体流采样率" to UNKNOWN,"蓝牙链路采样率" to (rateValue?.let{"$it Hz（A2DP 当前配置）"}?:UNKNOWN),"焦点变化" to UNKNOWN)
    }
    // Default export only allows structured tokens; never include arbitrary shell lines.
    fun safeExcerpt(raw:String):String {
        val tokens=sco.findAll(raw).map{"mScoAudioState: "+it.groupValues[1]}.distinct().toList()
        val p=playing.findAll(raw).map{"A2DP playing="+it.groupValues[1].lowercase()}.distinct().toList()
        return (tokens+p).joinToString("\n")
    }
}
