PRISM - Process & Resource Interactive System Manager

PRISM.app is the whole application: no Java installation is needed, and you can keep it anywhere,
for example in Applications. Ordinary monitoring needs no administrator rights.

Opening it the first time
-------------------------
This build is not notarized by Apple, so macOS does not open it on a plain double-click. Use one of
the two ways below for the FIRST open; after that PRISM opens normally. Do not turn Gatekeeper off.

A. In Finder

  1. Unpack the archive.
  2. In Finder, drag PRISM.app out of the unpacked PRISM folder, for example into Applications,
     before you open it even once. This step matters: until the application has been moved in
     Finder, macOS runs it from a hidden read-only copy and refuses it again however you approve
     it. Moving it with "mv" in Terminal does not count.
  3. Double-click PRISM.app. macOS says it cannot verify that PRISM is free of malware; press Done.
  4. Open System Settings > Privacy & Security, scroll down to Security and press Open Anyway beside
     the message about PRISM, then confirm. PRISM starts.

B. In Terminal, before the first open

    xattr -dr com.apple.quarantine PRISM.app

  Then open PRISM.app as usual. No dialog appears.

If PRISM was double-clicked before either of these was done, macOS may keep refusing that copy:
unpack a fresh one from the archive and start again.

The demo workload
-----------------
PRISM.app/Contents/MacOS/prism-demo is a controllable workload to try limits on, from a terminal:

    PRISM.app/Contents/MacOS/prism-demo --cpu 25 --memory 256MiB --duration 5m
    PRISM.app/Contents/MacOS/prism-demo --help

Where PRISM keeps its files
---------------------------
Logs in     ~/Library/Logs/PrismSystemResourceManager
Settings in ~/Library/Application Support/PrismSystemResourceManager

What macOS does not offer
-------------------------
macOS has no documented way to impose a hard CPU or memory cap on a process that is already
running, so PRISM offers only its emulated CPU limit there, which stops and continues the process
in short cycles and says that it is approximate. A memory limit is not offered at all, because the
memory reading PRISM can get on macOS is not validated; OOM Guard therefore monitors, warns and
logs on macOS and takes no action by itself. End task, Force kill, Suspend, Resume and Change
priority all work.
