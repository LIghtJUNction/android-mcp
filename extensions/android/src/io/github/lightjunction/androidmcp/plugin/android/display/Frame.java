// SPDX-License-Identifier: MIT
package io.github.lightjunction.androidmcp.plugin.android.display;

import io.github.lightjunction.androidmcp.core.control.Takeover;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/** A snapshot of visible controls on one secondary display. */
final class Frame {
    public final int displayId, windowId, width, height;
    public final List<Node> nodes;
    public final String revision;
    final String source;

    public static final class Node {
        public final int index, left, top, right, bottom;
        public final String text, desc;
        public final boolean clickable, editable, focused, selected, disabled;

        public Node(int index, String text, String desc, boolean clickable, boolean editable,
                    boolean focused, int left, int top, int right, int bottom) {
            this(index, text, desc, clickable, editable, focused, left, top, right, bottom, false, false);
        }

        Node(int index, String text, String desc, boolean clickable, boolean editable,
             boolean focused, int left, int top, int right, int bottom, boolean selected, boolean disabled) {
            this.selected = selected;
            this.disabled = disabled;
            this.index = index;
            this.text = text == null ? "" : text;
            this.desc = desc == null ? "" : desc;
            this.clickable = clickable;
            this.editable = editable;
            this.focused = focused;
            this.left = left;
            this.top = top;
            this.right = right;
            this.bottom = bottom;
        }

        private static String preview(String s) {
            if (s.length() <= 512) return s;
            return s.substring(0, Character.isHighSurrogate(s.charAt(511)) ? 511 : 512) + "…";
        }

        JSONObject json() throws JSONException {
            JSONObject result = new JSONObject().put("index", index)
                    .put("text", preview(text)).put("description", preview(desc))
                    .put("clickable", clickable).put("editable", editable).put("focused", focused)
                    .put("bounds", new JSONArray().put(left).put(top).put(right).put(bottom));
            if (selected) result.put("selected", true);
            if (disabled) result.put("disabled", true);
            return result;
        }
    }

    public Frame(int displayId, int windowId, int width, int height, List<Node> nodes) {
        this(displayId, windowId, width, height, nodes, "");
    }

    Frame(int displayId, int windowId, int width, int height, List<Node> nodes, String source) {
        if (displayId <= 0 || windowId < 0 || width < 1 || height < 1)
            throw new IllegalStateException("没有有效的虚拟屏窗口");
        this.displayId = displayId;
        this.windowId = windowId;
        this.width = width;
        this.height = height;
        this.source = source;
        this.nodes = Collections.unmodifiableList(new ArrayList<>(nodes));
        this.revision = revision();
    }

    // Keep old requests from matching a newly started daemon, even if Android reuses IDs.
    private static final byte[] INSTANCE = UUID.randomUUID().toString().getBytes(StandardCharsets.US_ASCII);

    private static void update(MessageDigest hash, int value) {
        hash.update((byte) (value >>> 24));
        hash.update((byte) (value >>> 16));
        hash.update((byte) (value >>> 8));
        hash.update((byte) value);
    }

    private static void update(MessageDigest hash, String value) {
        byte[] bytes = value.getBytes(StandardCharsets.UTF_8);
        update(hash, bytes.length);
        hash.update(bytes);
    }

    private String revision() {
        MessageDigest hash;
        try { hash = MessageDigest.getInstance("SHA-256"); }
        catch (NoSuchAlgorithmException impossible) { throw new AssertionError(impossible); }
        hash.update(INSTANCE);
        // Distinguish reused display IDs and changes to the popup stack.
        update(hash, source);
        update(hash, Long.toString(Takeover.epoch()));
        update(hash, displayId);
        update(hash, windowId);
        update(hash, width);
        update(hash, height);
        Set<Integer> indexes = new HashSet<>();
        for (Node n : nodes) {
            if (n.index < 0 || !indexes.add(n.index)) throw new IllegalStateException("控件索引无效");
            update(hash, n.index);
            update(hash, n.text);
            update(hash, n.desc);
            update(hash, n.left);
            update(hash, n.top);
            update(hash, n.right);
            update(hash, n.bottom);
            hash.update((byte) ((n.clickable ? 1 : 0) | (n.editable ? 2 : 0) | (n.focused ? 4 : 0)
                    | (n.selected ? 8 : 0) | (n.disabled ? 16 : 0)));
        }
        StringBuilder out = new StringBuilder(32);
        byte[] digest = hash.digest();
        for (int i = 0; i < 16; i++)
            out.append(Character.forDigit((digest[i] & 255) >>> 4, 16))
                    .append(Character.forDigit(digest[i] & 15, 16));
        return out.toString();
    }

    JSONObject screen(String query, int offset, int limit) throws JSONException {
        JSONArray result = new JSONArray();
        int matched = 0;
        for (Node n : nodes) {
            if (!n.text.contains(query) && !n.desc.contains(query)) continue;
            if (matched++ >= offset && result.length() < limit) result.put(n.json());
        }
        int end = offset + result.length();
        return new JSONObject().put("displayId", displayId).put("windowId", windowId)
                .put("width", width).put("height", height).put("revision", revision)
                .put("nodes", result).put("total", matched).put("next", end < matched ? end : -1);
    }
}
