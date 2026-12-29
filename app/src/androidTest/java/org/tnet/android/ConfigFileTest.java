// SPDX-License-Identifier: GPL-2.0
package org.tnet.android;

import android.test.InstrumentationTestCase;
import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;

@SuppressWarnings("deprecation")
public final class ConfigFileTest extends InstrumentationTestCase {
    private TunnelConfig profile() {
        return new TunnelConfig("192.0.2.1", "69", "10.0.0.2", "1.1.1.1", "1440", " test\"\\\nключ 🔑 ");
    }
    private TunnelConfig read(String text) throws Exception {
        return ConfigFile.decode(new ByteArrayInputStream(text.getBytes(StandardCharsets.UTF_8)));
    }
    private void rejected(String text) throws Exception {
        try {
            read(text);
            fail("Invalid configuration accepted");
        } catch (org.json.JSONException | java.io.IOException | IllegalArgumentException expected) { }
    }
    public void testRoundTrip() throws Exception {
        TunnelConfig before = profile();
        String json = ConfigFile.encode(before);
        TunnelConfig after = read(json);
        assertEquals(before.server, after.server);
        assertEquals(before.port, after.port);
        assertEquals(before.address, after.address);
        assertEquals(before.dns, after.dns);
        assertEquals(before.mtu, after.mtu);
        assertEquals(before.key, after.key);
        assertFalse(json.contains("appPassword"));
        assertFalse(json.contains("appPasswordIsPin"));
        assertFalse(json.contains("emergencyPin"));
        assertFalse(json.contains("obfuscationAccepted"));
        assertFalse(json.contains("protocolNoticeAccepted"));
        assertFalse(json.contains("protocolV2NoticeAccepted"));
    }
    public void testRejectInvalidFiles() throws Exception {
        String json = ConfigFile.encode(profile());
        rejected("");
        rejected("[]");
        rejected(json + " {}");
        org.json.JSONObject object = new org.json.JSONObject(json);
        rejected(object.put("version", 2).toString());
        rejected(object.put("version", "1").toString());
        object.put("version", 1);
        rejected(object.put("format", "other").toString());
        object.put("format", "tunandroid");
        rejected(object.put("port", "69").toString());
        rejected(object.put("port", 0).toString());
        object.put("port", 69);
        rejected(object.put("mtu", 1445).toString());
        object.put("mtu", 1440);
        rejected(object.put("server", "example.com").toString());
        object.put("server", "192.0.2.1");
        rejected(object.put("key", "").toString());
        rejected(object.put("key", org.json.JSONObject.NULL).toString());
        object.remove("key");
        rejected(object.toString());
        rejected(new String(new char[65537]).replace('\0', ' '));
    }
    public void testRejectMalformedUtf8() throws Exception {
        try {
            ConfigFile.decode(new ByteArrayInputStream(new byte[]{(byte) 0xc3, 0x28}));
            fail("Invalid UTF-8 accepted");
        } catch (java.io.IOException expected) { }
    }
    public void testRejectOversizedExport() throws Exception {
        try {
            ConfigFile.encode(new TunnelConfig("192.0.2.1", "69", "10.0.0.2", "1.1.1.1", "1440",
                    new String(new char[65537]).replace('\0', 'k')));
            fail("Oversized export accepted");
        } catch (IllegalArgumentException expected) { }
    }
}
