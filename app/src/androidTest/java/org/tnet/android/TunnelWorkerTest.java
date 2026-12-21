// SPDX-License-Identifier: GPL-2.0
package org.tnet.android;

import android.test.InstrumentationTestCase;
import android.net.Network;
import android.net.ConnectivityManager;
import java.net.DatagramSocket;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.concurrent.atomic.AtomicReference;

/** Exercises worker failures and network transitions without establishing a VPN. */
@SuppressWarnings("deprecation")
public final class TunnelWorkerTest extends InstrumentationTestCase {
    private Object session(TunnelService service) throws Exception {
        Class<?> type = Class.forName("org.tnet.android.TunnelService$Session");
        Constructor<?> constructor = type.getDeclaredConstructor(TunnelService.class, TunnelConfig.class);
        constructor.setAccessible(true);
        return constructor.newInstance(service, null);
    }
    private Object field(Object target, String name) throws Exception {
        Field field = target.getClass().getDeclaredField(name);
        field.setAccessible(true);
        return field.get(target);
    }
    private void setupFailure(String methodName) throws Exception {
        Object session = session(new TunnelService());
        Method worker = session.getClass().getDeclaredMethod(methodName);
        worker.setAccessible(true);
        worker.invoke(session);
        assertEquals(false, field(session, "running"));
        AtomicReference<?> failure = (AtomicReference<?>) field(session, "failure");
        assertNotNull("Record setup failure instead of leaving the peer worker running", failure.get());
    }
    public void testTxSetupFailureCancelsSession() throws Exception { setupFailure("sendPackets"); }
    public void testRxSetupFailureCancelsSession() throws Exception { setupFailure("receivePackets"); }
    private void setField(Object target, String name, Object value) throws Exception {
        Field member = target.getClass().getDeclaredField(name);
        member.setAccessible(true);
        member.set(target, value);
    }
    private void changeNetwork(Object session, Network network) throws Exception {
        Method change = session.getClass().getDeclaredMethod("changeNetwork", Network.class);
        change.setAccessible(true);
        change.invoke(session, network);
    }
    private Network network(int id) {
        return Network.fromNetworkHandle(((long) id << 32) | 0xcafed00dL);
    }
    public void testNetworkSwitchClosesOldSocketWithoutCancellingVpn() throws Exception {
        Object session = session(new TunnelService());
        Network wifi = network(101), cellular = network(102);
        changeNetwork(session, wifi);
        try (DatagramSocket socket = new DatagramSocket()) {
            setField(session, "socket", socket);
            setField(session, "transporting", true);
            changeNetwork(session, cellular);
            assertTrue(socket.isClosed());
            assertEquals(true, field(session, "running"));
            assertEquals(false, field(session, "transporting"));
            assertEquals(cellular, field(session, "network"));
        }
    }
    public void testDuplicateAndStaleNetworkCallbacksDoNotInterruptTransport() throws Exception {
        Object session = session(new TunnelService());
        Network wifi = network(101), cellular = network(102);
        changeNetwork(session, cellular);
        try (DatagramSocket socket = new DatagramSocket()) {
            setField(session, "socket", socket);
            setField(session, "transporting", true);
            changeNetwork(session, cellular);
            ConnectivityManager.NetworkCallback callback =
                    (ConnectivityManager.NetworkCallback) field(session, "networkCallback");
            callback.onLost(wifi);
            assertFalse(socket.isClosed());
            assertEquals(true, field(session, "transporting"));
            callback.onLost(cellular);
            assertTrue(socket.isClosed());
            assertNull(field(session, "network"));
            assertEquals(true, field(session, "running"));
        }
    }
    public void testCancelledSessionIgnoresLateNetworkArrival() throws Exception {
        Object session = session(new TunnelService());
        Method cancel = session.getClass().getDeclaredMethod("cancel");
        cancel.setAccessible(true);
        cancel.invoke(session);
        changeNetwork(session, network(101));
        assertNull(field(session, "network"));
        assertEquals(false, field(session, "running"));
    }
    public void testDestroyMarksSessionStopping() throws Exception {
        boolean active = TunnelService.active, stopping = TunnelService.stopping;
        String status = TunnelService.status;
        try {
            TunnelService service = new TunnelService();
            Field current = TunnelService.class.getDeclaredField("session");
            current.setAccessible(true);
            current.set(service, session(service));
            TunnelService.active = true;
            TunnelService.stopping = false;
            getInstrumentation().runOnMainSync(service::onDestroy);
            assertTrue(TunnelService.stopping);
        } finally {
            TunnelService.active = active;
            TunnelService.stopping = stopping;
            TunnelService.status = status;
        }
    }
}
