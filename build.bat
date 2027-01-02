@echo off
rem SivaLabs RM PairIP - Gradle-less build for Windows
rem aapt2 -> javac -> d8 -> pack -> zipalign -> apksigner
setlocal
cd /d "%~dp0"

if "%ANDROID_HOME%"=="" set "ANDROID_HOME=%LOCALAPPDATA%\Android\Sdk"
set "BT=%ANDROID_HOME%\build-tools\34.0.0"
set "AJ=%ANDROID_HOME%\platforms\android-34\android.jar"
set "APKSIG=tools\apksig-8.1.0.jar"
set "EDITOR=tools\APKEditor-1.4.9.jar"
set "KS=tools\debug.keystore"

if not exist "%BT%\aapt2.exe" (echo aapt2 not found in %BT% - set ANDROID_HOME / install build-tools 34 & exit /b 1)
if not exist "%AJ%" (echo android.jar not found: %AJ% - install platform 34 & exit /b 1)
if not exist "%APKSIG%" (echo missing %APKSIG% & exit /b 1)
if not exist "%EDITOR%" (echo missing %EDITOR% & exit /b 1)

if not exist "%KS%" keytool -genkeypair -keystore "%KS%" -storepass android -keypass android -alias debug -keyalg RSA -keysize 2048 -validity 10000 -dname "CN=Android Debug,O=Android,C=US"

if exist build rmdir /s /q build
mkdir build\gen build\classes build\dex build\lib\lib

echo [1/7] resources
"%BT%\aapt2.exe" compile --dir app\src\main\res -o build\compiled.zip || exit /b 1
"%BT%\aapt2.exe" link -o build\base.apk -I "%AJ%" --manifest app\src\main\AndroidManifest.xml build\compiled.zip -A app\src\main\assets --stable-ids stable-ids.txt --java build\gen --min-sdk-version 24 --target-sdk-version 34 --version-code 1 --version-name 1.0 || exit /b 1

echo [2/7] javac
mkdir build\stubs
dir /s /b stubs\*.java > build\stub_sources.txt
javac -encoding UTF-8 -source 17 -target 17 -classpath "%AJ%;%EDITOR%;%APKSIG%" -d build\stubs @build\stub_sources.txt || exit /b 1
dir /s /b app\src\main\java\*.java > build\sources.txt
javac -encoding UTF-8 -source 17 -target 17 -classpath "%AJ%;%EDITOR%;%APKSIG%;build\stubs" -d build\classes @build\sources.txt build\gen\com\sivalabs\rmpairip\R.java || exit /b 1

echo [3/7] d8
jar cf build\classes.jar -C build\classes .
set "R8JAR=%BT%\lib\d8.jar"
if exist tools\r8-8.2.33.jar set "R8JAR=tools\r8-8.2.33.jar"
java -Xmx1g -cp "%R8JAR%" com.android.tools.r8.D8 --lib "%AJ%" --min-api 24 --output build\dex build\classes.jar "%APKSIG%" || exit /b 1

echo [4/7] dex packs
copy /y app\libs\dex\classes*.dex build\dex\ >nul

echo [5/7] pack
copy /y build\base.apk build\unsigned.apk >nul
pushd build\dex
jar uf ..\unsigned.apk classes.dex classes2.dex classes3.dex classes4.dex classes5.dex classes6.dex classes7.dex || (popd & exit /b 1)
popd
xcopy /e /i /y /q app\src\main\jniLibs build\lib\lib >nul
jar uf build\unsigned.apk -C build\lib lib || exit /b 1

echo [6/7] zipalign
"%BT%\zipalign.exe" -f -p 4 build\unsigned.apk build\aligned.apk || exit /b 1

echo [7/7] apksigner
"%BT%\apksigner.bat" sign --ks "%KS%" --ks-pass pass:android --key-pass pass:android --ks-key-alias debug --out build\rmpairip-1.0.apk build\aligned.apk || exit /b 1
"%BT%\apksigner.bat" verify build\rmpairip-1.0.apk || exit /b 1
echo OK - build\rmpairip-1.0.apk
endlocal
