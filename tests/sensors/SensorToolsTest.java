package io.github.lightjunction.androidmcp.sensors;

import io.github.lightjunction.androidmcp.core.Schema;
import java.util.*;
import org.json.*;

public final class SensorToolsTest {
    private static int checks;
    private static void check(boolean ok) {
        if (!ok) throw new AssertionError("sensor check "+(checks+1));
        checks++;
    }

    private static void reject(Runnable call) {
        try { call.run(); throw new AssertionError("accepted invalid sensor request"); }
        catch (IllegalArgumentException expected) { checks++; }
    }

    public static void main(String[] ignored) {
        JSONArray loc = SensorTools.location(Schema::tool);
        JSONArray cam = SensorTools.camera(Schema::tool);
        for (JSONArray group : List.of(loc,cam)) {
            Set<String> names = new HashSet<>();
            for (int i=0;i<group.length();i++) {
                JSONObject tool = group.getJSONObject(i);
                String name=tool.getString("name");
                check(names.add(name));
                JSONObject schema=tool.getJSONObject("inputSchema");
                check(!schema.getBoolean("additionalProperties"));
                reject(() -> SensorTools.validate(group,name,new JSONObject().put("other",true)));
                if (schema.getJSONArray("required").length()>0)
                    reject(() -> SensorTools.validate(group,name,new JSONObject()));
            }
            check(names.size()==5);
            SensorTools.validate(group,"status",new JSONObject());
        }
        JSONObject point = new JSONObject().put("latitude",-90).put("longitude",180).put("durationSec",5);
        SensorTools.validate(loc,"mock",point);
        for (Object bad : List.of(91,-91,"0",true,JSONObject.NULL))
            reject(() -> SensorTools.validate(loc,"mock",new JSONObject(point.toString()).put("latitude",bad)));
        reject(() -> SensorTools.validate(loc,"mock",new JSONObject(point.toString()).put("longitude",-181)));
        reject(() -> SensorTools.validate(loc,"mock",new JSONObject(point.toString()).put("accuracy",0)));
        reject(() -> SensorTools.validate(loc,"get",new JSONObject().put("provider","passive")));
        reject(() -> SensorTools.validate(loc,"set_enabled",new JSONObject().put("enabled","true")));
        for (Object bad : List.of(4,301,1.5,"60",Long.MAX_VALUE))
            reject(() -> SensorTools.validate(loc,"mock",new JSONObject(point.toString()).put("durationSec",bad)));
        JSONObject start=new JSONObject().put("source","bars").put("width",640).put("height",480).put("orientation",270);
        SensorTools.validate(cam,"start",start);
        for (Object bad : List.of(641,0,4096,-1,true,640.1))
            reject(() -> SensorTools.validate(cam,"start",new JSONObject(start.toString()).put("width",bad)));
        reject(() -> SensorTools.validate(cam,"start",new JSONObject(start.toString()).put("orientation",45)));
        reject(() -> SensorTools.validate(cam,"start",new JSONObject(start.toString()).put("fps",31)));
        reject(() -> SensorTools.validate(cam,"start",new JSONObject(start.toString()).put("source","file\npath")));
        reject(() -> SensorTools.validate(cam,"stop",new JSONObject().put("cameraId","")));
        for (String uri : List.of("https://host/a.mp4?x=1","rtsp://host:8554/live","http://127.0.0.1/a"))
            check("stream".equals(CameraSource.classify(uri)));
        check("media".equals(CameraSource.classify("content://media/external/video/media/1")));
        check("file".equals(CameraSource.classify("file:///sdcard/Download/demo.mp4")));
        check("file".equals(CameraSource.classify("/sdcard/Download/视频 1.mp4")));
        for (String uri : List.of("file://host/x.mp4","content://other/data/1","content://media/external/audio/media/1",
                "file:relative","data:image/png,abc","rtmp://a/live","https://user:pass@host/x","https://host:99999",
                "https:///no-host","abc","push/","/sdcard/../x.invalid")) {
            if (uri.startsWith("/")) reject(() -> CameraSource.open(null,new JSONObject().put("source",uri)));
            else reject(() -> CameraSource.classify(uri));
        }
        for (String bad : List.of("a","!!!=","AAAA","data:image/jpeg;base64,AAAA","A".repeat(240004)))
            reject(() -> CameraSource.bytes(bad));
        check(CameraSource.bytes("iVBORw0KGgo=").length==8);
        check(CameraSource.bytes("/9j/AAAAAAAA").length==9);
        System.out.println("SensorToolsTest OK ("+checks+" checks)");
    }
}
