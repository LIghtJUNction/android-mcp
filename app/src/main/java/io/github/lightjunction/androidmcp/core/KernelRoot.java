package io.github.lightjunction.androidmcp.core;

import android.content.Context;
import android.content.SharedPreferences;
import android.system.Os;
import android.system.OsConstants;
import android.util.Base64;
import io.github.lightjunction.androidmcp.core.control.ControlLink;
import java.io.DataInputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Arrays;
import java.util.concurrent.*;
import org.json.JSONObject;

/** Root belongs to the local app. Only fixed-size broker frames cross the shell-only provider. */
public final class KernelRoot {
    // KernelSU may stage a verified module until the next boot. Only attempt the
    // staged bridge if the administrator has already loaded the device this boot.
    private static final String COMMAND =
            "test -c /dev/amcp_broker || exit 3; " +
            "for dir in /data/adb/modules/android_mcp_kernel " +
            "/data/adb/modules_update/android_mcp_kernel; do " +
            "test ! -e $dir/disable && test ! -e $dir/remove || exit 4; " +
            "if test -x $dir/amcp-bridge; then exec $dir/amcp-bridge; fi; " +
            "done; exit 5";
    private static final ExecutorService IO = Executors.newSingleThreadExecutor(r -> {
        Thread thread = new Thread(r, "amcp-device");
        thread.setDaemon(true);
        return thread;
    });
    private static volatile Process child;

    private static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences("kernel-v1", Context.MODE_PRIVATE);
    }

    public static boolean enabled(Context c) { return prefs(c).getBoolean("enabled", false); }

    private static volatile String connection = java.util.UUID.randomUUID().toString();
    static String connectionId() { return connection; }
    private static volatile long lastReply;
    static long lastResponse() { return lastReply; }
    private static volatile Boolean hasBundle;

    static boolean bundled(Context c) {
        if (hasBundle == null) {
            try {
                String[] versions = c.getAssets().list("amcp-kernel");
                hasBundle = versions != null && versions.length > 0;
            } catch (IOException failure) { return true; }
        }
        return hasBundle;
    }

    static String device() {
        var u = Os.uname();
        return KernelBundle.directory(u.release, u.machine, Os.sysconf(OsConstants._SC_PAGESIZE))
                .substring(("assets/amcp-kernel/" + KernelBundle.ABI + "/").length()).replaceFirst("/$", "");
    }

    private static void close() {
        Process process = child;
        child = null;
        if (process != null) process.destroyForcibly();
    }

    static synchronized void local(Context c, boolean allow) throws Exception {
        if (!allow) {
            close();
            boolean saved=prefs(c).edit().putBoolean("enabled",false).commit();
            lastReply=0;
            connection=java.util.UUID.randomUUID().toString();
            if (!saved) throw new IOException("保存失败");
            return;
        }
        device();
        try (java.util.zip.ZipFile apk = new java.util.zip.ZipFile(c.getApplicationInfo().sourceDir)) {
            if (bundled(c)) {
                var u = Os.uname();
                String key = KernelBundle.directory(u.release,u.machine,Os.sysconf(OsConstants._SC_PAGESIZE));
                KernelBundle.verify(apk,key);
            }
        }
        byte[] ping = ByteBuffer.allocate(KernelControl.SIZE).order(ByteOrder.nativeOrder())
                .putInt(KernelControl.ABI).array();
        if (!Arrays.equals(ping, transact(ping, 35))) {
            close();
            throw new IOException("内核握手失败");
        }
        lastReply=System.currentTimeMillis();
        if (!prefs(c).edit().putBoolean("enabled",true).commit()) {
            close();
            throw new IOException("保存失败");
        }
    }

    private static byte[] transact(byte[] request, long timeout) throws Exception {
        Future<byte[]> task = IO.submit(() -> {
            if (child == null || !child.isAlive()) {
                child = new ProcessBuilder("su", "-c", COMMAND)
                        .redirectError(ProcessBuilder.Redirect.INHERIT).start();
            }
            Process process = child;
            process.getOutputStream().write(request);
            process.getOutputStream().flush();
            byte[] result = new byte[KernelControl.SIZE];
            new DataInputStream(process.getInputStream()).readFully(result);
            return result;
        });
        try { return task.get(timeout, TimeUnit.SECONDS); }
        catch (Exception failure) {
            task.cancel(true);
            close();
            if (failure instanceof InterruptedException) Thread.currentThread().interrupt();
            throw new IOException("请检查 Root 授权与 Android MCP Kernel 的加载状态", failure);
        }
    }

    static void validate(byte[] frame) {
        if (frame.length != KernelControl.SIZE) throw new IllegalArgumentException("消息长度错误");
        ByteBuffer data = ByteBuffer.wrap(frame).order(ByteOrder.nativeOrder());
        int abi = data.getInt(), op = data.getInt();
        if (abi != KernelControl.ABI || op < 0 || op > 6) throw new IllegalArgumentException("内核协议不匹配");
    }

    public static synchronized JSONObject dispatch(Context c, JSONObject request) {
        try {
            JSONObject reply = new JSONObject().put("enabled",enabled(c));
            if (request.length() == 0) return reply;
            if (!enabled(c) || request.length() != 1 || request.getString("frame").length() != 256)
                throw new IllegalStateException();
            byte[] frame = Base64.decode(request.getString("frame"),Base64.NO_WRAP);
            validate(frame);
            byte[] result = transact(frame, 4);
            validate(result);
            lastReply=System.currentTimeMillis();
            return reply.put("frame",Base64.encodeToString(result,Base64.NO_WRAP));
        } catch (Exception failure) {
            PluginJournal.add(c,PluginJournal.SYSTEM,PluginJournal.Event.REQUEST_FAILED);
            return new JSONObject();
        }
    }

    static boolean selected() throws Exception {
        return ControlLink.call("kernel-frame","{}").getBoolean("enabled");
    }

    static void exchange(byte[] frame) throws Exception {
        validate(frame);
        JSONObject reply = ControlLink.call("kernel-frame", new JSONObject()
                .put("frame",Base64.encodeToString(frame,Base64.NO_WRAP)).toString());
        if (!reply.has("frame")) throw new IllegalStateException("请在手机插件管理中检查内核连接");
        byte[] response = Base64.decode(reply.getString("frame"),Base64.NO_WRAP);
        validate(response);
        System.arraycopy(response,0,frame,0,response.length);
    }

    private KernelRoot() {}
}
