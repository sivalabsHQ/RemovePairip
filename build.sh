#!/usr/bin/env bash
# SivaLabs RM PairIP - Gradle-less build: aapt2 -> javac -> d8 -> pack -> zipalign -> apksigner
set -e
cd "$(dirname "$0")"

SDK="${ANDROID_HOME:-$HOME/Android/Sdk}"
BT="$SDK/build-tools/34.0.0"
AJ="$SDK/platforms/android-34/android.jar"
APKSIG="tools/apksig-8.1.0.jar"
EDITOR="tools/APKEditor-1.4.9.jar"
KS="tools/debug.keystore"

[ -x "$BT/aapt2" ] || { echo "aapt2 not found in $BT (set ANDROID_HOME, install build-tools 34)"; exit 1; }
[ -f "$AJ" ] || { echo "android.jar not found: $AJ (install platform 34)"; exit 1; }
[ -f "$APKSIG" ] || { echo "missing $APKSIG (see BUILD.md)"; exit 1; }
[ -f "$EDITOR" ] || { echo "missing $EDITOR (see BUILD.md)"; exit 1; }

if [ ! -f "$KS" ]; then
  keytool -genkeypair -keystore "$KS" -storepass android -keypass android -alias debug \
      -keyalg RSA -keysize 2048 -validity 10000 -dname "CN=Android Debug,O=Android,C=US"
fi

rm -rf build && mkdir -p build/gen build/stubs build/classes build/dex build/lib/lib

echo "[1/7] resources"
"$BT/aapt2" compile --dir app/src/main/res -o build/compiled.zip
"$BT/aapt2" link -o build/base.apk -I "$AJ" --manifest app/src/main/AndroidManifest.xml \
    build/compiled.zip -A app/src/main/assets --stable-ids stable-ids.txt --java build/gen \
    --min-sdk-version 24 --target-sdk-version 34 --version-code 1 --version-name 1.0

echo "[2/7] javac"
javac -encoding UTF-8 -source 17 -target 17 -classpath "$AJ:$EDITOR:$APKSIG" -d build/stubs \
    $(find stubs -name '*.java')
javac -encoding UTF-8 -source 17 -target 17 -classpath "$AJ:$EDITOR:$APKSIG:build/stubs" -d build/classes \
    $(find app/src/main/java -name '*.java') build/gen/com/sivalabs/rmpairip/R.java

echo "[3/7] d8 (our classes + the apksig classes)"
jar cf build/classes.jar -C build/classes .
R8JAR="$BT/lib/d8.jar"
[ -f tools/r8-8.2.33.jar ] && R8JAR="tools/r8-8.2.33.jar"
java -Xmx1g -cp "$R8JAR" com.android.tools.r8.D8 --lib "$AJ" --min-api 24 \
    --output build/dex build/classes.jar "$APKSIG"

echo "[4/7] dex packs"
cp app/libs/dex/classes*.dex build/dex/

echo "[5/7] pack"
cp build/base.apk build/unsigned.apk
(cd build/dex && jar uf ../unsigned.apk classes.dex classes2.dex classes3.dex classes4.dex \
    classes5.dex classes6.dex classes7.dex)
cp -r app/src/main/jniLibs/* build/lib/lib/
jar uf build/unsigned.apk -C build/lib lib

echo "[6/7] zipalign"
"$BT/zipalign" -f -p 4 build/unsigned.apk build/aligned.apk

echo "[7/7] apksigner"
"$BT/apksigner" sign --ks "$KS" --ks-pass pass:android --key-pass pass:android \
    --ks-key-alias debug --out build/rmpairip-1.0.apk build/aligned.apk
"$BT/apksigner" verify build/rmpairip-1.0.apk
echo "OK -> build/rmpairip-1.0.apk"
