PRISM - Process & Resource Interactive System Manager

Run PRISM.app. No Java installation is needed. Keep this folder together: the application uses the
files next to it. Ordinary monitoring needs no administrator rights.

Opening it the first time
-------------------------
This build is not signed with an Apple Developer ID and is not notarized, so macOS does not open
it on a double-click. Clear the quarantine attribute before you open it the first time:

    xattr -dr com.apple.quarantine PRISM.app

That is the route that always works, and it is the one this build was validated with. Do it before
the first open, not after: on macOS 26.6.2 a copy that has once been launched while the attribute
was still set can stay unopenable afterwards, and removing the attribute then does not help. If
that has already happened, unpack a fresh copy from the archive and clear the attribute on that
one. Do not turn Gatekeeper off.

Apple's own two routes may also work, depending on the Mac:

  * in Finder, hold Control and click PRISM.app, choose Open, then Open again in the dialog; or
  * open it once, then go to System Settings > Privacy & Security, scroll to Security and press
    Open Anyway beside the message about PRISM.

Both were tried on macOS 26.6.2 on 2026-11-30 and neither opened the application there: Gatekeeper
showed its ordinary "cannot verify" dialog, Open Anyway was offered and pressed, and the result
was a PRISM icon in the Dock with no window and no error. That Mac behaved the same way with an
eight-line test application that was ad-hoc signed and quarantined, so it is not something about
PRISM; whether it is that machine or that version of macOS is not established. On 2026-12-02 the
same Mac was checked again: a notarized application given the same quarantine attribute opened
normally there, so what fails is the approval of an application Gatekeeper will not accept, and a
notarized build of PRISM would need none of this.

Apple's two routes do work, but only in this order, and the order is easy to get wrong:

  1. unpack the archive;
  2. in Finder, MOVE PRISM.app out of the folder you unpacked it into, to Applications or
     anywhere else, BEFORE opening it even once;
  3. then Control-click > Open, or System Settings > Privacy & Security > Open Anyway.

Step 2 is not optional and a terminal "mv" will not do instead: until the application is moved in
Finder, macOS runs it under App Translocation, from a read-only copy that still carries the
quarantine attribute, and refuses the copy it just launched -- an icon appears in the Dock and no
window ever opens. A copy that has already been refused once while quarantined stays refused, so
if that has happened, unpack a fresh one. Done in the right order this was seen to work on macOS
26.6.2 on 2026-12-02. The evidence is in docs/evidence/macos-final-2026-11-30.md.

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
