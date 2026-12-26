#!/bin/bash
# Builds an APK without Gradle: aapt2 -> javac -> d8 -> zip -> zipalign -> apksigner.
# usage: ./build.sh <versionCode> <versionName> <with-model:yes|no> <out.apk> [net:yes|no]
set -e
SDK=${ANDROID_HOME:-/tmp/sdk}
BT=$SDK/build-tools/36.0.0
AJ=$SDK/platforms/android-36/android.jar
JDK=${JAVA_HOME:-/workspace/jdk}
VC=$1; VN=$2; MODEL=$3; OUT=$4; NET=${5:-no}
APP=$(cd "$(dirname "$0")" && pwd)/app
WORK=/tmp/bw; rm -rf $WORK; mkdir -p $WORK/gen $WORK/classes $WORK/dex $WORK/libs $WORK/pkg/assets $WORK/pkg/lib/arm64-v8a
unzip -o -q /workspace/dl/vosk-android.aar classes.jar -d $WORK/t1 && mv $WORK/t1/classes.jar $WORK/libs/vosk.jar
unzip -o -q /workspace/dl/jna.aar classes.jar -d $WORK/t2 && mv $WORK/t2/classes.jar $WORK/libs/jna.jar
$BT/aapt2 compile --dir $APP/src/main/res -o $WORK/res.zip
sed "s/android:versionCode=\"[0-9]*\"/android:versionCode=\"$VC\"/; s/android:versionName=\"[^\"]*\"/android:versionName=\"$VN\"/" \
    $APP/src/main/AndroidManifest.xml > $WORK/AndroidManifest.xml
if [ "$NET" = "yes" ]; then
  sed -i 's|<uses-permission android:name="android.permission.RECORD_AUDIO" />|<uses-permission android:name="android.permission.INTERNET" />\n    <uses-permission android:name="android.permission.RECORD_AUDIO" />|' $WORK/AndroidManifest.xml
fi
$BT/aapt2 link -o $WORK/base.apk -I $AJ --manifest $WORK/AndroidManifest.xml $WORK/res.zip --java $WORK/gen --min-sdk-version 29 --target-sdk-version 36
$JDK/bin/javac -encoding UTF-8 -source 17 -target 17 -nowarn -cp "$AJ:$WORK/libs/vosk.jar:$WORK/libs/jna.jar" -d $WORK/classes $(find $APP/src/main/java $WORK/gen -name '*.java')
(cd $WORK/classes && $JDK/bin/jar cf $WORK/classes.jar .)
$BT/d8 --release --min-api 29 --lib $AJ --output $WORK/dex $WORK/classes.jar $WORK/libs/vosk.jar $WORK/libs/jna.jar
cp $WORK/base.apk $WORK/pkg/app.apk
cp $WORK/dex/classes.dex $WORK/pkg/
unzip -o -q -j /workspace/dl/vosk-android.aar jni/arm64-v8a/libvosk.so -d $WORK/pkg/lib/arm64-v8a
unzip -o -q -j /workspace/dl/jna.aar jni/arm64-v8a/libjnidispatch.so -d $WORK/pkg/lib/arm64-v8a
cp $APP/src/main/assets/commands.json $APP/src/main/assets/apps.json $APP/src/main/assets/flows.json $APP/src/main/assets/guide_ar.txt $WORK/pkg/assets/
if [ "$MODEL" = "yes" ]; then cp $APP/src/main/assets/model-ar.zip $WORK/pkg/assets/; fi
(cd $WORK/pkg && zip -q -X -0 app.apk classes.dex lib/arm64-v8a/libvosk.so lib/arm64-v8a/libjnidispatch.so && zip -q -X -0 -r app.apk assets)
$BT/zipalign -p -f 4 $WORK/pkg/app.apk $WORK/aligned.apk
$BT/apksigner sign --ks /tmp/b/ks.jks --ks-pass pass:sawtvoice --key-pass pass:sawtvoice --ks-key-alias sawt --out "$OUT" $WORK/aligned.apk
$BT/apksigner verify "$OUT"
ls -la "$OUT"
