// SPDX-License-Identifier: GPL-2.0
package org.tnet.android;

import android.util.Base64;
import android.content.SharedPreferences;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;

/** Preserves the existing app-password format for installed profiles. */
public final class AppPassword {
    public static final String SALT = "appPasswordSalt";
    public static final String HASH = "appPasswordHash";
    public static final String IS_PIN = "appPasswordIsPin";
    private AppPassword() {}

    public static String randomSalt() {
        byte[] salt = new byte[16];
        new SecureRandom().nextBytes(salt);
        return Base64.encodeToString(salt, Base64.NO_WRAP);
    }

    public static String hash(String salt, String password) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            digest.update(salt.getBytes(StandardCharsets.UTF_8));
            digest.update((byte) 0);
            return Base64.encodeToString(digest.digest(password.getBytes(StandardCharsets.UTF_8)), Base64.NO_WRAP);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("Password verification unavailable", e);
        }
    }

    public static boolean matches(String salt, String expected, String password) {
        return salt != null && expected != null && !expected.isEmpty() && password != null
                && MessageDigest.isEqual(expected.getBytes(StandardCharsets.UTF_8),
                        hash(salt, password).getBytes(StandardCharsets.UTF_8));
    }

    public static boolean savePin(SharedPreferences prefs, String pin) {
        if (pin == null || !pin.matches("[0-9]{4,12}"))
            throw new IllegalArgumentException("Use 4–12 digits");
        synchronized (prefs) {
            String oldSalt = prefs.getString(SALT, null);
            String oldHash = prefs.getString(HASH, null);
            boolean hadPinFlag = prefs.contains(IS_PIN);
            boolean oldPinFlag = prefs.getBoolean(IS_PIN, false);
            String salt = randomSalt();
            if (prefs.edit().putString(SALT, salt).putString(HASH, hash(salt, pin))
                    .putBoolean(IS_PIN, true).commit()) return true;
            SharedPreferences.Editor restore = prefs.edit().putString(SALT, oldSalt).putString(HASH, oldHash);
            if (hadPinFlag) restore.putBoolean(IS_PIN, oldPinFlag);
            else restore.remove(IS_PIN);
            restore.apply();
            return false;
        }
    }
}
