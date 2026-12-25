package com.chenjin.etchedplus;

import com.chenjin.etchedplus.client.SourceStatus;
import com.chenjin.etchedplus.client.SourceStatus.*;
import java.util.*;
import net.minecraft.network.*;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.network.*;
import net.minecraftforge.network.simple.SimpleChannel;

public final class SourceNet {
    static final java.util.function.Predicate<String> ACCEPT=NetworkRegistry.acceptMissingOr("1");
    static final List<String> REASONS=List.of("","timeout","refused","rate_limited","no_tool","no_instance","network","bad_response");
    private static SimpleChannel channel;
    private static final Map<Connection,Limits> peers=new WeakHashMap<>();
    private static final class Limits { long poll,toggle,recheck,accepted; }
    private record Query(int code) {}
    private SourceNet() {}
    public static boolean present(Connection c) { return c.isMemoryConnection() || channel!=null && channel.isRemotePresent(c); }
    public static void ask(int code) { channel.sendToServer(new Query(code)); }
    static synchronized int allow(Connection c,int code,long now) {
        var l=peers.computeIfAbsent(c,k->new Limits());
        if (code==1) {
            if (now<l.recheck) return -1;
            l.recheck=now+10000;
            return 0;
        }
        if (code!=0) {
            if (now<l.toggle) return -1;
            l.toggle=now+500;
            return 0;
        }
        if (now<l.poll) return -1;
        boolean opened=l.poll==0 || now-l.poll>2500;
        l.poll=now+500;
        return opened?1:0;
    }
    private static void respond(ServerPlayer p,int code,boolean opened) {
        var sources=OnlineSource.sources();
        if (sources==null || p.hasDisconnected() || !present(p.connection.connection)) return;
        boolean manage=ToolNet.allowed(p.server.isSingleplayerOwner(p.getGameProfile()),p.hasPermissions(3)?3:0);
        Limits limits;
        synchronized (SourceNet.class) { limits=peers.get(p.connection.connection); }
        if (manage) {
            if (code>=2) sources.set(Source.values()[(code-2)/2],(code&1)!=0);
            else if (code==1) {
                if (sources.check(true)) limits.accepted++;
            } else if (opened) sources.check(false);
        }
        var state=sources.snapshot(manage);
        channel.send(PacketDistributor.PLAYER.with(()->p),new Snapshot(state.entries(),manage,true,state.checking(),state.receivedAt(),limits.accepted));
    }
    static void encode(Snapshot s,FriendlyByteBuf b) {
        if (s.entries().size()!=4) throw new IllegalArgumentException();
        int i=0;
        for (Entry e:s.entries()) {
            int reason=REASONS.indexOf(e.reason());
            if (e.source().ordinal()!=i++ || reason<0 || e.checkedAgoSeconds()< -1 || e.checkedAgoSeconds()>Integer.MAX_VALUE
                    || i>2 && e.health()==Health.BACKUP_ONLY) throw new IllegalArgumentException();
            b.writeBoolean(e.enabled()).writeByte(e.health().ordinal()).writeByte(reason);
            b.writeUtf(e.detail(),128).writeLong(e.checkedAgoSeconds());
        }
        b.writeBoolean(s.canManage()).writeBoolean(s.checking()).writeLong(s.accepted());
    }
    private static int index(FriendlyByteBuf b,int size) {
        int i=b.readUnsignedByte();
        if (i>=size) throw new IllegalArgumentException();
        return i;
    }
    static Snapshot decode(FriendlyByteBuf b) {
        if (b.readableBytes()>1600) throw new IllegalArgumentException();
        var rows=new ArrayList<Entry>();
        for (Source s:Source.values()) {
            boolean on=index(b,2)==1;
            Health h=Health.values()[index(b,Health.values().length)];
            String reason=REASONS.get(index(b,REASONS.size()));
            String detail=b.readUtf(128);
            long age=b.readLong();
            if (age< -1 || age>Integer.MAX_VALUE || s.ordinal()>1 && h==Health.BACKUP_ONLY || detail.chars().anyMatch(Character::isISOControl))
                throw new IllegalArgumentException();
            rows.add(new Entry(s,on,h,reason,detail,age));
        }
        var result=new Snapshot(List.copyOf(rows),index(b,2)==1,true,index(b,2)==1,System.currentTimeMillis(),b.readLong());
        if (b.isReadable()) throw new IllegalArgumentException();
        return result;
    }
    static void register() {
        channel=NetworkRegistry.newSimpleChannel(new ResourceLocation("etched_plus","sources"),()->"1",ACCEPT,ACCEPT);
        channel.messageBuilder(Query.class,0,NetworkDirection.PLAY_TO_SERVER)
                .encoder((q,b)->b.writeByte(q.code)).decoder(b->new Query(ToolNet.single(b,9)))
                .consumerNetworkThread((q,s)->{
                    var ctx=s.get();
                    ctx.setPacketHandled(true);
                    var player=ctx.getSender();
                    if (player==null) return;
                    int permit=allow(ctx.getNetworkManager(),q.code,System.currentTimeMillis());
                    if (permit>=0) ctx.enqueueWork(()->respond(player,q.code,permit==1));
                }).add();
        channel.messageBuilder(Snapshot.class,1,NetworkDirection.PLAY_TO_CLIENT)
                .encoder(SourceNet::encode).decoder(SourceNet::decode)
                .consumerMainThread((p,s)->SourceStatus.receive(s.get().getNetworkManager(),p)).add();
    }
}
