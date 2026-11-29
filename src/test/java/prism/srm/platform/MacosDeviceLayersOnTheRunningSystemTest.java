package prism.srm.platform;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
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
 * <p>A Mac with a bridge, a link aggregate or a VLAN that carries an address would rightly make that
 * interface UNKNOWN ({@code MacosDeviceLayers}); the {@code bridge0} an Apple Silicon Mac creates
 * for its Thunderbolt ports carries none and the listing does not show it.
 */
@EnabledOnOs(OS.MAC)
class MacosDeviceLayersOnTheRunningSystemTest {

    @Test
    void everyListedDiskAndInterfaceHasAKnownLayer() {
        SystemMetricsSource source = HostPlatform.create().systemMetricsSource();

        List<DiskCounters> disks = source.diskCounters();
        List<NetworkCounters> interfaces = source.networkCounters();

        assertThat(disks).as("a running Mac lists a disk").isNotEmpty();
        assertThat(disks)
                .allSatisfy(disk -> assertThat(disk.layer())
                        .as("layer of %s", disk.device())
                        .isNotEqualTo(DeviceLayer.UNKNOWN));
        assertThat(interfaces).as("a running Mac lists an interface").isNotEmpty();
        assertThat(interfaces)
                .allSatisfy(networkInterface -> assertThat(networkInterface.layer())
                        .as("layer of %s", networkInterface.name())
                        .isNotEqualTo(DeviceLayer.UNKNOWN));
        assertThat(disks).anySatisfy(disk -> assertThat(disk.layer()).isEqualTo(DeviceLayer.PHYSICAL));
        assertThat(interfaces)
                .anySatisfy(
                        networkInterface -> assertThat(networkInterface.layer()).isEqualTo(DeviceLayer.PHYSICAL));
    }

    /** The same devices get the same layers again: a reading is not a guess that changes. */
    @Test
    void theLayersAreTheSameOnASecondReading() {
        SystemMetricsSource source = HostPlatform.create().systemMetricsSource();

        Map<String, DeviceLayer> firstDisks = diskLayers(source);
        Map<String, DeviceLayer> firstInterfaces = networkLayers(source);
        Map<String, DeviceLayer> secondDisks = diskLayers(source);
        Map<String, DeviceLayer> secondInterfaces = networkLayers(source);

        assertThat(secondDisks).isEqualTo(firstDisks);
        assertThat(secondInterfaces).isEqualTo(firstInterfaces);
    }

    private static Map<String, DeviceLayer> diskLayers(SystemMetricsSource source) {
        return source.diskCounters().stream().collect(Collectors.toMap(DiskCounters::device, DiskCounters::layer));
    }

    private static Map<String, DeviceLayer> networkLayers(SystemMetricsSource source) {
        return source.networkCounters().stream()
                .collect(Collectors.toMap(NetworkCounters::name, NetworkCounters::layer));
    }
}
