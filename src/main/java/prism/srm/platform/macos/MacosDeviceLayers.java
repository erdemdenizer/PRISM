package prism.srm.platform.macos;

import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import prism.srm.domain.DeviceLayer;
import prism.srm.platform.DiskLayerSource;
import prism.srm.platform.NetworkLayerSource;

/**
 * Disk and network layers on macOS, from what IOKit publishes about each device and from the type
 * the kernel's interface table gives each interface (ADR-0005: the layer comes from a documented
 * fact of the system, never from a device name).
 *
 * <p><b>Disks.</b> Every disk the metrics library lists is an {@code IOMedia} object of the IOKit
 * registry, named by its {@code kIOBSDNameKey} ({@code disk0}). What publishes that object decides
 * the layer, because that is what decides whose counters the bytes also pass through:
 *
 * <ul>
 *   <li>A provider that conforms to {@code IOBlockStorageDriver} is the driver of one block
 *       storage device, and it is where that device's bytes are counted: its {@code Statistics}
 *       dictionary gives "the number of bytes read since the block storage driver was
 *       instantiated" (IOKit/storage/IOBlockStorageDriver.h). Its "Protocol Characteristics" then
 *       say what the device is attached to: {@code kIOPropertyPhysicalInterconnectTypeKey}
 *       ("Physical Interconnect") is documented as <i>Mandatory</i>, and the value {@code
 *       kIOPropertyPhysicalInterconnectTypeVirtual} ("Virtual Interface") is documented for a
 *       device that "is being made to look like a storage device, but is not such in actuality,
 *       such as a File or RAM" (IOKit/storage/IOStorageProtocolCharacteristics.h). A disk image is
 *       therefore {@link DeviceLayer#LOGICAL}: its bytes are written again by the disk that holds
 *       the image file. Any other interconnect (ATA, SATA, SAS, ATAPI, USB, FireWire, Secure
 *       Digital, SCSI Parallel Interface, Fibre Channel Interface, PCI, PCI-Express, Apple Fabric)
 *       is hardware, so the medium is {@link DeviceLayer#PHYSICAL}. A medium whose driver published
 *       no interconnect, against the documented requirement, says nothing and stays {@link
 *       DeviceLayer#UNKNOWN}.
 *   <li>Any other provider that conforms to {@code IOStorage} ({@code kIOStorageClass},
 *       IOKit/storage/IOStorage.h) is a storage object layered on a media object that already
 *       exists: a partition scheme, a filter scheme, an APFS container scheme or an APFS container.
 *       Measured on this Mac, every one of them does conform: {@code IOGUIDPartitionScheme},
 *       {@code AppleAPFSContainerScheme}, {@code AppleAPFSContainer}. A partition, an APFS
 *       container's synthesized disk and an APFS volume are therefore {@link DeviceLayer#LOGICAL}:
 *       every byte of theirs passes through the medium below, which counts it again. Measured on an
 *       Apple Silicon Mac: {@code disk0} had read 52 085 080 064 bytes while the three synthesized
 *       disks {@code disk1}, {@code disk2} and {@code disk3} together had read 52 085 002 240, that
 *       is the same bytes a second time; each synthesized disk's counters come from the {@code
 *       Statistics} of its own {@code AppleAPFSContainerScheme}, while the one counter of the
 *       hardware is the {@code Statistics} of the {@code IOBlockStorageDriver}
 *       (IOKit/storage/IOBlockStorageDriver.h: "the number of bytes read since the block storage
 *       driver was instantiated").
 *   <li>Anything else stays {@link DeviceLayer#UNKNOWN}.
 * </ul>
 *
 * <p><b>Not the obvious rule.</b> {@code kIOMediaWholeKey} ("Whole") looks like the fact to use and
 * is not: IOKit/storage/IOMedia.h defines it as "whether the media is whole, that is, it represents
 * the whole disk (the physical disk, <i>or a virtual replica thereof</i>)", and measured on this Mac
 * {@code disk0} and all three synthesized APFS disks answer true. A rule built on it would call the
 * synthesized disks physical and double the disk total, which is the mistake this class exists to
 * avoid.
 *
 * <p><b>Network interfaces.</b> Only a network controller driver publishes an {@code
 * IONetworkInterface} object, carrying the interface's {@code kIOBSDNameKey}
 * (IOKit/network/IONetworkInterface.h, IOKit/network/IONetworkController.h). An interface with one
 * is backed by a hardware controller and is {@link DeviceLayer#PHYSICAL}; an interface without one
 * is {@link DeviceLayer#LOGICAL}. Measured on an Apple Silicon Mac: {@code en0} (Wi-Fi, published
 * as an {@code IOSkywalkLegacyEthernetInterface}, which is an {@code IOEthernetInterface} and so an
 * {@code IONetworkInterface}), {@code en1} to {@code en4} (the Thunderbolt ports) and {@code
 * anpi0}, {@code anpi1} had one; {@code lo0}, {@code bridge0}, {@code awdl0}, {@code llw0}, {@code
 * gif0}, {@code stf0} and {@code utun0} to {@code utun5} had none.
 *
 * <p>The converse does not hold, and this is the rule's weak point. {@code ap1}, the interface the
 * Wi-Fi driver publishes for sharing, has no {@code IONetworkInterface} but does have an IOKit
 * object: an {@code IOSkywalkNetworkInterface} ({@code IOUserNetworkWLAN}), a class of a parallel
 * family that is not a subclass of {@code IONetworkInterface} and that class matching therefore
 * does not reach. So {@code ap1} is called logical although a driver published it. Apple ships no
 * public header for {@code IOSkywalkNetworkInterface}, so matching it would mean matching an
 * undocumented kernel class, and this class does not: an undocumented fact is not a documented one
 * (ADR-0005 rule 5). The known limit below says what that costs.
 *
 * <p>Three interface types are the exception, and are {@link DeviceLayer#UNKNOWN} whatever IOKit
 * says, because each carries the traffic of an interface below it that the listing may not show:
 * {@code IFT_BRIDGE}, {@code IFT_IEEE8023ADLAG} and {@code IFT_L2VLAN} (net/if_types.h). The
 * listing comes from the JDK's {@code NetworkInterface}, which on macOS is built from {@code
 * getifaddrs(3)} and so shows only interfaces that carry an address.
 *
 * <ul>
 *   <li>A bridge's and an aggregate's members carry no address of their own, so the listing never
 *       shows both the master and its members (measured: {@code en1} and {@code en2}, the members
 *       of {@code bridge0}, have none and the JDK does not list them). Counting such a master as
 *       logical would leave its traffic in no total and say nothing.
 *   <li>A VLAN's parent is an ordinary interface that usually does carry an address, so there the
 *       reason is a different one: nothing documented tells this class which interface a VLAN sits
 *       on, so it cannot know whether the parent is listed and counting the bytes again, or
 *       unaddressed and counting them nowhere. This is stricter than the Linux rule, which marks a
 *       master unknown only when a physical port really is enslaved to it; macOS gives no
 *       membership to read, so the stricter rule is the only honest one.
 * </ul>
 *
 * <p>Unknown keeps the total from being shown instead of showing one that is too low (ADR-0005
 * decision 4). A Mac with no bridge, aggregate or VLAN that carries an address still gets its
 * totals, which is the ordinary case: the {@code bridge0} every Apple Silicon Mac creates for its
 * Thunderbolt ports carries no address and is not listed.
 *
 * <p><b>Known limits.</b>
 *
 * <ul>
 *   <li>{@code awdl0} and {@code llw0}, the virtual links Apple Wireless Direct Link uses over the
 *       Wi-Fi hardware, have no IOKit interface object and are logical, so their bytes are in no
 *       total. Apple documents neither interface, so it cannot be established that {@code en0}'s
 *       counters already hold them; the honest reading of what is documented is the one taken here,
 *       and it makes the network total too low by what AirDrop and its kind transfer (measured on
 *       this Mac: 0.6 MiB of 1.0 GiB received).
 *   <li>{@code ap1} is logical for the same kind of reason, and with a sharper edge: a driver did
 *       publish an object for it, in the undocumented Skywalk family above. While Internet Sharing
 *       over Wi-Fi is off it carries no address and the listing does not show it, so nothing is
 *       lost; while it is on, its bytes leave the total. The "Legacy" in {@code
 *       IOSkywalkLegacyEthernetInterface} is the warning that {@code en0} may one day be published
 *       the same way, and then the Wi-Fi interface itself would be called logical and the network
 *       total would be near zero. Nothing in the build would notice; {@code
 *       MacosDeviceLayersOnTheRunningSystemTest} would, on a Mac where it happened.
 *   <li>A disk whose driver sets no "Physical Interconnect", against the documented requirement,
 *       makes every total unknown rather than wrong. So does a RAM disk, which the same header
 *       marks with the interconnect location "RAM": it is logical here, but unlike a disk image
 *       nothing below it writes its bytes, so they are in no total rather than counted twice.
 * </ul>
 *
 * <p>Reads only: no object of the registry is opened, nothing is written, and no privilege is
 * needed. Making one touches nothing native; the registry and the interface table are read on the
 * first call. A read that fails throws, as {@link DiskLayerSource} and {@link NetworkLayerSource}
 * require, so that the caller asks again and shows no total meanwhile.
 */
public final class MacosDeviceLayers implements DiskLayerSource, NetworkLayerSource {

    /**
     * {@code kIOPropertyPhysicalInterconnectTypeVirtual}, IOStorageProtocolCharacteristics.h: a
     * device "being made to look like a storage device, but is not such in actuality".
     */
    static final String VIRTUAL_INTERFACE = "Virtual Interface";

    /** {@code IFT_BRIDGE}, net/if_types.h: "Transparent bridge interface". */
    static final int IFT_BRIDGE = 0xd1;

    /** {@code IFT_IEEE8023ADLAG}, net/if_types.h: "IEEE802.3ad Link Aggregate". */
    static final int IFT_IEEE8023ADLAG = 0x88;

    /** {@code IFT_L2VLAN}, net/if_types.h: "Layer 2 Virtual LAN using 802.1Q". */
    static final int IFT_L2VLAN = 0x87;

    private final MacosDeviceRegistry registry;

    /** Reads the running system through IOKit and the kernel's interface table. */
    public MacosDeviceLayers() {
        this(new JnaMacosDevices());
    }

    MacosDeviceLayers(MacosDeviceRegistry registry) {
        this.registry = Objects.requireNonNull(registry, "registry");
    }

    @Override
    public Map<String, DeviceLayer> diskLayers() {
        Map<String, DeviceLayer> layers = new HashMap<>();
        for (MacosDeviceRegistry.Medium medium : registry.media()) {
            layers.put(medium.bsdName(), diskLayer(medium));
        }
        return layers;
    }

    @Override
    public Map<String, DeviceLayer> networkLayers() {
        Map<String, DeviceLayer> layers = new HashMap<>();
        for (MacosDeviceRegistry.Interface networkInterface : registry.interfaces()) {
            layers.put(networkInterface.name(), networkLayer(networkInterface));
        }
        return layers;
    }

    /** The layer of one media object, from what publishes it and what it is attached to. */
    static DeviceLayer diskLayer(MacosDeviceRegistry.Medium medium) {
        return switch (medium.provider()) {
            // A layer above a medium that already exists: its bytes pass through the one below,
            // which counts them again. What the search found above it says nothing here.
            case STORAGE_LAYER -> DeviceLayer.LOGICAL;
            case OTHER -> DeviceLayer.UNKNOWN;
            case BLOCK_STORAGE_DRIVER ->
                medium.physicalInterconnect()
                        .filter(type -> !type.isBlank())
                        .map(type -> VIRTUAL_INTERFACE.equals(type) ? DeviceLayer.LOGICAL : DeviceLayer.PHYSICAL)
                        // The key is documented as mandatory, so a driver that publishes none, or
                        // publishes an empty one, has said nothing: unknown costs the total rather
                        // than claiming hardware from no information (ADR-0005 decision 4).
                        .orElse(DeviceLayer.UNKNOWN);
        };
    }

    /** The layer of one interface, from its type and whether a controller driver published it. */
    static DeviceLayer networkLayer(MacosDeviceRegistry.Interface networkInterface) {
        return switch (networkInterface.type()) {
            case IFT_BRIDGE, IFT_IEEE8023ADLAG, IFT_L2VLAN -> DeviceLayer.UNKNOWN;
            default -> networkInterface.hardwareController() ? DeviceLayer.PHYSICAL : DeviceLayer.LOGICAL;
        };
    }
}
