package io.github.lightjunction.androidmcp.core.control;

import android.app.KeyguardManager;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Build;
import android.os.SystemClock;
import android.os.UserManager;
import io.github.lightjunction.androidmcp.core.DeviceState;
import io.github.lightjunction.androidmcp.core.Ui;
import org.json.JSONException;
import org.json.JSONObject;

/** Phone process only. The RPC contract has no approval operation or policy setter. */
final class TransferConsent {
    enum Mode { ASK, ALLOW, DENY }
    record Pending(String id, String packageName, long until) {}

    private static final int NOTICE = 4013;
    private static final String CHANNEL = "control.transfer";
    private static final TransferLedger ledger = new TransferLedger();
    private static Pending visible;
    private static boolean notified, listening;

    private TransferConsent() {}

    private static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences("display-transfer", Context.MODE_PRIVATE);
    }

    static Mode mode(Context c) {
        try { return Mode.valueOf(prefs(c).getString("mode",Mode.ASK.name())); }
        catch (IllegalArgumentException | ClassCastException | NullPointerException e) { return Mode.ASK; }
    }

    static void setMode(Context c, Mode next) {
        synchronized (ControlStore.class) {
            ledger.invalidate();
            dismiss(c);
            if (!prefs(c).edit().putString("mode",next.name()).commit()) {
                prefs(c).edit().putString("mode",Mode.DENY.name()).apply();
                throw new IllegalStateException("无法保存夺舍策略");
            }
        }
    }

    private static boolean unlocked(Context c) {
        KeyguardManager lock = c.getSystemService(KeyguardManager.class);
        UserManager user = c.getSystemService(UserManager.class);
        return lock != null && !lock.isDeviceLocked() && user != null && user.isUserForeground()
                && DeviceState.interactive(c) && ControlNotice.available(c,false);
    }

    private static void watchLock(Context c) {
        if (listening) return;
        BroadcastReceiver receiver = new BroadcastReceiver() {
            @Override public void onReceive(Context context, Intent intent) {
                if (!Intent.ACTION_SCREEN_OFF.equals(intent.getAction())) return;
                synchronized (ControlStore.class) {
                    ledger.invalidate();
                    dismiss(context);
                }
            }
        };
        IntentFilter filter = new IntentFilter(Intent.ACTION_SCREEN_OFF);
        Context app = c.getApplicationContext();
        if (Build.VERSION.SDK_INT >= 33) app.registerReceiver(receiver,filter,Context.RECEIVER_NOT_EXPORTED);
        else app.registerReceiver(receiver,filter);
        listening = true;
    }

    // Called inside ControlStore's monitor. Invalidate immediately on a local pause or change of owner.
    static void changed(Context c, ControlState state) {
        if (!ledger.live()) return;
        TransferLedger.Key k = ledger.key();
        if (!ControlState.AUTO.equals(state.mode) || state.epoch != k.epoch() || state.movingUntil > 0
                || (state.until > 0 && !state.owner.equals(k.owner()))) {
            ledger.invalidate();
            dismiss(c);
        }
    }

    private static void refresh(Context c, long now) {
        if (!ledger.live()) return;
        TransferLedger.Key key = ledger.key();
        ledger.refresh(now, mode(c) != Mode.DENY && unlocked(c) && ControlStore.permitsTransfer(c,key),
                SecondaryApps.grant(c,key.pkg()));
        if (!ledger.live()) dismiss(c);
    }

    static Pending pending(Context c) {
        synchronized (ControlStore.class) {
            refresh(c,SystemClock.elapsedRealtime());
            return visible;
        }
    }

    static boolean decide(Context c, Pending expected, boolean approve) {
        synchronized (ControlStore.class) {
            if (expected == null || pending(c) != expected || mode(c) != Mode.ASK) return false;
            boolean ok = ledger.decide(ledger.key(),approve,SystemClock.elapsedRealtime());
            dismiss(c);
            return ok;
        }
    }

    static JSONObject dispatch(Context c, JSONObject data) throws JSONException {
        String action = data.getString("action");
        TransferLedger.Key key = new TransferLedger.Key(data.getString("id"),data.getString("owner"),
                data.getLong("epoch"),data.getString("package"),data.getInt("taskId"),data.getInt("userId"));
        synchronized (ControlStore.class) {
            long now = SystemClock.elapsedRealtime();
            refresh(c,now);
            TransferLedger.Result result;
            if ("request".equals(action)) {
                Mode mode = mode(c);
                boolean denied = mode == Mode.DENY || !unlocked(c) || !ControlStore.permitsTransfer(c,key);
                String scope = denied ? "" : SecondaryApps.grant(c,key.pkg());
                if (!denied && !scope.isEmpty()) watchLock(c);
                result = ledger.request(key,scope,mode == Mode.ALLOW,denied,now);
                if ("pending".equals(result.state()) && visible == null) {
                    visible = new Pending(key.id(),key.pkg(),now+result.expiresInMs());
                    notified = notifyUser(c,visible);
                }
            } else {
                result = ledger.handle(action,key,now);
                if (!ledger.live()) dismiss(c);
            }
            return new JSONObject().put("id",key.id()).put("state",result.state())
                    .put("expiresInMs",result.expiresInMs())
                    .put("notified","pending".equals(result.state()) && notified);
        }
    }

    private static void dismiss(Context c) {
        if (visible == null) return;
        visible = null;
        notified = false;
        try { c.getSystemService(NotificationManager.class).cancel(NOTICE); }
        catch (RuntimeException ignored) { /* A stale action cannot approve an expired request. */ }
    }

    private static boolean notifyUser(Context c, Pending p) {
        try {
            NotificationManager manager = c.getSystemService(NotificationManager.class);
            Ui ui = Ui.of(c);
            manager.createNotificationChannel(new NotificationChannel(CHANNEL,
                    ui.t("夺舍请求","奪舍請求","Display transfer requests"),NotificationManager.IMPORTANCE_HIGH));
            if (!manager.areNotificationsEnabled() ||
                    manager.getNotificationChannel(CHANNEL).getImportance()==NotificationManager.IMPORTANCE_NONE)
                return false;
            Intent review = new Intent(c,TransferConsentActivity.class)
                    .setData(Uri.fromParts("android-mcp-transfer",p.id(),null))
                    .putExtra("id",p.id()).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS);
            PendingIntent open = PendingIntent.getActivity(c,0,review,PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_ONE_SHOT);
            String text = ui.t("将 %s 从主屏移至副屏？点按以验证或拒绝。","將 %s 從主螢幕移至副螢幕？點按以驗證或拒絕。",
                    "Move %s to a secondary display? Tap to authenticate or deny.",p.packageName());
            int icon = c.getResources().getIdentifier("ic_control","drawable",c.getPackageName());
            Notification notification = new Notification.Builder(c,CHANNEL)
                    .setSmallIcon(icon == 0 ? android.R.drawable.ic_dialog_info : icon)
                    .setContentTitle(ui.t("夺舍请求","奪舍請求","Display transfer request"))
                    .setContentText(text).setStyle(new Notification.BigTextStyle().bigText(text))
                    .setVisibility(Notification.VISIBILITY_SECRET).setContentIntent(open)
                    .setTimeoutAfter(Math.max(1,p.until()-SystemClock.elapsedRealtime())).setAutoCancel(true).build();
            manager.notify(NOTICE,notification);
            return true;
        } catch (RuntimeException unavailable) { return false; }
    }
}
