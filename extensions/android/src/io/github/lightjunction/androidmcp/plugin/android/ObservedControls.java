// SPDX-License-Identifier: MIT
package io.github.lightjunction.androidmcp.plugin.android;

import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.HashSet;
import java.util.UUID;
import org.json.*;

/** Only the slice returned to the caller can authorize an explicit selection.
 * Keep indexes and label fingerprints in memory, never page text. */
final class ObservedControls {
    private final HashSet<Integer> indexes = new HashSet<>();
    private final HashMap<UUID,Integer> labels = new HashMap<>();
    private static UUID fingerprint(String label) {
        return UUID.nameUUIDFromBytes(label.getBytes(StandardCharsets.UTF_8));
    }

    ObservedControls(JSONObject result) throws JSONException {
        JSONArray nodes = result.optJSONArray("nodes");
        if (nodes == null) return;
        for (int i=0; i<nodes.length(); i++) {
            JSONObject node = nodes.getJSONObject(i);
            if (node.optBoolean("disabled") || !node.optBoolean("enabled",true)) continue;
            int index = node.getInt("index");
            indexes.add(index);
            for (String key : new String[]{"text","description"}) {
                String label = node.optString(key,"");
                if (!label.isEmpty()) labels.merge(fingerprint(label),index,(a,b) -> a.equals(b) ? a : -1);
            }
        }
    }

    Integer resolve(String name,JSONObject args) throws JSONException {
        if (!name.matches("click|tap|input")) return null;
        if (args.has("index") && args.has("label")) throw new IllegalArgumentException("请只指定一个目标");
        if (args.has("index")) {
            int index = args.getInt("index");
            if (indexes.contains(index)) return index;
        } else if (args.has("label")) {
            Integer index = labels.get(fingerprint(args.getString("label")));
            if (index != null && index >= 0) return index;
        }
        throw new IllegalStateException("本次 screen 结果中找不到唯一可用的目标控件，请重新读取");
    }
}
