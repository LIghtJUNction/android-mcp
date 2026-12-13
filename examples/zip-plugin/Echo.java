package org.example.echo;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/** API v1 example. Echo needs no Android device access. */
public class Echo {
    private String prefix = "";
    private int copies = 1;
    private boolean trim;

    public Echo(String group) {
        if (!"echo".equals(group)) throw new IllegalArgumentException("Unknown group");
    }

    public int apiVersion() { return 1; }

    // The host validates config.json and fills in defaults before registering tools.
    public void configure(JSONObject values) throws JSONException {
        prefix = values.getString("prefix");
        trim = values.getBoolean("trim");
        copies = values.getInt("copies");
        if (copies < 1 || copies > 3) throw new IllegalArgumentException("Invalid copy count");
    }

    public JSONArray tools() throws JSONException {
        JSONObject message = new JSONObject().put("type", "string").put("maxLength", 512);
        JSONObject schema = new JSONObject().put("type", "object")
                .put("properties", new JSONObject().put("message", message))
                .put("required", new JSONArray().put("message"))
                .put("additionalProperties", false);
        return new JSONArray().put(new JSONObject().put("name", "say")
                .put("description", "按手机上的配置回显文字。").put("inputSchema", schema));
    }

    public JSONObject call(String name, JSONObject args) throws JSONException {
        Object raw = args.opt("message");
        if (!"say".equals(name) || args.length() != 1 || !(raw instanceof String)
                || ((String)raw).length() > 512) throw new IllegalArgumentException("Expected a short message");
        String message = (String)raw;
        if (trim) message = message.trim();
        StringBuilder text = new StringBuilder();
        for (int i = 0; i < copies; i++) {
            if (i > 0) text.append('\n');
            text.append(prefix).append(message);
        }
        return new JSONObject().put("text", text.toString());
    }
}
