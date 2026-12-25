package com.chenjin.etchedplus;

import com.chenjin.etchedplus.client.SongLibrary;
import com.chenjin.etchedplus.client.SongLibrary.*;
import com.chenjin.etchedplus.LibraryNet.*;
import io.netty.buffer.Unpooled;
import java.util.*;
import net.minecraft.network.FriendlyByteBuf;

public final class PhaseTwentyThreeBCheck {
    private static final UUID ME=UUID.randomUUID(),OTHER=UUID.randomUUID();
    private static final LibraryIndex index=new LibraryIndex();

    private static AudioStore.Entry file(int n,UUID owner,Map<String,AudioStore.Source> sources,long trash) {
        String id=Integer.toHexString(n);
        return new AudioStore.Entry("0".repeat(64-id.length())+id,"mp3",10,"file","Tune "+n,"Artist",
                n,n==1?200000:0,owner,sources,-1,trash);
    }
    private static Reply search(String q,Scope scope,int page,boolean shared) {
        return index.page(new Query(0,q,scope,page),ME,shared);
    }
    private static void reject(Runnable test) {
        try { test.run(); throw new AssertionError("accepted malformed packet"); }
        catch (IllegalArgumentException | io.netty.handler.codec.DecoderException expected) {}
    }
    private static void packets(Reply r) {
        var b=new FriendlyByteBuf(Unpooled.buffer());
        try {
            LibraryNet.encode(r,b);
            assert LibraryNet.decode(b).equals(r);
            b.readerIndex(0);
            b.setByte(21,9);
            reject(()->LibraryNet.decode(b));
            b.clear();
            b.writeLong(7);
            b.writeUtf("界".repeat(64)).writeByte(1).writeInt(-5);
            assert LibraryNet.query(b).scope()==Scope.MINE;
            b.clear();
            b.writeLong(7);
            b.writeUtf("a".repeat(65)).writeByte(0).writeInt(0);
            reject(()->LibraryNet.query(b));
            for (int i=0;i<3;i++) {
                b.clear();
                b.writeLong(0).writeByte(State.READY.ordinal()).writeInt(0).writeInt(1).writeInt(1).writeByte(1);
                b.writeUtf(i==0?"a".repeat(129):r.songs().get(0).url());
                b.writeUtf(i==1?"a".repeat(257):"ok").writeUtf("a".repeat(257));
                b.writeInt(1).writeByte(0).writeBoolean(false);
                reject(()->LibraryNet.decode(b));
            }
        } finally { b.release(); }
    }
    private static void client(Reply r) throws Exception {
        // Exercise the client state transitions without booting Minecraft.
        var latest=SongLibrary.class.getDeclaredField("latest");
        var accept=SongLibrary.class.getDeclaredMethod("accept",Reply.class);
        var pump=SongLibrary.class.getDeclaredMethod("pump",long.class);
        latest.setAccessible(true);
        accept.setAccessible(true);
        pump.setAccessible(true);
        var loading=new Snapshot(State.LOADING,"",Scope.ALL,0,1,0,List.of());
        latest.set(null,loading);
        accept.invoke(null,new Reply(-1,State.DISABLED,0,1,0,List.of()));
        assert latest.get(null)==loading;
        accept.invoke(null,r);
        assert ((Snapshot)latest.get(null)).songs().equals(r.songs());
        latest.set(null,loading);
        pump.invoke(null,8001L);
        accept.invoke(null,r);
        assert ((Snapshot)latest.get(null)).state()==State.FAILED;
    }
    public static void main(String[] args) throws Exception {
        var yt=new AudioStore.Source("yt:a","","§aBlue\u0000 sky","Moon",55);
        var bili=new AudioStore.Source("bili:b","","Ocean","Sun");
        var files=new ArrayList<AudioStore.Entry>();
        files.add(file(1,ME,null,0));
        files.add(file(2,OTHER,Map.of("yt:a",yt),0));
        files.add(file(3,null,Map.of("yt:a",yt,"bili:b",bili),0));
        files.add(file(4,ME,null,1));
        for (int i=5;i<=11;i++) files.add(file(i,OTHER,null,0));
        index.rebuild(files);
        var visible=search("  ",Scope.ALL,-1,false);
        assert visible.total()==3 && visible.page()==0;
        assert visible.songs().get(0).mine() && visible.songs().get(0).kind()==Kind.UPLOAD;
        assert visible.songs().get(1).kind()==Kind.BILIBILI && visible.songs().get(1).seconds()==-1;
        var hit=search("moON  blu",Scope.ALL,0,false);
        assert hit.total()==1 && hit.songs().get(0).title().equals("Blue sky");
        assert hit.songs().get(0).seconds()==55 && hit.songs().get(0).kind()==Kind.YOUTUBE;
        assert search("",Scope.MINE,0,true).total()==1;
        assert search("moon",Scope.MINE,0,true).total()==0;
        var last=search("",Scope.ALL,Integer.MAX_VALUE,true);
        assert last.total()==10 && last.pages()==2 && last.page()==1 && last.songs().size()==2;
        packets(visible);
        client(visible);
        files.clear();
        for (int i=0;i<100000;i++) files.add(file(i,OTHER,null,0));
        Collections.shuffle(files,new Random(23));
        long start=System.nanoTime();
        index.rebuild(files);
        long built=System.nanoTime();
        for (int i=0;i<10;i++) assert search("TUNE artist",Scope.ALL,i,true).total()==100000;
        System.out.printf("100k build %.1f ms, mean search %.1f ms%n",(built-start)/1e6,(System.nanoTime()-built)/1e7);
    }
}
