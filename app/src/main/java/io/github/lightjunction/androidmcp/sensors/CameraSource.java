package io.github.lightjunction.androidmcp.sensors;

import android.content.Context;
import android.content.res.AssetFileDescriptor;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.media.MediaPlayer;
import android.net.Uri;
import android.os.Binder;
import android.os.IBinder;
import android.os.ParcelFileDescriptor;
import java.io.File;
import java.io.IOException;
import java.net.URI;
import java.util.Base64;
import java.util.Locale;
import org.json.JSONObject;

/** Only keep the source in memory. Do not put URLs, provider paths or frames into status/errors. */
final class CameraSource {
    final String type;
    final boolean loop;
    final Bitmap bitmap;
    private final String address;

    private CameraSource(String type, String address, Bitmap image, boolean loop) {
        this.type = type;
        this.address = address;
        this.bitmap = image;
        this.loop = loop;
    }

    static String classify(String raw) {
        if ("push".equals(raw) || "bars".equals(raw)) return raw;
        if (raw.startsWith("/")) return "file";
        try {
            URI uri = URI.create(raw);
            if (uri.getUserInfo() == null && uri.getFragment() == null && uri.getHost() != null
                    && uri.getPort() <= 65535 && uri.getPort() != 0) {
                if ("content".equals(uri.getScheme()) && "media".equals(uri.getAuthority())
                        && uri.getPath().matches("/(external|external_primary)/(images|video)/media/[0-9]+"))
                    return "media";
                if ("https".equals(uri.getScheme()) || "http".equals(uri.getScheme())
                        || "rtsp".equals(uri.getScheme())) return "stream";
            }
            if ("file".equals(uri.getScheme()) && uri.getAuthority() == null
                    && uri.getQuery() == null && uri.getFragment() == null && uri.getPath().startsWith("/"))
                return "file";
        } catch (RuntimeException invalid) { /* uniform error below */ }
        throw new IllegalArgumentException("请使用共享媒体路径、MediaStore URI、HTTP(S)/RTSP、bars 或 push");
    }

    static CameraSource open(Context shell, JSONObject args) {
        String raw = args.optString("source");
        String kind = classify(raw);
        boolean loop = args.optBoolean("loop",true);
        if ("bars".equals(kind) || "push".equals(kind)) return new CameraSource(kind,null,null,false);
        if ("stream".equals(kind)) return new CameraSource(kind,raw,null,loop);
        try {
            if (kind.equals("file")) {
                File file = raw.startsWith("/") ? new File(raw) : new File(URI.create(raw));
                String canonical = file.getCanonicalPath();
                if (!canonical.startsWith("/storage/emulated/0/") || !file.isFile()
                        || !canonical.toLowerCase(Locale.ROOT).matches(".*\\.(mp4|m4v|mov|webm|mkv|3gp|ts|jpg|jpeg|png|webp|heic|avif|bmp|gif)$"))
                    throw new IOException();
                raw = canonical;
            }
            boolean image = kind.equals("media") ? raw.contains("/images/") :
                    raw.toLowerCase(Locale.ROOT).matches(".*\\.(jpg|jpeg|png|webp|heic|avif|bmp|gif)$");
            try (AssetFileDescriptor fd = descriptor(shell,raw)) {
                if (!image) return new CameraSource("video",raw,null,loop);
                BitmapFactory.Options o = new BitmapFactory.Options();
                o.inJustDecodeBounds = true;
                try (var stream = fd.createInputStream()) { BitmapFactory.decodeStream(stream,null,o); }
                sample(o);
                try (AssetFileDescriptor again = descriptor(shell,raw); var stream = again.createInputStream()) {
                    Bitmap bitmap = BitmapFactory.decodeStream(stream,null,o);
                    if (bitmap == null) throw new IOException();
                    return new CameraSource("image",null,bitmap,false);
                }
            }
        } catch (Exception error) {
            throw new IllegalArgumentException("无法读取共享存储中的图片或视频，请检查文件、格式和权限");
        }
    }

    private static AssetFileDescriptor descriptor(Context shell,String address) throws IOException {
        if (address.startsWith("/")) return new AssetFileDescriptor(
                ParcelFileDescriptor.open(new File(address),ParcelFileDescriptor.MODE_READ_ONLY),
                0,AssetFileDescriptor.UNKNOWN_LENGTH);
        // app_process is not an ActivityManager application. Use a shell provider handle
        // for MediaStore, releasing the reference as soon as the descriptor is duplicated.
        try {
            Class<?> am = Class.forName("android.app.IActivityManager");
            Object manager = android.app.ActivityManager.class.getMethod("getService").invoke(null);
            IBinder handle = new Binder();
            var acquire = am.getMethod("getContentProviderExternal",String.class,int.class,IBinder.class,String.class);
            var release = am.getMethod("removeContentProviderExternalAsUser",String.class,IBinder.class,int.class);
            Object holder = acquire.invoke(manager,"media",0,handle,"android-mcp");
            if (holder == null) throw new IOException();
            try {
                Object provider = holder.getClass().getField("provider").get(holder);
                var open = Class.forName("android.content.IContentProvider").getMethod("openAssetFile",
                        android.content.AttributionSource.class,Uri.class,String.class,Class.forName("android.os.ICancellationSignal"));
                var file = (AssetFileDescriptor)open.invoke(provider,shell.getAttributionSource(),Uri.parse(address),"r",null);
                if (file == null) throw new IOException();
                return file;
            } finally { release.invoke(manager,"media",handle,0); }
        } catch (ReflectiveOperationException unavailable) { throw new IOException(); }
    }

    void configure(Context shell, MediaPlayer player) throws IOException {
        if (type.equals("stream")) player.setDataSource(address);
        else try (AssetFileDescriptor fd = descriptor(shell,address)) { player.setDataSource(fd); }
    }

    private static void sample(BitmapFactory.Options options) {
        if (options.outWidth < 1 || options.outHeight < 1 || options.outWidth > 16384 || options.outHeight > 16384)
            throw new IllegalArgumentException("无法识别图片或像素尺寸过大");
        options.inJustDecodeBounds = false;
        options.inSampleSize = 1;
        while (Math.max(options.outWidth,options.outHeight)/options.inSampleSize > 2048)
            options.inSampleSize *= 2;
    }

    static byte[] bytes(String data) {
        try {
            if (data.length() > 240000 || data.length()%4 != 0) throw new IllegalArgumentException();
            byte[] b = Base64.getDecoder().decode(data);
            if (b.length >= 8 && (b[0] == (byte)0xff && b[1] == (byte)0xd8 && b[2] == (byte)0xff
                    || b[0] == (byte)0x89 && b[1]=='P' && b[2]=='N' && b[3]=='G'
                    && b[4]==13 && b[5]==10 && b[6]==26 && b[7]==10)) return b;
        } catch (IllegalArgumentException invalid) { /* omit input */ }
        throw new IllegalArgumentException("需要 JPEG 或 PNG 的标准 Base64");
    }

    static CameraSource frame(String data) {
        byte[] bytes = bytes(data);
        BitmapFactory.Options o = new BitmapFactory.Options();
        o.inJustDecodeBounds = true;
        BitmapFactory.decodeByteArray(bytes,0,bytes.length,o);
        sample(o);
        Bitmap bitmap = BitmapFactory.decodeByteArray(bytes,0,bytes.length,o);
        if (bitmap == null) throw new IllegalArgumentException("图像解码失败");
        return new CameraSource("push",null,bitmap,false);
    }
}
