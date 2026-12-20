package com.chenjin.etchedplus;

import com.google.gson.Gson;
import com.google.gson.JsonElement;
import com.google.gson.JsonParser;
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
        long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(4);
        boolean interrupted=Thread.interrupted(), queued=false;
        IO.prestartCoreThread();
        try {
            while (true) {
                long left=deadline-System.nanoTime();
                if (left<=0) throw new TimeoutException();
                try {
                    if (!queued) {
                        queued=IO.getQueue().offer(barrier,left,TimeUnit.NANOSECONDS);
                        continue;
                    }
                    barrier.get(left,TimeUnit.NANOSECONDS);
                    return;
                } catch (InterruptedException ex) { interrupted=true; }
            }
        } catch (TimeoutException | ExecutionException ex) {
            LogUtils.getLogger().error("Store cleanup incomplete. Last access times may be stale",ex);
        } finally {
            if (interrupted) Thread.currentThread().interrupt();
        }
    }

    private static final Gson JSON = new Gson();
    private final Path dir, index;
    private volatile Path realDir;
    private volatile Map<String, Entry> entries = Map.of();
    private final CompletableFuture<Void> ready;
    private boolean dirty;
    private volatile boolean closing;
    private long reserved;
    synchronized long reserve(long size,long capacity,boolean online) throws IOException {
        long free=capacity-used(null)-reserved;
        if (online) size=Math.min(size,free);
        if (closing || size<=0 || size>free ||
                Files.getFileStore(dir).getUsableSpace()-(256L<<20)<reserved+size)
            throw new IOException("World audio storage full");
        reserved+=size;
        return size;
    }
    synchronized void release(long size) { reserved-=size; }
    void closing() { closing=true; }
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
                && safeFile(file(e)) && Files.size(file(e)) == e.size ? e : null;
    }

    // M13 limits. A bad record is dropped, never allowed to take the whole index down.
    static final int MAX_ENTRIES = 100_000, MAX_ALIASES = 32;
    private static final long MAX_INDEX_BYTES = 128L << 20, QUARANTINE_MS = 7L * 24 * 3600 * 1000;
    private record Loaded(Map<String, Entry> data, boolean trusted) {}

    private static String text(String value, String fallback, int max) {
        if (value == null || value.isBlank()) return fallback;
        return value.length() > max ? value.substring(0, max) : value;
    }

    private static Entry sanitize(JsonElement element) {
        Entry e;
        try { e = JSON.fromJson(element, Entry.class); }
        catch (RuntimeException bad) { return null; }
        if (e == null || e.hash == null || e.ext == null || !AudioFiles.NAME.matcher(e.name()).matches()
                || e.size <= 0 || e.size > AudioFiles.MAX) return null;
        Map<String, Source> sources = null;
        if (e.sources != null) {
            var clean = new HashMap<String, Source>();
            for (var entry : e.sources.entrySet()) {
                if (clean.size() >= MAX_ALIASES) break;
                var id = entry.getKey();
                var value = entry.getValue();
                if (id == null || id.isBlank() || id.length() > 128 || value == null) continue;
                clean.put(id, new Source(id, text(value.sourceUrl, "", 512), text(value.title, "Unknown", 256),
                        text(value.artist, "Unknown", 256), value.seconds));
            }
            if (!clean.isEmpty()) sources = Map.copyOf(clean);
        }
        String name = text(e.originalName, e.name(), 255);
        return new Entry(e.hash, e.ext, e.size, name, text(e.title, name, 256), text(e.artist, null, 256),
                e.addedTime, e.lastRequestedTime, e.uploader, sources, e.durationMs);
    }

    private static Loaded parse(Path file) throws IOException {
        if (Files.size(file) > MAX_INDEX_BYTES) throw new IOException("Audio index too large");
        com.google.gson.JsonArray array;
        try (var reader = Files.newBufferedReader(file)) { array = JsonParser.parseReader(reader).getAsJsonArray(); }
        catch (RuntimeException | StackOverflowError bad) { throw new IOException("Audio index is not valid JSON", bad); }
        var data = new HashMap<String, Entry>();
        boolean trusted = true;
        for (var element : array) {
            Entry e = data.size() >= MAX_ENTRIES ? null : sanitize(element);
            if (e == null || data.putIfAbsent(e.hash, e) != null) trusted = false;
        }
        if (!trusted) LogUtils.getLogger().error("Audio index {} had invalid or duplicate records that were ignored", file);
        return new Loaded(data, trusted);
    }

    private Loaded load() throws IOException {
        if (Files.notExists(index, LinkOption.NOFOLLOW_LINKS)) return new Loaded(new HashMap<>(), true);
        var backup = dir.resolve("index.json.bak");
        try {
            var loaded = parse(index);
            if (loaded.trusted) {
                try { Files.copy(index, backup, StandardCopyOption.REPLACE_EXISTING); }
                catch (IOException ex) { LogUtils.getLogger().warn("Cannot refresh audio index backup", ex); }
            }
            return loaded;
        } catch (IOException bad) {
            LogUtils.getLogger().error("Audio index {} is damaged; keeping a copy and trying the previous version", index, bad);
            try { Files.move(index, dir.resolve("index.json.corrupt-" + System.currentTimeMillis()), StandardCopyOption.REPLACE_EXISTING); }
            catch (IOException ex) { LogUtils.getLogger().warn("Cannot set damaged index aside", ex); }
            try {
                if (Files.isRegularFile(backup, LinkOption.NOFOLLOW_LINKS)) return new Loaded(parse(backup).data, false);
            } catch (IOException ex) { LogUtils.getLogger().error("Previous audio index is also unusable", ex); }
            return new Loaded(new HashMap<>(), false);
        }
    }

    // Verify the file is a non-symlink regular file directly inside realDir (L07).
    private boolean safeFile(Path path) {
        Path anchor = realDir;
        if (anchor == null || !Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)) return false;
        try { return anchor.equals(path.toRealPath(LinkOption.NOFOLLOW_LINKS).getParent()); }
        catch (IOException ex) { return false; }
    }

    // Unreferenced audio is set aside for a week instead of being deleted outright.
    private void quarantine(Path file) {
        try {
            if (!safeFile(file)) return;
            var folder = Files.createDirectories(dir.resolve("quarantine"));
            if (AudioFiles.isRedirectedDir(folder) || realDir == null
                    || !realDir.equals(folder.toRealPath().getParent())) return;
            var moved = folder.resolve(file.getFileName().toString());
            AudioFiles.publish(file, moved);
            Files.setLastModifiedTime(moved, java.nio.file.attribute.FileTime.fromMillis(System.currentTimeMillis()));
        } catch (IOException ex) { LogUtils.getLogger().warn("Cannot quarantine {}", file, ex); }
    }

    private void purgeQuarantine() {
        var folder = dir.resolve("quarantine");
        try {
            if (!Files.isDirectory(folder, LinkOption.NOFOLLOW_LINKS) || AudioFiles.isRedirectedDir(folder)) return;
            Path realFolder = folder.toRealPath();
            if (realDir == null || !realDir.equals(realFolder.getParent())) return;
            try (var files = Files.newDirectoryStream(folder)) {
                long limit = System.currentTimeMillis() - QUARANTINE_MS;
                for (Path path : files) {
                    if (!Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)) continue;
                    Path realChild = path.toRealPath(LinkOption.NOFOLLOW_LINKS);
                    if (!realFolder.equals(realChild.getParent())) continue;
                    if (Files.getLastModifiedTime(path).toMillis() < limit) Files.deleteIfExists(path);
                }
            }
        } catch (IOException ex) { LogUtils.getLogger().warn("Cannot purge audio quarantine", ex); }
    }

    AudioStore(Path dir) {
        this.dir = dir;
        index = dir.resolve("index.json");
        ready = submit(() -> {
            try {
                Files.createDirectories(dir);
                boolean redirected = AudioFiles.isRedirectedDir(dir);
                realDir = dir.toRealPath();
                if (redirected) LogUtils.getLogger().warn(
                        "Audio directory {} is redirected (symlink/junction); skipping orphan cleanup", dir);
                var loaded = load();
                var data = loaded.data;
                cleanTemp(dir);
                if (dir.getFileName().toString().equals("audio")) cleanTemp(dir.resolveSibling("tmp"));
                // Audio is published first. Only a cleanly parsed index in a non-redirected directory may set orphans aside.
                if (loaded.trusted && !redirected) {
                    try (var files = Files.newDirectoryStream(dir)) {
                        for (Path path : files) {
                            var name = path.getFileName().toString();
                            var match = AudioFiles.NAME.matcher(name);
                            if (!match.matches() || !safeFile(path)) continue;
                            var e = data.get(match.group(1));
                            if (e==null || !e.name().equals(name)) quarantine(path);
                        }
                    }
                }
                purgeQuarantine();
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
        if (closing) throw new IOException("Store closing");
        if (!entries.containsKey(e.hash) && entries.size() >= MAX_ENTRIES)
            throw new IOException("World audio index is full");
        var next = new HashMap<>(entries);
        next.put(e.hash, e);
        save(next);
    }

    private void save(Map<String, Entry> next) throws IOException {
        Path temp = Files.createTempFile(dir, "index-", ".tmp");
        try {
            Files.writeString(temp, JSON.toJson(next.values()));
            AudioFiles.force(temp);
            AudioFiles.publish(temp, index);
            AudioFiles.forceDirectory(dir);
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
        if (closing) return CompletableFuture.failedFuture(new IOException("Store closing"));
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
        if (!aliases.containsKey(id) && aliases.size() >= MAX_ALIASES) return e;
        aliases.put(id, source);
        var updated = new Entry(e.hash, e.ext, e.size, e.originalName, e.title, e.artist,
                e.addedTime, e.lastRequestedTime, e.uploader, Map.copyOf(aliases), e.durationMs);
        commit(updated);
        return updated;
    }

    CompletableFuture<Boolean> delete(String hash) {
        if (closing) return CompletableFuture.failedFuture(new IOException("Store closing"));
        return submit(() -> {
            ready.join();
            if (closing) throw new CompletionException(new IOException("Store closing"));
            var next = new HashMap<>(entries);
            Entry e = next.remove(hash);
            if (e == null) return false;
            try {
                var previous = entries;
                save(next);
                // A transfer that still holds a lease keeps reading; the file goes when the last lease ends.
                synchronized (this) {
                    if (leases.containsKey(e.name())) { doomed.add(e.name()); return true; }
                }
                try { Files.deleteIfExists(file(e)); }
                catch (IOException ex) { save(previous); throw ex; }
                return true;
            } catch (IOException ex) { throw new CompletionException(ex); }
        });
    }

    // M12: in-flight transfers lease the audio file so a delete cannot pull it away mid-send.
    private final Map<String,Integer> leases = new HashMap<>();
    private final Set<String> doomed = new HashSet<>();
    private synchronized void lease(String name) { leases.merge(name, 1, Integer::sum); doomed.remove(name); }
    void release(Entry e) {
        String name = e.name();
        boolean remove;
        synchronized (this) {
            leases.computeIfPresent(name, (k, n) -> n == 1 ? null : n - 1);
            remove = !leases.containsKey(name) && doomed.remove(name);
        }
        if (!remove) return;
        try {
            submit(() -> {
                var current = entries.get(e.hash);
                if (current != null && current.name().equals(name)) return null; // re-added meanwhile
                try { Files.deleteIfExists(dir.resolve(name)); }
                catch (IOException ex) { LogUtils.getLogger().warn("Deferred audio delete failed for {}", name, ex); }
                return null;
            });
        } catch (RuntimeException ignored) { /* startup quarantine reclaims it */ }
    }

    Path file(Entry e) { return dir.resolve(e.name()); }

    /** Open an entry's audio stream bound to a single handle after verifying containment and exact size. */
    InputStream openStream(Entry e) throws IOException {
        return AudioFiles.openVerified(realDir, file(e), e.size);
    }

    void flush(long now, boolean force) {
        if (!dirty || !force && now-lastFlush < TimeUnit.SECONDS.toNanos(60)) return;
        try { save(entries); }
        catch (IOException ex) { LogUtils.getLogger().error("Cannot flush audio index",ex); }
    }

    void stop() { closing(); drain(() -> flush(System.nanoTime(),true)); }

    CompletableFuture<Entry> request(String hash) { return request(hash, Long.MAX_VALUE); }

    CompletableFuture<Entry> request(String hash, long capacity) { return request(hash, capacity, false); }

    /** Like request, but the caller must call release(entry) when it has finished reading the file. */
    CompletableFuture<Entry> requestLeased(String hash, long capacity) { return request(hash, capacity, true); }

    private CompletableFuture<Entry> request(String hash, long capacity, boolean lease) {
        if (capacity <= 0) return CompletableFuture.failedFuture(new IOException("Invalid capacity"));
        Entry known = entries.get(hash);
        if (known != null && known.size > capacity)
            return CompletableFuture.failedFuture(new IOException("Insufficient capacity"));
        if (closing) return CompletableFuture.failedFuture(new IOException("Store closing"));
        return submit(() -> {
            ready.join();
            try {
                if (closing) throw new IOException("Store closing");
                Entry e = entries.get(hash);
                if (e == null || e.size > capacity || !safeFile(file(e))
                        || Files.size(file(e)) != e.size) throw new IOException("Audio unavailable");
                var updated = new Entry(hash, e.ext, e.size, e.originalName, e.title, e.artist,
                        e.addedTime, System.currentTimeMillis(), e.uploader, e.sources, e.durationMs);
                entries.put(hash,updated);
                dirty = true;
                if (lease) lease(updated.name());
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
        return add(input, title, capacity, source, ticket, null, 0);
    }

    /**
     * Online imports are attributed to the requesting player. When owner is non-null, a NEW entry must fit
     * the owner's remaining quota (same allowance as uploads: upload.playerQuotaMB), checked on the single
     * store thread so concurrent imports cannot overshoot. Re-using an existing hash costs nothing.
     */
    CompletableFuture<Entry> add(Path input, String title, long capacity, Source source, ImportQueue.Ticket ticket,
                                 UUID owner, long ownerQuota) {
        if (closing) return CompletableFuture.failedFuture(new IOException("Store closing"));
        return submit(() -> {
            ready.join();
            try {
                if (closing) throw new IOException("Store closing");
                return store(input, title, capacity, source, ticket, owner, ownerQuota);
            }
            catch (IOException ex) { throw new CompletionException(ex); }
        });
    }

    /** Bytes the owner may still add under quota (never negative). Call before downloading to fail early. */
    long quotaLeft(UUID owner, long quota) throws IOException {
        try { ready.join(); }
        catch (CompletionException ignored) { /* snapshot() reports the IOException */ }
        return Math.max(0, quota - used(owner));
    }

    private Entry store(Path input, String title, long capacity, Source source, ImportQueue.Ticket ticket,
                        UUID owner, long ownerQuota) throws IOException {
        if (ticket!=null) ticket.remaining();
        if (!input.isAbsolute() || input.toString().startsWith("\\\\") || !Files.isRegularFile(input))
            throw new IOException("Expected an absolute server-local file path");
        String name = input.getFileName().toString();
        long originalCapacity=capacity;
        long bytes=Files.size(input);
        if (bytes<=0 || bytes>Math.min(capacity,AudioFiles.MAX)) throw new IOException("Invalid audio size");
        if (ticket==null) {
            // Permit repairing/deduplicating an existing file even at full capacity.
            if (bytes>capacity-used(null)) {
                String key=AudioFiles.copyAndHash(input,OutputStream.nullOutputStream(),bytes);
                if (!entries.containsKey(key)) throw new IOException("World audio storage is full");
                capacity+=bytes;
            }
            reserve(bytes,capacity,false);
        }
        try {
            Path temp = ticket==null ? Files.createTempFile(dir, "import-", ".tmp") : input;
            try {
                String hash;
                try (var out = ticket==null ? Files.newOutputStream(temp) : OutputStream.nullOutputStream()) {
                    hash = AudioFiles.copyAndHash(input, out, bytes);
                }
                long size = Files.size(temp);
                if (size == 0) throw new IOException("Empty audio file");
                var result = AudioFormatSniffer.sniff(temp);
                if (!result.supported()) throw new IOException(result.reason());
                String ext = result.format().extension;
                if (ticket!=null) ticket.remaining();
                Entry existing = entries.get(hash);
                if (existing != null) {
                    Path target = file(existing);
                    if (!safeFile(target) || Files.size(target) != existing.size)
                        AudioFiles.publish(temp, target); // repairs a missing or damaged file
                    if (source == null) return existing;
                    return attach(existing,source.sourceId,source);
                }
                if (entries.values().stream().mapToLong(Entry::size).sum() + size > originalCapacity)
                    throw new IOException("World audio storage is full");
                if (owner != null && used(owner) + size > ownerQuota)
                    throw new IOException("Upload quota exceeded");
                Entry e = new Entry(hash, ext, size, name, title.isBlank() ? name : title,
                        source == null ? "Uploaded" : source.artist, System.currentTimeMillis(), 0, owner,
                        source == null ? null : Map.of(source.sourceId, source), source != null && source.seconds > 0 ? source.seconds * 1000L : result.durationMs());
                AudioFiles.publish(temp, file(e));
                try { commit(e); }
                catch (IOException ex) { Files.deleteIfExists(file(e)); throw ex; }
                return e;
            } finally { Files.deleteIfExists(temp); }
        } finally { if (ticket==null) release(bytes); }
    }
}
