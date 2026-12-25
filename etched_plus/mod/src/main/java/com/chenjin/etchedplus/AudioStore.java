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
    static <T> CompletableFuture<T> submit(java.util.function.Supplier<T> job) {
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
    final LibraryIndex library = new LibraryIndex();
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

    // Leftovers must never keep the store from loading.
    private static void cleanTemp(Path folder) {
        try {
            AudioFiles.cleanParts(folder);
            AudioFiles.clean(folder, java.util.regex.Pattern.compile(
                    "(?:import|index)-[0-9]+[.]tmp|online-[a-f0-9]{8}-(?:[a-f0-9]{4}-){3}[a-f0-9]{12}[.][A-Za-z0-9._-]+"));
        } catch (IOException | DirectoryIteratorException ex) { LogUtils.getLogger().warn("Cannot clean temporary audio files", ex); }
    }

    record Entry(String hash, String ext, long size, String originalName, String title,
                 String artist, long addedTime, long lastRequestedTime, UUID uploader,
                 Map<String, Source> sources, long durationMs, long trashedAt) {
        long lastUse() { return Math.max(addedTime,lastRequestedTime); }
        Entry(String hash,String ext,long size,String originalName,String title,String artist,long addedTime,
              long lastRequestedTime,UUID uploader,Map<String,Source> sources,long durationMs) {
            this(hash,ext,size,originalName,title,artist,addedTime,lastRequestedTime,uploader,sources,durationMs,0);
        }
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
        hasTrash = data.values().stream().anyMatch(e -> e.trashedAt>0);
        reported.keySet().retainAll(data.keySet());
        entries = new ConcurrentHashMap<>(data);
        library.invalidate();
        bySource = Map.copyOf(lookup);
    }

    Entry online(String id) throws IOException {
        ready.join();
        String hash = bySource.get(id);
        Entry e = hash == null ? null : entries.get(hash);
        if (e==null || e.sources==null || !e.sources.containsKey(id)) return null;
        try { return request(hash).join(); }
        catch (CompletionException ex) {
            if (ex.getCause() instanceof IOException && !entries.containsKey(hash)) return null;
            if (!(ex.getCause() instanceof AudioFiles.Damaged)) throw new IOException("Cannot access stored audio",ex);
        }
        // Damaged: use another copy of the same video, else report a miss so a new download repairs it.
        for (Entry other : entries.values())
            if (!other.hash.equals(hash) && other.sources!=null && other.sources.containsKey(id)) {
                try { return request(other.hash).join(); }
                catch (CompletionException ignored) { /* try the next copy */ }
            }
        return null;
    }

    // M13 limits. A bad record is dropped, never allowed to take the whole index down.
    static final int MAX_ENTRIES = 100_000, MAX_ALIASES = 32;
    private static final long MAX_INDEX_BYTES = 128L << 20, QUARANTINE_MS = 7L * 24 * 3600 * 1000;
    private record Loaded(Map<String, Entry> data, boolean trusted, boolean recovered) {}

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
                e.addedTime, e.lastRequestedTime, e.uploader, sources, e.durationMs, Math.max(0,e.trashedAt));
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
        return new Loaded(data, trusted, false);
    }

    private Loaded load() throws IOException {
        var backup = dir.resolve("index.json.bak");
        if (Files.notExists(index, LinkOption.NOFOLLOW_LINKS)) {
            if (unused()) return new Loaded(new HashMap<>(), true, false);
            LogUtils.getLogger().error("Audio index {} is missing although this world has stored audio; trying the previous version", index);
            return previous(backup);
        }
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
            return previous(backup);
        }
    }

    private Loaded previous(Path backup) {
        try {
            if (Files.isRegularFile(backup, LinkOption.NOFOLLOW_LINKS)) return new Loaded(parse(backup).data, false, true);
        } catch (IOException ex) { LogUtils.getLogger().error("Previous audio index is also unusable", ex); }
        LogUtils.getLogger().error("No usable audio index in {}. Audio files are kept, but their discs stay silent until index.json is restored or the songs are added again", dir);
        return new Loaded(new HashMap<>(), false, false);
    }

    /** True for a new world: no trace of an earlier index and no audio. */
    private boolean unused() throws IOException {
        try (var files = Files.newDirectoryStream(dir)) {
            for (Path path : files) {
                String name = path.getFileName().toString();
                if (name.equals("index.json.bak") || name.startsWith("index.json.corrupt-") || AudioFiles.NAME.matcher(name).matches())
                    return false;
            }
        } catch (DirectoryIteratorException ex) { throw ex.getCause(); }
        return true;
    }

    // An index that was lost or damaged once may lack songs, also after it has been saved again.
    // While this file exists, audio without an index entry stays where it is.
    private boolean keepUnindexed(boolean trusted) {
        Path marker = dir.resolve("keep-unindexed");
        if (!Files.notExists(marker, LinkOption.NOFOLLOW_LINKS)) return true;
        if (trusted) return false;
        try { Files.createFile(marker); }
        catch (IOException ex) { LogUtils.getLogger().warn("Cannot create {}", marker, ex); }
        return true;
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

    // Songs set aside while the index was lost come back once it lists them again.
    private void restoreQuarantined(Collection<Entry> known) {
        var folder = dir.resolve("quarantine");
        try {
            if (!Files.isDirectory(folder, LinkOption.NOFOLLOW_LINKS) || AudioFiles.isRedirectedDir(folder)
                    || realDir == null || !realDir.equals(folder.toRealPath().getParent())) return;
        } catch (IOException ex) { LogUtils.getLogger().warn("Cannot check audio quarantine", ex); return; }
        for (Entry e : known) {
            Path file = folder.resolve(e.name());
            if (e.trashedAt > 0 || !Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)
                    || !Files.notExists(file(e), LinkOption.NOFOLLOW_LINKS)) continue;
            try {
                if (Files.size(file) != e.size || !AudioFiles.copyAndHash(file, OutputStream.nullOutputStream(), e.size).equals(e.hash)) continue;
                AudioFiles.publish(file, file(e));
                LogUtils.getLogger().info("Restored {} from quarantine", e.name());
            } catch (IOException ex) { LogUtils.getLogger().warn("Cannot restore {} from quarantine", e.name(), ex); }
        }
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

    static final long DAY = 86_400_000L;
    long nextCleanup=System.nanoTime()+TimeUnit.MINUTES.toNanos(10);
    private volatile boolean hasTrash;
    boolean snapshotHasNoTrash() { return !hasTrash; }
    private long epoch;
    private boolean cleanupSafe;
    private final Path trash;

    private boolean safeTrash() throws IOException {
        return !AudioFiles.isRedirectedDir(dir) && Files.isDirectory(trash,LinkOption.NOFOLLOW_LINKS)
                && !AudioFiles.isRedirectedDir(trash) && realDir.equals(trash.toRealPath().getParent());
    }

    private boolean inTrash(Entry e) throws IOException {
        Path path = trash.resolve(e.name());
        return Files.isRegularFile(path,LinkOption.NOFOLLOW_LINKS) && Files.size(path)==e.size;
    }

    // Moves never remove the index record. After a crash the sole physical copy wins,
    // with a fresh retention period if the timestamp had not reached disk yet.
    private void recover(boolean trusted) {
        try {
            if (AudioFiles.isRedirectedDir(dir)) return;
            Files.createDirectories(trash);
            if (!safeTrash()) return;
            long now = System.currentTimeMillis();
            var marker = dir.resolve("usage-v1");
            if (Files.notExists(marker,LinkOption.NOFOLLOW_LINKS)) {
                Files.createFile(marker);
                AudioFiles.forceDirectory(dir);
            }
            if (!Files.isRegularFile(marker,LinkOption.NOFOLLOW_LINKS)) return;
            epoch = Files.getLastModifiedTime(marker,LinkOption.NOFOLLOW_LINKS).toMillis();
            for (Entry e : entries.values()) {
                if (e.trashedAt==0 && inTrash(e) && Files.notExists(file(e),LinkOption.NOFOLLOW_LINKS))
                    update(e,e.lastRequestedTime,now);
                else if (e.trashedAt>0 && safeFile(file(e)) && Files.size(file(e))==e.size
                        && Files.notExists(trash.resolve(e.name()),LinkOption.NOFOLLOW_LINKS))
                    update(e,now,0);
            }
            cleanupSafe = trusted && epoch>0;
        } catch (IOException ex) { LogUtils.getLogger().warn("Audio cleanup disabled",ex); }
    }

    private Entry update(Entry e,long requested,long trashed) {
        var changed = new Entry(e.hash,e.ext,e.size,e.originalName,e.title,e.artist,e.addedTime,
                requested,e.uploader,e.sources,e.durationMs,trashed);
        if (trashed>0) hasTrash=true;
        entries.put(e.hash,changed);
        library.invalidate();
        dirty = true;
        return changed;
    }

    private void move(Path from,Path to) throws IOException {
        if (!Files.notExists(to,LinkOption.NOFOLLOW_LINKS)) throw new IOException("Destination occupied");
        Files.move(from,to,StandardCopyOption.ATOMIC_MOVE);
        AudioFiles.forceDirectory(trash);
        AudioFiles.forceDirectory(dir);
    }

    // Store thread only. Unknown existence (including access denied) is never a miss.
    Entry lookup(String hash) throws IOException {
        Entry e=entries.get(hash);
        if (e==null || e.trashedAt==0 && !Files.notExists(file(e),LinkOption.NOFOLLOW_LINKS)) return e;
        if (Files.notExists(trash,LinkOption.NOFOLLOW_LINKS) && !AudioFiles.isRedirectedDir(dir))
            Files.createDirectories(trash);
        if (!safeTrash()) throw new IOException("Unsafe trash directory");
        if (!Files.notExists(trash.resolve(e.name()),LinkOption.NOFOLLOW_LINKS)) {
            if (e.trashedAt>0) return e;
            if (!inTrash(e)) throw new IOException("Trash unavailable");
            return update(e,e.lastRequestedTime,System.currentTimeMillis());
        }
        if (!Files.notExists(file(e),LinkOption.NOFOLLOW_LINKS)) {
            try (var ignored=openStream(e)) { return update(e,System.currentTimeMillis(),0); }
        }
        var next=new HashMap<>(entries);
        next.remove(hash);
        save(next); // also rebuilds the source aliases
        return null;
    }

    Entry reuse(Entry e) throws IOException {
        return e.trashedAt>0 || e.lastUse()<System.currentTimeMillis()-600_000 ? touch(e) : e;
    }

    private Entry touch(Entry e) throws IOException {
        if (closing) throw new IOException("Store closing");
        if (e.trashedAt>0) {
            if (!safeTrash() || !inTrash(e)) throw new IOException("Trash unavailable");
            move(trash.resolve(e.name()),file(e));
        }
        return update(e,System.currentTimeMillis(),0);
    }

    private final Map<String,Long> reported=new HashMap<>();

    void played(String hash) { played(hash,System.currentTimeMillis()); }

    void played(String hash,long now) {
        if (closing || !entries.containsKey(hash)) return;
        submit(() -> {
            var e=entries.get(hash);
            if (e==null || closing || reported.containsKey(hash) && now-reported.get(hash)<600_000) return null;
            reported.put(hash,now);
            if (e.trashedAt>0) {
                if (now>e.trashedAt) update(e,e.lastRequestedTime,now);
            } else if (now>e.lastUse()) update(e,now,0);
            return null;
        });
    }

    private synchronized boolean leased(Entry e) { return leases.containsKey(e.name()); }

    record Summary(int count,long bytes,List<String> titles,int purged,int failed) {}
    private record Preview(long expires,long cutoff,List<Entry> items) {}
    private final Map<Object,Preview> previews = new LinkedHashMap<>();

    enum Action { PREVIEW, CONFIRM, RESTORE, STATUS, DAILY }

    CompletableFuture<Summary> cleanup(Action action,Object owner,int days,int retention,String hash,Set<String> protectedHashes,long now) {
        return submit(() -> {
            ready.join();
            try {
                if (closing || !cleanupSafe || !safeTrash()) throw new IOException("Audio cleanup unavailable");
                long clock = System.nanoTime();
                previews.values().removeIf(p -> clock-p.expires>=0);
                long cutoff = now-Math.max(1,days)*DAY;
                List<Entry> items;
                if (action==Action.CONFIRM) {
                    var preview = previews.remove(owner);
                    if (preview==null) return null;
                    items = preview.items;
                    cutoff = preview.cutoff;
                } else items = new ArrayList<>(entries.values());
                var selected = new ArrayList<Entry>();
                long bytes=0;
                int purged=0, failed=0;
                for (Entry e : items) {
                    if (closing) break;
                    try {
                        if (action==Action.STATUS) {
                            if (e.trashedAt==0) continue;
                        } else {
                            var current=entries.get(e.hash);
                            if (current==null || current.lastUse()!=e.lastUse() || current.trashedAt!=e.trashedAt
                                    || !current.name().equals(e.name()) || leased(current)) continue;
                            e=current;
                            if (action==Action.RESTORE) {
                                if (e.trashedAt==0 || !("all".equals(hash) || e.hash.equals(hash))) continue;
                                touch(e);
                            } else {
                                if (protectedHashes.contains(e.hash) || e.lastUse()>now-DAY) continue;
                                if (e.trashedAt>0) {
                                    if (action==Action.DAILY && e.trashedAt<=now-retention*DAY
                                            && Files.notExists(file(e),LinkOption.NOFOLLOW_LINKS)) {
                                        // Retry the index half if interrupted after permanent deletion.
                                        Path path=trash.resolve(e.name());
                                        if (inTrash(e)) Files.delete(path);
                                        else if (!Files.notExists(path,LinkOption.NOFOLLOW_LINKS)) throw new IOException("Trash unavailable");
                                        entries.remove(e.hash);
                                        library.invalidate();
                                        dirty=true;
                                        purged++;
                                    }
                                    continue;
                                }
                                if (e.lastUse()>cutoff || action==Action.DAILY && (days<=0 || epoch>cutoff)) continue;
                                if (!safeFile(file(e)) || Files.size(file(e))!=e.size
                                        || !Files.notExists(trash.resolve(e.name()),LinkOption.NOFOLLOW_LINKS)) throw new IOException("Audio unavailable or destination occupied");
                                if (action!=Action.PREVIEW) {
                                    move(file(e),trash.resolve(e.name()));
                                    update(e,e.lastRequestedTime,now);
                                }
                            }
                        }
                        selected.add(e);
                        bytes+=e.size;
                    } catch (IOException | SecurityException ex) {
                        failed++;
                        LogUtils.getLogger().warn("Audio cleanup {} failed for {}",action,e.hash,ex);
                    }
                }
                if (purged>0) AudioFiles.forceDirectory(trash);
                if (action==Action.PREVIEW) {
                    selected.sort(Comparator.comparingLong(Entry::lastUse));
                    if (previews.size()>=16 && !previews.containsKey(owner)) previews.remove(previews.keySet().iterator().next());
                    previews.put(owner,new Preview(System.nanoTime()+60_000_000_000L,cutoff,selected));
                } else if (dirty && action!=Action.STATUS) save(entries);
                if (action!=Action.STATUS)
                    LogUtils.getLogger().info("Audio cleanup {}: {} {} tracks ({} bytes), purged {}, failed {}",action,
                            action==Action.PREVIEW ? "selected" : action==Action.RESTORE ? "restored" : "moved",
                            selected.size(),bytes,purged,failed);
                return new Summary(selected.size(),bytes,selected.stream().limit(5).map(e->text(e.title,e.name(),64)).toList(),purged,failed);
            } catch (IOException ex) { throw new CompletionException(ex); }
        });
    }

    AudioStore(Path dir) {
        this.dir = dir;
        trash = dir.resolve("trash");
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
                if (!keepUnindexed(loaded.trusted) && !redirected) {
                    try (var files = Files.newDirectoryStream(dir)) {
                        for (Path path : files) {
                            var name = path.getFileName().toString();
                            var match = AudioFiles.NAME.matcher(name);
                            if (!match.matches() || !safeFile(path)) continue;
                            var e = data.get(match.group(1));
                            if (e==null || !e.name().equals(name)) quarantine(path);
                        }
                    } catch (IOException | DirectoryIteratorException ex) { LogUtils.getLogger().warn("Cannot check for unused audio", ex); }
                }
                restoreQuarantined(data.values());
                purgeQuarantine();
                install(data);
                recover(loaded.trusted);
                if (loaded.recovered) {
                    dirty = true;
                    flush(System.nanoTime(), true);
                }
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
            if (Files.size(temp)>MAX_INDEX_BYTES) throw new IOException("Audio index too large");
            AudioFiles.force(temp);
            AudioFiles.publish(temp, index);
            AudioFiles.forceDirectory(dir);
            dirty = false;
            lastFlush = System.nanoTime();
            install(next);
        } finally { Files.deleteIfExists(temp); }
    }

    long used(UUID player) throws IOException {
        return snapshot().values().stream().filter(e -> e.trashedAt==0).filter(e -> player == null || player.equals(e.uploader))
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
                e.addedTime, e.lastRequestedTime, e.uploader, Map.copyOf(aliases), e.durationMs, e.trashedAt);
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
                try {
                    if (e.trashedAt>0 && !safeTrash()) throw new IOException("Unsafe trash");
                    Files.deleteIfExists(e.trashedAt>0 ? trash.resolve(e.name()) : file(e));
                }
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

    CompletableFuture<Entry> request(String hash, long capacity) { return request(hash, capacity, false, null); }

    /** Like request, but the caller must call release(entry) when it has finished reading the file. */
    CompletableFuture<Entry> requestLeased(String hash, long capacity) { return request(hash, capacity, true, null); }

    CompletableFuture<Entry> request(String hash,String ext) {
        return request(hash,Long.MAX_VALUE,false,ext);
    }

    private CompletableFuture<Entry> request(String hash, long capacity, boolean lease,String ext) {
        if (capacity <= 0) return CompletableFuture.failedFuture(new IOException("Invalid capacity"));
        Entry known = entries.get(hash);
        if (known != null && known.size > capacity)
            return CompletableFuture.failedFuture(new IOException("Insufficient capacity"));
        if (closing) return CompletableFuture.failedFuture(new IOException("Store closing"));
        return submit(() -> {
            ready.join();
            try {
                if (closing) throw new IOException("Store closing");
                Entry e = lookup(hash);
                if (e==null || e.size>capacity || ext!=null && !ext.equals(e.ext))
                    throw new IOException("Audio unavailable");
                if (e.trashedAt>0) e=touch(e);
                try (var ignored=openStream(e)) { /* verify readability and size on the same handle */ }
                var updated=update(e,System.currentTimeMillis(),0);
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
        if (bytes<=0 || bytes>AudioFiles.MAX) throw new IOException("Invalid audio size");
        if (ticket==null) {
            // Permit repairing/deduplicating an existing file even at full capacity.
            if (bytes>capacity-used(null)-reserved) {
                String key=AudioFiles.copyAndHash(input,OutputStream.nullOutputStream(),bytes);
                var known = lookup(key);
                if (known==null) throw new IOException("World audio storage is full");
                if (known.trashedAt>0) {
                    var restored=touch(known);
                    return source==null ? restored : attach(restored,source.sourceId,source);
                }
                capacity=used(null)+reserved+bytes;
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
                Entry existing = lookup(hash);
                if (existing != null) {
                    existing = reuse(existing);
                    Path target = file(existing);
                    if (!safeFile(target) || Files.size(target) != existing.size)
                        AudioFiles.publish(temp, target); // repairs a missing or damaged file
                    if (source == null) return existing;
                    return attach(existing,source.sourceId,source);
                }
                if (used(null) + size > originalCapacity)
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
