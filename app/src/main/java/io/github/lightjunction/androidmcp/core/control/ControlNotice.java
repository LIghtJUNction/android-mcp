package io.github.lightjunction.androidmcp.core.control;

import android.Manifest;
import android.app.*;
import android.content.*;
import android.content.pm.PackageManager;
import android.graphics.drawable.Icon;
import android.os.Build;
import android.os.Bundle;
import android.os.SystemClock;
import android.service.notification.StatusBarNotification;
import io.github.lightjunction.androidmcp.core.Ui;

/** Notifications can pause the controller. Only ControlActivity can hand it back. */
public final class ControlNotice {
    private static final String STATUS = "control.status", REQUEST = "control.request";
    private static final String TAKE = "io.github.lightjunction.androidmcp.core.TAKE";
    private static final int NORMAL = 4011, URGENT = 4012;


    private ControlNotice() {}

    /** Keep the original channel and its user-selected sound and importance across language changes. */
    private static void channel(NotificationManager manager, String id, String name, int importance) {
        NotificationChannel current = manager.getNotificationChannel(id);
        if (current == null) manager.createNotificationChannel(new NotificationChannel(id,name,importance));
        else if (!name.contentEquals(current.getName())) {
            current.setName(name);
            manager.createNotificationChannel(current);
        }
    }

    static boolean available(Context c, boolean urgent) {
        NotificationManager manager = c.getSystemService(NotificationManager.class);
        if (manager == null) return false;
        try {
            Ui ui = Ui.of(c);
            channel(manager,STATUS,ui.t("操作状态","操作狀態","Activity status"),NotificationManager.IMPORTANCE_LOW);
            channel(manager,REQUEST,ui.t("接管请求","接管請求","Takeover requests"),NotificationManager.IMPORTANCE_HIGH);
            if (Build.VERSION.SDK_INT >= 33 && c.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                    != PackageManager.PERMISSION_GRANTED) return false;
            NotificationChannel channel = manager.getNotificationChannel(urgent ? REQUEST : STATUS);
            return manager.areNotificationsEnabled() && channel != null
                    && channel.getImportance() != NotificationManager.IMPORTANCE_NONE;
        } catch (SecurityException denied) { return false; }
    }

    static void render(Context c, Bundle state) {
        NotificationManager manager = c.getSystemService(NotificationManager.class);
        if (manager == null) return;
        String mode = state.getString("mode", "auto");
        boolean waiting = mode.equals("waiting"), manual = mode.equals("manual");
        long ttl = state.getLong("ttl",45000L), epoch = state.getLong("epoch");
        int id = waiting ? URGENT : NORMAL;
        try {
            boolean show = (manual || waiting || (state.getBoolean("active") && ttl > 0)) && available(c,waiting);
            Notification current = null;
            for (StatusBarNotification item : manager.getActiveNotifications()) {
                if (item.getId() != NORMAL && item.getId() != URGENT) continue;
                if (show && item.getId() == id) current = item.getNotification();
                else manager.cancel(item.getId());
            }
            if (!show) return;
            Ui ui = Ui.of(c);
            String title = waiting ? ui.t("助手请求你接管","助手請求你接管","The assistant needs you to take over")
                    : manual ? ui.t("你已接管","你已接管","You’re in control")
                    : ui.t("助手正在操作","助手正在操作","The assistant is in control");
            String body = ui.operation(state.getString("label",""));
            int displayId = state.getInt("displayId",-1);
            int[] ids = state.getIntArray("displayIds");
            String[] labels = state.getStringArray("displayLabels");
            if (!manual && ids != null && labels != null && (ids.length > 1
                    || displayId != state.getInt("operationDisplayId",-1))) {
                for (int i=0; i<Math.min(ids.length,labels.length); i++) {
                    if (ids[i] != displayId) continue;
                    String target = ui.t("接管目标 %s · %d","接管目標 %s · %d","Take over %s · %d",
                            ui.app(labels[i]),displayId);
                    body = body.isEmpty() ? target : body + "\n" + target;
                    break;
                }
            }
            String detail = waiting ? state.getString("message","") : manual ? ui.detail(state.getString("detail","")) : "";
            if (!detail.isEmpty()) body = body.isEmpty() ? detail : body + "\n" + detail;
            if (body.isEmpty()) body = manual
                    ? ui.t("点此查看交还选项","點此查看交還選項","Tap to see how to hand back control")
                    : ui.t("点此查看操作状态","點此查看操作狀態","Tap to view activity");
            boolean sameEpoch = current != null && current.extras.getLong("epoch") == epoch
                    && current.extras.getInt("displayId",-1) == displayId;
            // The same command can extend the lease without changing text or epoch.
            long until = waiting || manual ? 0 : SystemClock.elapsedRealtime() + ttl;
            if (sameEpoch && current.color == ui.accent
                    && Math.abs(until - current.extras.getLong("until")) <= Math.min(ttl / 10, 1000)
                    && title.contentEquals(current.extras.getCharSequence(Notification.EXTRA_TITLE,""))
                    && body.contentEquals(current.extras.getCharSequence(Notification.EXTRA_BIG_TEXT,""))) return;

            PendingIntent open = PendingIntent.getActivity(c,0,new Intent(c,ControlActivity.class)
                    .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP),PendingIntent.FLAG_IMMUTABLE);
            Bundle metadata = new Bundle();
            metadata.putLong("epoch",epoch);
            metadata.putInt("displayId",displayId);
            metadata.putLong("until",until);
            int icon = c.getResources().getIdentifier("ic_control","drawable",c.getPackageName());
            if (icon == 0) icon = android.R.drawable.ic_media_pause;
            Notification.Builder notice = new Notification.Builder(c,waiting ? REQUEST : STATUS)
                    .setContentIntent(open).setSmallIcon(icon).setColor(ui.accent).setShowWhen(false)
                    .setVisibility(Notification.VISIBILITY_SECRET).setLocalOnly(true)
                    .setCategory(waiting ? Notification.CATEGORY_EVENT : Notification.CATEGORY_STATUS)
                    .setOnlyAlertOnce(!waiting || sameEpoch).setOngoing(true).addExtras(metadata)
                    .setContentTitle(title).setContentText(body).setStyle(new Notification.BigTextStyle().bigText(body));
            if (!manual && !waiting) notice.setTimeoutAfter(ttl);
            PendingIntent button = open;
            if (!manual) {
                Intent take = new Intent(c,Action.class).setAction(TAKE)
                        .setIdentifier(epoch + "/" + displayId).putExtra("epoch",epoch)
                        .putExtra("displayId",displayId);
                button = PendingIntent.getBroadcast(c,0,take,PendingIntent.FLAG_IMMUTABLE);
            }
            Notification.Action.Builder action = new Notification.Action.Builder(Icon.createWithResource(c,icon),
                    manual ? ui.t("查看交还选项","查看交還選項","Hand back options")
                            : ui.t("立即接管","立即接管","Take over now"), button);
            if (Build.VERSION.SDK_INT >= 31) action.setAuthenticationRequired(true);
            notice.addAction(action.build());
            if (!manual && state.getInt("displayId",-1) > 0)
                notice.addAction(new Notification.Action.Builder(Icon.createWithResource(c,icon),
                        ui.t("看实况","看實況","Live preview"),open).build());
            manager.notify(id,notice.build());
        } catch (SecurityException denied) {
            // A channel or permission may change between available() and notify().
        }
    }

    public static final class Action extends BroadcastReceiver {
        @Override public void onReceive(Context c, Intent intent) {
            if (!TAKE.equals(intent.getAction()) || !intent.hasExtra("epoch")) return;
            KeyguardManager guard = c.getSystemService(KeyguardManager.class);
            if (guard == null || guard.isDeviceLocked() || guard.isKeyguardLocked()) return;
            ControlStore.take(c,intent.getLongExtra("epoch",-1),intent.getIntExtra("displayId",-1));
        }
    }
}
