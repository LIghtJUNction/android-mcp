package io.github.lightjunction.androidmcp.core;

import org.json.*;

public final class Schema {
    public static JSONObject tool(String name,String desc,String fields) throws JSONException {
        JSONObject properties = new JSONObject();
        JSONArray required = new JSONArray();
        for (String spec : fields.split(" ")) {
            if (spec.isEmpty()) continue;
            String[] parts = spec.split(":");
            String key=parts[0];
            if (key.startsWith("!")) { key=key.substring(1); required.put(key); }
            properties.put(key,new JSONObject().put("type",parts.length==1?"string":parts[1]));
        }
        return new JSONObject().put("name",name).put("description",desc)
                .put("inputSchema",new JSONObject().put("type","object").put("properties",properties)
                        .put("required",required).put("additionalProperties",false));
    }

}
