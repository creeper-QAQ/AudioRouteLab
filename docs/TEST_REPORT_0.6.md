# AudioRoute Lab v0.6.0-smart test report

Date: 2026-12-26. Experimental release.

## Observed / verified
- Prior 0.3 physical Android 16 / ColorOS 16 validation: dynamic render mix registered; media actual track and active policy both A2DP; voice route handset; SCO inactive. Subjective listening and call continuity confirmed. Manual unregister returned no active mixes in framework and native policy. This confirms the routing technique, not the complete v0.6 lifecycle.
- v0.6 source comparison: the dynamic policy construction is unchanged from v0.3. The new behavior is smart standby, condition-aware waiting, verified cleanup and rearming.
- Direct Linux Android SDK build completed successfully; JUnit: OK (34 tests). Synthetic test fixtures exercise route parsing, dynamic policy safeguards, heartbeat, wait-state classifications and rearming rules.
- Historical device log replay, kept private: expected states reject unsupported conditions and permit read-only eligibility where the call and media paths are separate. Actual registration of v0.6 not demonstrated by offline replay.
- APK 803317 bytes, SHA-256: ded3e73622b3f94f0a9b0c7c9548779afeb54cdbf289b7eea804d4a026805839. ZIP integrity and v3 debug signature verified; package com.slowfire.audioroutelab.smart, versionCode 6, min API 31, target API 36.
- Permissions: foreground service/special use, notifications and Shizuku API. No network, microphone-recording or wakelock permission.

## Not verified
No physical-phone or emulator test of the v0.6 APK was performed in the build environment. The conventional Gradle wrapper workflow, repeated calls, automatic standby and rearming, recovery from device disconnect, lock-screen behavior, power consumption, other OEM versions and long-duration stability remain to be validated. An OEM audio policy can reject or ignore the requested mix. Use the application cautiously and export diagnostic logs when it fails.
