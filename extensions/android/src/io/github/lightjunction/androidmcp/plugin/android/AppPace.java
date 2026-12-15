// SPDX-License-Identifier: MIT
package io.github.lightjunction.androidmcp.plugin.android;

import android.os.SystemClock;
import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.channels.OverlappingFileLockException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.function.LongSupplier;
import java.util.function.ToLongFunction;
import org.json.JSONArray;
import org.json.JSONException;

/** One rolling budget for the shell, shared by HTTP, stdio, adapter APKs and scheduled work. */
public final class AppPace {
    public enum Kind { READ, STEP, LAUNCH }
    public static final int GAP_MS = 3000;
    private static final int APP_LIMIT = 15, DEVICE_LIMIT = 30;
    private record Hit(long time, String app, Kind kind) {}
    private final LongSupplier clock;
    private final Path directory;
    private ToLongFunction<Map<String,Object>> shared;
    private final ArrayDeque<Hit> hits = new ArrayDeque<>();
    private final HashMap<String,ArrayDeque<Move>> history = new HashMap<>();
    private record Move(long at, int target) {}

    private static final class Device {
        static final AppPace INSTANCE = new AppPace(SystemClock::elapsedRealtime,
                Paths.get("/data/local/tmp/android-mcp-state"));
    }

    public static AppPace device() { return Device.INSTANCE; }

    synchronized void bind(ToLongFunction<Map<String,Object>> budget) {
        shared = java.util.Objects.requireNonNull(budget);
    }

    AppPace(LongSupplier clock, Path directory) {
        this.clock = clock;
        this.directory = directory;
    }

    long now() { return clock.getAsLong(); }

    public static final class Limited extends IllegalStateException {
        Limited(long ms) {
            super("操作限频，本步未执行。请在 " + ((ms+999)/1000) +
                    " 秒后重新核对页面，勿自动重试 (retryAfterMs=" + ms + ")");
        }
    }

    public long take(String pkg, Kind kind) { return take(pkg,kind,-1); }

    // Keep only fingerprints of the last three navigation commands in memory.
    // A single return to the previous page is normal. Repeating both legs is a loop.
    void move(String pkg,long observed,Integer target) {
        move(pkg,observed,target,false);
    }

    // KernelPages charges the shared device budget before the callback. Always enforce loop checks.
    public synchronized void move(String pkg,long observed,Integer target,boolean hostCharged) {
        long now=now();
        history.values().removeIf(q -> now-q.getLast().at>=30_000);
        ArrayDeque<Move> recent=history.get(pkg);
        if (recent!=null && target!=null) {
            while (!recent.isEmpty() && now-recent.getFirst().at>=30_000) recent.removeFirst();
            Move[] m=recent.toArray(new Move[0]);
            int n=m.length;
            if (n>=2 && m[n-1].target==target && m[n-2].target==target
                    || n==3 && m[0].target==m[2].target && m[1].target==target)
                throw new IllegalStateException("检测到重复点击或页面来回跳转，本步未执行。请核对页面和目标");
        }
        long at=hostCharged ? now : take(pkg,Kind.STEP,observed);
        if (target==null) history.remove(pkg);
        else {
            recent=history.computeIfAbsent(pkg,ignored -> new ArrayDeque<>());
            if (recent.size()==3) recent.removeFirst();
            recent.addLast(new Move(at,target));
        }
    }

    // The caller's page must postdate the last mutation, including one in another process.
    synchronized long take(String pkg, Kind kind, long observed) {
        if (Thread.currentThread().isInterrupted()) throw new IllegalStateException("操作已中断");
        if (pkg == null || !pkg.matches("[A-Za-z][A-Za-z0-9_]*(?:[.][A-Za-z][A-Za-z0-9_]*)+") || pkg.length()>255)
            throw new IllegalArgumentException("需要完整的应用包名");
        if (shared != null)
            return shared.applyAsLong(Map.of("package",pkg,"kind",kind.name(),"observed",observed));
        String app = UUID.nameUUIDFromBytes(pkg.getBytes(StandardCharsets.UTF_8)).toString();
        if (directory == null) return reserve(app,kind,observed);
        try {
            Files.createDirectories(directory,PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rwx------")));
            if (!Files.isDirectory(directory,LinkOption.NOFOLLOW_LINKS)) throw new IOException();
            Path file = directory.resolve("pace.json");
            // Lock a separate inode so replacing the data never invalidates the lock.
            try (FileChannel channel = FileChannel.open(directory.resolve("pace.lock"),
                    StandardOpenOption.CREATE,StandardOpenOption.WRITE,LinkOption.NOFOLLOW_LINKS);
                 var lock = channel.tryLock()) {
                if (lock == null) throw new Limited(250);
                hits.clear();
                if (!Files.notExists(file)) {
                    if (!Files.isRegularFile(file,LinkOption.NOFOLLOW_LINKS) || Files.size(file)>32768)
                        throw new IOException();
                    JSONArray data = new JSONArray(new String(Files.readAllBytes(file),StandardCharsets.UTF_8));
                    for (int i=0;i<data.length();i+=3) {
                        long at = data.getLong(i);
                        String key = data.getString(i+1);
                        if (at<0 || !UUID.fromString(key).toString().equals(key)
                                || !hits.isEmpty() && hits.getLast().time>at) throw new IOException();
                        hits.addLast(new Hit(at,key,Kind.valueOf(data.getString(i+2))));
                    }
                }
                long time = reserve(app,kind,observed);
                JSONArray data = new JSONArray();
                for (Hit hit : hits) data.put(hit.time).put(hit.app).put(hit.kind.name());
                Path tmp = Files.createTempFile(directory,"pace-",".tmp");
                try {
                    Files.write(tmp,data.toString().getBytes(StandardCharsets.UTF_8));
                    Files.move(tmp,file,StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);
                } finally { Files.deleteIfExists(tmp); }
                return time;
            }
        } catch (OverlappingFileLockException busy) {
            throw new Limited(250);
        } catch (IOException | IllegalArgumentException | JSONException e) {
            throw new IllegalStateException("无法可靠记录操作频率，本步未执行",e);
        }
    }

    private long reserve(String app, Kind kind, long observed) {
        long now = now(), until = now;
        if (!hits.isEmpty() && hits.getLast().time>now) hits.clear(); // elapsed time reset on boot
        while (!hits.isEmpty() && now-hits.getFirst().time>=60_000) hits.removeFirst();
        int local = 0, total = 0;
        boolean read = kind==Kind.READ;
        for (var it=hits.descendingIterator();it.hasNext();) {
            Hit hit=it.next();
            if ((hit.kind==Kind.READ)!=read) continue;
            if (++total==(read ? 180 : DEVICE_LIMIT)) until=Math.max(until,hit.time+60_000);
            if (!read) until=Math.max(until,hit.time+750);
            if (kind==Kind.LAUNCH && hit.kind==Kind.LAUNCH) until=Math.max(until,hit.time+5000);
            if (!hit.app.equals(app)) continue;
            if (!read && observed>=0 && hit.time>=observed)
                throw new IllegalStateException("应用已有其他操作，请重新读取 screen");
            if (++local==(read ? 60 : APP_LIMIT)) until=Math.max(until,hit.time+60_000);
            until=Math.max(until,hit.time+(read ? 250 : GAP_MS));
            if (kind==Kind.LAUNCH && hit.kind==Kind.LAUNCH) until=Math.max(until,hit.time+30_000);
        }
        if (until>now) throw new Limited(until-now);
        hits.addLast(new Hit(now,app,kind));
        return now;
    }
}
