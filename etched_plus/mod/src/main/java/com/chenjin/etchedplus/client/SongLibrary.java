package com.chenjin.etchedplus.client;

import com.chenjin.etchedplus.LibraryNet;
import java.util.List;
import net.minecraft.Util;
import net.minecraft.client.Minecraft;
import net.minecraft.network.Connection;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.ClientPlayerNetworkEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

@Mod.EventBusSubscriber(modid="etched_plus",value=Dist.CLIENT)
public final class SongLibrary {
    public enum Kind { YOUTUBE, BILIBILI, UPLOAD }
    public enum Scope { ALL, MINE }
    public enum State { UNAVAILABLE, DISABLED, LOADING, READY, FAILED }
    public record Song(String url,String title,String artist,int seconds,Kind kind,boolean mine) {}
    public record Snapshot(State state,String query,Scope scope,int page,int pages,int total,List<Song> songs) {
        public Snapshot { songs=List.copyOf(songs); }
    }
    public static final int PAGE_SIZE=8;
    private static Connection peer;
    private static Object world;
    private static long serial,next,deadline;
    private static boolean pending;
    private static Snapshot latest=initial(false);
    private SongLibrary() {}

    private static Snapshot initial(boolean present) {
        return new Snapshot(present?State.READY:State.UNAVAILABLE,"",Scope.ALL,0,1,0,List.of());
    }
    private static void reset(Connection connection,Object level) {
        peer=connection;
        world=level;
        serial++;
        pending=false;
        next=0;
        latest=initial(peer!=null && LibraryNet.present(peer));
    }
    public static Snapshot snapshot() {
        var mc=Minecraft.getInstance();
        var listener=mc.getConnection();
        var connection=listener==null?null:listener.getConnection();
        if (world!=mc.level || peer!=connection) reset(connection,mc.level);
        return latest;
    }
    /** Still true when DISABLED: only asking again shows whether the server turned the library back on. */
    public static boolean available() { return snapshot().state()!=State.UNAVAILABLE; }
    public static void search(String query,Scope scope,int page) {
        if (!available()) return;
        serial++;
        pending=true;
        latest=new Snapshot(State.LOADING,LibraryNet.limit(query,64),scope,page,latest.pages(),latest.total(),latest.songs());
        pump(Util.getMillis());
    }
    private static void pump(long now) {
        if (pending && now>=next) {
            pending=false;
            next=now+250;
            deadline=now+8000;
            LibraryNet.ask(serial,latest.query(),latest.scope(),latest.page());
        } else if (!pending && latest.state()==State.LOADING && now>=deadline) {
            accept(new LibraryNet.Reply(serial,State.FAILED,0,1,0,List.of()));
        }
    }
    public static void receive(Connection from,LibraryNet.Reply reply) {
        if (snapshot().state()==State.LOADING && peer==from) accept(reply);
    }
    private static void accept(LibraryNet.Reply reply) {
        if (reply.serial()!=serial || pending || latest.state()!=State.LOADING) return;
        latest=new Snapshot(reply.state(),latest.query(),latest.scope(),reply.page(),reply.pages(),reply.total(),reply.songs());
    }
    @SubscribeEvent public static void logout(ClientPlayerNetworkEvent.LoggingOut event) { reset(null,null); }
    @SubscribeEvent public static void tick(TickEvent.ClientTickEvent event) {
        if (event.phase==TickEvent.Phase.END && peer!=null && snapshot().state()==State.LOADING) pump(Util.getMillis());
    }
}
