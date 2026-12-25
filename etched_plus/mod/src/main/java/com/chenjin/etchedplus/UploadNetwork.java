package com.chenjin.etchedplus;

import com.mojang.logging.LogUtils;
import net.minecraft.network.Connection;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.network.NetworkDirection;
import net.minecraftforge.network.NetworkEvent;
import net.minecraftforge.network.simple.SimpleChannel;
import java.io.IOException;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.*;

public final class UploadNetwork {
    public record Limits(boolean enabled, long max, List<String> formats) {}
    public record Begin(long id, String name, long size, String hash) {}
    public record Part(AudioChunk chunk) {}
    public record Cancel(long id) {}
    // Empty message acknowledges bytes, nonempty message is a terminal URL or error.
    public record Reply(long id, long offset, String message) {}
    public static volatile BiConsumer<Connection,Object> receiver = (c,p) -> {};
    private static final Map<Connection, Peer> peers = new ConcurrentHashMap<>();
    private static volatile Uploads uploads;

    static void register(SimpleChannel channel) {
        channel.messageBuilder(Limits.class, 3, NetworkDirection.PLAY_TO_CLIENT)
                .encoder((p,b) -> {
                    b.writeBoolean(p.enabled).writeLong(p.max);
                    b.writeCollection(p.formats, (buf,f) -> buf.writeUtf(f,10));
                })
                .decoder(b -> new Limits(b.readBoolean(), b.readLong(),
                        b.readCollection(net.minecraft.network.FriendlyByteBuf.limitValue(ArrayList::new,128),
                                buf -> buf.readUtf(10))))
                .consumerMainThread((p,c) -> receiver.accept(c.get().getNetworkManager(), p)).add();
        channel.messageBuilder(Begin.class, 4, NetworkDirection.PLAY_TO_SERVER)
                .encoder((p,b) -> { b.writeLong(p.id); b.writeUtf(p.name,255); b.writeLong(p.size); b.writeUtf(p.hash,64); })
                .decoder(b -> new Begin(b.readLong(), b.readUtf(255), b.readLong(), b.readUtf(64)))
                .consumerNetworkThread(UploadNetwork::receive).add();
        channel.messageBuilder(Part.class, 5, NetworkDirection.PLAY_TO_SERVER)
                .encoder((p,b) -> {
                    var a = p.chunk;
                    b.writeLong(a.id()); b.writeUtf(a.hash(),64); b.writeLong(a.total()).writeLong(a.offset());
                    b.writeByteArray(a.bytes());
                })
                .decoder(b -> new Part(new AudioChunk(b.readLong(), b.readUtf(64), b.readLong(),
                        b.readLong(), b.readByteArray(Network.UPLOAD_BYTES))))
                .consumerNetworkThread(UploadNetwork::receive).add();
        channel.messageBuilder(Cancel.class, 6, NetworkDirection.PLAY_TO_SERVER)
                .encoder((p,b) -> b.writeLong(p.id)).decoder(b -> new Cancel(b.readLong()))
                .consumerNetworkThread(UploadNetwork::receive).add();
        channel.messageBuilder(Reply.class, 7, NetworkDirection.PLAY_TO_CLIENT)
                .encoder((p,b) -> { b.writeLong(p.id).writeLong(p.offset); b.writeUtf(p.message,256); })
                .decoder(b -> new Reply(b.readLong(), b.readLong(), b.readUtf(256)))
                .consumerMainThread((p,c) -> receiver.accept(c.get().getNetworkManager(), p)).add();
    }

    private static long now() { return System.nanoTime()/1_000_000; }

    static void start(AudioStore store, Path tmp) {
        var sessions = new Uploads(store, tmp);
        uploads = sessions;
        AudioStore.IO.execute(() -> {
            try { sessions.clean(); }
            catch (IOException e) { LogUtils.getLogger().error("Cannot prepare upload directory", e); }
        });
    }

    static void login(ServerPlayer player) {
        var peer = new Peer(player.connection.connection, player.getUUID(), player.getGameProfile().getName(), uploads);
        peers.put(peer.connection, peer);
        peer.update(player, Uploads.Policy.read());
    }

    static void tick(MinecraftServer server) {
        var sessions = uploads;
        if (sessions == null || server.getTickCount()%20 != 0) return;
        var policy = Uploads.Policy.read();
        for (var player : server.getPlayerList().getPlayers()) {
            var peer = peers.get(player.connection.connection);
            if (peer != null) peer.update(player, policy);
        }
        var store = EtchedPlus.store;
        if (store!=null) Cleanup.tick(server,store);
        try { AudioStore.IO.execute(() -> {
            if (store!=null) store.flush(System.nanoTime(),false);
            for (var s : sessions.expire(now())) {
                var peer = (Peer)s.owner();
                if (peer.current()) peer.reply(s.id(), -1, "Upload timed out");
            }
        }); } catch (java.util.concurrent.RejectedExecutionException busy) { /* retry next tick interval */ }
    }

    static void logout(Connection c) {
        Peer peer = peers.remove(c);
        if (peer != null) try { AudioStore.IO.execute(() -> peer.sessions.cancel(peer, peer.player)); }
        catch (java.util.concurrent.RejectedExecutionException busy) { /* expire() reclaims disconnected uploads */ }
    }

    static void stop() {
        peers.clear();
        var sessions = uploads;
        if (sessions != null) AudioStore.drain(sessions::closeAll);
        uploads = null;
    }

    private static void receive(Object packet, Supplier<NetworkEvent.Context> context) {
        var ctx = context.get();
        ctx.setPacketHandled(true);
        var peer = peers.get(ctx.getNetworkManager());
        if (peer != null) peer.enqueue(packet);
    }

    private static final class Peer {
        final Connection connection;
        final UUID player;
        final String artist;
        final Uploads sessions;
        volatile Uploads.Policy policy;
        volatile int level;
        long window;
        int queued, count, controls;
        boolean rejected;
        long blockedUntil;

        Peer(Connection c, UUID player, String artist, Uploads sessions) {
            connection = c;
            this.player = player;
            this.artist = artist;
            this.sessions = sessions;
        }

        void update(ServerPlayer p, Uploads.Policy next) {
            int permission = 4;
            while (permission > 0 && !p.hasPermissions(permission)) permission--;
            boolean changed = !next.equals(policy) || permission != level;
            level = permission;
            policy = next;
            if (changed) Network.send(connection, new Limits(next.enabled() && level >= next.level(),
                    next.max(), next.formats()));
        }

        // Bound pending work before handing packets to the store thread.
        synchronized void enqueue(Object packet) {
            long t = now();
            if (t - window >= 1000) { window = t; count = controls = 0; }
            if (rejected || t < blockedUntil) return;
            try {
                if (++count > 160 || queued >= 16 || (!(packet instanceof Part) && ++controls > 12)) {
                    rejected = true;
                    blockedUntil = t + 1000;
                    AudioStore.IO.execute(() -> {
                        try {
                            if (!current()) return;
                            var s = sessions.session(this, player);
                            if (s != null) sessions.cancel(this, player);
                            reply(s == null ? id(packet) : s.id(), -1, "Upload packet rate exceeded");
                        } finally { synchronized (this) { rejected = false; } }
                    });
                    return;
                }
                queued++;
                AudioStore.IO.execute(() -> {
                    try { handle(packet); }
                    finally { synchronized (this) { queued--; } }
                });
            } catch (java.util.concurrent.RejectedExecutionException busy) {
                if (rejected) rejected = false;
                else queued--;
                reply(id(packet),-1,"Audio server busy");
            }
        }

        long id(Object packet) {
            return packet instanceof Begin b ? b.id : packet instanceof Part a ? a.chunk.id() : ((Cancel)packet).id;
        }

        // Same world generation: still the registered peer and the Uploads instance has not been replaced or closed.
        boolean current() { return peers.get(connection) == this && uploads == sessions; }

        void handle(Object packet) {
            if (!current() || !connection.isConnected()) return;
            long id = id(packet);
            try {
                AudioStore.Entry entry;
                long offset = 0;
                if (packet instanceof Begin b) {
                    entry = sessions.begin(this, player, artist, level, policy, id, b.name, b.size, b.hash, now());
                } else {
                    var s = sessions.session(this, player);
                    if (s == null || s.id() != id) return;
                    if (packet instanceof Cancel) {
                        sessions.cancel(this, player);
                        return;
                    }
                    var a = ((Part)packet).chunk;
                    entry = sessions.append(this, player, level, policy, a, now());
                    offset = a.offset() + a.bytes().length;
                }
                if (entry == null) reply(id, offset, "");
                else reply(id, entry.size(), PlusSource.PREFIX + entry.name());
            } catch (Exception ex) {
                String reason = ex.getMessage();
                if (ex.getClass() != IOException.class || reason == null || reason.length() > 200) {
                    LogUtils.getLogger().warn("Upload failed", ex);
                    reason = "Server storage error";
                }
                reply(id, -1, reason);
            }
        }

        void reply(long id, long offset, String message) {
            if (connection.isConnected()) Network.send(connection, new Reply(id, offset, message));
        }
    }
}
