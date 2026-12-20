package com.chenjin.etchedplus;

import com.chenjin.etchedplus.EtchRules.*;
import net.minecraft.core.BlockPos;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.*;
import net.minecraftforge.network.*;
import net.minecraftforge.network.simple.SimpleChannel;
import java.util.function.Consumer;

public final class EtchNet {
    private static SimpleChannel channel;
    public static Consumer<Object> receive = ignored -> {};
    public record Status(int menu,long token,String url,Stage stage,int value,Component reason,
                         String title,String artist,int seconds,Source source) {
        void write(FriendlyByteBuf b) {
            b.writeVarInt(menu).writeLong(token);
            b.writeUtf(url).writeEnum(stage).writeVarInt(value).writeComponent(reason);
            b.writeUtf(title).writeUtf(artist).writeInt(seconds);
            b.writeEnum(source);
        }
        Status(FriendlyByteBuf b) {
            this(b.readVarInt(),b.readLong(),b.readUtf(),b.readEnum(Stage.class),b.readVarInt(),b.readComponent(),
                    b.readUtf(),b.readUtf(),b.readInt(),b.readEnum(Source.class));
        }
    }
    public record Start(ResourceLocation dimension,BlockPos pos,long start,int ticks,int primary,int secondary,
                        int disc,String track,String owner,java.util.List<VinylData.Layer> layers) {
        void write(FriendlyByteBuf b) {
            b.writeResourceLocation(dimension).writeBlockPos(pos).writeLong(start);
            b.writeInt(ticks).writeInt(primary).writeInt(secondary).writeInt(disc);
            b.writeUtf(track).writeUtf(owner);
            b.writeCollection(layers,(buf,l)->{
                buf.writeEnum(l.pattern()).writeInt(l.color()).writeBoolean(l.clear());
            });
        }
        Start(FriendlyByteBuf b) {
            this(b.readResourceLocation(),b.readBlockPos(),b.readLong(),b.readInt(),b.readInt(),b.readInt(),
                    b.readInt(),b.readUtf(),b.readUtf(),b.readCollection(
                            FriendlyByteBuf.limitValue(java.util.ArrayList::new,6),
                            buf->new VinylData.Layer(buf.readEnum(VinylPattern.class),buf.readInt(),buf.readBoolean())));
        }
    }
    public record End(ResourceLocation dimension,BlockPos pos,boolean cancelled) {}
    private record Etch(int menu,long token) {}
    private static final java.util.Map<net.minecraft.network.Connection,Gate> GATES=
            java.util.Collections.synchronizedMap(new java.util.WeakHashMap<>());
    private static final class Gate {
        private long window;
        private int count,pending;
        synchronized boolean admit() {
            long now=System.nanoTime();
            if (now-window>=1_000_000_000L) { window=now; count=0; }
            if (++count>4 || pending>=4) return false;
            pending++;
            return true;
        }
        synchronized void done() { pending--; }
    }
    public static void submit(Status status) { channel.sendToServer(new Etch(status.menu,status.token)); }
    static void send(ServerPlayer player,Object packet) {
        channel.send(PacketDistributor.PLAYER.with(()->player),packet);
    }
    static void tracking(ServerLevel level,BlockPos pos,Object packet) {
        var chunk=level.getChunkSource().getChunkNow(pos.getX()>>4,pos.getZ()>>4);
        if (chunk!=null) channel.send(PacketDistributor.TRACKING_CHUNK.with(()->chunk),packet);
    }
    static void register(SimpleChannel c) {
        channel=c;
        c.messageBuilder(Status.class,9,NetworkDirection.PLAY_TO_CLIENT)
                .encoder(Status::write).decoder(Status::new).consumerMainThread((p,x)->receive.accept(p)).add();
        c.messageBuilder(Etch.class,10,NetworkDirection.PLAY_TO_SERVER)
                .encoder((p,b)->b.writeVarInt(p.menu).writeLong(p.token)).decoder(b->new Etch(b.readVarInt(),b.readLong()))
                .consumerNetworkThread((p,x)->{
                    // M07: per-connection rate and backlog are enforced before anything is queued for the server thread.
                    var ctx=x.get();
                    ctx.setPacketHandled(true);
                    if (ctx.getSender()==null) return;
                    var gate=GATES.computeIfAbsent(ctx.getNetworkManager(),k->new Gate());
                    if (!gate.admit()) return;
                    ctx.enqueueWork(()->{
                        try {
                            var player=ctx.getSender();
                            if (player!=null && player.containerMenu.containerId==p.menu
                                    && player.containerMenu instanceof EtchSession.Access access
                                    && EtchCompat.supported("EtchingMenuMixin"))
                                access.etchedPlus$submit(player,p.token);
                        } finally { gate.done(); }
                    });
                }).add();
        c.messageBuilder(Start.class,11,NetworkDirection.PLAY_TO_CLIENT)
                .encoder(Start::write).decoder(Start::new).consumerMainThread((p,x)->receive.accept(p)).add();
        c.messageBuilder(End.class,12,NetworkDirection.PLAY_TO_CLIENT)
                .encoder((p,b)->b.writeResourceLocation(p.dimension).writeBlockPos(p.pos).writeBoolean(p.cancelled))
                .decoder(b->new End(b.readResourceLocation(),b.readBlockPos(),b.readBoolean()))
                .consumerMainThread((p,x)->receive.accept(p)).add();
    }
}
