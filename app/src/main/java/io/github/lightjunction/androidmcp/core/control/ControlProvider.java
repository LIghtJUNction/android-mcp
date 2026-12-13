package io.github.lightjunction.androidmcp.core.control;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.database.Cursor;
import android.net.Uri;
import android.os.Binder;
import android.os.Bundle;
import org.json.JSONException;
import org.json.JSONObject;

/** Explicit shell-only RPC. No public URI reads, writes or remote resume operation. */
public final class ControlProvider extends ContentProvider {
    @Override public boolean onCreate() {
        io.github.lightjunction.androidmcp.core.PluginStore.provision(getContext());
        return true;
    }
    @Override public Bundle call(String method, String arg, Bundle extras) {
        if (Binder.getCallingUid() != 2000) throw new SecurityException("仅限 Android shell");
        long identity = Binder.clearCallingIdentity();
        try {
            Bundle result = new Bundle();
            JSONObject data = new JSONObject(arg);
            if ("kernel-frame".equals(method)) {
                result.putString("state", io.github.lightjunction.androidmcp.core.KernelRoot.dispatch(getContext(), data).toString());
                return result;
            }
            if ("plugin-catalog".equals(method)) {
                io.github.lightjunction.androidmcp.core.PluginStore.catalog(getContext(),data);
                result.putString("state","{}");
                return result;
            }
            if ("plugin-file".equals(method)) {
                try {
                    result.putParcelable("file",io.github.lightjunction.androidmcp.core.PluginStore.open(
                            getContext(),data.getString("sha256")));
                    return result;
                } catch (Exception failure) { throw new SecurityException("Plugin file unavailable",failure); }
            }
            if ("plugins".equals(method)) {
                result.putString("state", io.github.lightjunction.androidmcp.core.PluginStore.dispatch(getContext(), data).toString());
                return result;
            }
            if ("oauth-request".equals(method) || "oauth-consume".equals(method)) {
                result.putString("state", PhoneConsent.dispatch(method, data)
                        .put("appearance",io.github.lightjunction.androidmcp.core.Ui.of(getContext()).resolved()).toString());
                return result;
            }
            if ("location".equals(method) && android.os.Build.VERSION.SDK_INT >= 31) {
                JSONObject state = io.github.lightjunction.androidmcp.sensors.MockGps.dispatch(getContext(),data,
                        extras==null ? null : extras.getBinder("session"),io.github.lightjunction.androidmcp.core.Schema::tool,
                        () -> ControlStore.read(getContext()),() -> ControlNotice.available(getContext(),false));
                result.putString("state",state.toString());
                return result;
            }
            if ("guide".equals(method)) {
                result.putString("state",GuideController.dispatch(data).toString());
                return result;
            }
            if ("access-enabled".equals(method)) {
                String pkg = AccessTools.packageName(data.getString("package"));
                result.putString("state",new JSONObject().put("enabled", AccessApps.enabled(getContext()).contains(pkg)).toString());
                return result;
            }
            if ("access".equals(method)) {
                result.putString("state", AccessGate.dispatch(getContext(), data).toString());
                return result;
            }
            JSONObject state = "poll".equals(method) ? ControlStore.poll(getContext(),data,result)
                    : ControlStore.call(getContext(),method,data);
            result.putString("state",state.toString());
            return result;
        } catch (JSONException e) { throw new IllegalArgumentException("控制请求格式无效",e); }
        finally { Binder.restoreCallingIdentity(identity); }
    }
    @Override public Cursor query(Uri u,String[] p,String s,String[] a,String sort) { throw new UnsupportedOperationException(); }
    @Override public String getType(Uri uri) { return null; }
    @Override public Uri insert(Uri u,ContentValues v) { throw new UnsupportedOperationException(); }
    @Override public int update(Uri u,ContentValues v,String s,String[] a) { throw new UnsupportedOperationException(); }
    @Override public int delete(Uri u,String s,String[] a) { throw new UnsupportedOperationException(); }
}
