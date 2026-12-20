package com.chenjin.etchedplus;

import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.network.*;
import net.minecraftforge.network.simple.SimpleChannel;

/**
 * Optional side channel (separate from the audio protocol, so 0.10.0 peers still connect): each side
 * says whether it can run the Etched Plus etching flow. Server sends first on login, the client answers.
 * Legacy peers require intact local hooks. Only the first reply for this connection is accepted.
 */
public final class CompatNet {
    private static final String VERSION = "1";
    private static final SimpleChannel CHANNEL = NetworkRegistry.newSimpleChannel(
            new ResourceLocation("etched_plus", "compat"), () -> VERSION, CompatNet::compatible, CompatNet::compatible);
    private static boolean compatible(String version) {
        return VERSION.equals(version) || NetworkRegistry.ABSENT.equals(version)
                || NetworkRegistry.ACCEPTVANILLA.equals(version);
    }
    record Hello(boolean etching) {}

    private static final java.util.Map<java.util.UUID,net.minecraft.network.Connection> pending=
            new java.util.concurrent.ConcurrentHashMap<>();
    private static boolean answered;

    static boolean waiting(ServerPlayer player) { return pending.get(player.getUUID())==player.connection.connection; }

    public static void connected(net.minecraft.network.Connection connection) {
        if (!CHANNEL.isRemotePresent(connection) && !EtchCompat.etchingSupported())
            connection.disconnect(net.minecraft.network.chat.Component.literal("Etched Plus requires a compatibility-aware server (0.10.1+)"));
    }

    private CompatNet() {}

    static void register() {
        CHANNEL.messageBuilder(Hello.class, 0)
                .encoder((p, b) -> b.writeBoolean(p.etching))
                .decoder(b -> new Hello(b.readBoolean()))
                .consumerNetworkThread((p, ctx) -> {
                    // M07: an unsolicited or repeated Hello is dropped here instead of being queued for the server thread.
                    var context = ctx.get();
                    context.setPacketHandled(true);
                    ServerPlayer sender = context.getSender();
                    if (sender != null) {
                        var connection = sender.connection.connection;
                        if (pending.get(sender.getUUID()) != connection) return;
                        context.enqueueWork(() -> {
                            if (pending.remove(sender.getUUID(), connection))
                                EtchCompat.clientReport(sender.getUUID(), p.etching);
                        });
                    } else {
                        context.enqueueWork(() -> {
                            if (answered) return;
                            answered=true;
                            EtchCompat.serverEtching = p.etching;
                            CHANNEL.reply(new Hello(EtchCompat.etchingSupported()), context);
                        });
                    }
                })
                .add();
    }

    static void login(ServerPlayer player) {
        EtchCompat.forget(player.getUUID());
        try {
            if (CHANNEL.isRemotePresent(player.connection.connection)) {
                pending.put(player.getUUID(),player.connection.connection);
                var connection=player.connection.connection;
                java.util.concurrent.CompletableFuture.delayedExecutor(20,java.util.concurrent.TimeUnit.SECONDS)
                        .execute(()->player.server.execute(()->{
                            if (waiting(player) && connection.isConnected())
                                connection.disconnect(net.minecraft.network.chat.Component.literal("Etched Plus negotiation timed out"));
                        }));
                CHANNEL.send(PacketDistributor.PLAYER.with(() -> player), new Hello(EtchCompat.etchingSupported()));
            } else if (!EtchCompat.etchingSupported()) {
                player.connection.disconnect(net.minecraft.network.chat.Component.literal("Etched Plus requires client 0.10.1+ for fallback"));
            }
        } catch (RuntimeException failure) {
            player.connection.disconnect(net.minecraft.network.chat.Component.literal("Etched Plus negotiation failed"));
        }
    }

    static void logout(ServerPlayer player) { pending.remove(player.getUUID(),player.connection.connection); EtchCompat.forget(player.getUUID()); }

    /** Client: back to the default when leaving a server. */
    public static void disconnected() { answered=false; EtchCompat.serverEtching = true; }
}
