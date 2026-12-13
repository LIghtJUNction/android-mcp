package io.github.lightjunction.androidmcp.core;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.*;
import org.json.*;

/** Private preferences are validated against the schema pinned by the archive digest. */
final class PluginConfig {
    static final int LIMIT = 8192;
    private static final Set<String> FIELDS = Set.of("key", "label", "type", "default", "min", "max");

    private static void require(boolean ok) {
        if (!ok) throw new IllegalArgumentException("Invalid plugin configuration");
    }

    // The schema is flat. Reject nested input before calling the platform's recursive parser.
    static JSONArray parse(byte[] bytes) throws Exception {
        require(bytes.length <= LIMIT);
        String text = StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString();
        int depth = 0;
        boolean quoted = false;
        for (int i = 0; i < text.length(); i++) {
            char ch = text.charAt(i);
            if (quoted && ch == '\\') { i++; continue; }
            if (ch == '"') quoted = !quoted;
            if (!quoted) {
                if (ch == '[' || ch == '{') require(++depth <= 2);
                if (ch == ']' || ch == '}') require(--depth >= 0);
                require(ch != '\'' && ch != '/' && ch != '#');
            }
        }
        require(!quoted && depth == 0);
        JSONTokener input = new JSONTokener(text);
        JSONArray fields = new JSONArray(input);
        require(input.nextClean() == 0 && fields.length() > 0);
        return validate(fields);
    }

    static JSONArray schema(JSONObject item) throws JSONException {
        return item.has("configSchema") ? validate(item.getJSONArray("configSchema")) : new JSONArray();
    }

    private static JSONArray validate(JSONArray fields) throws JSONException {
        require(fields.length() <= 8);
        Set<String> names = new HashSet<>();
        for (int i = 0; i < fields.length(); i++) {
            JSONObject field = fields.getJSONObject(i);
            for (Iterator<String> keys = field.keys(); keys.hasNext();) require(FIELDS.contains(keys.next()));
            require(field.get("key") instanceof String key && key.matches("[A-Za-z][A-Za-z0-9_]{0,31}") && names.add(key));
            require(field.get("label") instanceof String label && !label.trim().isEmpty()
                    && label.length() <= 64 && !label.matches("(?s).*\\p{Cntrl}.*"));
            require("integer".equals(field.get("type")) || (!field.has("min") && !field.has("max")));
            check(field, field.get("default"));
        }
        return fields;
    }

    private static int number(Object value) {
        require(value instanceof Integer || value instanceof Long);
        long n = ((Number)value).longValue();
        require(n >= Integer.MIN_VALUE && n <= Integer.MAX_VALUE);
        return (int)n;
    }

    private static void check(JSONObject field, Object value) throws JSONException {
        switch (field.getString("type")) {
            case "boolean" -> require(value instanceof Boolean);
            case "string" -> require(value instanceof String s && s.length() <= 256 && s.indexOf(0) < 0);
            case "integer" -> {
                int n = number(value);
                if (field.has("min")) require(n >= number(field.get("min")));
                if (field.has("max")) require(n <= number(field.get("max")));
            }
            default -> throw new IllegalArgumentException("Unsupported setting type");
        }
    }

    private static JSONObject checkedValues(JSONObject item, JSONObject raw, boolean defaults) throws JSONException {
        JSONObject values = new JSONObject();
        JSONArray fields = schema(item);
        int used = 0;
        for (int i = 0; i < fields.length(); i++) {
            JSONObject field = fields.getJSONObject(i);
            String key = field.getString("key");
            if (raw.has(key)) {
                Object value = raw.get(key);
                check(field, value);
                values.put(key, value);
                used++;
            } else if (defaults) values.put(key, field.get("default"));
        }
        require(used == raw.length());
        return values;
    }

    static JSONObject values(JSONObject item) throws JSONException {
        JSONObject raw = item.has("settings") ? item.getJSONObject("settings") : new JSONObject();
        return checkedValues(item, raw.has("values") ? raw.getJSONObject("values") : new JSONObject(), true);
    }

    static Set<String> disabled(JSONObject settings) throws JSONException {
        JSONArray names = settings.has("disabledTools") ? settings.getJSONArray("disabledTools") : new JSONArray();
        require(names.length() <= 256);
        Set<String> result = new LinkedHashSet<>();
        // Keep names removed in a newer version disabled in case a later version restores them.
        for (int i = 0; i < names.length(); i++) {
            require(names.get(i) instanceof String name && name.matches("[a-z][a-z0-9_]{0,63}") && result.add(name));
        }
        return result;
    }

    static JSONObject settings(JSONObject item, JSONObject raw) throws JSONException {
        for (Iterator<String> keys = raw.keys(); keys.hasNext();) {
            String key = keys.next();
            require("disabledTools".equals(key) || "values".equals(key));
        }
        JSONObject values = checkedValues(item, raw.has("values") ? raw.getJSONObject("values") : new JSONObject(), false);
        return new JSONObject().put("disabledTools", new JSONArray(disabled(raw))).put("values", values);
    }

    // Do not send phone-entered values or plugin-provided defaults to remote management clients.
    static JSONObject publicView(JSONObject item) throws JSONException {
        JSONObject result = new JSONObject();
        for (String key : List.of("group","package","targetPackage","format","versionCode","versionName",
                "installedVersionCode","installedVersionName","apiVersion","sha256","dexSha256",
                "enabled","active","error","settingsRevision"))
            if (item.has(key)) result.put(key, item.get(key));
        JSONObject settings = item.optJSONObject("settings");
        JSONArray disabled = settings == null ? null : settings.optJSONArray("disabledTools");
        if (disabled != null)
            result.put("settings", new JSONObject().put("disabledTools", disabled));
        return result;
    }
}
