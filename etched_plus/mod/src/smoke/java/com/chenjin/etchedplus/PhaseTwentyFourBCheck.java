package com.chenjin.etchedplus;

import com.chenjin.etchedplus.audio.AudioLength;
import com.chenjin.etchedplus.boot.MixinStatus;
import com.chenjin.etchedplus.client.RecordGain;
import com.google.gson.JsonParser;
import com.sun.net.httpserver.HttpServer;
import gg.moonflower.etched.api.record.TrackData;
import gg.moonflower.etched.common.item.EtchedMusicDiscItem;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.item.*;
import java.lang.reflect.Proxy;
import java.net.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;

/** Phase 24 B: other mods. Mixin placement is in transformCheck. */
public final class PhaseTwentyFourBCheck {
    private static final Path SAMPLES=Path.of("src/smoke/resources");

    public static void main(String[] args) throws Exception {
        net.minecraft.SharedConstants.tryDetectVersion();
        net.minecraft.server.Bootstrap.bootStrap();
        lengths();
        discs();
        stored();
        probe();
        negotiation();
        tints();
        gain();
        System.out.println("Phase 24 B disc lengths, NBT, probe limits, negotiation, tints and record gain passed");
    }

    private static void lengths() {
        for (String name:List.of("dash.mp4","fast.m4a","tail.m4a","surround.m4a","high.flac","lossless.flac","surround.flac",
                "mono.aifc","pcm.aiff","native.mp3","native.wav","opus.ogg","surround.ogg","vorbis.ogg","opus.webm")) {
            long ms=AudioLength.millis(SAMPLES.resolve(name));
            assert ms>=2950 && ms<=4000 : name+" "+ms; // fragmented MP4 rounds up to a second
        }
        assert AudioLength.millis(SAMPLES.resolve("youtube.json"))==-1;
        assert AudioLength.millis(SAMPLES.resolve("missing"))==-1;
    }

    private static void discs() {
        var single=new TrackData("https://example.com/a.mp3","Artist",Component.literal("Title \"x\""));
        var bare=new TrackData("https://example.com/b.mp3",null,null);
        for (var tracks:List.of(new TrackData[]{single},new TrackData[]{bare},new TrackData[]{single,bare,single},new TrackData[0])) {
            var expected=new ItemStack(Items.BRICK);
            var actual=new ItemStack(Items.BRICK);
            for (var stack:List.of(expected,actual)) {
                stack.getOrCreateTag().put("Album",new CompoundTag());
                stack.getTag().putInt("Other",1);
            }
            EtchedMusicDiscItem.setMusic(expected,tracks);
            DiscMusic.put(actual,tracks);
            assert ItemStack.matches(expected,actual) : expected.getTag()+" / "+actual.getTag();
            var plain=expected.copy();
            DiscMusic.write(plain,tracks,true); // without SBEI
            assert ItemStack.matches(expected,plain);
        }
    }

    private static void stored() throws Exception {
        var dir=Files.createTempDirectory("etched-plus-24b");
        var store=new AudioStore(dir.resolve("audio"));
        try {
            var wav=store.add(SAMPLES.resolve("native.wav").toAbsolutePath(),"wav",1L<<30).get(10,TimeUnit.SECONDS);
            var mp3=store.add(SAMPLES.resolve("native.mp3").toAbsolutePath(),"mp3",1L<<30).get(10,TimeUnit.SECONDS);
            EtchedPlus.store=store;
            var disc=new ItemStack(Items.BRICK);
            DiscMusic.put(disc,wav.track());
            var music=disc.getTag().getCompound("Music");
            assert music.contains("Duration",3) && music.getInt("Duration")>=60 && music.getInt("Duration")<=80 : music;
            // A disc made while SBEI answered 200 for our address. The first play must not stop after ten seconds.
            assert mp3.durationMs()<=0;
            assert DiscMusic.length(mp3.track().url(),200)==DiscMusic.SAFE_TICKS;
            int ticks=0;
            for (int i=0;i<100 && (ticks=DiscMusic.length(mp3.track().url(),200))==DiscMusic.SAFE_TICKS;i++) Thread.sleep(50);
            assert ticks>=60 && ticks<=80 : ticks;
            DiscMusic.put(disc,mp3.track());
            assert disc.getTag().getCompound("Music").getInt("Duration")==ticks;
            assert DiscMusic.length(PlusSource.url("0".repeat(64),"mp3"),200)==DiscMusic.SAFE_TICKS;
            assert DiscMusic.length("https://example.com/a.mp3",200)==200;
            assert DiscMusic.length("https://example.com/a.mp3",0)==DiscMusic.SAFE_TICKS;
        } finally {
            EtchedPlus.store=null;
            store.stop();
        }
    }

    private static void probe() throws Exception {
        byte[] song=Files.readAllBytes(SAMPLES.resolve("native.mp3"));
        var server=HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(),0),0);
        server.setExecutor(Executors.newCachedThreadPool(r->{ var t=new Thread(r); t.setDaemon(true); return t; }));
        server.createContext("/song.mp3",e->{ e.sendResponseHeaders(200,song.length); e.getResponseBody().write(song); e.close(); });
        server.createContext("/stall",e->{
            e.sendResponseHeaders(200,0);
            e.getResponseBody().write(song,0,1000);
            e.getResponseBody().flush();
            try { Thread.sleep(8000); } catch (InterruptedException stop) { /* server closing */ }
        });
        server.start();
        try {
            String base="http://127.0.0.1:"+server.getAddress().getPort();
            DiscMusic.probe(base+"/song.mp3",()->true,5000);
            int ticks=DiscMusic.known(base+"/song.mp3");
            assert ticks>=60 && ticks<=80 : ticks;
            long start=System.nanoTime();
            for (int i=0;i<3;i++) DiscMusic.probe(base+"/stall"+i,()->true,400); // more than the pool holds
            assert System.nanoTime()-start<3_000_000_000L : "not bounded";
            start=System.nanoTime();
            DiscMusic.probe(base+"/stall",()->false,20000);
            assert System.nanoTime()-start<1_000_000_000L : "not cancellable";
            assert DiscMusic.known(base+"/stall")==0 && DiscMusic.known(base+"/stall0")==0;
        } finally { server.stop(0); }
    }

    // No timer may disconnect a slow client, and the player is told why the table does not open.
    private static void negotiation() throws Exception {
        try (var in=CompatNet.class.getResourceAsStream("CompatNet.class")) {
            var code=new String(in.readAllBytes(),java.nio.charset.StandardCharsets.ISO_8859_1);
            assert !code.contains("delayedExecutor") && !code.contains("command.timeout");
        }
        for (String locale:List.of("zh_tw","zh_cn","en_us")) {
            var lang=JsonParser.parseString(Files.readString(Path.of("src/main/resources/assets/etched_plus/lang/"+locale+".json"))).getAsJsonObject();
            assert lang.has("etched_plus.etch.negotiating") && !lang.has("etched_plus.command.timeout") : locale;
        }
    }

    // The provider itself answers, as Embeddium asks it directly.
    private static void tints() {
        var provider=VinylModels.discColor((stack,index)->1000+index);
        var disc=new ItemStack(Items.BRICK);
        for (int i=0;i<3;i++) assert provider.getColor(disc,i)==1000+i;
        disc.getOrCreateTagElement("display").putInt("color",0x123456);
        assert provider.getColor(disc,0)==1000 : "display.color without our tag stays with Etched";
        disc.getOrCreateTagElement("etched_plus:vinyl");
        assert provider.getColor(disc,0)==0x123456 && provider.getColor(disc,1)==1001;
    }

    private static SoundInstance sound(SoundSource source,String id) {
        return (SoundInstance)Proxy.newProxyInstance(PhaseTwentyFourBCheck.class.getClassLoader(),new Class<?>[]{SoundInstance.class},
                (self,method,args)->method.getReturnType()==SoundSource.class ? source
                        : method.getReturnType()==ResourceLocation.class ? new ResourceLocation(id) : null);
    }

    private static void gain() {
        Config.CLIENT.setConfig(com.electronwill.nightconfig.core.CommentedConfig.inMemory());
        var disc=sound(SoundSource.RECORDS,"etched:etched_music_disc");
        assert RecordGain.direct(.8f,disc)==1.2f;
        assert RecordGain.direct(.8f,sound(SoundSource.RECORDS,"minecraft:block.note_block.harp"))==.8f;
        assert RecordGain.direct(.8f,sound(SoundSource.BLOCKS,"minecraft:block.stone.break"))==.8f;
        assert fallback(disc)==.8f : "gain applied twice";
        // The final-value hooks did not apply: the old hook takes over, still once.
        System.setProperty("etched_plus.mixin.plugin","1");
        MixinStatus.fail("SoundGainMixin","test");
        MixinStatus.ok("SoundEngineMixin");
        MixinStatus.ok("ChannelMixin");
        assert RecordGain.direct(.8f,disc)==.8f;
        assert fallback(disc)==1.2f;
    }
    private static float fallback(SoundInstance disc) {
        RecordGain.push(RecordGain.KIND_PLAY,disc);
        float result=RecordGain.scale(.8f,SoundSource.RECORDS);
        RecordGain.pop(RecordGain.KIND_PLAY,disc);
        return result;
    }
}
