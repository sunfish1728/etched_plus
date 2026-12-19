package com.chenjin.etchedplus.client;

import com.chenjin.etchedplus.AudioFiles;

import java.io.*;
import java.nio.file.*;
import java.nio.file.attribute.FileTime;
import java.util.*;

final class DiskCache {
    final Path dir;
    DiskCache(Path dir) { this.dir = dir; }

    boolean hit(Path file, long limit) throws IOException {
        Files.createDirectories(dir);
        if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)) return false;
        if (Files.size(file) > Math.min(limit, AudioFiles.MAX)
                || !AudioFiles.copyAndHash(file, OutputStream.nullOutputStream(), limit)
                .equals(file.getFileName().toString().substring(0, 64))) {
            Files.delete(file);
            return false;
        }
        Files.setLastModifiedTime(file, FileTime.fromMillis(System.currentTimeMillis()));
        trim(limit, file);
        return true;
    }

    void trim(long budget, Path keep) throws IOException {
        record Cached(Path path, long size, FileTime lastUsed) {}
        var candidates = new ArrayList<Cached>();
        try (var files = Files.newDirectoryStream(dir)) {
            for (Path p : files) {
                if (!AudioFiles.NAME.matcher(p.getFileName().toString()).matches()
                        || !Files.isRegularFile(p, LinkOption.NOFOLLOW_LINKS)) continue;
                long size = Files.size(p);
                budget -= size;
                if (!p.equals(keep)) candidates.add(new Cached(p, size, Files.getLastModifiedTime(p)));
            }
        }
        candidates.sort(Comparator.comparing(Cached::lastUsed));
        for (var old : candidates) {
            if (budget >= 0) break;
            Files.delete(old.path);
            budget += old.size;
        }
        if (budget < 0) throw new IOException("Audio exceeds cache capacity");
    }
}
