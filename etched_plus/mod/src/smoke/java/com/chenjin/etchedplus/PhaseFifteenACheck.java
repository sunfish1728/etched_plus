package com.chenjin.etchedplus;

import com.chenjin.etchedplus.OnlineMedia.Failure;
import com.google.common.cache.Cache;
import com.google.common.cache.CacheBuilder;
import gg.moonflower.etched.api.record.TrackData;
import java.io.IOException;
import java.lang.reflect.Field;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;

/** Phase 15 group A offline checks (not wired yet). See docs/reports/phase15-A-report.md. */
public final class PhaseFifteenACheck {
    private static void nativeTracksBusyNotCached() throws Exception {
        Field field = OnlineSource.class.getDeclaredField("NATIVE");
        field.setAccessible(true);
        Semaphore sem = (Semaphore) field.get(null);
        int drained = sem.drainPermits();
        try {
            Cache<String, CompletableFuture<TrackData[]>> cache = CacheBuilder.newBuilder().build();
            String key = "https://soundcloud.com/test/busy-check";
            try {
                cache.get(key, () -> OnlineSource.nativeTracks(key));
                throw new AssertionError("Expected busy failure");
            } catch (ExecutionException expected) {
                assert expected.getCause() instanceof IOException io
                        && "Audio sources busy".equals(io.getMessage()) : expected.getCause();
            }
            assert cache.getIfPresent(key) == null : "Transient busy error must not be cached";
        } finally {
            sem.release(drained);
        }
    }

    private static void extraArgs() {
        OnlineDownloader.validateExtra(List.of(
                "-p", "secret", "-pSecretPass", "-pOPaU",
                "-u", "alice", "-uAliceOPaU",
                "-4", "-6", "-q", "-v", "-i", "-r", "1M", "-R", "2", "--retries", "2", "-A", "-"));
        for (String bad : List.of(
                "--print", "--print=title", "--PRINT=title", "--print-to-file",
                "-O", "-Otitle", "-O=title",
                "-o", "-o/tmp/x", "-o=/tmp/x",
                "-P", "-P/tmp/x", "-P=/tmp/x",
                "-a", "-a/etc/passwd", "-a=/etc/passwd",
                "-U", "-Ufoo",
                "-qo/tmp/x", "-4P/tmp/x", "-ia/etc/passwd", "-vU",
                "--EXEC=calc", "--output=/tmp/x", "--paths=/tmp/x", "--update", "--")) {
            try {
                OnlineDownloader.validateExtra(List.of(bad));
                throw new AssertionError("Expected rejection for " + bad);
            } catch (IllegalArgumentException expected) {}
        }
    }

    private static void quotaAndCache() throws Exception {
        Path root = Files.createTempDirectory(Path.of("build"), "phase15a-");
        Path audio = Files.createDirectories(root.resolve("audio"));
        Path tmp = Files.createDirectories(root.resolve("tmp"));
        Path bin = Files.createDirectories(root.resolve("bin"));
        Path sample = Path.of("src/smoke/resources/dash.mp4").toAbsolutePath();
        long size = Files.size(sample);
        UUID owner = UUID.randomUUID();
        AudioStore store = new AudioStore(audio);
        try (var binary = new YtBinary(bin, "", false, 0);
             var downloader = new OnlineDownloader(binary, tmp, store)) {
            // Immediately after construction, quotaLeft waits for startup instead of throwing "Audio index is loading".
            assert store.quotaLeft(owner, size) == size;
            String id = "bili:BV1ZE411S7NX?p=1";
            String url = "https://www.bilibili.com/video/BV1ZE411S7NX?p=1";
            var cached = store.add(sample, "cached", AudioFiles.MAX,
                    new AudioStore.Source(id, url, "cached", "artist"), null, owner, size).join();
            assert store.quotaLeft(owner, size) == 0;
            var opt = new OnlineDownloader.Options(1, 10, AudioFiles.MAX, "", List.of(), owner, size);
            var progress = new OnlineDownloader.Progress() {
                public void stage(String key) {}
                public void percent(int value) {}
            };
            // Cache hit must succeed even when owner has zero remaining quota.
            var hit = downloader.download(OnlineLink.parse(url), opt, progress);
            assert hit.hash().equals(cached.hash());
            // Cache miss at zero quota must fail with "full" without invoking yt-dlp.
            try {
                downloader.download(OnlineLink.parse("https://www.youtube.com/watch?v=jNQXAC9IVRw"), opt, progress);
                throw new AssertionError("Expected full failure");
            } catch (Failure expected) {
                assert "full".equals(expected.key) : expected.key;
            }
        } finally {
            store.stop();
            try (var files = Files.walk(root)) {
                for (Path path : files.sorted(Comparator.reverseOrder()).toList()) Files.deleteIfExists(path);
            }
        }
    }

    public static void main(String[] args) throws Exception {
        nativeTracksBusyNotCached();
        extraArgs();
        quotaAndCache();
        System.out.println("Phase 15 group A checks passed");
    }
}
