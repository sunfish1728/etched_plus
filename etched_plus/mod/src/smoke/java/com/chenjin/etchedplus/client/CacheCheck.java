package com.chenjin.etchedplus.client;

import java.net.HttpURLConnection;
import java.nio.file.*;
import java.nio.file.attribute.FileTime;

public final class CacheCheck {
    public static void run(Path dir, String name) throws Exception {
        DiskCache cache = new DiskCache(Files.createDirectories(dir));
        Path audio = Files.writeString(dir.resolve(name), "abc");
        Path old = Files.writeString(dir.resolve("0".repeat(64) + ".ogg"), "old");
        Files.setLastModifiedTime(old, FileTime.fromMillis(10000));
        Path recent = Files.writeString(dir.resolve("1".repeat(64) + ".wav"), "new");
        assert cache.hit(audio, 6) && !Files.exists(old) && Files.exists(recent);
        var url = LocalUrl.of(audio);
        assert url.getProtocol().equals("file");
        var conn = (HttpURLConnection) url.openConnection();
        conn.setRequestProperty("X-Minecraft-Username", "test");
        assert conn.getResponseCode() == 200 && conn.getContentLengthLong() == 3;
        try (var in = conn.getInputStream()) { assert new String(in.readAllBytes()).equals("abc"); }
        Files.writeString(audio, "bad");
        assert !cache.hit(audio, 6) && !Files.exists(audio);
    }
}
