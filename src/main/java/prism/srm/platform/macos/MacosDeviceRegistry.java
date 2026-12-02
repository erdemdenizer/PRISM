package prism.srm.platform.macos;

import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * What the system is asked about its disks and network interfaces, so that the rules of {@link
 * MacosDeviceLayers} can be decided and tested without a native call. Each method reports what the
 * system said and decides nothing.
 *
 * <p>A seam: {@code JnaMacosDevices} asks IOKit and the kernel's interface table, and the tests give
 * a registry built by hand from the shapes those two really produce.
 */
interface MacosDeviceRegistry {

    /** What published a media object, which is what decides whose counters its bytes pass through. */
    enum Provider {
        /**
         * An {@code IOBlockStorageDriver} ({@code kIOBlockStorageDriverClass},
         * IOKit/storage/IOBlockStorageDriver.h), the driver of one block storage device. It holds
         * that device's byte counters: its {@code Statistics} dictionary gives "the number of bytes
         * read since the block storage driver was instantiated" (same header).
         */
        BLOCK_STORAGE_DRIVER,
        /**
         * Some other {@code IOStorage} ({@code kIOStorageClass}, IOKit/storage/IOStorage.h): a
         * storage object layered on a media object that already exists, such as a partition scheme,
         * a filter scheme, an APFS container scheme or an APFS container.
         */
        STORAGE_LAYER,
        /** Neither, so nothing is known about where the media sits. */
        OTHER
    }

    /**
     * One {@code IOMedia} object of the IOKit registry: a disk, or a part of one, that the system
     * gives a BSD device name.
     *
     * @param bsdName the {@code kIOBSDNameKey} ("BSD Name", IOKit/IOBSD.h) of the media object,
     *     which is the name the metrics library gives the disk ({@code disk0})
     * @param provider what the media's provider in the {@code IOService} plane conforms to
     * @param physicalInterconnect the {@code kIOPropertyPhysicalInterconnectTypeKey} ("Physical
     *     Interconnect") of the {@code kIOPropertyProtocolCharacteristicsKey} dictionary found on
     *     the media or above it, empty when the system published none
     */
    record Medium(String bsdName, Provider provider, Optional<String> physicalInterconnect) {

        public Medium {
            Objects.requireNonNull(bsdName, "bsdName");
            Objects.requireNonNull(provider, "provider");
            Objects.requireNonNull(physicalInterconnect, "physicalInterconnect");
        }
    }

    /**
     * One row of the kernel's interface table, joined with what IOKit publishes for it.
     *
     * @param name {@code ifmd_name} of {@code struct ifmibdata} (net/if_mib.h)
     * @param type {@code ifmd_data.ifi_type}, an {@code IFT_*} value of net/if_types.h
     * @param hardwareController whether IOKit publishes an {@code IONetworkInterface}, or a
     *     subclass of one, whose {@code kIOBSDNameKey} is this name
     *     (IOKit/network/IONetworkInterface.h). Only a network controller driver publishes one; the
     *     reverse does not hold, and {@code MacosDeviceLayers} says where
     */
    record Interface(String name, int type, boolean hardwareController) {

        public Interface {
            Objects.requireNonNull(name, "name");
        }
    }

    /**
     * Every media object of the registry that has a BSD name.
     *
     * @throws RuntimeException if the registry could not be read
     */
    List<Medium> media();

    /**
     * Every row of the interface table, with what IOKit publishes for it.
     *
     * @throws RuntimeException if the table or the registry could not be read
     */
    List<Interface> interfaces();
}
