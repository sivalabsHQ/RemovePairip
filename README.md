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

## Troubleshooting

| Symptom | Cause / fix |
| --- | --- |
| `Parser apk error` on install | The APK is unsigned/modified — install the original file (Install on Phone keeps the original signature) |
| `Invalid split APK set` when patching | The installed app has a single APK — the picker asks for the original `.apks` |
| `ProxyActivity` NPE (`getApplication()` null) | The virtual app's Application failed to start — usually the split `.so` files are missing; use Pick File → Install on Phone, then Install (container) |
| `libpairipcore.so` SIGSEGV | PairIP's own anti-tamper: it kills the process when the environment is modified (container hooks, missing splits, repackaged APK) |
| Dumps screen empty | No `pairip_dump.json` in `sivalabs/pairip/<pkg>/` yet — run the dump flow first |
| App shows "LicenseCheck only" and no dump JSON | That app uses PairIP LicenseCheck without the VM — there is nothing to dump and no patch needed |
| GMS crashes with `INTERACT_ACROSS_USERS` / `ACCESS_FINE_LOCATION` | Handled by `BroadcastFix` / `LocationFix` + the runtime location permission request |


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
