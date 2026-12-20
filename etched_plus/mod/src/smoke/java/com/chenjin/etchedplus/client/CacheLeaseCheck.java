package com.chenjin.etchedplus.client;

import java.io.*;
import java.net.HttpURLConnection;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.concurrent.*;

public final class CacheLeaseCheck {
    public static void run(Path root) throws Exception {
        Path dir = Files.createDirectories(root.resolve("lease-cache"));
        ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "CacheLeaseCheck");
            t.setDaemon(true);
            return t;
        });
        try {
            DiskCache cache = new DiskCache(dir);
            Path audio = Files.writeString(dir.resolve("a".repeat(64) + ".mp3"), "abc");
            Path old = Files.writeString(dir.resolve("0".repeat(64) + ".ogg"), "old");

            // Unopened handle keeps file leased across trim, evicting unleased entries instead.
            var handle = LocalUrl.of(audio, () -> cache.acquire(audio), () -> cache.release(audio),
                    scheduler, 5, TimeUnit.MINUTES);
            assert cache.leaseCount(audio) == 1;
            cache.trim(Files.size(audio), null);
            assert Files.exists(audio) && Files.notExists(old);
            expectTrimRefused(cache, audio);

            // Opening transfers the pending lease to the stream (count stays 1).
            var conn = (HttpURLConnection) handle.url().openConnection();
            assert conn.getResponseCode() == 200;
            InputStream in = conn.getInputStream();
            assert cache.leaseCount(audio) == 1;
            expectTrimRefused(cache, audio);
            assert new String(in.readAllBytes(), StandardCharsets.UTF_8).equals("abc");
            in.close();
            assert cache.leaseCount(audio) == 0;
            in.close();
            handle.release().run();
            assert cache.leaseCount(audio) == 0;

            // Releasing an unopened handle immediately drops its lease.
            var unopened = LocalUrl.of(audio, () -> cache.acquire(audio), () -> cache.release(audio),
                    scheduler, 5, TimeUnit.MINUTES);
            assert cache.leaseCount(audio) == 1;
            unopened.release().run();
            unopened.release().run();
            assert cache.leaseCount(audio) == 0;

            // Two independent handles keep the file protected until both release/close.
            var first = LocalUrl.of(audio, () -> cache.acquire(audio), () -> cache.release(audio),
                    scheduler, 5, TimeUnit.MINUTES);
            var second = LocalUrl.of(audio, () -> cache.acquire(audio), () -> cache.release(audio),
                    scheduler, 5, TimeUnit.MINUTES);
            assert cache.leaseCount(audio) == 2;
            try (InputStream s1 = first.url().openConnection().getInputStream()) {
                assert new String(s1.readAllBytes(), StandardCharsets.UTF_8).equals("abc");
            }
            assert cache.leaseCount(audio) == 1;
            expectTrimRefused(cache, audio);
            second.release().run();
            assert cache.leaseCount(audio) == 0;

            // Safety timeout releases an abandoned handle; late open re-acquires and releases on close.
            var expiring = LocalUrl.of(audio, () -> cache.acquire(audio), () -> cache.release(audio),
                    scheduler, 50, TimeUnit.MILLISECONDS);
            assert cache.leaseCount(audio) == 1;
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(2);
            while (cache.leaseCount(audio) != 0 && System.nanoTime() < deadline) Thread.sleep(10);
            assert cache.leaseCount(audio) == 0;
            try (InputStream late = expiring.url().openConnection().getInputStream()) {
                assert cache.leaseCount(audio) == 1;
                assert new String(late.readAllBytes(), StandardCharsets.UTF_8).equals("abc");
            }
            assert cache.leaseCount(audio) == 0;

            // Missing file on late open still releases the freshly acquired lease.
            Files.delete(audio);
            try {
                expiring.url().openConnection().getInputStream();
                throw new AssertionError("Expected IOException for deleted file");
            } catch (IOException expected) {}
            assert cache.leaseCount(audio) == 0;

            // One-arg LocalUrl.of remains compatible with existing callers.
            Path audio2 = Files.writeString(dir.resolve("b".repeat(64) + ".mp3"), "xyz");
            try (InputStream plain = LocalUrl.of(audio2).openConnection().getInputStream()) {
                assert new String(plain.readAllBytes(), StandardCharsets.UTF_8).equals("xyz");
            }
            Path missing = dir.resolve("c".repeat(64) + ".mp3");
            try {
                LocalUrl.of(missing, () -> cache.acquire(missing), () -> cache.release(missing),
                        scheduler, 5, TimeUnit.MINUTES);
                throw new AssertionError("Expected IOException for missing file");
            } catch (IOException expected) {}
            assert cache.leaseCount(missing) == 0;
        } finally {
            scheduler.shutdownNow();
        }
    }

    private static void expectTrimRefused(DiskCache cache, Path protectedFile) {
        try {
            cache.trim(0, null);
            throw new AssertionError("Expected trim to refuse while leased");
        } catch (IOException expected) {
            assert Files.exists(protectedFile);
        }
    }
}
