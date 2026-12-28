# RemovePairip

**SivaLabs RM PairIP** — Android app (`com.sivalabs.rmpairip`) for the PairIP pipeline:
list PairIP apps, install/uninstall GMS in the BlackBox container, dump and patch.

> Use only on apps you own or are authorised to modify.

## What the app does

- Lists PairIP apps on the phone (application class `com.pairip.application.Application`)
- Row tap: launches the app inside the BlackBox container (headless) → the dump hook writes `pairip_dump.json`
- **Install / Remove**: `BlackBoxCore.installPackageAsUser` / `uninstallPackageAsUser`
- **Uninstall GMS / Install GMS**: `GmsCore.installGApps` / `uninstallGApps` / `isInstalledGoogleService`
- **Dumps** screen: reads `sivalabs/pairip/<package>/pairip_dump.json` (legacy `/Pairip/` also read)
  - **Edit JSON Path** — change the dump path
  - **Patch** — `PairipPatcher.convertApksToApk(pkg, null, out, json, ctx, cb)` → `sivalabs/pairip/<pkg>/<pkg>_patched.apk`
- **Lib check** — native `.so` DT_NEEDED (libpairipcore.so) check

## Structure

```text
RemovePairip/
├── app/
│   ├── build.gradle.kts
│   ├── libs/dex/                 classes2..5.dex (BlackBox Reborn, PairIP patcher, dump, deps)
│   └── src/main/
│       ├── AndroidManifest.xml
│       ├── assets/restoreMethod.dex
│       ├── java/com/sivalabs/rmpairip/
│       │   ├── MainActivity.java         PairIP app list, GMS pill, Dumps pill, launch/install/remove
│       │   ├── ReportsActivity.java      Dumps screen: Edit JSON Path + Patch
│       │   ├── ReportDetailActivity.java APK inspection report + PairIP card
│       │   ├── InspectorEngine.java      APK report (manifest, dex, libs, permissions, signature)
│       │   ├── ApkLogic.java             PairIP detect + lib patch (donor)
│       │   ├── Elf.java / ElfParser.java DT_NEEDED parser
│       │   ├── ZipWriter.java            aligned zip writer
│       │   ├── ApkProvider.java          content:// for install
│       │   └── RmApp.java
│       ├── jniLibs/arm64-v8a/libblackbox.so
│       └── res/ ...
├── build.gradle.kts
├── gradle.properties
└── settings.gradle.kts
```

## Third-party parts bundled in `app/libs/dex` + `jniLibs`

- **BlackBox Reborn v2.1.0** (Android 14–17 compatible fork of NewBlackBox) — `classes2.dex`, `libblackbox.so`
- **PairIP patcher** (`PairipPatcher`, `DexPatcher/Translation`, dexlib2, reandroid, guava) — `classes3.dex`
- **Dump hook** (`BoxApplication`, `DumpManager`, lsparanoid) — `classes4.dex`
- **Support libs** (`black/*` fake framework, org.jf.util, weishu reflection, androidx concurrent) — `classes5.dex`

## Version

`versionCode 1`, `versionName 1.0`.
