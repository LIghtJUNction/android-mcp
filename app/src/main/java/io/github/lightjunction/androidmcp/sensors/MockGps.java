package io.github.lightjunction.androidmcp.sensors;

import android.app.AppOpsManager;
import android.content.Context;
import android.location.Location;
import android.location.LocationManager;
import android.location.provider.ProviderProperties;
import android.os.*;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;
import org.json.*;

/** Runs in the selected mock-location APK. Never change AppOps or the system location switch. */
public final class MockGps implements IBinder.DeathRecipient,Runnable {
    private static final String GPS = LocationManager.GPS_PROVIDER;
    private static MockGps active;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Context context;
    private final IBinder owner;
    private final long epoch;
    private final Supplier<Bundle> state;
    private final BooleanSupplier notices;
    private final LocationManager manager;
    private long until;
    private Location fix;
    private boolean installed;

    private MockGps(Context context,IBinder owner,long epoch,Supplier<Bundle> state,BooleanSupplier notices) {
        this.context=context;
        this.owner=owner;
        this.epoch=epoch;
        this.state=state;
        this.notices=notices;
        manager=context.getSystemService(LocationManager.class);
    }

    private static boolean allowed(Context c) {
        return c.getSystemService(AppOpsManager.class).checkOpNoThrow(AppOpsManager.OPSTR_MOCK_LOCATION,
                android.os.Process.myUid(),c.getPackageName())==AppOpsManager.MODE_ALLOWED;
    }

    public static synchronized JSONObject dispatch(Context c,JSONObject data,IBinder owner,
            SensorTools.Tool factory,Supplier<Bundle> state,BooleanSupplier notices) throws JSONException {
        try {
            String name=data.getString("name");
            JSONObject args=data.getJSONObject("args");
            SensorTools.validate(SensorTools.location(factory),name,args);
            if (owner==null) throw new IllegalArgumentException("缺少定位会话");
            if ("stop".equals(name)) {
                if (active!=null) active.stop();
            } else if ("mock".equals(name)) {
                if (!allowed(c)) throw new IllegalStateException("请在开发者选项的模拟位置信息应用中选择 Android MCP");
                long epoch=data.getLong("epoch");
                if (active!=null && (active.owner!=owner || active.epoch!=epoch))
                    throw new IllegalStateException("已有其他定位会话，请先停止");
                MockGps session=active==null ? new MockGps(c,owner,epoch,state,notices) : active;
                session.update(args);
            } else if (!"status".equals(name)) throw new IllegalArgumentException("未知模拟定位操作");
            JSONObject result=new JSONObject().put("mockAllowed",allowed(c)).put("mockActive",active!=null);
            if (active!=null) result.put("provider",GPS).put("remainingMs",Math.max(0,active.until-SystemClock.elapsedRealtime()));
            return result;
        } catch (IllegalArgumentException | IllegalStateException failure) {
            return new JSONObject().put("locationError",failure.getMessage());
        } catch (RuntimeException | RemoteException failure) {
            return new JSONObject().put("locationError","系统拒绝模拟 GPS，请检查开发者选项和定位服务");
        }
    }

    private boolean valid() {
        Bundle control=state.get();
        return owner.isBinderAlive() && "auto".equals(control.getString("mode"))
                && epoch==control.getLong("epoch",-1) && notices.getAsBoolean()
                && manager.isLocationEnabled() && allowed(context);
    }

    private void update(JSONObject args) throws JSONException,RemoteException {
        if (!valid()) throw new IllegalStateException("请确认定位总开关、手机控制权和通知权限");
        Location value=new Location(GPS);
        value.setLatitude(args.getDouble("latitude"));
        value.setLongitude(args.getDouble("longitude"));
        value.setAccuracy((float)args.optDouble("accuracy",5));
        try {
            if (!installed) {
                owner.linkToDeath(this,0);
                active=this;
                ProviderProperties properties=manager.getProviderProperties(GPS);
                if (properties==null) properties=new ProviderProperties.Builder()
                        .setAccuracy(ProviderProperties.ACCURACY_FINE).setHasSatelliteRequirement(true).build();
                manager.addTestProvider(GPS,properties);
                installed=true;
                manager.setTestProviderEnabled(GPS,true);
            }
            fix=value;
            until=SystemClock.elapsedRealtime()+args.optInt("durationSec",60)*1000L;
            handler.removeCallbacks(this);
            send();
        } catch (RuntimeException failure) { stop(); throw failure; }
    }

    private void send() {
        fix.setTime(System.currentTimeMillis());
        fix.setElapsedRealtimeNanos(SystemClock.elapsedRealtimeNanos());
        manager.setTestProviderLocation(GPS,fix);
        handler.postDelayed(this,Math.min(1000,Math.max(1,until-SystemClock.elapsedRealtime())));
    }

    @Override public void run() {
        synchronized (MockGps.class) {
            if (active!=this) return;
            try {
                if (SystemClock.elapsedRealtime()<until && valid()) { send(); return; }
            } catch (RuntimeException unavailable) { /* clean up on grant or provider failure */ }
            cleanup();
        }
    }

    @Override public void binderDied() {
        synchronized (MockGps.class) { if (active==this) cleanup(); }
    }

    private void cleanup() {
        try { stop(); }
        catch (RuntimeException failed) { /* keep the session available for explicit cleanup */ }
    }

    private void stop() {
        handler.removeCallbacks(this);
        fix=null;
        until=0;
        if (installed && allowed(context)) manager.removeTestProvider(GPS);
        installed=false;
        active=null;
        owner.unlinkToDeath(this,0);
    }
}
