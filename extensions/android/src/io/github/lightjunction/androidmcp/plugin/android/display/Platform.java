// SPDX-License-Identifier: MIT
package io.github.lightjunction.androidmcp.plugin.android.display;

import android.app.UiAutomation;
import android.content.Context;
import android.hardware.display.DisplayManager;
import android.hardware.display.VirtualDisplay;
import android.hardware.display.VirtualDisplayConfig;
import android.media.ImageReader;
import android.graphics.ImageFormat;
import android.graphics.PixelFormat;
import android.hardware.HardwareBuffer;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import android.view.Display;
import android.view.InputEvent;

import java.lang.reflect.Method;
import java.util.UUID;

/** Platform-only calls required by an Android shell process. No APK or account credentials. */
final class Platform implements AutoCloseable {
    final DisplayLayout layout;
    // DisplayManager.VIRTUAL_DISPLAY_FLAG_* on API 35/36. Display.FLAG_* uses different bits.
    private static final int DESTROY_CONTENT_ON_REMOVAL = 1 << 8;
    private static final int REQUEST = DisplayManager.VIRTUAL_DISPLAY_FLAG_PUBLIC
            | DisplayManager.VIRTUAL_DISPLAY_FLAG_OWN_CONTENT_ONLY
            | (1 << 6)   // SUPPORTS_TOUCH
            | (1 << 10)  // TRUSTED
            | (1 << 11)  // OWN_DISPLAY_GROUP
            | (1 << 13)  // TOUCH_FEEDBACK_DISABLED
            | (1 << 14)  // OWN_FOCUS
            | (1 << 16); // STEAL_TOP_FOCUS_DISABLED
    private static final int REQUIRED = (1 << 7) | (1 << 11) | (1 << 12);
    private final Method setDisplay = InputEvent.class.getMethod("setDisplayId", int.class);
    private final Method getDisplay = InputEvent.class.getMethod("getDisplayId");
    private ImageReader sink;

    private ImageReader idleSurface() {
        // Offscreen automation reads nodes, never pixels. Allow a native GPU layout.
        // Explicit tab comparisons still use a separate CPU-readable RGBA surface.
        try {
            return ImageReader.newInstance(layout.width(), layout.height(), ImageFormat.PRIVATE, 2,
                    HardwareBuffer.USAGE_GPU_SAMPLED_IMAGE);
        } catch (IllegalArgumentException | UnsupportedOperationException unsupported) {
            return ImageReader.newInstance(layout.width(), layout.height(), PixelFormat.RGBA_8888, 2);
        }
    }
    private final java.util.concurrent.atomic.AtomicBoolean rendered=new java.util.concurrent.atomic.AtomicBoolean();
    boolean consumeFrame(){return rendered.getAndSet(false);}
    private VirtualDisplay screen;
    static final Object AUTOMATION = DisplayHub.AUTOMATION;
    private volatile UiAutomation input;
    final int requestedFps;
    private final Context shell;
    final String session = UUID.randomUUID().toString();
    private PowerManager.WakeLock awake;
    private long renewAt;

    private final String targetPackage;

    Platform(Context context, boolean independent, String targetPackage, boolean preserveTask) throws Exception {
        this.shell = context;
        this.targetPackage = targetPackage;
        requestedFps = DisplayHub.reserve(targetPackage, this);
        if (requestedFps == 0)
            throw new BackgroundTools.Unavailable("skipped_busy", "目标应用已在其他副屏运行");
        try {
            DisplayManager manager = context.getSystemService(DisplayManager.class);
            android.graphics.Point pixels = new android.graphics.Point();
            Display builtIn = manager.getDisplay(Display.DEFAULT_DISPLAY);
            if (builtIn != null) builtIn.getRealSize(pixels);
            layout = DisplayLayout.portrait(pixels.x, pixels.y, requestedFps < 24);
            sink = idleSurface();
            sink.setOnImageAvailableListener(reader -> {
                try (android.media.Image ignored = reader.acquireLatestImage()) {
                    // A callback alone does not mean the producer actually delivered a frame.
                    if (ignored!=null) rendered.set(true);
                } catch (IllegalStateException closed) { /* released during callback */ }
            }, new Handler(Looper.getMainLooper()));
            // Only for an independently authorized secondary display group. Never
            // dismiss keyguard, change settings or inject a wake event on display 0.
            final int flags = REQUEST | (independent ? 1 << 12 : 0)
                    | (preserveTask ? 0 : DESTROY_CONTENT_ON_REMOVAL);
            screen = manager.createVirtualDisplay(
                    new VirtualDisplayConfig.Builder("Android MCP " + targetPackage, layout.width(), layout.height(), layout.densityDpi())
                            .setFlags(flags).setRequestedRefreshRate(requestedFps)
                            .setSurface(sink.getSurface()).build());
            int target = id();
            if (independent && (screen.getDisplay().getFlags() & (1 << 9)) == 0)
                throw new IllegalStateException("系统未授权独立显示组");
            if (independent) {
                Context secondary = context.createDisplayContext(screen.getDisplay());
                // Always specify our own display group. A global wake lock could
                // keep the owner's physical screen awake.
                awake = (PowerManager.WakeLock) PowerManager.class.getMethod("newWakeLock",
                        int.class, String.class, int.class).invoke(secondary.getSystemService(PowerManager.class),
                        PowerManager.SCREEN_DIM_WAKE_LOCK, "android-mcp:virtual", target);
                awake.setReferenceCounted(false);
                sustain();
            }
            synchronized (AUTOMATION) { ui(); }
            if (target != id()) throw new IllegalStateException("虚拟屏已移除");
        } catch (Exception | Error e) {
            close();
            throw e;
        }
    }

    void sustain() {
        if (awake != null && SystemClock.elapsedRealtime() >= renewAt) {
            id();
            awake.acquire(330_000);
            renewAt = SystemClock.elapsedRealtime() + 20_000;
        }
    }

    UiAutomation ui() {
        if (!Thread.holdsLock(AUTOMATION)) throw new IllegalStateException("副屏操作未同步");
        id();
        input = null;
        return input = DisplayHub.select(shell, this, targetPackage, true);
    }

    private Display validDisplay() {
        Display d = screen == null ? null : screen.getDisplay();
        return d != null && d.getDisplayId() > 0 && d.isValid() && (d.getFlags() & REQUIRED) == REQUIRED ? d : null;
    }

    boolean valid() { return validDisplay() != null; }

    int id() {
        Display d = validDisplay();
        if (d == null) throw new IllegalStateException("系统没有提供独立焦点的虚拟屏，操作已停止");
        return d.getDisplayId();
    }

    boolean connected() { return input != null; }

    // The driver monitor pins our display and connection for the whole gesture.
    // Input is addressed explicitly, independently of the accessibility query profile.
    void inject(InputEvent event, int displayId) throws Exception {
        UiAutomation automation = input;
        if (automation == null || id() != displayId)
            throw new IllegalStateException("虚拟屏已变化");
        setDisplay.invoke(event, displayId);
        if (!Integer.valueOf(displayId).equals(getDisplay.invoke(event))
                || !automation.injectInputEvent(event, true))
            throw new IllegalStateException("副屏输入未确认，请先读取 screen");
    }

    void detach() {
        synchronized (AUTOMATION) {
            input = null;
            DisplayHub.detach(this);
        }
    }

    // The handoff client releases its binder reference on return. Keep our own
    // handle to restore the preview after a short local label comparison.
    private android.view.Surface viewer;
    synchronized void preview(android.view.Surface output) {
        if(viewer!=null){viewer.release();viewer=null;}
        if(closed)return;
        if(output!=null){
            android.os.Parcel parcel=android.os.Parcel.obtain();
            try {
                output.writeToParcel(parcel,0);
                parcel.setDataPosition(0);
                viewer=android.view.Surface.CREATOR.createFromParcel(parcel);
            } finally {parcel.recycle();}
        }
        restorePreview();
    }
    void restorePreview(){surface(viewer!=null&&viewer.isValid()?viewer:null);}
    void surface(android.view.Surface output) {
        if (screen != null && sink != null) screen.setSurface(output == null ? sink.getSurface() : output);
    }

    @Override public synchronized void close() {
        if (closed) return;
        closed = true;
        if(viewer!=null){viewer.release();viewer=null;}
        detach();
        try {
            try {
                if (awake != null && awake.isHeld()) awake.release();
            } finally {
                awake = null;
                if (screen != null) screen.release();
            }
        } finally {
            screen = null;
            DisplayHub.release(targetPackage, this);
            if (sink != null) sink.close();
            sink = null;
        }
    }

    private boolean closed;
}
