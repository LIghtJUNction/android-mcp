package io.github.lightjunction.androidmcp.core.control;

import android.app.KeyguardManager;
import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.UserManager;
import io.github.lightjunction.androidmcp.core.DeviceState;
import io.github.lightjunction.androidmcp.core.access.AccessService;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import org.json.JSONException;
import org.json.JSONObject;

/** The shell cannot grant system permissions, enable scope management or resume control. */
final class AccessGate {
    private AccessGate() {}

    static JSONObject dispatch(Context context, JSONObject request) throws JSONException {
        try {
            if (Build.VERSION.SDK_INT < 31) throw new IllegalStateException("无障碍控制需要 Android 12 或更高版本");
            String name = request.getString("name");
            JSONObject args = request.getJSONObject("args");
            AccessTools.validate(name,args);
            if ("status".equals(name))
                return new JSONObject().put("connected",AccessService.connected())
                        .put("allowedCount",AccessApps.enabled(context).size())
                        .put("remoteManagement",AccessApps.remote(context));

            String pkg = args.optString("package","");
            String owner = request.getString("owner");
            long epoch = request.getLong("epoch");
            String label = Takeover.accessLabel(name,pkg);
            boolean manage = AccessTools.management(name);
            long version = AccessApps.version(context);
            Runnable check = () -> {
                if (!DeviceState.interactive(context) || context.getSystemService(KeyguardManager.class).isDeviceLocked()
                        || !context.getSystemService(UserManager.class).isUserForeground())
                    throw new IllegalStateException("请先切换到当前用户并解锁手机");
                if (!ControlNotice.available(context,false)) throw new IllegalStateException("请允许操作状态通知");
                if (AccessApps.version(context) != version)
                    throw new IllegalStateException("应用范围已变更，请重新读取");
                if (!manage && !AccessApps.enabled(context).contains(pkg))
                    throw new IllegalStateException("此应用未启用无障碍控制");
                // Keep the store lock only for this final read, never while waiting for the service.
                ControlStore.checkAccess(context,owner,epoch,label);
            };
            if (manage) return AccessApps.manage(context,name,args,check);
            check.run();
            requireThirdParty(context,pkg);
            String grant = owner + "/" + version;
            if (!AccessService.connected()) throw new IllegalStateException("请在手机端开启 Android MCP 无障碍服务");
            boolean reading = "screen".equals(name);
            if (!reading) args.put("revision", unwrap(grant,epoch,pkg,args.getString("revision")));
            JSONObject result = AccessService.execute(name,args,check);
            if (reading) {
                check.run();
                result.put("revision", wrap(grant,epoch,pkg,result.getString("revision")));
            }
            return result;
        } catch (IllegalArgumentException | IllegalStateException e) {
            String reason = e.getMessage();
            return new JSONObject().put("accessError",reason != null && !reason.isBlank() && reason.length() <= 160
                    ? reason : "无障碍操作未完成，请检查应用页面");
        } catch (Exception e) {
            return new JSONObject().put("accessError","无法确认无障碍操作结果，请先核对手机页面");
        }
    }

    static void checkGrant(ControlState state, String owner, long epoch, String label) {
        state.check(epoch);
        if (owner.isEmpty() || !owner.equals(state.owner) || state.until <= 0 || state.operationDisplay != -1
                || !label.equals(state.label) || state.movingUntil != 0)
            throw new IllegalStateException("操作已过期或控制权已变更，请重新读取页面");
    }

    private static void requireThirdParty(Context c, String pkg) {
        try {
            ApplicationInfo app = c.getPackageManager().getApplicationInfo(pkg,0);
            if (AccessApps.eligible(c,app) && pkg.equals(app.packageName)) return;
        } catch (PackageManager.NameNotFoundException ignored) { }
        throw new IllegalStateException("请选择已安装且已授权的第三方应用");
    }

    // Namespace the native window revision by controller and grant. A page that looks
    // identical after a handoff still needs a new read. Never expose the controller ID.
    static String wrap(String owner, long epoch, String pkg, String revision) {
        String namespace = owner + "/" + epoch + "/" + pkg + "/" + revision;
        return revision + "." + UUID.nameUUIDFromBytes(namespace.getBytes(StandardCharsets.UTF_8));
    }

    static String unwrap(String owner, long epoch, String pkg, String token) {
        int separator = token.lastIndexOf('.');
        if (separator > 0) {
            String revision = token.substring(0,separator);
            if (token.equals(wrap(owner,epoch,pkg,revision))) return revision;
        }
        throw new IllegalStateException("页面版本已失效，请重新调用 accessibility_screen");
    }
}
