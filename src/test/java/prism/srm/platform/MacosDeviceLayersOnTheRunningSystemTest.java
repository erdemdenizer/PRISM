package prism.srm.platform;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;
import prism.srm.domain.DeviceLayer;
import prism.srm.domain.DiskCounters;
import prism.srm.domain.NetworkCounters;

/**
 * On the running macOS system, through the platform the application uses: every disk and interface
 * the metrics library lists gets a layer, so the totals of the Overview can be known. Before the
 * macOS source of layers every one was UNKNOWN, and the Overview's Disk and Network said
 * "Unavailable" on every Mac.
 *
 * <p>Two kinds of assertion, deliberately apart. The invariants hold on every Mac and fail the
 * build. The two that depend on the host — nothing unknown, and at least one physical device —
 * are the preconditions {@code DeviceRateTracker} needs for a total, and both can be false on a
 * Mac that is working correctly: a bridge, link aggregate or VLAN that carries an address is
 * rightly unknown ({@code MacosDeviceLayers}), and a virtual machine's disk is rightly logical,
 * because its interconnect is the documented "Virtual Interface". Those are assumptions, so such a
 * machine skips with the devices named rather than failing for doing the right thing.
 */
@EnabledOnOs(OS.MAC)
class MacosDeviceLayersOnTheRunningSystemTest {

    @Test
    void everyListedDiskAndInterfaceIsClassifiedAsItsKindRequires() {
        SystemMetricsSource source = HostPlatform.create().systemMetricsSource();

        List<DiskCounters> disks = source.diskCounters();
        List<NetworkCounters> interfaces = source.networkCounters();

        assertThat(disks).as("a running Mac lists a disk").isNotEmpty();
        assertThat(interfaces).as("a running Mac lists an interface").isNotEmpty();

        // Invariants: a part of a disk is always a layer above it, and the interfaces the network
        // stack makes for itself are never hardware. If any of these came out physical, the layer
        // source would be matching the wrong thing and the totals would count bytes twice.
        assertThat(disks)
                .filteredOn(disk -> disk.device().matches("disk\\d+s\\d+.*"))
                .allSatisfy(disk -> assertThat(disk.layer())
                        .as("a part of a disk: %s", disk.device())
                        .isEqualTo(DeviceLayer.LOGICAL));
        assertThat(interfaces)
                .filteredOn(line -> line.name().matches("lo\\d+|utun\\d+|gif\\d+|stf\\d+|awdl\\d+|llw\\d+|ap\\d+"))
                .allSatisfy(line -> assertThat(line.layer())
                        .as("an interface the network stack made: %s", line.name())
                        .isEqualTo(DeviceLayer.LOGICAL));
        // The whole point: not everything is one answer. A Mac lists more than one kind of each.
        assertThat(disks).anySatisfy(disk -> assertThat(disk.layer()).isEqualTo(DeviceLayer.LOGICAL));
        assertThat(interfaces).anySatisfy(line -> assertThat(line.layer()).isEqualTo(DeviceLayer.LOGICAL));

        List<String> unknown = Stream.concat(
                        disks.stream()
                                .filter(disk -> disk.layer() == DeviceLayer.UNKNOWN)
                                .map(DiskCounters::device),
                        interfaces.stream()
                                .filter(line -> line.layer() == DeviceLayer.UNKNOWN)
                                .map(NetworkCounters::name))
                .toList();
        assumeTrue(
                unknown.isEmpty(),
                "this Mac lists a device whose layer cannot be known, which is a correct answer here: " + unknown);

        assertThat(disks)
                .as("a Mac with no unknown device has a physical disk to add up")
                .anySatisfy(disk -> assertThat(disk.layer()).isEqualTo(DeviceLayer.PHYSICAL));
        assertThat(interfaces)
                .as("a Mac with no unknown device has a physical interface to add up")
                .anySatisfy(line -> assertThat(line.layer()).isEqualTo(DeviceLayer.PHYSICAL));
    }

    /**
     * The same devices get the same layers from a source that has read the system again: a reading
     * is not a guess that changes. A second {@link HostPlatform} is built on purpose, because one
     * source answers the second call from {@code DeviceLayerCache} without asking the system.
     */
    @Test
    void anotherReadingOfTheSystemGivesTheSameLayers() {
        Map<String, DeviceLayer> firstDisks = diskLayers(HostPlatform.create().systemMetricsSource());
        Map<String, DeviceLayer> firstInterfaces =
                networkLayers(HostPlatform.create().systemMetricsSource());

        SystemMetricsSource second = HostPlatform.create().systemMetricsSource();

        assertThat(diskLayers(second)).isEqualTo(firstDisks);
        assertThat(networkLayers(second)).isEqualTo(firstInterfaces);
    }

    private static Map<String, DeviceLayer> diskLayers(SystemMetricsSource source) {
        return source.diskCounters().stream().collect(Collectors.toMap(DiskCounters::device, DiskCounters::layer));
    }

    private static Map<String, DeviceLayer> networkLayers(SystemMetricsSource source) {
        return source.networkCounters().stream()
                .collect(Collectors.toMap(NetworkCounters::name, NetworkCounters::layer));
    }
}
