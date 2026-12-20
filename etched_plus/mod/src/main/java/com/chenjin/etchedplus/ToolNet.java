package com.chenjin.etchedplus;

import com.chenjin.etchedplus.client.ToolStatus;
import com.chenjin.etchedplus.client.ToolStatus.*;
import java.util.*;
import net.minecraft.network.*;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.network.*;
import net.minecraftforge.network.simple.SimpleChannel;

public final class ToolNet {
    private static final String VERSION = "1";
    static final java.util.function.Predicate<String> ACCEPT = NetworkRegistry.acceptMissingOr(VERSION);
    private static SimpleChannel channel;
    private static final Map<Connection,Limits> peers=new WeakHashMap<>();
    private static final class Limits { long poll,action; }
    record Query(Action action) {}
    record Hint(boolean failed) {}
    private ToolNet() {}

    public static boolean present(Connection peer) { return peer.isMemoryConnection() || channel.isRemotePresent(peer); }
    public static void ask(Action action) { channel.sendToServer(new Query(action)); }
    static boolean allowed(boolean owner,int level) { return owner || level>=3; }
    static synchronized boolean allow(Connection peer,boolean action,long now) {
        var limits=peers.computeIfAbsent(peer,k->new Limits());
        if (action) {
            if (now<limits.action) return false;
            limits.action=now+10000;
        } else {
            if (now<limits.poll) return false;
            limits.poll=now+500;
        }
        return true;
    }
    static void hint(ServerPlayer player,boolean failed) {
        if (!player.hasDisconnected() && present(player.connection.connection))
            channel.send(PacketDistributor.PLAYER.with(()->player),new Hint(failed));
    }
    private static void respond(ServerPlayer player,Action action) {
        if (player.hasDisconnected() || !present(player.connection.connection)) return;
        var binary=OnlineSource.binary();
        if (binary==null) return;
        boolean manage=allowed(player.server.isSingleplayerOwner(player.getGameProfile()),player.hasPermissions(3)?3:0);
        if (manage && action!=null) binary.action(action);
        channel.send(PacketDistributor.PLAYER.with(()->player),binary.snapshot(manage));
    }
    private static void write(Part part,FriendlyByteBuf b) {
        b.writeEnum(part.state()).writeUtf(part.version(),64).writeByte(part.percent());
        b.writeUtf(part.detail(),128);
    }
    private static Part read(FriendlyByteBuf b) {
        State state=b.readEnum(State.class);
        String version=b.readUtf(64);
        int percent=b.readByte();
        if (percent< -1 || percent>100) throw new IllegalArgumentException("Invalid progress");
        return new Part(state,version,percent,b.readUtf(128));
    }
    static void encode(Snapshot s,FriendlyByteBuf b) {
        write(s.ytdlp(),b);
        write(s.runtime(),b);
        b.writeUtf(s.runtimeName(),12).writeBoolean(s.canManage());
    }
    static Snapshot decode(FriendlyByteBuf b) {
        if (b.readableBytes()>1250) throw new IllegalArgumentException("Oversized snapshot");
        var s=new Snapshot(read(b),read(b),b.readUtf(12),b.readBoolean(),true,System.currentTimeMillis());
        if (b.isReadable()) throw new IllegalArgumentException("Trailing bytes");
        return s;
    }
    static int single(FriendlyByteBuf b,int max) {
        if (b.readableBytes()!=1) throw new IllegalArgumentException("Invalid length");
        int n=b.readUnsignedByte();
        if (n>max) throw new IllegalArgumentException("Invalid code");
        return n;
    }
    static void register() {
        channel=NetworkRegistry.newSimpleChannel(new ResourceLocation("etched_plus","tools"),()->VERSION,
                ACCEPT,ACCEPT);
        channel.messageBuilder(Query.class,0,NetworkDirection.PLAY_TO_SERVER)
                .encoder((q,b)->b.writeByte(q.action==null?0:q.action.ordinal()+1))
                .decoder(b->{
                    int code=single(b,Action.values().length);
                    return new Query(code==0?null:Action.values()[code-1]);
                }).consumerNetworkThread((q,s)->{
                    var ctx=s.get();
                    ctx.setPacketHandled(true);
                    var player=ctx.getSender();
                    if (player!=null && allow(ctx.getNetworkManager(),q.action!=null,System.currentTimeMillis()))
                        ctx.enqueueWork(()->respond(player,q.action));
                }).add();
        channel.messageBuilder(Snapshot.class,1,NetworkDirection.PLAY_TO_CLIENT)
                .encoder(ToolNet::encode).decoder(ToolNet::decode)
                .consumerMainThread((p,s)->ToolStatus.receive(s.get().getNetworkManager(),p,false)).add();
        channel.messageBuilder(Hint.class,2,NetworkDirection.PLAY_TO_CLIENT)
                .encoder((p,b)->b.writeBoolean(p.failed)).decoder(b->new Hint(single(b,1)==1))
                .consumerMainThread((p,s)->ToolStatus.receive(s.get().getNetworkManager(),null,p.failed)).add();
    }
}
