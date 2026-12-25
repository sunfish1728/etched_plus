package com.chenjin.etchedplus;

import com.chenjin.etchedplus.audio.AudioFormatSniffer;
import com.mojang.logging.LogUtils;
import java.io.*;
import java.nio.file.*;
import java.util.*;

// Owned by AudioStore.IO, including timeout and disconnect processing.
final class Uploads {
    record Policy(boolean enabled, int level, long max, List<String> formats, long quota,
                  int cooldown, long capacity, int concurrent) {
        static Policy read() {
            return new Policy(Config.bool(Config.ENABLED), Config.LEVEL.get(),
                    Math.min(AudioFiles.MAX, Config.MAX_FILE.get() * Config.MB),
                    List.copyOf(Config.FORMATS.get().stream().distinct().limit(128).toList()),
                    Config.QUOTA.get() * Config.MB, Config.COOLDOWN.get(),
                    Config.STORAGE.get() * Config.MB, Config.CONCURRENT.get());
        }
    }

    record Session(long id, String name, String artist, String hash, long size,
                   AudioChunk.Assembly data, Object owner, long begun) {
        // M09: whole-upload deadline on top of the 60 s idle timeout, so a trickle cannot hold a slot.
        // Allows a 16 KiB/s floor, at least 2 minutes, at most 30 minutes.
        long deadline() { return Math.min(1_800_000L, Math.max(120_000L, size * 1000L / (16 * 1024))); }
    }
    private final Map<UUID, Session> active = new HashMap<>();
    private final Map<UUID, Long> progress = new HashMap<>(), starts = new HashMap<>();
    private final AudioStore store;
    private final Path tmp;

    Uploads(AudioStore store, Path tmp) {
        this.store = store;
        this.tmp = tmp;
    }

    void clean() throws IOException {
        Files.createDirectories(tmp);
        AudioFiles.cleanParts(tmp);
    }

    private static void check(boolean valid, String message) throws IOException {
        if (!valid) throw new IOException(message);
    }

    private AudioStore.Entry validate(String name, long size, String hash,
                                      Policy p, int level) throws IOException {
        check(p.enabled, "Uploads disabled");
        check(level >= p.level, "Insufficient upload permission");
        check(size > 0 && size <= p.max && size <= AudioFiles.MAX, "Invalid upload size");
        check(AudioFiles.HASH.matcher(hash).matches(), "Invalid SHA-256");
        int dot = name.lastIndexOf('.');
        check(dot > 0 && p.formats.contains(name.substring(dot+1).toLowerCase(Locale.ROOT)),
                "File extension not allowed");
        store.snapshot(); // fail closed while the index is unavailable
        var found = store.lookup(hash);
        if (found != null) {
            check(found.size()==size, "Stored size mismatch or audio missing");
            check(p.formats.contains(found.ext()), "Stored format not allowed");
            found = store.reuse(found);
            check(Files.isRegularFile(store.file(found), LinkOption.NOFOLLOW_LINKS)
                    && Files.size(store.file(found)) == size, "Stored size mismatch or audio missing");
        }
        return found;
    }

    private void capacity(UUID player, long size, Policy p) throws IOException {
        check(store.used(player) + size <= p.quota, "Upload quota exceeded");
        long reserved = active.entrySet().stream().filter(e -> !e.getKey().equals(player))
                .mapToLong(e -> e.getValue().size).sum();
        check(store.used(null) + reserved + size <= p.capacity, "World audio storage full");
    }

    AudioStore.Entry begin(Object owner, UUID player, String artist, int level, Policy p,
                           long id, String name, long size, String hash, long now) throws IOException {
        check(!active.containsKey(player), "Upload already active");
        var existing = validate(name, size, hash, p, level);
        if (existing != null) return existing;
        check(active.size() < p.concurrent, "Too many simultaneous uploads");
        Long last = starts.get(player);
        if (last != null) check(now - last >= p.cooldown * 1000L,
                "Upload cooldown: " + (p.cooldown - (now-last)/1000) + " s");
        capacity(player, size, p);
        store.reserve(size,p.capacity,false);
        AudioChunk.Assembly data;
        try { data = new AudioChunk.Assembly(tmp, id, hash, size); }
        catch (IOException | RuntimeException failure) { store.release(size); throw failure; }
        active.put(player, new Session(id, name, artist, hash, size, data, owner, now));
        starts.put(player, now);
        progress.put(player, now);
        return null;
    }

    Session session(Object owner, UUID player) {
        Session s = active.get(player);
        return s != null && s.owner == owner ? s : null;
    }

    AudioStore.Entry append(Object owner, UUID player, int level, Policy p, AudioChunk chunk, long now)
            throws IOException {
        Session s = session(owner, player);
        check(s != null, "No upload");
        boolean keep = false;
        try {
            check(now - progress.get(player) < 60000 && now - s.begun < s.deadline(), "Upload timed out");
            check(chunk.total() == s.size && chunk.bytes().length <= Network.UPLOAD_BYTES, "Invalid chunk size");
            check(p.enabled && level >= p.level && s.size <= p.max, "Upload policy changed");
            if (!s.data.append(chunk)) {
                progress.put(player, now);
                keep = true;
                return null;
            }
            var path = s.data.verifiedPath();
            check(Files.size(path) == s.size, "Size mismatch");
            var result = AudioFormatSniffer.sniff(path);
            check(result.supported(), "Invalid or unsupported audio");
            String ext = result.format().extension;
            check(p.formats.contains(ext), "Detected format not allowed");
            var existing = validate(s.name, s.size, s.hash, p, level);
            if (existing != null) return existing;
            capacity(player, s.size, p);
            String name = s.name.replace('\\','/');
            name = name.substring(name.lastIndexOf('/') + 1).replaceAll("[\\p{C}§<>:\"|?*]", "").strip();
            String title = name.substring(0, Math.max(0, name.lastIndexOf('.'))).strip();
            if (title.isBlank()) title = "Untitled";
            title = title.substring(0, title.offsetByCodePoints(0, Math.min(64, title.codePointCount(0,title.length()))));
            var e = new AudioStore.Entry(s.hash, ext, s.size, name, title, s.artist,
                    System.currentTimeMillis(), 0, player, null, result.durationMs());
            store.publish(e, s.data);
            return e;
        } finally {
            if (!keep) cancel(owner, player);
        }
    }

    void cancel(Object owner, UUID player) {
        Session s = session(owner, player);
        if (s == null) return;
        active.remove(player);
        store.release(s.size);
        progress.remove(player);
        try { s.data.close(); }
        catch (IOException ex) { LogUtils.getLogger().warn("Upload cleanup failed", ex); }
    }

    void closeAll() {
        for (var player : List.copyOf(active.keySet())) cancel(active.get(player).owner,player);
    }

    List<Session> expire(long now) {
        var removed = new ArrayList<Session>();
        for (UUID player : List.copyOf(active.keySet())) {
            Session s = active.get(player);
            if (now - progress.get(player) < 60000 && now - s.begun < s.deadline()) continue;
            removed.add(s);
            cancel(s.owner, player);
        }
        starts.values().removeIf(t -> now - t >= 86400000L);
        return removed;
    }
}
