# RemovePairip — SivaLabs RM PairIP

Android app (`com.sivalabs.rmpairip`) for the PairIP pipeline: list PairIP apps, run them in
the BlackBox container, dump `pairip_dump.json`, patch an APK from its `.apks` bundle.

> Use only on apps you own or are authorised to modify.

## Screens

### Main screen (`MainActivity`)
- Header: app name + **Dark Theme / Light Theme** toggle (theme attrs `?attr/cText` … , saved in prefs)
- Pills: **Install/Remove GMS** (BlackBox GmsCore) · **Dumps** · **Pick File**
- PairIP app list (apps with `com.pairip.application.Application`): **Install / Uninstall** (BlackBox
  container) and row tap = launch in container (`BPackageManager.getLaunchIntentForPackage` →
  `BlackBoxCore.startActivity`, fallback to the APK's first activity)
- **Pick File** → `.apks/.apkm/.xapk/.apk` → dialog: **Dump JSON (Container)** / **Patch APK**
  - Dump: extracts the bundle, installs the original `base.apk` (signature kept), copies the split
    `.so` files into `BEnvironment.getAppLibDir(pkg)` **and** `BEnvironment.getDataLibDir(pkg, 0)`,
    launches, then shows the **Container log** dialog (Copy button) 8 s later and a
    "Dump JSON ready / No dump JSON yet" toast 9 s later
  - Patch: `PairipPatcher.convertApksToApk(null, uri, out, json, ctx, cb)` with the existing dump JSON

### Dumps screen (`ReportsActivity`)
- Lists `sivalabs/pairip/<pkg>/pairip_dump.json` (legacy `/Pairip/` is migrated on load)
- **Change JSON Path** · **Patch APK** (long-press = pick the `.apks` directly) · delete
- Full-screen glass **loading overlay** (spinner, step text, progress bar, %)
- Result dialog: **Open Location** (file manager) / **Close**

## Fixes carried in the app code

- `Theme.java` — dark/light theme switch + theme-attribute colours
- `ConnectivityFix.java` — wraps BlackBox `IConnectivityManagerProxy.getNetworkInfoForUid` with a
  fallback NetworkInfo (Android 14/16 `SecurityException`)
- `RmApp.java` — extends the dumper's `BoxApplication`; installs the connectivity fix and deletes a
  corrupt `BEnvironment.getSharedUserConf()` once
- `MainActivity` — container install/launch, split `.so` copy to both lib dirs, container log capture
  (`logcat -d -t <launch time>`), dump-ready check

## Bundled parts (`app/libs/dex`, `app/src/main/jniLibs`)

- `classes2.dex` — BlackBox (dumper's build, includes the dump hook hooks)
- `classes3.dex` — PairIP patcher (PairipPatcher, DexPatcher/Translation, dexlib2, reandroid, guava)
- `classes4.dex` — dump hook (BoxApplication, DumpManager, lsparanoid)
- `classes5.dex` — `black/*` fake framework + org.jf.util + weishu reflection + androidx.concurrent
- `classes6.dex` — androidx + kotlin + kotlinx
- `lib/arm64-v8a/libPairipDumper.so` — BlackBox native lib with the dump hook

## Version

`versionCode 1`, `versionName 1.0`.
