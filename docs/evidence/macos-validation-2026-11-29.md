# macOS validation (2026-11-29)

**Status: PASS with gaps.** Run on 2026-11-29 on a borrowed Apple Silicon Mac, in one session. PRISM had never
been run by hand on a real Mac before: everything macOS here was written against Apple's documentation and
checked only by tests, in CI and now on this machine.

Every result is PASS, FAIL or NOT TESTED, with what was seen. The values come from PRISM's own log and window,
from `ps`, `top`, `vm_stat`, `memory_pressure`, `ioreg`, `diskutil`, `ifconfig`, `netstat` and `jcmd`, and from
captures of PRISM's own window (never the screen).

## Build and system

| Item | Value |
|---|---|
| Commit under test | `main` at `9e3fcfe`, plus the branches this trip produced |
| System | macOS 26.6.2 (build 25G83), Darwin 25.6.0, Apple M2, 8 logical processors, 16 GiB, page size 16384 bytes |
| Display, locale, power | built-in Retina 2560 x 1600, `tr_TR`, AC power |
| JDK, Maven, Node | Temurin 25.0.5+8, Maven 3.10.0 (wrapper), Node v26.13.1 |
| How PRISM was started | `./mvnw javafx:run` for the first checks, then the `PRISM.app` of W5 for the rest |
| Log line | `Detected system: macOS (os.name=Mac OS X, os.version=26.6.2, os.arch=aarch64)` |

## The full gate on this Mac

`./mvnw -B clean verify` on `main`: **2592 tests, 1 failure, 0 errors, 66 skipped, 05:22 min.** Every skip reads
"Disabled on operating system: Mac OS X"; there is no other skip reason.

The one failure repeats and is **not a product defect**. `CpuLimitIntegrationTest`'s
`aProcessStoppedByAnotherProgramIsNeitherHeldNorContinuedByTheLimiter` starts the demo with
`busy(Math.min(2, PROCESSORS))`, and `busy` tells the demo to use `floor(100000 * workers / PROCESSORS) / 1000`
per cent of the whole machine: on this 8-processor Mac that is exactly 25.000 %, and the test then applies a
25 % limit. LIM-8 says a target already under its cap is not suspended at all, so the limiter never calls
suspend, never sees `STOPPED_ELSEWHERE` and never reports `PAUSED_EXTERNAL_STOP`; all 8 attempts failed in both
runs. The same log shows `cpu-limit: processors=8 workers=4 unlimited=50.19%`, which is the arithmetic. On the
3-core hosted macOS runner two workers are about 67 %, well above 25 %, so it passes there.
**Recommended fix:** `busy(Math.min(4, PROCESSORS))`, which is what `busy`'s own javadoc describes ("up to four
logical processors' worth of the machine, so that a limit has room on any machine"). Not changed here: this
trip was to fix product defects, not tests.

Because surefire stops the build, Spotless, JaCoCo and SpotBugs never ran in that invocation. Run again with
that one method excluded on the command line (nothing in the repository changed), the gate is **BUILD SUCCESS**
with enforcer, Spotless check, JaCoCo report and SpotBugs check all passing.

`-Pui-snapshots` renders 1806 PNGs and has **three further failures**, all in
`prism.srm.ui.shell.KeyboardRoutesSceneTest` and all one cause: **Enter does not activate a focused JavaFX
button on macOS, where Space does.** That is the macOS convention (Enter is for the default button), the tests
encode the Windows one, and the third is named `spaceEnterAndEscapeDoWhatTheyDoInWindows`. The measured line is
`"space opens: 1", "enter opens: 1"` where the test wants `"enter opens: 2"`. Not a product defect; the
expectations need to be platform-aware, or the detail sheet needs its own Enter handler if "Enter opens it" is
a requirement on every system.

## The macOS suites, run on their own

| Suite | Result |
|---|---|
| `JnaMacosTest`, `MacosProcessControllerTest`, `MacosControlIntegrationTest`, `KinfoProcTest`, `MacosUserFoldersTest`, `SuspensionJournalTest`, `ArchitectureTest`, `HostPlatformTest` | **129 tests, 0 failures, 0 errors, 2 skipped** |
| `OomGuardIntegrationTest` + `OomResidentValidationTest` | **8 tests, 0 failures** |
| `CpuLimitIntegrationTest` | 8 tests, 1 failure, twice: the test-sizing defect above |
| Hook tests (`node --test .claude/hooks/*.test.mjs`) | **326 tests, 0 failures** |

`oom-signal:` over three runs, verbatim:

```
oom-signal: os=Mac OS X total=16384MiB baseline=6895MiB M=512MiB fall=381MiB (0.75 M) recovery=428MiB (0.84 M)
oom-signal: os=Mac OS X total=16384MiB baseline=6915MiB M=512MiB fall=367MiB (0.72 M) recovery=396MiB (0.77 M)
oom-signal: os=Mac OS X total=16384MiB baseline=6877MiB M=512MiB fall=224MiB (0.44 M) recovery=264MiB (0.52 M)
oom-signal: signal not characterised on macOS (reported, not failed; O17)
```

`oom-resident:` verbatim:

```
oom-resident: os=Mac OS X idle=48MiB M=256MiB first=312MiB second=312MiB gone=true
```

So on a real Mac the available-memory reading tracks much better than the 0.23 to 0.28 M of CI, but not
dependably: the third run fell below the half of M that Windows and Linux are held to. The per-process
resident memory is reliable: 312 MiB for 256 MiB held, in two listings, and the record gone after the exit,
which is the same shape as Linux's 311 MiB and Windows' 309 MiB. What follows from that is in
[macos-oom-signal-investigation.md](macos-oom-signal-investigation.md).

## The UI snapshots

1806 PNGs were rendered and a representative set inspected (Overview, Processes, Performance, Limits, OOM
Guard, Logs, Settings, a selected row, the CPU limit, memory, OOM management, force-kill and already-running
dialogs, light and dark). **No visual defect was found**: restrained, dense, aligned; no gradient, glass or
decorative badge; both themes complete; IBM Plex Sans renders (and `TypefacesTest` passed). One limit of the
snapshots: they are rendered at 1x (a `matrix-*-1440x900.png` is 1440 x 900 pixels), so they say nothing about
Retina sharpness. That was judged on the real window instead, captured at 2x.
## PRISM on the desktop

**How much of this could be driven, and why not more.** PRISM was started and watched, and its window was
captured, without trouble. Driving it was another matter: the desktop-control tools this session has act on an
application in the background through macOS accessibility, and a JavaFX window in the background accepts a
press on a button but not a click on a row of its process table, not text typed into the filter and not a
scroll of the table. The only alternative offered was full-screen control, which captures the whole screen and
this trip forbids. So the checks that need a selected process are **NOT TESTED through the window**. Where the
mechanism behind such a check was proved another way on this same Mac, the row says so; that is evidence about
the mechanism, not about the window.

| # | Check | Result | What was seen |
|---|---|---|---|
| 1 | Start-up and threads | **PASS** | The window opened. The log named the system. 1.0 s from `PRISM started on Java 25.0.5` to `Process monitoring started: every 2 s, 8 logical processors`. `jcmd Thread.print` showed `srm-system-monitor`, `srm-process-monitor` and `srm-limiter` and nothing else of PRISM's, beside JVM and JavaFX threads, `JNA Cleaner` and 7 common-pool workers, all of which ARCHITECTURE.md's thread table allows. `srm-process-details`, `srm-process-control`, `srm-journal` and `srm-recovery` had not been needed yet, which is what the table says. |
| 2 | Overview | **PASS (as this commit intends)** | CPU and Memory matched independent readings: PRISM showed 9,7 GiB of 16,0 GiB in use, 60,8 %, while `vm_stat` gave free 15770 + inactive 399433 pages × 16384 = 6,34 GiB available of a 17179869184-byte total, i.e. 9,66 GiB used, 60,4 %. Uptime and the system name matched `uptime` and `sw_vers`. **Disk and Network read "Unavailable — No value read from the system"**, which is what `9e3fcfe` does on macOS; W3 fixes it. OSHI listed `disk0`-`disk3` and `en0`, `awdl0`, `llw0`; `diskutil list` and `ifconfig -l` are in the W3 record. |
| 3 | Processes | **PARTLY PASS** | The table listed 447 processes against 791 in the Overview's system count, and the columns matched `ps` exactly for the rows on screen: PID 647 49,1 MiB against `ps` RSS 50272 KiB; 636 45,2 against 46288; 684 28,1 against 28784; 633 59,8 against 61168; CPU 0,0 % for all four, state "Waiting" against `ps` state `S`. The Priority column showed Mach priorities (31, 4), which is right: ARCHITECTURE.md says macOS lists a priority that stands for no level, so no level is marked. **NOT TESTED: sorting, the filter, a long name, selection across refreshes, a process exiting while selected** — each needs a click or a keystroke the background could not deliver. |
| 4 | Process control on a demo | **NOT TESTED through the window.** The mechanism was proved on this Mac by `MacosControlIntegrationTest` (7 tests, 0 failures: suspend, resume, priority, end task and force kill against real processes, with the identity checked through `sysctl(KERN_PROC_PID)` before each signal) and by the image probe, which asked the real runtime to act on PRISM's own process and got `ACCESS_DENIED ... It is PRISM's own process` for all five actions, with the process alive afterwards (SAFE-2). A refusal on a process of another user was not asked: the only way to ask it safely is through PRISM's own protection layer, which needs a selected row. |
| 5 | Emulated CPU limit | **NOT TESTED through the window.** `CpuLimitIntegrationTest` measured the limiter against real demo processes on this Mac: 7 of its 8 tests passed, and the one that failed is the sizing defect above, not the limiter. One of the passing runs is recorded in the log as `processors=8 workers=4 unlimited=50.19% limit=25% ... windows=[26.46, 25.22, 26.01, 25.26] status=ACTIVE_THROTTLING suspends=112`, i.e. the mean and every window within one point of the 25 % cap, well inside the spec's 8 and 15 points. |
| 6 | Native limits are unavailable, and said to be | **PASS** | The Settings page's capability table read: End task Native soft "The termination signal; the process may handle or ignore it"; Force kill Native hard; Suspend and Resume Native hard; Change priority Native soft; **CPU limit Emulated, "A duty cycle PRISM runs; approximate, and only while PRISM runs"**; **Memory limit Unavailable, "Not available on this system: memory signals are not validated."**; OOM Guard readings Not validated. That is the spec's macOS column exactly, and no native limit is offered anywhere. |
| 7 | OOM Guard page | **PASS** | State Normal, Available 6,5 GiB 41 %, "Automatic intervention is off", monitoring on with the default thresholds, the managed list and the action log both present and empty, and under the three intervention switches, all disabled: **"Not available on this system: memory signals are not validated. OOM Guard warns and logs only."** |
| 8 | Crash recovery (ADR-0011) | **NOT TESTED through the window.** Proved on this Mac by `CpuLimitIntegrationTest`'s hard-kill tests, which passed: a child session limiting a demo is killed, the next session reads the journal, lists the process as possibly left suspended, resumes nothing by itself, and resumes it only on the user's request (`RESUMED`, "continued with SIGCONT after the identity was checked"). |
| 9 | Per-user folders | **PASS** | Logs in `~/Library/Logs/PrismSystemResourceManager` (`prism-2026-11-29.0.log`), settings and state in `~/Library/Application Support/PrismSystemResourceManager` with `prism.instance.lock` and `journal/` below it. Exactly what `MacosUserFolders` and ADR-0007 say. The image verification repeated it under a redirected home. |
| 10 | Appearance (UI-7) | **PASS** | With Theme = System, PRISM was dark while macOS was Dark; the person switched macOS to Light while PRISM ran and PRISM followed, with no restart. Theme = Dark then held PRISM dark over a Light system, and the native title bar stayed the system's light one in both: no Windows high-contrast style appeared anywhere. The choice persisted to `prism.settings`. |
| 11 | Keyboard | **NOT TESTED.** Needs keystrokes the background could not deliver. Two things were seen in passing: the navigation shortcuts are Cmd-based on macOS (the Limits entry's tooltip read "Limits ⌘4"), and the offscreen suite shows that a focused button answers Space and not Enter on macOS, which is the platform's own convention. |
| 12 | Window | **PARTLY PASS** | **Closing with the window's own close button ran the controlled shutdown**: "Shutdown started." then "Shutdown complete: monitoring and its executors are stopped.", no process of the image left, and the demo the session had started kept running (LIFE-2). SIGTERM was also checked, in the image verification: it ends PRISM within 20 s by the shutdown hook's path and leaves nothing. **NOT TESTED: resizing to the minimum size, full screen, and Cmd+Q**, which need a drag or a keystroke. |
| 13 | Second instance (ADR-0013) | **PASS** | A second launch showed the dialog "PRISM does not start — PRISM is already running for this user, or is still closing. Only one PRISM may run at a time, so that two never limit the same process: switch to the window that is open, or try again in a moment.", and the first PRISM went on running. Repeated in the image verification against the bundle. |
| 14 | Size units | **PASS** | Switching to GB / MB turned the Overview's memory from 9,7 GiB of 16,0 GiB into 10,4 GB of 17,2 GB, which is the same 16 GiB in decimal units; switching back restored it. |

## Findings

1. **`CpuLimitIntegrationTest.aProcessStoppedByAnotherProgramIsNeitherHeldNorContinuedByTheLimiter` cannot pass
   on a Mac with 8 or more logical processors.** Cause, arithmetic and recommended one-line fix above. A test
   defect, not a product defect, and the only failure of the gate on this Mac.
2. **Three `KeyboardRoutesSceneTest` cases cannot pass on macOS**, all because a focused JavaFX button answers
   Space and not Enter there. They run only under `-Pui-snapshots`, so the plain gate is unaffected. Also a
   test-expectation defect; whether PRISM should add its own Enter handler for the details sheet is a product
   question the team should answer.
3. **The Overview counts 791 processes while the Processes table lists 447.** Measured directly against
   OSHI on this Mac: `getProcessCount()` answers 790 and `getProcesses()` returns 445, while `ps -axo pid=`
   lists 770. So the Overview shows the kernel's count (MON-6) and the table shows the processes an
   unprivileged user can actually read a snapshot for, which on macOS is a little over half. Both numbers are
   honest and neither is a defect, but nothing in the UI says why they differ, and the gap is far larger than
   on Windows. Worth a word on the Processes page or in the documentation.
4. **jpackage cannot express a `0.x` version as a macOS `CFBundleVersion`.** Found while building the image;
   handled and recorded in ADR-0020. The team has to settle what happens at the 1.0 release, where the build
   version would step down.
5. **Kit finding, for the team's own tooling:** `~/prism-mac/kit/setup.sh` runs `git bundle verify` from
   outside a repository, which git 2.50 refuses ("not a git repository"). The bundle was verified separately
   and the clone made by hand; the script should `cd` into a repository, or use `git -C`, before verifying.

## What this validation does not cover

- Every W2 row marked NOT TESTED above, and the reason there.
- A double-click start from Finder, and what Gatekeeper shows a user who downloads the archive. What a user
  will see is derived from the signature facts in
  [macos-image-2026-11-29.md](macos-image-2026-11-29.md), not from a run.
- An Intel Mac, a macOS older than 26, a second display, and any display scale other than this Mac's.
- Memory pressure: nothing here pushed the Mac into WARNING or beyond. OOM Guard's states above NORMAL were
  not seen on a real Mac, only in the integration tests.

## Screenshots

Of PRISM's own window only, captured at the display's 2x scale ([macos-validation-2026-11-29/](macos-validation-2026-11-29/)).
The blocks over two of them are redactions of the macOS user name and home path, not layout faults.

| File | What it shows |
|---|---|
| `w2-01-overview-1.png` | the Overview on `9e3fcfe`: CPU and Memory live, Disk and Network "Unavailable" |
| `w3-overview-totals-1.png` | the same page with the `mac/device-layers` branch: "Disk Read 53,2 MiB/s" and a Network graph |
| `w2-07-oom-guard-1.png` | the OOM Guard page saying why automatic intervention is not available here |
| `w2-06-settings-capabilities-1.png` | the capability table: CPU limit Emulated, Memory limit Unavailable, readings Not validated |
| `w2-10-appearance-system-light-1.png` | PRISM after the person switched macOS to Light while it ran |
| `w2-13-second-instance-1.png` | the second launch refused (ADR-0013) |

## The three branches this trip produced

| Branch | What it changes | Gate at its last commit |
|---|---|---|
| `mac/device-layers` | `MacosDeviceLayers` and its registry, wired in `HostPlatform`; the ADR-0005 amendment | 2624 tests, 0 failures, 72 skipped, BUILD SUCCESS |
| `mac/app-image` | `packaging/macos/`, the `package-image-macos` profile, the CI job, ADR-0020, the image evidence | 2610 tests, 0 failures, 72 skipped, BUILD SUCCESS |
| `mac/evidence` | this file, the OOM-signal investigation, and the four sentences below | see RESULTS.md |

Every gate above was run with the one method of the sizing defect excluded on the command line, because
surefire stops the build before Spotless, JaCoCo and SpotBugs otherwise. Nothing in the repository was
changed to make a build pass, and the full gate's result is recorded above exactly as it came out.

`verify-image.sh` on the macOS image: 49 PASS, 0 FAIL, 0 NOT TESTED, verdict ACCEPTED
([macos-image-2026-11-29.md](macos-image-2026-11-29.md), on `mac/app-image`).

## What this corrects

Four statements that this run disproves, changed on this branch:

- `docs/MILESTONES.md`, milestone 3: "The Linux and macOS folder rules are unverified on real systems."
  The macOS rules are now verified, twice: by hand against the running application, and by
  `verify-image.sh` under a redirected home.
- `docs/adr/0007-per-user-folders-and-log-files.md`: "Verified on Windows only … The Linux and macOS
  rules are unit-tested with an injected environment and have never run on those systems."
- `MacosUserFolders`: three javadoc sentences reading "Not run on macOS yet."
- `MacosProcessController`: "Not run on macOS yet", which CI has made untrue since milestone 8 and which
  this run makes untrue on a desktop as well.
