# 0020. The macOS application image

- Status: **Accepted** (2026-12-02, by the product owner), after `verify-image.sh` accepted the 1.0.0 archive on a
  macOS 26.6.2 Apple Silicon desktop and the first-open flow was followed to its end:
  [evidence/release-1.0.0-2026-11-30.md](../evidence/release-1.0.0-2026-11-30.md),
  [evidence/macos-final-2026-11-30.md](../evidence/macos-final-2026-11-30.md). First proposed on
  [evidence/macos-image-2026-11-29.md](../evidence/macos-image-2026-11-29.md).
- Date: 2026-11-29

## Context

DEL-1 asks for native packages built with jpackage separately on each system, nothing cross-built, and a
package that runs without a JDK. Windows has one ([ADR-0017](0017-windows-application-image.md)) and Linux
has one ([ADR-0018](0018-linux-application-image.md)); macOS had none, which ADR-0018 records under its
consequences.

macOS adds three things the other two do not have: an application is a bundle, not a folder of files;
Apple Silicon refuses to run code with no signature at all; and Gatekeeper refuses an application that is
not signed with a Developer ID and notarized. The team has no Apple Developer ID.

## Decision

### The same shape as on Windows and Linux

`./mvnw -Ppackage-image-macos -DskipTests package` on macOS builds, in `target/package`:

- the bundle `stage/PRISM/PRISM.app`, with the launchers `Contents/MacOS/PRISM` and
  `Contents/MacOS/prism-demo`, the application in `Contents/app` and the runtime in `Contents/runtime`;
- `prism-<version>-macos-<arch>.zip` of the folder that holds the bundle and `README.txt`, with its
  SHA-256 beside it. The name is lowercase like the Windows and Linux archives since 2026-12-03; 1.0.0
  was built as `PRISM-…`, and its release asset was renamed without changing its content. The zip is made with `ditto -c -k --keepParent`, which keeps the bundle's symbolic
  links, execute bits and extended attributes; a plain zip loses them and with them the signature;
- `verification/` with `verify-image.sh`, `window-id.swift` and `image-probe.jar`, never part of the archive.

No `.dmg` and no `.pkg` installer: no installer, as on Windows and Linux (K1). `packaging/macos/PackageImage.java`
is source-launched like its two siblings and refuses to run anywhere but macOS. The three do not share code:
each is short, and a shared one would have to know three launchers and three archive formats.

### Runtime

The modules are those of Windows and Linux (`packaging/macos/modules.txt`), `jdk.localedata` included for the
same reason: without it Turkish numbers format as `1,234,567`. `PackagingConfigTest` pins the three lists to
one another. The application runs from the class path, as it does in development.

jpackage's default jlink options strip the native commands, so the bundled runtime has no `bin/java`; what
shows it is there is its `release` file and `lib/jvm.cfg`, which is what the verifier checks.

### The Info.plist

jpackage writes it, and `PackageImage` then corrects three things and signs the bundle again, because a
change to the plist breaks the seal:

| Key | Value | Why |
|---|---|---|
| `CFBundleIdentifier` | `org.prism.srm` | the team's identifier; no personal name anywhere (`--mac-package-identifier`) |
| `CFBundleShortVersionString` | the project's version, `1.0.0` | the release the user reads |
| `CFBundleVersion` | `1.0.0` | jpackage refuses an `--app-version` whose first number is zero ("The first number in an app-version cannot be zero or negative"), and Apple's key is a build version that must rise. While the product's major version was 0 the build version was 1 with the product's minor and patch; from 1.0.0 on the two are the same. The step down from `1.1.0` (0.1.0's build version) to `1.0.0` harms no one: no 0.x bundle was ever published; the only one stayed on the validation Mac |
| `LSMinimumSystemVersion` | `11.0` | the launcher and the runtime jpackage produces from this JDK declare `minos 11.0` in their `LC_BUILD_VERSION`. jpackage's own template writes 10.11, a promise the binaries break |
| `NSHighResolutionCapable` | the Boolean `true` | Apple documents it as a Boolean; jpackage writes the string `"true"` |
| `NSMicrophoneUsageDescription` | removed | jpackage's template adds it. PRISM never asks for the microphone, and a system utility does not carry a purpose string it has no use for |

The icon is PRISM's own, `packaging/icons/prism.icns` (16 to 1024 px), given to jpackage with `--icon`, so the Dock
and Finder show the prism and not jpackage's default. The first image built on a Mac (2026-11-29) predates the icon
and showed the default in the Dock; since then the packaging tool refuses a bundle whose `CFBundleIconFile` is not
that file byte for byte, and `verify-image.sh` checks the same (`icon-is-prisms`).

### Signing, and what a user will see

There is no Apple Developer ID, so the bundle is **ad-hoc signed**, which is what jpackage does by itself on
macOS and what `PackageImage` repeats after it edits the plist (`codesign --force --sign -`). Measured on the
built bundle: `Signature=adhoc`, `TeamIdentifier=not set`, and `codesign --verify --deep --strict` passes. An
ad-hoc signature is enough for Apple Silicon to run the code; it is not enough for Gatekeeper, and
`spctl -a -t exec` answers `rejected`.

A user who downloads the archive gets the quarantine attribute (`com.apple.quarantine`) on what they unpack,
and a double-click then offers only Move to Trash or Done. The two documented ways to open it anyway are in
`packaging/macos/README.txt`: Control-click the app in Finder and choose Open, then Open again; or, after the
first refusal, System Settings > Privacy & Security > Open Anyway. **Gatekeeper is never to be turned off**,
and the README says so. Notarization is not attempted: it needs a paid Developer ID.

### A change of JDK makes the checks mandatory again

`packaging/macos/verified-jdk.txt` names the JDK last verified, and `PackageImage` refuses any other until it
is run with `-Dprism.package.unverifiedJdk=true`, which marks the output as not deliverable. What a change of
JDK can change with nothing in the build failing: how the launcher inside the bundle starts the JVM, what the
Info.plist holds, and the ad-hoc signature. This is ADR-0017's guard, for the same kind of reason.

### Verification

`verify-image.sh <archive> <results>` runs on the unpacked archive, as an ordinary user logged in at the Mac's
own desktop. Each start gets a home folder of its own (`-Duser.home`), which is where `UserFolders` takes the
macOS log, settings and journal folders from (ADR-0007), so the verification never writes into the user's own.
Its checks: the SHA-256 and the unpacked bundle; the launchers executable and the runtime inside; every
Info.plist key above; `codesign -dv` and `codesign --verify --deep --strict`, with `spctl` and the quarantine
attribute recorded as observations; the probe on the image's own runtime (modules, Turkish formats, JavaFX,
Logback, the process listing through OSHI and JNA, the memory signal reported as not validated, and SAFE-2
refusing every action on PRISM's own process); a start with `JAVA_HOME` unset and `PATH=/usr/bin:/bin`, which
proves no JDK is needed; one process with no child; the window really on the screen (`window-id.swift`); a
second launch refused (ADR-0013) while the first runs; SIGTERM, which is the shutdown hook's path (LIFE-5);
the window closed, which is the controlled shutdown (LIFE-1), seen as "Shutdown complete" in the log; and the
demo launcher. Closing the window is a desktop action the script cannot take: it waits for a person, and
reports `NOT TESTED` when nobody closes it.

The verdict is as strict as on Windows and Linux: anything `FAIL` or `NOT TESTED` means `NOT ACCEPTED`.

The `build` workflow builds the image on `macos-latest` and keeps the archive as an artifact. It does not
verify it: the verification needs a logged-in desktop, which a hosted runner has not.

## Alternatives considered

- **A `.dmg`.** The familiar way to hand a Mac application over, and jpackage builds one. It is a second
  artifact to verify and sign, it adds nothing while the application is not notarized (the same Gatekeeper
  refusal follows the app out of the image), and K1 already chose an archive without an installer on the
  other two systems. Worth revisiting with a Developer ID.
- **A `.pkg` installer.** It installs into `/Applications` and needs an administrator password, which SAFE-1's
  spirit and K1 both argue against for this product.
- **Notarization.** It is the only thing that makes a double-click work without the Control-click step. It
  needs a paid Apple Developer ID, an Apple ID with app-specific credentials in the build, and a network
  round trip per build. The team has none of those; nothing in the design prevents adding it later.
- **Signing with a self-signed certificate.** Gatekeeper treats it exactly as it treats an ad-hoc signature,
  so it buys nothing and adds a key to keep.
- **Keeping jpackage's Info.plist untouched.** It would claim macOS 10.11 and a microphone purpose string, and
  show the build version where the user looks for the release. Correcting it costs one `codesign --force`.

## Consequences

- macOS gets a package that runs without a JDK, built and checked the same way as the other two.
- A user has to do something deliberate to open it the first time, and the README says exactly what. That is
  the price of having no Developer ID, and it is stated rather than worked around. See the amendment of
  2026-11-30 and 2026-12-02: what that something is changed, and the Control-click route is not offered.
- What the script does not check, a person has to: the window's pages on the screen, the process actions
  through the window, and a start by double-click from Finder.
- `PackageImage` now shells out to `/usr/libexec/PlistBuddy`, `/usr/bin/codesign` and `/usr/bin/ditto`. All
  three are part of macOS, all three are called with fixed arguments and paths the build computes, and none
  of them is in the product: `PackageImage` is source-launched and nothing of it reaches the application.
- Not covered: an Intel Mac (the archive names the architecture, and nothing is cross-built); a macOS older
  than 26; and the `.dmg` and notarization above.

## Amendment, 2026-11-30: the archive needed a fix, and the first-open flow was not yet verified

Validating the 1.0.0 release on a borrowed Mac (macOS 26.6.2, Apple M2) changed two things above.

**The archive was unopenable, and `verify-image.sh` could not see it.** `ditto -c -k --keepParent`
stored each file's extended attributes as a separate AppleDouble `._*` entry, 172 of them. Finder's
unarchiver and `unzip` write those out as real files inside the bundle, where they are not in the
signature's seal, so macOS refused the application with "is damaged … move it to the Trash" and
offered no Open Anyway at all. The verifier unpacked with `ditto -x -k`, the one method that hides
the defect, and so passed. Fixed with `--norsrc --noextattr`, and the verifier now also unpacks the
way Finder does. This is the second time the same AppleDouble flaw has been found in this project.

**"The two documented ways to open it anyway" is unverified.** On that Mac neither worked:
Gatekeeper showed its ordinary "cannot verify" dialog, Open Anyway was offered and pressed, and the
result was a PRISM icon in the Dock with no window and no error, with nothing of PRISM's own code
reached. The same Mac behaved identically with an eight-line ad-hoc-signed, quarantined test
application, so the cause is not PRISM; whether it is that machine or that version of macOS is not
established. The one route proved to work there is to clear the attribute before the first open,
`xattr -dr com.apple.quarantine PRISM.app`, and `packaging/macos/README.txt` now leads with it.

Until the flow is retested after a restart of that Mac, or on another Mac, the paragraph above
about Control-click > Open and System Settings > Open Anyway states what Apple documents, not what
this project has observed. Everything else in this ADR was verified on that Mac:
`docs/evidence/macos-final-2026-11-30.md`.

## Amendment, 2026-12-02: the first-open flow works, in one order

Followed to its end on the same Mac, the flow was found to depend on App Translocation. Until a person moves
the bundle in Finder, macOS runs a quarantined application from a read-only mirror that keeps the quarantine
attribute, so an approval given in System Settings never covers the copy that runs, and a copy refused once
while quarantined stays refused. A move in Finder before the first open ends it (a terminal `mv` does not);
with that, System Settings > Privacy & Security > Open Anyway started PRISM from the release archive's own bytes.
Clearing the attribute before the first open, `xattr -dr com.apple.quarantine PRISM.app`, needs no dialog and
worked every time. `packaging/macos/README.txt` gives both, the Finder route as numbered steps; the Control-click
route is not offered, because it was not seen to work. A notarized build would need none of this: a notarized
application with the same quarantine attribute opened on a double-click on that Mac. The record is
`docs/evidence/macos-final-2026-11-30.md`, sections 4.4 to 4.7.
