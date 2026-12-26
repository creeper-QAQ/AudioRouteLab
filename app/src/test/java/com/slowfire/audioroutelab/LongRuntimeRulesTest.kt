package com.slowfire.audioroutelab
import org.junit.Test
import org.junit.Assert.*
class LongRuntimeRulesTest{
    @Test fun healthyHeartbeatAfterManyHoursHasNoTimeLimit(){
        val day=86_400_000L
        assertNull(LongRuntimeRules.heartbeatStop(day,day-1000))
        assertNull(LongRuntimeRules.heartbeatStop(7*day,7*day-5000))
        assertTrue(LongRuntimeRules.acceptHeartbeat(day,day-1000))
    }
    @Test fun staleOrInvalidHeartbeatStops(){
        assertEquals("后台心跳超时",LongRuntimeRules.heartbeatStop(35000,0))
        assertEquals("后台心跳超时",LongRuntimeRules.heartbeatStop(1000,1001))
        assertFalse(LongRuntimeRules.acceptHeartbeat(36000,0))
        assertTrue(LongRuntimeRules.acceptHeartbeat(34000,0))
    }
    @Test fun checkOnlyKnownWrongRoutes(){
        assertNull(LongRuntimeRules.routeStop("未知","未知"))
        assertNull(LongRuntimeRules.routeStop("蓝牙 A2DP","手机听筒"))
        assertEquals("通话输出发生变化",LongRuntimeRules.routeStop("蓝牙 A2DP","蓝牙 SCO/HFP"))
        assertEquals("检测到媒体未走 A2DP",LongRuntimeRules.routeStop("手机扬声器","手机听筒"))
    }
    @Test fun switchNeedsExplicitOnForegroundAndNoPendingRecovery(){
        assertTrue(LongRuntimeRules.canRegister(true,true,false))
        assertFalse(LongRuntimeRules.canRegister(false,true,false))
        assertFalse(LongRuntimeRules.canRegister(true,false,false))
        assertFalse(LongRuntimeRules.canRegister(true,true,true))
    }
}
