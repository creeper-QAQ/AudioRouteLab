package com.slowfire.audioroutelab
import org.junit.Assert.*
import org.junit.Test
class RouteSafetyTest {
    private val audio="""- Mode owner:
      - Mode: MODE_IN_COMMUNICATION
      - Pid: 123
      - Uid: 10001
      - Package: com.tencent.mm
    - Mode owner stack:
    mScoAudioState: SCO_STATE_INACTIVE
  Active communication device: AudioDeviceAttributes: role:output type:earpiece addr:null"""
    private val policy=""" Available output devices (2):
  1. Port ID: 2; "Earpiece"; {AUDIO_DEVICE_OUT_EARPIECE, @:}
  2. Port ID: 12; "BT A2DP Out"; {AUDIO_DEVICE_OUT_BLUETOOTH_A2DP, @:00:11:22:33:44:55}
 Available input devices (1):
  1. Port ID: 18; "Mic"; {AUDIO_DEVICE_IN_BUILTIN_MIC, @:}
    -STRATEGY_PHONE (id: 0)
       Attributes: { Usage: AUDIO_USAGE_VOICE_COMMUNICATION }
    -STRATEGY_MEDIA (id: 5)
      Selected Device: {AUDIO_DEVICE_OUT_EARPIECE, @:}
       Attributes: { Usage: AUDIO_USAGE_MEDIA }
    -STRATEGY_OTHER (id: 9)
"""
    @Test fun observedFormatAccepted(){val p=RouteSafety.preflight(audio,policy);assertEquals(5,p.strategy);assertEquals("00:11:22:33:44:55",p.address)}
    @Test fun scoActiveRejected(){assertThrows(IllegalArgumentException::class.java){RouteSafety.preflight(audio.replace("SCO_STATE_INACTIVE","SCO_STATE_ACTIVE_INTERNAL"),policy)}}
    @Test fun wrongRouteRejected(){assertThrows(IllegalArgumentException::class.java){RouteSafety.preflight(audio.replace("type:earpiece","type:speaker"),policy)}}
    @Test fun noWechatRejected(){assertThrows(IllegalArgumentException::class.java){RouteSafety.preflight(audio.replace("com.tencent.mm","com.example.other"),policy)}}
    @Test fun ambiguousDeviceRejected(){assertThrows(IllegalArgumentException::class.java){RouteSafety.preflight(audio,policy.replace(" Available input devices", "  3. Port ID: 13; {AUDIO_DEVICE_OUT_BLUETOOTH_A2DP, @:AA:BB:CC:DD:EE:FF}\n Available input devices"))}}
    @Test fun wrongStrategyRejected(){assertThrows(IllegalArgumentException::class.java){RouteSafety.preflight(audio,policy.replace("AUDIO_USAGE_MEDIA","AUDIO_USAGE_UNKNOWN"))}}
    @Test fun rollbackDispositions(){
        val target=RouteTarget(5,"00:11:22:33:44:55")
        assertEquals(RestoreDecision.ALREADY_EMPTY,RouteSafety.restoreDecision(target,emptyList()))
        assertEquals(RestoreDecision.REMOVE_OURS,RouteSafety.restoreDecision(target,listOf(DevicePreference(2,8,target.address))))
        assertEquals(RestoreDecision.CONFLICT,RouteSafety.restoreDecision(target,listOf(DevicePreference(2,8,"AA:BB:CC:DD:EE:FF"))))
        assertEquals(RestoreDecision.CONFLICT,RouteSafety.restoreDecision(target,listOf(DevicePreference(2,8,target.address),DevicePreference(2,2,""))))
    }
    @Test fun rejectsUnexpectedAudioRole(){assertEquals(RestoreDecision.CONFLICT,RouteSafety.restoreDecision(RouteTarget(5,"00:11:22:33:44:55"),listOf(DevicePreference(1,8,"00:11:22:33:44:55"))))}
    @Test fun selectedDeviceNotProofOfTransport(){assertEquals("手机听筒",RouteSafety.selectedMedia(policy))}
    @Test fun alreadyNonEmptyPreferenceBlocks(){assertFalse(RouteSafety.canApply(listOf(DevicePreference(2,8,"00:11:22:33:44:55"))));assertTrue(RouteSafety.canApply(emptyList()))}

    @Test fun realShapedActiveMediaTrack(){
        val out="Output thread 0x01, name AudioOut_15, tid 10, type 0 (MIXER):\n  I/O handle: 21\n  Standby: no\n  Sample rate: 48000 Hz\n  Output devices: 0x80 (AUDIO_DEVICE_OUT_BLUETOOTH_A2DP)\n  1 Tracks of which 1 are active\n           1234    yes    111/  10000   100    200 A  0x000 00000001 00000003  44100  3   1  0  -1.5"
        assertEquals("蓝牙 A2DP",RouteSafety.observedMedia(out))
        assertEquals("手机听筒",RouteSafety.observedMedia(out.replace("AUDIO_DEVICE_OUT_BLUETOOTH_A2DP","AUDIO_DEVICE_OUT_EARPIECE")))
        assertEquals("未知",RouteSafety.observedMedia(out.replace("Standby: no","Standby: yes")))
        assertEquals("未知",RouteSafety.observedMedia(out.replace("44100  3   1  0","16000  0   2  1")))
    }
}
