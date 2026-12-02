# macOS validation of the 1.0.0 release, 2026-11-30

The final code and the macOS release archive, proved on a borrowed Apple silicon Mac. Round 1
(2026-11-29) validated the application; this round validates what is actually shipped. Round 1's
report is `macos-validation-2026-11-29.md`; nothing in it is restated here except where this round
changes it.

Everything below was run on that Mac. A claim with no command behind it is marked as such.

## 1. The machine

| | |
|---|---|
| macOS | 26.6.2 (build 25G83) |
| Hardware | Apple M2, 8 logical processors, 8 physical cores, 1 package, 16.00 GiB |
| JDK | Eclipse Temurin 25.0.5 |
| JavaFX | 25.0.4+2 |
| Maven | the wrapper, offline after the first prime |
| Power | battery, not mains |

The Mac had no charger available, so this round was measured on battery while round 1 was on
mains. That was checked rather than assumed: `pmset -g` reported `lowpowermode 0`, `pmset -g therm`
recorded no thermal warning, no performance warning and no CPU power status, and the battery was
at 100 %. Both readings were taken again after every timing-sensitive test and never changed, so
nothing throttled during them.

## 2. The full gate, with nothing excluded

`./mvnw -B clean verify` on `final` (e1e6c4a):

**2629 tests, 0 failures, 0 errors, 66 skipped, 05:03 min, BUILD SUCCESS**, with the enforcer,
lint-as-error compile, Spotless check, JaCoCo report and SpotBugs check all run. Every skip reads
"Disabled on operating system: Mac OS X".

Round 1 could not reach this: its gate stopped at a test failure before Spotless, JaCoCo and
SpotBugs ever ran. The two suites that failed then were run again on their own and both now pass:

- `KeyboardRoutesSceneTest`: 8 tests, 0 failures (round 1: 3 failures, Enter against Space on
  macOS).
- `CpuLimitIntegrationTest`: 8 tests, 0 failures, 72.58 s (round 1: 1 failure on every run). The
  sizing fix shows in the measurement line, `processors=8 workers=4 unlimited=50.34% limit=25%`:
  the workload now takes half the machine, so the limiter has room to work. The four measured
  windows were 26.16, 25.47, 26.10 and 25.43 % against a 25 % cap, and 240 of 240 status samples
  reported throttling.

No test, lint rule, SpotBugs check or enforcer rule was weakened, skipped or excluded to get this.

## 3. The release archive

`./mvnw -Ppackage-image-macos -DskipTests package`, BUILD SUCCESS.

| | |
|---|---|
| Name | `PRISM-1.0.0-macos-arm64.zip` |
| Size | 50,403,651 bytes (48 MiB) |
| SHA-256 | `0871e3ffdb42a305e8df74dfdb159719424c71a5be682b8a84e582609cc3c957` |
| Bundle | 171 entries, `org.prism.srm`, ad-hoc signed |
| Version | 1.0.0 in both `CFBundleShortVersionString` and `CFBundleVersion`, so round 1's build-version mapping is no longer needed |

`packaging/macos/verify-image.sh`: **53 PASS, 0 FAIL, 0 NOT TESTED, verdict ACCEPTED** (round 1:
49 checks, one of them NOT TESTED). The check `icon-is-prisms` runs on a Mac for the first time
and passes: `CFBundleIconFile=PRISM.icns`, byte for byte the master `packaging/icons/prism.icns`.

### 3.1 A release blocker found and fixed: AppleDouble entries in the archive

The first archive could not be opened at all. Double-clicking `PRISM.app` from a quarantined copy
unpacked by Finder gave **"PRISM hasar görmüş olduğu için açılamıyor. Onu Çöp Sepeti'ne
taşımalısınız."** -- "PRISM is damaged and can't be opened. You should move it to the Trash." --
with no Open Anyway, rather than the unverified-developer dialog ADR-0020 predicted.

`codesign --verify --deep --strict` on that copy failed with "a sealed resource is missing or
invalid", naming added files such as `Contents/runtime/.../legal/java.management/._LICENSE`.

Cause: `PackageImage` built the archive with `ditto -c -k --keepParent` and no flags to drop
extended attributes, so the zip carried **172 AppleDouble `._*` entries**. An unarchiver that does
not understand them -- Finder's, and `unzip` -- writes them out as real files inside `PRISM.app`.
They are not in the signature's seal, so the signature fails and macOS refuses the application.

Reproduced both ways from the shell: `unzip` left 170 stray `._*` files and the signature failed;
`ditto -x -k` left none and it passed. **That is exactly why `verify-image.sh` passed 50 of 50 --
it unpacked with `ditto -x -k`, the one method that hides the defect.**

Fixed on branch `mac2/archive-xattrs` (commit b701d80) by giving `ditto` `--norsrc --noextattr`.
`verify-image.sh` gained a `download` scenario that unpacks with `unzip`, the way Finder does, and
fails if any AppleDouble entry lands in the bundle or if the signature does not survive that
unpacking; `PackagingConfigTest` pins both flags and the new checks, so they cannot be dropped
again without a red build.

After the fix, on Finder's own extraction of the rebuilt archive: 0 AppleDouble entries,
`codesign --verify --deep --strict` reports "valid on disk" and "satisfies its Designated
Requirement", and macOS now shows its ordinary Gatekeeper dialog instead of the damaged one.
`spctl` still rejects it, which is correct for an application that is not notarized.

Round 1 reported the same AppleDouble flaw in `pack-results.sh` and called it cosmetic. It was
fixed there; the identical flaw in `PackageImage`, where it is not cosmetic at all, was never
looked at.

## 4. Opening the downloaded application

### 4.1 What the person did, and what macOS said

A copy with the quarantine attribute a Safari download gets
(`com.apple.quarantine: 0083;…;Safari;`), unpacked in Finder, double-clicked. Recorded verbatim:

1. Gatekeeper: **"apple prism öğesinin macinize zarar verebilecek veya gizliliğinizi ihlal
   edebilecek bir kötü amaçlı yazılım içermediğini doğrulayamadı"**, buttons **"Bitti"** and
   **"Çöp Sepeti'ne Taşı"**. This is the expected dialog for an application that is not notarized,
   and it replaces the "damaged" message of 3.1.
2. System Settings > Privacy & Security then offered **"Yine de Aç"** ("Open Anyway").
3. Pressing it put a PRISM icon in the Dock. The icon bounced, and nothing else happened: no
   window, no error, no crash report. Moving `PRISM.app` to the Desktop in Finder and using
   Control-click > Open behaved the same way.

**The icon is PRISM's own, in all three places.** Asked to look closely, the person answered that
it is an indigo square with a white triangle, which is `packaging/icons/prism.icns`. The Dock was
then zoomed into directly and shows the same, and so does the Finder listing. The Cmd+Tab
switcher could not be captured, because it exists only while Cmd is held; the person checked it
by hand on 2026-12-02 and confirmed PRISM's icon appears there too. All three are drawn from the
one `CFBundleIconFile`, which `verify-image.sh`'s `icon-is-prisms` check proves is byte for byte
the master icon.

### 4.2 Why it did not open, and why that is not PRISM

No `prism-2026-11-30*.log` was written by any of those attempts, so none of PRISM's own code ran.
A wedged process has one thread, 32-80 KB RSS, 0.01 s of CPU, only `dyld` and its own Mach-O
mapped, and `sample` shows the whole stack as `_dyld_start + 0`. The sharpest measurement: with
`DYLD_PRINT_LIBRARIES=1` a wedged bundle writes **0 bytes** to stderr while a byte-identical copy
writes 262,350. dyld never reaches its first instruction, so the block is in the kernel, before
any code of ours or of the JDK.

A minimal probe settles what is responsible. Eight lines of C that write a marker file, in a
hand-made `Tiny.app` with its own `Info.plist`, ad-hoc signed (`codesign -f -s -`, and
`--verify --deep --strict` clean), quarantined with
`xattr -wr com.apple.quarantine "0083;…;Safari;"`, launched through LaunchServices with `open`:
**it wedged in exactly the same way** and never wrote its marker. The same binary without the
quarantine attribute ran and printed its line.

So on this Mac, as it stands, any quarantined ad-hoc-signed application wedges at exec. PRISM is
not special, and nothing in PRISM's packaging causes it.

Each row below was launched the same way
(`env -i HOME=… PATH=/usr/bin:/bin:/usr/sbin:/sbin <bundle>/Contents/MacOS/PRISM`), and each has a
control that worked in the same minute:

| bundle | quarantine at first launch | threads | dylibs | result |
|---|---|---|---|---|
| fresh `unzip` of the release archive | present | 1 | 0 | wedged |
| fresh `unzip`, attribute removed **before** first launch | absent | 38 | 11 | started; PRISM's own code ran |
| the first one again, attribute removed **after** it wedged | absent | 1 | 0 | still wedged: permanent |
| the person's copy, translocated | present | 1 | 0 | wedged |
| the person's copy at its real path | present | 1 | 0 | wedged |
| the person's copy on the Desktop, attribute removed | absent | 1 | 0 | still wedged (already poisoned) |
| a `ditto` copy of that same Desktop bundle | absent | 38 | 11 | started |
| a known-good copy placed in `~/Desktop` | absent | 39 | 11 | started |
| the build output, never zipped | absent | 54 | 11 | started, window, log written |
| `Tiny.app`, 8 lines of C, through `open` | present | 1 | 0 | wedged; marker never written |
| the same tiny binary, no bundle | absent | - | - | ran and printed |

Ruled out by those controls: App Translocation (it wedges at the real path, with no translocation
mount present); Finder's unarchiver (the same bytes run once the attribute is cleared before the
first launch); the bundle's contents, permissions, BSD flags and signature (171 entries on both
sides, identical sizes, `ls -lOde` identical, both `codesign` valid); the path; processes left
pinned to the same executable (killing all of them changed nothing); PRISM's size and its nested
JDK runtime (the 8-line probe has neither); and the AppleDouble defect of 3.1.

It is stuck, not slow: a fresh quarantined extraction was sampled every 30 s and did not move for
the 6 minutes measured, and the first copy the person opened sat the same way for over 22 minutes.

A copy launched once while quarantined stays wedged **permanently**. Approving it in System
Settings afterwards does not help, and neither does removing the attribute: that was tried on the
person's own copy, where the removal succeeded and the application still would not start, launched
both by `open` and by direct exec.

### 4.3 What is settled and what is not

Settled: the archive is sound, the bundle is sound, and the one route that works on this Mac is to
clear the attribute **before the first open**, `xattr -dr com.apple.quarantine PRISM.app`. That
was used for every check in section 5.

Not settled: whether this Mac is in a transient state or whether macOS 26.6.2 always behaves this
way. Against "always": at about 13:58 Gatekeeper evaluated the damaged archive correctly and said
so, which means the assessment path was working then; the wedging began with the first launch
after that, and `/usr/libexec/taskgated` had been up only since about that time. Deciding it needs
a restart of that Mac, which would have ended the session before this evidence was written, or a
second Mac. **Until that retest, the Gatekeeper first-open flow of ADR-0020 is unverified**, and
`packaging/macos/README.txt` has been corrected to say what is certain rather than what was
assumed.

### 4.4 Followed up on 2026-12-02: it is the unidentified-developer branch, not quarantine

The Mac was not restarted after all; it is the same boot, up 5 days and 17 hours, with two days of
ordinary use in between. That is useful on its own, and it narrows the question further.

**The wedge is not a short-lived stuck service.** The same control that wedged on 2026-11-30, a
freshly built eight-line ad-hoc-signed application with the quarantine attribute, wedged again on
2026-12-02 in exactly the same way: 1 thread, 32 KB RSS, marker file never written. Two days of
normal use did not clear it.

**Gatekeeper is in its ordinary state.** `spctl --status` reports "assessments enabled" and
"developer id enabled", so it is not set to App Store applications only. The Mac is not enrolled
in MDM (`profiles status -type enrollment`: "Enrolled via DEP: No", "MDM enrollment: No"). It does
carry two user configuration profiles, one of them `com.apple.ManagedSettings`, which is Screen
Time. That is recorded as an observation; it was not shown to be the cause.

**A notarized application downloads and opens normally here.** A third-party Developer ID
application already on the Mac, which `spctl` accepts as "Notarized Developer ID", was copied and
given the same quarantine attribute as a Safari download. It started normally, 6 threads and
about 70 MB resident, with the attribute and again without it.

| application | signature | quarantine | threads | RSS | result |
|---|---|---|---|---|---|
| third-party Developer ID | notarized | present | 6 | 69,712 KB | started |
| the same one | notarized | absent | 6 | 76,032 KB | started |
| eight-line probe | ad-hoc | present | 1 | 32 KB | wedged |
| the same probe | ad-hoc | absent | - | - | ran and printed |

So the wedge needs **both** the quarantine attribute **and** a signature Gatekeeper will not
accept. It is the unidentified-developer approval branch that does not complete on this Mac, not
quarantine as such, and nothing about PRISM: PRISM is simply the ad-hoc-signed application that
ran into it.

What follows for the release. A notarized build would open on a double-click even on this Mac.
ADR-0020 already lists notarization as "the only thing that makes a double-click work without the
Control-click step" and rejects it only because the team has no paid Developer ID; this is local
evidence for that line. What is still **not** settled is whether an ordinary Mac lets a person
approve an ad-hoc-signed application through Control-click > Open or Open Anyway. That needs a
restart of this Mac or a second Mac. The material is ready and never launched at
`~/prism-mac/gatekeeper-retest`, with instructions in `~/prism-mac/RESTART-TEST.md`.

### 4.5 Corrected on 2026-12-02: nothing was wedged, Gatekeeper was waiting for an answer

Reading the system log with `/usr/bin/log` rather than `log` settled it. `log` is a shell function
in this account's profile, so every earlier attempt to read the log in sections 4.2 to 4.4 ran
that function and returned nothing; the log was never actually read. With the absolute path, the
sequence for every launch of a quarantined ad-hoc-signed application is plain:

    syspolicyd  Adding Gatekeeper denial breadcrumb (open)
    syspolicyd  Prompt shown (6, 0), waiting for response: ... (bundle_id: org.prism.srm)
    syspolicyd  Terminating process due to Gatekeeper rejection: <pid>
    kernel (AppleSystemPolicy)  ASP: Security policy would not allow process: <pid>, .../PRISM

So the process is not wedged and nothing is stuck. The kernel holds the exec, syspolicyd puts a
dialog on the screen and **waits for the person to answer it**, and when the answer is no, or none
comes, the process is terminated. The state measured in 4.2 -- one thread, 32 KB resident, dyld
never reaching its first instruction -- is simply what a process looks like while it is parked on
that dialog. "Stuck, not slow" in 4.3 was right about the symptom and wrong about the cause: it
sat for 22 minutes because the dialog sat unanswered for 22 minutes.

Why the dialog went unanswered is now also clear. It is drawn by `CoreServicesUIAgent`, and this
Mac has two people logged in at once, so a prompt is easy to miss. It is a 282-point panel that
on the first refusal offers only two buttons:

> **"PRISM" Açılmadı** — Apple, "PRISM" öğesinin Mac'inize zarar verebilecek veya gizliliğinizi
> ihlal edebilecek bir kötü amaçlı yazılım içermediğini doğrulayamadı.
> [ Çöp Sepeti'ne Taşı ] [ Bitti ]

There is no way to open it from that panel, which matches what the person reported on 2026-11-30
and matches what ADR-0020 and the README describe. After System Settings > Privacy & Security >
"Yine de Aç" is pressed, the next launch brings a three-button panel instead:

> **"PRISM" açılsın mı?** — Apple, bunun Mac'inize zarar verebilecek ... doğrulayamıyor.
> Güvenilir bir kaynaktan geldiğinden emin olmadığınız sürece bunu açmayın.
> [ Çöp Sepeti'ne Taşı ] [ Yine de Aç ] [ Bitti ]

That middle button is the whole remaining test, and it could not be pressed from this session: the
panel belongs to `CoreServicesUIAgent`, which the desktop-control tooling will not let a click
reach and which cannot be added to its allowed applications. Writing a synthetic clicker to get
around that check was rejected as defeating a safety control, so the last step is left to a person.

What this changes in the record:

* There is **no machine fault**. Sections 4.2 to 4.4 describe an ordinary Gatekeeper refusal, not
  a broken Mac and not a quirk of macOS 26.6.2. The earlier wording was too strong.
* PRISM is exonerated as before, and for a better reason: it is refused because it is ad-hoc
  signed, exactly as ADR-0020 predicts, and the notarized control of 4.4 is approved silently
  because it is notarized.
* The ADR and the README are right about what the dialogs look like. What is still unproven is
  only the last click: that pressing "Yine de Aç" on that three-button panel does open PRISM.
* A restart would prove nothing about this. The material at `~/prism-mac/gatekeeper-retest` is
  still never-launched; what it needs is a person at the keyboard, not a reboot.

### 4.6 The flow, followed to its end on 2026-12-02, and why it closes on itself

The whole Gatekeeper flow was then driven to the last button, with a person pressing the two that
the desktop-control tooling refuses to reach.

1. Launch the quarantined bundle. The two-button panel appears; "Bitti" dismisses it. syspolicyd
   records the block.
2. System Settings > Privacy & Security then shows the row **"PRISM", Mac'inizi korumak için
   engellendi.** with a **Yine de Aç** button. Pressing it relaunches the application.
3. The three-button panel appears: **"PRISM" açılsın mı?** with Çöp Sepeti'ne Taşı (blue and the
   default), **Yine de Aç**, and Bitti. The person pressed the middle one.
4. **The application still did not open.** No process survived, no log line was written, and the
   bundle was untouched.

What step 3 actually launches is the reason. `mount` shows it:

    ~/prism-mac/gatekeeper-retest/PRISM/PRISM.app on /private/var/folders/.../AppTranslocation/...
    (nullfs, local, nodev, nosuid, read-only, nobrowse)

The approval relaunches the application **under App Translocation**, from a read-only nullfs
mirror, because the bundle still carries the quarantine attribute and has never been moved by
hand in Finder. The mirror carries that attribute too and nothing can clear it there, and the
approval recorded against the real path does not cover the mirror, so Gatekeeper refuses the
copy it just launched. The attribute on the real bundle bears this out: it stayed
`0083;…;Safari;` throughout, never gaining the approval bit that 2026-11-30's copy showed
(`0183`). The icon in the Dock with no window is this loop, nothing else.

So the two routes the README used to lead with do not complete on this Mac, and now the reason is
known and is not PRISM's: an un-notarized application approved in place is relaunched
translocated, and translocation re-imposes the very condition that was approved away. The route
the README now leads with was confirmed once more the same afternoon, on a fresh `unzip` of the
release archive with the attribute cleared before the first open: 51 threads, 11 dylibs, 322 MB
resident, and `PRISM started on Java 25.0.5 (Eclipse Adoptium), JavaFX 25.0.4+2` in its own log.

One variant remains untried: moving `PRISM.app` out of its unpacked folder in Finder **before**
ever opening it, which ends translocation, and only then using Control-click > Open. On
2026-11-30 the person did move a copy to the Desktop, but that copy had already been refused once
while quarantined, and such a copy stays refused. A notarized build would avoid all of it.

### 4.7 Closed on 2026-12-02: the flow does work, once translocation is out of the way

The missing step was found by testing what ends App Translocation.

**A shell `mv` does not.** A never-launched, quarantined copy was moved to a new path with `mv`
and launched: `mount` still showed it running from
`/private/var/folders/.../AppTranslocation/...`. Translocation is cleared by the record
LaunchServices keeps of the person moving the bundle themselves, not by the path changing.

**A move in Finder does.** The same copy, dragged in Finder from its unpacked folder to the
Desktop before it had ever been opened: no translocation mount on the next launch, and the
quarantine attribute went from `0083;…;Safari;` to **`0183;…;Safari;`** -- it gained the approval
bit that every earlier copy lacked.

**And then the flow completes.** With that copy, System Settings > Privacy & Security >
"Yine de Aç" was pressed, and PRISM started:

    21:14:01  PRISM started on Java 25.0.5 (Eclipse Adoptium), JavaFX 25.0.4+2.
    21:14:01  Detected system: macOS (os.name=Mac OS X, os.version=26.6.2, os.arch=aarch64).
    21:14:02  Monitoring started: system metrics every 1 s.
    21:14:02  Process monitoring started: every 2 s, 8 logical processors.

That is the Gatekeeper first-open flow of ADR-0020, finally exercised end to end on this Mac, on
the release archive's own bytes. It had failed every earlier time for one of two reasons, both
now understood: the bundle was still translocated, or it had already been refused once while
quarantined and such a copy stays refused.

Two caveats, recorded rather than smoothed over. Later launches of the same approved bundle
parked again with no dialog visible to this session; with two people logged in at once on this
Mac, a prompt is easily presented on a console session nobody is watching, which is also the best
explanation for the 22-minute wait in 4.3. And `spctl` still answers `rejected`, which is correct
and expected: it reports the policy, not the person's override.

So the order that matters, and that the README now gives, is: unpack, **move the application out
of the unpacked folder in Finder before opening it even once**, then approve it. Clearing the
attribute first with `xattr -dr com.apple.quarantine` remains the route that needs no dialog at
all and worked every single time it was tried.

## 5. The desktop checks

Run on a fresh `unzip` of the release archive at `~/prism-mac/r4/PRISM/PRISM.app`, with the
quarantine attribute cleared before the first launch for the reason in 4.3. Every effect claimed
by the interface was checked from outside with `ps`, the suspension journal and the log file.

| # | Check | Result |
|---|---|---|
| 1 | Sort, filter, selection | PASS |
| 2 | Suspend and Resume | PASS |
| 3 | Change priority | PASS, and raising correctly refused |
| 4 | Emulated CPU limit | PASS, measured |
| 5 | Crash recovery | PASS, matches ADR-0011 |
| 6 | End task and Force kill | PASS |
| 7 | Refusal on another user's process | NOT TESTED, see 6.1 |
| 8 | Keyboard and focus rings | PASS |
| 9 | Full screen and Cmd+Q | PASS; edge-drag resize NOT TESTED |

**1.** Filtering for `prism-demo` gave "1 of 459 processes". The CPU header sorted ascending, then
descending on a second click, putting the workload at the top at 24.9 % with PRISM itself at
0.8 %. Selecting a row filled the detail panel and enabled exactly the right buttons: Suspend,
Priority, End task and Force kill live, Resume dead because the process was not suspended.

**2.** Suspend moved the row to "Suspended by PRISM" at 0.0 % and said "The system stopped the
whole process"; `ps` reported `STAT=TN`, stopped by a signal. Resume put it back to "Waiting" at
25.0 %, and `ps` agreed.

**3.** Low: PRISM reported "set to Low. The system confirmed it", its Priority column went from 26
to 12, and `ps -o nice` went from 0 to 19. High was refused, which is CAP-4 working:
"Access denied: … Raising a priority, or changing another user's process, needs privileges PRISM
does not have." The priority stayed where it was and nothing crashed. Returning to Normal is
refused for the same reason, because that is a raise too; this is ordinary Unix behaviour and the
Settings page says so in advance.

**4.** The dialog is honest before it acts: "Emulated: PRISM stops and continues the process in
short cycles, so the limit is approximate. It cannot hold a process below 5 % of what it would
use." A 25 % limit on a workload that asks for 25 % measured 25.0 % of the machine, which proves
nothing, so the limit was lowered to 10 % while the workload still wanted 25 %. Measured from
outside over 20 s: **84.0 % of one core = 10.5 % of the 8-core machine**. Sampling the process
state showed the duty cycle plainly: `RN RN RN RN RN TN TN TN`. The limiter bites, and it lands
0.5 points over the limit, which is what "approximate" should look like.

**5.** With the 10 % limit running, PRISM was killed with SIGKILL. Its journal held the claim,
`pid=… reasons=CPU_LIMITER … cause=CPU limit 10 %`. The workload was then left stopped on purpose,
to stand for a crash during the limiter's stop phase, and PRISM was started again. It resumed
nothing by itself. It logged "1 process(es) may have been left suspended by an earlier session of
PRISM. The Processes page lists them; PRISM resumes none of them by itself", put "1 possibly left
suspended" with a Review button beside the filter, and counted it on the Overview as "Left
suspended 1". The review dialog says "It is stopped. That does not prove the stop is PRISM's:
another program may have stopped it", and the Resume confirmation warns again before acting. After
Resume the log recorded "[continued with SIGCONT after the identity was checked]", `ps` showed the
process running, and the orphan journal was closed. This is ADR-0011 exactly: "a journal entry is
a claim. PRISM resumes nothing by itself."

**6.** Two workloads were started so each verb got its own target. End task warns "The process
decides whether to end. It may save its work first, or ignore the request" and logged
"[SIGTERM sent after the identity was checked]". Force kill warns "The process is terminated at
once. Work it has not saved is lost", its button is the only red one on the page and Cancel is the
default, and it logged "[SIGKILL sent after the identity was checked]". PRISM reported "Force
termination requested … The table shows when it has ended" rather than claiming a success it had
not yet observed. Both PIDs were gone from the kernel.

**8.** Tab moves through the Settings page in a sensible order and every stop draws a clear indigo
focus ring; the Units control was zoomed into to be sure it is a real focus ring and not a
selection highlight. The Settings page's capability table matches every measurement above: End
task "Native soft", Force kill "Native hard", Suspend and Resume "Native hard", Change priority
"Native soft -- The nice value; without privileges a priority can be lowered, not raised", CPU
limit "Emulated -- A duty cycle PRISM runs; approximate, and only while PRISM runs", Memory limit
"Unavailable -- Not available on this system: memory signals are not validated", OOM Guard
readings "Not validated". The OOM Guard page agrees and keeps its three automatic-intervention
boxes disabled.

**Extra: the signal path releases what it holds (LIFE-5).** `verify-image.sh` sends SIGTERM but
only asserts that the process ends within 20 s and leaves nothing behind; it does not check that
the exit hook does its work. That was checked by hand. With a 10 % limit running, the workload was
cycling (`TN TN TN TN TN RN TN RN TN RN`). One SIGTERM to PRISM, and the workload ran solidly for
the next 15 seconds (`RN` fifteen times), the journal closed with `end 0`, and the log carries the
hook's own line, "[srm-exit-hook] prism-demo (PID …) was resumed: PRISM no longer holds it." A
signal exit writes no "Shutdown started" or "Shutdown complete"; those belong to the controlled
path (Cmd+Q, window close), and the hook says nothing when it has nothing to release, which is
what ADR-0011 describes. Both behaviours were seen in the same session, so the difference is the
design and not a gap. Worth adding to the verifier, since nothing automated covers it.

**9.** Full screen rescales the whole layout correctly on Settings, Limits and OOM Guard alike,
with nothing clipped. The smallest size is enforced in code rather than left to the window
manager: `MainWindow` binds `MIN_WIDTH 720` and `MIN_HEIGHT 480` onto the stage through
`MinimumWindowSize`, against a default of 1100 x 700. Dragging the window's edge down to that
limit could not be exercised here, because the screen-control tool refuses to click a window
border. Cmd+Q quit cleanly: "Shutdown started" and "Shutdown complete: monitoring
and its executors are stopped" 24 ms apart, the journal folder emptied, and the settings file
written.

## 6. Findings for the team

### 6.1 On macOS the process list holds only the current user's processes

The Overview counts 1,211 processes; the Processes page lists 459. The kernel on that Mac had
1,194, of which 462 belonged to the current user (a second person was logged in, and root owned
192). Filtering the list for "root" gives "0 of 459 processes. No process matches the filter."

PRISM does not filter by user: `OshiHost` passes `os::getProcesses` straight through and there is
no user comparison anywhere in `prism.srm`. The cross-platform metrics library drops the processes
whose details an unprivileged process cannot read on macOS, so they never reach PRISM at all.

PRODUCT_SPEC defines an observed process as "any process visible in monitoring", and CAP-4 says
processes of other users "are generally out of reach without elevation. Operations on them are
expected to return `ACCESS_DENIED`, which is a normal outcome and is shown as such." On macOS they
are not merely out of reach: they are invisible, so there is nothing to operate on and nothing to
refuse. The team should decide between giving CAP-4 a macOS exception and building the list from a
source that sees every process.

This is why check 7 is NOT TESTED. The ACCESS_DENIED path itself is verified by check 3.

### 6.2 The menu bar is the JavaFX default

PRISM's menu bar has only Apple and PRISM, and the PRISM menu holds Hide PRISM, Hide Others, Show
All and Quit PRISM. There is no View or Window menu, so there is no Enter/Exit Full Screen
command, and Ctrl+Cmd+F, the standard macOS shortcut, does nothing; Escape does not leave full
screen either. The only way out of full screen is to push the pointer to the top of the screen and
click the green button. There is also no "About PRISM". Polish, not a blocker.

### 6.3 A JavaFX internal failure seen once in round 1

`prism-2026-11-29.0.log` holds one uncaught `NullPointerException` from
`javafx.stage.PopupWindow.lambda$bindOwnerFocusedProperty$0`, reached through
`Window.setFocused` from the Glass window event handler: a popup's owner-focused binding fired
with a null value. PRISM's uncaught-exception handler caught it and the application carried on. It
was not reproduced in this round. Recorded so it is not lost; it is inside JavaFX, not in
`prism.srm`.

## 7. What this round does not cover

- **The Gatekeeper first-open flow of ADR-0020 is unverified.** Sections 4.3 and 4.4 say why: on
  this Mac the unidentified-developer approval branch does not complete, so an ad-hoc-signed
  application cannot be approved by hand, while a notarized one opens normally. The flow could
  not be exercised and must be retested after a restart of this Mac, or on another Mac, before
  1.0.0 is called done on macOS. A notarized build would not depend on it at all.
- Dragging a window edge to resize was not tested; the screen-control tool in use refuses to click
  a window border. Full screen exercises the same layout code harder.
- Refusal on a process belonging to another user: not possible on macOS, see 6.1.
- Nothing was tested on Windows or Linux in this round, and nothing here says anything about them.
- Everything here was measured on battery. Nothing throttled during the measurements, as section 1
  records, but round 1's figures were taken on mains and the two are not directly comparable.
