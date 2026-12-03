# Contributions of enessen0

This page describes the part of PRISM that [enessen0](https://github.com/enessen0) is responsible for:
the **user interface, the safety rules and the application shell**. It follows the three stages of
the course. The overall plan is in [TEAM_TASKS.md](TEAM_TASKS.md) and the staged releases are in
[ROADMAP.md](ROADMAP.md) and [COURSE_RELEASE.md](COURSE_RELEASE.md).

## Stage 1: milestone 5 checkpoint (22 October 2026)

The checkpoint is a read-only monitor: Overview, Performance and a Processes page with a table, sorting
and a filter. The code of milestones 1 to 5 was written in the team's working repository and
imported as one commit (see [CHECKPOINT.md](../CHECKPOINT.md)).

enessen0's area in this stage is the interface and its thread safety:

| Area | Where |
|---|---|
| Process table kept in place between refreshes, by process identity | `ui/processes/ProcessTableModel`, `ProcessOrder`, `ProcessFilter` |
| Handing background values to the user-interface thread without a queue | `ui/LatestValueRelay` |
| Application window, sidebar and status bar | `ui/shell/Shell`, `Sidebar`, `StatusBar` |

Commits of that day in this repository: the README and the team section.

## Stage 2: process control and safety (12 November 2026)

enessen0 integrated **223 files** of the user interface, the safety rules and the shell through
**five pull requests and 32 commits**, all authored as `enessen0`:

| Pull request | Content |
|---|---|
| #9 `feat/enes-safety-policy` | `ProtectionRules`, `ProcessControlService`, `ControlMessages` and their tests |
| #11 `feat/enes-theme-icons-resources` | `ThemeController`, `TitleBarTint`, `FolderOpener`, `InstanceLock`, icons, the bundled IBM Plex Sans typeface, the stylesheets, ADR-0008 and ADR-0009, `UI_GUIDE.md` |
| #10 `feat/enes-shell-and-core-ui` | the shell, value formatting, the graphs, the metric panels, Overview and Performance, with their tests |
| #14 `feat/enes-processes-and-control-ui` | the Processes page, the table, the actions and their confirmations, the control dialogs and the inspector; the old `CutTextTooltip` removed from `ui/processes` |
| #15 `feat/enes-limits-oom-logs-settings-ui` | the Limits, OOM Guard, Logs and Settings pages with their tests |

These files are the interface of the redesign that the 1.0.0 release is built on.

## Stage 3: PRISM 1.0.0

The release contains the whole product for Windows, Linux and macOS. The interface, the safety rules and
the shell described above are its user-facing layer. What the release covers and what is left is in
[COURSE_RELEASE.md](COURSE_RELEASE.md).

## What to explain in the oral review

**1. Safety rules (`ProtectionRules`).** They are applied before any action reaches the platform, so a
refused process is never touched. PRISM refuses: its own process (by PID), a process the system names as
its own (the idle and kernel process on Windows, PID 1 elsewhere), a process the system marks as
critical, and, as an extra defense only, a well-known system executable name. When criticality cannot
be determined, the action meets the system's own access checks, which answer "access denied". Every
result is shown in plain words and logged (`ControlMessages`).

**2. Newest value only (`LatestValueRelay`).** A producer may offer values faster than the interface
takes them. The relay keeps an `AtomicReference` with the newest value and schedules one delivery on
the user-interface thread; later offers only replace the value. At most one task ever waits on the
interface thread, so a slow frame cannot build a queue of stale updates.

**3. Capability-driven interface.** Each action carries a `CapabilityLevel`:
`NATIVE_HARD` (enforced by the system, the target cannot ignore it), `NATIVE_SOFT` (a native mechanism
without a strict guarantee, such as a request the target may decline), `EMULATED` (done by PRISM itself,
approximately, only while PRISM runs) or `UNAVAILABLE`. The interface shows the level and, when an action
is not possible, disables it with the reason (`DisabledReasons`).

**4. Theme and typeface (`ThemeController`).** The stylesheet holds the light values and, under
`@media (prefers-color-scheme: dark)`, the dark ones. `ThemeController` does not read the system itself:
for "follow the system" it sets no color scheme on the window, so JavaFX uses the platform's, also while
PRISM runs; "Light" and "Dark" set one. Popups have their own scene, so the mode is set on every window
that opens (ADR-0009). IBM Plex Sans is bundled so that the text looks the same on every system
(ADR-0008).

**5. Context menu of the process table (`SortMenu`).** A right click on a row opens the actions on the
selected process and, below them, **Sort by** with **Ascending** and **Descending**. The keyboard opens
the same menu (Shift+F10 or the Menu key), so everything can be done without a mouse. A right click on
the column headers opens the sort group alone, because a header is not a process. The same capability
and safety checks decide which action entries are enabled, and **Manage** starts managing a process for
limits.

## Where to look in the code

| Topic | Path |
|---|---|
| Safety rules | `src/main/java/prism/srm/application/ProtectionRules.java`, `ProcessControlService.java`, `ControlMessages.java` |
| Relay | `src/main/java/prism/srm/ui/LatestValueRelay.java` |
| Theme | `src/main/java/prism/srm/app/ThemeController.java`, `src/main/resources/prism/srm/ui/*.css` |
| Processes page and context menu | `src/main/java/prism/srm/ui/processes/` |
| Shell | `src/main/java/prism/srm/ui/shell/` |
| Tests | `src/test/java/prism/srm/application/`, `src/test/java/prism/srm/ui/` |
