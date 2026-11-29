package prism.srm.platform.macos;

import com.sun.jna.Pointer;
import com.sun.jna.Structure;
import java.nio.charset.StandardCharsets;

/**
 * The head of {@code struct ifmibdata} as {@code sysctl(net.link.generic.ifdata.<row>.1)} returns
 * it: the interface's name and the first byte of its {@code struct if_data64}, which is {@code
 * ifi_type}. No other field is read, and the structure's full size is never assumed: the buffer is
 * as long as sysctl says it needs to be, and this head lies over its start.
 *
 * <p>From net/if_mib.h:
 *
 * <pre>
 * struct ifmibdata {
 *     char             ifmd_name[IFNAMSIZ];  // name of interface
 *     unsigned int     ifmd_pcount;          // number of promiscuous listeners
 *     unsigned int     ifmd_flags;           // interface flags
 *     unsigned int     ifmd_snd_len;         // instantaneous length of send queue
 *     unsigned int     ifmd_snd_maxlen;      // maximum length of send queue
 *     unsigned int     ifmd_snd_drops;       // number of drops in send queue
 *     unsigned int     ifmd_filler[4];       // for future expansion
 *     struct if_data64 ifmd_data;            // generic information and statistics
 * };
 * </pre>
 *
 * with {@code IFNAMSIZ} 16 (net/if.h: {@code #define IF_NAMESIZE 16}) and {@code struct if_data64}
 * beginning {@code u_char ifi_type} (net/if_var.h). {@code if_data64} is declared inside {@code
 * #pragma pack(4)} in net/if_var.h, so its alignment is 4 and {@code ifmd_data} follows {@code
 * ifmd_filler} with no padding: {@code ifi_type} is the byte at offset 52. Measured with the
 * compiler of this system against the SDK headers ({@code offsetof}): {@code ifmd_name} 0, {@code
 * ifmd_pcount} 16, {@code ifmd_filler} 36, {@code ifmd_data} 52, {@code sizeof(struct ifmibdata)}
 * 180, {@code sizeof(struct if_data64)} 128, {@code offsetof(struct if_data64, ifi_type)} 0. The
 * fields are mapped so that JNA computes exactly those offsets, and {@code IfMibDataTest} ties them
 * to these numbers.
 *
 * <p>https://github.com/apple-oss-distributions/xnu/blob/main/bsd/net/if_mib.h
 * https://github.com/apple-oss-distributions/xnu/blob/main/bsd/net/if_var.h
 */
@Structure.FieldOrder({
    "ifmd_name",
    "ifmd_pcount",
    "ifmd_flags",
    "ifmd_snd_len",
    "ifmd_snd_maxlen",
    "ifmd_snd_drops",
    "ifmd_filler",
    "ifi_type"
})
public final class IfMibData extends Structure {

    /** {@code IF_NAMESIZE}, net/if.h. */
    static final int IF_NAMESIZE = 16;

    /** The bytes of the fields read: 52 plus the one type byte, padded to the alignment of 4. */
    static final int HEAD_SIZE = 56;

    public byte[] ifmd_name = new byte[IF_NAMESIZE];
    public int ifmd_pcount;
    public int ifmd_flags;
    public int ifmd_snd_len;
    public int ifmd_snd_maxlen;
    public int ifmd_snd_drops;
    public int[] ifmd_filler = new int[4];

    /** The first byte of {@code ifmd_data}, which is {@code struct if_data64}'s {@code ifi_type}. */
    public byte ifi_type;

    /** An empty head, for its size and offsets. */
    public IfMibData() {
        super();
    }

    /** The head over the start of a buffer sysctl filled; reads it. */
    IfMibData(Pointer memory) {
        super(memory);
        read();
    }

    /** Where a field lies from the start of the structure, as JNA lays it out; for the layout tests. */
    int offsetOf(String field) {
        return fieldOffset(field);
    }

    /**
     * {@code ifmd_name} as text: the bytes up to the first NUL. The kernel fills the array with a
     * C string, so a name that fills it has no terminator and all 16 bytes are the name.
     */
    String name() {
        int length = 0;
        while (length < ifmd_name.length && ifmd_name[length] != 0) {
            length++;
        }
        return new String(ifmd_name, 0, length, StandardCharsets.US_ASCII);
    }
}
