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

    /**
     * One {@code IOMedia} object of the IOKit registry: a disk, or a part of one, that the system
     * gives a BSD device name.
     *
     * @param bsdName the {@code kIOBSDNameKey} ("BSD Name", IOKit/IOBSD.h) of the media object,
     *     which is the name the metrics library gives the disk ({@code disk0})
     * @param publishedByStorageDriver whether the media's provider in the {@code IOService} plane
     *     conforms to {@code IOBlockStorageDriver}, the driver that publishes the whole medium of a
     *     block storage device (IOKit/storage/IOBlockStorageDriver.h)
     * @param publishedByStorageLayer whether that provider conforms to {@code IOStorage} without
     *     being an {@code IOBlockStorageDriver}: a storage object that "expect[s] to drive new
     *     content (that is, produce new media objects)" (IOKit/storage/IOStorage.h,
     *     {@code kIOStorageCategory}) on top of another media object, such as a partition scheme, a
     *     filter scheme or an APFS container scheme
     * @param physicalInterconnect the {@code kIOPropertyPhysicalInterconnectTypeKey} ("Physical
     *     Interconnect") of the {@code kIOPropertyProtocolCharacteristicsKey} dictionary found on
     *     the media or above it, empty when the system published none
     */
    record Medium(
            String bsdName,
            boolean publishedByStorageDriver,
            boolean publishedByStorageLayer,
            Optional<String> physicalInterconnect) {

        public Medium {
            Objects.requireNonNull(bsdName, "bsdName");
            Objects.requireNonNull(physicalInterconnect, "physicalInterconnect");
        }
    }

    /**
     * One row of the kernel's interface table, joined with what IOKit publishes for it.
     *
     * @param name {@code ifmd_name} of {@code struct ifmibdata} (net/if_mib.h)
     * @param type {@code ifmd_data.ifi_type}, an {@code IFT_*} value of net/if_types.h
     * @param hardwareController whether IOKit publishes an {@code IONetworkInterface} whose {@code
     *     kIOBSDNameKey} is this name, which exists only where a network controller driver made it
     *     (IOKit/network/IONetworkInterface.h)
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
