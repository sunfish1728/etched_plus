package com.chenjin.etchedplus.client;

import com.chenjin.etchedplus.AudioFiles;

import java.io.*;
import java.nio.file.*;
import java.nio.file.attribute.FileTime;
import java.util.*;
import java.util.concurrent.*;

final class DiskCache {
    private static final long GRACE_NANOS = TimeUnit.SECONDS.toNanos(30);
    final Path dir;
    private final java.util.function.Consumer<String> onRemoval;
    private final Map<Path, Integer> leases = new ConcurrentHashMap<>();
    private final Map<Path, Long> recentlyUsed = new ConcurrentHashMap<>();
    DiskCache(Path dir) { this(dir,hash -> {}); }

    DiskCache(Path dir, java.util.function.Consumer<String> onRemoval) {
        this.dir=dir;
        this.onRemoval=onRemoval;
    }

    private void removed(Path file) {
        LoudnessCache.remove(file);
        onRemoval.accept(file.getFileName().toString().substring(0,64));
    }

    void acquire(Path file) {
        Path key = file.toAbsolutePath().normalize();
        leases.merge(key, 1, Integer::sum);
        recentlyUsed.put(key, System.nanoTime());
    }

    void release(Path file) {
        Path key = file.toAbsolutePath().normalize();
        leases.computeIfPresent(key, (k, n) -> n <= 1 ? null : n - 1);
        recentlyUsed.put(key, System.nanoTime());
    }

    int leaseCount(Path file) {
        return leases.getOrDefault(file.toAbsolutePath().normalize(), 0);
    }

    private boolean isProtected(Path path, long now) {
        Path key = path.toAbsolutePath().normalize();
        if (leases.containsKey(key)) return true;
        Long seen = recentlyUsed.get(key);
        return seen != null && now - seen < GRACE_NANOS;
    }

    boolean hit(Path file, long limit) throws IOException {
        Files.createDirectories(dir);
        if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)) return false;
        if (Files.size(file) > Math.min(limit, AudioFiles.MAX)
                || !AudioFiles.copyAndHash(file, OutputStream.nullOutputStream(), limit)
                .equals(file.getFileName().toString().substring(0, 64))) {
            Files.delete(file);
            removed(file);
            return false;
        }
        Files.setLastModifiedTime(file, FileTime.fromMillis(System.currentTimeMillis()));
        recentlyUsed.put(file.toAbsolutePath().normalize(), System.nanoTime());
        trim(limit, file);
        return true;
    }

    void trim(long budget, Path keep) throws IOException {
        record Cached(Path path, long size, FileTime lastUsed) {}
        long now = System.nanoTime();
        var candidates = new ArrayList<Cached>();
        try (var files = Files.newDirectoryStream(dir)) {
            for (Path p : files) {
                if (!AudioFiles.NAME.matcher(p.getFileName().toString()).matches()
                        || !Files.isRegularFile(p, LinkOption.NOFOLLOW_LINKS)) continue;
                long size = Files.size(p);
                budget -= size;
                if (!p.equals(keep) && !isProtected(p, now))
                    candidates.add(new Cached(p, size, Files.getLastModifiedTime(p)));
            }
        }
        candidates.sort(Comparator.comparing(Cached::lastUsed));
        for (var old : candidates) {
            if (budget >= 0) break;
            if (Files.deleteIfExists(old.path)) {
                budget += old.size;
                removed(old.path);
            }
        }
        if (budget < 0) throw new IOException("Audio exceeds cache capacity");
    }
}
