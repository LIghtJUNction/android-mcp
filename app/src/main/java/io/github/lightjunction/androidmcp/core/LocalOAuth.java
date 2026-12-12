package io.github.lightjunction.androidmcp.core;

import java.net.URI;
import java.net.URLDecoder;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.LongSupplier;
import org.json.JSONArray;
import org.json.JSONObject;
import static java.nio.charset.StandardCharsets.*;

/** Single-device OAuth profile for public native clients. No password, refresh or remote approval grant. */
public final class LocalOAuth {
    public interface Consent {
        default Ui appearance() { return Ui.resolve("",java.util.Locale.SIMPLIFIED_CHINESE,true); }
        void request(String id, String resource, String redirect) throws Exception;
        boolean consume(String id) throws Exception;
    }

    record Response(String status, Map<String,String> headers, byte[] body) {}
    private record Grant(String id, String resource, String redirect, String state, String challenge, long until) {}
    private record Token(String path, long until) {}
    private static final String CLIENT = "android-mcp-local";
    private static final String META = "/.well-known/oauth-protected-resource";
    private static final String AS = "/.well-known/oauth-authorization-server";
    private static final String AUTH = "/oauth/authorize";
    private static final String FORM = "/oauth/approve";
    private static final String TOKEN = "/oauth/token";
    private static final String REVOKE = "/oauth/revoke";
    private final Map<String,Grant> pending = new HashMap<>(), codes = new HashMap<>();
    private final Map<String,Token> issued = new HashMap<>();
    private final Set<String> paths;
    private final String issuer;
    private final int port;
    private final Consent consent;
    private final SecureRandom random = new SecureRandom();
    private final LongSupplier clock;

    LocalOAuth(int port, Set<String> paths, Consent consent) {
        this(port,paths,consent,() -> System.nanoTime()/1_000_000L);
    }

    LocalOAuth(int port, Set<String> paths, Consent consent, LongSupplier clock) {
        issuer = "http://127.0.0.1:" + port;
        this.port = port;
        this.paths = new java.util.HashSet<>(paths);
        this.consent = consent;
        this.clock = clock;
    }

    boolean handles(String target) {
        return target.equals(AS) || target.equals(AUTH) || target.startsWith(AUTH+"?") ||
                target.equals(FORM) || target.equals(TOKEN) || target.equals(REVOKE) ||
                (target.startsWith(META+"/") && paths.contains(target.substring(META.length())));
    }

    String challenge(String path) { return "Bearer resource_metadata=\"" + issuer + META + path + "\""; }

    synchronized boolean accepts(String path, String bearer) {
        if (!bearer.startsWith("Bearer ") || !paths.contains(path)) return false;
        Token token = issued.get(bearer.substring(7));
        return token != null && token.until > clock.getAsLong() && token.path.equals(path);
    }

    private static String encode(byte[] value) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(value);
    }

    private String secret() {
        byte[] bytes = new byte[32];
        random.nextBytes(bytes);
        return encode(bytes);
    }

    private static void require(boolean yes) {
        if (!yes) throw new IllegalArgumentException();
    }

    private static Map<String,String> parameters(String source) throws Exception {
        Map<String,String> params = new HashMap<>();
        for (String pair : source.split("&",-1)) {
            int split = pair.indexOf('=');
            require(split > 0 && params.size() < 16);
            String key = URLDecoder.decode(pair.substring(0,split),"UTF-8");
            String value = URLDecoder.decode(pair.substring(split+1),"UTF-8");
            require(key.matches("[a-z_]{1,48}") && value.matches("[ -~]{1,1024}") && params.put(key,value)==null);
        }
        return params;
    }

    private static Response json(String status, JSONObject obj) {
        return new Response(status,Map.of("Content-Type","application/json; charset=utf-8",
                "X-Content-Type-Options","nosniff"),obj.toString().getBytes(UTF_8));
    }

    private static Response error(String code) throws Exception {
        return json("400 Bad Request",new JSONObject().put("error",code));
    }

    private Response page(Grant g, String nonce, boolean retry) {
        // No caller-controlled HTML. Resource is an exact registered path and redirect is canonicalized.
        String group = g.resource.substring(g.resource.lastIndexOf('/')+1);
        Ui ui = consent.appearance();
        String title = ui.t("本机授权","本機授權","Local authorization");
        String colors = String.format(java.util.Locale.ROOT,
                ":root{--paper:#%06x;--ink:#%06x;--accent:#%06x;--muted:#%06x}",
                ui.paper & 0xffffff,ui.ink & 0xffffff,ui.accent & 0xffffff,ui.muted & 0xffffff);
        String html = "<!doctype html><html lang='"+ui.language+"'><meta charset=utf-8><meta name=viewport content='width=device-width,initial-scale=1'>"
                + "<title>Android MCP "+title+"</title><style>"+colors+"body{max-width:28rem;margin:12vh auto;padding:24px;background:var(--paper);"
                + "color:var(--ink);font:16px/1.7 system-ui;overflow-wrap:anywhere}b{color:var(--accent);letter-spacing:.1em}small{color:var(--muted)}button{border:0;"
                + "font:inherit;background:var(--accent);color:var(--paper);padding:12px 20px;border-radius:36px;width:100%}</style>"
                + "<small>Android MCP　/　"+title+"</small><h1>"+group+"　<b>"+g.id.substring(0,6)+"</b></h1>"
                + "<p>"+ui.t("允许客户端使用该应用的全部工具 15 分钟，可能包括读取内容和发送消息。",
                        "允許用戶端使用此應用程式的所有工具 15 分鐘，可能包括讀取內容和傳送訊息。",
                        "Approval gives this client access to all tools for this app for 15 minutes. This may include reading content and sending messages.")
                +"</p><small>"+ui.t("回调地址","回呼位址","Callback URL")+"<br>"+g.redirect+"</small>"
                + "<p>"+(retry ? ui.t("还没有收到手机确认。","尚未收到手機確認。","Waiting for phone confirmation. ") : "")
                + ui.t("打开 Android MCP，点「审核本机授权」，核对编号和地址后再回到这里。若非本人发起，请关闭此页。",
                        "開啟 Android MCP，點「審核本機授權」，核對編號和位址後再回到這裡。若非本人發起，請關閉此頁。",
                        "In Android MCP, tap Review access. Check the code and address before returning here. Close this page if you did not start this request.")+"</p>"
                + "<form method=post action='/oauth/approve'><input type=hidden name=nonce value='"+nonce+"'>"
                + "<button>"+ui.t("已在手机确认，继续","已在手機確認，繼續","Continue after phone approval")+"</button></form></html>";
        return new Response("200 OK",Map.of("Content-Type","text/html; charset=utf-8","X-Frame-Options","DENY",
                "Content-Security-Policy","default-src 'none'; style-src 'unsafe-inline'; base-uri 'none'; frame-ancestors 'none'",
                "Referrer-Policy","no-referrer","X-Content-Type-Options","nosniff"),html.getBytes(UTF_8));
    }

    private Response start(Map<String,String> p, long now) throws Exception {
        require(Set.of("response_type","client_id","redirect_uri","state","code_challenge","code_challenge_method",
                "resource","scope").containsAll(p.keySet()));
        String resource = p.getOrDefault("resource","");
        require(resource.startsWith(issuer+"/mcp/") && paths.contains(resource.substring(issuer.length())));
        String group = resource.substring(resource.lastIndexOf('/')+1);
        require(group.equals(p.getOrDefault("scope",group)) && CLIENT.equals(p.get("client_id"))
                && "code".equals(p.get("response_type")) && "S256".equals(p.get("code_challenge_method")));
        String redirect = p.getOrDefault("redirect_uri","");
        require(redirect.matches("http://127[.]0[.]0[.]1:[1-9][0-9]{3,4}/callback"));
        int callback = URI.create(redirect).getPort();
        require(callback >= 1024 && callback <= 65535 && callback != port);
        String state = p.getOrDefault("state",""), challenge = p.getOrDefault("code_challenge","");
        require(state.matches("[A-Za-z0-9._~-]{16,256}") && challenge.matches("[A-Za-z0-9_-]{43}"));
        if (pending.size() >= 8 || codes.size() >= 32 || issued.size() >= 64) return error("temporarily_unavailable");
        String nonce = secret();
        Grant grant = new Grant(UUID.randomUUID().toString().replace("-",""),resource,redirect,state,challenge,now+180000);
        consent.request(grant.id, resource, redirect);
        pending.put(nonce,grant);
        return page(grant,nonce,false);
    }

    private Response approve(Map<String,String> p) throws Exception {
        require(p.size()==1 && p.containsKey("nonce"));
        String nonce = p.get("nonce");
        Grant g = pending.get(nonce);
        if (g==null) return error("invalid_grant");
        if (!consent.consume(g.id)) return page(g,nonce,true);
        pending.remove(nonce);
        long now = clock.getAsLong();
        if (g.until <= now) return error("invalid_grant");
        String code = secret();
        codes.put(code,new Grant(g.id,g.resource,g.redirect,g.state,g.challenge,now+60000));
        return new Response("303 See Other",Map.of("Location",g.redirect+"?code="+code+"&state="+g.state,
                "Referrer-Policy","no-referrer"),new byte[0]);
    }

    private Response token(Map<String,String> p, long now) throws Exception {
        require(p.keySet().equals(Set.of("client_id","redirect_uri","grant_type","code","code_verifier","resource")));
        require("authorization_code".equals(p.get("grant_type")) && CLIENT.equals(p.get("client_id")));
        Grant g = codes.remove(p.get("code"));
        String verifier = p.get("code_verifier");
        if (g==null || !g.redirect.equals(p.get("redirect_uri")) || !g.resource.equals(p.get("resource"))
                || !verifier.matches("[A-Za-z0-9._~-]{43,128}") || !MessageDigest.isEqual(g.challenge.getBytes(US_ASCII),
                encode(MessageDigest.getInstance("SHA-256").digest(verifier.getBytes(US_ASCII))).getBytes(US_ASCII)))
            return error("invalid_grant");
        if (issued.size()>=64) return error("temporarily_unavailable");
        String token = secret();
        issued.put(token,new Token(g.resource.substring(issuer.length()),now+900000));
        return json("200 OK",new JSONObject().put("access_token",token).put("token_type","Bearer")
                .put("expires_in",900).put("scope",g.resource.substring(g.resource.lastIndexOf('/')+1)));
    }

    synchronized Response handle(String method, String target, Map<String,String> headers, byte[] body) throws Exception {
        long now = clock.getAsLong();
        pending.values().removeIf(g -> g.until <= now);
        codes.values().removeIf(g -> g.until <= now);
        issued.values().removeIf(t -> t.until <= now);
        if (!handles(target)) return null;
        try {
            if (method.equals("GET")) {
                if (target.equals(AS)) return json("200 OK",new JSONObject().put("issuer",issuer)
                        .put("authorization_endpoint",issuer+AUTH).put("token_endpoint",issuer+TOKEN)
                        .put("revocation_endpoint",issuer+REVOKE).put("response_types_supported",new JSONArray().put("code"))
                        .put("grant_types_supported",new JSONArray().put("authorization_code"))
                        .put("token_endpoint_auth_methods_supported",new JSONArray().put("none"))
                        .put("code_challenge_methods_supported",new JSONArray().put("S256")));
                if (target.startsWith(META+"/")) {
                    String path = target.substring(META.length());
                    return json("200 OK",new JSONObject().put("resource",issuer+path)
                            .put("authorization_servers",new JSONArray().put(issuer))
                            .put("scopes_supported",new JSONArray().put(path.substring(path.lastIndexOf('/')+1))));
                }
                if (target.startsWith(AUTH+"?")) return start(parameters(target.substring(AUTH.length()+1)),now);
                return error("invalid_request");
            }
            require(method.equals("POST") && !headers.containsKey("authorization"));
            if (target.equals(FORM)) {
                require(issuer.equals(headers.get("origin")));
                return approve(parameters(new String(body,US_ASCII)));
            }
            require(!headers.containsKey("origin"));
            Map<String,String> p = parameters(new String(body,US_ASCII));
            if (target.equals(TOKEN)) return token(p,now);
            if (target.equals(REVOKE)) {
                require(CLIENT.equals(p.get("client_id")) && p.containsKey("token"));
                issued.remove(p.get("token"));
                return json("200 OK",new JSONObject());
            }
            return error("invalid_request");
        } catch (IllegalArgumentException invalid) { return error("invalid_request"); }
    }
}
