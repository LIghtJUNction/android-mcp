package io.github.lightjunction.androidmcp.core;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.json.JSONTokener;

import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.util.Objects;

import static java.nio.charset.StandardCharsets.UTF_8;

/** Shared JSON-RPC dispatch for stdio and the loopback endpoint. */
public final class Rpc {
    public static final String VERSION = "1.7.8";
    public interface Handler {
        JSONArray tools() throws Exception;
        JSONObject call(String name, JSONObject args) throws Exception;
    }

    public static final int BODY_LIMIT = 262144;
    private static final int RESULT_LIMIT = 1024 * 1024;
    public static final String LATEST = "2025-11-25";
    private final Handler handler;

    private final String name;
    private final String version;
    private final java.util.function.BooleanSupplier closed;

    public Rpc(Handler handler, String name, String version, java.util.function.BooleanSupplier closed) {
        this.handler = Objects.requireNonNull(handler);
        this.name = name;
        this.version = version;
        this.closed = closed;
    }

    public static boolean supported(String version) {
        return LATEST.equals(version) || "2025-06-18".equals(version) || "2025-03-26".equals(version);
    }

    // Android's recursive JSONTokener has no configurable nesting limit.
    private static boolean boundedJson(String source) {
        int depth = 0;
        boolean quoted = false;
        for (int i = 0; i < source.length(); i++) {
            char c = source.charAt(i);
            if (c == '\0') return false;
            if (quoted) {
                if (c == '\\') i++;
                else if (c == '"') quoted = false;
                else if (c < 32) return false;
            } else if (c == '"') {
                quoted = true;
            } else if (c == '{' || c == '[') {
                if (++depth > 48) return false;
            } else if (c == '}' || c == ']') {
                if (--depth < 0) return false;
            } else if (c == '\'' || c == '#' || c == '/') {
                // Reject Android-specific single quotes and comments outside strings.
                return false;
            }
        }
        return depth == 0 && !quoted;
    }

    public JSONObject dispatch(ByteBuffer body) throws Exception {
        Object value;
        try {
            String json = UTF_8.newDecoder().decode(body).toString();
            if (!boundedJson(json)) return error(JSONObject.NULL, -32700, "Parse error");
            JSONTokener parser = new JSONTokener(json);
            value = parser.nextValue();
            if (parser.nextClean() != 0) return error(JSONObject.NULL, -32700, "Parse error");
        } catch (JSONException | CharacterCodingException e) {
            return error(JSONObject.NULL, -32700, "Parse error");
        }
        if (!(value instanceof JSONObject)) return error(JSONObject.NULL, -32600, "Invalid request");
        JSONObject req = (JSONObject)value;
        if (!"2.0".equals(req.opt("jsonrpc"))) return error(JSONObject.NULL, -32600, "Invalid request");
        Object id = req.opt("id");
        if (id != null && !(id instanceof String || id instanceof Number))
            return error(JSONObject.NULL, -32600, "Invalid id");
        if (!(req.opt("method") instanceof String)) {
            if (id != null && req.has("result") != req.has("error")) return null;
            return error(JSONObject.NULL, -32600, "Invalid request");
        }
        // Notifications cannot execute tools, even if they carry a tools/call method.
        if (id == null) return null;
        String method = req.getString("method");
        JSONObject params = req.has("params") ? req.optJSONObject("params") : new JSONObject();
        if (params == null) return error(id, -32602, "Invalid params");
        JSONObject result = new JSONObject();
        switch (method) {
            case "initialize":
                String version = params.optString("protocolVersion", "");
                result.put("protocolVersion", supported(version) ? version : LATEST)
                      .put("capabilities", new JSONObject().put("tools", new JSONObject().put("listChanged", false)))
                      .put("serverInfo", new JSONObject().put("name", this.name).put("version", this.version));
                break;
            case "ping":
                break;
            case "tools/list":
                result.put("tools", handler.tools());
                break;
            case "tools/call":
                if (!(params.opt("name") instanceof String)) return error(id, -32602, "Missing tool name");
                String name = params.getString("name");
                JSONObject args = params.has("arguments") ? params.optJSONObject("arguments") : new JSONObject();
                if (args == null) return error(id, -32602, "Invalid tool arguments");
                JSONArray catalog = handler.tools();
                boolean known = false;
                for (int i = 0; i < catalog.length(); i++) {
                    if (name.equals(catalog.getJSONObject(i).opt("name"))) {
                        known = true;
                        break;
                    }
                }
                if (!known) return error(id, -32602, "Unknown tool");
                if (closed.getAsBoolean() || Thread.currentThread().isInterrupted()) return error(id, -32603, "Service stopped");
                result = call(name, args);
                break;
            default:
                return error(id, -32601, "Method not found");
        }
        return envelope(id).put("result", result);
    }

    private JSONObject call(String name, JSONObject args) throws JSONException {
        JSONObject result = new JSONObject();
        String text;
        try {
            JSONObject data = Objects.requireNonNull(handler.call(name, args));
            text = Objects.requireNonNull(data.toString());
            if (text.length() > RESULT_LIMIT) throw new IllegalStateException("结果过大，请缩小范围");
            result.put("structuredContent", data).put("isError", false);
        } catch (NavigationFailure failure) {
            String code = failure.code.name();
            text = "[" + code + "] " + failure.getMessage();
            result.put("isError", true).put("structuredContent", new JSONObject().put("error_code", code));
        } catch (Exception e) {
            String detail = e.getMessage();
            text = (e instanceof IllegalArgumentException || e instanceof IllegalStateException)
                    && detail != null && !detail.isEmpty() ? detail.substring(0, Math.min(256, detail.length()))
                    : "工具执行失败，请检查应用状态和权限";
            result.put("isError", true);
        }
        return result.put("content", new JSONArray().put(new JSONObject().put("type", "text").put("text", text)));
    }

    private static JSONObject envelope(Object id) throws JSONException {
        return new JSONObject().put("jsonrpc", "2.0").put("id", id);
    }

    static JSONObject error(Object id, int code, String message) throws JSONException {
        return envelope(id).put("error", new JSONObject().put("code", code).put("message", message));
    }
}
