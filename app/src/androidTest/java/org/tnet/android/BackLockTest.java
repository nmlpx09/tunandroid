// SPDX-License-Identifier: GPL-2.0
package org.tnet.android;

import android.app.Activity;
import android.content.Context;
import android.content.ComponentName;
import android.net.VpnService;
import android.content.ContextWrapper;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.os.Looper;
import android.net.Uri;
import android.test.ActivityUnitTestCase;
import android.test.UiThreadTest;
import android.view.ContextThemeWrapper;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.TextView;
import java.util.ArrayList;
import java.util.List;

/** Each activity gets separate preferences; the installed profile is never read or changed. */
@SuppressWarnings("deprecation")
public final class BackLockTest extends ActivityUnitTestCase<MainActivity> {
    public BackLockTest() { super(MainActivity.class); }
    private Intent requestedService;

    private MainActivity createActivity() {
        return createActivity(false);
    }
    private MainActivity createActivity(boolean failedCommit) {
        Context target = getInstrumentation().getTargetContext();
        String prefix = "back-lock-test-" + System.nanoTime() + "-";
        Context isolated = new ContextWrapper(target) {
            @Override public ComponentName startService(Intent intent) {
                requestedService = new Intent(intent);
                return intent.getComponent();
            }
            @Override public ComponentName startForegroundService(Intent intent) {
                requestedService = new Intent(intent);
                return intent.getComponent();
            }
            @Override public SharedPreferences getSharedPreferences(String name, int mode) {
                SharedPreferences prefs = super.getSharedPreferences(prefix + name, mode);
                return failedCommit ? FailedCommitPreferences.wrap(prefs) : prefs;
            }
        };
        setActivityContext(new ContextThemeWrapper(isolated, R.style.AppTheme));
        return startActivity(new Intent(target, MainActivity.class), null, null);
    }
    private List<View> views(View root) {
        List<View> result = new ArrayList<>();
        result.add(root);
        if (root instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) root;
            for (int i = 0; i < group.getChildCount(); i++) result.addAll(views(group.getChildAt(i)));
        }
        return result;
    }
    private void enterPin(MainActivity activity, String value) {
        for (char digit : value.toCharArray()) {
            boolean pressed = false;
            for (View view : views(activity.findViewById(R.id.pin_keyboard))) {
                if (view instanceof Button && ((Button) view).getText().toString().equals(String.valueOf(digit))) {
                    view.performClick();
                    pressed = true;
                    break;
                }
            }
            assertTrue("Digit must be present", pressed);
        }
        activity.findViewById(R.id.pin_submit).performClick();
    }
    private List<EditText> fields(MainActivity activity) {
        List<EditText> result = new ArrayList<>();
        for (View view : views(activity.getWindow().getDecorView()))
            if (view instanceof EditText) result.add((EditText) view);
        return result;
    }
    private void setUpPin(MainActivity activity) {
        enterPin(activity, "0123");
        enterPin(activity, "0123");
        assertEquals(6, fields(activity).size());
    }
    @UiThreadTest
    public void testBackLocksAndRestoresDraftOnlyAfterUnlock() {
        MainActivity activity = createActivity();
        setUpPin(activity);
        List<EditText> fields = fields(activity);
        fields.get(0).setText("192.0.2.123");
        fields.get(5).setText("fixture tunnel key");
        for (View view : views(activity.getWindow().getDecorView()))
            if (view instanceof CheckBox) ((CheckBox) view).setChecked(true);
        boolean vpnActive = TunnelService.active;
        activity.onBackPressed();
        assertNotNull(activity.findViewById(R.id.pin_keyboard));
        assertTrue(fields(activity).isEmpty());
        assertEquals(vpnActive, TunnelService.active);
        activity.onResume();
        assertNotNull(activity.findViewById(R.id.pin_keyboard));
        Bundle state = new Bundle();
        activity.onSaveInstanceState(state);
        assertNotNull(state.getBundle("lockedForm"));
        assertFalse(state.getBundle("lockedForm").getBoolean("showKey"));
        enterPin(activity, "0123");
        assertEquals("192.0.2.123", fields(activity).get(0).getText().toString());
        assertEquals("fixture tunnel key", fields(activity).get(5).getText().toString());
        for (View view : views(activity.getWindow().getDecorView()))
            if (view instanceof CheckBox) assertFalse(((CheckBox) view).isChecked());
        activity.onBackPressed();
        assertNotNull(activity.findViewById(R.id.pin_keyboard));
    }
    @UiThreadTest
    public void testWrongPinAndLateVpnConsentCannotReopenLockedForm() {
        MainActivity activity = createActivity();
        setUpPin(activity);
        activity.onBackPressed();
        enterPin(activity, "9999");
        assertNotNull(activity.findViewById(R.id.pin_keyboard));
        assertEquals(activity.getString(R.string.wrong_pin),
                ((TextView) activity.findViewById(R.id.pin_error)).getText().toString());
        activity.onActivityResult(1, Activity.RESULT_OK, new Intent());
        activity.onResume();
        assertTrue(fields(activity).isEmpty());
        assertNotNull(activity.findViewById(R.id.pin_keyboard));
    }
    @UiThreadTest
    public void testImportResultWaitsForUnlockInsteadOfBeingLost() {
        MainActivity activity = createActivity();
        setUpPin(activity);
        activity.onBackPressed();
        String uri = "content://test.documents/fixture.json";
        activity.onActivityResult(4, Activity.RESULT_OK, new Intent().setData(Uri.parse(uri)));
        Bundle state = new Bundle();
        activity.onSaveInstanceState(state);
        assertEquals(uri, state.getString("importDestination"));
        assertNotNull(activity.findViewById(R.id.pin_keyboard));
        assertTrue(fields(activity).isEmpty());
    }
    @UiThreadTest
    public void testFailedPinSaveDoesNotUnlockApp() {
        MainActivity activity = createActivity(true);
        enterPin(activity, "0123");
        enterPin(activity, "0123");
        assertNotNull("Keep PIN setup visible when saving fails", activity.findViewById(R.id.pin_keyboard));
        assertTrue("Do not expose the main form before a durable PIN is stored", fields(activity).isEmpty());
    }
    private Button connectionButton(MainActivity activity) {
        List<Button> matches = new ArrayList<>();
        for (View view : views(activity.getWindow().getDecorView())) {
            if (!(view instanceof Button)) continue;
            String text = ((Button) view).getText().toString();
            assertFalse("No separate search button", text.startsWith("Find connection"));
            if (text.equals(activity.getString(R.string.connect))
                    || text.equals(activity.getString(R.string.disconnect)) || text.startsWith("Cancel ("))
                matches.add((Button) view);
        }
        assertEquals("Exactly one connection control", 1, matches.size());
        return matches.get(0);
    }
    @UiThreadTest
    public void testConnectButtonStartsBoundedService() {
        boolean active = TunnelService.active, stopping = TunnelService.stopping, searching = TunnelService.searching;
        try {
            TunnelService.active = TunnelService.stopping = TunnelService.searching = false;
            MainActivity activity = createActivity();
            setUpPin(activity);
            List<EditText> f = fields(activity);
            String[] values = {"192.0.2.1", "443", "10.254.0.2", "1.1.1.1", "1200", "fixture tunnel key"};
            for (int i = 0; i < values.length; i++) f.get(i).setText(values[i]);
            activity.getSharedPreferences("profile", Context.MODE_PRIVATE).edit().putBoolean("protocolV2NoticeAccepted", true).commit();
            assertNull("Existing app VPN consent required for this UI integration test", VpnService.prepare(activity));
            assertTrue(connectionButton(activity).performClick());
            assertNotNull("Connect must request the service", requestedService);
            assertEquals(TunnelService.CONNECT, requestedService.getAction());
            assertEquals("443", requestedService.getStringExtra("port"));
        } finally {
            TunnelService.active = active; TunnelService.stopping = stopping; TunnelService.searching = searching;
        }
    }
    @UiThreadTest
    public void testSameButtonCancelsSearchAndDisconnects() throws Exception {
        boolean active = TunnelService.active, stopping = TunnelService.stopping, searching = TunnelService.searching;
        int attempt = TunnelService.attempt;
        try {
            MainActivity activity = createActivity();
            setUpPin(activity);
            java.lang.reflect.Field field = MainActivity.class.getDeclaredField("refresh");
            field.setAccessible(true);
            Runnable refresh = (Runnable) field.get(activity);
            TunnelService.active = TunnelService.searching = true;
            TunnelService.stopping = false;
            TunnelService.attempt = 3;
            refresh.run();
            assertEquals(activity.getString(R.string.cancel_connection, 3, 10), connectionButton(activity).getText().toString());
            assertTrue(connectionButton(activity).performClick());
            assertEquals(TunnelService.DISCONNECT, requestedService.getAction());
            TunnelService.searching = false;
            refresh.run();
            assertEquals(activity.getString(R.string.disconnect), connectionButton(activity).getText().toString());
        } finally {
            TunnelService.active = active; TunnelService.stopping = stopping; TunnelService.searching = searching;
            TunnelService.attempt = attempt;
        }
    }
    @Override protected void tearDown() throws Exception {
        Runnable lock = () -> {
            if (getActivity() != null && !fields(getActivity()).isEmpty()) getActivity().onBackPressed();
        };
        if (Looper.myLooper() == Looper.getMainLooper()) lock.run();
        else getInstrumentation().runOnMainSync(lock);
        super.tearDown();
    }
}
