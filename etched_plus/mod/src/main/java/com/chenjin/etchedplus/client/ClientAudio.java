package com.chenjin.etchedplus.client;

import com.chenjin.etchedplus.*;
import net.minecraft.network.Connection;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.ClientPlayerNetworkEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.loading.FMLPaths;

import java.io.*;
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
    private static final DiskCache CACHE = new DiskCache(FMLPaths.GAMEDIR.get().resolve("etched_plus/cache"));
    private static volatile ClientAudio current;
    private final Connection connection;
    // All access to pending transfers and disk state runs on IO.
    private final Map<Long, Download> pending = new HashMap<>();
    private final DownloadWindow window = new DownloadWindow();
    private long serial;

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
            if (connection == session.connection) IO.execute(() -> session.receive(packet));
        };
        IO.execute(() -> {
            try {
                Files.createDirectories(CACHE.dir);
                AudioFiles.cleanParts(CACHE.dir);
                CACHE.trim(Config.CACHE.get() * Config.MB, null);
            } catch (IOException ex) { com.mojang.logging.LogUtils.getLogger().warn("Cache cleanup failed", ex); }
        });
        PlusSource.client = session::resolve;
    }

    @SubscribeEvent public static void logout(ClientPlayerNetworkEvent.LoggingOut event) {
        var session = current;
        if (session == null) return;
        current = null;
        Network.receiver = (connection, packet) -> {};
        PlusSource.client = (hash, ext) -> { throw new IOException("Disconnected"); };
        IO.execute(() -> List.copyOf(session.pending.values()).forEach(d -> d.fail(new IOException("Disconnected"))));
    }

    private URL resolve(String hash, String ext) throws IOException {
        String name = hash + "." + ext;
        if (!AudioFiles.NAME.matcher(name).matches()) throw new IOException("Unsupported audio format");
        var result = new CompletableFuture<URL>();
        IO.execute(() -> {
            try {
                if (current != this) throw new IOException("Disconnected");
                Path file = CACHE.dir.resolve(name);
                for (Download d : pending.values()) {
                    if (d.file.equals(file)) {
                        d.waiters.add(result);
                        return;
                    }
                }
                long capacity = Config.CACHE.get() * Config.MB;
                if (CACHE.hit(file, capacity)) {
                    result.complete(LocalUrl.of(file));
                    return;
                }
                var d = new Download(++serial, hash, file, result, capacity);
                window.enqueue(d.id);
                pending.put(d.id, d);
                d.watch();
                pump();
            } catch (Exception ex) { result.completeExceptionally(ex); }
        });
        try { return result.get(30, TimeUnit.MINUTES); }
        catch (InterruptedException ex) {
            abandon(result);
            Thread.currentThread().interrupt();
            throw new IOException("Interrupted waiting for audio", ex);
        } catch (ExecutionException ex) { throw new IOException(ex.getCause().getMessage(), ex.getCause()); }
        catch (TimeoutException ex) {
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
                URL url = LocalUrl.of(d.file);
                d.close(true);
                d.waiters.forEach(w -> w.complete(url));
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
        final long start = System.nanoTime();
        long last = start;
        ScheduledFuture<?> timeout;

        Download(long id, String hash, Path file, CompletableFuture<URL> result, long capacity) throws IOException {
            this.id = id;
            this.file = file;
            waiters.add(result);
            this.hash = hash;
            this.capacity = capacity;
        }

        void watch() {
            timeout = IO.scheduleAtFixedRate(() -> {
                long now = System.nanoTime();
                if ((window.active(id) && now - last >= TimeUnit.SECONDS.toNanos(60)) || now - start >= TimeUnit.MINUTES.toNanos(30))
                    fail(new IOException("Audio download timed out"));
            }, 5, 5, TimeUnit.SECONDS);
        }

        void fail(Exception ex) {
            close(false);
            waiters.forEach(w -> w.completeExceptionally(ex));
        }

        void close(boolean completed) {
            if (pending.remove(id)==null) return;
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
