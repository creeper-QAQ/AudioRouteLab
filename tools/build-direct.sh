#!/bin/bash
set -euo pipefail
PROJECT="$(cd "$(dirname "$0")/.." && pwd)"
cd "$PROJECT"
B="${AUDIO_BUILD_DIR:-$PROJECT/.direct-build}"
mkdir -p "$B"
SDK="${ANDROID_HOME:?Set ANDROID_HOME to Android SDK}"
BT=$SDK/build-tools/36.0.0
JAVA="${JAVA_HOME:?Set JAVA_HOME to JDK 17}/bin"
GL="${GRADLE_DIST:?Set GRADLE_DIST to extracted Gradle 8.13 directory}/lib"
DEP=$B/deps
mkdir -p "$DEP"
for a in api provider shared aidl; do
    if [ ! -f "$DEP/$a/classes.jar" ]; then
        curl -fsSL --retry 2 "https://repo.maven.apache.org/maven2/dev/rikka/shizuku/$a/13.1.5/$a-13.1.5.aar" -o "$DEP/$a.aar"
        mkdir -p "$DEP/$a"; unzip -qo "$DEP/$a.aar" -d "$DEP/$a"
    fi
done
test -f "$DEP/annotation.jar" || curl -fsSL "https://dl.google.com/dl/android/maven2/androidx/annotation/annotation/1.3.0/annotation-1.3.0.jar" -o "$DEP/annotation.jar"
test -f "$DEP/junit.jar" || curl -fsSL "https://repo.maven.apache.org/maven2/junit/junit/4.13.2/junit-4.13.2.jar" -o "$DEP/junit.jar"
test -f "$DEP/hamcrest.jar" || curl -fsSL "https://repo.maven.apache.org/maven2/org/hamcrest/hamcrest-core/1.3/hamcrest-core-1.3.jar" -o "$DEP/hamcrest.jar"
test -f "$DEP/json.jar" || curl -fsSL "https://repo.maven.apache.org/maven2/org/json/json/20240303/json-20240303.jar" -o "$DEP/json.jar"
C=$B/manual
rm -rf "$C"; mkdir -p "$C"/{gen,classes,dex,test} "$PROJECT/app/build/outputs/apk/debug"
ANDROID=$SDK/platforms/android-36/android.jar
LIBS="$DEP/api/classes.jar:$DEP/provider/classes.jar:$DEP/shared/classes.jar:$DEP/aidl/classes.jar:$DEP/annotation.jar"
CP="$ANDROID:$LIBS:$GL/kotlin-stdlib-2.0.21.jar"
sed 's/<manifest /<manifest package="com.slowfire.audioroutelab.smart" /;s/\${applicationId}/com.slowfire.audioroutelab.smart/g' app/src/main/AndroidManifest.xml > "$C/AndroidManifest.xml"
"$BT/aapt2" compile --dir app/src/main/res -o "$C/res.zip"
"$BT/aapt2" link -I "$ANDROID" --manifest "$C/AndroidManifest.xml" --min-sdk-version 31 --target-sdk-version 36 --version-code 6 --version-name 0.6.0-smart --java "$C/gen" -o "$C/base.apk" "$C/res.zip"
for f in app/src/main/aidl/com/slowfire/audioroutelab/*.aidl; do "$BT/aidl" -p"$SDK/platforms/android-36/framework.aidl" -Iapp/src/main/aidl -o"$C/gen" "$f"; done
mkdir -p "$C/gen/com/slowfire/audioroutelab"
cat > "$C/gen/com/slowfire/audioroutelab/BuildConfig.java" <<'JAVA'
package com.slowfire.audioroutelab;
public final class BuildConfig { public static final String VERSION_NAME="0.6.0-smart"; }
JAVA
"$JAVA/javac" --release 17 -cp "$CP" -d "$C/classes" $(find "$C/gen" -name '*.java')
"$JAVA/java" -cp "$GL/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler -no-stdlib -no-reflect -jvm-target 17 -classpath "$CP:$C/classes" -d "$C/classes" $(find app/src/main/java -name '*.kt')
"$JAVA/java" -cp "$GL/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler -no-stdlib -no-reflect -jvm-target 17 -classpath "$CP:$DEP/junit.jar:$DEP/json.jar:$C/classes" -d "$C/test" $(find app/src/test/java -name '*.kt')
"$JAVA/java" -cp "$C/test:$C/classes:$GL/kotlin-stdlib-2.0.21.jar:$DEP/junit.jar:$DEP/hamcrest.jar:$DEP/json.jar" org.junit.runner.JUnitCore com.slowfire.audioroutelab.DiagnosisTest com.slowfire.audioroutelab.RouteSafetyTest com.slowfire.audioroutelab.DynamicSafetyTest com.slowfire.audioroutelab.LongRuntimeRulesTest com.slowfire.audioroutelab.SmartRulesTest
"$JAVA/jar" cf "$C/classes.jar" -C "$C/classes" .
JAVA_HOME="$JAVA_HOME" "$BT/d8" --lib "$ANDROID" --min-api 31 --output "$C/dex" "$C/classes.jar" "$DEP/api/classes.jar" "$DEP/provider/classes.jar" "$DEP/shared/classes.jar" "$DEP/aidl/classes.jar" "$DEP/annotation.jar" "$GL/kotlin-stdlib-2.0.21.jar"
(cd "$C/dex" && zip -q "$C/base.apk" classes*.dex)
"$BT/zipalign" -f -p 4 "$C/base.apk" "$C/aligned.apk"
if [ ! -f "$B/debug.keystore" ]; then "$JAVA/keytool" -genkeypair -keystore "$B/debug.keystore" -storepass android -keypass android -alias androiddebugkey -keyalg RSA -keysize 2048 -validity 10000 -dname "CN=Android Debug,O=Android,C=US"; fi
JAVA_HOME="$JAVA_HOME" "$BT/apksigner" sign --v2-signing-enabled true --v3-signing-enabled true --ks "$B/debug.keystore" --ks-pass pass:android --key-pass pass:android --out app/build/outputs/apk/debug/AudioRouteLab-0.6.0-smart.apk "$C/aligned.apk"
JAVA_HOME="$JAVA_HOME" "$BT/apksigner" verify --verbose --print-certs app/build/outputs/apk/debug/AudioRouteLab-0.6.0-smart.apk
"$BT/aapt" dump badging app/build/outputs/apk/debug/AudioRouteLab-0.6.0-smart.apk | head -15
