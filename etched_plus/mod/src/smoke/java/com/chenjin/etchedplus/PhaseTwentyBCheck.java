package com.chenjin.etchedplus;

import com.chenjin.etchedplus.EtchRules.Stage;
import com.chenjin.etchedplus.RadioNet.*;
import io.netty.buffer.Unpooled;
import net.minecraft.nbt.*;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraftforge.network.NetworkRegistry;
import java.io.*;

public final class PhaseTwentyBCheck {
    private static void reject(Runnable action) {
        try { action.run(); throw new AssertionError("Accepted invalid packet"); }
        catch (RuntimeException expected) {}
    }
    private static CompoundTag roundTrip(CompoundTag tag) throws IOException {
        var bytes=new ByteArrayOutputStream();
        NbtIo.write(tag,new DataOutputStream(bytes));
        return NbtIo.read(new DataInputStream(new ByteArrayInputStream(bytes.toByteArray())));
    }
    public static void main(String[] args) throws Exception {
        String video="https://youtu.be/jNQXAC9IVRw?t=1", stream="https://radio.example/live.mp3?q=42";
        String stored=PlusSource.PREFIX+"a".repeat(64)+".m4a";
        assert RadioNet.classify(video)==Kind.ONLINE;
        assert RadioNet.classify("https://www.bilibili.com/video/BV1ZE411S7NX?p=5")==Kind.ONLINE;
        assert RadioNet.classify("https://b23.tv/abc")==Kind.ONLINE;
        assert RadioNet.classify(stream)==Kind.STREAM && RadioNet.classify("")==Kind.STREAM;
        assert RadioNet.classify("https://youtu.be.invalid/jNQXAC9IVRw")==Kind.STREAM;
        assert RadioNet.classify(stored)==Kind.STORED;
        var tag=new CompoundTag();
        tag.putString("Url",stream);
        assert RadioNet.original(roundTrip(tag)).isEmpty() && roundTrip(tag).getString("Url").equals(stream);
        tag.putString("Url",stored);
        assert RadioNet.original(roundTrip(tag)).isEmpty();
        RadioNet.save(tag,video);
        var loaded=roundTrip(tag);
        assert loaded.getString("Url").equals(stored) && RadioNet.original(loaded).equals(video);
        loaded.putString("Url",stream);
        assert RadioNet.original(loaded).isEmpty();
        RadioNet.save(loaded,video);
        assert !loaded.contains("etched_plus:source");
        RadioNet.save(tag,"");
        assert !tag.contains("etched_plus:source");
        assert RadioNet.ACCEPT.test("2") && RadioNet.ACCEPT.test(NetworkRegistry.ABSENT.version())
                && RadioNet.ACCEPT.test(NetworkRegistry.ACCEPTVANILLA) && !RadioNet.ACCEPT.test("1");
        assert RadioNet.enhanced(true,true,true);
        assert !RadioNet.enhanced(false,true,true) && !RadioNet.enhanced(true,false,true)
                && !RadioNet.enhanced(true,true,false);
        assert RadioNet.allowed(true,true,true,false);
        assert !RadioNet.allowed(false,true,true,false) && !RadioNet.allowed(true,false,true,false)
                && !RadioNet.allowed(true,true,false,false) && !RadioNet.allowed(true,true,true,true);
        // Closing the last viewer leaves a valid import eligible to commit.
        var jobs=new Pending<Object,OnlineSource.RequestFlag>(OnlineSource.RequestFlag::cancel);
        var radio=new Object();
        var first=new OnlineSource.RequestFlag();
        jobs.put(radio,first);
        var viewers=new java.util.ArrayList<>(java.util.List.of("menu"));
        RadioNet.prune(viewers,v->false);
        var identity=RadioNet.identity(tag);
        assert !identity.equals(RadioNet.identity(tag));
        identity.save(tag);
        var restored=RadioNet.identity(roundTrip(tag));
        assert restored.equals(identity);
        var snapshot=new Snapshot(stream,"",identity);
        assert !snapshot.accepts(true,stream,"",RadioNet.identity(new CompoundTag()));
        assert !RadioNet.duplicate(stream,video,Stage.DOWNLOADING);
        assert !RadioNet.duplicate("",video,Stage.RESOLVING);
        assert !RadioNet.duplicate(video,video,Stage.FAILED);
        assert RadioNet.duplicate(video,video,Stage.QUEUED);
        assert RadioNet.action(false,false,false,false)==Action.WAIT;
        assert RadioNet.action(false,false,false,true)==Action.WAIT;
        assert RadioNet.action(false,true,snapshot.accepts(true,stream,"",restored),true)==Action.APPLY;
        assert RadioNet.action(false,true,false,true)==Action.CANCEL;
        assert RadioNet.action(true,false,false,true)==Action.CANCEL;
        assert RadioNet.action(true,true,true,true)==Action.CANCEL;
        assert RadioNet.TTL==1_800_000_000_000L;
        var bounded=new Pending<Integer,Boolean>(v->{});
        for (int i=0;i<RadioNet.CAP;i++) bounded.put(i,false);
        assert !bounded.makeRoom(v->v);
        bounded.put(12,true);
        assert bounded.makeRoom(v->v) && !bounded.containsKey(12) && bounded.size()==RadioNet.CAP-1;
        assert viewers.isEmpty() && jobs.check(radio,first,snapshot.accepts(true,stream,"",restored)) && first.current();
        jobs.supersede(radio);
        var next=new OnlineSource.RequestFlag();
        jobs.put(radio,next);
        assert !first.current() && !jobs.check(radio,first,true) && next.current();
        assert !jobs.check(radio,next,snapshot.accepts(true,stored,"",restored)) && !next.current();
        assert !snapshot.accepts(true,stream,video,restored) && !snapshot.accepts(true,stream,"",new Identity(identity.id(),3));
        var broken=new OnlineSource.RequestFlag();
        jobs.put(radio,broken);
        assert !jobs.check(radio,broken,snapshot.accepts(false,stream,"",restored)) && !broken.current() && jobs.isEmpty();

        Gate g=new Gate(0);
        assert g.notifyRejection(0) && !g.notifyRejection(1) && g.notifyRejection(1_000_000_000L);
        for (int i=0;i<4;i++) assert g.admit(0,4);
        assert !g.admit(0,4);
        for (int i=0;i<4;i++) { g.done(); assert g.admit(0,4); }
        g.done();
        assert !g.admit(249999999,4) && g.admit(250000000,4);
        assert RadioNet.fits("音".repeat(10915)) && !RadioNet.fits("音".repeat(10916));
        var b=new FriendlyByteBuf(Unpooled.buffer());
        try {
            for (String input:new String[]{video,stored,stream," "+stream+" ","","a".repeat(RadioNet.MAX_INPUT)}) {
                Submit p=new Submit(4,21,input);
                b.clear();
                RadioNet.encode(p,b);
                assert RadioNet.decode(b).equals(p);
            }
            b.clear();
            b.writeLong(0);
            b.writeUtf("b".repeat(RadioNet.MAX_INPUT+1));
            reject(()->RadioNet.decode(b));
            b.clear();
            RadioNet.encode(new Submit(4,21,video),b);
            b.writeByte(1);
            reject(()->RadioNet.decode(b));
            b.clear();
            reject(()->RadioNet.decode(b));
            for (Stage stage:Stage.values()) {
                b.clear();
                Update p=new Update(7,8,stage,stage==Stage.QUEUED ? 256 : 100,Component.translatable("etched_plus.online.failed"),true,video);
                RadioNet.write(p,b);
                assert RadioNet.read(b).equals(p);
            }
            for (int value:new int[]{-1,101}) {
                b.clear();
                RadioNet.write(new Update(4,5,Stage.DOWNLOADING,value,Component.empty(),true,video),b);
                reject(()->RadioNet.read(b));
            }
            b.clear();
            RadioNet.write(new Update(4,0,Stage.FAILED,0,Component.empty(),true,stream),b);
            reject(()->RadioNet.read(b));
            for (int index:new int[]{8,13,14}) {
                b.clear();
                RadioNet.write(new Update(4,5,Stage.READY,100,Component.empty(),false,""),b);
                if (index==14) b.writeByte(0); else b.setByte(index,255);
                reject(()->RadioNet.read(b));
            }
        } finally { b.release(); }
        System.out.println("Phase 20 backend radio checks passed");
    }
}
