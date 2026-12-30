// SPDX-License-Identifier: GPL-2.0
import org.tnet.android.PacketCodec;
import org.tnet.android.TunnelConfig;
import java.util.Arrays;
import java.util.Random;

public final class ProtocolTest {
    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
    private static void invalid(String host, String port, String address, String dns, String mtu, String key) {
        try { new TunnelConfig(host, port, address, dns, mtu, key); }
        catch (IllegalArgumentException expected) { return; }
        throw new AssertionError("Invalid config was accepted");
    }
    private static void reject(PacketCodec codec, byte[] packet, int length) {
        try { codec.decode(packet, length); }
        catch (IllegalArgumentException expected) { return; }
        throw new AssertionError("Unauthenticated packet accepted");
    }
    public static void main(String[] args) throws Exception {
        PacketCodec codec = new PacketCodec("secret", PacketCodec.MAX_MTU);
        byte[] nonce = new byte[12];
        for (int i = 0; i < nonce.length; i++) nonce[i] = (byte) i;
        byte[] encrypted = new byte[16 + PacketCodec.HEADER_LENGTH];
        int encryptedLength = codec.encode(encrypted, 16, nonce);
        // Independently generated with Python cryptography (OpenSSL),
        // using the updated tundriver key derivation and framing, with no AAD.
        byte[] expected = java.util.HexFormat.of().parseHex(
                "000102030405060708090a0b4613ad566db29980fd8bc749ab37bae89dfc2f26dad8a5535ed638e61236eff7");
        check(Arrays.equals(encrypted, expected), "Independent tundriver wire vector");
        // A UDP duplicate must be verified independently even with the same nonce.
        for (int attempt = 0; attempt < 2; attempt++) {
            byte[] duplicate = expected.clone();
            check(codec.decode(duplicate, duplicate.length) == 16, "Duplicate packet length");
            check(Arrays.equals(Arrays.copyOf(duplicate, 16), new byte[16]),
                    "Duplicate packet plaintext");
        }
        byte[] legacy = java.util.HexFormat.of().parseHex(
                "000102030405060708090a0b962841f8e64af0a8f56f594b94da2bca4d9c718eab89d151c498ec8d5dcecce6");
        reject(codec, legacy, legacy.length);
        for (int at = 0; at < encrypted.length; at++) {
            byte[] damaged = encrypted.clone();
            damaged[at] ^= 1;
            byte[] before = damaged.clone();
            reject(codec, damaged, damaged.length);
            check(Arrays.equals(before, damaged), "Reject before modifying ciphertext");
        }
        reject(new PacketCodec("wrong key", 1440), encrypted.clone(), encrypted.length);
        for (int length = 0; length < encrypted.length; length++)
            reject(codec, encrypted.clone(), length);
        check(codec.decode(encrypted, encryptedLength) == 16, "Decryption length");
        check(Arrays.equals(Arrays.copyOf(encrypted, 16), new byte[16]), "Vector decryption");
        PacketCodec unicode = new PacketCodec(" test\"\\\nключ 🔑 ", PacketCodec.MAX_MTU);
        byte[] unicodePacket = new byte[33 + PacketCodec.HEADER_LENGTH];
        for (int i = 0; i < 33; i++) unicodePacket[i] = (byte) i;
        byte[] unicodePlaintext = Arrays.copyOf(unicodePacket, 33);
        for (int i = 0; i < nonce.length; i++) nonce[i] = (byte) (i + 12);
        int unicodeLength = unicode.encode(unicodePacket, 33, nonce);
        byte[] unicodeExpected = java.util.HexFormat.of().parseHex(
                "0c0d0e0f101112131415161760c99b8d961233aad81184a98f6712e7680bd4b4602bbbb299aef219f094c09c8a277cd3e4e4ca88cc7418ebea199d4b5c");
        check(Arrays.equals(unicodePacket, unicodeExpected), "Independent UTF-8 key vector");
        check(unicode.decode(unicodePacket, unicodeLength) == 33, "UTF-8 vector length");
        check(Arrays.equals(Arrays.copyOf(unicodePacket, 33), unicodePlaintext), "UTF-8 vector decryption");
        byte[] first = new byte[64], second = new byte[64];
        codec.encode(first, 32); codec.encode(second, 32);
        check(!Arrays.equals(first, second), "Random nonce changes wire data");
        for (int nonceLength : new int[]{0, 11, 13, 16}) {
            boolean rejected = false;
            try { codec.encode(new byte[64], 20, new byte[nonceLength]); }
            catch (IllegalArgumentException expectedFailure) { rejected = true; }
            check(rejected, "Reject invalid nonce length");
        }
        byte[] oversized = new byte[PacketCodec.MAX_MTU + PacketCodec.HEADER_LENGTH + 1];
        reject(codec, oversized, oversized.length);
        for (int length : new int[]{0, -1, 1445}) {
            boolean rejected = false;
            try { codec.encode(oversized, length); }
            catch (IllegalArgumentException expectedFailure) { rejected = true; }
            check(rejected, "Reject invalid outgoing length");
        }
        boolean shortBufferRejected = false;
        try { codec.encode(new byte[20], 20); }
        catch (IllegalArgumentException expectedFailure) { shortBufferRejected = true; }
        check(shortBufferRejected, "Reserve space for authentication header");
        Random random = new Random(7);
        for (int length : new int[]{20, 28, 576, 1400, 1440, 1444}) {
            codec = new PacketCodec("secret", PacketCodec.MAX_MTU);
            byte[] ip = new byte[length + PacketCodec.HEADER_LENGTH];
            random.nextBytes(ip);
            ip[0] = 0x45;
            ip[2] = (byte) (length >> 8);
            ip[3] = (byte) length;
            ip[16] = 10; ip[17] = 0; ip[18] = 3; ip[19] = 2;
            byte[] original = ip.clone();
            check(PacketCodec.isIpv4(ip, length), "Valid IPv4");
            check(PacketCodec.addressedTo(ip, "10.0.3.2"), "Correct destination");
            check(!PacketCodec.addressedTo(ip, "10.0.3.3"), "Wrong destination");
            int encodedLength = codec.encode(ip, length);
            check(encodedLength == length + PacketCodec.HEADER_LENGTH, "Encrypted packet includes nonce and tag");
            check(encodedLength <= 1472, "Fits IPv4 UDP payload at 1500-byte outer MTU");
            check(codec.decode(ip, encodedLength) == length, "Decoded packet length");
            check(Arrays.equals(Arrays.copyOf(ip, length), Arrays.copyOf(original, length)), "Packet round trip");
            check(!PacketCodec.isIpv4(ip, length - 1), "Reject truncation");
            ip[0] = 0x65;
            check(!PacketCodec.isIpv4(ip, length), "Reject IPv6");
            ip[0] = 0x44;
            check(!PacketCodec.isIpv4(ip, length), "Reject short IPv4 header");
        }
        // Reuse a codec over varying block boundaries and after authentication failures.
        codec = new PacketCodec("secret", PacketCodec.MAX_MTU);
        for (int length = 1; length <= PacketCodec.MAX_MTU; length++) {
            byte[] packet = new byte[length + PacketCodec.HEADER_LENGTH];
            random.nextBytes(packet);
            byte[] original = Arrays.copyOf(packet, length);
            int wireLength = codec.encode(packet, length);
            byte[] damaged = packet.clone();
            damaged[wireLength - 1] ^= 1;
            reject(codec, damaged, wireLength);
            check(codec.decode(packet, wireLength) == length, "Repeated decryption length");
            check(Arrays.equals(Arrays.copyOf(packet, length), original), "Repeated packet round trip");
        }
        check(!PacketCodec.isIpv4(new byte[19], 19), "Reject short packet");
        boolean missingHeaderRejected = false;
        try { codec.decode(new byte[3], 3); }
        catch (IllegalArgumentException ignored) { missingHeaderRejected = true; }
        check(missingHeaderRejected, "Reject missing encryption header");
        new TunnelConfig("203.0.113.10", "69", "10.0.3.2", "1.1.1.1", "1440", "secret");
        new TunnelConfig("203.0.113.10", "69", "10.0.3.2", "1.1.1.1", "1444", "secret");
        invalid("203.0.113.10", "69", "10.0.3.2", "1.1.1.1", "1445", "secret");
        invalid("203.0.113.10", "69", "10.0.3.2", "1.1.1.1", "1440", "abc\0def");
        invalid("server.example", "69", "10.0.3.2", "1.1.1.1", "1440", "secret");
        invalid("203.0.113.256", "69", "10.0.3.2", "1.1.1.1", "1440", "secret");
        invalid("203.0.113.10", "0", "10.0.3.2", "1.1.1.1", "1440", "secret");
        invalid("203.0.113.10", "65536", "10.0.3.2", "1.1.1.1", "1440", "secret");
        invalid("203.0.113.10", "69", "10.0.3.2", "1.1.1.1", "1500", "secret");
        invalid("203.0.113.10", "69", "10.0.3.2", "::1", "1440", "secret");
        invalid("203.0.113.10", "69", "224.0.0.1", "1.1.1.1", "1440", "secret");
        invalid("203.0.113.10", "69", "10.0.3.2", "1.1.1.1", "1440", "");
        System.out.println("Packet protocol, IPv4 filtering and configuration tests passed.");
    }
}
