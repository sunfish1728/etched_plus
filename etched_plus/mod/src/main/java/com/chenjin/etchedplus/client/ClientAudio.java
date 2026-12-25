package com.chenjin.etchedplus.client;

import com.chenjin.etchedplus.*;
import gg.moonflower.etched.api.sound.AbstractOnlineSoundInstance;
import net.minecraft.client.resources.sounds.Sound;
import net.minecraft.client.sounds.AudioStream;
import com.chenjin.etchedplus.audio.Loudness;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.network.Connection;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.ClientPlayerNetworkEvent;
import net.minecraftforge.client.event.sound.PlaySoundEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.loading.FMLPaths;

import java.io.*;
import java.lang.ref.WeakReference;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.net.URL;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;

@Mod.EventBusSubscriber(modid = "etched_plus", value = Dist.CLIENT)
public final class ClientAudio {
    private static final ScheduledExecutorService IO = Executors.newSingleThreadScheduledExecutor(r -> {
        var t = new Thread(r, "Etched Plus cache");
        t.setDaemon(true);
        return t;
    });
    private static volatile ClientAudio current;
    private static final DiskCache CACHE = new DiskCache(FMLPaths.GAMEDIR.get().resolve("etched_plus/cache"),hash -> {
        var session=current;
        if (session!=null) session.loudness.remove(hash);
    });
    private final Connection connection;
    private final LoudnessCache loudness=new LoudnessCache();
    // All access to pending transfers and disk state runs on IO.
    private final Map<Long, Download> pending = new HashMap<>();
    // M08: network-thread view of live downloads and queued payload bytes. Anything unknown is dropped
    // before it reaches the cache worker, and a receive backlog fails the download instead of growing.
    private final Set<Long> known = ConcurrentHashMap.newKeySet();
    private final java.util.concurrent.atomic.AtomicLong backlog = new java.util.concurrent.atomic.AtomicLong();
    private static final long MAX_BACKLOG = 4L << 20;
    private static final long LEASE_TIMEOUT_SECONDS = 30;
    private static final Map<String, List<SharedSound>> SHARED_SOUNDS = new ConcurrentHashMap<>();
    private static final Map<Class<?>, List<Field>> URL_FIELDS = new ConcurrentHashMap<>();
    private static volatile Thread soundThread;
    private final DownloadWindow window = new DownloadWindow();
    private long serial;

    private static final class SharedSound {
        final WeakReference<SoundInstance> ref;
        SharedSound(SoundInstance sound) { this.ref = new WeakReference<>(sound); }
    }

    static {
        IO.execute(() -> {
            try { AudioFiles.cleanParts(CACHE.dir); }
            catch (IOException ex) { com.mojang.logging.LogUtils.getLogger().warn("Cache cleanup failed",ex); }
        });
    }

    private ClientAudio(Connection connection) { this.connection = connection; }

    @SubscribeEvent public static void login(ClientPlayerNetworkEvent.LoggingIn event) {
        var session = new ClientAudio(event.getConnection());
        current = session;
        Network.receiver = (connection, packet) -> {
            if (connection == session.connection && current == session) session.accept(packet);
        };
        IO.execute(() -> {
            try {
                Files.createDirectories(CACHE.dir);
                AudioFiles.cleanParts(CACHE.dir);
                CACHE.trim(Config.CACHE.get() * Config.MB, null);
            } catch (IOException ex) { com.mojang.logging.LogUtils.getLogger().warn("Cache cleanup failed", ex); }
        });
        synchronized (SHARED_SOUNDS) { SHARED_SOUNDS.clear(); }
        EtchPlayback.clearActivePreviews();
        PlusSource.client = new PlusSource.Resolver() {
            @Override public URL resolve(String hash, String ext) throws IOException {
                return session.resolve(hash, ext, null);
            }
            @Override public URL resolve(String hash, String ext, PlusSource.CancelToken token) throws IOException {
                return session.resolve(hash, ext, token);
            }
        };
        PlusSource.shared = ClientAudio::isShared;
    }

    @SubscribeEvent public static void logout(ClientPlayerNetworkEvent.LoggingOut event) {
        var session = current;
        if (session == null) return;
        current = null;
        session.loudness.cancel();
        Network.receiver = (connection, packet) -> {};
        PlusSource.shared = url -> false;
        PlusSource.client = (hash, ext) -> { throw new IOException("Disconnected"); };
        synchronized (SHARED_SOUNDS) { SHARED_SOUNDS.clear(); }
        EtchPlayback.clearActivePreviews();
        IO.execute(() -> List.copyOf(session.pending.values()).forEach(d -> d.fail(new IOException("Disconnected"))));
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void playSound(PlaySoundEvent event) {
        soundThread = Thread.currentThread();
        SoundInstance sound = event.getSound();
        if (!(sound instanceof AbstractOnlineSoundInstance) || EtchPlayback.isPreview(sound)) return;
        String url = findOnlineUrl(sound);
        if (url != null) {
            if (PlusSource.matches(url)) share(url.toLowerCase(Locale.ROOT), sound);
            return;
        }
        // Fallback if Etched changed how AbstractOnlineSoundInstance stores its URL.
        for (String active : EtchPlayback.activePreviewUrls()) share(active, sound);
    }

    @SubscribeEvent public static void tick(TickEvent.ClientTickEvent event) {
        if (event.phase != TickEvent.Phase.END || SHARED_SOUNDS.isEmpty()) return;
        soundThread = Thread.currentThread();
        synchronized (SHARED_SOUNDS) {
            var it = SHARED_SOUNDS.entrySet().iterator();
            while (it.hasNext()) {
                var list = it.next().getValue();
                list.removeIf(entry -> {
                    SoundInstance s = entry.ref.get();
                    return s == null || (s instanceof net.minecraft.client.resources.sounds.TickableSoundInstance t && t.isStopped());
                });
                if (list.isEmpty()) it.remove();
            }
        }
    }

    private static void share(String url, SoundInstance sound) {
        synchronized (SHARED_SOUNDS) {
            var list = SHARED_SOUNDS.computeIfAbsent(url, k -> new ArrayList<>());
            list.removeIf(entry -> {
                SoundInstance s = entry.ref.get();
                return s == null || (s instanceof net.minecraft.client.resources.sounds.TickableSoundInstance t && t.isStopped());
            });
            list.add(new SharedSound(sound));
        }
    }

    private static boolean hasSharedSound(String url) {
        if (url == null) return false;
        boolean checkStopped = Thread.currentThread() == soundThread;
        synchronized (SHARED_SOUNDS) {
            List<SharedSound> list = SHARED_SOUNDS.get(url.toLowerCase(Locale.ROOT));
            if (list == null) return false;
            list.removeIf(entry -> {
                SoundInstance s = entry.ref.get();
                return s == null || (checkStopped && s instanceof net.minecraft.client.resources.sounds.TickableSoundInstance t && t.isStopped());
            });
            if (list.isEmpty()) {
                SHARED_SOUNDS.remove(url.toLowerCase(Locale.ROOT));
                return false;
            }
            return true;
        }
    }

    private static boolean isShared(String url) {
        return hasSharedSound(url) || EtchPlayback.hasActivePreview(url);
    }

    private static String findOnlineUrl(SoundInstance sound) {
        var visited = Collections.newSetFromMap(new IdentityHashMap<Object, Boolean>());
        String found = scanUrlObject(sound, AbstractOnlineSoundInstance.class, true, visited);
        if (PlusSource.matches(found)) return found;
        Sound inner = sound.getSound();
        if (inner != null && inner.getClass().getName().startsWith("gg.moonflower.etched.")) {
            String nested = scanUrlObject(inner, Sound.class, false, visited);
            if (PlusSource.matches(nested)) return nested;
            if (found == null) found = nested;
        }
        return found;
    }

    private static String scanUrlObject(Object target, Class<?> stopAt, boolean recurseSound, Set<Object> visited) {
        if (target == null || !visited.add(target)) return null;
        String other = null;
        for (Field f : urlFields(target.getClass(), stopAt)) {
            Object value;
            try { value = f.get(target); }
            catch (IllegalAccessException | RuntimeException ignored) { continue; }
            if (value instanceof String s) {
                if (PlusSource.matches(s)) return s.toLowerCase(Locale.ROOT);
                if (other == null && isHttpUrl(s)) other = s;
            } else if (value instanceof URL u) {
                String s = u.toString();
                if (PlusSource.matches(s)) return s.toLowerCase(Locale.ROOT);
                if (other == null && isHttpUrl(s)) other = s;
            } else if (recurseSound && value instanceof Sound s
                    && s.getClass().getName().startsWith("gg.moonflower.etched.")) {
                String nested = scanUrlObject(s, Sound.class, false, visited);
                if (PlusSource.matches(nested)) return nested;
                if (other == null) other = nested;
            }
        }
        return other;
    }

    private static List<Field> urlFields(Class<?> type, Class<?> stopAt) {
        return URL_FIELDS.computeIfAbsent(type, cls -> {
            var found = new ArrayList<Field>();
            for (Class<?> c = cls; c != null && c != Object.class; c = c.getSuperclass()) {
                for (Field f : c.getDeclaredFields()) {
                    if (Modifier.isStatic(f.getModifiers())) continue;
                    Class<?> ft = f.getType();
                    if (ft == String.class || ft == URL.class || Sound.class.isAssignableFrom(ft)) {
                        try {
                            f.setAccessible(true);
                            found.add(f);
                        } catch (RuntimeException ignored) {}
                    }
                }
                if (c == stopAt) break;
            }
            return List.copyOf(found);
        });
    }

    private static boolean isHttpUrl(String value) {
        return value.startsWith("http://") || value.startsWith("https://");
    }

    private LocalUrl.Handle openUrl(Path file) throws IOException {
        return LocalUrl.of(file, () -> CACHE.acquire(file), () -> CACHE.release(file),
                IO, LEASE_TIMEOUT_SECONDS, TimeUnit.SECONDS);
    }

    public static void opened(String url) {
        var session=current;
        if (session!=null) com.chenjin.etchedplus.UsageNet.play(session.connection,url);
    }

    // Etched calls the factory from thenApplyAsync on the Minecraft worker pool.
    public static AudioStream normalize(String url, AudioStream stream) {
        var session=current;
        if (session==null || !PlusSource.matches(url) || !Config.bool(Config.NORMALIZE_LOUDNESS)) return stream;
        String name=url.substring(url.lastIndexOf('/')+1).toLowerCase(Locale.ROOT);
        if (!AudioFiles.NAME.matcher(name).matches()) return stream;
        String hash=name.substring(0,64);
        CompletableFuture<Loudness.Result> result=session.loudness.lookup(hash);
        if (result==null) {
            // Etched's persistent cache may bypass PlusSource.resolve after a restart.
            result=CompletableFuture.supplyAsync(()-> {
                var existing=session.loudness.lookup(hash);
                if (existing!=null) return existing;
                Path file=CACHE.dir.resolve(name);
                try {
                    if (current==session && CACHE.hit(file,Config.CACHE.get()*Config.MB))
                        session.loudness.verified(file,CACHE,IO);
                } catch (IOException ignored) {}
                return session.loudness.lookup(hash);
            },IO).thenCompose(f->f==null ? CompletableFuture.completedFuture(null) : f);
        }
        try {
            boolean wait=Thread.currentThread()!=soundThread && !net.minecraft.client.Minecraft.getInstance().isSameThread()
                    && !Thread.currentThread().getName().startsWith("Sound");
            var measured=wait ? result.get(3000,TimeUnit.MILLISECONDS) : result.getNow(null);
            if (measured!=null && current==session)
                return LoudnessStream.wrap(stream,measured.gainDb(Config.TARGET_LOUDNESS.get(),Config.MAX_LOUDNESS_BOOST.get(),
                        stream.getFormat().getChannels()==1));
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
        } catch (TimeoutException | ExecutionException ignored) {}
        return stream;
    }

    private void accept(Object packet) {
        long id, bytes = 0;
        if (packet instanceof Network.Failure failure) id = failure.id();
        else if (packet instanceof AudioChunk chunk) {
            id = chunk.id();
            bytes = chunk.bytes().length;
        } else return;
        if (!known.contains(id)) return;
        if (bytes > 0 && backlog.addAndGet(bytes) > MAX_BACKLOG) {
            backlog.addAndGet(-bytes);
            long failed = id;
            try {
                IO.execute(() -> {
                    var d = pending.get(failed);
                    if (d != null) d.fail(new IOException("Audio receive backlog"));
                });
            } catch (RejectedExecutionException ignored) {}
            return;
        }
        long held = bytes;
        try {
            IO.execute(() -> {
                if (held > 0) backlog.addAndGet(-held);
                receive(packet);
            });
        } catch (RejectedExecutionException ex) { if (held > 0) backlog.addAndGet(-held); }
    }

    private URL resolve(String hash, String ext, PlusSource.CancelToken token) throws IOException {
        String name = hash + "." + ext;
        if (!AudioFiles.NAME.matcher(name).matches()) throw new IOException("Unsupported audio format");
        String canonical = PlusSource.url(hash, ext);
        var result = new CompletableFuture<URL>();
        if (token != null) {
            token.onCancel(() -> {
                if (isShared(canonical)) return;
                if (result.completeExceptionally(new IOException("Download cancelled")))
                    abandon(result);
            });
        }
        IO.execute(() -> {
            try {
                if (current != this) throw new IOException("Disconnected");
                if (result.isDone()) return;
                Path file = CACHE.dir.resolve(name);
                for (Download d : pending.values()) {
                    if (d.file.equals(file)) {
                        d.waiters.add(result);
                        return;
                    }
                }
                long capacity = Config.CACHE.get() * Config.MB;
                if (CACHE.hit(file, capacity)) {
                    loudness.verified(file,CACHE,IO);
                    if (result.isDone()) return;
                    var handle = openUrl(file);
                    if (!result.complete(handle.url())) handle.release().run();
                    return;
                }
                var d = new Download(++serial, hash, file, capacity, System.nanoTime(), 0);
                d.waiters.add(result);
                pending.put(d.id, d);
                d.watch();
                begin(d);
            } catch (Exception ex) { result.completeExceptionally(ex); }
        });
        try { return result.get(30, TimeUnit.MINUTES); }
        catch (InterruptedException ex) {
            abandon(result);
            Thread.currentThread().interrupt();
            throw new IOException("Interrupted waiting for audio", ex);
        } catch (ExecutionException ex) {
            Throwable cause = ex.getCause();
            throw new IOException(cause == null ? "Audio download failed" : cause.getMessage(), cause);
        } catch (TimeoutException ex) {
            abandon(result);
            throw new IOException("Audio download timed out", ex);
        }
    }

    private void abandon(CompletableFuture<URL> result) {
        IO.execute(() -> {
            for (Download d : pending.values()) {
                if (!d.waiters.remove(result)) continue;
                if (d.waiters.isEmpty()) d.fail(new IOException("No remaining listeners"));
                return;
            }
        });
    }

    private void begin(Download d) {
        if (pending.get(d.id) != d) return; // cancelled or disconnected during the pause
        try {
            window.enqueue(d.id);
            known.add(d.id);
            pump();
        } catch (IOException ex) { d.fail(ex); }
    }

    private void pump() {
        Long id;
        while (current==this && (id=window.next())!=null) {
            var d = pending.get(id);
            d.last = System.nanoTime();
            try { Network.request(connection,id,d.hash,d.capacity); }
            catch (Exception ex) { d.fail(ex); }
        }
    }

    private void receive(Object message) {
        if (message instanceof Network.Failure failure) {
            var d = pending.get(failure.id());
            if (d != null && window.active(d.id)) {
                d.fail(new IOException(failure.reason()));
                if (Network.UNAVAILABLE.equals(failure.reason())) {
                    var mc = net.minecraft.client.Minecraft.getInstance();
                    mc.execute(() -> {
                        if (current == this) mc.gui.getChat().addMessage(
                                net.minecraft.network.chat.Component.translatable("etched_plus.upload.unavailable"));
                    });
                }
            }
            return;
        }
        AudioChunk chunk = (AudioChunk) message;
        var d = pending.get(chunk.id());
        if (d == null || !window.active(d.id)) return;
        try {
            d.last = System.nanoTime();
            if (d.assembly==null) {
                window.reserve(d.id,chunk.total(),Math.min(d.capacity,AudioFiles.MAX));
                d.assembly = new AudioChunk.Assembly(CACHE.dir,d.id,d.hash,chunk.total());
            }
            if (d.assembly.append(chunk)) {
                CACHE.trim(Config.CACHE.get() * Config.MB - chunk.total(), null);
                d.assembly.publish(d.file);
                loudness.verified(d.file,CACHE,IO);
                var waiters = new ArrayList<>(d.waiters);
                d.close(true);
                for (var w : waiters) {
                    if (w.isDone()) continue;
                    try {
                        var handle = openUrl(d.file);
                        if (!w.complete(handle.url())) handle.release().run();
                    } catch (Exception ex) {
                        w.completeExceptionally(ex);
                    }
                }
            }
        } catch (Exception ex) { d.fail(ex); }
    }

    private final class Download {
        final long id;
        final Path file;
        final List<CompletableFuture<URL>> waiters = new ArrayList<>();
        final String hash;
        final long capacity;
        AudioChunk.Assembly assembly;
        final long start;
        final int retries;
        long last;
        ScheduledFuture<?> timeout;

        Download(long id, String hash, Path file, long capacity, long start, int retries) {
            this.id = id;
            this.file = file;
            this.hash = hash;
            this.capacity = capacity;
            this.start = start;
            this.retries = retries;
            last = start;
        }

        void watch() {
            timeout = IO.scheduleAtFixedRate(() -> {
                long now = System.nanoTime();
                if ((window.active(id) && now - last >= TimeUnit.SECONDS.toNanos(60)) || now - start >= TimeUnit.MINUTES.toNanos(30))
                    fail(new IOException("Audio download timed out"));
            }, 5, 5, TimeUnit.SECONDS);
        }

        // A temporary failure retries one request for all listeners, under a new id so late packets are ignored.
        void fail(Exception ex) {
            boolean again = pending.get(id) == this && current == ClientAudio.this && DownloadRetry.allowed(retries, ex)
                    && System.nanoTime() - start < TimeUnit.MINUTES.toNanos(29);
            close(false);
            waiters.removeIf(CompletableFuture::isDone);
            if (again && !waiters.isEmpty()) {
                var next = new Download(++serial, hash, file, capacity, start, retries + 1);
                next.waiters.addAll(waiters);
                waiters.clear();
                pending.put(next.id, next);
                next.watch();
                IO.schedule(() -> begin(next), DownloadRetry.pauseMillis(retries, Math.random()), TimeUnit.MILLISECONDS);
                return;
            }
            waiters.forEach(w -> w.completeExceptionally(ex));
        }

        void close(boolean completed) {
            if (pending.remove(id)==null) return;
            known.remove(id);
            if (!completed && window.active(id)) {
                try { Network.cancelDownload(connection, id); }
                catch (RuntimeException ex) {
                    com.mojang.logging.LogUtils.getLogger().debug("Cannot cancel audio download", ex);
                }
            }
            window.remove(id);
            timeout.cancel(false);
            try { if (assembly!=null) assembly.close(); } catch (IOException ignored) {}
            IO.execute(ClientAudio.this::pump);
        }
    }
}
