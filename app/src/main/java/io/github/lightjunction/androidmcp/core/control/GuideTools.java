package io.github.lightjunction.androidmcp.core.control;

import java.util.HashSet;
import java.util.Iterator;
import java.util.Set;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import static io.github.lightjunction.androidmcp.core.Schema.tool;

/** The same contract runs in the shell and the phone process. */
public final class GuideTools {
    private GuideTools() {}
    static final int MAX_ANSWER = 500;
    static final int VISUAL_MS = 10000, QUESTION_MS = 90000;
    private static final Set<String> SHAPES = Set.of("path","rect","ellipse");
    private static final String POSITION = "主屏坐标从左上角 (0,0) 到右下角 (1,1)。显示引导至少间隔 3 秒。";
    private static final String ASK = "仅询问普通信息，勿索取密码、验证码等敏感内容。返回 id 后用 guide_result 查询，答复不授予操作权限。";

    private static JSONObject range(JSONObject field, double lo, double hi) throws JSONException {
        return field.put("minimum",lo).put("maximum",hi);
    }

    private static JSONObject spec(String name, String description, String fields) throws JSONException {
        JSONObject entry = tool(name,description,fields);
        JSONObject p = entry.getJSONObject("inputSchema").getJSONObject("properties");
        for (String key : new String[]{"x","y","toX","toY"})
            if (p.has(key)) range(p.getJSONObject(key),0,1);
        if (p.has("durationMs")) range(p.getJSONObject("durationMs"),1000,30000).put("default",VISUAL_MS);
        if (p.has("timeoutMs")) range(p.getJSONObject("timeoutMs"),10000,180000).put("default",QUESTION_MS);
        if (p.has("color")) p.getJSONObject("color").put("pattern","^#[0-9a-fA-F]{6}$");
        if (p.has("shape")) p.getJSONObject("shape").put("enum",new JSONArray().put("path").put("rect").put("ellipse"))
                .put("default","path");
        if (p.has("scale")) range(p.getJSONObject("scale"),1.5,4).put("default",2);
        if (p.has("radius")) range(p.getJSONObject("radius"),0.04,0.48).put("default",0.15);
        if (p.has("points")) {
            JSONObject axis = range(new JSONObject().put("type","number"),0,1);
            JSONObject point = new JSONObject().put("type","object")
                    .put("properties",new JSONObject().put("x",axis).put("y",axis))
                    .put("additionalProperties",false).put("required",new JSONArray().put("x").put("y"));
            p.getJSONObject("points").put("items",point).put("minItems",2).put("maxItems",128);
        }
        if (p.has("options")) p.getJSONObject("options").put("minItems",2).put("maxItems",8)
                .put("uniqueItems",true).put("items",new JSONObject().put("type","string")
                        .put("minLength",1).put("maxLength",60));
        for (String key : new String[]{"question","message"})
            if (p.has(key)) p.getJSONObject(key).put("minLength",1).put("maxLength",240);
        if (p.has("id")) p.getJSONObject("id").put("pattern","^[0-9a-f]{32}$");
        return entry;
    }

    public static JSONArray catalog() throws JSONException {
        return new JSONArray()
            .put(spec("status","查看主屏引导是否可用、屏幕尺寸和是否正在等待用户。不会唤醒手机。",""))
            .put(spec("draw",POSITION+"按 points 画折线或手绘轨迹。矩形 rect 和椭圆 ellipse 传两个对角点。标记不拦截触摸。",
                    "!points:array shape color durationMs:integer"))
            .put(spec("arrow",POSITION+"从 x,y 画箭头指向 toX,toY。只提示位置，不点击。",
                    "!x:number !y:number !toX:number !toY:number color durationMs:integer"))
            .put(spec("spotlight",POSITION+"聚焦 x,y 周围，调暗其余区域。radius 为主屏短边的比例。",
                    "!x:number !y:number radius:number color durationMs:integer"))
            .put(spec("zoom",POSITION+"临时以 x,y 为中心放大主屏，默认 2 倍。不会覆盖用户已有的放大设置。",
                    "!x:number !y:number scale:number durationMs:integer"))
            .put(spec("clear","移除本次引导的标记、提示和临时放大，保留问题。",""))
            .put(spec("notify","在主屏短暂显示署名 Android MCP 的提示，不等待回复。请勿包含敏感信息。",
                    "!message durationMs:integer"))
            .put(spec("ask","在手机上请用户输入文字。"+ASK,"!question timeoutMs:integer"))
            .put(spec("choose","在手机上提选择题，默认单选，multiple=true 允许多选。"+ASK,
                    "!question !options:array multiple:boolean timeoutMs:integer"))
            .put(spec("result","按 id 查询 pending、answered、cancelled 或 expired。等待时建议间隔至少 3 秒。","!id"))
            .put(spec("cancel","撤回指定 id 的待答问题。不会提交答案。","!id"));
    }

    static boolean question(String name) { return name.equals("ask") || name.equals("choose"); }

    static void validate(String name, JSONObject a) {
        Set<String> keys = switch (name) {
            case "status","clear" -> Set.of();
            case "draw" -> Set.of("points","shape","color","durationMs");
            case "arrow" -> Set.of("x","y","toX","toY","color","durationMs");
            case "spotlight" -> Set.of("x","y","radius","color","durationMs");
            case "zoom" -> Set.of("x","y","scale","durationMs");
            case "notify" -> Set.of("message","durationMs");
            case "ask" -> Set.of("question","timeoutMs");
            case "choose" -> Set.of("question","options","multiple","timeoutMs");
            case "result","cancel" -> Set.of("id");
            default -> throw new IllegalArgumentException("未知引导工具");
        };
        for (Iterator<String> it=a.keys(); it.hasNext(); )
            if (!keys.contains(it.next())) throw new IllegalArgumentException("不支持该引导参数");
        if (keys.contains("id") && (!(a.opt("id") instanceof String id) || !id.matches("[0-9a-f]{32}")))
            throw new IllegalArgumentException("请提供问题返回的 id");
        if (a.has("color") && (!(a.opt("color") instanceof String color) || !color.matches("#[0-9a-fA-F]{6}")))
            throw new IllegalArgumentException("color 应为 #RRGGBB");
        if (a.has("durationMs")) duration(a,"durationMs",1000,30000);
        if (a.has("timeoutMs")) duration(a,"timeoutMs",10000,180000);
        if (a.has("scale")) number(a,"scale",1.5,4);
        if (a.has("radius")) number(a,"radius",0.04,0.48);
        if (keys.contains("x")) {
            double x = number(a,"x",0,1), y = number(a,"y",0,1);
            if (name.equals("arrow")) {
                double tx = number(a,"toX",0,1), ty = number(a,"toY",0,1);
                if (x == tx && y == ty) throw new IllegalArgumentException("箭头两端不能重合");
            }
        }
        if (name.equals("draw")) validatePoints(a);
        if (name.equals("notify")) line(a.opt("message"),240);
        if (question(name)) line(a.opt("question"),240);
        if (name.equals("choose")) {
            if (a.has("multiple") && !(a.opt("multiple") instanceof Boolean))
                throw new IllegalArgumentException("multiple 必须为布尔值");
            JSONArray options = a.optJSONArray("options");
            if (options == null || options.length() < 2 || options.length() > 8)
                throw new IllegalArgumentException("请提供 2 至 8 个选项");
            Set<String> seen = new HashSet<>();
            for (int i=0; i<options.length(); i++)
                if (!seen.add(line(options.opt(i),60))) throw new IllegalArgumentException("选项不能重复");
        }
    }

    private static void validatePoints(JSONObject a) {
        Object shape = a.has("shape") ? a.opt("shape") : "path";
        JSONArray points = a.optJSONArray("points");
        if (!(shape instanceof String s) || !SHAPES.contains(s) || points == null
                || points.length() < 2 || points.length() > (s.equals("path") ? 128 : 2))
            throw new IllegalArgumentException("path 需要 2 至 128 个点，rect 和 ellipse 需要两个对角点");
        double x = 0, y = 0;
        boolean dx = false, dy = false;
        for (int i=0; i<points.length(); i++) {
            JSONObject point = points.optJSONObject(i);
            if (point == null || point.length() != 2) throw new IllegalArgumentException("每个点只需 x 和 y");
            double px = number(point,"x",0,1), py = number(point,"y",0,1);
            if (i == 0) { x=px; y=py; }
            dx |= x != px;
            dy |= y != py;
        }
        if (s.equals("path") ? !dx && !dy : !dx || !dy) throw new IllegalArgumentException("图案大小无效");
    }

    private static String line(Object value, int limit) {
        if (value instanceof String text && !text.isBlank() && text.length() <= limit
                && text.chars().noneMatch(c -> Character.isISOControl(c) || c >= 0x202a && c <= 0x202e
                        || c >= 0x2066 && c <= 0x2069)) return text.trim();
        throw new IllegalArgumentException("请提供 1 至 "+limit+" 字的单行文字");
    }

    private static double number(JSONObject a, String key, double min, double max) {
        if (a.opt(key) instanceof Number n && n.doubleValue() >= min && n.doubleValue() <= max)
            return n.doubleValue();
        throw new IllegalArgumentException(key+" 需要 "+min+" 至 "+max+" 之间的数值");
    }

    private static void duration(JSONObject a, String key, int min, int max) {
        Object value = a.opt(key);
        if (value instanceof Integer || value instanceof Long) { number(a,key,min,max); return; }
        throw new IllegalArgumentException(key+" 必须是整数毫秒数");
    }
}
