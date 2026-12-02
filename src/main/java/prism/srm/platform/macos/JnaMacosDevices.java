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

    /**
     * The highest row the interface table can have. {@code ifcount} is not a count of interfaces
     * but {@code if_index}, the highest index the kernel has ever handed out: xnu increments it per
     * new interface unit and reuses a free slot only once it reaches {@code UINT16_MAX}
     * (bsd/net/if.c, {@code if_next_index}). A detached interface keeps its index, so the ceiling
     * is the kernel's own, 65535, and the loop costs that many reads at worst.
     */
    private static final int MAX_INTERFACE_INDEX = 65_535;

    /** A row of the interface table larger than this is not read; one is 180 bytes on macOS 26. */
    private static final long MAX_ROW_SIZE = 64 * 1024;

    /** {@code ENOENT}, sys/errno.h: the row index names no interface. */
    private static final int ENOENT = 2;

    @Override
    public List<Medium> media() {
        List<Medium> media = new ArrayList<>();
        PointerByReference found = matching(MEDIA_CLASS);
        if (found.getValue() == null) {
            return media;
        }
        IOIterator iterator = new IOIterator(found.getValue());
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
        // The kernel's table is read first and IOKit second. An interface that attaches between the
        // two is then missing from the table, so it has no entry at all and the caller takes it as
        // unknown, which costs the total. Read the other way round it would be in the table without
        // an IOKit object yet, and would be called logical: its traffic would leave the total
        // silently, and the cache would keep that answer (ADR-0005 decision 4).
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
                    int errno = Native.getLastError();
                    if (errno == ENOENT) {
                        // The index names no interface: one that went since the count was read, or
                        // one of the gaps the kernel leaves. Left out, so the caller takes it as
                        // unknown rather than guessing.
                        continue;
                    }
                    throw new IllegalStateException(
                            "sysctl net.link.generic.ifdata row " + row + " failed: errno " + errno);
                }
                if (length.longValue() < IfMibData.HEAD_SIZE) {
                    continue;
                }
                IfMibData read = new IfMibData(buffer);
                String interfaceName = read.name();
                // An interface that is not fully attached gives a zeroed row with a successful
                // read (xnu bsd/net/if_mib.c only fills the name once it is attached), so a row
                // without a name is one there is nothing to say about yet.
                if (!interfaceName.isEmpty()) {
                    rows.add(new Interface(interfaceName, Byte.toUnsignedInt(read.ifi_type), false));
                }
            }
        }
        Set<String> hardware = hardwareInterfaceNames();
        return rows.stream()
                .map(row -> new Interface(row.name(), row.type(), hardware.contains(row.name())))
                .toList();
    }

    /** The BSD names of the interfaces IOKit publishes an {@code IONetworkInterface} for. */
    private static Set<String> hardwareInterfaceNames() {
        return new HashSet<>(bsdNamesOf(NETWORK_INTERFACE_CLASS));
    }

    /**
     * The BSD names of the services of a class, or an empty list when there are none.
     */
    private static List<String> bsdNamesOf(String className) {
        PointerByReference found = matching(className);
        if (found.getValue() == null) {
            return List.of();
        }
        List<String> names = new ArrayList<>();
        IOIterator iterator = new IOIterator(found.getValue());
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

    /**
     * The iterator over the services of a class. A null iterator is a success, not a failure:
     * IOKitLib.h documents it as "the iteration was successful but found no matching services", and
     * jna-platform's helper answers null for that and for a failed call alike, so the call is made
     * here and its own return code is read. The matching dictionary's one reference is consumed by
     * the call either way, so nothing leaks.
     */
    private static PointerByReference matching(String className) {
        PointerByReference found = new PointerByReference();
        int result = IOKit.INSTANCE.IOServiceGetMatchingServices(
                IOKitUtil.getMasterPort(), IOKit.INSTANCE.IOServiceMatching(className), found);
        if (result != 0) {
            throw new IllegalStateException(
                    "IOServiceGetMatchingServices(" + className + ") failed: 0x" + Integer.toHexString(result));
        }
        return found;
    }

    /** What publishes the media object, and what the hardware above it is attached to. */
    private static Medium mediumOf(IORegistryEntry media, String bsdName) {
        Provider provider = Provider.OTHER;
        PointerByReference parent = new PointerByReference();
        if (IOKit.INSTANCE.IORegistryEntryGetParentEntry(media, SERVICE_PLANE, parent) == 0
                && parent.getValue() != null) {
            IORegistryEntry publisher = new IORegistryEntry(parent.getValue());
            try {
                // IOBlockStorageDriver is itself an IOStorage, so it is asked about first.
                if (publisher.conformsTo(BLOCK_STORAGE_DRIVER_CLASS)) {
                    provider = Provider.BLOCK_STORAGE_DRIVER;
                } else if (publisher.conformsTo(STORAGE_CLASS)) {
                    provider = Provider.STORAGE_LAYER;
                }
            } finally {
                publisher.release();
            }
        }
        // Read whatever the system says and decide nothing here: the search walks the parents, so a
        // media object above a layer answers with the hardware's interconnect, and it is for
        // MacosDeviceLayers to say that the fact means nothing there.
        return new Medium(bsdName, provider, physicalInterconnect(media));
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
            if (count < 0 || count > MAX_INTERFACE_INDEX) {
                throw new IllegalStateException("The interface table's highest index is " + count);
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
        if (size < IfMibData.HEAD_SIZE || size > MAX_ROW_SIZE) {
            throw new IllegalStateException("A row of the interface table is " + size
                    + " bytes, which is shorter than the fields read or longer than a row can be");
        }
        return size;
    }
}
