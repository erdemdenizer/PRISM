package prism.srm.platform.macos;

import com.sun.jna.Memory;
import com.sun.jna.Native;
import com.sun.jna.platform.mac.CoreFoundation;
import com.sun.jna.platform.mac.CoreFoundation.CFDictionaryRef;
import com.sun.jna.platform.mac.CoreFoundation.CFStringRef;
import com.sun.jna.platform.mac.CoreFoundation.CFTypeRef;
import com.sun.jna.platform.mac.IOKit;
import com.sun.jna.platform.mac.IOKit.IOIterator;
import com.sun.jna.platform.mac.IOKit.IORegistryEntry;
import com.sun.jna.platform.mac.IOKitUtil;
import com.sun.jna.platform.mac.SystemB;
import com.sun.jna.platform.unix.LibCAPI;
import com.sun.jna.ptr.PointerByReference;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * {@link MacosDeviceRegistry} on the running system: the IOKit registry through JNA, and the
 * kernel's interface table through sysctl. Every call is the one its name says, and nothing here
 * decides a layer.
 *
 * <p>IOKit, with jna-platform's {@code IOKit}, {@code IOKitUtil} and {@code CoreFoundation}:
 *
 * <ul>
 *   <li>{@code IOServiceGetMatchingServices} with {@code IOServiceMatching(kIOMediaClass)} and with
 *       {@code IOServiceMatching(kIONetworkInterfaceClass)}. Class matching includes subclasses, so
 *       the media iterator also yields an APFS container's and an APFS volume's media objects, and
 *       the interface iterator the Ethernet and Wi-Fi interface classes:
 *       https://developer.apple.com/documentation/iokit/1514494-ioservicegetmatchingservices
 *   <li>{@code IORegistryEntryCreateCFProperty} for {@code kIOBSDNameKey} ("BSD Name", IOKit/IOBSD.h),
 *       through jna-platform's {@code getStringProperty}.
 *   <li>{@code IORegistryEntryGetParentEntry} in the {@code kIOServicePlane} ("IOService",
 *       IOKit/IOKitKeys.h) for the object that publishes a media object, and {@code
 *       IOObjectConformsTo} for its class, which answers for a subclass too:
 *       https://developer.apple.com/documentation/iokit/1514377-ioregistryentrygetparententry
 *   <li>{@code IORegistryEntrySearchCFProperty} for {@code kIOPropertyProtocolCharacteristicsKey}
 *       ("Protocol Characteristics"), searching the parents recursively, because the dictionary
 *       belongs to the storage device or its controller above the media object
 *       (IOKit/storage/IOStorageProtocolCharacteristics.h):
 *       https://developer.apple.com/documentation/iokit/1514293-ioregistryentrysearchcfproperty
 * </ul>
 *
 * <p>The interface table, with {@code sysctl} by MIB number because the names below {@code
 * net.link.generic.ifdata} are numeric (net/if_mib.h):
 *
 * <ul>
 *   <li>{@code {CTL_NET, PF_LINK, NETLINK_GENERIC, IFMIB_SYSTEM, IFMIB_IFCOUNT}} for the number of
 *       interfaces, and {@code {CTL_NET, PF_LINK, NETLINK_GENERIC, IFMIB_IFDATA, row,
 *       IFDATA_GENERAL}} for row 1 to that number, each a {@code struct ifmibdata} ({@link
 *       IfMibData}). {@code CTL_NET} is 4 (sys/sysctl.h) and {@code PF_LINK} is {@code AF_LINK},
 *       18 (sys/socket.h):
 *       https://developer.apple.com/library/archive/documentation/System/Conceptual/ManPages_iPhoneOS/man3/sysctl.3.html
 * </ul>
 *
 * <p>Every object the registry hands over is released on every path ({@code IOObjectRelease}), and
 * so is every Core Foundation object this code created ({@code CFRelease}); a value taken out of a
 * dictionary with {@code CFDictionaryGetValue} belongs to the dictionary and is not released. No
 * service is opened and nothing is written.
 */
final class JnaMacosDevices implements MacosDeviceRegistry {

    /** {@code kIOMediaClass}, IOKit/storage/IOMedia.h. */
    private static final String MEDIA_CLASS = "IOMedia";

    /** {@code kIONetworkInterfaceClass}, IOKit/network/IONetworkInterface.h. */
    private static final String NETWORK_INTERFACE_CLASS = "IONetworkInterface";

    /** {@code kIOBlockStorageDriverClass}, IOKit/storage/IOBlockStorageDriver.h. */
    private static final String BLOCK_STORAGE_DRIVER_CLASS = "IOBlockStorageDriver";

    /** {@code kIOStorageClass}, IOKit/storage/IOStorage.h: the base class of the storage stack. */
    private static final String STORAGE_CLASS = "IOStorage";

    /** {@code kIOServicePlane}, IOKit/IOKitKeys.h. */
    private static final String SERVICE_PLANE = "IOService";

    /** {@code kIOBSDNameKey}, IOKit/IOBSD.h. */
    private static final String BSD_NAME_KEY = "BSD Name";

    /** {@code kIOPropertyProtocolCharacteristicsKey}, IOKit/storage/IOStorageProtocolCharacteristics.h. */
    private static final String PROTOCOL_CHARACTERISTICS_KEY = "Protocol Characteristics";

    /** {@code kIOPropertyPhysicalInterconnectTypeKey}, the same header; documented as mandatory. */
    private static final String PHYSICAL_INTERCONNECT_KEY = "Physical Interconnect";

    /** {@code CTL_NET}, sys/sysctl.h. */
    private static final int CTL_NET = 4;

    /** {@code PF_LINK}, which is {@code AF_LINK}, sys/socket.h. */
    private static final int PF_LINK = 18;

    /** {@code NETLINK_GENERIC}, {@code IFMIB_SYSTEM}, {@code IFMIB_IFDATA}, net/if_mib.h. */
    private static final int NETLINK_GENERIC = 0;

    private static final int IFMIB_SYSTEM = 1;
    private static final int IFMIB_IFDATA = 2;

    /** {@code IFMIB_IFCOUNT} and {@code IFDATA_GENERAL}, net/if_mib.h. */
    private static final int IFMIB_IFCOUNT = 1;

    private static final int IFDATA_GENERAL = 1;

    /** An interface table larger than this is not read; no system has so many interfaces. */
    private static final int MAX_INTERFACES = 4_096;

    @Override
    public List<Medium> media() {
        List<Medium> media = new ArrayList<>();
        IOIterator iterator = matching(MEDIA_CLASS);
        try {
            for (IORegistryEntry entry = iterator.next(); entry != null; entry = iterator.next()) {
                try {
                    String bsdName = entry.getStringProperty(BSD_NAME_KEY);
                    if (bsdName != null && !bsdName.isBlank()) {
                        media.add(mediumOf(entry, bsdName));
                    }
                } finally {
                    entry.release();
                }
            }
        } finally {
            iterator.release();
        }
        return media;
    }

    @Override
    public List<Interface> interfaces() {
        Set<String> hardware = hardwareInterfaceNames();
        int count = interfaceCount();
        if (count <= 0) {
            return List.of();
        }
        List<Interface> rows = new ArrayList<>();
        long size = rowSize();
        try (Memory buffer = new Memory(size)) {
            for (int row = 1; row <= count; row++) {
                buffer.clear();
                LibCAPI.size_t.ByReference length = new LibCAPI.size_t.ByReference();
                length.setValue(size);
                int[] name = {CTL_NET, PF_LINK, NETLINK_GENERIC, IFMIB_IFDATA, row, IFDATA_GENERAL};
                if (SystemB.INSTANCE.sysctl(name, name.length, buffer, length, null, LibCAPI.size_t.ZERO) != 0) {
                    // A row removed since the count was read (an interface that went): left out, so
                    // the caller takes that interface as unknown rather than guessing.
                    continue;
                }
                if (length.longValue() < IfMibData.HEAD_SIZE) {
                    continue;
                }
                IfMibData read = new IfMibData(buffer);
                String interfaceName = read.name();
                if (!interfaceName.isEmpty()) {
                    rows.add(new Interface(
                            interfaceName, Byte.toUnsignedInt(read.ifi_type), hardware.contains(interfaceName)));
                }
            }
        }
        return rows;
    }

    /** The BSD names of the interfaces IOKit publishes an {@code IONetworkInterface} for. */
    private static Set<String> hardwareInterfaceNames() {
        Set<String> names = new HashSet<>();
        IOIterator iterator = matching(NETWORK_INTERFACE_CLASS);
        try {
            for (IORegistryEntry entry = iterator.next(); entry != null; entry = iterator.next()) {
                try {
                    String bsdName = entry.getStringProperty(BSD_NAME_KEY);
                    if (bsdName != null && !bsdName.isBlank()) {
                        names.add(bsdName);
                    }
                } finally {
                    entry.release();
                }
            }
        } finally {
            iterator.release();
        }
        return names;
    }

    private static IOIterator matching(String className) {
        IOIterator iterator = IOKitUtil.getMatchingServices(className);
        if (iterator == null) {
            throw new IllegalStateException("IOServiceGetMatchingServices(" + className + ") gave no iterator");
        }
        return iterator;
    }

    /** What publishes the media object, and what the hardware above it is attached to. */
    private static Medium mediumOf(IORegistryEntry media, String bsdName) {
        boolean byStorageDriver = false;
        boolean byStorageLayer = false;
        PointerByReference parent = new PointerByReference();
        if (IOKit.INSTANCE.IORegistryEntryGetParentEntry(media, SERVICE_PLANE, parent) == 0
                && parent.getValue() != null) {
            IORegistryEntry provider = new IORegistryEntry(parent.getValue());
            try {
                byStorageDriver = provider.conformsTo(BLOCK_STORAGE_DRIVER_CLASS);
                byStorageLayer = !byStorageDriver && provider.conformsTo(STORAGE_CLASS);
            } finally {
                provider.release();
            }
        }
        // Only a whole hardware medium needs the interconnect; for a layer above one it says nothing.
        Optional<String> interconnect = byStorageDriver ? physicalInterconnect(media) : Optional.empty();
        return new Medium(bsdName, byStorageDriver, byStorageLayer, interconnect);
    }

    /** "Physical Interconnect" of the "Protocol Characteristics" of the media or of a parent of it. */
    private static Optional<String> physicalInterconnect(IORegistryEntry media) {
        CFStringRef key = CFStringRef.createCFString(PROTOCOL_CHARACTERISTICS_KEY);
        try {
            CFTypeRef property = IOKit.INSTANCE.IORegistryEntrySearchCFProperty(
                    media,
                    SERVICE_PLANE,
                    key,
                    null,
                    IOKit.kIORegistryIterateParents | IOKit.kIORegistryIterateRecursively);
            if (property == null) {
                return Optional.empty();
            }
            try {
                if (!property.isTypeID(CoreFoundation.INSTANCE.CFDictionaryGetTypeID())) {
                    return Optional.empty();
                }
                return interconnectOf(new CFDictionaryRef(property.getPointer()));
            } finally {
                property.release();
            }
        } finally {
            key.release();
        }
    }

    private static Optional<String> interconnectOf(CFDictionaryRef characteristics) {
        CFStringRef key = CFStringRef.createCFString(PHYSICAL_INTERCONNECT_KEY);
        try {
            PointerByReference value = new PointerByReference();
            if (!characteristics.getValueIfPresent(key, value) || value.getValue() == null) {
                return Optional.empty();
            }
            // The value belongs to the dictionary (CFDictionaryGetValue): it is not released here.
            CFTypeRef type = new CFTypeRef(value.getValue());
            if (!type.isTypeID(CoreFoundation.INSTANCE.CFStringGetTypeID())) {
                return Optional.empty();
            }
            return Optional.ofNullable(new CFStringRef(value.getValue()).stringValue());
        } finally {
            key.release();
        }
    }

    /** {@code net.link.generic.system.ifcount}: how many rows the interface table has. */
    private static int interfaceCount() {
        int[] name = {CTL_NET, PF_LINK, NETLINK_GENERIC, IFMIB_SYSTEM, IFMIB_IFCOUNT};
        try (Memory buffer = new Memory(Integer.BYTES)) {
            buffer.clear();
            LibCAPI.size_t.ByReference length = new LibCAPI.size_t.ByReference();
            length.setValue(Integer.BYTES);
            if (SystemB.INSTANCE.sysctl(name, name.length, buffer, length, null, LibCAPI.size_t.ZERO) != 0) {
                throw new IllegalStateException(
                        "sysctl net.link.generic.system.ifcount failed: errno " + Native.getLastError());
            }
            int count = buffer.getInt(0);
            if (count < 0 || count > MAX_INTERFACES) {
                throw new IllegalStateException("The interface table says it has " + count + " rows");
            }
            return count;
        }
    }

    /** The bytes one row of the interface table needs, as sysctl says with no buffer given. */
    private static long rowSize() {
        int[] name = {CTL_NET, PF_LINK, NETLINK_GENERIC, IFMIB_IFDATA, 1, IFDATA_GENERAL};
        LibCAPI.size_t.ByReference length = new LibCAPI.size_t.ByReference();
        if (SystemB.INSTANCE.sysctl(name, name.length, null, length, null, LibCAPI.size_t.ZERO) != 0) {
            throw new IllegalStateException(
                    "sysctl net.link.generic.ifdata length failed: errno " + Native.getLastError());
        }
        long size = length.longValue();
        if (size < IfMibData.HEAD_SIZE) {
            throw new IllegalStateException(
                    "A row of the interface table is " + size + " bytes, shorter than the fields read");
        }
        return size;
    }
}
