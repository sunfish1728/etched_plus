package com.chenjin.etchedplus;

import com.chenjin.etchedplus.EtchRules.Stage;
import gg.moonflower.etched.common.blockentity.RadioBlockEntity;
import gg.moonflower.etched.common.menu.RadioMenu;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.*;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.network.*;
import net.minecraftforge.network.simple.SimpleChannel;

import java.util.*;
import java.util.concurrent.CompletionException;
import java.util.function.*;

public final class RadioNet {
    private RadioNet() {}
    public interface Target { RadioBlockEntity etchedPlus$radio(); }
    public interface Original {
        UUID etchedPlus$id();
        long etchedPlus$advance();
        long etchedPlus$revision();
        String etchedPlus$source();
        void etchedPlus$remember(String source);
    }
    public record Identity(UUID id,long version) {
        public void save(CompoundTag tag) {
            var data=new CompoundTag();
            data.putUUID("id",id);
            data.putLong("version",version);
            tag.put("etched_plus:radio",data);
        }
    }
    public static Identity identity(CompoundTag tag) {
        var data=tag.getCompound("etched_plus:radio");
        return data.hasUUID("id") ? new Identity(data.getUUID("id"),data.getLong("version"))
                : new Identity(UUID.randomUUID(),0);
    }
    private static final String KEY="etched_plus:source";
    public static String original(CompoundTag tag) {
        String link=tag.getString(KEY);
        return PlusSource.matches(tag.getString("Url")) && OnlineLink.parse(link)!=null ? link : "";
    }
    public static void save(CompoundTag tag,String link) {
        if (PlusSource.matches(tag.getString("Url")) && OnlineLink.parse(link)!=null) tag.putString(KEY,link);
        else tag.remove(KEY);
    }

    enum Kind { ONLINE, STORED, STREAM }
    public static boolean duplicate(String input,String pending,Stage stage) {
        return input.equals(pending) && stage!=Stage.IDLE && stage!=Stage.READY && stage!=Stage.FAILED;
    }
    static Kind classify(String input) {
        return PlusSource.matches(input) ? Kind.STORED : OnlineLink.parse(input)!=null ? Kind.ONLINE : Kind.STREAM;
    }

    private static final String VERSION="2";
    static final Predicate<String> ACCEPT=NetworkRegistry.acceptMissingOr(VERSION);
    private static SimpleChannel channel;
    public static BiConsumer<Connection,Object> receive=(c,p)->{};
    public record Enabled() {}
    public record Open(int menu,BlockPos pos) {}
    public record Submit(int menu,int serial,String input) {}
    public record Update(int menu,int serial,Stage stage,int value,Component reason,boolean online,String jobUrl) {}
    public static final int MAX_INPUT=32500;
    public static boolean fits(String input) {
        return input.length()<=MAX_INPUT && input.getBytes(java.nio.charset.StandardCharsets.UTF_8).length<=32745;
    }
    private static final int MAX_REASON=2048;
    public static boolean present(Connection c) {
        return c!=null && channel!=null && (c.isMemoryConnection() || channel.isRemotePresent(c));
    }
    public static boolean enhanced(boolean channelPresent,boolean serverEnabled,boolean localHooks) {
        return channelPresent && serverEnabled && localHooks;
    }
    public static void submit(Submit packet) { channel.sendToServer(packet); }
    private static void send(ServerPlayer player,Object packet) {
        channel.send(PacketDistributor.PLAYER.with(()->player),packet);
    }
    static void login(ServerPlayer player) {
        if (present(player.connection.connection) && EtchCompat.radio()) send(player,new Enabled());
    }
    static void open(ServerPlayer player,RadioMenu menu) {
        if (present(player.connection.connection) && EtchCompat.radio() && menu instanceof Target t
                && t.etchedPlus$radio()!=null) {
            var radio=t.etchedPlus$radio();
            send(player,new Open(menu.containerId,radio.getBlockPos()));
            var job=jobs.get(address(radio));
            if (job!=null && job.matches(radio) && !job.expired()) job.watch(player,menu,0);
        }
    }

    private static void end(FriendlyByteBuf b) {
        if (b.isReadable()) throw new IllegalArgumentException("Trailing radio data");
    }
    static void encode(Submit p,FriendlyByteBuf b) {
        if (!fits(p.input)) throw new IllegalArgumentException("Radio URL too long");
        b.writeInt(p.menu).writeInt(p.serial);
        b.writeUtf(p.input,MAX_INPUT);
    }
    static Submit decode(FriendlyByteBuf b) {
        if (b.readableBytes()>32760) throw new IllegalArgumentException("Radio payload too large");
        var p=new Submit(b.readInt(),b.readInt(),b.readUtf(MAX_INPUT));
        end(b);
        if (!fits(p.input)) throw new IllegalArgumentException("Radio URL too long");
        return p;
    }
    static void write(Update p,FriendlyByteBuf b) {
        b.writeInt(p.menu).writeInt(p.serial).writeByte(p.stage.ordinal()).writeInt(p.value).writeBoolean(p.online);
        String json=Component.Serializer.toJson(p.reason);
        b.writeUtf(json.length()<=MAX_REASON ? json : Component.Serializer.toJson(Component.translatable("etched_plus.online.failed")),MAX_REASON);
        b.writeUtf(p.jobUrl,4096);
    }
    static Update read(FriendlyByteBuf b) {
        int menu=b.readInt(), serial=b.readInt(), code=b.readUnsignedByte(), value=b.readInt(), online=b.readUnsignedByte();
        if (code>=Stage.values().length || online>1) throw new IllegalArgumentException("Invalid radio status");
        Stage stage=Stage.values()[code];
        if (value<0 || value>(stage==Stage.QUEUED ? 256 : 100)) throw new IllegalArgumentException("Invalid progress");
        var reason=Objects.requireNonNull(Component.Serializer.fromJson(b.readUtf(MAX_REASON)));
        String url=b.readUtf(4096);
        if (!url.isEmpty() && (online==0 || OnlineLink.parse(url)==null)) throw new IllegalArgumentException("Invalid job URL");
        end(b);
        return new Update(menu,serial,stage,value,reason,online==1,url);
    }

    private static final Map<Connection,Gate> gates=Collections.synchronizedMap(new WeakHashMap<>());
    static final class Gate {
        private int pending;
        private long nextNotice;
        synchronized boolean notifyRejection(long now) {
            if (nextNotice!=0 && now-nextNotice<0) return false;
            nextNotice=now+1_000_000_000L;
            return true;
        }
        private final RequestBucket bucket;
        Gate(long now) { bucket=new RequestBucket(now); }
        synchronized boolean admit(long now,int rate) {
            if (pending>=4 || !bucket.take(now,rate)) return false;
            pending++;
            return true;
        }
        synchronized void done() { pending--; }
    }
    static void register() {
        channel=NetworkRegistry.newSimpleChannel(new ResourceLocation("etched_plus","radio"),()->VERSION,ACCEPT,ACCEPT);
        channel.messageBuilder(Enabled.class,0,NetworkDirection.PLAY_TO_CLIENT)
                .encoder((p,b)->b.writeByte(1)).decoder(b->{ if (ToolNet.single(b,1)!=1) throw new IllegalArgumentException(); return new Enabled(); })
                .consumerMainThread((p,s)->receive.accept(s.get().getNetworkManager(),p)).add();
        channel.messageBuilder(Open.class,1,NetworkDirection.PLAY_TO_CLIENT)
                .encoder((p,b)->{ b.writeInt(p.menu); b.writeBlockPos(p.pos); })
                .decoder(b->{ var p=new Open(b.readInt(),b.readBlockPos()); end(b); return p; })
                .consumerMainThread((p,s)->receive.accept(s.get().getNetworkManager(),p)).add();
        channel.messageBuilder(Submit.class,2,NetworkDirection.PLAY_TO_SERVER)
                .encoder(RadioNet::encode).decoder(RadioNet::decode).consumerNetworkThread((p,s)->{
                    var ctx=s.get();
                    ctx.setPacketHandled(true);
                    var player=ctx.getSender();
                    if (player==null) return;
                    var gate=gates.computeIfAbsent(ctx.getNetworkManager(),k->new Gate(System.nanoTime()));
                    if (!gate.admit(System.nanoTime(),Config.REQUESTS.get())) {
                        if (gate.notifyRejection(System.nanoTime())) ctx.enqueueWork(()->reject(player,p,"retry"));
                        return;
                    }
                    ctx.enqueueWork(()->{
                        try { handle(player,p); }
                        finally { gate.done(); }
                    });
                }).add();
        channel.messageBuilder(Update.class,3,NetworkDirection.PLAY_TO_CLIENT)
                .encoder(RadioNet::write).decoder(RadioNet::read)
                .consumerMainThread((p,s)->receive.accept(s.get().getNetworkManager(),p)).add();
    }

    static boolean allowed(boolean sameMenu,boolean valid,boolean alive,boolean spectator) {
        return sameMenu && valid && alive && !spectator;
    }
    private static boolean valid(ServerPlayer player,RadioMenu menu,RadioBlockEntity radio) {
        return !player.hasDisconnected() && !radio.isRemoved() && radio.getLevel()==player.level()
                && player.level().hasChunkAt(radio.getBlockPos())
                && player.level().getBlockEntity(radio.getBlockPos())==radio
                && allowed(player.containerMenu==menu,menu.stillValid(player),player.isAlive(),player.isSpectator());
    }
    // Etched calls the captured consumer later, possibly after the menu has closed.
    public static void writeUrl(ServerPlayer player,RadioMenu menu,RadioBlockEntity radio,String url,Consumer<String> apply) {
        if (radio==null || !valid(player,menu,radio)) return;
        jobs.supersede(address(radio));
        if (PlusSource.matches(url) && EtchCompat.radio() && radio instanceof Original original)
            start(player,menu,radio,original,new Submit(menu.containerId,0,url),url);
        else apply.accept(url);
    }
    private static void reject(ServerPlayer player,Submit p,String key) {
        if (player.hasDisconnected() || !present(player.connection.connection)) return;
        var reason=Component.translatable("etched_plus.radio."+key);
        send(player,new Update(p.menu,p.serial,Stage.FAILED,0,reason,false,""));
        player.sendSystemMessage(reason);
    }
    private static void handle(ServerPlayer player,Submit p) {
        if (!present(player.connection.connection) || !EtchCompat.radio()) return;
        if (!(player.containerMenu instanceof RadioMenu menu) || menu.containerId!=p.menu
                || !(menu instanceof Target target) || !(target.etchedPlus$radio() instanceof Original original)
                || !valid(player,menu,target.etchedPlus$radio())) {
            reject(player,p,"changed");
            return;
        }
        var radio=target.etchedPlus$radio();
        var key=address(radio);
        var kind=classify(p.input);
        boolean restore=kind==Kind.ONLINE && p.input.equals(original.etchedPlus$source());
        jobs.supersede(key);
        ToolNet.hint(player,false);
        if (kind==Kind.STREAM) {
            menu.setUrl(p.input);
            send(player,new Update(p.menu,p.serial,p.input.isEmpty()?Stage.IDLE:Stage.READY,p.input.isEmpty()?0:100,Component.empty(),false,""));
            return;
        }
        start(player,menu,radio,original,p,restore ? radio.getUrl() : kind==Kind.STORED ? p.input : null);
    }
    private static void start(ServerPlayer player,RadioMenu menu,RadioBlockEntity radio,Original original,Submit p,String stored) {
        var key=address(radio);
        if (!jobs.makeRoom(old->old.failed)) {
            if (present(player.connection.connection)) reject(player,p,"retry");
            else player.sendSystemMessage(Component.translatable("etched_plus.radio.retry"));
            return;
        }
        original.etchedPlus$advance();
        radio.setChanged();
        var job=new Job(player.server,key,radio,original,p);
        jobs.put(key,job);
        if (present(player.connection.connection)) job.watch(player,menu,p.serial);
        if (stored==null) job.resolve(player);
        else {
            job.submitter=player.getUUID();
            job.publish(Stage.VERIFYING,0,Component.empty());
            job.ready=stored;
            job.tick();
        }
    }
    // Server thread only. The job identity is the per-radio request token.
    static final class Pending<K,V> extends LinkedHashMap<K,V> {
        private final Consumer<V> cancel;
        Pending(Consumer<V> cancel) { this.cancel=cancel; }
        boolean makeRoom(Predicate<V> evictable) {
            if (size()<CAP) return true;
            for (var entry:entrySet()) {
                if (evictable.test(entry.getValue())) {
                    remove(entry.getKey());
                    return true;
                }
            }
            return false;
        }
        void supersede(K key) {
            V previous=remove(key);
            if (previous!=null) cancel.accept(previous);
        }
        boolean check(K key,V token,boolean valid) {
            if (get(key)!=token) return false;
            if (!valid) supersede(key);
            return valid;
        }
    }
    enum Action { WAIT, CANCEL, APPLY }
    static Action action(boolean expired,boolean loaded,boolean matches,boolean ready) {
        if (expired) return Action.CANCEL;
        if (!loaded) return Action.WAIT;
        if (!matches) return Action.CANCEL;
        return ready ? Action.APPLY : Action.WAIT;
    }
    static final int CAP=128;
    static final long TTL=java.util.concurrent.TimeUnit.MINUTES.toNanos(30);
    record Address(net.minecraft.resources.ResourceKey<net.minecraft.world.level.Level> dimension,BlockPos pos) {}
    private static Address address(RadioBlockEntity radio) {
        return new Address(radio.getLevel().dimension(),radio.getBlockPos().immutable());
    }
    private static final Pending<Address,Job> jobs=new Pending<>(Job::cancel);
    static <V> void prune(List<V> viewers,Predicate<V> open) {
        viewers.removeIf(open.negate());
    }
    static void tick() {
        for (var job:List.copyOf(jobs.values())) {
            job.tick();
        }
    }
    static void stop() {
        for (var job:jobs.values()) job.release();
        jobs.clear();
    }
    record Snapshot(String url,String source,Identity identity) {
        boolean accepts(boolean present,String now,String link,Identity current) {
            return present && Objects.equals(url,now) && source.equals(link) && identity.equals(current);
        }
    }
    private record Viewer(ServerPlayer player,RadioMenu menu,int serial) {
        boolean open() { return !player.hasDisconnected() && player.containerMenu==menu; }
        void update(Update state) {
            if (open()) send(player,new Update(menu.containerId,serial,state.stage,state.value,state.reason,state.online,state.jobUrl));
        }
    }
    private static final class Job implements OnlineSource.Progress {
        final net.minecraft.server.MinecraftServer server;
        final Address key;
        final Submit packet;
        final boolean online,youtube;
        final Snapshot snapshot;
        final List<Viewer> viewers=new ArrayList<>();
        long deadline=System.nanoTime()+TTL;
        OnlineSource.Request request;
        UUID submitter;
        Update latest;
        String ready;
        boolean failed,checking;
        Job(net.minecraft.server.MinecraftServer server,Address key,RadioBlockEntity radio,Original original,Submit p) {
            this.server=server;
            this.key=key;
            packet=p;
            var link=OnlineLink.parse(p.input);
            online=link!=null && !p.input.equals(original.etchedPlus$source());
            youtube=online && link.youtube();
            snapshot=new Snapshot(radio.getUrl(),original.etchedPlus$source(),new Identity(original.etchedPlus$id(),original.etchedPlus$revision()));
        }
        void watch(ServerPlayer viewer,RadioMenu openMenu,int serial) {
            var v=new Viewer(viewer,openMenu,serial);
            if (!failed) viewers.add(v);
            if (latest!=null) v.update(latest);
        }
        boolean expired() { return System.nanoTime()-deadline>=0; }
        boolean matches(RadioBlockEntity radio) {
            return !radio.isRemoved() && radio instanceof Original o
                    && radio.getBlockState().getBlock() instanceof gg.moonflower.etched.common.block.RadioBlock
                    && snapshot.accepts(true,radio.getUrl(),o.etchedPlus$source(),new Identity(o.etchedPlus$id(),o.etchedPlus$revision()));
        }
        void tick() { tick(false); }
        void tick(boolean verified) {
            if (jobs.get(key)!=this) return;
            prune(viewers,Viewer::open);
            var level=server.getLevel(key.dimension);
            // getChunkNow never requests a ticket or waits for a loading chunk.
            var chunk=level==null ? null : level.getChunkSource().getChunkNow(key.pos.getX()>>4,key.pos.getZ()>>4);
            var radio=chunk!=null && chunk.getBlockEntity(key.pos) instanceof RadioBlockEntity be ? be : null;
            boolean expired=expired();
            var action=action(expired,chunk!=null,radio!=null && matches(radio),ready!=null && !failed);
            if (!jobs.check(key,this,action!=Action.CANCEL)) {
                if (expired && !failed) notifyFailure(Component.translatable("etched_plus.online.timeout"));
                return;
            }
            if (online && !failed && (!Config.bool(Config.ONLINE) || !Config.bool(youtube?Config.YOUTUBE:Config.BILI))) {
                progress(Stage.FAILED,0,Component.translatable("etched_plus.online.disabled"));
                return;
            }
            if (action!=Action.APPLY) return;
            if (!verified) {
                if (checking) return;
                checking=true;
                PlusSource.verify(ready).whenCompleteAsync((entry,error)->{
                    checking=false;
                    if (jobs.get(key)!=this || failed) return;
                    if (error!=null) progress(Stage.FAILED,0,Component.translatable("etched_plus.radio.missing"));
                    else tick(true); // recheck loaded chunk, radio identity and revision before applying
                },server);
                return;
            }
            jobs.remove(key);
            radio.setUrl(ready);
            if (online) ((Original)radio).etchedPlus$remember(packet.input);
            radio.setChanged();
            level.sendBlockUpdated(key.pos,radio.getBlockState(),radio.getBlockState(),3);
            publish(Stage.READY,100,Component.empty());
        }
        void release() {
            if (request!=null) OnlineSource.cancelRequest(request);
            request=null;
        }
        void cancel() {
            release();
            if (!failed) {
                var state=new Update(packet.menu,packet.serial,Stage.FAILED,0,
                        Component.translatable("etched_plus.radio.changed"),false,"");
                for (var viewer:viewers) viewer.update(state);
            }
        }
        void publish(Stage stage,int value,Component reason) {
            latest=new Update(packet.menu,packet.serial,stage,value,reason,online,online ? packet.input : "");
            for (var viewer:viewers) viewer.update(latest);
        }
        public void progress(Stage stage,int value,Component reason) {
            if (failed || jobs.get(key)!=this || stage==Stage.READY) return;
            if (ready!=null && stage!=Stage.FAILED) return;
            publish(stage,value,reason);
            if (stage==Stage.FAILED) {
                failed=true;
                deadline=System.nanoTime()+TTL;
                release();
                viewers.clear();
                notifyFailure(reason);
            }
        }
        void notifyFailure(Component reason) {
            var player=server.getPlayerList().getPlayer(submitter);
            if (player!=null) player.sendSystemMessage(online ? OnlineSource.manualHint(reason) : reason);
        }
        void resolve(ServerPlayer player) {
            submitter=player.getUUID();
            var token=OnlineSource.beginRadio(player,this);
            request=token;
            progress(Stage.RESOLVING,0,Component.empty());
            OnlineSource.lookup(submitter,packet.input,token,()->{
                try {
                    return OnlineSource.INSTANCE.resolveTracks(packet.input,token,java.net.Proxy.NO_PROXY).get(0).url();
                } catch (java.io.IOException ex) { throw new CompletionException(ex); }
            }).whenComplete((url,error)->server.execute(()->{
                if (!token.current() || jobs.get(key)!=this || failed) return;
                if (error!=null || !PlusSource.matches(url))
                    progress(Stage.FAILED,0,Component.translatable("etched_plus.online.failed"));
                else {
                    OnlineSource.finish(token);
                    request=null;
                    ready=url;
                    tick();
                }
            }));
        }
    }
}
