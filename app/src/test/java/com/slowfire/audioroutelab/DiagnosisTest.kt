package com.slowfire.audioroutelab
import org.junit.Assert.*
import org.junit.Test
class DiagnosisTest {
    @Test fun whitelistRejectsInvalid() { assertNull(Commands.args(-1)); assertNull(Commands.args(8)); assertEquals(listOf("/system/bin/id"), Commands.args(0)) }
    @Test fun connectedNotActive() { val p=Diagnosis.parse("A2DP connected\nHeadset profile connected"); assertEquals("未知",p["SCO 活动"]); assertEquals("未知",p["A2DP 传输"]) }
    @Test fun explicitScoStates() { assertEquals("活动（内部）",Diagnosis.parse("mScoAudioState: SCO_STATE_ACTIVE_INTERNAL")["SCO 活动"]); assertEquals("不活动",Diagnosis.parse("mScoAudioState: SCO_STATE_INACTIVE")["SCO 活动"]) }
    @Test fun conflictedStatesUnknown() { assertEquals("未知",Diagnosis.parse("mScoAudioState: SCO_STATE_ACTIVE_INTERNAL\nmScoAudioState: SCO_STATE_INACTIVE")["SCO 活动"]) }
    @Test fun mediaRouteNeverInferredFromConnectivity() { assertEquals("未知",Diagnosis.parse("Available output devices: AUDIO_DEVICE_OUT_BLUETOOTH_A2DP")["媒体实际路由"]) }
    @Test fun explicitOwnerOnly() { assertEquals("微信",Diagnosis.parse("Mode owner: package=com.tencent.mm pid=234")["通信模式申请者"]); assertEquals("未知",Diagnosis.parse("com.tencent.mm has focus")["通信模式申请者"]) }
    @Test fun noPersonalStringsInDefaultExport() { val out=Diagnosis.safeExcerpt("mScoAudioState: SCO_STATE_ACTIVE_EXTERNAL\nMAC=AA:BB:CC:DD:EE:FF\nmode owner package=com.secret.app\nsecret@example.org"); assertFalse(out.contains("AA:BB")); assertFalse(out.contains("secret")); assertTrue(out.contains("SCO_STATE_ACTIVE_EXTERNAL")) }
    @Test fun unknownDoesNotBecomeNormal() { assertEquals("未知",Diagnosis.parse("")["通信模式申请者"]) }

    @Test fun aospModeOwnerBlockDoesNotReadStack(){
        val source="- Mode owner: \n  - Mode: MODE_IN_COMMUNICATION\n  - Pid: 123\n  - Uid: 10234\n  - Package: com.tencent.mm\n- Mode owner stack: \n  Requester # 1:\n  - Package: com.secret.app"
        assertEquals("微信",Diagnosis.parse(source)["通信模式申请者"])
    }
    @Test fun explicitActiveA2dpBlock(){
        val source="=== A2dpStateMachine for AA:BB:CC:DD:EE:FF (Active) ===\n  mConnectionState: CONNECTED\n  mIsPlaying: true\n  mCodecConfig: {codecName:AAC,mSampleRate:0x2(48000),mChannelMode:0x2(STEREO)}\n  mCodecsSelectableCapabilities:\n  {codecName:SBC,mSampleRate:0x1(44100)}"
        val p=Diagnosis.parse(source);assertEquals("日志报告播放",p["A2DP 传输"]);assertEquals("AAC（A2DP 当前配置）",p["蓝牙链路编码"]);assertEquals("48000 Hz（A2DP 当前配置）",p["蓝牙链路采样率"])
    }
    @Test fun selectedA2dpNotNecessarilyPlaying(){
        val source="=== A2dpStateMachine for AA:BB:CC:DD:EE:FF (Active) ===\n  mConnectionState: CONNECTED\n  mCodecConfig: {codecName:AAC}"
        assertEquals("未知",Diagnosis.parse(source)["A2DP 传输"])
    }
}
