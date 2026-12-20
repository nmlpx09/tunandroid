// SPDX-License-Identifier: GPL-2.0
package org.tnet.android;

import android.content.SharedPreferences;

/** A separately configured credential; never included in exported profiles. */
public final class EmergencyPin {
    private static final String SALT = "emergencyPinSalt";
    private static final String HASH = "emergencyPinHash";
    private final SharedPreferences prefs;

    public EmergencyPin(SharedPreferences prefs) { this.prefs = prefs; }

    public boolean isConfigured() {
        return prefs.contains(SALT) && !prefs.getString(HASH, "").isEmpty();
    }

    public boolean isPrimaryPassword(String pin) {
        return AppPassword.matches(prefs.getString(AppPassword.SALT, null),
                prefs.getString(AppPassword.HASH, null), pin);
    }

    public boolean set(String pin) {
        if (pin == null || !pin.matches("[0-9]{4,12}"))
            throw new IllegalArgumentException("Use 4–12 digits");
        if (isPrimaryPassword(pin))
            throw new IllegalArgumentException("Emergency PIN must differ from the app password");
        String salt = AppPassword.randomSalt();
        return update(salt, AppPassword.hash(salt, pin));
    }

    public boolean remove() { return update(null, null); }

    private boolean update(String salt, String hash) {
        synchronized (prefs) {
            String oldSalt = prefs.getString(SALT, null);
            String oldHash = prefs.getString(HASH, null);
            if (prefs.edit().putString(SALT, salt).putString(HASH, hash).commit()) return true;
            // A failed commit has already changed SharedPreferences in memory.
            // Restore the previous verifier so an unsaved PIN cannot become active.
            prefs.edit().putString(SALT, oldSalt).putString(HASH, oldHash).apply();
            return false;
        }
    }

    public boolean tryReset(String password, Runnable reset) {
        if (!isConfigured() || !AppPassword.matches(prefs.getString(SALT, null),
                prefs.getString(HASH, null), password)) return false;
        reset.run();
        return true;
    }
}
