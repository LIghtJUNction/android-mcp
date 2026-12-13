package io.github.lightjunction.androidmcp.core;

import java.io.*;
import java.nio.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;
import java.util.zip.*;
import org.json.JSONObject;

public final class PluginArchiveTest {
    private static byte[] dex(int length) throws Exception {
        ByteBuffer b = ByteBuffer.allocate(length).order(ByteOrder.LITTLE_ENDIAN);
        b.put("dex\n039\0".getBytes(StandardCharsets.US_ASCII));
        b.putInt(32, length).putInt(36, 112).putInt(40, 0x12345678);
        MessageDigest hash = MessageDigest.getInstance("SHA-1");
        hash.update(b.array(), 32, length-32);
        b.position(12).put(hash.digest());
        Adler32 checksum = new Adler32();
        checksum.update(b.array(), 12, length-12);
        b.putInt(8, (int)checksum.getValue());
        return b.array();
    }

    private static String digest(byte[] data) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(data));
    }

    private static String meta(byte[] data) throws Exception {
        return """
                {"package":"example.plugin", "group":"demo", "versionCode":5,
                "versionName":"1.2.0", "apiVersion":1, "dexSha256":"%s"}
                """.formatted(digest(data));
    }

    private static byte[] zip(String json, byte[] dex, String... names) throws Exception {
        var result = new ByteArrayOutputStream();
        try (ZipOutputStream out = new ZipOutputStream(result)) {
            for (String name : names.length == 0 ? new String[]{"plugin.json","classes.dex"} : names) {
                out.putNextEntry(new ZipEntry(name));
                out.write(name.equals("plugin.json") ? json.getBytes(StandardCharsets.UTF_8) : dex);
                out.closeEntry();
            }
        }
        return result.toByteArray();
    }

    private static void reject(byte[] archive) throws Exception {
        try {
            PluginArchive.read(new ByteArrayInputStream(archive));
            throw new AssertionError("Invalid plugin accepted");
        } catch (IOException | IllegalArgumentException | org.json.JSONException expected) {}
    }

    public static void main(String[] args) throws Exception {
        byte[] dex = dex(112);
        String json = meta(dex);
        byte[] good = zip(json,dex);
        var archive = PluginArchive.read(new ByteArrayInputStream(good));
        JSONObject record = archive.record();
        if (!Arrays.equals(archive.bytes(), good) || !Arrays.equals(archive.dex(), dex)
                || !digest(good).equals(record.getString("sha256"))
                || !record.getBoolean("enabled") || !"zip".equals(record.getString("format"))
                || record.getLong("versionCode") != 5 || record.getInt("apiVersion") != 1
                || !"demo".equals(record.getString("group")))
            throw new AssertionError("Incorrect trust record");
        PluginArchive.read(new ByteArrayInputStream(zip(json, dex, "classes.dex", "plugin.json")));

        String target="\"targetPackage\":\"demo.client\"";
        String scoped=json.replace("{","{"+target+",");
        var scopedRecord=PluginArchive.read(new ByteArrayInputStream(zip(scoped,dex))).record();
        if(!"demo.client".equals(scopedRecord.getString("targetPackage"))) throw new AssertionError();
        reject(zip(scoped.replace("demo.client","any"),dex));
        reject(zip(scoped.replace("demo.client","*"),dex));
        reject(zip(scoped.replace("demo.client","app.one+app.two"),dex));
        reject(zip(scoped.replace("targetPackage","other"),dex));
        reject(zip(scoped.replace("dexSha256","token"),dex));
        reject(zip(scoped.replace("{","{"+target+","),dex));
        reject(zip(scoped.replace("}",","),dex));
        scopedRecord.put("versionCode",6);
        PluginStore.validate(record,scopedRecord);
        try {PluginStore.validate(scopedRecord,record); throw new AssertionError();}
        catch(IllegalArgumentException expected) {}
        try {PluginStore.validate(scopedRecord,new JSONObject(scopedRecord.toString()).put("targetPackage","app.two"));
            throw new AssertionError();}
        catch(IllegalArgumentException expected) {}

        reject(zip(json,dex,"plugin.json"));
        reject(zip(json,dex,"plugin.json","../classes.dex"));
        reject(zip(json,dex,"plugin.json","classes.dex","classes2.dex"));
        reject(zip(json,dex,"AndroidManifest.xml","classes.dex"));
        reject(zip(json.replace("demo","bad_group"),dex));
        reject(zip(json.replace("example.plugin","../bad"),dex));
        reject(zip(json.replace(":5",":0"),dex));
        reject(zip(json.replace(":5",":\"5\""),dex));
        reject(zip(json.replace(":1,",":2,"),dex));
        reject(zip(json.replace(":5",":5,\"versionCode\":7"),dex));
        reject(zip(json.replace(digest(dex),"0".repeat(64)),dex));
        reject(zip(json+" ".repeat(16384),dex));
        reject(zip(json+"suffix",dex));
        byte[] malformed = dex.clone();
        malformed[0] = 0;
        reject(zip(meta(malformed),malformed));
        malformed = dex.clone();
        malformed[8] ^= 1;
        reject(zip(meta(malformed),malformed));
        byte[] oversized = dex((12 << 20)+1);
        reject(zip(meta(oversized),oversized));
        reject(new byte[(8 << 20)+1]);
        reject(Arrays.copyOf(good,good.length-1));
        reject(Arrays.copyOf(good,good.length+1));

        int central = ByteBuffer.wrap(good).order(ByteOrder.LITTLE_ENDIAN).getInt(good.length-6);
        reject(Arrays.copyOf(good,central));
        for (int offset : new int[]{central+16,central+20,central+24,central+42,central+46,good.length-12}) {
            byte[] damaged = good.clone();
            damaged[offset] ^= 1;
            reject(damaged);
        }
        byte[] duplicate = good.clone();
        byte[] name = "plugin.json".getBytes(StandardCharsets.US_ASCII);
        System.arraycopy(name,0,duplicate,central+46+name.length+46,name.length);
        reject(duplicate);
        System.out.println("ZIP plugin archive OK");
    }
}
