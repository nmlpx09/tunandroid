// SPDX-License-Identifier: GPL-2.0
package org.tnet.android;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.Arrays;
import javax.crypto.AEADBadTagException;
import javax.crypto.Cipher;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/** Updated tundriver protocol: nonce || tag || ciphertext. One codec per thread. */
public final class PacketCodec {
    public static final int MAX_MTU = 1444;
    private static final int NONCE_LENGTH = 12;
    private static final int TAG_LENGTH = 16;
    public static final int HEADER_LENGTH = NONCE_LENGTH + TAG_LENGTH;
    private final SecretKeySpec packetKey;
    private final Cipher cipher;
    private final int mtu;
    private final SecureRandom random = new SecureRandom();

    public PacketCodec(String key, int mtu) {
        if (key == null || key.isEmpty() || key.indexOf('\0') >= 0)
            throw new IllegalArgumentException("Key must be nonempty and contain no NUL");
        if (mtu <= 0 || mtu > MAX_MTU) throw new IllegalArgumentException("Invalid MTU");
        this.mtu = mtu;
        try {
            byte[] keyBytes = key.getBytes(StandardCharsets.UTF_8);
            byte[] derived = null;
            try {
                derived = MessageDigest.getInstance("SHA-256").digest(keyBytes);
                packetKey = new SecretKeySpec(derived, "ChaCha20");
            } finally {
                Arrays.fill(keyBytes, (byte) 0);
                if (derived != null) Arrays.fill(derived, (byte) 0);
            }
            cipher = newCipher();
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("Required cryptographic provider unavailable", e);
        }
    }

    private static Cipher newCipher() throws GeneralSecurityException {
        try {
            return Cipher.getInstance("ChaCha20/Poly1305/NoPadding");
        } catch (NoSuchAlgorithmException e) {
            // The desktop JDK uses a different name for the same transformation.
            return Cipher.getInstance("ChaCha20-Poly1305");
        }
    }

    public int encode(byte[] bytes, int length) {
        byte[] nonce = new byte[NONCE_LENGTH];
        random.nextBytes(nonce);
        return encode(bytes, length, nonce);
    }

    // Explicit nonce for cross-language protocol vectors; production uses SecureRandom.
    public int encode(byte[] bytes, int length, byte[] nonce) {
        if (length <= 0 || length > mtu || length > bytes.length - HEADER_LENGTH
                || nonce.length != NONCE_LENGTH)
            throw new IllegalArgumentException("Invalid packet or nonce length");
        try {
            cipher.init(Cipher.ENCRYPT_MODE, packetKey, new IvParameterSpec(nonce));
            // JCA returns ciphertext || tag; the server puts the tag before ciphertext.
            byte[] encrypted = cipher.doFinal(bytes, 0, length);
            System.arraycopy(nonce, 0, bytes, 0, NONCE_LENGTH);
            System.arraycopy(encrypted, length, bytes, NONCE_LENGTH, TAG_LENGTH);
            System.arraycopy(encrypted, 0, bytes, HEADER_LENGTH, length);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("Packet encryption failed", e);
        }
        return length + HEADER_LENGTH;
    }

    public int decode(byte[] bytes, int length) {
        if (length <= HEADER_LENGTH || length > bytes.length || length - HEADER_LENGTH > mtu)
            throw new IllegalArgumentException("Invalid encrypted packet length");
        int payloadLength = length - HEADER_LENGTH;
        byte[] encrypted = new byte[payloadLength + TAG_LENGTH];
        System.arraycopy(bytes, HEADER_LENGTH, encrypted, 0, payloadLength);
        System.arraycopy(bytes, NONCE_LENGTH, encrypted, payloadLength, TAG_LENGTH);
        byte[] plaintext = null;
        try {
            // JDK 17 rejects a reused key/nonce on the same Cipher, including
            // decryption retries after a bad tag. Each received packet must be
            // verified independently, so use a fresh decryptor for it.
            Cipher decryptor = newCipher();
            decryptor.init(Cipher.DECRYPT_MODE, packetKey,
                    new IvParameterSpec(bytes, 0, NONCE_LENGTH));
            plaintext = decryptor.doFinal(encrypted);
            // Publish plaintext only after the provider has verified the tag.
            System.arraycopy(plaintext, 0, bytes, 0, payloadLength);
            return payloadLength;
        } catch (AEADBadTagException e) {
            throw new IllegalArgumentException("Packet authentication failed", e);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("Packet decryption failed", e);
        } finally {
            Arrays.fill(encrypted, (byte) 0);
            if (plaintext != null) Arrays.fill(plaintext, (byte) 0);
        }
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
