// SPDX-License-Identifier: GPL-2.0
package org.tnet.android;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.ActivityNotFoundException;
import android.net.Uri;
import java.io.InputStream;
import java.io.OutputStream;
import android.content.SharedPreferences;
import android.content.res.ColorStateList;
import android.net.VpnService;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.text.method.PasswordTransformationMethod;
import android.view.Gravity;
import android.view.MenuItem;
import android.view.View;
import android.view.inputmethod.InputMethodManager;
import android.window.OnBackInvokedCallback;
import android.window.OnBackInvokedDispatcher;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.PopupMenu;
import android.widget.ScrollView;
import android.widget.TextView;
import java.nio.charset.StandardCharsets;
import java.util.Locale;

public final class MainActivity extends Activity {
    private static final String PASSWORD_SALT = AppPassword.SALT;
    private static final String PASSWORD_HASH = AppPassword.HASH;
    private static final String PASSWORD_PIN = AppPassword.IS_PIN;
    private static final int EXPORT_CONFIG = 3, IMPORT_CONFIG = 4;
    private static volatile boolean unlocked;
    private static volatile boolean resetting;
    private PendingExport export = new PendingExport(null, null);
    private Uri importDestination;
    private long importGeneration;
    private boolean importInProgress;
    private AlertDialog importDialog;
    private PinEntryView lockEntry;
    private Bundle lockedForm;
    private OnBackInvokedCallback lockBackCallback;
    private MenuItem importConfig;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private EditText server, port, address, dns, mtu, key;
    private TextView status, traffic;
    private Button toggle;
    private CheckBox showKey;
    private SharedPreferences prefs;
    private EmergencyPin emergencyPin;
    private TunnelConfig pending;
    private final Runnable refresh = new Runnable() {
        @Override public void run() {
            if (!unlocked || toggle == null) return;
            status.setText(TunnelService.status);
            traffic.setText(String.format(Locale.US, "Sent %.1f KB    •    Received %.1f KB", TunnelService.sent / 1024.0, TunnelService.received / 1024.0));
            if (TunnelService.searching)
                toggle.setText(getString(R.string.cancel_connection, Math.max(1, TunnelService.attempt), ConnectionSearch.MAX_ATTEMPTS));
            else toggle.setText(TunnelService.active ? R.string.disconnect : R.string.connect);
            toggle.setEnabled(!TunnelService.stopping);
            for (EditText field : new EditText[]{server, port, address, dns, mtu, key}) field.setEnabled(!TunnelService.active && !TunnelService.stopping);
            showKey.setEnabled(!TunnelService.active && !TunnelService.stopping);
            importConfig.setEnabled(!TunnelService.active && !TunnelService.stopping);
            handler.postDelayed(this, 750);
        }
    };
    @Override public void onCreate(Bundle saved) {
        super.onCreate(saved);
        prefs = getSharedPreferences("profile", MODE_PRIVATE);
        emergencyPin = new EmergencyPin(prefs);
        if (resetting) {
            showResetProgress();
            return;
        }
        if (saved != null) {
            export = new PendingExport(saved.getString("exportDocument"), saved.getString("exportDestination"));
            String importUri = saved.getString("importDestination");
            if (importUri != null) importDestination = Uri.parse(importUri);
            lockedForm = saved.getBundle("lockedForm");
            if (lockedForm == null && saved.containsKey("field0")) lockedForm = saved;
        }
        if (unlocked) showMain(saved);
        else if (prefs.contains(PASSWORD_HASH)) showUnlock();
        else showPasswordSetup();
    }
    private void showMain(Bundle saved) {
        if (resetting) {
            showResetProgress();
            return;
        }
        hideKeyboard();
        lockEntry = null;
        if (saved == null || !saved.containsKey("field0")) saved = lockedForm;
        lockedForm = null;
        ScrollView scroll = new ScrollView(this);
        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        layout.setPadding(dp(24), dp(30), dp(24), dp(30));
        scroll.addView(layout);
        LinearLayout header = new LinearLayout(this);
        header.setGravity(Gravity.CENTER_VERTICAL);
        layout.addView(header, new LinearLayout.LayoutParams(-1, -2));
        status = label(header, TunnelService.status, 18, getColor(R.color.accent));
        status.setLayoutParams(new LinearLayout.LayoutParams(0, -2, 1));
        ImageButton menuButton = new ImageButton(this, null, android.R.attr.borderlessButtonStyle);
        menuButton.setImageResource(R.drawable.ic_more_vert);
        menuButton.setImageTintList(ColorStateList.valueOf(getColor(R.color.text_primary)));
        menuButton.setContentDescription(getString(R.string.configuration_menu));
        menuButton.setTooltipText(getString(R.string.configuration_menu));
        header.addView(menuButton, new LinearLayout.LayoutParams(dp(48), dp(48)));
        PopupMenu menu = new PopupMenu(this, menuButton, Gravity.END);
        menu.inflate(R.menu.configuration);
        importConfig = menu.getMenu().findItem(R.id.import_configuration);
        menu.setOnMenuItemClickListener(item -> {
            if (!unlocked || resetting) return false;
            if (item.getItemId() == R.id.emergency_pin) {
                showEmergencyPinSettings();
                return true;
            }
            if (item.getItemId() == R.id.export_configuration) {
                exportConfig();
                return true;
            }
            if (item.getItemId() == R.id.import_configuration) {
                if (!TunnelService.active && !TunnelService.stopping)
                    openDocument(new Intent(Intent.ACTION_OPEN_DOCUMENT).setType("*/*")
                            .addCategory(Intent.CATEGORY_OPENABLE), IMPORT_CONFIG);
                return true;
            }
            return false;
        });
        menuButton.setOnClickListener(v -> {
            if (!unlocked || resetting) return;
            importConfig.setEnabled(!TunnelService.active && !TunnelService.stopping);
            menu.show();
        });
        traffic = label(layout, "", 13, getColor(R.color.text_secondary));
        server = field(layout, "Server IPv4 address", "server", "", false);
        port = field(layout, "UDP port", "port", "69", true);
        address = field(layout, "Phone tunnel IPv4 address", "address", "", false);
        dns = field(layout, "DNS IPv4 address", "dns", "", false);
        mtu = field(layout, "MTU", "mtu", String.valueOf(PacketCodec.MAX_MTU), true);
        // Clamp older profiles to the current server's maximum packet size.
        try {
            if (Integer.parseInt(value(mtu)) > PacketCodec.MAX_MTU)
                mtu.setText(String.valueOf(PacketCodec.MAX_MTU));
        } catch (NumberFormatException ignored) {}
        key = field(layout, "Key", "key", "", false);
        key.setTransformationMethod(PasswordTransformationMethod.getInstance());
        showKey = new CheckBox(this);
        showKey.setText("Show key");
        showKey.setTextColor(getColor(R.color.text_secondary));
        showKey.setOnCheckedChangeListener((button, checked) -> {
            key.setTransformationMethod(checked ? null : PasswordTransformationMethod.getInstance());
            key.setSelection(key.length());
        });
        layout.addView(showKey);
        if (saved != null) {
            EditText[] fields = {server, port, address, dns, mtu, key};
            for (int i = 0; i < fields.length; i++) fields[i].setText(saved.getString("field" + i, value(fields[i])));
            showKey.setChecked(saved.getBoolean("showKey", false));
        }
        toggle = new Button(this);
        toggle.setText(R.string.connect);
        layout.addView(toggle);
        toggle.setOnClickListener(v -> {
            if (!unlocked || TunnelService.stopping) return;
            if (TunnelService.active || TunnelService.searching) {
                startService(new Intent(this, TunnelService.class).setAction(TunnelService.DISCONNECT));
                return;
            }
            try {
                pending = new TunnelConfig(value(server), value(port), value(address), value(dns), value(mtu), value(key));
            } catch (IllegalArgumentException e) {
                new AlertDialog.Builder(this).setTitle("Check settings").setMessage(e.getMessage()).setPositiveButton("OK", null).show();
                return;
            }
            if (!prefs.getBoolean("protocolV2NoticeAccepted", false)) {
                new AlertDialog.Builder(this).setTitle("About this tunnel")
                        .setMessage("This version requires a compatible tundriver server. Older servers are incompatible. Use HTTPS for sensitive data.")
                        .setPositiveButton("Continue", (dialog, which) -> {
                            prefs.edit().putBoolean("protocolV2NoticeAccepted", true).apply();
                            prepareVpn();
                        }).setNegativeButton("Cancel", null).show();
            } else prepareVpn();
        });
        setContentView(scroll);
        // Keep content clear of Android 15 system bars when targeting API 35.
        scroll.setOnApplyWindowInsetsListener((view, insets) -> {
            view.setPadding(insets.getSystemWindowInsetLeft(), insets.getSystemWindowInsetTop(),
                    insets.getSystemWindowInsetRight(), insets.getSystemWindowInsetBottom());
            return insets;
        });
        handler.removeCallbacks(refresh);
        handler.post(refresh);
        setBackLockEnabled(true);
        finishPendingExport();
        finishPendingImport();
    }
    private void lockApp() {
        if (server != null) {
            lockedForm = captureForm();
            lockedForm.putBoolean("showKey", false);
            showKey.setChecked(false);
            key.setText("");
        }
        unlocked = false;
        handler.removeCallbacks(refresh);
        pending = null;
        export.clear();
        cancelPendingImport();
        hideKeyboard();
        server = port = address = dns = mtu = key = null;
        status = traffic = null;
        toggle = null;
        showKey = null;
        importConfig = null;
        if (prefs.contains(PASSWORD_HASH)) showUnlock();
        else showPasswordSetup();
    }
    private void setBackLockEnabled(boolean enabled) {
        if (Build.VERSION.SDK_INT < 33) return;
        if (enabled && lockBackCallback == null) {
            lockBackCallback = this::lockApp;
            getOnBackInvokedDispatcher().registerOnBackInvokedCallback(
                    OnBackInvokedDispatcher.PRIORITY_DEFAULT, lockBackCallback);
        } else if (!enabled && lockBackCallback != null) {
            getOnBackInvokedDispatcher().unregisterOnBackInvokedCallback(lockBackCallback);
            lockBackCallback = null;
        }
    }
    @Override public void onBackPressed() {
        if (resetting) return;
        if (unlocked) lockApp();
        else super.onBackPressed();
    }
    private void showPasswordSetup() {
        PinEntryView entry = new PinEntryView(this, 12);
        entry.setPrompt(R.string.set_pin, R.string.set_pin_hint, R.string.continue_pin);
        String[] first = {null};
        entry.setOnSubmitListener(pin -> {
            if (resetting) return;
            if (first[0] == null) {
                if (pin.length() < 4) {
                    entry.showError(R.string.pin_too_short);
                    return;
                }
                first[0] = pin;
                entry.setPrompt(R.string.confirm_pin, R.string.confirm_pin_hint, R.string.save_pin);
            } else if (!first[0].equals(pin)) {
                first[0] = null;
                entry.setPrompt(R.string.set_pin, R.string.set_pin_hint, R.string.continue_pin);
                entry.showError(R.string.pins_do_not_match);
            } else if (!AppPassword.savePin(prefs, pin)) {
                entry.showError(R.string.pin_save_failed);
            } else {
                first[0] = null;
                entry.reset();
                unlocked = true;
                showMain(null);
            }
        });
        showAuthWindow(entry);
    }
    private void showUnlock() {
        PinEntryView entry = new PinEntryView(this, prefs.getBoolean(PASSWORD_PIN, false) ? 12 : 0);
        entry.setPrompt(R.string.enter_pin, importDestination == null ? R.string.enter_pin_hint
                : R.string.unlock_to_finish_import, R.string.unlock);
        entry.setOnSubmitListener(pin -> {
            if (resetting) return;
            if (emergencyPin.tryReset(pin, this::resetApplication)) {
                entry.reset();
                return;
            }
            String salt = prefs.getString(PASSWORD_SALT, "");
            String expected = prefs.getString(PASSWORD_HASH, "");
            if (expected.equals(passwordHash(salt, pin))) {
                entry.reset();
                unlocked = true;
                showMain(null);
            } else entry.showError(R.string.wrong_pin);
        });
        // Existing profiles may use letters or symbols; keep their original login available.
        if (!prefs.getBoolean(PASSWORD_PIN, false))
            entry.setAlternativeAction(R.string.use_text_password, this::showTextUnlock);
        showAuthWindow(entry);
        lockEntry = entry;
    }
    private void showTextUnlock() {
        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        label(layout, "Enter password", 18, getColor(R.color.accent));
        EditText password = passwordField(layout, "Password");
        Button unlock = new Button(this);
        unlock.setText(R.string.unlock);
        layout.addView(unlock);
        unlock.setOnClickListener(v -> {
            if (resetting) return;
            if (emergencyPin.tryReset(value(password), this::resetApplication)) {
                password.setText("");
                return;
            }
            String salt = prefs.getString(PASSWORD_SALT, "");
            String expected = prefs.getString(PASSWORD_HASH, "");
            if (expected.equals(passwordHash(salt, value(password)))) {
                password.setText("");
                unlocked = true;
                showMain(null);
            } else {
                password.setText("");
                password.setError(getString(R.string.wrong_password));
            }
        });
        Button numeric = new Button(this, null, android.R.attr.borderlessButtonStyle);
        numeric.setText(R.string.use_pin_keypad);
        numeric.setTextColor(getColor(R.color.accent));
        layout.addView(numeric);
        numeric.setOnClickListener(v -> {
            password.setText("");
            showUnlock();
        });
        showAuthWindow(layout);
    }
    private void showEmergencyPinSettings() {
        if (!unlocked || resetting) return;
        boolean configured = emergencyPin.isConfigured();
        AlertDialog.Builder dialog = new AlertDialog.Builder(this).setTitle(R.string.emergency_pin)
                .setMessage(R.string.emergency_pin_notice).setNegativeButton(R.string.cancel, null)
                .setPositiveButton(configured ? R.string.change_emergency_pin : R.string.set_emergency_pin,
                        (window, which) -> {
                            if (unlocked && !resetting) showEmergencyPinSetup(captureForm());
                        });
        if (configured) dialog.setNeutralButton(R.string.disable_emergency_pin, (window, which) -> {
            if (!unlocked || resetting) return;
            if (emergencyPin.remove())
                fileMessage(getString(R.string.emergency_pin_disabled), getString(R.string.emergency_pin_disabled_hint));
            else fileMessage(getString(R.string.emergency_pin), getString(R.string.emergency_pin_disable_failed));
        });
        dialog.show();
    }
    private void showEmergencyPinSetup(Bundle draft) {
        PinEntryView entry = new PinEntryView(this, 12);
        entry.setPrompt(R.string.set_emergency_pin, R.string.emergency_pin_hint, R.string.continue_pin);
        String[] first = {null};
        entry.setOnSubmitListener(pin -> {
            if (!unlocked || resetting) return;
            if (first[0] == null) {
                if (pin.length() < 4) {
                    entry.showError(R.string.pin_too_short);
                    return;
                }
                if (emergencyPin.isPrimaryPassword(pin)) {
                    entry.showError(R.string.emergency_pin_same_as_login);
                    return;
                }
                first[0] = pin;
                entry.setPrompt(R.string.confirm_emergency_pin, R.string.confirm_pin_hint, R.string.save_pin);
            } else if (!first[0].equals(pin)) {
                first[0] = null;
                entry.setPrompt(R.string.set_emergency_pin, R.string.emergency_pin_hint, R.string.continue_pin);
                entry.showError(R.string.emergency_pin_mismatch);
            } else if (!emergencyPin.set(pin)) {
                entry.showError(R.string.emergency_pin_save_failed);
            } else {
                first[0] = null;
                entry.reset();
                showMain(draft);
                fileMessage(getString(R.string.emergency_pin_saved), getString(R.string.emergency_pin_saved_hint));
            }
        });
        entry.setAlternativeAction(R.string.cancel, () -> {
            first[0] = null;
            if (unlocked && !resetting) showMain(draft);
        });
        showAuthWindow(entry);
        setBackLockEnabled(true);
    }
    private void resetApplication() {
        if (resetting) return;
        resetting = true;
        unlocked = false;
        handler.removeCallbacks(refresh);
        pending = null;
        export.clear();
        cancelPendingImport();
        lockedForm = null;
        hideKeyboard();
        if (key != null) key.setText("");
        server = port = address = dns = mtu = key = null;
        status = traffic = null;
        toggle = null;
        showKey = null;
        importConfig = null;
        showResetProgress();
        if (AppDataReset.request(this)) finishAndRemoveTask();
        else {
            resetting = false;
            showUnlock();
            fileMessage(getString(R.string.reset_failed), getString(R.string.reset_failed_hint));
        }
    }
    private void showResetProgress() {
        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        label(layout, getString(R.string.resetting_app), 18, getColor(R.color.accent));
        showAuthWindow(layout);
    }
    private void showAuthWindow(LinearLayout content) {
        lockEntry = null;
        setBackLockEnabled(false);
        hideKeyboard();
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        LinearLayout frame = new LinearLayout(this);
        frame.setOrientation(LinearLayout.VERTICAL);
        frame.setGravity(Gravity.CENTER);
        frame.setPadding(dp(24), dp(24), dp(24), dp(24));
        scroll.addView(frame);
        content.setBackgroundResource(R.drawable.pin_window);
        content.setElevation(dp(4));
        content.setPadding(dp(20), dp(20), dp(20), dp(20));
        int width = Math.min(dp(360), getResources().getDisplayMetrics().widthPixels - dp(48));
        frame.addView(content, new LinearLayout.LayoutParams(width, -2));
        scroll.setOnApplyWindowInsetsListener((view, insets) -> {
            view.setPadding(insets.getSystemWindowInsetLeft(), insets.getSystemWindowInsetTop(),
                    insets.getSystemWindowInsetRight(), insets.getSystemWindowInsetBottom());
            return insets;
        });
        setContentView(scroll);
    }
    private void hideKeyboard() {
        View focused = getCurrentFocus();
        InputMethodManager keyboard = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
        if (focused != null && keyboard != null)
            keyboard.hideSoftInputFromWindow(focused.getWindowToken(), 0);
    }
    private EditText passwordField(LinearLayout layout, String title) {
        label(layout, title, 14, getColor(R.color.text_secondary));
        EditText view = new EditText(this);
        view.setSingleLine(true);
        view.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        view.setTransformationMethod(PasswordTransformationMethod.getInstance());
        view.setSaveEnabled(false);
        layout.addView(view, new LinearLayout.LayoutParams(-1, dp(52)));
        return view;
    }
    private void prepareVpn() {
        if (!unlocked || pending == null) return;
        Intent consent = VpnService.prepare(this);
        if (consent != null) startActivityForResult(consent, 1);
        else startTunnel();
    }
    @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (request == EXPORT_CONFIG) {
            if (result != RESULT_OK) {
                export.clear();
                return;
            }
            if (data == null || data.getData() == null) {
                export.clear();
                fileMessage("Export failed", "The file picker did not return a destination. Please try again.");
                return;
            }
            if (!export.selectDestination(data.getData().toString())) {
                fileMessage("Export interrupted", "The configuration to export is no longer available. Please start export again.");
                return;
            }
            if (unlocked) finishPendingExport();
            else fileMessage("Unlock to finish export", "Enter your app PIN or password to finish saving the configuration.");
            return;
        }
        if (request == IMPORT_CONFIG) {
            cancelPendingImport();
            if (result != RESULT_OK) return;
            if (data == null || data.getData() == null) {
                fileMessage("Import failed", "The file picker did not return a file. Please try again.");
                return;
            }
            importDestination = data.getData();
            if (unlocked && server != null) finishPendingImport();
            else if (lockEntry != null) lockEntry.setHint(R.string.unlock_to_finish_import);
            return;
        }
        if (request == 1 && result == RESULT_OK && unlocked && server != null) {
            try {
                pending = new TunnelConfig(value(server), value(port), value(address), value(dns), value(mtu), value(key));
                startTunnel();
            } catch (IllegalArgumentException e) { status.setText(e.getMessage()); }
        }
    }
    private void startTunnel() {
        if (!unlocked || pending == null || TunnelService.active || TunnelService.stopping) return;
        TunnelConfig config = pending;
        saveProfile(config);
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED)
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 2);
        startForegroundService(new Intent(this, TunnelService.class).setAction(TunnelService.CONNECT)
                .putExtra("server", config.server).putExtra("port", "" + config.port)
                .putExtra("address", config.address).putExtra("dns", config.dns)
                .putExtra("mtu", "" + config.mtu).putExtra("key", config.key));
    }
    private void saveProfile(TunnelConfig config) {
        prefs.edit().putString("server", config.server).putString("port", "" + config.port)
                .putString("address", config.address).putString("dns", config.dns)
                .putString("mtu", "" + config.mtu).putString("key", config.key).apply();
    }
    private void exportConfig() {
        if (!unlocked || server == null) return;
        final String document;
        try {
            document = ConfigFile.encode(new TunnelConfig(value(server), value(port), value(address),
                    value(dns), value(mtu), value(key)));
        } catch (IllegalArgumentException e) {
            fileMessage("Check settings", e.getMessage());
            return;
        } catch (org.json.JSONException e) {
            fileMessage("Export failed", "Check all tunnel settings before exporting.");
            return;
        }
        new AlertDialog.Builder(this).setTitle("Export configuration?")
                .setMessage("The JSON file will contain your tunnel key in plain text. Save it only to a trusted location.")
                .setNegativeButton("Cancel", null).setPositiveButton("Export", (dialog, which) -> {
                    if (!unlocked || server == null) return;
                    export.start(document);
                    openDocument(new Intent(Intent.ACTION_CREATE_DOCUMENT).setType("application/json")
                            .addCategory(Intent.CATEGORY_OPENABLE).putExtra(Intent.EXTRA_TITLE, "tunandroid-config.json"), EXPORT_CONFIG);
                }).show();
    }
    private void finishPendingExport() {
        PendingExport.Job job = export.take(unlocked);
        if (job == null) return;
        new Thread(() -> {
            try (OutputStream output = getContentResolver().openOutputStream(Uri.parse(job.destination), "w")) {
                if (output == null) throw new java.io.IOException();
                output.write(job.document.getBytes(StandardCharsets.UTF_8));
                output.flush();
            } catch (Exception e) {
                fileMessage("Export failed", "Could not write the configuration. Choose a writable location and try again.");
                return;
            }
            fileMessage("Configuration exported", "The file contains your tunnel key. Keep it private.");
        }, "config-export").start();
    }
    private boolean isCurrentImport(Uri uri, long generation) {
        return generation == importGeneration && uri.equals(importDestination)
                && unlocked && !resetting && server != null && !isFinishing() && !isDestroyed();
    }
    private void cancelPendingImport() {
        importGeneration++;
        importDestination = null;
        importInProgress = false;
        AlertDialog dialog = importDialog;
        importDialog = null;
        if (dialog != null) dialog.dismiss();
    }
    private void finishPendingImport() {
        if (importDestination == null || importInProgress || !unlocked || resetting || server == null) return;
        Uri uri = importDestination;
        long generation = importGeneration;
        importInProgress = true;
        new Thread(() -> {
            final TunnelConfig config;
            try (InputStream input = getContentResolver().openInputStream(uri)) {
                if (input == null) throw new java.io.IOException();
                config = ConfigFile.decode(input);
            } catch (Exception e) {
                runOnUiThread(() -> {
                    if (!isCurrentImport(uri, generation)) return;
                    cancelPendingImport();
                    fileMessage("Import failed", "Cannot read a valid configuration file (UTF-8 JSON, version 1, up to 64 KiB). Settings were not changed.");
                });
                return;
            }
            runOnUiThread(() -> {
                if (!isCurrentImport(uri, generation)) return;
                if (TunnelService.active || TunnelService.stopping) {
                    cancelPendingImport();
                    fileMessage("Import configuration", "Disconnect the VPN before importing a configuration.");
                    return;
                }
                importDialog = new AlertDialog.Builder(this).setTitle("Replace configuration?")
                        .setMessage("This will replace all tunnel settings, including the key. The app password stays unchanged.")
                        .setNegativeButton("Cancel", null)
                        .setPositiveButton("Import", (dialog, which) -> {
                            if (!isCurrentImport(uri, generation) || TunnelService.active || TunnelService.stopping) return;
                            saveProfile(config);
                            server.setText(config.server);
                            port.setText(String.valueOf(config.port));
                            address.setText(config.address);
                            dns.setText(config.dns);
                            mtu.setText(String.valueOf(config.mtu));
                            showKey.setChecked(false);
                            key.setText(config.key);
                            pending = null;
                            cancelPendingImport();
                            fileMessage("Configuration imported", "Settings saved. Tap Connect to start the VPN.");
                        }).create();
                importDialog.setOnDismissListener(dialog -> {
                    if (generation == importGeneration && uri.equals(importDestination)) cancelPendingImport();
                });
                importDialog.show();
            });
        }, "config-import").start();
    }
    private void openDocument(Intent intent, int request) {
        try { startActivityForResult(intent, request); }
        catch (ActivityNotFoundException e) {
            if (request == EXPORT_CONFIG) export.clear();
            fileMessage("Files unavailable", "No system file picker is available.");
        } catch (SecurityException e) {
            if (request == EXPORT_CONFIG) export.clear();
            fileMessage("Files unavailable", "The system file picker could not be opened.");
        }
    }
    private void fileMessage(String title, String message) {
        runOnUiThread(() -> {
            if (!resetting && !isFinishing() && !isDestroyed())
                new AlertDialog.Builder(this).setTitle(title).setMessage(message).setPositiveButton("OK", null).show();
        });
    }
    @Override protected void onSaveInstanceState(Bundle state) {
        super.onSaveInstanceState(state);
        if (resetting) {
            state.clear();
            return;
        }
        state.putString("exportDocument", export.document());
        state.putString("exportDestination", export.destination());
        state.putString("importDestination", importDestination == null ? null : importDestination.toString());
        if (server != null) state.putAll(captureForm());
        else if (lockedForm != null) state.putBundle("lockedForm", lockedForm);
    }
    private Bundle captureForm() {
        Bundle state = new Bundle();
        EditText[] fields = {server, port, address, dns, mtu, key};
        for (int i = 0; i < fields.length; i++) state.putString("field" + i, value(fields[i]));
        state.putBoolean("showKey", showKey.isChecked());
        return state;
    }
    @Override protected void onResume() {
        super.onResume();
        if (resetting) showResetProgress();
        else if (!unlocked && toggle != null) lockApp();
        else if (toggle != null) {
            handler.removeCallbacks(refresh);
            handler.post(refresh);
        }
    }
    @Override protected void onPause() { handler.removeCallbacks(refresh); super.onPause(); }
    @Override protected void onDestroy() {
        handler.removeCallbacks(refresh);
        cancelPendingImport();
        setBackLockEnabled(false);
        super.onDestroy();
    }
    private String passwordHash(String salt, String password) {
        return AppPassword.hash(salt, password);
    }
    private String value(EditText field) { return field.getText().toString(); }
    private int dp(int size) { return Math.round(size * getResources().getDisplayMetrics().density); }
    private TextView label(LinearLayout layout, String text, int size, int color) {
        TextView view = new TextView(this);
        view.setText(text);
        view.setTextSize(size);
        view.setTextColor(color);
        view.setPadding(0, dp(8), 0, dp(8));
        layout.addView(view);
        return view;
    }
    private EditText field(LinearLayout layout, String title, String key, String fallback, boolean numeric) {
        label(layout, title, 14, getColor(R.color.text_secondary));
        EditText view = new EditText(this);
        view.setSingleLine(true);
        view.setInputType(numeric ? InputType.TYPE_CLASS_NUMBER : InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD);
        view.setText(prefs.getString(key, fallback));
        layout.addView(view, new LinearLayout.LayoutParams(-1, dp(52)));
        return view;
    }
}
