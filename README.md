<picture>
  <source media="(prefers-color-scheme: dark)" srcset="docs/images/readme/logotype-dark.svg">
  <img src="docs/images/readme/logotype.svg" height="98" alt="PRISM: Process &amp; Resource Interactive System Manager">
</picture>

See what your computer is running, and take control of it.<br>
A desktop system monitor and process manager for Windows, Linux and macOS.

**[Download 1.0.0](https://github.com/prism-srm/PRISM/releases/latest)** &nbsp;·&nbsp;
[Features](#what-it-does) &nbsp;·&nbsp; [Platform support](#platform-support) &nbsp;·&nbsp;
[Build from source](#build-from-source) &nbsp;·&nbsp; [Architecture](docs/ARCHITECTURE.md)

<br>

<img src="docs/images/readme/tour-dark.gif" width="100%" alt="A short tour of PRISM: Overview, Processes, Performance, Limits, OOM Guard, Logs and Settings">

<sub><i>PRISM 1.0.0 on Windows 11: a quick pass through every page.</i></sub>

PRISM shows CPU, memory, disks, network and every running process, live, and lets you act on what you see:
end or suspend a process, change its priority, cap its CPU or memory, and let OOM Guard step in before the
machine runs out of memory. Ordinary monitoring needs no administrator or root rights.

It is the Operating Systems course project of Team Prism, written in Java 25 and JavaFX.

## Download

| System | File | To start |
|---|---|---|
| **Windows** 10 / 11, x64 | [prism-1.0.0-windows-x64.zip](https://github.com/prism-srm/PRISM/releases/download/v1.0.0/prism-1.0.0-windows-x64.zip) | Unzip and run `PRISM.exe` |
| **Linux** x64 | [prism-1.0.0-linux-x64.tar.gz](https://github.com/prism-srm/PRISM/releases/download/v1.0.0/prism-1.0.0-linux-x64.tar.gz) | `tar -xzf` it and run `PRISM/bin/PRISM` |
| **macOS** 11+, Apple Silicon | [prism-1.0.0-macos-arm64.zip](https://github.com/prism-srm/PRISM/releases/download/v1.0.0/prism-1.0.0-macos-arm64.zip) | Unzip; see the first open below |

Each download carries its own Java runtime: there is nothing else to install. Verified on Windows 11,
Ubuntu 24.04 and macOS 26; SHA-256 checksums are on the [release page](https://github.com/prism-srm/PRISM/releases/tag/v1.0.0).

> [!NOTE]
> The builds are not code-signed. On Windows, SmartScreen may warn the first time: choose **More info → Run anyway**.

<details>
<summary><b>Opening PRISM on macOS the first time</b></summary>

<br>

PRISM is not notarized, so macOS asks once. Either:

1. In **Finder**, drag `PRISM.app` out of the unzipped folder, for example into Applications, **before opening it**.
2. Double-click it and press **Done** when macOS says it cannot verify the app.
3. Open **System Settings → Privacy & Security** and press **Open Anyway**.

Or, before the first open, run `xattr -dr com.apple.quarantine PRISM.app` in Terminal. Never turn Gatekeeper off.
The details are in [packaging/macos/README.txt](packaging/macos/README.txt).

</details>

## What it does

- **Live system view.** CPU, memory, disk and network over the last 60 seconds, with every logical processor,
  disk and network interface on the Performance page.
- **Every process, searchable.** CPU, memory, I/O, threads, priority, user and state, refreshed every two seconds;
  the path and command line of the selected one.
- **Process control.** End task, Force kill, Suspend, Resume and Priority. PRISM will not act on itself or on
  critical system processes, and when the system refuses, it says so in plain words.
- **Resource limits.** Cap a process's CPU or memory: Job Objects on Windows, systemd scopes on Linux, and a
  duty-cycle limiter where the system offers no native cap.
- **OOM Guard.** Watches memory pressure and can lower the priority of, suspend or end the processes you hand it,
  before the system runs out of memory.
- **Safe after a crash.** A journal records every process PRISM suspends, so if PRISM itself is killed, they are
  resumed the next time it starts.

<table>
  <tr>
    <td width="50%">
      <img src="docs/images/readme/overview-dark.png" alt="The Overview page with CPU, memory, disk and network graphs of the last 60 seconds">
      <p align="center"><sub><i><b>Overview</b>: the whole machine at a glance</i></sub></p>
    </td>
    <td width="50%">
      <img src="docs/images/readme/processes-dark.png" alt="The Processes page with the details of the selected process">
      <p align="center"><sub><i><b>Processes</b>: every process, its details and its controls</i></sub></p>
    </td>
  </tr>
  <tr>
    <td width="50%">
      <img src="docs/images/readme/performance-dark.png" alt="The Performance page with a graph for every logical processor">
      <p align="center"><sub><i><b>Performance</b>: every processor, disk and interface</i></sub></p>
    </td>
    <td width="50%">
      <img src="docs/images/readme/limits-dark.png" alt="The Limits page with a process held at a CPU limit">
      <p align="center"><sub><i><b>Limits</b>: CPU and memory caps per process</i></sub></p>
    </td>
  </tr>
  <tr>
    <td width="50%">
      <img src="docs/images/readme/oomguard-dark.png" alt="The OOM Guard page with memory pressure and the managed processes">
      <p align="center"><sub><i><b>OOM Guard</b>: acts before memory runs out</i></sub></p>
    </td>
    <td width="50%">
      <img src="docs/images/readme/settings-dark.png" alt="The Settings page with what this system offers and how">
      <p align="center"><sub><i><b>Settings</b>: what this system offers, and how</i></sub></p>
    </td>
  </tr>
</table>

## Platform support

Each system offers different tools, and PRISM uses the documented one on each. Where a system has none, PRISM
says so rather than pretend; the **Settings** page lists what is available on the machine it runs on.

| | Windows | Linux | macOS |
|---|:---:|:---:|:---:|
| Monitoring and process control | ✓ | ✓ | ✓ |
| CPU limit | Job Object | systemd scope, or emulated | emulated |
| Memory limit | Job Object | systemd scope | – |
| OOM Guard | watches and acts | watches and acts | watches and warns |

On macOS the process list holds only your own processes. Every known limit is listed in the
[release notes](https://github.com/prism-srm/PRISM/releases/tag/v1.0.0).

<details>
<summary><b>Try it with the demo workload</b></summary>

<br>

Every download includes `prism-demo`, a bounded workload made to be limited and controlled safely:

```
prism-demo --cpu 40 --memory 256MiB --duration 5m
```

Find `prism-demo` on the Processes page, right-click it and choose **Manage**, then set a CPU limit on the Limits
page and watch its CPU drop to the cap. It exits by itself when its time is up.

</details>

## Build from source

You need JDK 25 (Eclipse Temurin). The Maven wrapper is included.

```bash
./mvnw javafx:run                           # start PRISM
./mvnw verify                               # the full gate: about 2,600 tests, SpotBugs, Spotless, JaCoCo
./mvnw -Ppackage-image -DskipTests package  # the Windows app image, in target/package
```

The design is described in [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md), the decisions behind it in
[docs/adr](docs/adr), and how it is tested in [docs/TESTING.md](docs/TESTING.md).

## Team Prism

<table>
  <tr>
    <td align="center" valign="top" width="33%"><a href="https://github.com/erdemdenizer"><img src="https://github.com/erdemdenizer.png?size=120" width="72" alt=""><br><b>erdemdenizer</b></a><br><sub>Architecture, monitoring, limits, OOM Guard, packaging</sub></td>
    <td align="center" valign="top" width="33%"><a href="https://github.com/erencatal"><img src="https://github.com/erencatal.png?size=120" width="72" alt=""><br><b>erencatal</b></a><br><sub>Processes, process identity, native control</sub></td>
    <td align="center" valign="top" width="33%"><a href="https://github.com/enessen0"><img src="https://github.com/enessen0.png?size=120" width="72" alt=""><br><b>enessen0</b></a><br><sub>Interface, safety rules, themes</sub></td>
  </tr>
</table>

What each member built, stage by stage, is in [docs/TEAM_TASKS.md](docs/TEAM_TASKS.md); the part of
[enessen0](https://github.com/enessen0) (interface, safety rules, shell) is described in
[docs/ENES_CONTRIBUTIONS.md](docs/ENES_CONTRIBUTIONS.md).

PRISM uses [OSHI](https://github.com/oshi/oshi), [JNA](https://github.com/java-native-access/jna) and
[OpenJFX](https://openjfx.io); their licenses are in [THIRD-PARTY-NOTICES.md](THIRD-PARTY-NOTICES.md).
