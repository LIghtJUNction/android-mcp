package io.github.lightjunction.androidmcp.core;

import java.io.*;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.regex.*;
import java.util.zip.*;
import org.json.JSONArray;
import org.json.JSONObject;

/** Reads a single plugin entirely in memory. Its identity is the digest of the original ZIP. */
final class PluginArchive {
    private static final int ZIP_LIMIT = 8 << 20, DEX_LIMIT = 12 << 20, META_LIMIT = 16 << 10;
    private final byte[] bytes, dex;
    private final String record;

    private PluginArchive(byte[] bytes, byte[] dex, JSONObject record) {
        this.bytes = bytes;
        this.dex = dex;
        this.record = record.toString();
    }

    byte[] bytes() { return bytes; }
    byte[] dex() { return dex; }
    JSONObject record() throws org.json.JSONException { return new JSONObject(record); }

    private static void require(boolean ok) {
        if (!ok) throw new IllegalArgumentException("Invalid plugin archive");
    }

    private static byte[] bounded(InputStream stream, int max) throws IOException {
        ByteArrayOutputStream result = new ByteArrayOutputStream();
        byte[] block = new byte[16384];
        for (int n; (n = stream.read(block)) != -1;) {
            require(result.size() + n <= max);
            result.write(block, 0, n);
        }
        return result.toByteArray();
    }

    static PluginArchive read(InputStream stream) throws Exception {
        byte[] bytes = bounded(stream, ZIP_LIMIT), manifest = null, dex = null, config = null;
        ZipEntry[] entries = new ZipEntry[3];
        int count = 0;
        try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(bytes))) {
            for (ZipEntry e; (e = zip.getNextEntry()) != null;) {
                require(count < entries.length);
                entries[count++] = e;
                if ("plugin.json".equals(e.getName()) && manifest == null) manifest = bounded(zip, META_LIMIT);
                else if ("classes.dex".equals(e.getName()) && dex == null) dex = bounded(zip, DEX_LIMIT);
                else if ("config.json".equals(e.getName()) && config == null) config = bounded(zip, PluginConfig.LIMIT);
                else throw new IllegalArgumentException("Unexpected or duplicate plugin entry");
            }
        }
        require(manifest != null && dex != null);
        checkDirectory(bytes, Arrays.copyOf(entries, count));
        checkDex(dex);
        JSONObject meta = parse(manifest);
        String pkg = meta.getString("package"), group = meta.getString("group"), digest = hash(bytes);
        Plugins.Spec.parse(pkg + ":" + digest + ":" + group);
        require(meta.get("apiVersion").equals(1L) && meta.get("versionCode") instanceof Long
                && meta.get("versionName") instanceof String
                && meta.getString("versionName").matches("[A-Za-z0-9][A-Za-z0-9._+-]{0,63}")
                && hash(dex).equals(meta.get("dexSha256")));
        if (config != null) meta.put("configSchema", PluginConfig.parse(config));
        meta.put("settingsRevision", 0L).put("settings",
                new JSONObject().put("disabledTools", new JSONArray()).put("values", new JSONObject()));
        return new PluginArchive(bytes, dex, meta.put("sha256", digest).put("enabled", true).put("format", "zip"));
    }

    // A flat, fixed schema rejects repeated keys and avoids platform-specific JSON coercions.
    private static final Pattern FIELD = Pattern.compile(
            "\\s*\"([A-Za-z0-9]{1,24})\"\\s*:\\s*(?:\"([A-Za-z0-9_.+-]{1,255})\"|([1-9][0-9]{0,17}))\\s*([,}])");
    private static JSONObject parse(byte[] input) throws Exception {
        String text = StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(input)).toString().trim();
        require(text.startsWith("{"));
        Matcher m = FIELD.matcher(text);
        JSONObject result = new JSONObject();
        int p = 1;
        for (int i = 0; i < 7; i++) {
            require(m.region(p, text.length()).lookingAt() && !result.has(m.group(1)));
            result.put(m.group(1), m.group(2) != null ? m.group(2) : Long.valueOf(m.group(3)));
            p = m.end();
            if (m.group(4).equals("}")) break;
        }
        require(p == text.length() && text.endsWith("}"));
        for (String key : java.util.List.of("group","package","versionCode","versionName","dexSha256","apiVersion"))
            require(result.has(key));
        if (result.length() == 7) {
            require(result.opt("targetPackage") instanceof String target
                    && target.matches("[a-zA-Z][a-zA-Z0-9_]*(?:[.][a-zA-Z][a-zA-Z0-9_]*)+"));
        }
        return result;
    }

    private static String hash(byte[] data) throws Exception {
        StringBuilder hex = new StringBuilder(64);
        for (byte b : MessageDigest.getInstance("SHA-256").digest(data))
            hex.append(Character.forDigit((b & 255) >>> 4, 16)).append(Character.forDigit(b & 15, 16));
        return hex.toString();
    }

    private static void checkDex(byte[] data) throws Exception {
        require(data.length >= 112);
        ByteBuffer b = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN);
        String magic = new String(data, 0, 7, StandardCharsets.US_ASCII);
        require(magic.matches("dex\\n0(35|37|38|39|40|41)") && data[7] == 0);
        int header = magic.endsWith("41") ? 120 : 112;
        require(data.length >= header && b.getInt(32) == data.length && b.getInt(36) == header
                && b.getInt(40) == 0x12345678);
        if (header == 120) require(b.getInt(112) == data.length && b.getInt(116) == 0);
        Adler32 adler = new Adler32();
        adler.update(data, 12, data.length - 12);
        MessageDigest sha = MessageDigest.getInstance("SHA-1");
        sha.update(data, 32, data.length - 32);
        require(b.getInt(8) == (int)adler.getValue()
                && Arrays.equals(sha.digest(), Arrays.copyOfRange(data, 12, 32)));
    }

    private static int u16(ByteBuffer b, int p) { return b.getShort(p) & 65535; }

    // ZipInputStream stops at the central directory. Cross-check it against the local records
    // so truncated files, alternate names and additional hidden members fail before approval.
    private static void checkDirectory(byte[] bytes, ZipEntry[] entries) {
        ByteBuffer b = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN);
        int end = bytes.length - 22;
        require(end >= 0 && b.getInt(end) == 0x06054b50 && b.getInt(end+4) == 0
                && u16(b,end+8) == entries.length && u16(b,end+10) == entries.length && u16(b,end+20) == 0);
        int start = b.getInt(end+16), pos = start, local = 0;
        require(start >= 0 && start <= end && b.getInt(end+12) == end - start);
        for (ZipEntry e : entries) {
            require(pos + 46 <= end && local + 30 <= start
                    && b.getInt(pos) == 0x02014b50 && b.getInt(local) == 0x04034b50);
            int flags = u16(b,pos+8), len = u16(b,pos+28);
            require((flags & ~0x80e) == 0 && flags == u16(b,local+6)
                    && u16(b,pos+10) == e.getMethod() && b.getInt(pos+16) == (int)e.getCrc()
                    && b.getInt(pos+20) == e.getCompressedSize() && b.getInt(pos+24) == e.getSize()
                    && u16(b,pos+34) == 0 && b.getInt(pos+42) == local
                    && len == e.getName().length() && len == u16(b,local+26) && pos + 46 + len <= end
                    && e.getName().equals(new String(bytes,pos+46,len,StandardCharsets.US_ASCII)));
            local += 30 + len + u16(b,local+28) + (int)e.getCompressedSize();
            if ((flags & 8) != 0) {
                require(local + 12 <= start);
                local += b.getInt(local) == 0x08074b50 ? 16 : 12;
            }
            pos += 46 + len + u16(b,pos+30) + u16(b,pos+32);
        }
        require(pos == end && local == start);
    }
}
