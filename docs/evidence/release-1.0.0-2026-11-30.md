# Release 1.0.0: Windows, Linux and macOS images, 2026-11-30

The verification of the three files of PRISM 1.0.0, the final release. The macOS desktop checks and the Gatekeeper
first-open flow are recorded in `macos-final-2026-11-30.md`; the macOS file itself was rebuilt on 2026-12-02 (below).
Raw results: [release-1.0.0-2026-11-30/](release-1.0.0-2026-11-30/) (`windows/`, `linux/` and `macos/`, each
`results.tsv` and `summary.txt`; home folders are written as `~`).

## What changed before this release

Round 1 on a real Mac (2026-11-29, [macos-validation-2026-11-29.md](macos-validation-2026-11-29.md)) brought the macOS
device layers, the `PRISM.app` image and the evidence. On top of them:

| Change | Why |
|---|---|
| `PRISM.app` carries `packaging/icons/prism.icns`; the packaging tool and `verify-image.sh` check it byte for byte | the Dock showed jpackage's default: the Mac round's branch predated the icon |
| The external-stop test of `CpuLimitIntegrationTest` takes at least half the machine | two workers were exactly the 25 % limit on 8 processors, so nothing was throttled |
| `KeyboardRoutesSceneTest` presses buttons with Space on macOS | macOS's own rule; Enter is still expected on Windows and Linux |
| The priority row of the capability table says a priority "can be lowered, not raised" | the old wording read as the opposite of CTL-6 |
| ADR-0015 §7 gives the real reason macOS memory signals stay unvalidated | the compressor explanation was disproved on the Mac |
| `LinuxScopeLimiter.probed` honours an interrupt that came before its wait | `CompletableFuture.get` ignored it when the probe had already answered; the Linux gate failed once on the 2-processor VM |
| The Units segments of Settings show the focus ring | found by the clean Windows run below (WCAG 2.4.7); a scene test now checks every segment |
| `verify-image.ps1` parks the pointer before the keyboard menu checks and waits up to 6 s for a row's context menu | two clean runs measured the mouse's hover and a slow menu instead of the product |
| Version 1.0.0 | the final release |

## The gates

| System | Commit | Result |
|---|---|---|
| Windows 11 Pro build 26300, 32 processors, Temurin 25.0.5 | `1729b8f` | `./mvnw verify`: 2640 tests, 0 failures, 0 errors, 44 skipped, BUILD SUCCESS |
| Ubuntu 24.04.5 (kernel 7.0), Hyper-V VM, 2 processors, Temurin 25.0.5.1 | `1729b8f` | `./mvnw verify`: 2629 tests, 0 failures, 0 errors, 67 skipped, BUILD SUCCESS |

The commits after `1729b8f` change the Units focus ring and its scene test (run under `-Pui-snapshots`, passing; it fails
without the fix), the two verifiers, `verified-jdk.txt` and documents. The final gate of the release commit is recorded
in the release notes.

## Windows: `prism-1.0.0-windows-x64.zip`

| Fact | Value |
|---|---|
| Built from | `17038dd`; its product sources (`src/`, `pom.xml`) are those of the release |
| Command | `./mvnw -Ppackage-image -DskipTests -Dprism.package.unverifiedJdk=true package` (the JDK had moved from 25.0.4.1 to 25.0.5) |
| Archive | 52,704,878 bytes, SHA-256 `8afc95861b4644e2ad9dfea81a02d9549f89cbab72824e904a4ae9e2171525bd` |
| Verification | `verify-image.ps1 -Environment clean -Culture tr-TR` in Windows Sandbox (Windows 11 Enterprise build 26100, networking off, no JDK) |
| Verdict | **IMAGE ACCEPTED**: PASS 180, INFO 21, nothing FAIL, BLOCKED or NOT TESTED |

Four clean runs were needed, each recorded here:

1. Image of `1729b8f`: one FAIL, `keyboard/focus-visible` — the Units segments of Settings were drawn the same with and
   without the focus. A product defect (the selector, added later than the last clean run, lacked the ring rule); fixed in
   `17038dd`.
2. Image of `17038dd`: `keyboard/arrows-move-in-menu` and `escape-closes-menu` FAIL — the menu opened by the
   context-menu key had "Ascending" highlighted and its submenu open, because the pointer, left from an earlier click, lay
   where the menu opened. `emulated-hard-kill/killed-while-holding` NOT TESTED — the kill landed between two holds (0 of 29
   threads suspended), which the verifier reports honestly. Both passed in run 1. The verifier now parks the pointer
   (`a8713f6`).
3. Same image: the Ctrl+C scenario stopped at "the context menu has no Manage" one second after the right click; it had
   passed in runs 1 and 2. The verifier now looks for the menu for up to 6 s (`79edad6`).
4. Same image, verifier of `79edad6`: **IMAGE ACCEPTED**.

With the clean run passed on Temurin 25.0.5, `packaging/windows/verified-jdk.txt` names that JDK (ADR-0017).

## Linux: `prism-1.0.0-linux-x64.tar.gz`

| Fact | Value |
|---|---|
| Built from | `79edad6` on the VM |
| Command | `./mvnw -Ppackage-image-linux -DskipTests package`, binutils on the path for jlink's `--strip-debug` (ADR-0018) |
| Archive | 56,780,912 bytes, SHA-256 `5fa5d07dcdcff939691d812be1a0b4d0c1dfbc3996540501ca29d45519e5eddc` |
| Verification | `verify-image.sh` as the desktop user inside the GNOME Wayland session, `DISPLAY=:0` with mutter's Xwayland authority (JavaFX draws through Xwayland), `JAVA_HOME` unset, `PATH=/usr/bin:/bin` |
| Verdict | **ACCEPTED**: PASS 31, FAIL 0, NOT TESTED 0 |

The window-close scenario was closed with a click on the window's close button through the Hyper-V synthetic mouse;
Alt+F4 through the synthetic keyboard did not reach the window, which had no focus. The same image of `1729b8f` had been
accepted the same way before the focus-ring fix.

## macOS: `PRISM-1.0.0-macos-arm64.zip` (round 3, 2026-12-02)

On 2026-12-03 the release asset was renamed to `prism-1.0.0-macos-arm64.zip`, lowercase like the Windows and
Linux archives. The bytes, and so the SHA-256 below, are the same; only the name in the `.sha256` file changed.

Round 2 (`macos-final-2026-11-30.md`) found and fixed the AppleDouble defect and the first-open order, but its archive
carried the README written before that order was known. Round 3 rebuilt the archive from the release commit.

| Fact | Value |
|---|---|
| Built from | `72bfc87` on an Apple M2, macOS 26.6.2 (25G83), Temurin 25.0.5 |
| Command | `./mvnw -B -ntp -Ppackage-image-macos -DskipTests package` |
| Archive | 50,403,943 bytes, SHA-256 `ea76b33079d6981fd5f0137540aac9059e1ca5758dd709c0f873dc4fe98a281b` |
| Contents, checked again on Windows | 0 AppleDouble entries; `PRISM/README.txt` gives the Finder-move route; `PRISM.icns` is byte for byte `packaging/icons/prism.icns` |
| Verdict | **ACCEPTED**: PASS 53, FAIL 0, NOT TESTED 0, including the Finder-style unpack (signature intact, no AppleDouble files) and the controlled shutdown on Cmd+Q (exit 0) |

## Not covered here

- Windows on ARM64 (DEL-2), Linux on other distributions and desktops than Ubuntu 24.04 GNOME, X11 sessions, KDE.
- The archives are not code-signed (Windows SmartScreen may warn) and the macOS one is not notarized (ADR-0017,
  ADR-0020).
