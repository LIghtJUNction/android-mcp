package io.github.lightjunction.androidmcp.core;

import java.io.*;
import java.net.*;
import java.nio.*;
import java.security.MessageDigest;
import java.util.*;
import java.util.zip.*;

import static java.nio.charset.StandardCharsets.UTF_8;

public final class GitPluginsTest {
    private static final String ROOT = "https://raw.githubusercontent.com/owner/demo/HEAD/";
    private static final String SOURCE = "https://github.com/owner/demo";
    private static final String MANIFEST = """
            {"group":"demo","versionCode":5,"versionName":"1.2.0","url":"./build/plugin.zip","sha256":"%s"}
            """;

    private static String digest(byte[] bytes) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
    }

    // A valid empty DEX header is enough to test import. No Android runtime or executable code.
    private static byte[] archive() throws Exception {
        ByteBuffer dex = ByteBuffer.allocate(112).order(ByteOrder.LITTLE_ENDIAN);
        dex.put("dex\n039\0".getBytes(UTF_8)).putInt(32,112).putInt(36,112).putInt(40,0x12345678);
        MessageDigest hash = MessageDigest.getInstance("SHA-1");
        hash.update(dex.array(), 32, 80);
        dex.position(12).put(hash.digest());
        Adler32 crc = new Adler32();
        crc.update(dex.array(),12,100);
        dex.putInt(8,(int)crc.getValue());
        String meta = """
                {"package":"example.plugin","group":"demo","versionCode":5,
                 "versionName":"1.2.0","apiVersion":1,"dexSha256":"%s"}
                """.formatted(digest(dex.array()));
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (ZipOutputStream out = new ZipOutputStream(bytes)) {
            out.putNextEntry(new ZipEntry("plugin.json"));
            out.write(meta.getBytes(UTF_8));
            out.putNextEntry(new ZipEntry("classes.dex"));
            out.write(dex.array());
        }
        return bytes.toByteArray();
    }

    interface Check { void run() throws Exception; }
    private static void rejects(Check action) throws Exception {
        try { action.run(); throw new AssertionError("Invalid plugin source accepted"); }
        catch (IllegalArgumentException expected) {}
    }

    private static GitPlugins.Reader fake(String root, String json, byte[] zip) {
        return (uri, limit) -> {
            String url = uri.toString();
            if (url.equals("https://codeberg.org/api/v1/repos/owner/demo")
                    || url.equals("https://gitlab.com/api/v4/projects/org%2Fteam%2Fdemo"))
                return new GitPlugins.Download(uri, "{\"default_branch\":\"stable\"}".getBytes(UTF_8));
            if (url.equals(root + "android-mcp.json") && limit == (16 << 10))
                return new GitPlugins.Download(uri, json.getBytes(UTF_8));
            if (url.equals(root + "build/plugin.zip") && limit == (8 << 20) && zip != null)
                return new GitPlugins.Download(uri, zip);
            throw new AssertionError("Unexpected URL or download limit");
        };
    }

    public static void main(String[] args) throws Exception {
        byte[] zip = archive();
        String json = MANIFEST.formatted(digest(zip));
        for (String input : List.of("owner/demo", SOURCE, SOURCE + ".git/", "owner/demo.git", " https://GITHUB.com/owner/demo/ ")) {
            var r = GitPlugins.fetch(input, "", fake(ROOT, json, zip));
            if (!SOURCE.equals(r.source()) || !"1.2.0".equals(r.release()) || !Arrays.equals(zip, r.archive().bytes()))
                throw new AssertionError("Mismatch");
            GitPlugins.fetch(r.source(), "demo", fake(ROOT, json, zip));
        }
        GitPlugins.fetch("https://codeberg.org/owner/demo.git","demo",
                fake("https://codeberg.org/owner/demo/raw/branch/stable/",json,zip));
        GitPlugins.fetch("https://gitlab.com/org/team/demo","demo",
                fake("https://gitlab.com/org/team/demo/-/raw/stable/",json,zip));
        GitPlugins.fetch("https://examples.org/dir/android-mcp.json","demo", fake("https://examples.org/dir/",json,zip));
        for (String invalid : List.of("http://github.com/owner/demo", "https://user:pass@github.com/owner/demo",
                "https://127.0.0.1/file.json", "https://[::1]/file.json", "https://localhost/x.json",
                "https://host.example:8080/m.json", "file:///plugin.json", SOURCE+"?token=x", SOURCE+"#x"))
            rejects(() -> GitPlugins.source(invalid));
        URI start = URI.create(ROOT);
        for (String bad : List.of("http://example.org/file", "//user@example.org/file",
                "https://169.254.169.254/x", "https://[fc00::1]/", "jar:file:///tmp/plugin.jar!/"))
            rejects(() -> GitPlugins.link(start, bad, true));
        for (String ip : List.of("0.0.0.0","10.1.2.3","100.64.1.2","127.2.3.4","172.16.1.1","192.168.1.2",
                "169.254.169.254","198.19.0.1","224.1.1.1","255.255.255.255","::1","fc00::1","fe80::42","::ffff:10.1.2.3"))
            rejects(() -> GitPlugins.checkAddress(InetAddress.getByName(ip)));
        GitPlugins.checkAddress(InetAddress.getByName("93.184.216.34"));
        GitPlugins.checkAddress(InetAddress.getByName("2606:4700:4700::1111"));
        rejects(() -> GitPlugins.fetch(SOURCE, "other", fake(ROOT,json,null)));
        for (String invalid : List.of(json.replace(":5,",":0,"), json.replace(":5,",":\"5\","),
                json.replace("\"group\"", "\"versionCode\""), json.replace("demo","bad_group"),
                json.replace("./build/plugin.zip","http://example.org/plugin.zip"),
                json + "suffix", json + " ".repeat(16384), MANIFEST.formatted("abc")))
            rejects(() -> GitPlugins.fetch(SOURCE, "", fake(ROOT,invalid,null)));
        for (String mismatch : List.of(json.replace(":5,",":6,"),json.replace("demo","other"),
                json.replace("1.2.0","1.3.0"), MANIFEST.formatted("0".repeat(64))))
            rejects(() -> GitPlugins.fetch(SOURCE, "", fake(ROOT,mismatch,zip)));
        rejects(() -> GitPlugins.fetch(SOURCE, "", fake(ROOT,MANIFEST.formatted(digest(new byte[0])),new byte[0])));
        System.out.println("Git plugin manifests and verified ZIP import OK");
    }
}
