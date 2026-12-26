# AudioRoute Lab

**一个免 Root 的 Android 蓝牙音频分流实验工具。** 利用 Shizuku 将微信语音通话与其他应用的媒体播放尽量分离：通话保留手机听筒，媒体尝试走蓝牙 A2DP 高音质通道，避免因通话切到 SCO/HFP 导致媒体音质下降。

> English: An experimental Android audio-routing tool using Shizuku's non-root ADB shell service. It registers a render-only media audio mix targeting Bluetooth A2DP, with automatic standby and guarded rollback. It does not modify WeChat, capture audio, or guarantee support for every OEM.

## 0.6 智能待命版

- 单开关：普通播放不改系统路由；满足安全条件才自动分流，结束通话后清理并回到待命。
- 不设固定使用时限；关闭开关或通知栏停止即可申请恢复。
- 微信仍需在通话中手动切换为手机听筒；本工具不改变微信通话音频设备，不录音、不联网。
- 异常时停止／暂停，并保留可导出的本地诊断。仅注销自己注册的动态混音，不覆盖其他应用的策略。

## 安装与测试

在 [Releases](https://github.com/creeper-QAQ/AudioRouteLab/releases) 查看发布版本。需要 Android 12+ (API 31+) 与经 ADB/无线调试启动的 Shizuku（Shell UID 2000）。

1. 如果之前安装过实验版，先关闭并确认恢复；再安装本版、启动并授权 Shizuku、允许通知。
2. 打开总开关。普通播放时保持待命。
3. 开启微信语音通话，将通话输出切换到手机听筒（可静音）；连接唯一可用的 A2DP 耳机。满足检查后尝试分流。
4. 使用低音量媒体，确认通话保持且媒体实际从耳机播放。
5. 挂断后应恢复系统路由并继续待命；第二次符合条件的通话应自动分流。关闭总开关彻底退出。
6. 如果恢复未确认，不要卸载或关闭 Shizuku；重新连接核对，必要时重启手机后再次检查。

## 验证情况与限制

- 早期 0.3 验证版本在一台 Android 16 / ColorOS 16 设备上实测媒体活动轨走 A2DP、微信语音仍走听筒；监听反馈音质正常且通话保持，手动回滚双层确认成功。0.6 沿用完全相同的动态混音构造逻辑。
- 0.6 的 34 项 JVM 单元测试通过，APK 构建、签名及 ZIP 完整性校验通过。0.6 的完整待命/连续通话自动分流流程、自动恢复、锁屏、耗电、其他品牌和系统版本尚未充分真机验证。
- 这是测试版。Android/OEM 隐藏 API、混音策略及 HAL 实现可能不同。即使注册成功也不代表实际 A2DP 路由成功。建议先低音量、非重要通话测试。
- 前台服务被 OEM 杀死、Shizuku 断开或设备休眠可能导致功能停止或提前恢复。无开机自动运行、不强制保持唤醒、不在系统杀进程后偷偷重注册。
- 诊断默认脱敏，仅保存在本地；原始日志可能含蓝牙地址、应用标识，请不要公开分享原始日志。提交 Issue 时仅提供脱敏 ZIP，并先检查内容。

详见 [技术设计](docs/ARCHITECTURE.md) 与 [测试报告](docs/TEST_REPORT_0.6.md)。

## 构建

- JDK 17
- Android SDK Platform 36、Build Tools 36.0.0
- Gradle 8.13，AGP 8.11.1，Kotlin Gradle plugin 2.1.21
- Shizuku API / provider 13.1.5

Android Studio 可导入工程；Gradle 入口（Windows 使用 gradlew.bat）：

~~~~shell
./gradlew testDebugUnitTest assembleDebug
~~~~

说明：该常规 Gradle 入口尚未在本版本独立在线验证。已实际验证的可重建方式是在 Linux 用本项目的直构建脚本，设置 ANDROID_HOME、JAVA_HOME、GRADLE_DIST（解压的 Gradle 8.13 目录），运行：

~~~~shell
bash tools/build-direct.sh
~~~~

默认输出 debug 签名 APK。不同调试签名不能原地覆盖安装；切勿卸载仍未确认恢复的版本。不要将个人调试密钥、生产签名、凭证或诊断数据提交到 Git。

## 许可证

本项目原始代码使用 [GNU GPL v3.0](LICENSE)（GPL-3.0-only）。第三方组件保留其许可证和版权声明，见 [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md)。

本工具为独立实验项目，非微信、Shizuku 或设备厂商官方产品。
