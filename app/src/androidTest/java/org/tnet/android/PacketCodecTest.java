// SPDX-License-Identifier: GPL-2.0
package org.tnet.android;

import android.test.InstrumentationTestCase;
import java.util.Arrays;
import java.util.Random;

/** Verifies the device's actual crypto provider without opening a VPN or reading settings. */
@SuppressWarnings("deprecation")
public final class PacketCodecTest extends InstrumentationTestCase {
    private static byte[] hex(String value) {
        byte[] result = new byte[value.length() / 2];
        for (int i = 0; i < result.length; i++)
            result[i] = (byte) Integer.parseInt(value.substring(i * 2, i * 2 + 2), 16);
        return result;
    }

    private void reject(PacketCodec codec, byte[] packet) {
        byte[] before = packet.clone();
        try {
            codec.decode(packet, packet.length);
            fail("Unauthenticated packet accepted");
        } catch (IllegalArgumentException expected) {
            assertTrue("Rejected packet must remain unchanged", Arrays.equals(before, packet));
        }
    }

    private void vector(String key, byte[] plaintext, String wire) {
        PacketCodec codec = new PacketCodec(key, PacketCodec.MAX_MTU);
        byte[] expected = hex(wire);
        byte[] packet = Arrays.copyOf(plaintext, plaintext.length + PacketCodec.HEADER_LENGTH);
        assertEquals(expected.length, codec.encode(packet, plaintext.length,
                Arrays.copyOf(expected, 12)));
        assertTrue("Independent wire vector", Arrays.equals(expected, packet));
        for (int attempt = 0; attempt < 2; attempt++) {
            byte[] duplicate = expected.clone();
            assertEquals(plaintext.length, codec.decode(duplicate, duplicate.length));
            assertTrue("Duplicate packet plaintext",
                    Arrays.equals(plaintext, Arrays.copyOf(duplicate, plaintext.length)));
        }
        for (int i = 0; i < packet.length; i++) {
            byte[] damaged = packet.clone();
            damaged[i] ^= 1;
            reject(codec, damaged);
        }
        assertEquals(plaintext.length, codec.decode(packet, packet.length));
        assertTrue(Arrays.equals(plaintext, Arrays.copyOf(packet, plaintext.length)));
    }

    public void testIndependentWireVectors() {
        // Generated independently using Python cryptography/OpenSSL.
        vector("secret", new byte[16],
                "000102030405060708090a0b4613ad566db29980fd8bc749ab37bae89dfc2f26dad8a5535ed638e61236eff7");
        byte[] plaintext = new byte[33];
        for (int i = 0; i < plaintext.length; i++) plaintext[i] = (byte) i;
        vector(" test\"\\\nключ 🔑 ", plaintext,
                "0c0d0e0f101112131415161760c99b8d961233aad81184a98f6712e7680bd4b4602bbbb299aef219f094c09c8a277cd3e4e4ca88cc7418ebea199d4b5c");
    }

    public void testAllPacketLengthsAndRecovery() {
        PacketCodec codec = new PacketCodec("non-secret test fixture", PacketCodec.MAX_MTU);
        Random random = new Random(7);
        for (int length = 1; length <= PacketCodec.MAX_MTU; length++) {
            byte[] packet = new byte[length + PacketCodec.HEADER_LENGTH];
            random.nextBytes(packet);
            byte[] plaintext = Arrays.copyOf(packet, length);
            int wireLength = codec.encode(packet, length);
            byte[] damaged = packet.clone();
            damaged[wireLength - 1] ^= 1;
            reject(codec, damaged);
            assertEquals(length, codec.decode(packet, wireLength));
            assertTrue(Arrays.equals(plaintext, Arrays.copyOf(packet, length)));
        }
    }

    public void testRejectPreviousProtocol() {
        reject(new PacketCodec("secret", PacketCodec.MAX_MTU), hex(
                "000102030405060708090a0b962841f8e64af0a8f56f594b94da2bca4d9c718eab89d151c498ec8d5dcecce6"));
    }
}
