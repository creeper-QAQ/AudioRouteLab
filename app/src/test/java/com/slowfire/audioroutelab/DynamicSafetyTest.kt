package com.slowfire.audioroutelab
import org.junit.Test
import org.junit.Assert.*
class DynamicSafetyTest {
    private val cleanAudio = """- Actual mode = MODE_IN_COMMUNICATION
- Mode owner:
  - Mode: MODE_IN_COMMUNICATION
  - Uid: 10342
  - Package: com.tencent.mm
- Mode owner stack:
Audio policies:
android.media.audiopolicy.AudioPolicyConfig:
0 AudioMix, reg:32:ap:0
 Proxy:
   is focus policy= false
   media projection= null
Events log: dynamic policy events (logged when command received by AudioService)
1 AudioMix, reg:historical:ap:1
"""
    private val cleanNative = """ Audio Policy Mix:

 Audio sources (0):
"""
    @Test fun baselineAllowsEmptySystemPoliciesButNotLiveMix() {
        assertTrue(DynamicSafety.noMixes(cleanAudio,cleanNative))
        assertFalse(DynamicSafety.noMixes(cleanAudio.replace("0 AudioMix","1 AudioMix"),cleanNative))
        assertFalse(DynamicSafety.noMixes(cleanAudio,cleanNative.replace("Audio Policy Mix:","Audio Policy Mix:\n  mix 1")))
        assertFalse(DynamicSafety.noMixes("",cleanNative))
        assertFalse(DynamicSafety.noMixes(cleanAudio,""))
    }
    @Test fun exactOwnerOnly() {
        assertEquals(10342, DynamicSafety.wechatUid(cleanAudio))
        assertNull(DynamicSafety.wechatUid(cleanAudio.replace("com.tencent.mm","com.other")))
        assertNull(DynamicSafety.wechatUid(cleanAudio.replace("10342","2000")))
    }
    @Test fun readsOwnActiveRegistryOnly() {
        val active=cleanAudio.replace("Events log:","android.media.audiopolicy.AudioPolicyConfig:\n1 AudioMix, reg:99:ap:2\n* route flags=0x1\n  match usage USAGE_MEDIA\n  exclude UID 10342\nEvents log:")
        assertTrue(DynamicSafety.ownRegistered(active,"99:ap:2",10342))
        assertFalse(DynamicSafety.ownRegistered(active,"historical:ap:1",10342))
        assertFalse(DynamicSafety.ownRegistered(active.replace("route flags=0x1","route flags=0x3"),"99:ap:2",10342))
        assertFalse(DynamicSafety.ownRegistered(active.replace("exclude UID 10342","exclude UID 10343"),"99:ap:2",10342))
    }
    @Test fun independentVoiceOutputAndMediaActual() {
        val p=""" Outputs (2):
  1. Port ID: 5; I/O handle: 21; IOProfile name:deep_buffer; Latency: 128; 0x0008
     Devices: {AUDIO_DEVICE_OUT_BLUETOOTH_A2DP, @:AA:BB:CC:DD:EE:FF}
   - AudioTrack active (stream) clients (1):
      id 1: uid 10461; State: Active
            Attributes: { Usage: AUDIO_USAGE_MEDIA Source: AUDIO_SOURCE_INVALID }
  2. Port ID: 10; I/O handle: 45; IOProfile name:voip_rx; Latency: 62; 0x8000
     Devices: {AUDIO_DEVICE_OUT_EARPIECE, @:}
   - AudioTrack active (stream) clients (1):
      id 1: uid 10342; State: Active
            Attributes: { Usage: AUDIO_USAGE_VOICE_COMMUNICATION Source: AUDIO_SOURCE_INVALID }
 Audio Patches (1):
"""
        assertTrue(DynamicSafety.separateVoice(p,10342))
        val withSecondVoice=p.replace("clients (1):\n      id 1: uid 10342", "clients (2):\n      id 2: uid 10000; State: Active\n            Attributes: { Usage: AUDIO_USAGE_VOICE_COMMUNICATION Source: AUDIO_SOURCE_INVALID }\n      id 1: uid 10342")
        assertTrue(DynamicSafety.separateVoice(withSecondVoice,10342))

        assertEquals("蓝牙 A2DP", DynamicSafety.activeUsageRoute(p,"AUDIO_USAGE_MEDIA"))
        assertEquals("手机听筒", DynamicSafety.activeUsageRoute(p,"AUDIO_USAGE_VOICE_COMMUNICATION"))
        assertFalse(DynamicSafety.separateVoice(p.replace("name:voip_rx","name:primary output"),10342))
        assertFalse(DynamicSafety.separateVoice(p.replace("uid 10342","uid 10000"),10342))
        assertEquals("未知",DynamicSafety.activeUsageRoute("","AUDIO_USAGE_MEDIA"))
    }
}
