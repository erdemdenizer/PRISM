package prism.srm.platform.macos;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import prism.srm.domain.DeviceLayer;
import prism.srm.platform.macos.MacosDeviceRegistry.Interface;
import prism.srm.platform.macos.MacosDeviceRegistry.Medium;
import prism.srm.platform.macos.MacosDeviceRegistry.Provider;

/**
 * The rules of {@link MacosDeviceLayers} against the shapes the IOKit registry and the kernel's
 * interface table really produce, built by hand so that no native call is made: what publishes a
 * media object and what it is attached to decide a disk's layer; the type of an interface and
 * whether a controller driver published it decide an interface's.
 */
class MacosDeviceLayersTest {

    /** {@code IFT_*} values of net/if_types.h. */
    private static final int ETHER = 0x06;

    private static final int LOOP = 0x18;
    private static final int OTHER = 0x01;
    private static final int BRIDGE = 0xd1;
    private static final int L2VLAN = 0x87;
    private static final int LINK_AGGREGATE = 0x88;

    private static Medium wholeMedium(String name, String interconnect) {
        return new Medium(name, Provider.BLOCK_STORAGE_DRIVER, Optional.of(interconnect));
    }

    /**
     * A medium a storage layer published. The registry reads the interconnect for every medium and
     * decides nothing, so the search up the parents answers with the hardware's interconnect here
     * too; the rule must ignore it.
     */
    private static Medium layeredMedium(String name) {
        return new Medium(name, Provider.STORAGE_LAYER, Optional.of("Apple Fabric"));
    }

    // ----- Disks -----

    /** The internal SSD: its media object is published by the block storage driver over Apple Fabric. */
    @Test
    void theWholeMediumOfAHardwareDiskIsPhysical() {
        assertThat(MacosDeviceLayers.diskLayer(wholeMedium("disk0", "Apple Fabric")))
                .isEqualTo(DeviceLayer.PHYSICAL);
        assertThat(MacosDeviceLayers.diskLayer(wholeMedium("disk0", "PCI-Express")))
                .isEqualTo(DeviceLayer.PHYSICAL);
    }

    /** An external disk is hardware too, whatever bus it hangs on. */
    @Test
    void anExternalDiskIsPhysical() {
        assertThat(MacosDeviceLayers.diskLayer(wholeMedium("disk5", "USB"))).isEqualTo(DeviceLayer.PHYSICAL);
        assertThat(MacosDeviceLayers.diskLayer(wholeMedium("disk6", "SATA"))).isEqualTo(DeviceLayer.PHYSICAL);
    }

    /**
     * A disk image is a file made to look like a storage device: "Virtual Interface" is exactly what
     * IOStorageProtocolCharacteristics.h documents for that. Its bytes are written again by the disk
     * that holds the image.
     */
    @Test
    void aDiskImageIsLogicalBecauseItsInterconnectIsVirtual() {
        assertThat(MacosDeviceLayers.diskLayer(wholeMedium("disk7", "Virtual Interface")))
                .isEqualTo(DeviceLayer.LOGICAL);
    }

    /** An APFS container's synthesized disk, a partition and an APFS volume all lie on a medium below. */
    @Test
    void aMediumPublishedByAStorageObjectAboveAnotherMediumIsLogical() {
        assertThat(MacosDeviceLayers.diskLayer(layeredMedium("disk3"))).isEqualTo(DeviceLayer.LOGICAL);
        assertThat(MacosDeviceLayers.diskLayer(layeredMedium("disk0s2"))).isEqualTo(DeviceLayer.LOGICAL);
        assertThat(MacosDeviceLayers.diskLayer(layeredMedium("disk3s5"))).isEqualTo(DeviceLayer.LOGICAL);
    }

    /** The interconnect is documented as mandatory; without it the system said nothing usable. */
    @Test
    void aHardwareMediumWithoutTheMandatoryInterconnectIsUnknown() {
        assertThat(MacosDeviceLayers.diskLayer(new Medium("disk8", Provider.BLOCK_STORAGE_DRIVER, Optional.empty())))
                .isEqualTo(DeviceLayer.UNKNOWN);
    }

    /** An empty string is no more information than a missing key: hardware is not claimed from it. */
    @Test
    void aHardwareMediumWithABlankInterconnectIsUnknown() {
        assertThat(MacosDeviceLayers.diskLayer(new Medium("disk8", Provider.BLOCK_STORAGE_DRIVER, Optional.of(""))))
                .isEqualTo(DeviceLayer.UNKNOWN);
        assertThat(MacosDeviceLayers.diskLayer(new Medium("disk8", Provider.BLOCK_STORAGE_DRIVER, Optional.of("   "))))
                .isEqualTo(DeviceLayer.UNKNOWN);
    }

    /**
     * A value the header does not define is still an interconnect a driver published, and only
     * "Virtual Interface" is documented as meaning "not a storage device in actuality". Hardware is
     * the deliberate answer; a future value that means virtual would have to be added here.
     */
    @Test
    void aHardwareMediumWithAnUnexpectedInterconnectIsPhysical() {
        assertThat(MacosDeviceLayers.diskLayer(
                        new Medium("disk8", Provider.BLOCK_STORAGE_DRIVER, Optional.of("Thunderbolt"))))
                .isEqualTo(DeviceLayer.PHYSICAL);
    }

    /** Neither a storage driver nor a scheme published it: nothing is known about its place. */
    @Test
    void aMediumOfAnUnknownKindIsUnknown() {
        assertThat(MacosDeviceLayers.diskLayer(new Medium("disk9", Provider.OTHER, Optional.empty())))
                .isEqualTo(DeviceLayer.UNKNOWN);
        // Even with an interconnect the search found above it: nothing published it as storage.
        assertThat(MacosDeviceLayers.diskLayer(new Medium("disk9", Provider.OTHER, Optional.of("USB"))))
                .isEqualTo(DeviceLayer.UNKNOWN);
    }

    // ----- Network interfaces -----

    /** Wi-Fi and a Thunderbolt Ethernet port: IOKit publishes an interface object for each. */
    @Test
    void anInterfaceWithAControllerDriverIsPhysical() {
        assertThat(MacosDeviceLayers.networkLayer(new Interface("en0", ETHER, true)))
                .isEqualTo(DeviceLayer.PHYSICAL);
        assertThat(MacosDeviceLayers.networkLayer(new Interface("en1", ETHER, true)))
                .isEqualTo(DeviceLayer.PHYSICAL);
        assertThat(MacosDeviceLayers.networkLayer(new Interface("anpi0", ETHER, true)))
                .isEqualTo(DeviceLayer.PHYSICAL);
    }

    /** Loopback, tunnels and the virtual links over the Wi-Fi hardware have no controller object. */
    @Test
    void anInterfaceWithoutAControllerDriverIsLogical() {
        assertThat(MacosDeviceLayers.networkLayer(new Interface("lo0", LOOP, false)))
                .isEqualTo(DeviceLayer.LOGICAL);
        assertThat(MacosDeviceLayers.networkLayer(new Interface("utun0", OTHER, false)))
                .isEqualTo(DeviceLayer.LOGICAL);
        assertThat(MacosDeviceLayers.networkLayer(new Interface("awdl0", ETHER, false)))
                .isEqualTo(DeviceLayer.LOGICAL);
        assertThat(MacosDeviceLayers.networkLayer(new Interface("llw0", ETHER, false)))
                .isEqualTo(DeviceLayer.LOGICAL);
        assertThat(MacosDeviceLayers.networkLayer(new Interface("ap1", ETHER, false)))
                .isEqualTo(DeviceLayer.LOGICAL);
    }

    /**
     * A bridge, a link aggregate and a VLAN carry the traffic of member interfaces the listing may
     * not show at all, because a member carries no address: unknown keeps the total from being shown
     * rather than showing one that is too low (ADR-0005 decision 4).
     */
    @Test
    void anInterfaceOverMembersIsUnknownEvenWithoutAControllerDriver() {
        assertThat(MacosDeviceLayers.networkLayer(new Interface("bridge0", BRIDGE, false)))
                .isEqualTo(DeviceLayer.UNKNOWN);
        assertThat(MacosDeviceLayers.networkLayer(new Interface("bond0", LINK_AGGREGATE, false)))
                .isEqualTo(DeviceLayer.UNKNOWN);
        assertThat(MacosDeviceLayers.networkLayer(new Interface("vlan0", L2VLAN, false)))
                .isEqualTo(DeviceLayer.UNKNOWN);
    }

    /**
     * The type decides before the controller flag does. A master IOKit published an interface
     * object for would otherwise be physical, and its members' bytes would be counted twice in the
     * total: the one thing ADR-0005 decision 1 exists to prevent.
     */
    @Test
    void anInterfaceOverMembersIsUnknownEvenWithAControllerDriver() {
        assertThat(MacosDeviceLayers.networkLayer(new Interface("bridge0", BRIDGE, true)))
                .isEqualTo(DeviceLayer.UNKNOWN);
        assertThat(MacosDeviceLayers.networkLayer(new Interface("bond0", LINK_AGGREGATE, true)))
                .isEqualTo(DeviceLayer.UNKNOWN);
        assertThat(MacosDeviceLayers.networkLayer(new Interface("vlan0", L2VLAN, true)))
                .isEqualTo(DeviceLayer.UNKNOWN);
    }

    // ----- The maps the sources hand out -----

    /** Every media object of the registry is in the disk map under its BSD name. */
    @Test
    void theDiskMapHoldsEveryMediumTheRegistryLists() {
        MacosDeviceLayers layers = new MacosDeviceLayers(registry(
                List.of(
                        wholeMedium("disk0", "Apple Fabric"),
                        layeredMedium("disk0s2"),
                        layeredMedium("disk3"),
                        wholeMedium("disk7", "Virtual Interface")),
                List.of()));

        assertThat(layers.diskLayers())
                .containsOnly(
                        Map.entry("disk0", DeviceLayer.PHYSICAL),
                        Map.entry("disk0s2", DeviceLayer.LOGICAL),
                        Map.entry("disk3", DeviceLayer.LOGICAL),
                        Map.entry("disk7", DeviceLayer.LOGICAL));
    }

    /** A registry that lists nothing gives empty maps, not a failure. */
    @Test
    void anEmptyRegistryGivesEmptyMaps() {
        MacosDeviceLayers layers = new MacosDeviceLayers(registry(List.of(), List.of()));

        assertThat(layers.diskLayers()).isEmpty();
        assertThat(layers.networkLayers()).isEmpty();
    }

    /** Every row of the interface table is in the network map under its name. */
    @Test
    void theNetworkMapHoldsEveryInterfaceTheTableLists() {
        MacosDeviceLayers layers = new MacosDeviceLayers(registry(
                List.of(),
                List.of(
                        new Interface("lo0", LOOP, false),
                        new Interface("en0", ETHER, true),
                        new Interface("awdl0", ETHER, false),
                        new Interface("bridge0", BRIDGE, false))));

        assertThat(layers.networkLayers())
                .containsOnly(
                        Map.entry("lo0", DeviceLayer.LOGICAL),
                        Map.entry("en0", DeviceLayer.PHYSICAL),
                        Map.entry("awdl0", DeviceLayer.LOGICAL),
                        Map.entry("bridge0", DeviceLayer.UNKNOWN));
    }

    /** A registry that cannot be read throws, as the two interfaces require, so the caller asks again. */
    @Test
    void aFailedReadThrows() {
        MacosDeviceLayers layers = new MacosDeviceLayers(new MacosDeviceRegistry() {
            @Override
            public List<Medium> media() {
                throw new IllegalStateException("IOServiceGetMatchingServices(IOMedia) gave no iterator");
            }

            @Override
            public List<Interface> interfaces() {
                throw new IllegalStateException("sysctl net.link.generic.system.ifcount failed: errno 1");
            }
        });

        assertThatThrownBy(layers::diskLayers).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(layers::networkLayers).isInstanceOf(IllegalStateException.class);
    }

    private static MacosDeviceRegistry registry(List<Medium> media, List<Interface> interfaces) {
        return new MacosDeviceRegistry() {
            @Override
            public List<Medium> media() {
                return media;
            }

            @Override
            public List<Interface> interfaces() {
                return interfaces;
            }
        };
    }
}
