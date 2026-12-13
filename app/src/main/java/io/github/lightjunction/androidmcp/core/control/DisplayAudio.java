package io.github.lightjunction.androidmcp.core.control;

import android.app.ActivityManager;
import android.content.Context;
import android.media.AudioAttributes;
import android.media.AudioManager;
import android.media.AudioPlaybackConfiguration;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import java.lang.reflect.Method;
import java.util.*;

/** Audio players expose an app UID, not a display ID. Only act on a sole, visible
 * secondary owner. A primary task, shared UID or uncertain attribution wins. */
final class DisplayAudio {
    private static final int STARTED = 2; // AudioPlaybackConfiguration.PLAYER_STATE_STARTED
    private final Context shell;
    private final Map<Integer,Target> displays = new HashMap<>();
    private final Map<Integer,Muted> muted = new HashMap<>();
    private record Target(String pkg, int uid) {}
    private record Muted(int display, Object player, long at) {}
    private final AudioManager.AudioPlaybackCallback changes = new AudioManager.AudioPlaybackCallback() {
        @Override public void onPlaybackConfigChanged(List<AudioPlaybackConfiguration> tracks) {
            update(tracks);
        }
    };
    private AudioManager audio;
    private QuietPlayer volume;
    private Method uid, playerId, player, state;
    private boolean watching;

    DisplayAudio(Context shell) { this.shell = shell; }

    synchronized void opened(int display, String pkg) {
        if (display <= 0) return;
        try {
            var pm = shell.getPackageManager();
            int app = pm.getApplicationInfo(pkg, 0).uid;
            String[] names = pm.getPackagesForUid(app);
            if (app < 10000 || names == null || names.length != 1 || !pkg.equals(names[0])) return;
            if (audio == null) {
                Class<?> config = AudioPlaybackConfiguration.class;
                uid = config.getMethod("getClientUid");
                playerId = config.getMethod("getPlayerInterfaceId");
                player = config.getMethod("getPlayerProxy");
                state = config.getMethod("getPlayerState");
                volume = new QuietPlayer();
                AudioManager manager = shell.getSystemService(AudioManager.class);
                manager.registerAudioPlaybackCallback(changes, new Handler(Looper.getMainLooper()));
                audio = manager;
            }
            displays.put(display, new Target(pkg, app));
            update(audio.getActivePlaybackConfigurations());
        } catch (Exception | LinkageError unavailable) {
            System.err.println("Display media mute unavailable: " + unavailable.getClass().getSimpleName());
        }
    }

    synchronized void closed(int display) {
        if (displays.remove(display) == null) return;
        restoreExcept(displays.keySet(), null);
        if (displays.isEmpty()) {
            try { audio.unregisterAudioPlaybackCallback(changes); }
            catch (RuntimeException ignored) { }
            audio = null;
            watching = false;
        }
    }

    // Already called by the handoff poll. A running player may move without a playback event.
    synchronized void poll() {
        if (!watching || audio == null) return;
        try { update(audio.getActivePlaybackConfigurations()); }
        catch (RuntimeException unavailable) { restoreExcept(Set.of(), null); }
    }

    static boolean entertainment(int usage) {
        return usage == AudioAttributes.USAGE_MEDIA || usage == AudioAttributes.USAGE_GAME
                || usage == AudioAttributes.USAGE_UNKNOWN || usage == AudioAttributes.USAGE_ASSISTANCE_SONIFICATION;
    }

    static boolean exclusive(int id, Set<Integer> visible) {
        return id > 0 && visible != null && visible.size()==1 && visible.contains(id);
    }

    private Map<Integer,Integer> owners() throws ReflectiveOperationException {
        Map<String,Set<Integer>> visible = new HashMap<>();
        var tasks = shell.getSystemService(ActivityManager.class).getRunningTasks(64 + displays.size());
        for (var task : tasks) {
            if (!task.isVisible() || task.getClass().getField("userId").getInt(task) != 0) continue;
            int display = task.getClass().getField("displayId").getInt(task);
            if (task.topActivity != null)
                visible.computeIfAbsent(task.topActivity.getPackageName(), k -> new HashSet<>()).add(display);
            if (task.baseActivity != null && display == 0)
                visible.computeIfAbsent(task.baseActivity.getPackageName(), k -> new HashSet<>()).add(0);
        }
        Map<Integer,Integer> result = new HashMap<>();
        displays.forEach((id, target) -> {
            if (exclusive(id, visible.get(target.pkg))) result.put(target.uid, id);
        });
        return result;
    }

    private synchronized void update(List<AudioPlaybackConfiguration> tracks) {
        if (audio == null) return;
        try {
            Map<Integer,Integer> active = null;
            Set<Integer> keep = new HashSet<>();
            long now = SystemClock.elapsedRealtime();
            for (var track : tracks) {
                if (!entertainment(track.getAudioAttributes().getUsage()) || (int)state.invoke(track) != STARTED) continue;
                int app = (int)uid.invoke(track);
                if (displays.values().stream().noneMatch(t -> t.uid == app)) continue;
                if (active == null) active = owners();
                Integer display = active.get(app);
                if (display == null) continue;
                int id = (int)playerId.invoke(track);
                Muted previous = muted.get(id);
                keep.add(id);
                if (previous != null && previous.display == display && now - previous.at < 2500) continue;
                Object proxy = player.invoke(track);
                if (proxy == null) continue;
                try {
                    volume.set(proxy, true);
                    muted.put(id, new Muted(display, proxy, now));
                } catch (ReflectiveOperationException gone) { keep.remove(id); }
            }
            watching = active != null;
            restoreExcept(displays.keySet(), keep);
        } catch (ReflectiveOperationException | RuntimeException unavailable) {
            restoreExcept(Set.of(), null);
        }
    }

    private void restoreExcept(Set<Integer> screens, Set<Integer> tracks) {
        muted.entrySet().removeIf(entry -> {
            Muted m = entry.getValue();
            if (screens.contains(m.display) && (tracks == null || tracks.contains(entry.getKey()))) return false;
            try { volume.set(m.player, false); }
            catch (ReflectiveOperationException | RuntimeException gone) { /* the curve expires on its own */ }
            return true;
        });
    }
}
