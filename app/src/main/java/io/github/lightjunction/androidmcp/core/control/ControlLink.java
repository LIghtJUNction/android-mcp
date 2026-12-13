package io.github.lightjunction.androidmcp.core.control;

import android.content.AttributionSource;
import android.os.Binder;
import android.os.Build;
import android.os.Bundle;
import android.os.IBinder;
import android.os.Process;
import java.lang.reflect.Method;
import java.util.concurrent.TimeUnit;
import org.json.JSONObject;

/** app_process runs as shell, although its system context reports "android".
 * Use the platform content command's shell attribution and release each handle. */
public final class ControlLink {
    private static final String AUTHORITY = "io.github.lightjunction.androidmcp.core.control";
    private static final String PACKAGE = "com.android.shell";
    private static final class Session { static final Binder TOKEN = new Binder(); }

    public static JSONObject call(String method,String data) throws Exception {
        if (Process.myUid() != 2000) throw new SecurityException("需要 Android shell");
        if (Build.VERSION.SDK_INT < 31) return legacy(method,data);
        return new JSONObject(exchange(method,data).getString("state"));
    }

    /** Publish only local tool names, never arguments or settings. */
    public static void catalog(String group,String digest,org.json.JSONArray names) throws Exception {
        exchange("plugin-catalog",new JSONObject().put("group",group).put("sha256",digest)
                .put("names",names).toString());
    }

    public static android.os.ParcelFileDescriptor openPlugin(String digest) throws Exception {
        Bundle reply = exchange("plugin-file",new JSONObject().put("sha256",digest).toString());
        android.os.ParcelFileDescriptor fd = reply.getParcelable("file");
        if (fd == null) throw new java.io.IOException("Plugin file unavailable");
        return fd;
    }

    static Bundle exchange(String method,String data) throws Exception {
        Object manager = android.app.ActivityManager.class.getMethod("getService").invoke(null);
        Class<?> service = Class.forName("android.app.IActivityManager");
        Method acquire = service.getMethod("getContentProviderExternal",String.class,int.class,IBinder.class,String.class);
        Method release = service.getMethod("removeContentProviderExternalAsUser",String.class,IBinder.class,int.class);
        IBinder handle = new Binder();
        Object holder = acquire.invoke(manager,AUTHORITY,0,handle,"android-mcp");
        if (holder == null) throw new IllegalStateException("未安装控制面板");
        try {
            Object provider = holder.getClass().getField("provider").get(holder);
            Method call = Class.forName("android.content.IContentProvider").getMethod("call",
                    AttributionSource.class,String.class,String.class,String.class,Bundle.class);
            AttributionSource source = new AttributionSource.Builder(Process.myUid()).setPackageName(PACKAGE).build();
            Bundle extra = null;
            if ("location".equals(method)) {
                extra = new Bundle();
                extra.putBinder("session",Session.TOKEN);
            }
            Bundle result = (Bundle)call.invoke(provider,source,AUTHORITY,method,data,extra);
            return result;
        } finally { release.invoke(manager,AUTHORITY,handle,0); }
    }

    private static JSONObject legacy(String method,String data) throws Exception {
        java.lang.Process p = new ProcessBuilder("/system/bin/content","call","--uri","content://"+AUTHORITY,
                "--method",method,"--arg",data).redirectErrorStream(true).start();
        try (var stream = p.getInputStream()) {
            if (!p.waitFor(5,TimeUnit.SECONDS) || p.exitValue()!=0) throw new IllegalStateException();
            String out = new String(stream.readNBytes(4096),java.nio.charset.StandardCharsets.UTF_8).trim();
            String start = "Result: Bundle[{state=";
            if (!out.startsWith(start) || !out.endsWith("}]")) throw new IllegalStateException();
            return new JSONObject(out.substring(start.length(),out.length()-2));
        } finally { if (p.isAlive()) p.destroyForcibly(); }
    }
}
