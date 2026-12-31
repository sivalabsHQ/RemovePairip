# RemovePairip — SivaLabs RM PairIP

Android app (`com.sivalabs.rmpairip`) for the PairIP pipeline on a phone: list PairIP apps,
run them in the BlackBox container, dump `pairip_dump.json`, and patch an APK from its
`.apks` bundle.

> **Use only on apps you own or are authorised to modify.** PairIP is a protection layer; this
> app exists for reverse-engineering / research on your own software.

Version: `versionCode 1`, `versionName 1.0` · package `com.sivalabs.rmpairip` · signed with the
debug key (SHA-256 `95d0812072439d8b1b34ca967a996a91125efe64803adbb07e0d79d2f207671b`).

---

## Usage guide

### 1. Install the app

Install `rmpairip-1.0.apk` (arm64-v8a). On first launch allow **All files access** (it stores
dumps in `/storage/emulated/0/sivalabs/pairip/<package>/`).

### 2. Get a PairIP app onto the phone

**Pick File** (top-right pill) → choose the original `.apks` / `.apkm` / `.xapk` (or a single
`.apk`) → the app installs it on the phone through the system installer
(`PackageInstaller` session, base + all splits, original signatures kept) → confirm the
Android install dialog.

The app then shows up in the PairIP list on the main screen (apps whose application class is
`com.pairip.application.Application` or that contain `libpairipcore.so`). Each row carries a kind
marker:

- **PairIP VM** — the APK has `libpairipcore.so` (base or a split) → dumpable / patchable
- **LicenseCheck only** — PairIP LicenseCheck classes only, no VM → nothing to dump, no patch needed
  (e.g. Chennai One `in.mobility.cumta`)

### 3. Dump the PairIP data (container)

1. Main list → **Install** (installs the system app into the BlackBox container).
2. **Tap the row** → the app is launched inside the container (headless) and the dump hook
   writes the dump.
3. Open **Dumps** → the entry for the package appears
   (`sivalabs/pairip/<package>/pairip_dump.json`).

> The PairIP native library kills the process with a SIGSEGV when it detects a modified
> environment (container hooks, missing splits, repackaged APK). Install from the phone
> (step 2) so the splits exist — that is the path that works.

### 4. Patch

- **Dumps** → **Patch APK** → choose the original `.apks` file in the file picker
  (long-press the Patch button also opens the picker).
- Or **Pick File** → `.apks` → **Patch APK** (uses the existing dump JSON of that package).
- Progress is shown on the full-screen loading overlay (step text, progress bar, percent).
- When it finishes: **Patch complete** dialog → **Open Location** (opens
  `sivalabs/pairip/<package>/` in the file manager) / **Close**.
- Output: `/storage/emulated/0/sivalabs/pairip/<package>/<package>_patched.apk`.

### Other controls

| Control | What it does |
| --- | --- |
| **Install GMS / Remove GMS** | BlackBox `GmsCore.installGApps` / `uninstallGApps` |
| **Dumps** | Dumps screen (list, Change JSON Path, Patch APK, delete) |
| **Pick File** | Pick `.apks`/`.apk` and install it on the phone |
| **Smali** | Opens the bundled **Smali Hard** (smalifox) analyzer/patcher: APK signature analysis, smali/dex analysis, ELF `.so` analysis, manifest/dex/ELF patching, SigKiller injection (`classes7.dex`, `assets/sigkiller.dex`) |
| **Merge APK (remove PairIP LicenseCheck)** | Picks an `.apks`, merges the splits into one APK (`ApkBundle.mergeModules`) and drops the `com.pairip.licensecheck.LicenseActivity` / `LicenseContentProvider` components from the manifest (same sanitize as Smali Fox's apkpatcher `Merger`), writes `sivalabs/pairip/<pkg>/<pkg>_merged.apk` |
| **Dark Theme / Light Theme** | Theme switch (saved in prefs) |
| **Install / Uninstall** (row) | BlackBox `installPackageAsUser` / `uninstallPackageAsUser` |
| Row tap | Launch the app in the container (`stopPackage` + launch intent) |
| **Change JSON Path** | Point a dump entry at another `pairip_dump.json` |
| **Open Location** | Opens the patched file's folder in the file manager |

Dumps written by the old dumper path (`/storage/emulated/0/Pairip/<pkg>/`) are moved to
`sivalabs/pairip/<pkg>/` automatically when the Dumps screen loads.

---

## What is inside

```
RemovePairip/
├── app/
│   ├── build.gradle.kts
│   ├── libs/dex/                 classes2..6.dex (BlackBox, patcher, dump hook, deps)
│   └── src/main/
│       ├── AndroidManifest.xml
│       ├── assets/               restoreMethod.dex, empty.jar, junit.jar
│       ├── java/com/sivalabs/rmpairip/
│       │   ├── MainActivity.java          PairIP app list, GMS, Pick File, install/launch
│       │   ├── ReportsActivity.java       Dumps: loading overlay, Patch APK, delete, migrate
│       │   ├── SmaliActivity.java         Smali Hard screen (smalifox engine) in our glass design
│       │   ├── FolderOpener.java          Open-with chooser / file manager list for a folder
│       │   ├── AppLog.java                file log (rmpairip.log) - works without logcat
│       │   ├── BroadcastFix.java          IActivityManagerProxy broadcastIntent user -1 fix
│       │   ├── ApkLogic.java              PairIP detect + lib patch (donor)
│       │   ├── Elf.java / ElfParser.java  DT_NEEDED parser
│       │   ├── ZipWriter.java             aligned zip writer
│       │   ├── ApkProvider.java           content:// for the patched APK
│       │   ├── Theme.java                 dark/light theme switch + ?attr colours
│       │   ├── ConnectivityFix.java       Android 14/16 connectivity hook fallback
│       │   └── RmApp.java                 extends dumper BoxApplication + fixes
│       ├── jniLibs/arm64-v8a/libPairipDumper.so
│       └── res/ … (glass theme, ?attr colours, layouts, dialogs)
├── build.gradle.kts / settings.gradle.kts / gradle.properties
└── README.md
```

Bundled third-party parts:

- **BlackBox** (dumper's build, with the dump hook) — `classes2.dex`, `libPairipDumper.so`
- **PairIP patcher** (`PairipPatcher`, `DexPatcher/Translation`, dexlib2, reandroid, guava) — `classes3.dex`
- **Dump hook** (`BoxApplication`, `DumpManager`, lsparanoid) — `classes4.dex`
- **Support libs** (`black/*` fake framework, org.jf.util, weishu reflection, androidx.concurrent) — `classes5.dex`
- **androidx + kotlin + kotlinx** — `classes6.dex`

## Fixes carried in the app code

- **Theme**: `Theme.java`, `res/values/attrs.xml` (`cText`, `cCard`, `cAccent` …), `AppTheme` / `AppTheme.Light`
- **Connectivity**: `ConnectivityFix.java` wraps BlackBox `IConnectivityManagerProxy.getNetworkInfoForUid`
  with a fallback `NetworkInfo` (Android 14/16 `SecurityException`)
- **Location**: `LocationFix.java` wraps `ILocationManagerProxy` (`getLastLocation`, `getLastKnownLocation`, …)
  → null on failure; plus a runtime `ACCESS_FINE/COARSE_LOCATION` request in `MainActivity`
- **Broadcast**: `BroadcastFix.java` wraps `IActivityManagerProxy.broadcastIntent*` — retries with user 0
  (GMS sends `sendBroadcastAsUser(..., -1)` → `INTERACT_ACROSS_USERS` SecurityException)
- **Shared user conf**: `RmApp` deletes a corrupt `BEnvironment.getSharedUserConf()` once
- **Container install**: original `base.apk` + split `.so` copied into `BEnvironment.getAppLibDir(pkg)`
  **and** `BEnvironment.getDataLibDir(pkg, 0)` (the app's `nativeLibraryDir` is the first one)
- **Launch**: `BPackageManager.getLaunchIntentForPackage` → `BlackBoxCore.startActivity`, fallback to the
  APK's first activity
- **Install on phone**: split-aware `PackageInstaller` session; handles `STATUS_PENDING_USER_ACTION`
  (starts the system confirmation dialog) and `STATUS_SUCCESS`
- **Dumps screen**: legacy `/Pairip/` → `sivalabs/pairip/` migration, full-screen loading overlay,
  result dialog with Open Location / Close

## Build notes (no Gradle needed)

Built with `aapt2` + `javac` + `d8` + `zipalign` + `apksigner` (build-tools 34, android.jar 34):

1. `aapt2 compile --dir res -o compiled.zip`
2. `aapt2 link -o base.apk -I android.jar --manifest AndroidManifest.xml compiled.zip -A assets
   --stable-ids stable-ids.txt --java gen --min-sdk-version 24 --target-sdk-version 34
   --version-code 1 --version-name 1.0`
3. `javac` the app sources + generated `R.java`
4. `d8 --min-api 24` → `classes.dex`, then add `classes2..6.dex` and
   `lib/arm64-v8a/libPairipDumper.so`
5. `zipalign -f -p 4` and `apksigner sign`

`stable-ids.txt` pins the resource IDs BlackBox's baked `R` constants expect:

```
com.sivalabs.rmpairip:drawable/ic_launcher = 0x7f070091
com.sivalabs.rmpairip:id/iv_icon = 0x7f0800d3
com.sivalabs.rmpairip:layout/activity_launcher = 0x7f0b001d
com.sivalabs.rmpairip:raw/temp = 0x7f0f0000
com.sivalabs.rmpairip:string/black_box_service_name = 0x7f10001f
com.sivalabs.rmpairip:style/BTheme = 0x7f11000a
com.sivalabs.rmpairip:style/LauncherTheme = 0x7f11011f
com.sivalabs.rmpairip:xml/filepath = 0x7f130000
```

## Errors faced and their fixes

Everything that broke during development, with the cause and where the fix lives - use this when a
new error shows up.

### App build / startup

| Error | Cause | Fix |
| --- | --- | --- |
| `Resources$NotFoundException` / `InflateException` on launch | dumper resources missing (`activity_launcher`, `ic_launcher`, `raw/temp`, `LauncherTheme`, `iv_icon`) | added them + pinned the ids with `aapt2 link --stable-ids /scratch/work/stable-ids.txt` |
| `NoClassDefFoundError: black/android/os/BRUserHandle` | fake framework (`black/*`) dex missing | bundled `classes5.dex` (black/* + org.jf.util) and `classes6.dex` (androidx/kotlin) |
| `TextView` InflateException after the theme work | `values-v27/styles.xml` overrode `AppTheme` without the new `c*` attrs | deleted `values-v27/`; the theme attrs live in `res/values/attrs.xml` |
| BlackBox Reborn swap broke the dump hook | Reborn's `libblackbox.so` lacks `init_seccomp`, `new_nativeLoad`, `DexFileHook::init`, `VMClassLoaderHook::init` | reverted - the dumper's `libPairipDumper.so` is required |
| `SecurityException` in `IConnectivityManagerProxy.getNetworkInfoForUid` (Android 16) | BlackBox forwards to the real service, needs NETWORK_STACK | `ConnectivityFix` wraps the method and returns a fallback `NetworkInfo` |
| `UndeclaredThrowableException` at `$Proxy.getLastLocation` (GMS) | BlackBox `ILocationManagerProxy` hook, uid without location permission | fixed with a runtime location permission + `LocationFix`; both removed later (not needed) |
| `UndeclaredThrowableException` at `$Proxy.broadcastIntentWithFeature` - `INTERACT_ACROSS_USERS` | GMS sends `sendBroadcastAsUser(..., user = -1)` | `BroadcastFix` retries with user 0, then returns 0 |
| Play Store `ClassCastException: Cannot cast thp to ayrg` (finsky SecurityHub) | Play Store's own code inside the container | GMS install now installs only `GOOGLE_SERVICE` (Play Store skipped) |
| `GMS install failed: NoSuchFieldError` (`GOOGLE_SERVICE`) | that field is not public in BlackBox's `GmsCore` | the Install GMS button was removed |
| Android 17 blocks logcat | no logcat for apps | `AppLog` writes `sivalabs/pairip/rmpairip.log`; the **Log** pill shows it (Copy / Clear) |
| `INSTALL_FAILED_NO_MATCHING_ABIS` (status 7) | 32-bit only APK on a 64-bit only phone (or vice versa) | ABI pre-check in `installOnPhone` (dialog before installing) + readable `installStatusText()` |
| Install on Phone: `Install result: -1 null` | `STATUS_PENDING_USER_ACTION` - the app must start the confirmation dialog | the receiver starts `Intent.EXTRA_INTENT` (FLAG_ACTIVITY_NEW_TASK) |
| 32-bit phone: APK won't install / `libPairipDumper.so` missing | only arm64 lib was bundled | added `lib/armeabi-v7a/libPairipDumper.so` (NewBlackbox 2.0 32-bit `libblackbox.so`) + `RmApp.is64Bit()` ABI log |

### Container / dump

| Error | Cause | Fix |
| --- | --- | --- |
| Container app dies with SIGSEGV in `libpairipcore.so` | PairIP anti-tamper detects hooks / missing splits / re-signed APK | install the original `.apks` on the phone (all splits), then **Install** (container) + row tap |
| Dump lib inject: `pm install-multiple` fails, app ends up uninstalled ("No PairIP apps found") | the target has `extractNativeLibs=false` - the injected `lib/<abi>/libPairipDumper.so` was added DEFLATED, and uncompressed native libs are required | added the .so as STORED (ZipWriter aligns 4 KB) + on install failure the untouched original base + splits are reinstalled |
| x86_64: .apks picker asked even though the target app is installed | the flow always opened the file picker | `startDumpLibFlow` now uses the installed app's `sourceDir` + `splitSourceDirs` (`DumpLibBundle.buildFromApks`) and only falls back to the picker when the app is not installed |
| x86_64 row tap: "Container can't run on x86_64" dialog every time | the dialog was added as an explanation | removed - row tap goes straight to the .apks picker |
| pairip_dump.json not stored where the app looks | the target app had no storage grant on Android 9, so PairipJNI could not write `/sdcard/MT2/dictionary`; the saved `json_<pkg>` path pref could also point at an old file | after install: `pm grant <pkg> WRITE/READ_EXTERNAL_STORAGE` + `chmod 777 /sdcard/MT2/dictionary`; `loadDumps` uses the pref only when that file exists; a fresh dump clears `json_<pkg>` and logs the saved path |
| `dumplib inject dump: entries=0` after a successful install | the target app (Android 9, no storage grant) cannot write `/sdcard/MT2/dictionary`, so PairipJNI writes to its own `files/dictionary` which our app cannot read | `PairipJniDump.collect` now also reads `/data/user/0/<pkg>/files/dictionary`, `/data/data/<pkg>/files/dictionary`, `/sdcard/Android/data/<pkg>/files/dictionary` via `su`; logs `launched <pkg> pid=…` and `after 20s pid=…` |
| `sign failed: NoClassDefFoundError com/android/apksig/ApkSigner$SignerConfig$Builder` | apksig was on the `javac` classpath only, never bundled into the app dex | `apksig.jar` is now a d8 input (classes.dex) |
| `root install: Unknown command: install-multiple` | Android 9 `pm` has no `install-multiple` | `RootShell.installMultiple` uses `pm install-create` -> `pm install-write` per apk -> `pm install-commit` |
| Dump lib inject: `ZipException: STORED entry missing size, compressed size, or crc-32` | the APK copy used `java.util.zip.ZipOutputStream` with the original entry method - 446 entries in a real APK are STORED and need size/crc set before `putNextEntry` | `DumpLibInject.inject` now writes with `ZipWriter` (size + crc-32 + 4 KB alignment for STORED entries) |
| Dump lib inject: app opens the Play Store page ("Get this app from Play") and exits, `pid=` empty, no dump | PairIP LicenseCheck in the re-signed APK: `WV.eD(Context)` throws "Apk signature is invalid." and `NB.OS(int,Bundle)` handles the paywall response (PAYWALL_INTENT) | `DumpLibInject.injectDex` also stubs both methods (body -> `return-void`) by finding the method that references those two strings |
| Dump lib inject installs but the app dies / `libpairipcore.so` missing | the injected base.apk was installed alone - the bundle's `split_config.x86_64.apk` (22.6 MB, holds `lib/x86_64/libpairipcore.so`) and the other splits were dropped | `DumpLibBundle.build()` extracts every `.apk` from the picked `.apks`/`.xapk`, injects the base, re-signs each split with the same key (split signatures must match the base) and `RootShell.installMultiple()` runs `pm install-multiple -r -d base split...` |
| x86_64 emulator (LDPlayer 9 / BlueStacks): `UnsatisfiedLinkError: couldn't find "libPairipDumper.so"` at `NativeCore.<clinit>`, then "root phone needed" | the container's native lib has arm64-v8a + armeabi-v7a builds only, so the container process dies before the virtual app starts | `RmApp.containerLibPresent()` (checks the app's `nativeLibraryDir` for `libPairipDumper.so`) — row tap on x86/x86_64 now skips the container and opens **Dump lib inject** (pairipjni has an x86_64 build); the false "root phone needed" flag is cleared. Container dump still needs an ARM device, or install this app as arm64 (`adb install --abi arm64-v8a`) on an emulator with ARM translation |
| `pairip_dump.json` never appears | app died before the dump was written, or the folder was deleted | dump is per-run (36 entries); `autoDumpQueue` relaunches in rounds and reads the entries after `stopPackage` |
| `Auto dump … entries 0` | the dumper rewrites the file during the run; the old code read it while empty | `autoDumpQueue` stops the container, waits 2 s, then counts |
| Dump folder disappears after uninstalling the target app | `UninstallCleanupReceiver` deleted `sivalabs/pairip/<pkg>` on `PACKAGE_REMOVED` | receiver removed - nothing in the app deletes the JSON or the patched APK |
| Dumps delete button wiped json + patched APK | `confirmDelete` deleted the whole folder | now only hides the row (`hidden_<pkg>` in prefs); legacy migration copies instead of moving |
| Dump looks complete but the patch is partial | the dump has 36 entries, the APK has 22 `VMRunner.invoke` call sites | `DexScan.countVmRunnerInvokes` shows "N VMRunner call(s) left" in the result dialog |
| Dumps card: "LicenseCheck only" and no JSON | that app has no PairIP VM (`libpairipcore.so`), only licensecheck | nothing to dump; no patch needed |

### Patch flow

| Error | Cause | Fix |
| --- | --- | --- |
| `Invalid split APK set` | installed app is a single APK (no splits) | `pickApks` asks for the original `.apks`; `runPatch` re-runs with that uri |
| Patch: `FileNotFoundException …/<name>.apk/Temp_Mail_unlocked.apk` | `ApkAnalyzerEngine.patchAndExport` takes an output **directory** | pass `cache/patched_exports` and copy `PatchResult.outputFile` out |
| Smali: "Patch error" same ENOENT | same directory issue | fixed in `SmaliActivity.patchNow` |
| Smali: `+ Select` does nothing | smalifox `Hit.autoChecked` / `selectedAction` are `public final` | `setAccessible(true)` before writing (`SmaliActivity.setBool/setObj`) |
| Smali: native `.so` filter empty, totals wrong, no signature scan | only `report.hits` was rendered | `entries()` merges `hits` + `nativeHits` + `signatureChecks`; chips/counts/select/patch cover all three |
| Smali: native hits show `ElfSoAnalyzer$NativeHit@…` | `toString()` | `describeNativeHit()` reads badge/title/symbolName/soBaseName/locationHint |
| Smali: Installed App picker without icons / stays open after select | plain `setItems` | custom dialog rows with icons, dismissed on click |
| `SoLoaderDSONotFoundError: libpairipcore.so` | the patcher removes the lib; `libhermes.so` / `libreactnative.so` have `DT_NEEDED: libpairipcore.so` and SoLoader loads it | `PairipLibFix.restore` puts the original lib back (from installed splits / `.apks`) |
| Native crash `pc … libpairipcore.so` after restoring the lib | PairIP's own init_array constructors + `JNI_OnLoad` anti-tamper | `PairipLibFix.neutralize`: `DT_INIT_ARRAYSZ = 0`, `JNI_OnLoad` -> `movz w0,#1,lsl 16; movk w0,#6; ret` |
| `UnsatisfiedLinkError: cannot locate symbol "ExecuteProgram"` | removing the lib breaks the `DT_NEEDED` symbol | keep the lib (neutralized) - `ExecuteProgram` export stays |
| White screen, app closes | un-restored `VMRunner.invoke` callers got `null` -> NPE | `VmRunnerStub.stub` replaces their bodies with a default return per return type |
| `dexlib2` missing at compile time | the stubber uses `org.jf.dexlib2.immutable.*` | add the APKEditor jar to `javac -classpath` (at runtime the classes come from `classes3.dex`) |
| `smali_picked.bin` as target name | the picker's temp cache file name | harmless, the report shows the real package name |

### UI / misc

| Error | Cause | Fix |
| --- | --- | --- |
| Folder dialog: no scrolling | dialog content was taller than the screen | content is inside a `ScrollView` |
| Dumps card: "Change JSON Path", "Dump lib", "Patch APK" clipped off the card edge | all three were in one horizontal row (~352dp of content in a 292dp card) | split into two rows: Change JSON Path on its own line, then Open Patched / Dump lib / Patch APK each `layout_weight="1"` |
| Folder dialog: `SecurityException: UID…` when opening an app | a tree-handler app was given a directory URI | `FolderOpener.openHandler`: dir-handler -> dir intent, tree-handler -> `OPEN_DOCUMENT_TREE`, fallback -> launcher intent |
| Folder dialog: many apps missing (MT Manager) | only 2 intent queries were used | queries for dir URI, `OPEN_DOCUMENT_TREE`, `resource/folder`, `GET_CONTENT` + dedupe |
| "All apps" list caused errors | - | removed; only handler apps are listed |
| `Downloads/SmaliHard` report file appears | smalifox `MainActivity` (`saveReportToDownloads`) was still in `classes7.dex` | stripped 76 MainActivity* classes from the dex + manifest entry |
| `Download/com.sivalabs.rmpairip_logcat.txt` appears on every start | BlackBox `BlackBoxCore.startLogcat()` runs `logcat -f <Download>/<pkg>_logcat.txt` at init | `classes2.dex` patched: `BlackBoxCore.startLogcat()` body = `return-void` (our own log is `sivalabs/pairip/rmpairip.log`) |
| Version badge shown in the Smali header | - | removed |
| Location permission dialog on start | added only for the cumta run | removed (`LocationFix` + `requestLocationPermission` deleted) |
| 32-bit: GMS/container not verified | 32-bit native lib is NewBlackbox's (no `init_seccomp`) | the call sits in a catch-all in `BActivityThread`; Smali screen is pure Java and always works |


## 32-bit (armeabi-v7a) support

`rmpairip-1.0.apk` ships **both** ABIs:

- `lib/arm64-v8a/libPairipDumper.so` - the dumper's native lib (BlackBox + PairIP dump hook:
  `VMClassLoaderHook::init`, `DexFileHook::init`, `init_seccomp`, `new_nativeLoad`)
- `lib/armeabi-v7a/libPairipDumper.so` - 32-bit BlackBox native (`libblackbox.so` from
  NewBlackbox 2.0-r1beta, renamed; ELF32 ARM). It has the same BlackBox natives
  (`init`, `hideXposed`, `getCallingUid`, `addIORule`, `enableIO`, `redirectPath`,
  `disableHiddenApi`, `DexFileHook`) except the dumper-only `init_seccomp` - that call sits
  inside a catch-all in `BActivityThread`, so BlackBox still starts on 32-bit.

So the same APK installs and runs on 64-bit and 32-bit (armeabi-v7a) phones. On 32-bit the
PairIP dump hook depends on the 32-bit lib; the Smali Hard screen (pure Java) always works.

`lite/AndroidManifest.xml` is an optional Smali-only manifest (no native lib at all) used for a
standalone 32-bit/any-ABI Smali build.

## Post-patch pipeline (runs automatically after PairipPatcher)

After `PairipPatcher.convertApksToApk(...)` finishes, `ReportsActivity.onDone` runs three
fixes on the patched APK before showing the result dialog:

1. **`PairipLibFix.restore`** - the patcher removes `libpairipcore.so`; some apps still need it
   (`libhermes.so` / `libreactnative.so` have `DT_NEEDED: libpairipcore.so`, and React Native's
   `SoLoader` loads it in `Application.onCreate` -> `SoLoaderDSONotFoundError`). The lib is read
   back from the installed app's `sourceDir` + `splitSourceDirs` (the lib sits in
   `split_config.arm64_v8a.apk`) or from the picked `.apks` bundle.
2. **`PairipLibFix.neutralize`** - the original lib runs anti-tamper code from its 7
   `init_array` constructors and `JNI_OnLoad` (SIGSEGV on a re-signed APK). The ELF is patched:
   `DT_INIT_ARRAYSZ = 0` and `JNI_OnLoad` is rewritten to `movz w0,#1,lsl 16; movk w0,#6; ret`
   (returns `JNI_VERSION_1_6` at once). Its exports (`ExecuteProgram`) stay so the app libs still
   resolve them.
3. **`VmRunnerStub.stub`** - methods that still call `com.pairip.VMRunner.invoke` (their class
   was not in the dump JSON) get their body replaced with a default return for the return type
   (void -> return-void, int/boolean -> 0, object -> null, wide -> 0L). Uses the bundled dexlib2
   (`org.jf.dexlib2.immutable.*` in `classes3.dex`) - sjshb57 Pairip-Patches style.

`DexScan.countVmRunnerInvokes(apk)` then counts the remaining `VMRunner.invoke` call sites and
the result dialog shows "PairIP: N VMRunner call(s) left un-restored" (0 = complete).

Also: `UninstallCleanupReceiver` was removed - nothing in the app deletes `pairip_dump.json`
or the patched APK anymore (the Dumps trash button only hides the row, legacy migration copies
instead of moving).


## Recent additions (post-patch pipeline + UX)

- **Permission guard** - `ManifestCleanup.ensureInternet`: a patched manifest that lost
  `android.permission.INTERNET` gets it back (RevenueCat's `PurchasesFactory.hasPermission` ->
  `checkCallingOrSelfPermission` throws "Purchases requires INTERNET permission." otherwise).
- **Crash logger** - `RmApp.installCrashLogger()` writes uncaught exceptions of the virtual app
  (`CRASH <thread>: <exception>` + frames) into `rmpairip.log`. A native crash (SIGSEGV) leaves
  no line - the container app died in native code.
- **Dump path fix** - the dumper writes `/storage/emulated/0/Pairip/<pkg>/pairip_dump.json`;
  `dumpEntries()` now reads that legacy path too and copies it to `sivalabs/pairip/<pkg>/`
  (before, every auto-dump round said `entries=0` even though the JSON was there).
- **Dump resume** - the pending package is kept in prefs; after a native crash kills the process
  the queue continues on the next start (max 3 restarts, log `resume dump after restart: <pkg>`).
- **Root phone needed** - a dump that ends with 0 entries on a 64-bit phone marks the row
  `PairIP VM · root phone needed` (prefs `rootneed`) and shows a dialog: the app's PairIP
  anti-tamper kills the container, a rooted phone + Frida capture is needed.
- **Fresh install cleanup** - a reinstall wipes our prefs, so on the first start the old
  `rmpairip.log` is cleared and a dialog offers to delete the old `/storage/emulated/0/sivalabs/`
  folder (dumps + patched APKs). Uninstall-time cleanup is impossible without root.
- **Dumps Delete pill** - removes the row from the list only (JSON + patched APK stay on disk);
  a hidden row returns when a newer dump is written.
- **BlackBox logcat stub** - `BlackBoxCore.startLogcat()` in `classes2.dex` is `return-void`
  (it wrote `Download/com.sivalabs.rmpairip_logcat.txt` on every start).
- **ELF32 neutralize** - `PairipLibFix.neutralize` handles armeabi-v7a too: `DT_INIT_ARRAYSZ = 0`
  and an ARM/Thumb `JNI_OnLoad` stub (`movw r0,#6; movt r0,#1; bx lr`).
- **Large heap** - `android:largeHeap="true"` + GC between dexes: the in-app dexlib2 rewrite
  (`VmRunnerStub`) OOMed on a 12k-class APK with the 256 MB heap.
- **Manifest cleanup** - `ManifestCleanup.clean` drops dangling `com.pairip.licensecheck.*`
  components after the patch (sjshb57 Pairip-Patches step).


## Frida bypass for PairIP anti-tamper (REMOVED - see note)

`assets/pairip_bypass.js` is bundled from "Bypassing Pairip VM Protection on Android"
(Farman Ullah Marwat, Medium). It is exported to `/storage/emulated/0/sivalabs/frida/` by the
Frida pill -> **Export files** together with `capture_pairip.py` and `junk_classes_<pkg>.txt`.

What it does (attach AFTER the app is fully loaded - never spawn: PairIP's init runs in
`CoreComponentFactory.<clinit>` before `attachBaseContext`):

- blocks the termination paths: `tgkill` (SIGRTMIN+2), `kill`, `raise` -> no-op
- finds PairIP's own `SVC #0` syscall wrapper in `libpairipcore.so` (scan for `0xD4000001`) and
  redirects its `openat` of `/proc/self/maps` and `/proc/self/status` to sanitized copies
  (frida/gum lines stripped, refreshed every 3 s)
- exception handler that patches newly discovered crash points with NOP

Termux (phone only, rooted):
```
pip install frida==16.7.19
cd /storage/emulated/0/sivalabs/frida
frida -H 127.0.0.1:27043 -F <pkg> -l pairip_bypass.js      # terminal 1
python capture_pairip.py -H 127.0.0.1:27043 -p <pkg> -c junk_classes_<pkg>.txt -o pairip.json
```
Then copy `pairip.json` to `sivalabs/pairip/<pkg>/pairip_dump.json` and use Dumps -> Patch APK.


### Frida logic removed

The Frida pill / frida-server asset / capture_pairip.py / pairip_bypass.js were removed
(commit "refactor: remove the Frida logic"). Reason: there is no frida Python wheel for
Android 32-bit (armv7) - `pip install frida==16.7.19` fails to build on Termux arm32 - so the
Frida path could not work on the 32-bit device it was added for.

32-bit dump now uses the bundled **PairipJNI self-dumper** (`libpairipjni.so`, armeabi-v7a +
arm64-v8a + x86/x86_64 builds): loaded in our process, it polls until the PairIP VM populates
the junk classes and writes a json to `/storage/emulated/0/MT2/dictionary/`;
`PairipJniDump.collect()` copies the newest file to `sivalabs/pairip/<pkg>/pairip_dump.json`.
`JunkClasses` keeps the junk class name scan (used by JavaDump).


## Alternative approach: Reseam + identity-crisis (signature spoofing, keep the PairIP VM)

Another community method for PairIP apps (not used by this app yet - recorded for reference):

- **Reseam** (reseam.app, github.com/Reseam/reseam) applies community patch bundles and
  signs the result. **identity-crisis** (MadKarma) is a bundle that "shows re-signed apps
  their original signature and removes Pairip" with these patches:
  - `identityCrisis` - spoof the original signature (also for reflection / JNI checks)
  - `spoofApkFileAccess` - ships the original APK files as deltas and redirects the app's
    APK reads to them (patch the APKs as the store distributes them - merged or re-signed
    APKs are rejected)
  - `removePairip` - remove the PairIP VM (option `killVM`, `spoofInstaller`)
  - `pairipVmIntegrity` - keep the PairIP VM running and feed it the original APK files so
    its integrity check passes after re-signing
- Termux flow (reseam-pairip): extract the reseam-pairip zip into
  `~/.local/share/reseam-pairip`, replace `patched.der` / `patched.pk8` with your keystore,
  import `reseam-signing.p12` (password 12345678) into Reseam Manager's signing keys.
  Then: extract the Play APKs (original) -> patch with identity-crisis -> baseline APKs ->
  edit base.apk -> `python finalize-pairip-apks.py --original original.apks --baseline
  baseline.apks --edited-base base-edited.apk -o app-final.apks` -> install `final.apks`
  as a bundle only (do not merge).
- Reseam Manager accepts ECDSA P-256 keys for the p12; otherwise generate DER key + PK8.
- Difference from this app: our pipeline merges the .apks and translates the VMRunner
  calls (dump JSON) + neutralizes libpairipcore; the Reseam path keeps the VM alive and
  spoofs the signature instead.
