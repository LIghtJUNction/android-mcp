package io.github.lightjunction.androidmcp.core.control;

import android.content.Context;
import android.graphics.SurfaceTexture;
import android.graphics.Rect;
import android.graphics.Bitmap;
import android.os.Handler;
import android.view.PixelCopy;
import java.util.function.Consumer;
import android.os.Bundle;
import android.view.Display;
import android.view.Surface;
import android.view.TextureView;
import io.github.lightjunction.androidmcp.core.DeviceState;
import java.util.ArrayList;
import java.util.UUID;

/** The secure local window composites this texture with its own transform. In
 * particular it cannot keep a separate SurfaceView crop from before PiP. */
final class PreviewSurface extends TextureView implements TextureView.SurfaceTextureListener {
    private static final ArrayList<PreviewSurface> live = new ArrayList<>();
    private final int id;
    final PreviewSize source;

    private static PreviewSize source(Context context,int displayId) {
        // Read the exact virtual display, not the phone or the current PiP window.
        Display display=context.getSystemService(android.hardware.display.DisplayManager.class)
                .getDisplay(displayId);
        if (display!=null && display.isValid()) {
            android.graphics.Point size=new android.graphics.Point();
            display.getRealSize(size);
            if (size.x>0 && size.y>0) return new PreviewSize(size.x,size.y);
        }
        return PreviewSize.DEFAULT;
    }
    private final long generation;
    private final String mode;
    private String ticket;
    private Surface surface;
    private int width, height;
    private volatile boolean drawn;

    PreviewSurface(Context context, int displayId, long generation, String mode) {
        super(context);
        if (displayId <= 0) throw new IllegalArgumentException("需要活动副屏");
        id = displayId;
        source = source(context,displayId);
        this.generation = generation;
        this.mode = mode;
        // Only the visible local viewer requests this. No global timeout change.
        setKeepScreenOn(true);
        setFocusable(false);
        setClickable(false);
        setContentDescription(io.github.lightjunction.androidmcp.core.Ui.of(context)
                .t("副屏实时预览，只读","副螢幕即時預覽，唯讀","Read-only live preview"));
        setSurfaceTextureListener(this);
    }

    @Override public void onSurfaceTextureAvailable(SurfaceTexture texture,int w,int h) {
        if (getDisplay() == null || getDisplay().getDisplayId() != Display.DEFAULT_DISPLAY) return;
        texture.setDefaultBufferSize(source.width(),source.height());
        synchronized (live) {
            width = w; height = h;
            drawn = false;
            surface = new Surface(texture);
            ticket = UUID.randomUUID().toString();
            live.add(this);
        }
    }

    @Override public void onSurfaceTextureSizeChanged(SurfaceTexture texture,int w,int h) {
        texture.setDefaultBufferSize(source.width(),source.height());
        synchronized (live) { width = w; height = h; }
    }

    @Override public void onSurfaceTextureUpdated(SurfaceTexture texture) { drawn = true; }

    @Override public boolean onSurfaceTextureDestroyed(SurfaceTexture texture) {
        synchronized (live) {
            drawn = false;
            live.remove(this);
            if (surface != null) surface.release();
            surface = null;
        }
        return true;
    }

    // Only the local interactive panel can initiate this. Read the middle of
    // its own top bar, never another window or the phone screen.
    static final int BAND_WIDTH = 480, BAND_HEIGHT = 144;

    private boolean visibleBand() {
        Rect visible = new Rect();
        return "panel".equals(mode) && drawn && isAvailable() && isShown() && hasWindowFocus()
                && surface != null && surface.isValid() && getLocalVisibleRect(visible)
                && visible.contains(0,0,getWidth(),(getWidth()+4)/5);
    }

    void copyTitle(Consumer<int[]> result) {
        if (!visibleBand()) { result.accept(null); return; }
        String sourceTicket = ticket;
        Bitmap bitmap = Bitmap.createBitmap(BAND_WIDTH,BAND_HEIGHT,Bitmap.Config.ARGB_8888);
        int margin=source.width()/6;
        Rect band = new Rect(margin,0,source.width()-margin,source.width()/5);
        try {
            PixelCopy.request(surface,band,bitmap,status -> {
                int[] data = null;
                try {
                    if (status == PixelCopy.SUCCESS && sourceTicket.equals(ticket) && visibleBand()) {
                        data = new int[BAND_WIDTH * BAND_HEIGHT];
                        bitmap.getPixels(data,0,BAND_WIDTH,0,0,BAND_WIDTH,BAND_HEIGHT);
                    }
                } finally { bitmap.recycle(); }
                result.accept(data);
            },new Handler(getContext().getMainLooper()));
        } catch (IllegalArgumentException | IllegalStateException unavailable) {
            bitmap.recycle();
            result.accept(null);
        }
    }

    static void supply(Context c, Bundle result, int id, String previous) {
        if (id <= 0 || !DeviceState.interactive(c)) return;
        synchronized (live) {
            long generation = result.getLong("previewGeneration",-1);
            for (int i = live.size()-1; i >= 0; i--) {
                PreviewSurface view = live.get(i);
                if (view.id != id || view.generation != generation || view.surface == null
                        || !view.surface.isValid()) continue;
                result.putString("ticket",view.ticket);
                result.putString("viewer",view.mode);
                result.putInt("width",view.width);
                result.putInt("height",view.height);
                result.putBoolean("drawn",view.drawn);
                if (!previous.equals(view.ticket)) result.putParcelable("surface",view.surface);
                return;
            }
        }
    }
}
