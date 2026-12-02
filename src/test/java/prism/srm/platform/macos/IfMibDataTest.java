package prism.srm.platform.macos;

import static org.assertj.core.api.Assertions.assertThat;

import com.sun.jna.Memory;
import com.sun.jna.Native;
import java.nio.charset.StandardCharsets;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIf;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;
import prism.srm.platform.macos.MacosDeviceRegistry.Interface;

/**
 * The layout of the head of {@code struct ifmibdata} as {@link IfMibData} maps it. The numbers are
 * those the compiler of a macOS system reports for the SDK headers with {@code offsetof}:
 * {@code ifmd_name} 0, {@code ifmd_pcount} 16, {@code ifmd_filler} 36, {@code ifmd_data} 52, and
 * {@code ifi_type} at the start of {@code struct if_data64}. {@code ifmd_data} sits at 52 and not at
 * 56 because net/if_var.h declares {@code if_data64} inside {@code #pragma pack(4)}.
 *
 * <p>The fields are Java {@code int} and {@code byte}, so the layout is the same on any system and
 * the offset tests prove only that JNA lays the mapping out as intended; they say nothing about
 * the kernel. {@link #theLiveInterfaceTableIsReadAtTheseOffsets()} is what ties the two together,
 * and it runs on macOS only.
 */
@EnabledIf("sixtyFourBit")
class IfMibDataTest {

    static boolean sixtyFourBit() {
        return Native.POINTER_SIZE == 8;
    }

    @Test
    void theFieldsLieWhereIfmibdataHasThem() {
        IfMibData head = new IfMibData();

        assertThat(head.offsetOf("ifmd_name")).isZero();
        assertThat(head.offsetOf("ifmd_pcount")).isEqualTo(16);
        assertThat(head.offsetOf("ifmd_flags")).isEqualTo(20);
        assertThat(head.offsetOf("ifmd_snd_len")).isEqualTo(24);
        assertThat(head.offsetOf("ifmd_snd_maxlen")).isEqualTo(28);
        assertThat(head.offsetOf("ifmd_snd_drops")).isEqualTo(32);
        assertThat(head.offsetOf("ifmd_filler")).isEqualTo(36);
        assertThat(head.offsetOf("ifi_type")).isEqualTo(52);
        assertThat(head.size()).isEqualTo(IfMibData.HEAD_SIZE);
    }

    /** Bytes laid out as the kernel lays them are read back as the name and the type. */
    @Test
    void theHeadIsReadFromTheStartOfABuffer() {
        try (Memory buffer = new Memory(180)) {
            buffer.clear();
            buffer.write(0, "en0".getBytes(StandardCharsets.US_ASCII), 0, 3);
            buffer.setByte(52, (byte) 0x06);

            IfMibData read = new IfMibData(buffer);

            assertThat(read.name()).isEqualTo("en0");
            assertThat(Byte.toUnsignedInt(read.ifi_type)).isEqualTo(0x06);
        }
    }

    /** A type above 127 is a byte the kernel means unsigned: IFT_BRIDGE is 0xd1. */
    @Test
    void aTypeAboveOneHundredAndTwentySevenIsReadUnsigned() {
        try (Memory buffer = new Memory(180)) {
            buffer.clear();
            buffer.write(0, "bridge0".getBytes(StandardCharsets.US_ASCII), 0, 7);
            buffer.setByte(52, (byte) 0xd1);

            IfMibData read = new IfMibData(buffer);

            assertThat(read.name()).isEqualTo("bridge0");
            assertThat(Byte.toUnsignedInt(read.ifi_type)).isEqualTo(MacosDeviceLayers.IFT_BRIDGE);
        }
    }

    /**
     * A name that fills the array would have no terminator. xnu copies the name with {@code
     * snprintf} into sixteen bytes, so it never produces one; the scan is bounded anyway, and this
     * pins that.
     */
    @Test
    void aNameThatFillsTheArrayIsReadWhole() {
        try (Memory buffer = new Memory(180)) {
            buffer.clear();
            buffer.write(0, "abcdefghijklmnop".getBytes(StandardCharsets.US_ASCII), 0, 16);
            buffer.setByte(52, (byte) 0x01);

            IfMibData read = new IfMibData(buffer);

            assertThat(read.name()).isEqualTo("abcdefghijklmnop");
        }
    }

    /**
     * The offsets above against the kernel that fills the structure. Every macOS has a loopback
     * interface, the kernel gives it {@code IFT_LOOP}, and reading that byte at offset 52 is the
     * only thing that shows the mapping still lies over the real {@code struct ifmibdata}: a field
     * inserted before {@code ifmd_data} by a future macOS would leave the name readable and the
     * type a garbage byte, which every other test here would still pass.
     */
    @Test
    @EnabledOnOs(OS.MAC)
    void theLiveInterfaceTableIsReadAtTheseOffsets() {
        List<Interface> rows = new JnaMacosDevices().interfaces();

        assertThat(rows).as("a running Mac has interfaces").isNotEmpty();
        assertThat(rows)
                .filteredOn(row -> row.name().equals("lo0"))
                .singleElement()
                .satisfies(loopback -> assertThat(loopback.type())
                        .as("lo0 is IFT_LOOP (0x18, net/if_types.h)")
                        .isEqualTo(0x18));
        assertThat(rows)
                .allSatisfy(row -> assertThat(row.type())
                        .as("the type of %s is one unsigned byte", row.name())
                        .isBetween(0, 255));
    }
}
