package io.github.lightjunction.androidmcp.core.access;

import android.text.InputType;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import java.util.regex.Pattern;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/** A request-local view of the active window. Only a short-lived ticket and a digest survive a read. */
final class AccessPage {
    private static final int MAX_CHARS = 48 * 1024;
    private static final Pattern PRIVATE_FIELD = Pattern.compile(
            "password|passcode|passwd|verification.?code|verify.?code|sms.?code|captcha|pin.?code|"
            + "bank.?card|card.?number|credit.?card|(?:^|[:/_])(?:otp|cvv|cvc|pin|pwd)(?:$|_)|"
            + "密码|口令|验证码|动态码|银行卡|支付码|身份证", Pattern.CASE_INSENSITIVE);

    static boolean sensitive(int input, String id, String hint) {
        int type = input & (InputType.TYPE_MASK_CLASS | InputType.TYPE_MASK_VARIATION);
        return type == (InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD)
                || type == (InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD)
                || type == (InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD)
                || type == (InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_VARIATION_PASSWORD)
                || PRIVATE_FIELD.matcher(id).find() || PRIVATE_FIELD.matcher(hint).find();
    }

    // A revision cannot authorize two clicks, even if the original screen appears unchanged.
    static final class Ticket {
        private String version;
        private byte[] digest;
        private long until;

        synchronized String issue(byte[] hash, long now) {
            if (now >= until || !Arrays.equals(digest, hash)) {
                version = UUID.randomUUID().toString().replace("-", "");
                digest = hash;
                until = now + 60_000;
            }
            return version;
        }

        synchronized void consume(String revision, byte[] hash, long now) {
            if (version == null || !version.equals(revision) || now >= until || !Arrays.equals(digest, hash))
                throw new IllegalStateException("页面已变化或版本已失效，请重新读取无障碍页面");
            clear();
        }

        synchronized void clear() {
            version = null;
            digest = null;
        }
    }

    record Node(int identity, String text, String description, String id, String type,
                int left, int top, int right, int bottom, boolean clickable, boolean hold,
                boolean editable, boolean scrollable, boolean enabled, boolean focused,
                boolean selected, boolean checked) {

        private static String shorten(String value) {
            if (value.length() <= 512) return value;
            return value.substring(0, Character.isHighSurrogate(value.charAt(511)) ? 511 : 512) + "…";
        }

        JSONObject json(int index) throws JSONException {
            return new JSONObject().put("index", index).put("text", shorten(text))
                    .put("description", shorten(description)).put("id", shorten(id)).put("type", shorten(type))
                    .put("bounds", new JSONArray().put(left).put(top).put(right).put(bottom))
                    .put("clickable", clickable).put("hold", hold).put("editable", editable)
                    .put("scrollable", scrollable).put("enabled", enabled).put("focused", focused)
                    .put("selected", selected).put("checked", checked);
        }
    }

    private final List<Node> nodes = new ArrayList<>();
    private final JSONObject window;
    private int characters;

    AccessPage(String pkg, int windowId, int left, int top, int right, int bottom) throws JSONException {
        window = new JSONObject().put("package", pkg).put("windowId", windowId).put("displayId", 0)
                .put("bounds", new JSONArray().put(left).put(top).put(right).put(bottom));
    }

    void add(Node n) {
        characters += n.text.length() + n.description.length() + n.id.length() + n.type.length();
        if (nodes.size() >= 1600 || characters > 512 * 1024)
            throw new IllegalStateException("页面过大，无法安全确认控件");
        nodes.add(n);
    }

    byte[] fingerprint() throws JSONException {
        try {
            MessageDigest sha = MessageDigest.getInstance("SHA-256");
            sha.update(window.toString().getBytes(StandardCharsets.UTF_8));
            for (int i = 0; i < nodes.size(); i++) {
                Node n = nodes.get(i);
                // Include the full values. Truncation is only for display and transport.
                JSONObject data = n.json(i).put("identity", n.identity).put("text", n.text)
                        .put("description", n.description).put("id", n.id).put("type", n.type);
                sha.update(data.toString().getBytes(StandardCharsets.UTF_8));
            }
            return sha.digest();
        } catch (NoSuchAlgorithmException impossible) { throw new AssertionError(impossible); }
    }

    int index(JSONObject args) throws JSONException {
        if (args.has("index")) {
            int i = args.getInt("index");
            if (i < 0 || i >= nodes.size()) throw new IllegalArgumentException("控件索引超出范围");
            return i;
        }
        String label = args.getString("label");
        int found = -1;
        for (int i = 0; i < nodes.size(); i++) {
            Node n = nodes.get(i);
            if (!label.equals(n.text) && !label.equals(n.description)) continue;
            if (found >= 0) throw new IllegalArgumentException("同名控件不唯一，请指定 index");
            found = i;
        }
        if (found < 0) throw new IllegalArgumentException("找不到匹配控件");
        return found;
    }

    Node node(int index) { return nodes.get(index); }

    JSONObject screen(JSONObject args, String revision) throws JSONException {
        String query = args.optString("query", "");
        int offset = args.optInt("offset", 0), limit = args.optInt("limit", 60);
        int next = -1, chars = 0;
        JSONArray result = new JSONArray();
        for (int i = offset; i < nodes.size(); i++) {
            Node n = nodes.get(i);
            if (!n.text.contains(query) && !n.description.contains(query) && !n.id.contains(query)) continue;
            JSONObject row = n.json(i);
            chars += row.toString().length();
            if (result.length() >= limit || chars > MAX_CHARS) {
                next = i;
                break;
            }
            result.put(row);
        }
        return new JSONObject(window.toString()).put("revision", revision).put("next", next).put("nodes", result);
    }
}
