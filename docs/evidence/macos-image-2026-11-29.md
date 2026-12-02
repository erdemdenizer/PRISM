# macOS application image: first verification, 2026-11-29

The first run of `verify-image.sh` ([ADR-0020](../adr/0020-macos-application-image.md)) on a macOS image of PRISM.
Verdict: **ACCEPTED**, 49 PASS, 0 FAIL, 0 NOT TESTED. Raw results:
[macos-image-2026-11-29/](macos-image-2026-11-29/) (`results.tsv`, `summary.txt`; the Mac user's home folder is
written as `~`).

This is the evidence on which ADR-0020 is proposed.

## What was built

| Fact | Value |
|---|---|
| Source | branch `mac/app-image`, which branches from `main` at `9e3fcfe` and changes no product code |
| Command | `./mvnw -B -Ppackage-image-macos -DskipTests package` |
| Bundle | `PRISM.app`, 122 MiB |
| Archive | `PRISM-0.1.0-macos-arm64.zip`, 48 MiB, SHA-256 `49f6777197b9fbd6a28669595d008a4678b7d8c42f3b8cbb4d52e09e035ef628` |
| JDK | Eclipse Adoptium Temurin 25.0.5+8, which `packaging/macos/verified-jdk.txt` now names |

The first build failed inside jpackage: "The first number in an app-version cannot be zero or negative". That is
Apple's rule for `CFBundleVersion`, and the product's version is `0.1.0`. The bundle therefore carries a build
version of `1.1.0` and the product's own `0.1.0` as `CFBundleShortVersionString`, which is the release a user
reads; ADR-0020 records the rule and the one step down it leaves for the 1.0 release.

The first verification run was 42 PASS and 1 FAIL, and the failure was the verifier's own: it looked for
`Contents/runtime/Contents/Home/bin/java`, and jpackage's default jlink options strip the native commands, so the
bundled runtime has none. The check now looks for the runtime's `release` and `lib/jvm.cfg`. Nothing about the
image changed because of it.

## Where it ran

A borrowed Apple Silicon Mac: macOS 26.6.2 (build 25G83), Darwin 25.6.0, Apple M2, 8 logical processors, 16 GiB,
built-in Retina display, locale `tr_TR`, on AC power. The script ran as an ordinary user at the Mac's own
desktop; each start was given a home folder of its own with `-Duser.home`, so the verification wrote no log,
settings file or journal into the user's own folders.

## What it proved

All 49 checks are in `results.tsv`. The ones worth naming:

| Area | What was seen |
|---|---|
| Archive | SHA-256 matched; `ditto` restored the bundle with its links and execute bits; `README.txt` beside the app |
| Runtime | inside the bundle, `JAVA_VERSION="25.0.5"`, 10 modules, `jdk.localedata` among them |
| Info.plist | `CFBundleIdentifier=org.prism.srm`, `CFBundleName=PRISM`, `CFBundleShortVersionString=0.1.0`, `CFBundleVersion=1.1.0`, `LSMinimumSystemVersion=11.0`, `NSHighResolutionCapable=true`, and no microphone purpose string. Each was read with PlistBuddy and compared with the value it must have; the product's version was derived from the archive's name, so the bundle could not simply agree with itself |
| Signature | `Signature=adhoc`, `TeamIdentifier=not set`, `Identifier=org.prism.srm`; `codesign --verify --deep --strict` passed. `spctl -a -t exec` answered `rejected`, which is what an un-notarized application gets, and the built bundle carries no quarantine attribute (a downloaded archive will) |
| Turkish | on the image's own runtime: `1.234.567,5`, `%25`, `15 Ocak 2026`, `İ`, and the product's own formatter gave `1,2 GiB` |
| Platform | 466 processes listed through OSHI and JNA; the probe found its own row; `oom-signal=UNVALIDATED`, which is what ADR-0015 §7 says for macOS; the control profile reported Suspend and Resume and Force kill as `NATIVE_HARD`, End task and Change priority as `NATIVE_SOFT`, and an empty priority table, which is what ARCHITECTURE.md says for macOS |
| SAFE-2 | every action on PRISM's own process answered `ACCESS_DENIED ... It is PRISM's own process`, and the process was alive afterwards; Manage was refused the same way |
| No JDK | PRISM started with `JAVA_HOME` unset and `PATH=/usr/bin:/bin`, 3 s to process monitoring, and logged `Detected system: macOS (os.name=Mac OS X, os.version=26.6.2, os.arch=aarch64)` |
| One process | the launcher is the process that runs the JVM, it has no child, and the image has exactly one process |
| Folders | the log folder and the settings folder were the two ADR-0007 names, below the home the launcher was given |
| Window | really on the screen, 1100x728, found by its process through `CGWindowListCopyWindowInfo` |
| Second launch | refused with "PRISM does not start: PRISM is already running for this user, or is still closing", and the first one went on running (ADR-0013) |
| SIGTERM | ended it within 20 s, leaving no process of the image: the shutdown hook's path (LIFE-5) |
| Window closed | "Shutdown started." then "Shutdown complete: monitoring and its executors are stopped." and no process left: the controlled shutdown (LIFE-1) |
| Demo | `prism-demo --help` answered and left nothing running |

## What this does not cover

- **A double-click from Finder.** Not done: the person at the Mac was asked only for what the session could not
  do at all, and this was left out. What a user will see is documented from the signature facts above and from
  Apple's Gatekeeper behaviour, not from a run: an un-notarized, ad-hoc-signed application that was downloaded
  carries the quarantine attribute, and macOS then offers only Move to Trash or Done until the user opens it
  once with Control-click > Open, or with Open Anyway in System Settings > Privacy & Security.
  `packaging/macos/README.txt` says both.
- **Unpacking the zip into a second folder and starting it from there.** The verifier unpacks into a folder of
  its own and runs every check from there, which is that case; a second, separate unpack was not done.
- **An Intel Mac**, and **a macOS older than 26**. Nothing is cross-built and the archive names the architecture.
- **A `.dmg` and notarization**: out of scope, with reasons, in ADR-0020.
