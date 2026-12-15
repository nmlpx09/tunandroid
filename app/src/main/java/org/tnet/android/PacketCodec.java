// SPDX-License-Identifier: GPL-2.0
package org.tnet.android;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Arrays;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/** tundriver 8bc5467: HMAC tag || salt || per-packet RC4-drop768 ciphertext. */
public final class PacketCodec {
    public static final int MAX_MTU = 1440;
    public static final int HEADER_LENGTH = 32;
    private static final int SALT_LENGTH = 16;
    private static final int TAG_LENGTH = 16;
    private final Mac hmac;
    private final int mtu;
    private final SecureRandom random = new SecureRandom();

    public PacketCodec(String key, int mtu) {
        if (key == null || key.isEmpty() || key.indexOf('\0') >= 0)
            throw new IllegalArgumentException("Key must be nonempty and contain no NUL");
        if (mtu <= 0 || mtu > MAX_MTU) throw new IllegalArgumentException("Invalid MTU");
        this.mtu = mtu;
        try {
            hmac = Mac.getInstance("HmacSHA256");
            hmac.init(new SecretKeySpec(key.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("HMAC-SHA256 unavailable", e);
        }
    }

    public int encode(byte[] bytes, int length) {
        byte[] salt = new byte[SALT_LENGTH];
        random.nextBytes(salt);
        return encode(bytes, length, salt);
    }

    // Explicit salt for cross-language protocol vectors; production uses SecureRandom.
    public int encode(byte[] bytes, int length, byte[] salt) {
        if (length <= 0 || length > mtu || length > bytes.length - HEADER_LENGTH
                || salt.length != SALT_LENGTH)
            throw new IllegalArgumentException("Invalid packet or salt length");
        byte[] packetKey = hmac.doFinal(salt);
        System.arraycopy(bytes, 0, bytes, HEADER_LENGTH, length);
        crypt(bytes, HEADER_LENGTH, length, packetKey);
        System.arraycopy(salt, 0, bytes, TAG_LENGTH, SALT_LENGTH);
        hmac.update(bytes, TAG_LENGTH, SALT_LENGTH + length);
        byte[] tag = hmac.doFinal();
        System.arraycopy(tag, 0, bytes, 0, TAG_LENGTH);
        Arrays.fill(tag, (byte) 0);
        return length + HEADER_LENGTH;
    }

    public int decode(byte[] bytes, int length) {
        if (length <= HEADER_LENGTH || length > bytes.length || length - HEADER_LENGTH > mtu)
            throw new IllegalArgumentException("Invalid encrypted packet length");
        hmac.update(bytes, TAG_LENGTH, length - TAG_LENGTH);
        byte[] tag = hmac.doFinal();
        boolean valid = MessageDigest.isEqual(Arrays.copyOf(tag, TAG_LENGTH),
                Arrays.copyOf(bytes, TAG_LENGTH));
        Arrays.fill(tag, (byte) 0);
        if (!valid) throw new IllegalArgumentException("Packet authentication failed");
        hmac.update(bytes, TAG_LENGTH, SALT_LENGTH);
        byte[] packetKey = hmac.doFinal();
        int payloadLength = length - HEADER_LENGTH;
        crypt(bytes, HEADER_LENGTH, payloadLength, packetKey);
        System.arraycopy(bytes, HEADER_LENGTH, bytes, 0, payloadLength);
        return payloadLength;
    }

    private static void crypt(byte[] bytes, int offset, int length, byte[] key) {
        byte[] s = new byte[256];
        try {
            for (int i = 0; i < 256; i++) s[i] = (byte) i;
            int j = 0;
            for (int i = 0; i < 256; i++) {
                j = (j + (s[i] & 255) + (key[i % key.length] & 255)) & 255;
                swap(s, i, j);
            }
            int i = 0;
            j = 0;
            for (int k = 0; k < 768 + length; k++) {
                i = (i + 1) & 255;
                j = (j + (s[i] & 255)) & 255;
                swap(s, i, j);
                if (k >= 768) bytes[offset + k - 768] ^= s[((s[i] & 255) + (s[j] & 255)) & 255];
            }
        } finally {
            Arrays.fill(s, (byte) 0);
            Arrays.fill(key, (byte) 0);
        }
    }

    private static void swap(byte[] bytes, int a, int b) {
        byte tmp = bytes[a];
        bytes[a] = bytes[b];
        bytes[b] = tmp;
    }

    public static boolean isIpv4(byte[] bytes, int length) {
        if (length < 20 || length > bytes.length || (bytes[0] & 0xf0) != 0x40) return false;
        int header = (bytes[0] & 15) * 4;
        int total = ((bytes[2] & 255) << 8) | (bytes[3] & 255);
        return header >= 20 && header <= length && total == length;
    }
    public static boolean addressedTo(byte[] packet, String ip) {
        String[] parts = ip.split("\\.");
        for (int i = 0; i < 4; i++) if ((packet[16 + i] & 255) != Integer.parseInt(parts[i])) return false;
        return true;
    }
}
