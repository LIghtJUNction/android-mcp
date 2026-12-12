package io.github.lightjunction.androidmcp.core.control;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

/** Shell-side policy check. Accessibility nodes alone cannot establish a window's secure flag. */
public final class FocusedWindow {
    private FocusedWindow() {}

    public static void requireOrdinary(String pkg) throws IOException, InterruptedException {
        Process process = new ProcessBuilder("/system/bin/dumpsys", "-t", "2", "window", "-a")
                .redirectErrorStream(true).start();
        try (BufferedReader in = new BufferedReader(
                new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8))) {
            if (!ordinary(in, pkg) || !process.waitFor(1, TimeUnit.SECONDS) || process.exitValue() != 0)
                throw new IllegalStateException("无法确认前台普通窗口，已停止无障碍操作");
        } finally {
            if (process.isAlive()) process.destroyForcibly();
        }
    }

    // Only inspect the current primary-display application window. Reject unknown dump formats.
    static boolean ordinary(BufferedReader in, String pkg) throws IOException {
        Pattern focus = Pattern.compile("mCurrentFocus=Window\\{[0-9a-fA-F]+ u0 " +
                Pattern.quote(pkg) + "/[a-zA-Z0-9_.$]+\\}");
        boolean primary = false, windows = false, inside = false, found = false;
        boolean top = false, display = false, flags = false, drawn = false, visible = false, application = false;
        String wanted = null;
        int size = 0;
        for (String line; (line = in.readLine()) != null; ) {
            size += line.length() + 1;
            if (size > 4 * 1024 * 1024) return false;
            String s = line.trim();
            if (s.startsWith("mTopFocusedDisplayId=")) {
                if (!s.equals("mTopFocusedDisplayId=0")) return false;
                top = true;
            }
            if (!windows) {
                if (s.startsWith("Display: mDisplayId="))
                    primary = s.equals("Display: mDisplayId=0") || s.startsWith("Display: mDisplayId=0 ");
                if (primary && s.startsWith("mCurrentFocus=")) {
                    if (wanted != null || !focus.matcher(s).matches()) return false;
                    wanted = s.substring(s.indexOf('=') + 1) + ":";
                }
                if (s.startsWith("WINDOW MANAGER WINDOWS ")) {
                    if (wanted == null) return false;
                    windows = true;
                }
                continue;
            }
            if (s.startsWith("Window #")) {
                inside = s.endsWith(" " + wanted);
                if (inside && found) return false;
                if (inside) found = true;
            }
            if (!inside) continue;
            if (s.startsWith("mDisplayId=")) display = s.startsWith("mDisplayId=0 ");
            if (s.startsWith("mAttrs=")) application = s.contains(" ty=BASE_APPLICATION ") || s.contains(" ty=APPLICATION ");
            if (s.startsWith("fl=")) {
                if (flags || s.contains("SECURE") || s.contains("NOT_TOUCHABLE")
                        || !s.substring(3).matches("[A-Z_0-9]+( [A-Z_0-9]+)*") || !s.matches(".*[A-Z_].*"))
                    return false;
                flags = true;
            }
            if (s.startsWith("mViewVisibility="))
                visible = s.startsWith("mViewVisibility=0x0 ") && s.contains("mHaveFrame=true") && s.contains("mObscured=false");
            if (s.contains("mDrawState=HAS_DRAWN") && s.contains("shown=true")) drawn = true;
        }
        return top && found && display && application && flags && visible && drawn;
    }
}
