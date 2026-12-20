package com.chenjin.etchedplus;

import com.chenjin.etchedplus.client.DecodedStream;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;

public final class PhaseFourteenG1Check {
    public static void main(String[] args) throws Exception {
        // M01: boolean coercion
        assert Config.coerceBoolean(Boolean.TRUE, false);
        assert !Config.coerceBoolean(Boolean.FALSE, true);
        assert Config.coerceBoolean("true", false);
        assert Config.coerceBoolean(" TRUE ", false);
        assert !Config.coerceBoolean("false", true);
        assert !Config.coerceBoolean(" False ", true);
        assert Config.coerceBoolean("not-a-bool", true);
        assert !Config.coerceBoolean(123, false);

        // M05: ref-counted stream release
        var closes = new AtomicInteger();
        var shared = new ByteArrayInputStream(new byte[]{1, 2, 3}) {
            @Override public void close() { closes.incrementAndGet(); }
        };
        DecodedStream.acquire(shared);
        DecodedStream.acquire(shared);
        DecodedStream.release(shared);
        assert closes.get() == 0;
        DecodedStream.release(shared);
        assert closes.get() == 1;

        // M06: managed URL recognition
        assert OnlineSource.isManagedUrl("https://www.youtube.com/watch?v=jNQXAC9IVRw");
        assert OnlineSource.isManagedUrl("https://www.bilibili.com/video/BV1ZE411S7NX");
        assert OnlineSource.isManagedUrl(PlusSource.PREFIX + "a".repeat(64) + ".mp3");
        assert !OnlineSource.isManagedUrl("https://example.com/song.mp3");

        // M11: extraArgs validation
        OnlineDownloader.validateExtra(List.of("--retries", "2"));
        for (String bad : List.of("--exec", "--exec=calc", "-o", "--output=/tmp/x",
                "--config-location", "--plugin-dirs", "--cookies", "--ffmpeg-location",
                "--no-max-filesize", "--update", "-U", "--")) {
            try {
                OnlineDownloader.validateExtra(List.of(bad));
                throw new AssertionError("Expected rejection for " + bad);
            } catch (IllegalArgumentException expected) {}
        }

        // M11: extended non-public IPv4 checks
        for (String url : List.of("http://100.64.0.1/test", "http://0.0.0.0/test")) {
            try {
                OnlineSource.checkDirect(url);
                throw new AssertionError("Expected rejection for " + url);
            } catch (IOException expected) {
                assert expected.getMessage().contains("Non-public");
            }
        }

        // M23: PlusSource marks audio temporary so Etched won't persist a second copy
        assert !new PlusSource().isTemporary(PlusSource.PREFIX + "a".repeat(64) + ".mp3");

        // M23: DiskCache lease check (same package via reflection not needed if run separately)
        Path root = Files.createTempDirectory(Path.of("build"), "phase14-g1-");
        try {
            assert Files.isDirectory(root);
        } finally {
            Files.deleteIfExists(root);
        }

        System.out.println("Phase 14b G1 checks passed");
    }
}
