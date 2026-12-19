package com.chenjin.etchedplus;

import com.chenjin.etchedplus.client.Timeline;
import com.chenjin.etchedplus.EtchRules.*;
import net.minecraft.nbt.*;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;

public final class PhaseSixCheck {
    private static void timeline() throws Exception {
        com.chenjin.etchedplus.client.StylusCheck.run();
        var root=Path.of("src/main/resources/assets/etched_plus");
        try (var reader=Files.newBufferedReader(root.resolve("etching_anim/etch.json"))) {
            var line=Timeline.parse(reader);
            assert line.duration()==20 && line.diameter()==10;
            assert line.time(30,60)==10 && line.time(300,600)==10 && line.time(601,600)==20;
            assert line.value("groove_progress",0)==0 && line.value("groove_progress",20)==1;
            assert line.value("label_alpha",20)==1;
            assert line.events().stream().anyMatch(e->e.preview_audio() && e.until()>e.t());
            var pops=line.events().stream().filter(Timeline.Event::pop).toList();
            var sounds=line.events().stream().filter(e->"etched_plus:etching.pop".equals(e.sound())).toList();
            assert pops.size()==1 && sounds.size()==1 && pops.get(0).t()==19.9 && sounds.get(0).t()==19.9;
            assert Math.abs(line.value("disc_drop_px",.46)-5.25)<1e-6;
            assert line.value("disc_drop_px",19.9)>0 && line.value("disc_drop_px",20)==6;
            assert line.angle(6,160)>line.angle(5,160);
        }
        assert Timeline.ease("linear",.25)==.25 && Timeline.ease("in",.25)==.0625;
        assert Timeline.ease("out",.25)==.4375 && Timeline.ease("inout",.25)==.15625;
        assert Timeline.ease("step",.999)==0 && Timeline.ease("step",1)==1;
        var line=new Timeline(2,10,Map.of("disc_rpm",List.of(
                new Timeline.Key(0,0,"linear"),new Timeline.Key(1,60,"in"))),List.of());
        assert line.value("disc_rpm",.5)==15 && line.value("disc_rpm",2)==60;
        assert line.angle(2,40)==480 && line.angle(2,80)==960;
    }
    private static void assets() throws Exception {
        var root=Path.of("src/main/resources/assets/etched_plus");
        var json=new com.google.gson.Gson();
        var sounds=json.fromJson(Files.readString(root.resolve("sounds.json")),com.google.gson.JsonObject.class);
        for (var id:List.of("start","scratch","label","pop","ready","fail")) assert sounds.has("etching."+id);
        Set<String> reference=null;
        for (var lang:List.of("en_us","zh_tw","zh_cn")) {
            var keys=json.fromJson(Files.readString(root.resolve("lang/"+lang+".json")),com.google.gson.JsonObject.class).keySet();
            if (reference!=null) assert keys.equals(reference);
            reference=keys;
        }
        for (var entry:Map.of("gui/etching",128,"etching/disc_top",32,"etching/arm",16,"etching/groove",64,"etching/spark",32).entrySet()) {
            var image=javax.imageio.ImageIO.read(root.resolve("textures/"+entry.getKey()+".png").toFile());
            assert image.getWidth()==entry.getValue();
            assert image.getHeight()==(entry.getKey().endsWith("spark")?8:entry.getValue());
        }
    }
    private static CompoundTag stack(String id) {
        var tag=new CompoundTag();
        tag.putString("id","etched:"+id);
        tag.putByte("Count",(byte)1);
        return tag;
    }
    private static void persistence() throws Exception {
        var job=new JobData(42,UUID.randomUUID(),"Player",300,160,11,22,33,"https://example.org/audio",
                stack("etched_music_disc"),stack("blank_music_disc"),stack("music_label"));
        job.result().putString("custom","測試");
        var bytes=new ByteArrayOutputStream();
        NbtIo.writeCompressed(job.save(),bytes);
        var copy=JobData.read(NbtIo.readCompressed(new ByteArrayInputStream(bytes.toByteArray())));
        assert copy.equals(job);
        var saved=new CompoundTag();
        var list=new ListTag();
        list.add(copy.save());
        saved.put("jobs",list);
        var data=EtchJobs.read(saved);
        assert data.busy(net.minecraft.core.BlockPos.of(job.position()));
        assert data.save(new CompoundTag()).equals(saved);
        assert EtchRules.outcome(true,300,job.start(),job.ticks())==Outcome.RUNNING;
        assert EtchRules.outcome(true,459,copy.start(),copy.ticks())==Outcome.RUNNING;
        assert EtchRules.outcome(true,460,copy.start(),copy.ticks())==Outcome.FINISH;
        assert EtchRules.outcome(true,1000,copy.start(),copy.ticks())==Outcome.FINISH;
        assert EtchRules.outcome(false,1000,copy.start(),copy.ticks())==Outcome.REFUND;
        assert EtchRules.scan(false,()->{ throw new AssertionError("unloaded chunk read"); },1000,copy)==Outcome.RUNNING;
        assert EtchRules.scan(true,()->true,1000,copy)==Outcome.FINISH;
        assert EtchRules.scan(true,()->false,1000,copy)==Outcome.REFUND;
        assert copy.label().equals(job.label()) && copy.disc().equals(job.disc());
    }
    private static void protections() throws Exception {
        var tag=new CompoundTag();
        assert !EtchJobs.locked(tag,0);
        tag.putLong("etched_plus_release",120);
        assert EtchJobs.locked(tag.copy(),119);
        assert !EtchJobs.locked(tag,120) && !EtchJobs.locked(tag,121);
        assert tag.getLong("etched_plus_release")==120;
        for (var resolved:List.of(new String[]{"song"},new String[]{"album","song"},
                new String[]{"album","song","next"})) {
            var music=Arrays.copyOfRange(resolved,resolved.length>1 ? 1 : 0,resolved.length);
            var expected=EtchSession.expected(resolved,false);
            assert expected.equals("song") && expected.equals(EtchSession.expected(music,true));
            assert EtchRules.valid(Stage.READY,false,true,true,"url","url",EtchSession.expected(music,true),expected);
        }
        assert EtchSession.expected(new String[0],false)==null;
        var old=new OnlineSource.RequestFlag();
        var next=new OnlineSource.RequestFlag();
        assert old.current();
        old.cancel();
        assert CompletableFuture.supplyAsync(()->!old.current() && next.current()).get(2,TimeUnit.SECONDS);
        var queue=new ImportQueue(1,1);
        try (var ticket=queue.acquire(UUID.randomUUID(),System.nanoTime()+1_000_000_000L,old::current)) {
            throw new AssertionError("cancelled request admitted");
        } catch (OnlineMedia.Failure ex) { assert ex.key.equals("cancelled"); }
    }
    private static void validation() {
        assert EtchRules.valid(Stage.READY,false,true,true,"video","video","hash","hash");
        assert !EtchRules.valid(Stage.READY,true,true,true,"video","video","hash","hash");
        assert !EtchRules.valid(Stage.READY,false,true,false,"video","video","hash","hash");
        assert !EtchRules.valid(Stage.READY,false,false,true,"video","video","hash","hash");
        assert !EtchRules.valid(Stage.READY,false,true,true,"other","video","hash","hash");
        assert !EtchRules.valid(Stage.READY,false,true,true,"video","video","other","hash");
        assert !EtchRules.valid(Stage.FAILED,false,true,true,"video","video","hash","hash");
        var stage=Stage.RESOLVING;
        for (var next:List.of(Stage.QUEUED,Stage.RESOLVING,Stage.DOWNLOADING,Stage.VERIFYING,Stage.READY)) {
            assert EtchRules.progressAllowed(stage,next);
            stage=next;
        }
        assert !EtchRules.progressAllowed(stage,Stage.DOWNLOADING);
        assert EtchRules.progressAllowed(Stage.RESOLVING,Stage.FAILED);
        assert !EtchRules.progressAllowed(Stage.FAILED,Stage.READY);
    }
    private static void queue() throws Exception {
        var queue=new ImportQueue(1,2);
        long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(5);
        var places=new LinkedBlockingQueue<Integer>();
        var pool=Executors.newSingleThreadExecutor();
        try {
            Future<?> waiting;
            try (var active=queue.acquire(UUID.randomUUID(),deadline,()->true)) {
                waiting=pool.submit(()->{
                    try (var ticket=queue.acquire(UUID.randomUUID(),deadline,()->true,places::add)) { return ticket.remaining(); }
                });
                assert places.poll(2,TimeUnit.SECONDS)==1;
            }
            waiting.get(2,TimeUnit.SECONDS);
            assert queue.queued()==0;
        } finally { pool.shutdownNow(); }
    }
    public static void main(String[] args) throws Exception {
        assets();
        timeline();
        validation();
        protections();
        queue();
        persistence();
        System.out.println("Etching timeline, request validation, progress, queue, NBT and job outcomes passed");
    }
}
