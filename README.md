# RemovePairip

**SivaLabs Reverse Engineering Lab** — a small Linux lab and CLI for the PairIP
pipeline: merge a split APK bundle, dump its `pairip.json`, then patch the APK
with `Pairip.jar`.

Built around three Java tools (Pairip, RePairip, APKEditor), wrapped in one
bash CLI (`relab`) and a GitHub Actions workflow.

> Use only on apps you own or are authorised to modify.

## Tools

| Tool | Jar | Version | Role |
| --- | --- | --- | --- |
| Pairip | `tools/Pairip.jar` | 1.3.10 | Patches the APK (`-i`, `-o`, `-t`) and bypasses the PairIP checks |
| RePairip | `tools/RePairip-v2.9.20.jar` | 2.9.20 | Dumps `pairip.json` from an APK and builds a patched copy |
| APKEditor | `tools/APKEditor-1.4.9.jar` | 1.4.9 | Merges split APKs (`.apks`, `.apkm`, `.xapk`, or a folder) |

## Wrappers

| Wrapper | Runs |
| --- | --- |
| `bin/pairip` | `java -jar tools/Pairip.jar "$@"` |
| `bin/repairip` | `java -jar tools/RePairip-v2.9.20.jar "$@"` |
| `bin/apkeditor` | `java -jar tools/APKEditor-1.4.9.jar "$@"` |
| `bin/relab` | Lab CLI: `doctor`, `merge`, `dump`, `patch`, `all`, `help` |

Each wrapper finds the lab root from its own path and uses `$JAVA_HOME/bin/java`,
then the bundled `jdk/bin/java`, then `java` from `PATH`.

## Requirements

- Linux x86_64
- `bash`, `curl`, `tar`, `python3` (3.12 for the venv)
- Network access to download Temurin JDK 17 (and RePairip/APKEditor if missing)
- `tools/Pairip.jar` in place (it ships with the repo and is not downloaded)

## Setup

```bash
bash setup-lab.sh     # rebuilds venv, downloads JDK 17 + tools, creates bin/ wrappers
source env.sh         # exports LAB, LAB_DIR, JAVA_HOME, VIRTUAL_ENV, adds bin/ to PATH
relab doctor
```

`setup-lab.sh` is safe to re-run: a step is skipped when its output already exists.
`env.sh` sets `LAB="SivaLabs Reverse Engineering Lab"`, exports `LAB_DIR`,
`JAVA_HOME` (bundled `jdk/`) and `VIRTUAL_ENV` (`venv/`), activates the venv and
puts `bin/` and `jdk/bin/` on `PATH`.

## Usage

```bash
source env.sh

relab doctor
relab merge app.apks -o work/merged.apk
relab dump work/merged.apk
relab patch work/merged.apk -t work/pairip.json -o work/out

# or the whole pipeline in one command
relab all app.apks -o work/out

# native libs: who needs libpairipcore.so, and donor replacement
relab libs work/out/merged_pairip.apk
relab libs work/out/merged_pairip.apk --donor rebuilt.apk -o work/out/fixed.apk
```

Typical output lands in `work/`:

- `work/merged.apk` — merged single APK
- `work/pairip.json` — dumped PairIP map
- `work/out/*_pairip.apk` — patched APK (Pairip.jar writes `<name>_pairip.apk`)

## CLI reference

| Command | Description |
| --- | --- |
| `relab doctor` | Checks Java 17+, the three jars, the venv and a writable `work/` dir. Exits non-zero on a failed check. |
| `relab merge <apks\|dir> [-o out.apk]` | Merges split APKs with APKEditor. Default output `work/merged.apk`. |
| `relab dump <apk>` | Runs RePairip on the APK; writes `pairip.json` next to it. |
| `relab patch <apk> [-t pairip.json] [-o outdir]` | Runs Pairip.jar on the APK. Default outdir `work/out`. |
| `relab all <apks\|dir> [-t pairip.json] [-o outdir]` | `merge` (skipped for a `.apk` input) → `dump` → `patch`. |
| `relab libs <apk>` | Lists native `.so` libs (from `lib/<abi>/`), their `DT_NEEDED` deps, and which ones link `libpairipcore.so`. |
| `relab libs <apk> --donor <built.apk> [-o out.apk]` | Replaces the apk's libs with the donor's same-name libs (and adds donor-only libs), keeping them stored + 4096-aligned. Default out `<apk>_libs.apk`. |
| `relab help` | Usage text. |

Raw tool options:

```text
Pairip.jar   -i, --input=<path>   input apk
             -o, --output=<path>  output dir
             -t, --translate=<path> translate file (pairip.json)
             --version

RePairip     java -jar RePairip-v2.9.20.jar <input.apk>
             (writes pairip.json beside the input, then <name>_patched.apk)

APKEditor    java -jar APKEditor-1.4.9.jar m -i <input> -o <output.apk> [-f]
```

## Native libs

PairIP ships `lib/<abi>/libpairipcore.so` and some SDK libraries are linked
against it. If a patch (or a manual delete) removes `libpairipcore.so`, those
libs fail to load:

```text
java.lang.UnsatisfiedLinkError: dlopen failed: library "libpairipcore.so" not found:
needed by /data/data/<pkg>/app_lib/libripe-android.so
```

`relab libs` reads each `.so`'s ELF `DT_NEEDED` table (pure Python, no readelf)
and reports who needs `libpairipcore.so`. The fix is the same one the
LingoDeer video used: build an app with the same SDK versions (for example
`app.rive:rive-android:9.6.5`, `com.microsoft.cognitiveservices.speech:client-sdk:1.44.0`)
so you get clean `.so` files without the PairIP dependency, then swap them in:

```bash
relab libs work/out/merged_pairip.apk                     # who links libpairipcore.so
relab libs work/out/merged_pairip.apk --donor rebuilt.apk -o work/out/fixed.apk
```

What `--donor` does:

- matches by exact `lib/<abi>/<name>.so` path, else by basename inside the same abi dir
- adds donor-only libs (e.g. `libmmkv.so`) for abi dirs the apk already has
- writes libs stored + aligned to 4096 (`extractNativeLibs=false` safe)
- copies entries even when a dex CRC in the header is stale (Pairip.jar does that)
- prints what was replaced/added and who still links `libpairipcore.so`
- the output apk is unsigned — sign it (MT Manager or apksigner) before installing

## GitHub Actions

Workflow: `.github/workflows/sivalabs-pairip-build.yml` (manual, `workflow_dispatch`).

| Input | Required | Description |
| --- | --- | --- |
| `apks_path` | yes | APKs bundle in the repo (`.apks`/`.apkm`/`.xapk` file or split folder), e.g. `input/app.apks` |
| `translate` | no | Path to a `pairip.json` passed to `Pairip.jar -t`; leave empty to skip |

The job runs on `ubuntu-latest`:

1. `actions/checkout@v4`
2. `actions/setup-java@v4` (temurin, Java 17)
3. `source env.sh` — `relab doctor`
4. `relab merge <apks_path> -o work/merged.apk`
5. `relab patch work/merged.apk [-t <translate>] -o work/out`
6. `actions/upload-artifact@v4` — artifact `patched-apk`, path `work/out/**`, `retention-days: 3`

The jars live in `tools/`, so CI needs no download step.

## Structure

```text
RemovePairip/
├── .github/
│   └── workflows/
│       └── sivalabs-pairip-build.yml
├── app/                          Android app (com.sivalabs.rmpairip)
│   ├── build.gradle.kts
│   └── src/main/
│       ├── AndroidManifest.xml
│       ├── java/com/sivalabs/rmpairip/MainActivity.java
│       └── res/values/strings.xml
├── bin/
│   ├── apkeditor
│   ├── pairip
│   ├── relab
│   └── repairip
├── input/
│   ├── .gitkeep
│   └── pairip_dump.json
├── tools/
│   ├── APKEditor-1.4.9.jar
│   ├── Pairip.jar
│   └── RePairip-v2.9.20.jar
├── .gitignore
├── build.gradle.kts
├── env.sh
├── gradle.properties
├── README.md
├── settings.gradle.kts
└── setup-lab.sh
```

## Android app (com.sivalabs.rmpairip)

`app/` is the SivaLabs RM PairIP Android app skeleton (package `com.sivalabs.rmpairip`,
versionName `0.1.0`). Build it with Android Studio or:

```bash
./gradlew assembleDebug
```

The skeleton screen only shows the app name. Features to be added gradually:

- pick an APK and detect PairIP (`com/pairip` classes, `libpairipcore.so`, PairIP assets)
- list native libs with their `DT_NEEDED` deps (same logic as `relab libs`)
- replace libs from a donor APK and save a new APK

The relab lab (`bin/`, `tools/`, `env.sh`, `setup-lab.sh`, workflow) stays alongside it.
Old state before this restructure is tagged `backup-relab-v1` (and branch `backup-relab-v1`).

## Notes

- An APK with no PairIP container classes fails cleanly: `Pairip.jar` prints
  `[ERROR] There is no pairip in this app!` (exit code 0) and RePairip stops with
  `No matching DEX containers found`. `relab patch` then exits 1 with
  `no *_pairip.apk`, because no patched APK was written.
- `relab all` with a `.apks` bundle merges first; with a `.apk` it skips `merge`.
- If `Pairip.jar` reports too many methods (65,536 limit), filter classes with
  `remove.txt` inside the jar and re-run.
- Use only on apps you own or are authorised to modify.
- `jdk/`, `venv/` and `work/` are git-ignored.

## Credits

- **NullRE** — Pairip.jar (Pairip Patcher, v1.3.10) — <https://t.me/NullRE_Channel>
- **Antik / ispointer** — RePairip v2.9.20 — <https://github.com/ispointer/RePairip>
- **REAndroid** — APKEditor v1.4.9 — <https://github.com/REAndroid/APKEditor>
- Pairip.jar bundles third-party licences (ARSCLib, APKEditor, Clikt, dexlib2,
  RKPairip, Python-Stuff, pairip_utility); see `third-party/licenses/` inside the jar.
