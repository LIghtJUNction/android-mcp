package io.github.lightjunction.androidmcp.sensors;

import java.util.Iterator;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/** Share the wire contract and its runtime bounds across the two shell entry points. */
public final class SensorTools {
    private SensorTools() {}

    public interface Tool {
        JSONObject make(String name, String description, String fields) throws JSONException;
    }

    private static JSONObject spec(Tool factory, String name, String description, String fields) throws JSONException {
        JSONObject tool = factory.make(name,description,fields);
        JSONObject props = tool.getJSONObject("inputSchema").getJSONObject("properties");
        for (Iterator<String> keys = props.keys(); keys.hasNext();) {
            String key = keys.next();
            JSONObject p = props.getJSONObject(key);
            switch (key) {
                case "latitude" -> range(p,-90,90);
                case "longitude" -> range(p,-180,180);
                case "accuracy" -> range(p,1,10000).put("default",5);
                case "durationSec" -> range(p,5,300).put("default",60);
                case "provider" -> p.put("enum",new JSONArray().put("gps").put("network").put("fused"));
                case "facing" -> p.put("enum",new JSONArray().put("external").put("front").put("back"))
                        .put("default","external");
                case "orientation" -> p.put("enum",new JSONArray().put(0).put(90).put(180).put(270)).put("default",0);
                case "width" -> range(p,160,1920).put("multipleOf",2).put("default",1280);
                case "height" -> range(p,120,1920).put("multipleOf",2).put("default",720);
                case "fps" -> range(p,1,30).put("default",30);
                case "source" -> p.put("minLength",1).put("maxLength",2048);
                case "loop" -> p.put("default",true);
                case "cameraId" -> p.put("minLength",1).put("maxLength",128);
                case "data" -> p.put("minLength",4).put("maxLength",240000);
            }
        }
        return tool;
    }

    private static JSONObject range(JSONObject p, int lo, int hi) throws JSONException {
        return p.put("minimum",lo).put("maximum",hi);
    }

    public static JSONArray location(Tool factory) throws JSONException {
        return new JSONArray()
            .put(spec(factory,"status","查看定位总开关、可用来源和本服务的 GPS 模拟状态，结果不含坐标。",""))
            .put(spec(factory,"get","读取手机定位。默认优先融合定位，模拟期间优先 GPS。先查最近 10 秒的缓存，否则最多等 5 秒。只在用户要求获取位置时调用。","provider"))
            .put(spec(factory,"set_enabled","按用户要求切换系统定位总开关。关闭会影响手机上所有应用。","!enabled:boolean"))
            .put(spec(factory,"mock","临时模拟系统 GPS 位置。需手机端选定 Android MCP 为模拟位置信息应用。保留模拟标记，accuracy 单位米。",
                    "!latitude:number !longitude:number accuracy:number durationSec:integer"))
            .put(spec(factory,"stop","移除本服务的 GPS 模拟，恢复系统定位来源。",""));
    }

    private static final String INPUT = "source 传共享存储中的图片或视频路径、MediaStore URI、HTTP(S)/RTSP 视频、bars 色条或 push 外部送帧。";
    public static JSONArray camera(Tool factory) throws JSONException {
        return new JSONArray()
            .put(spec(factory,"status","查询系统虚拟摄像头服务、本会话的镜头 ID、输入类型和出帧状态。",""))
            .put(spec(factory,"start","注册独立虚拟镜头，应用需选择返回的 cameraId。"+INPUT+"宽高取偶数，默认 1280×720，时长默认 60 秒。","!source loop:boolean facing orientation:integer width:integer height:integer fps:integer durationSec:integer"))
            .put(spec(factory,"set_source","保持镜头 ID 与到期时间，切换视频源。"+INPUT,"!cameraId !source loop:boolean"))
            .put(spec(factory,"frame","向 push 镜头提交一帧 JPEG 或 PNG，data 为不含前缀的 Base64，最多 240000 个字符。","!cameraId !data"))
            .put(spec(factory,"stop","注销本会话的虚拟镜头并释放输入源。","!cameraId"));
    }

    public static void validate(JSONArray catalog, String name, JSONObject args) throws JSONException {
        JSONObject schema = null;
        for (int i=0; i<catalog.length(); i++) {
            JSONObject tool = catalog.getJSONObject(i);
            if (name.equals(tool.getString("name"))) schema = tool.getJSONObject("inputSchema");
        }
        if (schema == null) throw new IllegalArgumentException("未知传感器操作");
        JSONObject props = schema.getJSONObject("properties");
        JSONArray required = schema.getJSONArray("required");
        for (int i=0; i<required.length(); i++)
            if (!args.has(required.getString(i))) throw new IllegalArgumentException("缺少 " + required.getString(i));
        for (Iterator<String> keys=args.keys(); keys.hasNext();) {
            String key = keys.next();
            JSONObject p = props.optJSONObject(key);
            if (p == null) throw new IllegalArgumentException("存在未声明的传感器参数");
            Object value = args.opt(key);
            boolean valid = switch (p.getString("type")) {
                case "string" -> value instanceof String s && !s.isBlank() && s.length() >= p.optInt("minLength",1)
                        && s.length() <= p.optInt("maxLength",128) && s.chars().noneMatch(Character::isISOControl);
                case "boolean" -> value instanceof Boolean;
                case "integer" -> (value instanceof Integer || value instanceof Long)
                        && bounded(p,((Number)value).doubleValue());
                case "number" -> value instanceof Number n && bounded(p,n.doubleValue());
                default -> false;
            };
            if (!valid || p.has("enum") && !member(p.getJSONArray("enum"),value))
                throw new IllegalArgumentException("请检查 " + key + " 的类型和取值范围");
        }
    }

    private static boolean bounded(JSONObject p, double n) {
        return Double.isFinite(n) && n >= p.optDouble("minimum",-Double.MAX_VALUE)
                && n <= p.optDouble("maximum",Double.MAX_VALUE)
                && (!p.has("multipleOf") || n % p.optInt("multipleOf") == 0);
    }

    private static boolean member(JSONArray list, Object value) throws JSONException {
        for (int i=0;i<list.length();i++) if (list.get(i).toString().equals(value.toString())) return true;
        return false;
    }
}
