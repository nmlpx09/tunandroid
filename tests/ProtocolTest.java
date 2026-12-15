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
        PacketCodec codec = new PacketCodec("secret", 1440);
        byte[] salt = new byte[16];
        for (int i = 0; i < salt.length; i++) salt[i] = (byte) i;
        byte[] encrypted = new byte[48];
        int encryptedLength = codec.encode(encrypted, 16, salt);
        // Verified with gen_prga from tundriver 8bc5467 and OpenSSL HMAC-SHA256.
        byte[] expected = java.util.HexFormat.of().parseHex(
                "b3cb79bb9d3032bf06a1e9394c8202f6000102030405060708090a0b0c0d0e0f7c04fc11e22f2c45c9cbb91cb47d1e24");
        check(Arrays.equals(encrypted, expected), "Independent tundriver wire vector");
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
        byte[] first = new byte[64], second = new byte[64];
        codec.encode(first, 32); codec.encode(second, 32);
        check(!Arrays.equals(first, second), "Random salt changes wire data");
        byte[] oversized = new byte[PacketCodec.MAX_MTU + PacketCodec.HEADER_LENGTH + 1];
        reject(codec, oversized, oversized.length);
        for (int length : new int[]{0, -1, 1441}) {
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
        for (int length : new int[]{20, 28, 576, 1400, 1440}) {
            codec = new PacketCodec("secret", 1440);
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
            check(encodedLength == length + PacketCodec.HEADER_LENGTH, "Encrypted packet includes tag and salt");
            check(codec.decode(ip, encodedLength) == length, "Decoded packet length");
            check(Arrays.equals(Arrays.copyOf(ip, length), Arrays.copyOf(original, length)), "Packet round trip");
            check(!PacketCodec.isIpv4(ip, length - 1), "Reject truncation");
            ip[0] = 0x65;
            check(!PacketCodec.isIpv4(ip, length), "Reject IPv6");
            ip[0] = 0x44;
            check(!PacketCodec.isIpv4(ip, length), "Reject short IPv4 header");
        }
        check(!PacketCodec.isIpv4(new byte[19], 19), "Reject short packet");
        boolean missingHeaderRejected = false;
        try { codec.decode(new byte[3], 3); }
        catch (IllegalArgumentException ignored) { missingHeaderRejected = true; }
        check(missingHeaderRejected, "Reject missing encryption header");
        new TunnelConfig("203.0.113.10", "69", "10.0.3.2", "1.1.1.1", "1440", "secret");
        invalid("203.0.113.10", "69", "10.0.3.2", "1.1.1.1", "1441", "secret");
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
