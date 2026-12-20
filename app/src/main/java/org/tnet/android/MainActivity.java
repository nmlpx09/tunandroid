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
import android.util.Base64;
import android.view.Gravity;
import android.view.MenuItem;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.PopupMenu;
import android.widget.ScrollView;
import android.widget.TextView;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.Locale;

public final class MainActivity extends Activity {
    private static final String PASSWORD_SALT = "appPasswordSalt";
    private static final String PASSWORD_HASH = "appPasswordHash";
    private static final int EXPORT_CONFIG = 3, IMPORT_CONFIG = 4;
    private static volatile boolean unlocked;
    private String exportDocument;
    private MenuItem importConfig;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private EditText server, port, address, dns, mtu, key;
    private TextView status, traffic;
    private Button toggle;
    private CheckBox showKey;
    private SharedPreferences prefs;
    private TunnelConfig pending;
    private final Runnable refresh = new Runnable() {
        @Override public void run() {
            status.setText(TunnelService.status);
            traffic.setText(String.format(Locale.US, "Sent %.1f KB    •    Received %.1f KB", TunnelService.sent / 1024.0, TunnelService.received / 1024.0));
            toggle.setText(TunnelService.active ? R.string.disconnect : R.string.connect);
            toggle.setEnabled(!TunnelService.stopping);
            for (EditText field : new EditText[]{server, port, address, dns, mtu, key}) field.setEnabled(!TunnelService.active);
            showKey.setEnabled(!TunnelService.active);
            importConfig.setEnabled(!TunnelService.active && !TunnelService.stopping);
            handler.postDelayed(this, 750);
        }
    };
    @Override public void onCreate(Bundle saved) {
        super.onCreate(saved);
        prefs = getSharedPreferences("profile", MODE_PRIVATE);
        if (saved != null) exportDocument = saved.getString("exportDocument");
        if (unlocked) showMain(saved);
        else if (prefs.contains(PASSWORD_HASH)) showUnlock();
        else showPasswordSetup();
    }
    private void showMain(Bundle saved) {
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
            if (TunnelService.active) {
                startService(new Intent(this, TunnelService.class).setAction(TunnelService.DISCONNECT));
                return;
            }
            try {
                pending = new TunnelConfig(value(server), value(port), value(address), value(dns), value(mtu), value(key));
            } catch (IllegalArgumentException e) {
                new AlertDialog.Builder(this).setTitle("Check settings").setMessage(e.getMessage()).setPositiveButton("OK", null).show();
                return;
            }
            if (!prefs.getBoolean("protocolNoticeAccepted", false)) {
                new AlertDialog.Builder(this).setTitle("About this tunnel")
                        .setMessage("This version requires a compatible tundriver server. Older servers are incompatible. Use HTTPS for sensitive data.")
                        .setPositiveButton("Continue", (dialog, which) -> {
                            prefs.edit().putBoolean("protocolNoticeAccepted", true).apply();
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
    }
    private void showPasswordSetup() {
        ScrollView scroll = authScroll();
        LinearLayout layout = (LinearLayout) scroll.getChildAt(0);
        label(layout, "Set app password", 18, getColor(R.color.accent));
        EditText password = passwordField(layout, "Password");
        EditText repeat = passwordField(layout, "Repeat password");
        Button save = new Button(this);
        save.setText("Save");
        layout.addView(save);
        save.setOnClickListener(v -> {
            String first = value(password);
            if (first.isEmpty()) {
                new AlertDialog.Builder(this).setTitle("Check password").setMessage("Password must not be empty").setPositiveButton("OK", null).show();
                return;
            }
            if (!first.equals(value(repeat))) {
                new AlertDialog.Builder(this).setTitle("Check password").setMessage("Passwords do not match").setPositiveButton("OK", null).show();
                return;
            }
            String salt = randomSalt();
            prefs.edit().putString(PASSWORD_SALT, salt).putString(PASSWORD_HASH, passwordHash(salt, first)).apply();
            unlocked = true;
            showMain(null);
        });
        setContentView(scroll);
    }
    private void showUnlock() {
        ScrollView scroll = authScroll();
        LinearLayout layout = (LinearLayout) scroll.getChildAt(0);
        label(layout, "Enter password", 18, getColor(R.color.accent));
        EditText password = passwordField(layout, "Password");
        Button unlock = new Button(this);
        unlock.setText("Unlock");
        layout.addView(unlock);
        unlock.setOnClickListener(v -> {
            String salt = prefs.getString(PASSWORD_SALT, "");
            String expected = prefs.getString(PASSWORD_HASH, "");
            if (expected.equals(passwordHash(salt, value(password)))) {
                unlocked = true;
                showMain(null);
            } else {
                new AlertDialog.Builder(this).setTitle("Check password").setMessage("Wrong password").setPositiveButton("OK", null).show();
            }
        });
        setContentView(scroll);
    }
    private ScrollView authScroll() {
        ScrollView scroll = new ScrollView(this);
        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        layout.setPadding(dp(24), dp(30), dp(24), dp(30));
        scroll.addView(layout);
        scroll.setOnApplyWindowInsetsListener((view, insets) -> {
            view.setPadding(insets.getSystemWindowInsetLeft(), insets.getSystemWindowInsetTop(),
                    insets.getSystemWindowInsetRight(), insets.getSystemWindowInsetBottom());
            return insets;
        });
        return scroll;
    }
    private EditText passwordField(LinearLayout layout, String title) {
        label(layout, title, 14, getColor(R.color.text_secondary));
        EditText view = new EditText(this);
        view.setSingleLine(true);
        view.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        view.setTransformationMethod(PasswordTransformationMethod.getInstance());
        layout.addView(view, new LinearLayout.LayoutParams(-1, dp(52)));
        return view;
    }
    private void prepareVpn() {
        Intent consent = VpnService.prepare(this);
        if (consent != null) startActivityForResult(consent, 1);
        else startTunnel();
    }
    @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (request == EXPORT_CONFIG) {
            String document = exportDocument;
            exportDocument = null;
            if (result == RESULT_OK && data != null && data.getData() != null && document != null && unlocked) {
                Uri uri = data.getData();
                new Thread(() -> {
                    try (OutputStream output = getContentResolver().openOutputStream(uri, "wt")) {
                        if (output == null) throw new java.io.IOException();
                        output.write(document.getBytes(StandardCharsets.UTF_8));
                        output.flush();
                    } catch (Exception e) {
                        fileMessage("Export failed", "Could not write configuration file.");
                        return;
                    }
                    fileMessage("Configuration exported", "The file contains your tunnel key. Keep it private.");
                }, "config-export").start();
            }
            return;
        }
        if (request == IMPORT_CONFIG) {
            if (result == RESULT_OK && data != null && data.getData() != null && unlocked && server != null) {
                Uri uri = data.getData();
                new Thread(() -> {
                    final TunnelConfig config;
                    try (InputStream input = getContentResolver().openInputStream(uri)) {
                        if (input == null) throw new java.io.IOException();
                        config = ConfigFile.decode(input);
                    } catch (Exception e) {
                        fileMessage("Import failed", "Cannot read a valid TunAndroid configuration (UTF-8 JSON, version 1, up to 64 KiB). Settings were not changed.");
                        return;
                    }
                    runOnUiThread(() -> {
                        if (isFinishing() || isDestroyed()) return;
                        if (TunnelService.active || TunnelService.stopping) {
                            fileMessage("Import configuration", "Disconnect the VPN before importing a configuration.");
                            return;
                        }
                        new AlertDialog.Builder(this).setTitle("Replace configuration?")
                                .setMessage("This will replace all tunnel settings, including the key. The app password stays unchanged.")
                                .setNegativeButton("Cancel", null)
                                .setPositiveButton("Import", (dialog, which) -> {
                                    if (TunnelService.active || TunnelService.stopping) return;
                                    saveProfile(config);
                                    server.setText(config.server);
                                    port.setText(String.valueOf(config.port));
                                    address.setText(config.address);
                                    dns.setText(config.dns);
                                    mtu.setText(String.valueOf(config.mtu));
                                    showKey.setChecked(false);
                                    key.setText(config.key);
                                    pending = null;
                                    fileMessage("Configuration imported", "Settings saved. Tap Connect to start the VPN.");
                                }).show();
                    });
                }, "config-import").start();
            }
            return;
        }
        if (request == 1 && result == RESULT_OK) {
            try {
                pending = new TunnelConfig(value(server), value(port), value(address), value(dns), value(mtu), value(key));
                startTunnel();
            } catch (IllegalArgumentException e) { status.setText(e.getMessage()); }
        }
    }
    private void startTunnel() {
        if (pending == null || TunnelService.active) return;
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
        final String document;
        try {
            document = ConfigFile.encode(new TunnelConfig(value(server), value(port), value(address),
                    value(dns), value(mtu), value(key)));
        } catch (Exception e) {
            fileMessage("Export failed", "Check all tunnel settings before exporting.");
            return;
        }
        new AlertDialog.Builder(this).setTitle("Export configuration?")
                .setMessage("The JSON file will contain your tunnel key in plain text. Save it only to a trusted location.")
                .setNegativeButton("Cancel", null).setPositiveButton("Export", (dialog, which) -> {
                    exportDocument = document;
                    openDocument(new Intent(Intent.ACTION_CREATE_DOCUMENT).setType("application/json")
                            .addCategory(Intent.CATEGORY_OPENABLE).putExtra(Intent.EXTRA_TITLE, "tunandroid-config.json"), EXPORT_CONFIG);
                }).show();
    }
    private void openDocument(Intent intent, int request) {
        try { startActivityForResult(intent, request); }
        catch (ActivityNotFoundException e) {
            exportDocument = null;
            fileMessage("Files unavailable", "No system file picker is available.");
        }
    }
    private void fileMessage(String title, String message) {
        runOnUiThread(() -> {
            if (!isFinishing() && !isDestroyed())
                new AlertDialog.Builder(this).setTitle(title).setMessage(message).setPositiveButton("OK", null).show();
        });
    }
    @Override protected void onSaveInstanceState(Bundle state) {
        super.onSaveInstanceState(state);
        state.putString("exportDocument", exportDocument);
        if (server == null) return;
        EditText[] fields = {server, port, address, dns, mtu, key};
        for (int i = 0; i < fields.length; i++) state.putString("field" + i, value(fields[i]));
        state.putBoolean("showKey", showKey.isChecked());
    }
    @Override protected void onResume() {
        super.onResume();
        if (toggle != null) {
            handler.removeCallbacks(refresh);
            handler.post(refresh);
        }
    }
    @Override protected void onPause() { handler.removeCallbacks(refresh); super.onPause(); }
    private String randomSalt() {
        byte[] salt = new byte[16];
        new SecureRandom().nextBytes(salt);
        return Base64.encodeToString(salt, Base64.NO_WRAP);
    }
    private String passwordHash(String salt, String password) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            digest.update(salt.getBytes(StandardCharsets.UTF_8));
            digest.update((byte) 0);
            return Base64.encodeToString(digest.digest(password.getBytes(StandardCharsets.UTF_8)), Base64.NO_WRAP);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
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
