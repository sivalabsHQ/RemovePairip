# RemovePairip — Architecture

Package: `com.sivalabs.rmpairip` · versionCode 1 / versionName 1.0 · minSdk 26 · targetSdk 34
Gradle-less build: `aapt2` → `javac` → `d8` → `zipalign` → `apksigner` (debug key).

## 1. What the app does

A phone-side tool for **PairIP** (Google Play's automatic integrity protection):

1. lists the installed apps whose application class is `com.pairip.application.Application`
   or that ship `libpairipcore.so` (kind **PairIP VM**) or the LicenseCheck classes only
   (kind **LicenseCheck only**);
2. dumps the PairIP VM state to `pairip_dump.json` — via the BlackBox container (native dump
   hook, arm64/armv7) or the bundled **PairipJNI self-dumper** (`libpairipjni.so`, 4 ABIs);
3. patches an `.apks` / `.xapk` / `.apkm` bundle with the dump JSON, signs it in-app
   (apksig v2/v3) and installs it (su or manual).

## 2. Modules (app/src/main/java/com/sivalabs/rmpairip)

### App shell
| File | Role |
|---|---|
| `RmApp` | `Application` (extends the dumper's `BoxApplication`). Container init wrapped in try/catch (x86 emulator), logs ABI/class/sdk/page size/libs, `RootCheck.warmUp()` (main process only), `JavaDump.install`, `PairipJniDump.load`, crash logger, dump re-save on a background HandlerThread. |
| `MainActivity` | PairIP list, Pick File (install on phone via `PackageInstaller` session), container launch + auto dump queue, dump-lib inject, theme toggle, log pill, fresh-install cleanup, root status. |
| `ReportsActivity` | Dumps list (cached entry counts / patched path), Patch APK flow, Dump lib inject flow, post-patch dialog (auto sign + install), folder dialog (file manager chooser). |
| `SmaliActivity` | Smali Hard screen: native + signature hits, patch & export. |
| `Theme` | dark/light theme (SharedPreferences `ui_theme`). |

### ABI / device logic
| File | Role |
|---|---|
| `RmApp.abiOrder()` | **exactly `Build.SUPPORTED_ABIS`** (device order, no invented fallbacks). |
| `RmApp.abiClass()` | `"arm64" | "arm32" | "x86_64" | "x86"` from the ABI the APK was installed with. |
| `RmApp.isArm64/isArm32/isX86Device` | device class helpers used by every branch. |
| `RmApp.containerLibPresent` | `libPairipDumper.so` present for the device ABI order → container path, else Dump lib inject path. |
| `RmApp.libsSummary` | startup log of which native libs exist per ABI (`dump=Y/N, jni=Y/N`). |

Native libs bundled in one APK:

```
lib/arm64-v8a/libPairipDumper.so + libpairipjni.so     (64-bit phone)
lib/armeabi-v7a/libPairipDumper.so + libpairipjni.so   (32-bit phone)
lib/x86/libpairipjni.so                                (x86 emulator)
lib/x86_64/libpairipjni.so                             (x86_64 emulator)
```

`libPairipDumper.so` (BlackBox container + dump hook) exists for ARM only; x86/x86_64 use the
Dump lib inject path (PairipJNI has all 4 ABIs).

### Dump
| File | Role |
|---|---|
| `JavaDump` | lifecycle-callback dump: loads the junk classes and writes `pairip_dump.json`. |
| `JunkClasses` | junk-class scan (public, superclass Object, no methods, static String / reflect Method fields) — dexlib2, dex order `classes.dex, classes2.dex …` (`DexScan.dexNames`). |
| `PairipJniDump` | loads `libpairipjni.so`, `collect(ctx, pkg)` copies the newest dump written **after `mark()`** (launch timestamp) and prefers the package name; scans `/sdcard/MT2/dictionary` + the app's `files/dictionary` (also via root `stat`/`cat`). |
| `DumpLibBundle` | from an `.apks` bundle (or the installed app's base + splits) → copies parts, picks the base (`base.apk` → `base-*.apk` → largest non-config), injects, re-signs every split. |
| `DumpLibInject` | smali injection: `System.loadLibrary("PairipDumper")` prepended to an existing method of `com.pairip.application.Application` (`<clinit>` / `attachBaseContext` / `onCreate` / `<init>`), using a **local register** (register count unchanged) and shifting try/catch addresses by the injected code size; adds `lib/<abi>/libPairipDumper.so` (STORED, page aligned) **only for the ABIs the APK already ships**; stubs the LicenseCheck signature check + paywall. |
| `RootShell` | `su -c` runner with a 30 s timeout and a latch-based reader; install/uninstall/launch/force-stop, `installMultiple` via `pm install-create/write/commit`. |
| `RootCheck` | `su -c id` probe: cached, never blocks the UI thread (`isRooted()` returns the cached value; `isRootedBlocking()` for background threads; `warmUp()` one probe at a time). |

### Patch pipeline (ReportsActivity.runPatch → onDone)
```
PairipPatcher (dump JSON translation, from the dumper dexes)
  → PairipLibFix.restore   (libpairipcore.so back from the installed app / bundle, all ABIs, STORED)
  → PairipLibFix.neutralize (ELF64 + ELF32: DT_INIT_ARRAYSZ = 0, JNI_OnLoad → JNI_VERSION_1_6;
                             patches a copy, returns the original on failure)
  → VmRunnerStub           (stub every method that still calls VMRunner.invoke; ClassDef wrapper)
  → ManifestCleanup.clean  (remove dangling com.pairip.licensecheck components)
  → ManifestCleanup.ensureInternet
  → ManifestCleanup.fixPairipManifest (restore the original Application name, drop com.pairip.*
                             components + appComponentFactory / backupAgent)
  → ManifestCleanup.removePairipResources (res/xml/splits0.xml)
  → LicenseCheckStub       (stub "Apk signature is invalid." / "PAYWALL_INTENT" / market:// )
  → ExtractedMethodRestore (<Main>$cN helper → stub method, helper dropped only if fully moved
                             and unreferenced)
  → PairipClassCleanup     (delete unreferenced com.pairip.* classes; detects the
                             com.aantik.vmrunnerlogger variant)
  → ApkSignerUtil.sign     (apksig v2/v3 with the bundled debug key → <pkg>_patched_signed.apk)
  → result dialog: Install (root, su pm install -r) or Open Location (manual install)
```

### Files / helpers
| File | Role |
|---|---|
| `ApkFiles` | atomic replace (`Files.move`), `replaceCopy` (`.new` + move), `readEntry` (closes the zip stream). |
| `ZipWriter` | minimal zip writer: STORED entries get size + crc, 0xD935 alignment extra (alignment = 16 KB, power of two), valid DOS date. |
| `ApkSignerUtil` | apksig (`com.android.apksig`) v2/v3 signing with `assets/sign_key.der` + `sign_cert.der`. |
| `DexScan` | `dexNames` / `dexIndex` / `sortDexMap` (dex order), `countVmRunnerInvokes` (dexlib2). |
| `ManifestCleanup` | manifest / resource cleanups (reandroid). |
| `Elf`, `ElfParser` | ELF32/ELF64 header, PT_LOAD mapping, DT_NEEDED. |
| `AppLog` | file log `/storage/emulated/0/sivalabs/pairip/rmpairip.log` (falls back to the app files dir), 2 MB cap, `read()` shows both copies. |
| `FolderOpener`, `ApkProvider` | open a folder in a file manager / share a file. |
| `BroadcastFix`, `ConnectivityFix` | container compatibility fixes. |
| `Theme`, layouts, drawables | glass UI, dark/light. |

## 3. Data locations

```
/storage/emulated/0/sivalabs/pairip/<pkg>/pairip_dump.json      dump JSON
/storage/emulated/0/sivalabs/pairip/<pkg>/<pkg>_patched.apk     patched (unsigned)
/storage/emulated/0/sivalabs/pairip/<pkg>/<pkg>_patched_signed.apk
/storage/emulated/0/sivalabs/pairip/<pkg>/<pkg>_dumplib.apk     dump-lib injected
/storage/emulated/0/sivalabs/pairip/rmpairip.log                app log
/storage/emulated/0/MT2/dictionary/*.json                       PairipJNI self-dumper output
/storage/emulated/0/Pairip/<pkg>/                               legacy dumper output (migrated, copied)
```

Nothing is deleted automatically: dumps and patched APKs stay until the user deletes them
(the Dumps **Delete** pill only hides the row). A fresh install offers to clean the old folders
once the storage permission is granted.

## 4. Dex packs (app/libs/dex)

`classes2` BlackBox container · `classes3` PairipPatcher/dexlib2/reandroid · `classes4`
BoxApplication/DumpManager · `classes5` black/* + org.jf.util · `classes6` androidx/kotlin ·
`classes7` smalifox engine (stripped). Assets: `pairipjni/*.so` (4 ABIs), `sign_key.der`,
`sign_cert.der`, `restoreMethod.dex`, `sigkiller.dex`, `empty.jar`, `junit.jar`.

## 5. Compatibility notes

- Android 17 / 18: targetSdk 34, only version-guarded APIs (>=30 storage, >=33 receiver).
  Startup log prints `sdk=<SDK_INT> page=<KB>KB`; zip entries are 16 KB aligned so 16 KB-page
  devices (Android 15+) can map the `.so` files.
- x86_64 emulator (BlueStacks / AVD): no container lib → Dump lib inject path; container init
  failure is caught so the app stays usable.
- Two install modes: **unroot** (signed APK + folder shown; uninstall the original, install
  manually) and **root** (automatic install / install & run).
