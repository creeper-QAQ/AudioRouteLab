package com.slowfire.audioroutelab

/** The switch has NO elapsed-session deadline. Heartbeat is only a safety guard. */
object LongRuntimeRules{
    const val heartbeatTimeoutMs=35_000L
    fun canRegister(userOn:Boolean,foreground:Boolean,pending:Boolean)=userOn&&foreground&&!pending
    fun heartbeatStop(now:Long,lastHeartbeat:Long):String?=
        if(now<lastHeartbeat||now-lastHeartbeat>=heartbeatTimeoutMs)"后台心跳超时" else null
    fun acceptHeartbeat(now:Long,lastHeartbeat:Long)=heartbeatStop(now,lastHeartbeat)==null
    fun routeStop(media:String,voice:String):String?{
        if(voice!="未知"&&voice!="手机听筒")return "通话输出发生变化"
        if(media!="未知"&&media!="蓝牙 A2DP")return "检测到媒体未走 A2DP"
        return null
    }
}
