// SPDX-License-Identifier: GPL-2.0
package org.tnet.android;

import android.test.InstrumentationTestCase;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.concurrent.atomic.AtomicReference;

/** Exercises worker setup failures without opening sockets or a VPN interface. */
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
