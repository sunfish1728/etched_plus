package com.chenjin.etchedplus;

import com.google.gson.Gson;
import com.chenjin.etchedplus.audio.AudioFormatSniffer;
import com.mojang.logging.LogUtils;
import gg.moonflower.etched.api.record.TrackData;
import net.minecraft.network.chat.Component;

import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;

final class AudioStore {
    // One writer across world changes. Queue jobs directly, since callbacks on a pending
    // future can run in reverse order. Readers only see committed snapshots.
    static final ThreadPoolExecutor IO = new ThreadPoolExecutor(1,1,0,TimeUnit.SECONDS,
            new ArrayBlockingQueue<>(256), r -> {
        var t = new Thread(r, "Etched Plus store");
        t.setDaemon(true);
        return t;
    });
    private static <T> CompletableFuture<T> submit(java.util.function.Supplier<T> job) {
        try { return CompletableFuture.supplyAsync(job, IO); }
        catch (RejectedExecutionException ex) { return CompletableFuture.failedFuture(ex); }
    }

    // Only shutdown barriers may wait for space. Packet handlers always fail fast.
    static void drain(Runnable task) {
        var barrier = new FutureTask<Void>(task,null);
        boolean interrupted = false;
        boolean queued = false;
        try {
            while (true) {
                try {
                    if (!queued) {
                        IO.getQueue().put(barrier);
                        queued = true;
                    }
                    barrier.get();
                    return;
                } catch (InterruptedException ex) {
                    interrupted = true;
                }
            }
        } catch (ExecutionException ex) {
            throw new CompletionException(ex.getCause());
        } finally {
            if (interrupted) Thread.currentThread().interrupt();
        }
    }

    private static final Gson JSON = new Gson();
    private final Path dir, index;
    private volatile Map<String, Entry> entries = Map.of();
    private final CompletableFuture<Void> ready;
    private boolean dirty;
    private long lastFlush = System.nanoTime();

    private static void cleanTemp(Path folder) throws IOException {
        AudioFiles.cleanParts(folder);
        AudioFiles.clean(folder, java.util.regex.Pattern.compile(
                "(?:import|index)-[0-9]+[.]tmp|online-[a-f0-9]{8}-(?:[a-f0-9]{4}-){3}[a-f0-9]{12}[.][A-Za-z0-9._-]+"));
    }

    record Entry(String hash, String ext, long size, String originalName, String title,
                 String artist, long addedTime, long lastRequestedTime, UUID uploader,
                 Map<String, Source> sources, long durationMs) {
        Entry(String hash, String ext, long size, String originalName, String title,
              String artist, long addedTime, long lastRequestedTime, UUID uploader, Map<String,Source> sources) {
            this(hash,ext,size,originalName,title,artist,addedTime,lastRequestedTime,uploader,sources,-1);
        }
        Entry(String hash, String ext, long size, String originalName, String title,
              String artist, long addedTime, long lastRequestedTime, UUID uploader) {
            this(hash, ext, size, originalName, title, artist, addedTime, lastRequestedTime, uploader, null);
        }
        String name() { return hash + "." + ext; }
        TrackData track() {
            return new TrackData(PlusSource.PREFIX + name(),
                    artist == null || artist.isBlank() ? "Uploaded" : artist,
                    Component.literal(title == null || title.isBlank() ? originalName : title));
        }
    }

    record Source(String sourceId, String sourceUrl, String title, String artist, int seconds) {
        Source(String id,String url,String title,String artist) { this(id,url,title,artist,-1); }
    }
    int duration(String url) {
        if (!url.startsWith(PlusSource.PREFIX)) return -1;
        var e = entries.get(url.substring(PlusSource.PREFIX.length()).split("[.]",2)[0]);
        return e == null || e.durationMs <= 0 ? -1 : (int)(e.durationMs/1000);
    }
    private volatile Map<String,String> bySource = Map.of();

    private void install(Map<String,Entry> data) {
        var lookup = new HashMap<String,String>();
        for (Entry e : data.values()) if (e.sources != null)
            e.sources.keySet().forEach(id -> lookup.put(id, e.hash));
        entries = new ConcurrentHashMap<>(data);
        bySource = Map.copyOf(lookup);
    }

    Entry online(String id) throws IOException {
        ready.join();
        String hash = bySource.get(id);
        Entry e = hash == null ? null : entries.get(hash);
        return e != null && e.sources != null && e.sources.containsKey(id)
                && Files.isRegularFile(file(e), LinkOption.NOFOLLOW_LINKS) && Files.size(file(e)) == e.size ? e : null;
    }

    AudioStore(Path dir) {
        this.dir = dir;
        index = dir.resolve("index.json");
        ready = submit(() -> {
            try {
                Files.createDirectories(dir);
                var data = new HashMap<String, Entry>();
                if (!Files.notExists(index, LinkOption.NOFOLLOW_LINKS)) {
                    for (Entry e : JSON.fromJson(Files.readString(index), Entry[].class)) {
                        if (!AudioFiles.NAME.matcher(e.name()).matches() || e.size <= 0 ||
                                e.size > AudioFiles.MAX || data.put(e.hash, e) != null)
                            throw new IOException("Invalid audio index");
                    }
                }
                cleanTemp(dir);
                if (dir.getFileName().toString().equals("audio")) cleanTemp(dir.resolveSibling("tmp"));
                // Audio is published first. Only a successfully parsed index authorizes orphan removal.
                try (var files = Files.newDirectoryStream(dir)) {
                    for (Path path : files) {
                        var name = path.getFileName().toString();
                        var match = AudioFiles.NAME.matcher(name);
                        if (!match.matches() || !Files.isRegularFile(path,LinkOption.NOFOLLOW_LINKS)) continue;
                        var e = data.get(match.group(1));
                        if (e==null || !e.name().equals(name)) Files.delete(path);
                    }
                }
                install(data);
                return null;
            } catch (Exception ex) {
                LogUtils.getLogger().error("Cannot load {}", index, ex);
                throw new CompletionException(ex);
            }
        });
    }

    Map<String, Entry> snapshot() throws IOException {
        if (ready.isCompletedExceptionally()) throw new IOException("Cannot read audio index. See server log.");
        if (!ready.isDone()) throw new IOException("Audio index is loading");
        return Collections.unmodifiableMap(entries);
    }

    private void commit(Entry e) throws IOException {
        var next = new HashMap<>(entries);
        next.put(e.hash, e);
        save(next);
    }

    private void save(Map<String, Entry> next) throws IOException {
        Path temp = Files.createTempFile(dir, "index-", ".tmp");
        try {
            Files.writeString(temp, JSON.toJson(next.values()));
            Files.move(temp,index,StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);
            dirty = false;
            lastFlush = System.nanoTime();
            install(next);
        } finally { Files.deleteIfExists(temp); }
    }

    long used(UUID player) throws IOException {
        return snapshot().values().stream().filter(e -> player == null || player.equals(e.uploader))
                .mapToLong(Entry::size).sum();
    }

    void publish(Entry entry, AudioChunk.Assembly data) throws IOException {
        data.publish(file(entry));
        try { commit(entry); }
        catch (IOException | RuntimeException ex) { Files.deleteIfExists(file(entry)); throw ex; }
    }

    CompletableFuture<Void> alias(String hash, String id, String alias) {
        return submit(() -> {
            Entry e = entries.get(hash);
            if (e == null || e.sources == null || !e.sources.containsKey(id)) return null;
            try { attach(e,alias,e.sources.get(id)); return null; }
            catch (IOException ex) { throw new CompletionException(ex); }
        });
    }

    private Entry attach(Entry e, String id, Source source) throws IOException {
        var aliases = new HashMap<String,Source>();
        if (e.sources != null) aliases.putAll(e.sources);
        aliases.put(id, source);
        var updated = new Entry(e.hash, e.ext, e.size, e.originalName, e.title, e.artist,
                e.addedTime, e.lastRequestedTime, e.uploader, Map.copyOf(aliases), e.durationMs);
        commit(updated);
        return updated;
    }

    CompletableFuture<Boolean> delete(String hash) {
        return submit(() -> {
            ready.join();
            var next = new HashMap<>(entries);
            Entry e = next.remove(hash);
            if (e == null) return false;
            try {
                var previous = entries;
                save(next);
                try { Files.deleteIfExists(file(e)); }
                catch (IOException ex) { save(previous); throw ex; }
                return true;
            } catch (IOException ex) { throw new CompletionException(ex); }
        });
    }

    Path file(Entry e) { return dir.resolve(e.name()); }

    void flush(long now, boolean force) {
        if (!dirty || !force && now-lastFlush < TimeUnit.SECONDS.toNanos(60)) return;
        try { save(entries); }
        catch (IOException ex) { LogUtils.getLogger().error("Cannot flush audio index",ex); }
    }

    void stop() { drain(() -> flush(System.nanoTime(),true)); }

    CompletableFuture<Entry> request(String hash) { return request(hash, Long.MAX_VALUE); }

    CompletableFuture<Entry> request(String hash, long capacity) {
        if (capacity <= 0) return CompletableFuture.failedFuture(new IOException("Invalid capacity"));
        Entry known = entries.get(hash);
        if (known != null && known.size > capacity)
            return CompletableFuture.failedFuture(new IOException("Insufficient capacity"));
        return submit(() -> {
            ready.join();
            try {
                Entry e = entries.get(hash);
                if (e == null || e.size > capacity || !Files.isRegularFile(file(e), LinkOption.NOFOLLOW_LINKS)
                        || Files.size(file(e)) != e.size) throw new IOException("Audio unavailable");
                var updated = new Entry(hash, e.ext, e.size, e.originalName, e.title, e.artist,
                        e.addedTime, System.currentTimeMillis(), e.uploader, e.sources, e.durationMs);
                entries.put(hash,updated);
                dirty = true;
                return updated;
            } catch (IOException ex) { throw new CompletionException(ex); }
        });
    }

    CompletableFuture<Entry> add(Path input, String title, long capacity) {
        return add(input, title, capacity, null);
    }

    CompletableFuture<Entry> add(Path input, String title, long capacity, Source source) {
        return add(input,title,capacity,source,null);
    }

    CompletableFuture<Entry> add(Path input, String title, long capacity, Source source, ImportQueue.Ticket ticket) {
        return submit(() -> {
            ready.join();
            try { return store(input, title, capacity, source, ticket); }
            catch (IOException ex) { throw new CompletionException(ex); }
        });
    }

    private Entry store(Path input, String title, long capacity, Source source, ImportQueue.Ticket ticket) throws IOException {
        if (ticket!=null) ticket.remaining();
        if (!input.isAbsolute() || input.toString().startsWith("\\\\") || !Files.isRegularFile(input))
            throw new IOException("Expected an absolute server-local file path");
        String name = input.getFileName().toString();
        Path temp = Files.createTempFile(dir, "import-", ".tmp");
        try {
            String hash;
            try (var out = Files.newOutputStream(temp)) {
                hash = AudioFiles.copyAndHash(input, out, Math.min(capacity, AudioFiles.MAX));
            }
            long size = Files.size(temp);
            if (size == 0) throw new IOException("Empty audio file");
            var result = AudioFormatSniffer.sniff(temp);
            if (!result.supported()) throw new IOException(result.reason());
            String ext = result.format().extension;
            if (ticket!=null) ticket.remaining();
            Entry existing = entries.get(hash);
            if (existing != null) {
                AudioFiles.publish(temp, file(existing)); // also repairs a missing or damaged file
                if (source == null) return existing;
                return attach(existing,source.sourceId,source);
            }
            if (entries.values().stream().mapToLong(Entry::size).sum() + size > capacity)
                throw new IOException("World audio storage is full");
            Entry e = new Entry(hash, ext, size, name, title.isBlank() ? name : title,
                    source == null ? "Uploaded" : source.artist, System.currentTimeMillis(), 0, null,
                    source == null ? null : Map.of(source.sourceId, source), source != null && source.seconds > 0 ? source.seconds * 1000L : result.durationMs());
            AudioFiles.publish(temp, file(e));
            try { commit(e); }
            catch (IOException ex) { Files.deleteIfExists(file(e)); throw ex; }
            return e;
        } finally { Files.deleteIfExists(temp); }
    }
}
