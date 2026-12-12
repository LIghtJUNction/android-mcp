package io.github.lightjunction.androidmcp.core.control;

import java.nio.charset.StandardCharsets;
import java.util.*;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/** A snapshot of selectable apps. Check marks never confer permission on their own. */
final class AccessScope {
    private AccessScope() {}

    static void mark(Set<String> marked, Collection<String> visible, boolean invert) {
        for (String pkg : visible)
            if (!invert || !marked.remove(pkg)) marked.add(pkg);
    }

    static Set<String> change(Set<String> current, Set<String> eligible, Set<String> targets, String action) {
        if (!eligible.containsAll(targets))
            throw new IllegalArgumentException("包含不可选应用，请刷新列表。此次未修改任何应用");
        Set<String> next = new HashSet<>(current);
        next.retainAll(eligible);
        switch (action) {
            case "enable" -> next.addAll(targets);
            case "disable" -> next.removeAll(targets);
            case "invert" -> mark(next,targets,true);
            default -> throw new IllegalArgumentException("未知范围操作");
        }
        return next;
    }

    static String revision(Set<String> eligible, Set<String> current, long version) {
        String snapshot = version + "/" + new TreeSet<>(eligible) + "/" + new TreeSet<>(current);
        return UUID.nameUUIDFromBytes(snapshot.getBytes(StandardCharsets.UTF_8)).toString().replace("-","");
    }

    static Set<String> targets(JSONObject args, Set<String> eligible) throws JSONException {
        if (args.optBoolean("all")) return eligible;
        if (args.has("package")) return Set.of(args.getString("package"));
        JSONArray packages = args.getJSONArray("packages");
        Set<String> out = new HashSet<>();
        for (int i=0;i<packages.length();i++) out.add(packages.getString(i));
        return out;
    }

    static boolean matches(String pkg, String label, String needle) {
        return pkg.toLowerCase(Locale.ROOT).contains(needle) || label.toLowerCase(Locale.ROOT).contains(needle);
    }

    static JSONObject page(Map<String,String> names, Set<String> current, JSONObject args) throws JSONException {
        String needle = args.optString("query","").trim().toLowerCase(Locale.ROOT);
        int start = args.optInt("offset",0), limit = args.optInt("limit",50);
        int matched = 0;
        JSONArray items = new JSONArray();
        for (var entry : names.entrySet()) {
            String pkg = entry.getKey();
            if (!matches(pkg,entry.getValue(),needle)) continue;
            if (matched++ < start || items.length() >= limit) continue;
            items.put(new JSONObject().put("package",pkg).put("label",entry.getValue())
                    .put("enabled",current.contains(pkg)));
        }
        return new JSONObject().put("apps",items).put("matched",matched)
                .put("next",start+items.length() < matched ? start+items.length() : -1);
    }
}
