package io.github.lightjunction.androidmcp.sensors;

import android.companion.virtualcamera.IVirtualCameraCallback;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.SurfaceTexture;
import android.media.MediaPlayer;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.SystemClock;
import android.view.Surface;
import java.util.concurrent.atomic.AtomicBoolean;
import org.json.JSONException;
import org.json.JSONObject;

/** Binder callbacks never wait on the consumer or a network decoder. Keep only the newest input. */
final class CameraPipe extends IVirtualCameraCallback.Stub implements AutoCloseable {
    private final Context shell;
    private final HandlerThread thread = new HandlerThread("android-mcp-camera");
    private final Handler handler;
    private final AtomicBoolean pending = new AtomicBoolean();
    private volatile CameraSource source;
    private volatile boolean stopped;
    private volatile String state = "waiting";
    private volatile long rendered;
    private volatile int streamId = -1;
    private CameraSource loaded;
    private Surface output, input;
    private CameraRenderer renderer;
    private MediaPlayer player;
    private SurfaceTexture texture;
    private int width,height,outputWidth,outputHeight;
    private boolean ready,prepared;
    private final long interval;
    private volatile long lastDraw;

    CameraPipe(Context shell,CameraSource initial,int fps) {
        this.shell = shell;
        source = initial;
        interval = 1000/fps;
        thread.start();
        handler = new Handler(thread.getLooper());
    }

    String type() { return source.type; }

    JSONObject describe(JSONObject data) throws JSONException {
        return data.put("sourceType",source.type).put("state",state)
                .put("framesRendered",rendered).put("streamOpen",streamId>=0);
    }

    void replace(CameraSource next) {
        source = next;
        state = streamId<0 ? "waiting" : "switching";
        request();
    }

    @Override public synchronized void onStreamConfigured(int id,Surface surface,int w,int h,int format) {
        if (surface == null) return;
        if (stopped || !handler.post(() -> {
            releaseStream();
            if (stopped) { surface.release(); return; }
            output = surface;
            streamId = id;
            try {
                outputWidth=w;
                outputHeight=h;
                renderer = new CameraRenderer(surface,w,h);
                draw();
            } catch (RuntimeException error) { fail("render_error"); }
        })) surface.release();
    }

    @Override public void onProcessCaptureRequest(int id,int frame) {
        if (id == streamId) request();
    }

    @Override public void onStreamClosed(int id) {
        handler.post(() -> {
            if (streamId == id) { releaseStream(); state = "waiting"; }
        });
    }

    private void request() {
        if (!stopped && streamId>=0 && pending.compareAndSet(false,true))
            handler.postAtTime(() -> {
                pending.set(false);
                draw();
            },lastDraw+interval);
    }

    private void draw() {
        if (stopped || renderer==null) return;
        try {
            CameraSource next = source;
            if (loaded != next) {
                releaseInput();
                loaded = next;
                state = "loading";
                if (next.bitmap != null || "bars".equals(next.type)) {
                    Bitmap image = next.bitmap;
                    if (image == null) image = Bitmap.createBitmap(new int[]{
                        0xffffffff,0xffffff00,0xff00ffff,0xff00ff00,0xffff00ff,0xffff0000,0xff0000ff,0xff000000
                    },8,1,Bitmap.Config.ARGB_8888);
                    width = image.getWidth();
                    height = image.getHeight();
                    // Colour bars should span the frame at any aspect ratio.
                    if (next.bitmap == null) { width = outputWidth; height = outputHeight; }
                    renderer.upload(image);
                    ready = true;
                } else if ("push".equals(next.type)) state = "waiting_frame";
                else play(next);
            }
            if (!ready || loaded != source) return;
            renderer.draw(texture,width,height);
            rendered++;
            lastDraw = SystemClock.uptimeMillis();
            state = "streaming";
        } catch (Exception error) { fail("decode_or_render_error"); }
    }

    private void play(CameraSource next) throws Exception {
        texture = renderer.decoder();
        texture.setOnFrameAvailableListener(t -> {
            if (stopped || t != texture || loaded != source) return;
            try {
                t.updateTexImage();
                ready = width>0 && height>0;
                if (ready) request();
            } catch (RuntimeException e) { fail("decode_error"); }
        },handler);
        input = new Surface(texture);
        MediaPlayer p = new MediaPlayer();
        player = p;
        p.setSurface(input);
        p.setVolume(0,0);
        p.setLooping(next.loop);
        p.setOnVideoSizeChangedListener((v,w,h) -> {
            if (v == player && w>0 && h>0) { width=w; height=h; }
        });
        p.setOnPreparedListener(v -> {
            if (player != v || loaded != source || stopped) return;
            try {
                width=v.getVideoWidth();
                height=v.getVideoHeight();
                v.start();
                prepared=true;
            } catch (RuntimeException e) { fail("decode_error"); }
        });
        p.setOnCompletionListener(v -> { if (player==v) fail("ended"); });
        p.setOnErrorListener((v,what,extra) -> {
            // Android can report an unsupported subtitle scan immediately after preparation
            // even when video decoding succeeds. Require a real video frame before success.
            boolean scan = prepared && !ready && what==MediaPlayer.MEDIA_ERROR_UNKNOWN
                    && extra==MediaPlayer.MEDIA_ERROR_UNSUPPORTED;
            if (v==player && !scan) fail("decode_error");
            return true;
        });
        next.configure(shell,p);
        p.prepareAsync();
        handler.postDelayed(() -> {
            if (player==p && !ready) fail("no_video_frame");
        },15000);
    }

    private void fail(String reason) {
        releaseInput();
        state = reason;
    }

    private void releaseInput() {
        ready = prepared = false;
        width = height = 0;
        if (player != null) { player.release(); player=null; }
        if (input != null) { input.release(); input=null; }
        if (texture != null) {
            texture.setOnFrameAvailableListener(null);
            texture.release();
            texture=null;
        }
    }

    private void releaseStream() {
        streamId = -1;
        releaseInput();
        loaded = null;
        if (renderer != null) { renderer.close(); renderer=null; }
        if (output != null) { output.release(); output=null; }
    }

    @Override public synchronized void close() {
        stopped = true;
        handler.post(this::releaseStream);
        thread.quitSafely();
    }
}
