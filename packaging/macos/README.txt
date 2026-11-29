PRISM - Process & Resource Interactive System Manager

Run PRISM.app. No Java installation is needed. Keep this folder together: the application uses the
files next to it. Ordinary monitoring needs no administrator rights.

Opening it the first time
-------------------------
This build is not signed with an Apple Developer ID and is not notarized, so macOS refuses to open
it on a double-click and offers only Move to Trash or Done. Two documented ways to open it anyway:

  * In Finder, hold Control and click PRISM.app, choose Open, then Open again in the dialog; or
  * open it once, then go to System Settings > Privacy & Security, scroll to Security and press
    Open Anyway beside the message about PRISM.

You only have to do this once. Do not turn Gatekeeper off.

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
