package io.github.lightjunction.androidmcp.sensors;

import android.content.Context;
import android.location.Location;
import android.location.LocationManager;
import android.os.CancellationSignal;
import android.os.SystemClock;
import java.util.List;
import java.util.concurrent.*;
import org.json.*;

/** Android shell owns the master switch and reads. Only the selected phone app may provide test GPS. */
public final class LocationControl {
    public interface Phone { JSONObject call(String name,JSONObject args) throws Exception; }

    private final Context shell;
    private final Phone phone;
    private final Runnable check;

    public LocationControl(Context shell,Phone phone,Runnable check) {
        this.shell = shell;
        this.phone = phone;
        this.check = check;
    }

    public JSONObject call(String name,JSONObject args) throws Exception {
        LocationManager manager = shell.getSystemService(LocationManager.class);
        if (manager==null) throw new IllegalStateException("手机定位服务不可用");
        if ("status".equals(name)) {
            return phone.call(name,args).put("enabled",manager.isLocationEnabled())
                    .put("providers",new JSONArray(manager.getProviders(true)));
        }
        if ("stop".equals(name)) return phone.call(name,args);
        check.run();
        if ("get".equals(name)) {
            if (!args.has("provider") && phone.call("status",new JSONObject()).optBoolean("mockActive"))
                args = new JSONObject().put("provider","gps");
            JSONObject result = read(manager,args);
            check.run();
            return result;
        }
        if ("mock".equals(name)) return phone.call(name,args);
        if (!"set_enabled".equals(name)) throw new IllegalArgumentException("未知定位操作");
        boolean enabled = args.getBoolean("enabled");
        if (manager.isLocationEnabled()!=enabled) {
            if (!enabled) phone.call("stop",new JSONObject());
            check.run();
            Process cmd = new ProcessBuilder("/system/bin/cmd","location","set-location-enabled",
                    Boolean.toString(enabled)).redirectErrorStream(true).start();
            try {
                if (!cmd.waitFor(3,TimeUnit.SECONDS) || cmd.exitValue()!=0)
                    throw new IllegalStateException("定位开关设置失败，请核对系统状态");
            } finally { if (cmd.isAlive()) cmd.destroyForcibly(); }
            for (int i=0;i<10 && manager.isLocationEnabled()!=enabled;i++) Thread.sleep(50);
        }
        if (manager.isLocationEnabled()!=enabled) throw new IllegalStateException("系统未确认定位开关变更");
        return new JSONObject().put("enabled",enabled);
    }

    private static JSONObject read(LocationManager manager,JSONObject args) throws Exception {
        if (!manager.isLocationEnabled()) throw new IllegalStateException("系统定位已关闭");
        List<String> providers = manager.getProviders(true);
        String requested = args.optString("provider","");
        String provider = requested;
        if (requested.isEmpty()) {
            for (String candidate : List.of("fused","gps","network"))
                if (providers.contains(candidate)) { provider=candidate; break; }
        }
        if (provider.isEmpty() || !providers.contains(provider)) throw new IllegalStateException("指定定位来源不可用");
        try {
            Location fix = manager.getLastKnownLocation(provider);
            boolean cached = fix!=null && age(fix)<=10_000;
            if (!cached) {
                CancellationSignal cancel = new CancellationSignal();
                CompletableFuture<Location> future = new CompletableFuture<>();
                try {
                    manager.getCurrentLocation(provider,cancel,Runnable::run,future::complete);
                    fix = future.get(5,TimeUnit.SECONDS);
                } catch (TimeoutException timeout) { fix=null; }
                finally { cancel.cancel(); }
            }
            if (fix==null || age(fix)>10_000) throw new IllegalStateException("最近 10 秒没有定位结果，请检查定位来源和信号");
            JSONObject data = new JSONObject().put("latitude",fix.getLatitude()).put("longitude",fix.getLongitude())
                    .put("provider",fix.getProvider()).put("ageMs",age(fix)).put("timeMs",fix.getTime())
                    .put("cached",cached).put("mock",fix.isMock());
            if (fix.hasAccuracy()) data.put("accuracy",fix.getAccuracy());
            if (fix.hasAltitude()) data.put("altitude",fix.getAltitude());
            return data;
        } catch (SecurityException denied) { throw new IllegalStateException("Android shell 没有读取位置的权限"); }
    }

    private static long age(Location fix) {
        return Math.max(0,(SystemClock.elapsedRealtimeNanos()-fix.getElapsedRealtimeNanos())/1_000_000L);
    }
}
