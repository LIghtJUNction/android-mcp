package io.github.lightjunction.androidmcp.core;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/** The APK is the trust boundary. No module paths, parameters or URLs come from RPC. */
final class KernelBundle {
    private static final Pattern GKI = Pattern.compile(
            "(\\d+\\.\\d+)\\.\\d+(?:-(?:4|16|64)k)?-(android\\d+)-(\\d+)(?:[+]|[-+][A-Za-z0-9._+-]+)?");
    static final int ABI = 1;
    private static final String ROOT = "assets/amcp-kernel/" + ABI + "/";
    private static final String SESSION = "amcp_session.ko", BROKER = "amcp_broker.ko";
    private static final int MAX = 16 * 1024 * 1024;

    static String directory(String release, String machine, long pageSize) {
        Matcher match = GKI.matcher(release);
        if (!machine.equals("aarch64") || !match.matches()
                || release.contains("-4k-android") && pageSize != 4096
                || release.contains("-16k-android") && pageSize != 16384
                || release.contains("-64k-android") && pageSize != 65536
                || (pageSize != 4096 && pageSize != 16384 && pageSize != 65536))
            throw new IllegalStateException("不支持此内核、架构或页大小");
        return ROOT + match.group(1) + "-" + match.group(2) + "-" + match.group(3)
                + "/arm64-" + pageSize + "/";
    }

    private static byte[] read(ZipFile apk, String path, int max) throws IOException {
        ZipEntry file = apk.getEntry(path);
        if (file == null || file.getSize() <= 0 || file.getSize() > max)
            throw new IOException("缺少匹配的内核模块或文件长度异常 " + path);
        try (InputStream in = apk.getInputStream(file)) {
            ByteArrayOutputStream out = new ByteArrayOutputStream((int) file.getSize());
            byte[] buffer = new byte[8192];
            for (int n; (n = in.read(buffer)) != -1; ) {
                if (out.size() + n > file.getSize()) throw new IOException("内核模块长度异常");
                out.write(buffer, 0, n);
            }
            if (out.size() != file.getSize()) throw new IOException("内核模块不完整");
            return out.toByteArray();
        }
    }

    static String digest(byte[] image) {
        try {
            StringBuilder hash = new StringBuilder(64);
            for (byte b : MessageDigest.getInstance("SHA-256").digest(image)) {
                hash.append(Character.forDigit((b & 255) >>> 4, 16));
                hash.append(Character.forDigit(b & 15, 16));
            }
            return hash.toString();
        } catch (NoSuchAlgorithmException impossible) { throw new AssertionError(impossible); }
    }

    private static void checked(ZipFile apk, String path, String hash) throws IOException {
        byte[] image = read(apk, path, MAX);
        if (image.length < 64 || image[0] != 127 || image[1] != 'E' || image[2] != 'L'
                || image[3] != 'F' || image[4] != 2 || image[5] != 1 || image[16] != 1
                || image[17] != 0 || (image[18] & 255) != 183 || image[19] != 0
                || !digest(image).equals(hash))
            throw new IOException("内核模块架构或校验值不符 " + path);
    }

    static void verify(ZipFile apk, String directory) throws IOException {
        String index = new String(read(apk, directory + "sha256", 130), StandardCharsets.US_ASCII);
        if (!index.matches("[0-9a-f]{64}\n[0-9a-f]{64}\n"))
            throw new IOException("模块清单无效");
        checked(apk, directory + SESSION, index.substring(0,64));
        checked(apk, directory + BROKER, index.substring(65,129));
    }

    private KernelBundle() {}
}
