# RemovePairip — Complete Guide

App: **SivaLabs RM PairIP** (`com.sivalabs.rmpairip`) · version 1.0 (versionCode 1)
One APK for 64-bit phones, 32-bit phones and x86/x86_64 emulators.

> Use only on apps you own or are authorised to modify.

---

## 1. Install

1. Install `rmpairip-1.0.apk`.
2. First launch: allow **All files access** (dumps go to `/storage/emulated/0/sivalabs/pairip/<pkg>/`).
3. The main list shows only **PairIP apps**:
   - **PairIP VM** — has `libpairipcore.so` → dumpable + patchable
   - **LicenseCheck only** — only the LicenseCheck classes → nothing to dump

## 2. Two ways to get the dump JSON (`pairip_dump.json`)

### A. Container dump (ARM phones, 64-bit)
1. Row → **Install** (installs the app into the BlackBox container).
2. **Tap the row** → the app launches in the container, the dump hook writes the JSON.
3. **Dumps** → the package appears. If entries = 0 the app's anti-tamper killed the container
   (PairIP emulator/root checks).

### B. Dump lib inject (works on 32-bit, x86_64 emulator, rooted phones)
The app adds `System.loadLibrary("PairipDumper")` + `lib/<abi>/libPairipDumper.so`
(PairipJNI self-dumper) to the target's base apk and re-signs the splits.
1. **Dumps** → card → **Dump lib** → pick the original `.apks` / `.xapk` (or use the installed app).
2. Output: `<pkg>_dumplib.apk`.
3. **Rooted**: tap **Install & Run** → su uninstall → su install → launch → 20 s → collect.
   **Not rooted**: install the apk with the signature check disabled (CorePatch / LSPatch),
   open the app, let it run, come back and tap the row.
4. The dump lands in `/storage/emulated/0/MT2/dictionary/*.json` and is collected into
   `sivalabs/pairip/<pkg>/pairip_dump.json` (only a dump written after the launch counts).

## 3. Patch

1. **Dumps** → card → **Patch APK** → choose the original `.apks` (or long-press Patch).
2. The full-screen loading overlay shows each step.
3. Pipeline: PairIP translation (dump JSON) → libpairipcore restore + neutralize → VmRunner stub
   → manifest cleanup + Application name restore → `res/xml/splits0.xml` removal → LicenseCheck
   signature/paywall stub → extracted-method restore → pairip class cleanup → **sign** (v2/v3).
4. Result dialog:
   - **root phone** → **Install** (su `pm install -r`)
   - **unroot** → **Open Location** → uninstall the original app, then install
     `<pkg>_patched_signed.apk` manually
5. Output files: `sivalabs/pairip/<pkg>/<pkg>_patched.apk` (unsigned) and
   `…_patched_signed.apk`.

## 4. The rest of the UI

| Control | What it does |
|---|---|
| **Pick File** | pick `.apks`/`.xapk`/`.apk` → install it on the phone (base + all splits, original signatures) |
| **Smali Hard** | smali analysis screen: native + signature hits, patch & export |
| **Merge APK** | merge a bundle into one APK (for LicenseCheck-only apps) |
| **Log** | app log (`rmpairip.log`), copy / clear |
| **Theme** | dark / light |
| **Delete** (Dumps) | hides the row (the files stay on disk) |
| **Change JSON Path** | use a different `pairip_dump.json` for a package |
| **Open Patched** | opens the patched APK / its folder |
| **Root: rooted / not rooted** | root checker line under the title |

## 5. Requirements per path

| Path | Needs |
|---|---|
| Container dump | ARM device (arm64 best), no root |
| Dump lib inject + auto install | **root** (su) — otherwise install manually with signature check disabled |
| Patch + sign | nothing (works unrooted) |
| Install patched | root (auto) or manual install after uninstalling the original |

## 6. Troubleshooting

| Symptom | Cause / fix |
|---|---|
| `entries=0` after the container run | PairIP anti-tamper killed the container → use the Dump lib inject path |
| "Root phone needed" / "Root device needed" | the phone is not rooted and the path needs su |
| "Root: not rooted" on a rooted phone | the su prompt was not answered (Magisk / KernelSU) — allow it |
| Patch dialog: "N VMRunner call(s) left" | the dump JSON was incomplete → dump again |
| App crashes right after install | signature/paywall stub or manifest — check the log; try patching again |
| "Invalid split APK set" | the app is installed as a single APK → pick the `.apks` file |
| "Not an APK or .apks bundle" | the picked file is not a zip of apks / apk |
| Install failed | the dialog shows the full `pm` output; the original app is restored automatically |
| Old files after reinstall | the cleanup dialog runs once the storage permission is granted |

## 7. Where things are stored

```
/storage/emulated/0/sivalabs/pairip/<pkg>/pairip_dump.json
/storage/emulated/0/sivalabs/pairip/<pkg>/<pkg>_patched.apk
/storage/emulated/0/sivalabs/pairip/<pkg>/<pkg>_patched_signed.apk
/storage/emulated/0/sivalabs/pairip/<pkg>/<pkg>_dumplib.apk
/storage/emulated/0/sivalabs/pairip/rmpairip.log
/storage/emulated/0/MT2/dictionary/*.json      (PairipJNI self-dumper output)
/storage/emulated/0/Pairip/<pkg>/              (legacy dumper output)
```

Dumps and patched APKs are never deleted automatically.

## 8. Build from source

No Gradle needed:
```
aapt2 compile --dir res -o compiled.zip
aapt2 link -o base.apk -I android.jar --manifest AndroidManifest.xml compiled.zip -A assets \
      --java gen --min-sdk-version 26 --target-sdk-version 34 --version-code 1 --version-name 1.0
javac -source 17 -target 17 -classpath android.jar:apksig.jar:APKEditor-1.4.9.jar -d classes \
      $(find app/src/main/java -name '*.java') gen/com/sivalabs/rmpairip/R.java
d8 --lib android.jar --min-api 26 --output dex classes/… apksig classes
# add classes2..7.dex (app/libs/dex) + lib/<abi>/*.so, then:
zipalign -p 4 unsigned.apk aligned.apk && apksigner sign --ks debug.keystore --out rmpairip-1.0.apk aligned.apk
```

## 9. Legal

PairIP is a protection layer shipped with some Play apps. This tool is for research and for
apps you own or are authorised to modify. Do not use it on other people's software.
