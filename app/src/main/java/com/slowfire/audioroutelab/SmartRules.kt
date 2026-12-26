package com.slowfire.audioroutelab

/** Expected environmental conditions are waiting states, never permission to bypass preflight. */
object SmartRules{
    fun waitCode(message:String):String?=when{
        message.contains("未确认微信持有通信模式")||message.contains("当前不是微信通信模式")||
            message.contains("微信通话已结束或模式申请者改变")->"call"
        message.contains("SCO 未明确停止")||message.contains("未确认通信设备为手机听筒")->"handset"
        message.contains("A2DP 设备不存在或不唯一")||message.contains("A2DP 设备改变")->"headset"
        message.contains("未确认微信活动语音独立")->"voice"
        message.contains("现有动态混音不为空或无法核对")||message.contains("MEDIA 仍有首选设备")||
            message.contains("MEDIA 首选已被其他设置改变")->"conflict"
        message.contains("微信或输出设备已变化")->"call"
        else->null
    }
    fun waitLabel(code:String)=when(code){
        "call"->"等待微信语音通话，普通播放不干预"
        "handset"->"等待微信切换到手机听筒"
        "headset"->"等待唯一可用蓝牙 A2DP 耳机"
        "voice"->"等待微信独立语音输出准备"
        "conflict"->"检测到其他音频路由设置，等待恢复，未覆盖"
        else->"等待分流条件"
    }
    fun environmentalGuard(message:String)=waitCode(message) in setOf("call","handset","headset","voice")
    fun retryMillis(callLikely:Boolean)=if(callLikely)10_000L else 30_000L
    fun canProbe(on:Boolean,foreground:Boolean,pending:Boolean,paused:Boolean,now:Long,next:Long)=
        on&&foreground&&!pending&&!paused&&now>=next
    fun rearm(on:Boolean,cleanupConfirmed:Boolean,stopKind:String,paused:Boolean)=
        on&&cleanupConfirmed&&stopKind=="environment"&&!paused
}
