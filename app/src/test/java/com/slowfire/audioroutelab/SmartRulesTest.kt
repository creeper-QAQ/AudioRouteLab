package com.slowfire.audioroutelab
import org.junit.Test
import org.junit.Assert.*
class SmartRulesTest{
    @Test fun expectedPreflightIsWaitingNotFault(){
        assertEquals("call",SmartRules.waitCode("IllegalArgumentException: 未确认微信持有通信模式"))
        assertEquals("handset",SmartRules.waitCode("SCO 未明确停止；先切手机听筒"))
        assertEquals("handset",SmartRules.waitCode("未确认通信设备为手机听筒"))
        assertEquals("headset",SmartRules.waitCode("A2DP 设备不存在或不唯一，拒绝修改"))
        assertEquals("voice",SmartRules.waitCode("未确认微信活动语音独立于媒体、且位于听筒 voip_rx 输出"))
        assertEquals("conflict",SmartRules.waitCode("现有动态混音不为空或无法核对，拒绝覆盖"))
        assertNull(SmartRules.waitCode("NoSuchMethodException: registerAudioPolicy"))
        assertNull(SmartRules.waitCode("命令未完整成功：audio"))
    }
    @Test fun explicitOnAndNoPendingRecoveryAreMandatory(){
        assertTrue(SmartRules.canProbe(true,true,false,false,10000,10000))
        assertFalse(SmartRules.canProbe(false,true,false,false,10000,10000))
        assertFalse(SmartRules.canProbe(true,false,false,false,10000,10000))
        assertFalse(SmartRules.canProbe(true,true,true,false,10000,10000))
        assertFalse(SmartRules.canProbe(true,true,false,true,10000,10000))
        assertFalse(SmartRules.canProbe(true,true,false,false,9999,10000))
    }
    @Test fun automaticRearmOnlyAfterConfirmedEnvironmentRestore(){
        assertTrue(SmartRules.rearm(true,true,"environment",false))
        assertFalse(SmartRules.rearm(false,true,"environment",false))
        assertFalse(SmartRules.rearm(true,false,"environment",false))
        assertFalse(SmartRules.rearm(true,true,"fault",false))
        assertFalse(SmartRules.rearm(true,true,"off",false))
        assertFalse(SmartRules.rearm(true,true,"environment",true))
    }
    @Test fun probeFrequencyAndPause(){
        assertEquals(30_000L,SmartRules.retryMillis(false))
        assertEquals(10_000L,SmartRules.retryMillis(true))
        assertTrue(SmartRules.environmentalGuard("未确认微信持有通信模式"))
        assertTrue(SmartRules.environmentalGuard("A2DP 设备改变"))
        assertTrue(SmartRules.environmentalGuard("SCO 未明确停止；先切手机听筒"))
        assertFalse(SmartRules.environmentalGuard("动态混音未保持或存在竞争策略"))
        assertFalse(SmartRules.environmentalGuard("检测到媒体未走 A2DP"))
    }
}
