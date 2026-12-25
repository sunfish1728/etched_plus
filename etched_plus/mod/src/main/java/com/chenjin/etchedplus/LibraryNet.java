package com.chenjin.etchedplus;

import com.chenjin.etchedplus.client.SongLibrary;
import com.chenjin.etchedplus.client.SongLibrary.*;
import static com.chenjin.etchedplus.client.SongLibrary.PAGE_SIZE;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicReference;
import net.minecraft.Util;
import net.minecraft.network.*;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.network.*;
import net.minecraftforge.network.simple.SimpleChannel;

public final class LibraryNet {
    record Query(long serial,String query,Scope scope,int page) {}
    public record Reply(long serial,State state,int page,int pages,int total,List<Song> songs) {}
    private static SimpleChannel channel;
    private static final Map<Connection,Slot> peers=new ConcurrentHashMap<>();
    private static final ThreadPoolExecutor worker=new ThreadPoolExecutor(1,1,30,TimeUnit.SECONDS,
            new ArrayBlockingQueue<>(32),r->{
                Thread t=new Thread(r,"Etched Plus library");
                t.setDaemon(true);
                return t;
            });
    private LibraryNet() {}

    static final class Slot {
        final AtomicReference<Query> pending=new AtomicReference<>();
        long next;
        Query active;
        boolean shared;
        Future<Reply> result;

        void tick(ServerPlayer player,AudioStore store,long now) {
            if (result==null && pending.get()==null) return;
            boolean enabled=Config.bool(Config.LIBRARY);
            boolean visible=Config.bool(Config.SHARE_UPLOADS) || player.hasPermissions(2);
            if (result!=null) {
                if (!result.isDone()) return;
                if (pending.get()==null) {
                    if (!enabled) send(player,empty(active,State.DISABLED));
                    else if (visible!=shared) pending.compareAndSet(null,active);
                    else {
                        try { send(player,result.get()); }
                        catch (ExecutionException | InterruptedException ex) { send(player,empty(active,State.FAILED)); }
                    }
                }
                result=null;
            }
            if (now<next) return;
            Query q=pending.getAndSet(null);
            if (q==null) return;
            next=now+250;
            if (!enabled) {
                send(player,empty(q,State.DISABLED));
                return;
            }
            var id=player.getUUID();
            active=q;
            shared=visible;
            try {
                result=worker.submit(()->store.library.search(store,q,id,visible));
            } catch (RejectedExecutionException full) {
                send(player,empty(q,State.FAILED));
            }
        }
    }
    private static Reply empty(Query q,State state) { return new Reply(q.serial,state,0,1,0,List.of()); }
    private static void send(ServerPlayer player,Reply reply) {
        channel.send(PacketDistributor.PLAYER.with(()->player),reply);
    }
    static void tick(MinecraftServer server) {
        var store=EtchedPlus.store;
        if (store==null || peers.isEmpty()) return;
        long now=Util.getMillis();
        for (var player:server.getPlayerList().getPlayers()) {
            Slot slot=peers.get(player.connection.connection);
            if (slot!=null && !player.hasDisconnected()) slot.tick(player,store,now);
        }
    }
    static void login(Connection c) { peers.put(c,new Slot()); }
    static void logout(Connection c) { peers.remove(c); }
    static void stop() { peers.clear(); worker.getQueue().clear(); }

    public static boolean present(Connection c) {
        return c.isMemoryConnection() || channel!=null && channel.isRemotePresent(c);
    }
    public static void ask(long serial,String query,Scope scope,int page) {
        channel.sendToServer(new Query(serial,query,scope,page));
    }
    public static String limit(String s,int max) {
        if (s.length()<=max) return s;
        return s.substring(0,Character.isHighSurrogate(s.charAt(max-1))?max-1:max);
    }
    private static void require(boolean valid) {
        if (!valid) throw new IllegalArgumentException("Invalid library packet");
    }
    private static <T> T read(FriendlyByteBuf b,T[] values) {
        int i=b.readUnsignedByte();
        require(i<values.length);
        return values[i];
    }
    static Query query(FriendlyByteBuf b) {
        require(b.readableBytes()<=8+2+64*3+1+4);
        var q=new Query(b.readLong(),b.readUtf(64),read(b,Scope.values()),b.readInt());
        require(!b.isReadable());
        return q;
    }
    static void encode(Reply r,FriendlyByteBuf b) {
        b.writeLong(r.serial).writeByte(r.state.ordinal()).writeInt(r.page).writeInt(r.pages).writeInt(r.total);
        require(r.songs.size()<=PAGE_SIZE);
        b.writeByte(r.songs.size());
        for (Song s:r.songs) {
            b.writeUtf(s.url(),128).writeUtf(s.title(),256).writeUtf(s.artist(),256);
            b.writeInt(s.seconds()).writeByte(s.kind().ordinal()).writeBoolean(s.mine());
        }
    }
    static Reply decode(FriendlyByteBuf b) {
        require(b.readableBytes()<=16000);
        long serial=b.readLong();
        State state=read(b,State.values());
        int page=b.readInt(),pages=b.readInt(),total=b.readInt(),count=b.readUnsignedByte();
        require(state==State.READY || total==0 && (state==State.DISABLED || state==State.FAILED));
        require(total>=0 && total<=AudioStore.MAX_ENTRIES && pages==Math.max(1,(total+PAGE_SIZE-1)/PAGE_SIZE));
        require(page>=0 && page<pages && count==Math.min(PAGE_SIZE,total-page*PAGE_SIZE));
        var songs=new ArrayList<Song>(count);
        for (int i=0;i<count;i++) {
            String url=b.readUtf(128),title=b.readUtf(256),artist=b.readUtf(256);
            int seconds=b.readInt();
            Kind kind=read(b,Kind.values());
            int mine=b.readUnsignedByte();
            require(PlusSource.matches(url) && seconds>=-1 && mine<=1);
            songs.add(new Song(url,LibraryIndex.clean(title),LibraryIndex.clean(artist),seconds,kind,mine==1));
        }
        require(!b.isReadable());
        return new Reply(serial,state,page,pages,total,List.copyOf(songs));
    }
    static void register() {
        var accept=NetworkRegistry.acceptMissingOr("1");
        channel=NetworkRegistry.newSimpleChannel(new ResourceLocation("etched_plus","library"),()->"1",accept,accept);
        channel.messageBuilder(Query.class,0,NetworkDirection.PLAY_TO_SERVER)
                .encoder((q,b)->{
                    b.writeLong(q.serial);
                    b.writeUtf(q.query,64).writeByte(q.scope.ordinal()).writeInt(q.page);
                }).decoder(LibraryNet::query)
                .consumerNetworkThread((q,s)->{
                    var ctx=s.get();
                    ctx.setPacketHandled(true);
                    var c=ctx.getNetworkManager();
                    Slot slot=peers.get(c);
                    if (slot!=null && ctx.getSender()!=null && c.isConnected() && present(c))
                        slot.pending.set(q);
                }).add();
        channel.messageBuilder(Reply.class,1,NetworkDirection.PLAY_TO_CLIENT)
                .encoder(LibraryNet::encode).decoder(LibraryNet::decode)
                .consumerMainThread((r,s)->SongLibrary.receive(s.get().getNetworkManager(),r)).add();
    }
}
