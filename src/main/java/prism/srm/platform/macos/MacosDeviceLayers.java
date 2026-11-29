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
 *   <li>A provider that conforms to {@code IOBlockStorageDriver} publishes the whole medium of one
 *       block storage device, which is the bottom of the storage stack
 *       (IOKit/storage/IOBlockStorageDriver.h). Its "Protocol Characteristics" then say what the
 *       device is attached to: {@code kIOPropertyPhysicalInterconnectTypeKey} ("Physical
 *       Interconnect") is documented as <i>Mandatory</i>, and the value {@code
 *       kIOPropertyPhysicalInterconnectTypeVirtual} ("Virtual Interface") is documented for a
 *       device that "is being made to look like a storage device, but is not such in actuality,
 *       such as a File or RAM" (IOKit/storage/IOStorageProtocolCharacteristics.h). A disk image and
 *       a RAM disk are therefore {@link DeviceLayer#LOGICAL}: their bytes are written again by the
 *       disk that holds the image file. Any other interconnect (ATA, SATA, SAS, ATAPI, USB,
 *       FireWire, Secure Digital, SCSI Parallel Interface, Fibre Channel Interface, PCI,
 *       PCI-Express, Apple Fabric) is hardware, so the medium is {@link DeviceLayer#PHYSICAL}. A
 *       medium without the mandatory key says nothing and stays {@link DeviceLayer#UNKNOWN}.
 *   <li>Any other provider that conforms to {@code IOStorage} is a storage object that "expect[s]
 *       to drive new content (that is, produce new media objects)" (IOKit/storage/IOStorage.h,
 *       {@code kIOStorageCategory}) on top of a media object that already exists: a partition
 *       scheme, a filter scheme, an APFS container scheme or an APFS container. A partition, an APFS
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
 * <p><b>Network interfaces.</b> IOKit publishes an {@code IONetworkInterface} object, with the
 * interface's {@code kIOBSDNameKey}, for every interface a network controller driver attached to
 * the data link layer (IOKit/network/IONetworkInterface.h, IOKit/network/IONetworkController.h). An
 * interface with such an object is backed by a hardware controller and is {@link
 * DeviceLayer#PHYSICAL}; one without it was made inside the network stack and is {@link
 * DeviceLayer#LOGICAL}. Measured on an Apple Silicon Mac: {@code en0} (Wi-Fi), {@code en1} to
 * {@code en4} (the Thunderbolt ports) and {@code anpi0}, {@code anpi1} had one; {@code lo0}, {@code
 * bridge0}, {@code ap1}, {@code awdl0}, {@code llw0}, {@code gif0}, {@code stf0} and {@code utun0}
 * to {@code utun5} had none.
 *
 * <p>Three interface types are the exception, and are {@link DeviceLayer#UNKNOWN} whatever IOKit
 * says, because they carry the traffic of member interfaces that the listing may not show at all
 * (the rule {@code LinuxDeviceLayers} follows for a bond or bridge master): {@code IFT_BRIDGE},
 * {@code IFT_IEEE8023ADLAG} and {@code IFT_L2VLAN} (net/if_types.h). The listing comes from the
 * JDK's {@code NetworkInterface}, which on macOS is built from {@code getifaddrs(3)} and so shows
 * only interfaces that carry an address; a bridge's or an aggregate's members carry none (measured:
 * {@code en1} and {@code en2}, the members of {@code bridge0}, have no address and the JDK does not
 * list them). Counting such a master as logical would leave its traffic in no total and say
 * nothing; unknown keeps the total from being shown instead (ADR-0005 decision 4). A Mac with no
 * bridge, aggregate or VLAN that carries an address therefore still gets its totals, which is the
 * ordinary case: the {@code bridge0} every Apple Silicon Mac creates for its Thunderbolt ports
 * carries no address and is not listed.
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
 *   <li>A hardware interface a future macOS publishes without an IOKit object would be counted as
 *       logical and its traffic would leave the total. Nothing in the build would notice.
 *   <li>A disk whose driver sets no "Physical Interconnect", against the documented requirement,
 *       makes every total unknown rather than wrong.
 * </ul>
 *
 * <p>Reads only: no object of the registry is opened, nothing is written, and no privilege is
 * needed. A read that fails throws, as {@link DiskLayerSource} and {@link NetworkLayerSource}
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
        if (medium.publishedByStorageDriver()) {
            return medium.physicalInterconnect()
                    .map(type -> VIRTUAL_INTERFACE.equals(type) ? DeviceLayer.LOGICAL : DeviceLayer.PHYSICAL)
                    .orElse(DeviceLayer.UNKNOWN);
        }
        return medium.publishedByStorageLayer() ? DeviceLayer.LOGICAL : DeviceLayer.UNKNOWN;
    }

    /** The layer of one interface, from its type and whether a controller driver published it. */
    static DeviceLayer networkLayer(MacosDeviceRegistry.Interface networkInterface) {
        return switch (networkInterface.type()) {
            case IFT_BRIDGE, IFT_IEEE8023ADLAG, IFT_L2VLAN -> DeviceLayer.UNKNOWN;
            default -> networkInterface.hardwareController() ? DeviceLayer.PHYSICAL : DeviceLayer.LOGICAL;
        };
    }
}
