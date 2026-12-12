package io.github.lightjunction.androidmcp.core.control;

import android.app.AlertDialog;
import android.app.Activity;
import android.app.KeyguardManager;
import android.os.SystemClock;
import android.view.Display;
import android.view.WindowManager;
import android.widget.Toast;
import io.github.lightjunction.androidmcp.core.DeviceState;
import io.github.lightjunction.androidmcp.core.LocalOAuth;
import io.github.lightjunction.androidmcp.core.McpServer;
import io.github.lightjunction.androidmcp.core.Ui;
import org.json.JSONObject;
import org.json.JSONException;
import java.util.LinkedHashMap;
import java.util.Map;

/** Authorization is decided only in the visible APK. The shell may request and consume, never approve. */
public final class PhoneConsent implements LocalOAuth.Consent {
    private volatile Ui appearance = LocalOAuth.Consent.super.appearance();
    @Override public Ui appearance() { return appearance; }

    private boolean exchange(String method,JSONObject data) throws Exception {
        JSONObject response = ControlLink.call(method,data.toString());
        appearance = Ui.resolve(response.optString("appearance",""),java.util.Locale.SIMPLIFIED_CHINESE,true);
        return response.getBoolean("ok");
    }

    @Override public void request(String id, String resource, String redirect) throws Exception {
        JSONObject data = new JSONObject().put("id",id).put("resource",resource).put("redirect",redirect);
        if (!exchange("oauth-request",data))
            throw new IllegalStateException("授权请求过多，请稍后重试");
    }

    @Override public boolean consume(String id) throws Exception {
        return exchange("oauth-consume",new JSONObject().put("id",id));
    }

    private static final Requests requests = new Requests();

    static synchronized JSONObject dispatch(String method, JSONObject data) throws JSONException {
        String id = data.getString("id");
        boolean ok = switch (method) {
            case "oauth-request" -> requests.add(id,data.getString("resource"),data.getString("redirect"),SystemClock.elapsedRealtime());
            case "oauth-consume" -> requests.consume(id,SystemClock.elapsedRealtime());
            default -> false;
        };
        return new JSONObject().put("ok",ok);
    }

    record Pending(String id, String group, String redirect, long until) {
        String reference() { return id.substring(0,6); }
    }

    static final class Requests {
        private final Map<String,Pending> pending = new LinkedHashMap<>();
        private final Map<String,Pending> authorized = new LinkedHashMap<>();

        private void expire(long now) {
            pending.values().removeIf(p -> now >= p.until);
            authorized.values().removeIf(p -> now >= p.until);
        }

        synchronized boolean add(String id, String resource, String redirect, long now) {
            expire(now);
            String prefix = "http://127.0.0.1:" + McpServer.PORT + "/mcp/";
            if (!id.matches("[0-9a-f]{32}") || !resource.startsWith(prefix)
                    || !resource.substring(prefix.length()).matches("ext_[a-z][a-z0-9]{0,31}")
                    || !redirect.matches("http://127[.]0[.]0[.]1:[0-9]{4,5}/callback")
                    || pending.containsKey(id) || authorized.containsKey(id) || pending.size() + authorized.size() >= 8)
                return false;
            pending.put(id,new Pending(id,resource.substring(prefix.length()),redirect,now + 180_000L));
            return true;
        }

        synchronized Pending first(long now) {
            expire(now);
            return pending.isEmpty() ? null : pending.values().iterator().next();
        }

        synchronized boolean decide(Pending expected, boolean approve, long now) {
            expire(now);
            if (expected == null || pending.get(expected.id) != expected) return false;
            pending.remove(expected.id);
            if (approve) authorized.put(expected.id,expected);
            return true;
        }

        synchronized boolean consume(String id, long now) {
            expire(now);
            return authorized.remove(id) != null;
        }
    }

    static Pending first() { return requests.first(SystemClock.elapsedRealtime()); }

    static void review(Activity activity, Pending item) {
        if (item == null || item != first()) return;
        Ui ui = Ui.of(activity);
        AlertDialog dialog = new AlertDialog.Builder(activity,ui.dialogTheme())
                .setTitle(ui.t("本机授权  ·  %s","本機授權  ·  %s","Local authorization  ·  %s",item.reference()))
                .setMessage(ui.t(
                        "客户端可以使用 %s 下的全部工具 15 分钟，包括读取内容和执行操作。\n\n回调地址\n%s\n\n请与浏览器核对编号和地址。只允许你刚刚发起的请求。",
                        "用戶端可以使用 %s 下的所有工具 15 分鐘，包括讀取內容和執行操作。\n\n回呼網址\n%s\n\n請與瀏覽器核對編號和網址。只允許你剛剛發起的請求。",
                        "For 15 minutes, the client can use all %s tools to read content and perform actions.\n\nCallback URL\n%s\n\nMatch the code and URL with your browser. Only approve a request you just started.",
                        item.group,item.redirect))
                .setNegativeButton(ui.t("拒绝","拒絕","Deny"),(d,i) -> requests.decide(item,false,SystemClock.elapsedRealtime()))
                .setPositiveButton(ui.t("允许 15 分钟","允許 15 分鐘","Allow for 15 min"),null).create();
        dialog.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        dialog.show();
        var yes = dialog.getButton(AlertDialog.BUTTON_POSITIVE);
        yes.setTextColor(ui.accent);
        dialog.getButton(AlertDialog.BUTTON_NEGATIVE).setTextColor(ui.ink);
        yes.setFilterTouchesWhenObscured(true);
        yes.setOnClickListener(v -> {
            if (!v.hasWindowFocus() || v.getDisplay() == null || v.getDisplay().getDisplayId() != Display.DEFAULT_DISPLAY
                    || activity.isInPictureInPictureMode() || !DeviceState.interactive(activity)
                    || activity.getSystemService(KeyguardManager.class).isDeviceLocked()) return;
            boolean ok = requests.decide(item,true,SystemClock.elapsedRealtime());
            dialog.dismiss();
            Toast.makeText(activity,ok
                    ? ui.t("请回到浏览器完成授权","請回到瀏覽器完成授權","Return to your browser to finish authorization")
                    : ui.t("请求已过期","請求已過期","This request expired"),Toast.LENGTH_SHORT).show();
        });
    }
}
