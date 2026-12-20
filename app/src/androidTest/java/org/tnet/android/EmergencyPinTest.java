// SPDX-License-Identifier: GPL-2.0
package org.tnet.android;

import android.content.Context;
import android.content.SharedPreferences;
import android.test.InstrumentationTestCase;
import java.util.concurrent.atomic.AtomicInteger;

/** These tests use separate fixture preferences and a fake reset action. */
@SuppressWarnings("deprecation")
public final class EmergencyPinTest extends InstrumentationTestCase {
    private SharedPreferences prefs;
    private EmergencyPin emergency;

    @Override protected void setUp() throws Exception {
        super.setUp();
        prefs = getInstrumentation().getTargetContext().getSharedPreferences(
                "emergency-pin-test-" + System.nanoTime(), Context.MODE_PRIVATE);
        String salt = AppPassword.randomSalt();
        assertTrue(prefs.edit().putString(AppPassword.SALT, salt)
                .putString(AppPassword.HASH, AppPassword.hash(salt, "0123"))
                .putString("server", "192.0.2.123").putString("key", "fixture tunnel key").commit());
        emergency = new EmergencyPin(prefs);
    }
    public void testDisabledByDefault() {
        AtomicInteger resets = new AtomicInteger();
        assertFalse(emergency.isConfigured());
        assertFalse(emergency.tryReset("0123", resets::incrementAndGet));
        assertFalse(emergency.tryReset("9876", resets::incrementAndGet));
        assertEquals(0, resets.get());
    }
    public void testOnlyEmergencyPinTriggersReset() {
        AtomicInteger resets = new AtomicInteger();
        assertTrue(emergency.set("9876"));
        assertTrue(emergency.isConfigured());
        assertFalse(emergency.tryReset("0123", resets::incrementAndGet));
        assertFalse(emergency.tryReset("9999", resets::incrementAndGet));
        assertFalse(emergency.tryReset("", resets::incrementAndGet));
        assertFalse(emergency.tryReset(null, resets::incrementAndGet));
        assertEquals(0, resets.get());
        assertTrue(emergency.tryReset("9876", resets::incrementAndGet));
        assertEquals(1, resets.get());
    }
    public void testRejectsPrimaryPasswordAndInvalidPins() {
        for (String value : new String[]{"0123", "123", "1234567890123", "abcd", "", " 9876", "٩٨٧٦"}) {
            try {
                emergency.set(value);
                fail("Invalid or conflicting emergency PIN accepted");
            } catch (IllegalArgumentException expected) { }
        }
        assertFalse(emergency.isConfigured());
    }
    public void testChangeAndDisableKeepProfileAndNormalPassword() {
        AtomicInteger resets = new AtomicInteger();
        assertTrue(emergency.set("9876"));
        assertTrue(emergency.set("6543"));
        assertFalse(emergency.tryReset("9876", resets::incrementAndGet));
        assertTrue(emergency.tryReset("6543", resets::incrementAndGet));
        assertTrue(emergency.remove());
        assertFalse(emergency.isConfigured());
        assertFalse(emergency.tryReset("6543", resets::incrementAndGet));
        assertEquals(1, resets.get());
        assertEquals("192.0.2.123", prefs.getString("server", null));
        assertEquals("fixture tunnel key", prefs.getString("key", null));
        assertTrue(emergency.isPrimaryPassword("0123"));
    }
    public void testStoresVerifierAndSurvivesReopening() {
        assertTrue(emergency.set("0987"));
        assertFalse(prefs.getAll().containsValue("0987"));
        AtomicInteger resets = new AtomicInteger();
        assertTrue(new EmergencyPin(prefs).tryReset("0987", resets::incrementAndGet));
        assertEquals(1, resets.get());
    }
    public void testIncompleteVerifierCannotReset() {
        assertTrue(prefs.edit().putString("emergencyPinHash", "incomplete").commit());
        assertFalse(emergency.isConfigured());
        assertFalse(emergency.tryReset("9876", () -> fail("Incomplete verifier triggered reset")));
    }
    private SharedPreferences failedCommitPreferences() {
        return FailedCommitPreferences.wrap(prefs);
    }
    public void testFailedSaveDoesNotActivateNewEmergencyPin() {
        assertTrue(emergency.set("9876"));
        assertFalse(new EmergencyPin(failedCommitPreferences()).set("6543"));
        AtomicInteger resets = new AtomicInteger();
        assertFalse(emergency.tryReset("6543", resets::incrementAndGet));
        assertTrue(emergency.tryReset("9876", resets::incrementAndGet));
        assertEquals(1, resets.get());
    }
    public void testFailedFirstSaveLeavesEmergencyPinDisabled() {
        assertFalse(new EmergencyPin(failedCommitPreferences()).set("6543"));
        assertFalse(emergency.isConfigured());
        assertFalse(emergency.tryReset("6543", () -> fail("Unsaved PIN triggered reset")));
    }
    public void testFailedDisableKeepsEmergencyPinActive() {
        assertTrue(emergency.set("9876"));
        assertFalse(new EmergencyPin(failedCommitPreferences()).remove());
        AtomicInteger resets = new AtomicInteger();
        assertTrue(emergency.tryReset("9876", resets::incrementAndGet));
        assertEquals(1, resets.get());
    }
    @Override protected void tearDown() throws Exception {
        if (prefs != null) prefs.edit().clear().commit();
        super.tearDown();
    }
}
