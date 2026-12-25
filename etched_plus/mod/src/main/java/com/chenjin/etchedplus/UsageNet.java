package com.chenjin.etchedplus;

import java.util.*;
import net.minecraft.network.Connection;
import net.minecraft.resources.ResourceLocation;
import net.minecraftforge.network.*;
import net.minecraftforge.network.simple.SimpleChannel;

public final class UsageNet {
    private record Played(String hash) {}
    private static SimpleChannel channel;
    private static final Map<Connection,Long> next = new WeakHashMap<>();
    private static final Map<Connection,Map<String,Long>> sent = new WeakHashMap<>();

    static String playbackHash(String url) {
        return PlusSource.matches(url) ? url.substring(PlusSource.PREFIX.length(),PlusSource.PREFIX.length()+64)
                .toLowerCase(Locale.ROOT) : null;
    }

    public static void play(Connection connection, String url) {
        String hash=playbackHash(url);
        if (hash==null) return;
        try {
            if (channel == null || !connection.isConnected()
                    || !connection.isMemoryConnection() && !channel.isRemotePresent(connection)) return;
            synchronized (sent) {
                var times = sent.computeIfAbsent(connection, k -> new HashMap<>());
                long now = System.nanoTime();
                if (times.containsKey(hash) && now-times.get(hash)<600_000_000_000L) return;
                if (times.size()>=4096) {
                    times.values().removeIf(t -> now-t>=600_000_000_000L);
                    if (times.size()>=4096) return;
                }
                times.put(hash,now);
            }
            channel.sendTo(new Played(hash),connection,NetworkDirection.PLAY_TO_SERVER);
        } catch (RuntimeException ignored) { /* optional telemetry must never interrupt playback */ }
    }

    static synchronized boolean allow(Connection peer,long now) {
        if (next.containsKey(peer) && now-next.get(peer)<250_000_000L) return false;
        next.put(peer,now);
        return true;
    }

    static void register() {
        var accept = NetworkRegistry.acceptMissingOr("1");
        channel = NetworkRegistry.newSimpleChannel(new ResourceLocation("etched_plus","usage"),()->"1",accept,accept);
        channel.messageBuilder(Played.class,0,NetworkDirection.PLAY_TO_SERVER)
                .encoder((p,b)->b.writeBytes(HexFormat.of().parseHex(p.hash)))
                .decoder(b->{
                    if (b.readableBytes()!=32) return new Played("");
                    byte[] bytes=new byte[32];
                    b.readBytes(bytes);
                    return new Played(HexFormat.of().formatHex(bytes));
                }).consumerNetworkThread((p,s)->{
                    var ctx=s.get();
                    ctx.setPacketHandled(true);
                    var store=EtchedPlus.store;
                    if (store!=null && ctx.getSender()!=null && !p.hash.isEmpty()
                            && allow(ctx.getNetworkManager(),System.nanoTime())) store.played(p.hash);
                }).add();
    }
}
