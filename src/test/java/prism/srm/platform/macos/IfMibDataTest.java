package prism.srm.platform.macos;

import static org.assertj.core.api.Assertions.assertThat;

import com.sun.jna.Memory;
import com.sun.jna.Native;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIf;

/**
 * The layout of the head of {@code struct ifmibdata} as {@link IfMibData} maps it. The numbers are
 * those the compiler of a macOS system reports for the SDK headers with {@code offsetof}:
 * {@code ifmd_name} 0, {@code ifmd_pcount} 16, {@code ifmd_filler} 36, {@code ifmd_data} 52, and
 * {@code ifi_type} at the start of {@code struct if_data64}. {@code ifmd_data} sits at 52 and not at
 * 56 because net/if_var.h declares {@code if_data64} inside {@code #pragma pack(4)}. The fields are
 * Java {@code int} and {@code byte}, so the layout is the same on any 64-bit system and is checked
 * here on whichever runs the tests; on macOS it is also read from the real system.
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
            buffer.setString(0, "en0");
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
            buffer.setString(0, "bridge0");
            buffer.setByte(52, (byte) 0xd1);

            IfMibData read = new IfMibData(buffer);

            assertThat(read.name()).isEqualTo("bridge0");
            assertThat(Byte.toUnsignedInt(read.ifi_type)).isEqualTo(MacosDeviceLayers.IFT_BRIDGE);
        }
    }

    /** A name that fills the array has no terminator: all sixteen bytes are the name. */
    @Test
    void aNameThatFillsTheArrayIsReadWhole() {
        try (Memory buffer = new Memory(180)) {
            buffer.clear();
            buffer.write(0, "abcdefghijklmnop".getBytes(java.nio.charset.StandardCharsets.US_ASCII), 0, 16);
            buffer.setByte(52, (byte) 0x01);

            IfMibData read = new IfMibData(buffer);

            assertThat(read.name()).isEqualTo("abcdefghijklmnop");
        }
    }
}
