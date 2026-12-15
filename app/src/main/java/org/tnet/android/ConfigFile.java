// SPDX-License-Identifier: GPL-2.0
package org.tnet.android;

import org.json.JSONException;
import org.json.JSONObject;
import org.json.JSONTokener;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;

/** Versioned, portable tunnel profile. App password and consent are deliberately excluded. */
public final class ConfigFile {
    private static final int MAX_BYTES = 65536;
    private ConfigFile() {}

    public static String encode(TunnelConfig config) throws JSONException {
        String text = new JSONObject().put("format", "tunandroid").put("version", 1)
                .put("server", config.server).put("port", config.port)
                .put("address", config.address).put("dns", config.dns)
                .put("mtu", config.mtu).put("key", config.key).toString(2) + "\n";
        if (text.getBytes(StandardCharsets.UTF_8).length > MAX_BYTES)
            throw new IllegalArgumentException("Configuration exceeds 64 KiB");
        return text;
    }

    public static TunnelConfig decode(InputStream input) throws IOException, JSONException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        byte[] buffer = new byte[4096];
        int count;
        while ((count = input.read(buffer)) != -1) {
            if (bytes.size() + count > MAX_BYTES) throw new IOException("Configuration exceeds 64 KiB");
            bytes.write(buffer, 0, count);
        }
        String text;
        try {
            text = StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes.toByteArray())).toString();
        } catch (CharacterCodingException e) {
            throw new IOException("Configuration must be UTF-8", e);
        }
        JSONTokener tokener = new JSONTokener(text);
        Object parsed = tokener.nextValue();
        if (!(parsed instanceof JSONObject) || tokener.nextClean() != 0)
            throw new JSONException("Expected one JSON object");
        JSONObject json = (JSONObject) parsed;
        if (!"tunandroid".equals(string(json, "format")) || !Integer.valueOf(1).equals(json.get("version")))
            throw new JSONException("Unsupported configuration format or version");
        return new TunnelConfig(string(json, "server"), integer(json, "port"),
                string(json, "address"), string(json, "dns"), integer(json, "mtu"), string(json, "key"));
    }

    private static String string(JSONObject json, String name) throws JSONException {
        Object value = json.get(name);
        if (!(value instanceof String)) throw new JSONException("Expected string: " + name);
        return (String) value;
    }

    private static String integer(JSONObject json, String name) throws JSONException {
        Object value = json.get(name);
        if (!(value instanceof Integer)) throw new JSONException("Expected integer: " + name);
        return value.toString();
    }
}
