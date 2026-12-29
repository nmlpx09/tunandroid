// SPDX-License-Identifier: GPL-2.0
package org.tnet.android;

import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.VpnService;
import android.os.SystemClock;
import android.test.InstrumentationTestCase;
import java.util.Arrays;
import java.util.HashSet;

@SuppressWarnings("deprecation")
public final class ConnectionSearchServiceTest extends InstrumentationTestCase {
    private Context context;
    private interface Condition { boolean ready(); }
    private void await(String message, long timeout, Condition condition) throws Exception {
        long end = SystemClock.elapsedRealtime() + timeout;
        while (SystemClock.elapsedRealtime() < end) {
            assertTrue("Attempt limit exceeded", TunnelService.attempt <= ConnectionSearch.MAX_ATTEMPTS);
            if (condition.ready()) return;
            Thread.sleep(100);
        }
        fail(message + "; attempts=" + TunnelService.attempt + ", active=" + TunnelService.active);
    }
    private TunnelConfig unreachable() {
        return new TunnelConfig("192.0.2.1", "443", "10.254.0.2", "1.1.1.1", "1200", "instrumentation-test");
    }
    private void start(TunnelConfig c, String action) {
        context.startForegroundService(new Intent(context, TunnelService.class).setAction(action)
                .putExtra("server", c.server).putExtra("port", "" + c.port)
                .putExtra("address", c.address).putExtra("dns", c.dns)
                .putExtra("mtu", "" + c.mtu).putExtra("key", c.key));
    }
    private void disconnect() throws Exception {
        context.startService(new Intent(context, TunnelService.class).setAction(TunnelService.DISCONNECT));
        await("Disconnect must finish", 7000, () -> !TunnelService.active && !TunnelService.searching && !TunnelService.stopping);
        Thread.sleep(150);
    }
    @Override protected void setUp() throws Exception {
        super.setUp();
        context = getInstrumentation().getTargetContext();
        assertNull("The existing app must already have VPN consent", VpnService.prepare(context));
        disconnect();
    }
    @Override protected void tearDown() throws Exception {
        try { disconnect(); } finally { super.tearDown(); }
    }
    public void testAOrdinaryInternetDoesNotCount() throws Exception {
        ConnectivityManager manager = context.getSystemService(ConnectivityManager.class);
        try (ConnectionCheck check = new ConnectionCheck()) {
            assertFalse("Ordinary Internet cannot prove a VPN connection",
                    check.check(manager, unreachable(), new HashSet<Network>(Arrays.asList(manager.getAllNetworks()))));
        }
    }
    public void testBCancelSearchStopsNewAttempts() throws Exception {
        start(unreachable(), TunnelService.CONNECT);
        await("Search must start", 5000, () -> TunnelService.searching && TunnelService.attempt > 0);
        disconnect();
        int stoppedAt = TunnelService.attempt;
        Thread.sleep(2000);
        assertFalse(TunnelService.active);
        assertFalse(TunnelService.searching);
        assertEquals("Cancellation must not restart the search", stoppedAt, TunnelService.attempt);
    }
    public void testCCancelAfterDuplicateConnect() throws Exception {
        start(unreachable(), TunnelService.CONNECT);
        await("Manual connection must start", 5000, () -> TunnelService.active);
        start(unreachable(), TunnelService.CONNECT);
        context.startService(new Intent(context, TunnelService.class).setAction(TunnelService.DISCONNECT));
        await("Connection must stop", 7000, () -> !TunnelService.active && !TunnelService.searching && !TunnelService.stopping);
        Thread.sleep(2000);
        assertFalse("Duplicate connect must not restart after cancellation", TunnelService.active);
    }
    public void testDAttemptLimitStopsTheService() throws Exception {
        start(unreachable(), TunnelService.CONNECT);
        await("Search must start", 5000, () -> TunnelService.active);
        await("Search must finish at the attempt limit", 11000L * ConnectionSearch.MAX_ATTEMPTS,
                () -> !TunnelService.active && !TunnelService.searching && !TunnelService.stopping);
        assertEquals(ConnectionSearch.MAX_ATTEMPTS, TunnelService.attempt);
        assertTrue(TunnelService.status.startsWith("No connection after " + ConnectionSearch.MAX_ATTEMPTS + " attempts"));
        Thread.sleep(2000);
        assertFalse(TunnelService.active);
        assertEquals(ConnectionSearch.MAX_ATTEMPTS, TunnelService.attempt);
    }
    /** Explicit live test; keeps credentials inside the app process and never prints them. */
    public void testZSavedProfileFindsInternet() throws Exception {
        SharedPreferences p = context.getSharedPreferences("profile", Context.MODE_PRIVATE);
        TunnelConfig c = new TunnelConfig(p.getString("server", ""), p.getString("port", ""),
                p.getString("address", ""), p.getString("dns", ""), p.getString("mtu", ""), p.getString("key", ""));
        start(c, TunnelService.CONNECT);
        await("Search must start", 5000, () -> TunnelService.active);
        await("Bounded search must complete", 15000L * ConnectionSearch.MAX_ATTEMPTS, () -> !TunnelService.searching);
        assertTrue("The live search exhausted its attempts without Internet", TunnelService.active && TunnelService.verified);
        assertTrue(TunnelService.attempt >= 1 && TunnelService.attempt <= ConnectionSearch.MAX_ATTEMPTS);
        int successAt = TunnelService.attempt;
        Thread.sleep(2000);
        assertEquals("Keep the successful attempt", successAt, TunnelService.attempt);
        assertTrue(TunnelService.active);
        android.os.Bundle result = new android.os.Bundle();
        result.putString("stream", "Verified Internet on search attempt " + successAt + "/" + ConnectionSearch.MAX_ATTEMPTS + "\n");
        getInstrumentation().sendStatus(0, result);
    }
}
