# Third-party software notices

Original AudioRoute Lab code is licensed under the MIT License. Third-party components retain their own copyright and license terms. This project is not affiliated with Shizuku, WeChat, Android, or any handset manufacturer.

- **Shizuku API, provider, shared and aidl 13.1.5** — Copyright (c) 2021 RikkaW. MIT license, [upstream source and license](https://github.com/RikkaApps/Shizuku-API/blob/master/LICENSE). See [full MIT notice](docs/licenses/Shizuku-API-MIT.txt). Dependencies are fetched from Maven Central; Shizuku itself is a separately installed application, not bundled as an app.
- **Gradle Wrapper 8.13** — original authors. Apache License 2.0. The generated wrapper shell and batch scripts preserve their original license headers; the unmodified wrapper JAR contains its license. [Upstream source](https://github.com/gradle/gradle). [Apache-2.0 text](docs/licenses/Apache-2.0.txt).
- **Kotlin standard library 2.0.21** (direct-build APK) — JetBrains s.r.o. and Kotlin Programming Language contributors. Apache License 2.0. [Upstream source and notices](https://github.com/JetBrains/kotlin/tree/v2.0.21/license). Normal Gradle build uses Kotlin plugin 2.1.21.
- **AndroidX Annotation 1.3.0** — Android Open Source Project, Apache License 2.0. [Upstream source](https://android.googlesource.com/platform/frameworks/support/).
- JUnit 4.13.2, Hamcrest 1.3 and org.json 20240303 are test/build dependencies only, not application runtime components; their respective upstream licenses remain in effect.

Android SDK and Gradle distributions are not distributed in this repository. The build scripts download dependencies by their stated versions. Do not redistribute third-party components without their applicable notices.
