package io.github.lightjunction.androidmcp.core;

import android.os.SystemClock;
import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.channels.OverlappingFileLockException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.Map;
import java.util.UUID;
import java.util.function.LongSupplier;
import org.json.JSONArray;
import org.json.JSONException;

/** Rolling limits in the shell process. One lock and clock across transports and APK loaders. */
final class ActionBudget {
    enum Kind { READ, STEP, LAUNCH }
    private final LongSupplier clock;
    private final Path directory;

    private static final class Device {
        static final ActionBudget INSTANCE = new ActionBudget(SystemClock::elapsedRealtime,
                Paths.get("/data/local/tmp/android-mcp-state"));
    }

    static ActionBudget device() { return Device.INSTANCE; }

    ActionBudget(LongSupplier clock, Path directory) {
        this.clock = clock;
        this.directory = directory;
    }

    long now() { return clock.getAsLong(); }

    // Only boot-relative times, opaque package identifiers and action categories go on disk.
    // A separate lock file keeps the lock valid while the journal is replaced atomically.
    synchronized long take(String pkg, Kind kind, long observed) {
        if (Thread.currentThread().isInterrupted()) throw new IllegalStateException("操作已中断");
        if (pkg == null || pkg.length() > 255 || !pkg.matches("[A-Za-z][A-Za-z0-9_]*(?:[.][A-Za-z][A-Za-z0-9_]*)+"))
            throw new IllegalArgumentException("需要完整的应用包名");
        String key = UUID.nameUUIDFromBytes(pkg.getBytes(StandardCharsets.UTF_8)).toString();
        try {
            Files.createDirectories(directory, PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rwx------")));
            if (!Files.isDirectory(directory, LinkOption.NOFOLLOW_LINKS)) throw new IOException();
            try (FileChannel channel = FileChannel.open(directory.resolve("pace.lock"),
                    StandardOpenOption.CREATE, StandardOpenOption.WRITE, LinkOption.NOFOLLOW_LINKS);
                 var lock = channel.tryLock()) {
                if (lock == null) throw limited(250);
                Path journal = directory.resolve("pace.json");
                JSONArray previous = new JSONArray();
                if (!Files.notExists(journal)) {
                    if (!Files.isRegularFile(journal, LinkOption.NOFOLLOW_LINKS) || Files.size(journal) > 32768)
                        throw new IOException();
                    previous = new JSONArray(new String(Files.readAllBytes(journal), StandardCharsets.UTF_8));
                }
                long at = now();
                JSONArray updated = reserve(previous, key, kind, observed, at);
                Path next = Files.createTempFile(directory, "pace-", ".tmp");
                try {
                    Files.write(next, updated.toString().getBytes(StandardCharsets.UTF_8));
                    Files.move(next, journal, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
                } finally { Files.deleteIfExists(next); }
                return at;
            }
        } catch (OverlappingFileLockException busy) {
            throw limited(250);
        } catch (IOException | JSONException | IllegalArgumentException failure) {
            throw new IllegalStateException("无法可靠记录操作频率，本步未执行", failure);
        }
    }

    // An adapter can make several transitions inside one tool. Charge each individual step.
    long reserveStep(Map<String,Object> request) {
        return take((String)request.get("package"), Kind.valueOf((String)request.get("kind")),
                (Long)request.get("observed"));
    }

    private static IllegalStateException limited(long ms) {
        return new IllegalStateException("操作限频，本步未执行。请在 " + ((ms + 999) / 1000)
                + " 秒后重新核对页面，勿自动重试 (retryAfterMs=" + ms + ")");
    }

    private static JSONArray reserve(JSONArray entries, String key, Kind kind, long observed, long now)
            throws JSONException, IOException {
        if (entries.length() % 3 != 0) throw new IOException();
        boolean read = kind == Kind.READ;
        long until = now, newer = Long.MAX_VALUE;
        int device = 0, local = 0, first = entries.length();
        for (int i = entries.length() - 3; i >= 0; i -= 3) {
            long at = entries.getLong(i);
            String app = entries.getString(i + 1);
            Kind previous = Kind.valueOf(entries.getString(i + 2));
            if (at < 0 || at > newer || !UUID.fromString(app).toString().equals(app)) throw new IOException();
            if (at > now) break; // Elapsed time restarted at boot.
            if (now - at >= 60_000) break;
            newer = at;
            first = i;
            if ((previous == Kind.READ) != read) continue;
            if (++device == (read ? 180 : 30)) until = Math.max(until, at + 60_000);
            boolean launching = kind == Kind.LAUNCH && previous == Kind.LAUNCH;
            if (!read) until = Math.max(until, at + (launching ? 5000 : 750));
            if (!key.equals(app)) continue;
            if (!read && observed >= 0 && observed <= at)
                throw new IllegalStateException("应用已有其他操作，请重新读取 screen");
            if (++local == (read ? 60 : 15)) until = Math.max(until, at + 60_000);
            until = Math.max(until, at + (read ? 250 : launching ? 30_000 : 3000));
        }
        if (until > now) throw limited(until - now);
        JSONArray next = new JSONArray();
        for (int i = first; i < entries.length(); i++) next.put(entries.get(i));
        return next.put(now).put(key).put(kind.name());
    }
}
