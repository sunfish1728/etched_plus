package com.chenjin.etchedplus;

import net.minecraft.network.Connection;
import net.minecraft.resources.ResourceLocation;
import net.minecraftforge.network.*;
import net.minecraftforge.network.simple.SimpleChannel;

import java.io.*;
import java.nio.file.Files;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.BiConsumer;

public final class Network {
    private static final String VERSION = "5";
    public static final int UPLOAD_BYTES = 24 * 1024;
    // Exact equality also rejects Forge ABSENT and ACCEPTVANILLA during negotiation.
    private static final SimpleChannel CHANNEL = NetworkRegistry.newSimpleChannel(
            new ResourceLocation("etched_plus", "audio"), () -> VERSION, VERSION::equals, VERSION::equals);
    private record CancelDownload(long id) {}
    private record Request(long id, String hash, long capacity) {}
    public static final String UNAVAILABLE = "Audio deleted or unavailable on this server. This disc cannot be played.";
    public record Failure(long id, String reason) {}
    public static volatile BiConsumer<Connection, Object> receiver = (connection, packet) -> {};

    static void register() {
        UploadNetwork.register(CHANNEL);
        EtchNet.register(CHANNEL);
        CHANNEL.messageBuilder(Request.class, 0, NetworkDirection.PLAY_TO_SERVER)
                .encoder((p,b) -> { b.writeLong(p.id); b.writeUtf(p.hash, 64); b.writeLong(p.capacity); })
                .decoder(b -> new Request(b.readLong(), b.readUtf(64), b.readLong()))
                .consumerMainThread((p,ctx) -> {
                    var context = ctx.get();
                    var connection = context.getNetworkManager();
                    var store = EtchedPlus.store;
                    if (context.getSender() == null || !present(connection)) return;
                    var lane = LANES.computeIfAbsent(connection, c -> new Lane(c, IO, TRANSFERS, TimeUnit.MINUTES.toNanos(30)));
                    if (!lane.bucket.take(System.nanoTime(),Config.REQUESTS.get())) {
                        send(connection,new Failure(p.id,"Too many audio requests"));
                        return;
                    }
                    if (p.capacity <= 0 || store == null || !AudioFiles.HASH.matcher(p.hash).matches()) {
                        send(connection, new Failure(p.id, "Invalid request or server stopping"));
                        return;
                    }
                    AudioStore.Entry known;
                    try { known = store.snapshot().get(p.hash); }
                    catch (IOException ex) { send(connection,new Failure(p.id,"Audio index unavailable")); return; }
                    if (known == null || known.size() > p.capacity) {
                        send(connection,new Failure(p.id,known==null ? UNAVAILABLE : "Audio exceeds client cache capacity"));
                        return;
                    }
                    if (lane.pending.containsKey(p.id)) return;
                    var transfer = lane.acquire(p.id);
                    if (transfer == null) {
                        send(connection, new Failure(p.id, "Too many audio requests"));
                        return;
                    }
                    int chunk = Config.CHUNK.get() * 1024, rate = Config.RATE.get() * 1024;
                    store.request(p.hash,p.capacity).whenCompleteAsync((entry, error) -> {
                        if (!transfer.active()) return;
                        if (store != EtchedPlus.store || !connection.isConnected()) {
                            transfer.finish();
                        } else if (error != null) {
                            transfer.finish();
                            send(connection, new Failure(p.id, error instanceof RejectedExecutionException
                                    ? "Audio server busy" : UNAVAILABLE));
                        } else {
                            transfer.start(store, entry, chunk, rate);
                        }
                    }, IO);
                }).add();
        CHANNEL.messageBuilder(CancelDownload.class, 8, NetworkDirection.PLAY_TO_SERVER)
                .encoder((p,b) -> b.writeLong(p.id))
                .decoder(b -> new CancelDownload(b.readLong()))
                .consumerMainThread((p,ctx) -> {
                    var context = ctx.get();
                    if (context.getSender() == null) return;
                    var lane = LANES.get(context.getNetworkManager());
                    if (lane != null) lane.cancel(p.id);
                }).add();
        CHANNEL.messageBuilder(AudioChunk.class, 1, NetworkDirection.PLAY_TO_CLIENT)
                .encoder((p,b) -> {
                    b.writeLong(p.id()); b.writeUtf(p.hash(), 64); b.writeLong(p.total());
                    b.writeLong(p.offset()); b.writeByteArray(p.bytes());
                })
                .decoder(b -> new AudioChunk(b.readLong(), b.readUtf(64), b.readLong(), b.readLong(),
                        b.readByteArray(AudioChunk.MAX_BYTES)))
                .consumerNetworkThread((p,ctx) -> {
                    receiver.accept(ctx.get().getNetworkManager(), p);
                    ctx.get().setPacketHandled(true);
                }).add();
        CHANNEL.messageBuilder(Failure.class, 2, NetworkDirection.PLAY_TO_CLIENT)
                .encoder((p,b) -> { b.writeLong(p.id); b.writeUtf(p.reason, 256); })
                .decoder(b -> new Failure(b.readLong(), b.readUtf(256)))
                .consumerNetworkThread((p,ctx) -> {
                    receiver.accept(ctx.get().getNetworkManager(), p);
                    ctx.get().setPacketHandled(true);
                }).add();
    }

    private static boolean present(Connection c) {
        return c != null && c.isConnected() && (c.isMemoryConnection() || CHANNEL.isRemotePresent(c));
    }

    public static void request(Connection c, long id, String hash, long capacity) throws IOException {
        if (!present(c)) throw new IOException("Server does not have Etched Plus");
        CHANNEL.sendTo(new Request(id, hash, capacity), c, NetworkDirection.PLAY_TO_SERVER);
    }

    public static void cancelDownload(Connection c, long id) {
        if (present(c)) CHANNEL.sendTo(new CancelDownload(id), c, NetworkDirection.PLAY_TO_SERVER);
    }

    public static void upload(Connection c, Object packet) {
        if (present(c)) CHANNEL.sendTo(packet, c, NetworkDirection.PLAY_TO_SERVER);
    }

    static void send(Connection c, Object packet) {
        if (present(c)) CHANNEL.sendTo(packet, c, NetworkDirection.PLAY_TO_CLIENT);
    }

    // Held through the last chunk, bounding callbacks, scheduled pumps and open files together.
    private static final Semaphore TRANSFERS = new Semaphore(256);
    private static final ScheduledThreadPoolExecutor IO = new ScheduledThreadPoolExecutor(1, r -> {
        var t = new Thread(r, "Etched Plus transfers");
        t.setDaemon(true);
        return t;
    });
    static { IO.setRemoveOnCancelPolicy(true); }
    private static final Map<Connection, Lane> LANES = new ConcurrentHashMap<>();

    static void stop() {
        LANES.values().forEach(Lane::cancelAll);
        LANES.clear();
    }

    static void logout(Connection c) {
        var lane = LANES.remove(c);
        if (lane != null) lane.cancelAll();
    }

    static final class Lane {
        final Connection connection;
        final RequestBucket bucket = new RequestBucket(System.nanoTime());
        final Map<Long, Transfer> pending = new ConcurrentHashMap<>();
        final Queue<Transfer> queue = new ArrayDeque<>();
        final ScheduledExecutorService io;
        final Semaphore permits;
        final long lifetime;
        long next = System.nanoTime();
        boolean pumping;

        Lane(Connection connection, ScheduledExecutorService io, Semaphore permits, long lifetime) {
            this.connection = connection;
            this.io = io;
            this.permits = permits;
            this.lifetime = lifetime;
        }

        // Only the server thread admits requests. Arm the deadline before store lookup.
        Transfer acquire(long id) {
            if (pending.containsKey(id) || pending.size() >= 8 || !permits.tryAcquire()) return null;
            var t = new Transfer(id);
            pending.put(id, t);
            t.timer = io.schedule(t::finish, lifetime, TimeUnit.NANOSECONDS);
            return t;
        }

        void cancel(long id) {
            var t = pending.get(id);
            if (t != null && !t.cancelled) {
                t.cancelled = true;
                io.execute(t::finish);
            }
        }

        void cancelAll() { pending.keySet().forEach(this::cancel); }

        // Only the transfer worker touches streams and the round-robin queue.
        void pump() {
            var t = queue.poll();
            if (t != null) t.step();
            pumping = !queue.isEmpty();
            if (pumping) io.schedule(this::pump, Math.max(0L, next - System.nanoTime()), TimeUnit.NANOSECONDS);
        }

        final class Transfer {
            final long id;
            final long deadline = System.nanoTime() + lifetime;
            volatile boolean cancelled;
            ScheduledFuture<?> timer;
            InputStream input;
            AudioStore.Entry entry;
            int block, rate;
            long offset;

            Transfer(long id) { this.id = id; }

            boolean active() {
                if (pending.get(id) != this) return false;
                if (!cancelled && System.nanoTime() - deadline < 0) return true;
                finish();
                return false;
            }

            void finish() {
                if (!pending.remove(id, this)) return;
                if (timer != null) timer.cancel(false);
                queue.remove(this);
                try { if (input != null) input.close(); }
                catch (IOException ignored) {}
                finally { permits.release(); }
            }

            void start(AudioStore store, AudioStore.Entry e, int chunk, int rate) {
                try {
                    input = Files.newInputStream(store.file(e));
                    entry = e;
                    this.rate = rate;
                    block = rate == 0 ? chunk : Math.min(chunk, Math.max(1, rate / 4));
                    queue.add(this);
                    if (!pumping) {
                        pumping = true;
                        io.execute(Lane.this::pump);
                    }
                } catch (IOException ex) {
                    finish();
                    send(connection, new Failure(id, "Cannot open audio file"));
                }
            }

            void step() {
                try {
                    if (!active()) return;
                    if (LANES.get(connection) != Lane.this || !present(connection)) {
                        finish();
                        return;
                    }
                    if (next > System.nanoTime() || !connection.channel().isWritable()) {
                        if (!connection.channel().isWritable())
                            next = Math.max(next, System.nanoTime() + 10000000L);
                        queue.add(this);
                        return;
                    }
                    int length = (int)Math.min(block, entry.size() - offset);
                    byte[] bytes = input.readNBytes(length);
                    if (bytes.length != length) throw new EOFException();
                    if (!active()) return;
                    send(connection, new AudioChunk(id, entry.hash(), entry.size(), offset, bytes));
                    offset += length;
                    next = System.nanoTime() + (rate == 0 ? 0 : length * 1000000000L / rate);
                    if (offset == entry.size()) finish();
                    else queue.add(this);
                } catch (Exception ex) {
                    finish();
                    send(connection, new Failure(id, "Audio transfer failed"));
                }
            }
        }
    }
}
