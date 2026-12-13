package io.github.lightjunction.androidmcp.sensors;

import android.companion.virtualcamera.*;
import android.content.Context;
import android.graphics.PixelFormat;
import android.os.Binder;
import android.os.Build;
import android.os.IBinder;
import android.os.SystemClock;
import java.util.concurrent.*;
import java.util.function.LongSupplier;
import org.json.*;

/** The service publishes an additional camera on the default Android device (device id 0). */
public final class VirtualCamera implements AutoCloseable {
    private final Context shell;
    private final LongSupplier grant;
    private final ScheduledExecutorService timer = Executors.newSingleThreadScheduledExecutor(
            r -> new Thread(r,"android-mcp-camera-lease"));
    private ScheduledFuture<?> watch;
    private IVirtualCameraService service;
    private Binder token;
    private CameraPipe pipe;
    private String id;
    private long until,epoch,lastFrame;
    private int fps,width,height,orientation;
    private String facing;
    private boolean registered;

    public VirtualCamera(Context shell,LongSupplier grant) {
        this.shell = shell;
        this.grant = grant;
    }

    private static IVirtualCameraService service() {
        if (Build.VERSION.SDK_INT < 35) return null;
        try {
            var get = Class.forName("android.os.ServiceManager").getMethod("checkService",String.class);
            IBinder binder = (IBinder)get.invoke(null,"virtual_camera");
            if (binder == null) {
                // Some phones declare a lazy HAL. Only use its non-mutating help command to wake it.
                Process p = new ProcessBuilder("/system/bin/cmd","-w","virtual_camera","help")
                        .redirectErrorStream(true).start();
                try { p.waitFor(3,TimeUnit.SECONDS); }
                finally { if (p.isAlive()) p.destroyForcibly(); }
                binder = (IBinder)get.invoke(null,"virtual_camera");
            }
            if (binder != null && IVirtualCameraService.DESCRIPTOR.equals(binder.getInterfaceDescriptor()))
                return IVirtualCameraService.Stub.asInterface(binder);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        } catch (Exception | LinkageError absent) { /* optional OEM service */ }
        return null;
    }

    public synchronized JSONObject call(String name,JSONObject args) throws JSONException {
        if (pipe != null && !"stop".equals(name)) expire();
        if ("status".equals(name)) {
            if (pipe != null) return active();
            return idle().put("available",service()!=null);
        }
        if ("start".equals(name)) return start(args);
        if (pipe == null || !args.getString("cameraId").equals(id))
            throw new IllegalStateException("镜头已关闭或 ID 不匹配，请查看 virtual_camera_status");
        if ("stop".equals(name)) {
            stop();
            return idle();
        }
        CameraSource next;
        if ("frame".equals(name)) {
            if (!"push".equals(pipe.type())) throw new IllegalStateException("仅 push 输入接受帧");
            long now = SystemClock.elapsedRealtime();
            if (now-lastFrame < 1000/fps) throw new IllegalStateException("超过镜头帧率，请降低送帧频率");
            lastFrame = now;
            next = CameraSource.frame(args.getString("data"));
        } else if ("set_source".equals(name)) next = CameraSource.open(shell,args);
        else throw new IllegalArgumentException("未知镜头操作");
        if (SystemClock.elapsedRealtime()>=until || ("set_source".equals(name) && grant.getAsLong()!=epoch)) {
            stop();
            throw new IllegalStateException("镜头会话已结束");
        }
        pipe.replace(next);
        return active();
    }

    private JSONObject start(JSONObject args) throws JSONException {
        if (pipe != null) throw new IllegalStateException("镜头已存在，请用 virtual_camera_set_source 切换输入");
        epoch = grant.getAsLong();
        CameraSource source = CameraSource.open(shell,args);
        IVirtualCameraService hal = service();
        if (hal == null) throw new IllegalStateException("系统虚拟摄像头服务不可用，需要支持 virtual_camera 的 Android 15 或以上设备");
        SupportedStreamConfiguration stream = new SupportedStreamConfiguration();
        stream.width = width = args.optInt("width",1280);
        stream.height = height = args.optInt("height",720);
        stream.maxFps = fps = args.optInt("fps",30);
        stream.pixelFormat = PixelFormat.RGBA_8888;
        VirtualCameraConfiguration config = new VirtualCameraConfiguration();
        config.supportedStreamConfigs = new SupportedStreamConfiguration[]{stream};
        config.sensorOrientation = orientation = args.optInt("orientation",0);
        facing = args.optString("facing","external");
        config.lensFacing = switch (facing) {
            case "front" -> 0;
            case "back" -> 1;
            default -> 2;
        };
        if (grant.getAsLong()!=epoch) throw new IllegalStateException("手机控制权已变更");
        service = hal;
        token = new Binder();
        pipe = new CameraPipe(shell,source,fps);
        config.virtualCameraCallback = pipe;
        boolean success = false;
        try {
            if (!service.registerCamera(token,config,0))
                throw new IllegalStateException("虚拟镜头注册失败，请检查系统支持和分辨率");
            registered = true;
            id = service.getCameraId(token);
            if (id == null || id.isBlank()) throw new IllegalStateException("系统未返回镜头 ID");
            if (grant.getAsLong()!=epoch) throw new IllegalStateException("手机控制权已变更");
            lastFrame = -1000;
            until = SystemClock.elapsedRealtime()+args.optInt("durationSec",60)*1000L;
            watch = timer.scheduleWithFixedDelay(this::expire,500,500,TimeUnit.MILLISECONDS);
            JSONObject result = active();
            success = true;
            return result;
        } catch (SecurityException denied) {
            throw new IllegalStateException("系统拒绝创建虚拟摄像头，请检查 Android shell 的虚拟设备权限");
        } catch (android.os.RemoteException | LinkageError incompatible) {
            throw new IllegalStateException("虚拟摄像头服务已断开或接口不兼容");
        } finally { if (!success) stop(); }
    }

    private JSONObject idle() throws JSONException {
        return new JSONObject().put("active",false).put("state","stopped");
    }

    private JSONObject active() throws JSONException {
        return pipe.describe(new JSONObject().put("active",true).put("available",true).put("cameraId",id)
                .put("width",width).put("height",height).put("orientation",orientation).put("facing",facing)
                .put("fps",fps).put("remainingMs",Math.max(0,until-SystemClock.elapsedRealtime())));
    }

    private synchronized void expire() {
        if (pipe==null) return;
        try {
            if (SystemClock.elapsedRealtime()<until && service.asBinder().isBinderAlive()
                    && grant.getAsLong()==epoch) return;
        } catch (RuntimeException lost) { /* fail closed on a missing phone grant */ }
        stop();
    }

    private void stop() {
        if (watch!=null) { watch.cancel(false); watch=null; }
        if (pipe==null) return;
        try { if (registered) service.unregisterCamera(token); }
        catch (android.os.RemoteException | RuntimeException failure) {
            if (service.asBinder().isBinderAlive()) throw new IllegalStateException("系统未确认镜头注销，请重启服务并检查镜头列表");
        } finally {
            registered = false;
            pipe.close();
            pipe=null;
            token=null;
            service=null;
            id=null;
        }
    }

    @Override public synchronized void close() {
        try { stop(); } finally { timer.shutdownNow(); }
    }
}
