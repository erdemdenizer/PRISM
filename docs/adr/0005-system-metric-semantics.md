# 0005. System metric semantics: CPU busy time and totals over physical devices

- Status: Accepted
- Date: 2026-10-05

## Context

Two of the system metrics have more than one defensible meaning, and the first
implementation showed that the choice is visible to the user.

**CPU.** On Windows there are two processor counters. *% Processor Time* is the share of
time the processors were not idle. *% Processor Utility* scales that by the frequency the
processor ran at relative to its nominal frequency, so it rises above the busy share
under turbo boost; Task Manager has shown it since Windows 8. OSHI reads the time-based
counters by default and offers the option `oshi.os.windows.cpu.utility` to read the
utility-based ones. Measured on the development machine, PRISM's value tracked
*% Processor Time* within a few points while *% Processor Utility* was 5 to 12 points
higher. Linux and macOS have only the time-based figure.

**Disk and network totals.** The system lists more devices than there is hardware.
Windows lists every filter driver bound to a network adapter as an interface with a copy
of the adapter's counters (36 interfaces for 3 adapters on the development machine); a
VPN tunnel counts traffic that the adapter underneath counts again; a mounted virtual
disk counts transfers that the disk holding its image file counts again; on Linux the
same holds for bridges, bonds and device-mapper volumes. A sum over everything that is
listed counts the same bytes several times.

## Decision

1. **The CPU percentage is busy time on every system.** `oshi.os.windows.cpu.utility`
   stays off. PRISM prefers one meaning across systems to matching Task Manager's number
   on Windows. No second CPU metric and no option is offered.
2. **Every disk and network interface is reported with its layer**: `PHYSICAL` (a
   hardware device at the bottom of the stack), `LOGICAL` (implemented in software on top
   of other devices or inside the machine), or `UNKNOWN` (the system does not say).
3. **A total is the sum over the physical devices only**, which is the traffic that
   crossed the machine's hardware. A logical device is never added to it. Every network
   interface, logical ones included, keeps its own rates in the snapshot; disks have no
   per-device rates there, because the specification asks for the disk total only.
4. **A total is absent rather than doubtful.** It is not produced when any listed device
   is `UNKNOWN`, when there is no physical device, or when the set of physical devices
   changed since the previous reading.
5. **The layer comes from a documented fact of the system, never from a device name.**
   - Windows interfaces: `ConnectorPresent` of `MIB_IF_ROW2`, which OSHI exposes and
     Windows sets "if there is a physical network adapter".
   - Windows disks: `BusType` of `MSFT_Disk` in the Storage Management API. Hardware
     buses are physical, a file-backed virtual disk is logical, anything else is unknown.
   - Linux and macOS: unknown for now. OSHI has no such fact there, so no total is
     produced on those systems until a source for it is written and run on them.

## Alternatives considered

- **Enable the OSHI utility option on Windows.** Matches Task Manager, but then 50% means
  something different on Windows than on Linux and macOS, and can exceed what "share of
  time busy" allows.
- **Sum every listed device.** The original behaviour for disks; multiplies the result by
  the number of layers.
- **Filter devices by name** (`br*`, `veth*`, "Virtual"). Names are conventions, are
  localized on Windows, and change; a wrong guess is silent.
- **Leave out every non-physical interface from the snapshot.** Hides traffic the user may
  care about, such as a VPN or a host-only network.
- **No total whenever a logical device exists.** Honest, but almost every development
  machine has a virtual adapter, so the total would rarely exist.

## Consequences

- On Windows the CPU value is compared with a *% Processor Time* counter when verifying,
  not with Task Manager, and the documentation says why the two differ.
- Traffic that never leaves the machine, such as between the host and a virtual machine on
  a host-only network, is not in the network total. It is visible on its own interface.
- On Linux and macOS the disk and network totals are absent until layer sources exist for
  them. Per-interface rates are available there.
- A storage space on Windows is `UNKNOWN`, which removes the disk total on machines that
  use one: it has not been established whether its member disks are listed as well.
- `DeviceRateTracker` implements rules 3 and 4 with no knowledge of the operating system
  and is tested with synthetic device topologies.
- The Windows disk query goes through OSHI's WMI helper classes
  (`oshi.util.platform.windows.WmiQueryHandler`, `WmiUtil`). They are utility classes that
  OSHI does not mark as public API, unlike `SystemInfo`, so an OSHI upgrade must re-check
  `WindowsDiskLayers`. Writing the COM initialization by hand was the alternative; it
  would repeat what OSHI already does on the same thread.
- An `Error` in a sampling cycle is logged and rethrown, which ends monitoring; nothing
  above the monitor is told yet. Milestone 3, which owns start-up and shutdown, decides
  how the application reacts to a monitor that has stopped.

## Amendment, 2026-11-29: the macOS layer sources

Decision 5 said "Linux and macOS: unknown for now". Linux has had `LinuxDeviceLayers` (sysfs) since then,
and macOS now has `MacosDeviceLayers`. The rule stays rule 5's: a documented fact of the system, never a
device name. What the two macOS facts are, and the three decisions that needed making, are in the javadoc
of `MacosDeviceLayers`; in short:

- **Disks.** The layer comes from what publishes the disk's `IOMedia` object. An `IOBlockStorageDriver`
  publishes the whole medium of one block storage device and holds the one byte counter of that hardware
  (`IOKit/storage/IOBlockStorageDriver.h`); its `Protocol Characteristics` then say what the device is,
  and the documented value `Virtual Interface` means a device "being made to look like a storage device,
  but is not such in actuality, such as a File or RAM"
  (`IOKit/storage/IOStorageProtocolCharacteristics.h`), which is a disk image or a RAM disk and so
  `LOGICAL`. Any other `IOStorage` provider drives new content on a medium that already exists
  (`IOKit/storage/IOStorage.h`, `kIOStorageCategory`): a partition, an APFS container's synthesized disk
  and an APFS volume are `LOGICAL`. This matters on every Mac: measured on an Apple Silicon Mac, the
  synthesized disks `disk1`, `disk2` and `disk3` together reported the same bytes as `disk0`, so a sum
  over everything listed would have been twice the truth.
- **Network interfaces.** `PHYSICAL` is an interface IOKit publishes an `IONetworkInterface` for, which
  only a network controller driver does (`IOKit/network/IONetworkInterface.h`). An interface without one
  is `LOGICAL`. The converse does not hold, and the known limit below says what that costs.
- **Decision 1: a bridge, a link aggregate or a VLAN is `UNKNOWN`,** as on Linux for a bond or bridge
  master, but for two different reasons and a stricter rule. The listing comes from the JDK's
  `NetworkInterface`, which on macOS shows only interfaces that carry an address. A bridge's and an
  aggregate's members carry none, so counting the master as logical would drop its traffic from the
  total without saying so. A VLAN's parent usually does carry an address, so that reason does not apply
  there; the reason there is that nothing documented tells PRISM which interface a VLAN sits on, so it
  cannot know whether the parent is listed and counting the same bytes or unaddressed and counting them
  nowhere. Linux can read membership and so marks a master unknown only when a physical port really is
  enslaved to it; macOS gives no membership to read, so the stricter rule is the only honest one.
  Unknown shows no total instead (decision 4). The `bridge0` an Apple Silicon Mac creates for its
  Thunderbolt ports carries no address and is not listed, so an ordinary Mac still gets its totals.
- **Decision 2: `awdl0`, `llw0` and `ap1` are `LOGICAL`,** so what Apple Wireless Direct Link and Wi-Fi
  sharing carry is in no total. Apple documents none of the three, so it cannot be established that
  `en0`'s counters already hold those bytes, and claiming them would risk counting them twice. Measured
  on this Mac the amount is small (0.6 MiB received against 1.0 GiB on `en0`), and it is a stated limit,
  not a silent one. `ap1` is the sharper case: IOKit does publish an object for it, an
  `IOSkywalkNetworkInterface`, which is not an `IONetworkInterface` and which class matching therefore
  does not reach. Apple ships no public header for that class, so matching it would mean matching an
  undocumented kernel class, which rule 5 forbids. The same family is why `en0` is matched today only
  because the Wi-Fi driver still publishes it as an `IOSkywalkLegacyEthernetInterface`; if a future
  macOS drops the legacy class, Wi-Fi would be called logical and the network total would be near zero.
  `MacosDeviceLayersOnTheRunningSystemTest` is what would show it.
- **Decision 3: a disk whose driver publishes no `Physical Interconnect`, or an empty one** - the header
  documents the key as mandatory - **is `UNKNOWN`,** which costs the total rather than guessing the disk
  is hardware. A RAM disk is `LOGICAL` by the same interconnect value as a disk image; unlike an image,
  nothing below it writes its bytes, so they are in no total rather than counted twice.
- **Not `kIOMediaWholeKey`.** "Whole" looks like the fact to use for disks and is not: `IOMedia.h`
  defines it as the whole disk "or a virtual replica thereof", and on an Apple Silicon Mac `disk0` and
  all three synthesized APFS disks answer true. A rule built on it would double the disk total.

Verified on macOS 26.6.2 (arm64, Apple M2): `MacosDeviceLayersOnTheRunningSystemTest`, and by hand against
a disk image attached with `hdiutil`, which was classified `LOGICAL`.
