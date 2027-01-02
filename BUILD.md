# Building RemovePairip on a laptop

The app is **not** built with Gradle (the `*.gradle.kts` files are only an Android Studio skeleton).
The real build is a short command line pipeline with the Android SDK build-tools:

```
aapt2 compile → aapt2 link → javac → d8 → zip (classes + libs) → zipalign → apksigner
```

`build.sh` (Linux / macOS) and `build.bat` (Windows) do all of it — run one of them.

---

## 1. What you need

| Tool | Version | Where |
|---|---|---|
| JDK | 17 | https://adoptium.net (Temurin 17) |
| Android SDK **build-tools** | 34.x (`aapt2`, `d8`, `zipalign`, `apksigner`) | Android Studio → SDK Manager → SDK Tools → *Android SDK Build-Tools 34* |
| Android SDK **platform** | Android 14 (API 34) — `platforms/android-34/android.jar` | SDK Manager → SDK Platforms → *Android 14.0 (API 34)* |
| **apksig** jar | 8.1.0 | already in the repo: `tools/apksig-8.1.0.jar` |
| **APKEditor** jar (dexlib2 + reandroid) | 1.4.9 | already in the repo: `tools/APKEditor-1.4.9.jar` |

The two jars and the compile-time stubs (`stubs/`) are part of the source tree:

```
RemovePairip/
  tools/apksig-8.1.0.jar
  tools/APKEditor-1.4.9.jar
  stubs/            (compile-time stubs for the classes that live in the prebuilt dex packs)
```

`ANDROID_HOME` must point at your SDK (Android Studio default):
- Windows: `C:\Users\<you>\AppData\Local\Android\Sdk`
- Linux: `~/Android/Sdk`
- macOS: `~/Library/Android/sdk`

## 2. Build

### Windows
```bat
cd RemovePairip
set ANDROID_HOME=C:\Users\<you>\AppData\Local\Android\Sdk
build.bat
```

### Linux / macOS
```bash
cd RemovePairip
export ANDROID_HOME=~/Android/Sdk
bash build.sh
```

Output: `build/rmpairip-1.0.apk` (signed with a debug key).

The script creates `tools/debug.keystore` on the first run (keytool, password `android`,
alias `debug`) if it does not exist.

## 3. What the script does (step by step)

```bash
# 1. resources
aapt2 compile --dir app/src/main/res -o build/compiled.zip
aapt2 link -o build/base.apk -I $ANDROID_HOME/platforms/android-34/android.jar \
    --manifest app/src/main/AndroidManifest.xml build/compiled.zip \
    -A app/src/main/assets --java build/gen \
    --min-sdk-version 26 --target-sdk-version 34 --version-code 1 --version-name 1.0

# 2. java  (app sources + stubs; APKEditor + apksig jars on the classpath)
javac -source 17 -target 17 -classpath "$AJ:tools/APKEditor-1.4.9.jar:tools/apksig-8.1.0.jar" \
      -d build/classes $(find app/src/main/java stubs -name '*.java') build/gen/com/sivalabs/rmpairip/R.java

# 3. dex  (our classes + the apksig classes)
unzip -q tools/apksig-8.1.0.jar -d build/apksig
java -Xmx1g -cp $ANDROID_HOME/build-tools/34.0.0/lib/d8.jar com.android.tools.r8.D8 \
     --lib $AJ --min-api 26 --output build/dex \
     $(find build/classes -name '*.class') $(find build/apksig -name '*.class')

# 4. the prebuilt dex packs (BlackBox container, PairipPatcher, dumper …)
cp app/libs/dex/classes2.dex … classes7.dex build/dex/

# 5. pack  classes.dex … classes7.dex  +  lib/<abi>/*.so  into base.apk
# 6. zipalign -f -p 4 unsigned.apk aligned.apk
# 7. apksigner sign --ks tools/debug.keystore --ks-pass pass:android --key-pass pass:android \
#        --ks-key-alias debug --out build/rmpairip-1.0.apk aligned.apk
```

## 4. Install on a phone

```
adb install -r build/rmpairip-1.0.apk
```
or copy the APK to the phone and install it (allow *Install unknown apps*).

## 5. Notes

- The Gradle files are **not** the real build: `app/build.gradle.kts` is an old skeleton
  (minSdk 24, no dependencies) and does not know about `app/libs/dex` or the two jars.
  Use `build.sh` / `build.bat`.
- The prebuilt dex packs in `app/libs/dex/` (classes2–7.dex) and the native libs in
  `app/src/main/jniLibs/` are part of the source tree — do not delete them.
- Signing: the build signs with the debug key it creates (`tools/debug.keystore`). Any key works
  for local testing; the app's own APK-signing feature (apksig, bundled key in `assets/`) is
  independent of the build key.
- After a code change: edit → run the script again → install.
