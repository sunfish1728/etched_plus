package com.chenjin.etchedplus;

import com.chenjin.etchedplus.client.ToolStatus.*;
import io.netty.buffer.Unpooled;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import net.minecraft.network.FriendlyByteBuf;

public final class PhaseNineteenBCheck {
    public static void main(String[] args) throws Exception {
        // Register only the version checks. SimpleChannel listeners require ModLauncher transformations.
        var create=net.minecraftforge.network.NetworkRegistry.class.getDeclaredMethod("createInstance",
                net.minecraft.resources.ResourceLocation.class,java.util.function.Supplier.class,
                java.util.function.Predicate.class,java.util.function.Predicate.class);
        create.setAccessible(true);
        Map.of("tools",ToolNet.ACCEPT,"compat",CompatNet.ACCEPT).forEach((id,accept)->{
            try {
                create.invoke(null,new net.minecraft.resources.ResourceLocation("etched_plus",id),
                        (java.util.function.Supplier<String>)()->"1",accept,accept);
            } catch (ReflectiveOperationException ex) { throw new AssertionError(ex); }
        });
        for (String direction:List.of("validateClientChannels","validateServerChannels")) {
            var validate=net.minecraftforge.network.NetworkRegistry.class.getDeclaredMethod(direction,Map.class);
            validate.setAccessible(true);
            for (String id:List.of("tools","compat")) {
                var channel=new net.minecraft.resources.ResourceLocation("etched_plus",id);
                assert !((Map<?,?>)validate.invoke(null,Map.of())).containsKey(channel);
                for (String version:List.of("1",net.minecraftforge.network.NetworkRegistry.ABSENT.version(),
                        net.minecraftforge.network.NetworkRegistry.ACCEPTVANILLA,"2")) {
                    var rejected=(Map<?,?>)validate.invoke(null,Map.of(channel,version));
                    assert rejected.containsKey(channel)==version.equals("2");
                }
            }
        }
        var lookup=new EtchRules.Lookup<String>("url");
        assert lookup.advance(80) && !lookup.advance(0);
        lookup.retry();
        assert lookup.advance(0) && lookup.advance(5) && !lookup.advance(4);
        var reason=net.minecraft.network.chat.Component.literal("failure");
        assert OnlineSource.manualHint(reason).getString().contains("etched_plus.online.hint.manual");
        assert reason.getString().equals("failure");
        assert ToolNet.allowed(true,0) && ToolNet.allowed(false,3) && !ToolNet.allowed(false,2);
        assert ToolNet.allow(null,false,100) && !ToolNet.allow(null,false,599) && ToolNet.allow(null,false,600);
        assert ToolNet.allow(null,true,100) && !ToolNet.allow(null,true,10099) && ToolNet.allow(null,true,10100);
        Part progress=YtBinary.progress("1",50,200);
        assert progress.state()==State.DOWNLOADING && progress.percent()==25;
        assert YtBinary.progress("",1,-1).percent()==-1;
        var snapshot=new Snapshot(progress,new Part(State.FAILED,"",-1,"HTTP 404"),"deno",true,true,0);
        var b=new FriendlyByteBuf(Unpooled.buffer());
        try {
            ToolNet.encode(snapshot,b);
            var copy=ToolNet.decode(b);
            assert copy.ytdlp().equals(progress) && copy.runtime().equals(snapshot.runtime());
            assert copy.canManage() && copy.serverSupports() && copy.runtimeName().equals("deno");
            b.writeShort(0);
            try { ToolNet.single(b,3); throw new AssertionError(); } catch (IllegalArgumentException expected) {}
            b.clear().writeByte(4);
            try { ToolNet.single(b,3); throw new AssertionError(); } catch (IllegalArgumentException expected) {}
        } finally { b.release(); }
        var opt=new OnlineDownloader.Options(10,30,100,"",List.of());
        for (String url:List.of("https://youtu.be/jNQXAC9IVRw","https://www.bilibili.com/video/BV1ZE411S7NX")) {
            var link=OnlineLink.parse(url);
            for (String client:OnlineDownloader.CLIENTS) {
                var cmd=OnlineDownloader.clientArgs(OnlineDownloader.args(Path.of("yt"),link,opt,null,null,100),link,client);
                assert cmd.get(cmd.size()-2).equals("--") && cmd.get(cmd.size()-1).equals(link.url());
                int index=cmd.indexOf("--extractor-args");
                if (link.youtube() && !client.isEmpty()) assert index>0 && cmd.get(index+1).equals("youtube:player_client="+client);
                else assert index<0;
            }
        }
        var youtube=OnlineLink.parse("https://youtu.be/jNQXAC9IVRw");
        for (boolean inline:List.of(false,true)) {
            String value="youtube:player_skip=webpage;player_client=android;lang=en";
            var extra=new ArrayList<>(List.of("--extractor-args","youtube:old=1","--extractor-args=bili:test=1"));
            extra.addAll(inline?List.of("--extractor-args="+value):List.of("--extractor-args",value));
            var options=new OnlineDownloader.Options(10,30,100,"",extra);
            for (String format:new String[]{null,"140"}) {
                var cmd=OnlineDownloader.args(Path.of("yt"),youtube,options,format,"-",100);
                int size=cmd.size();
                OnlineDownloader.clientArgs(cmd,youtube,"tv");
                assert cmd.size()==size && cmd.contains("--extractor-args=bili:test=1");
                assert cmd.get(size-3).equals((inline?"--extractor-args=":"")+"youtube:player_skip=webpage;lang=en;player_client=tv");
            }
        }
        Path bin=Files.createTempDirectory(Path.of("build"),"phase19-").toAbsolutePath();
        try (var binary=new YtBinary(bin,bin.resolve("missing").toString(),false,0)) {
            assert binary.snapshot(false).ytdlp().state()==State.DISABLED;
            var queue=new ImportQueue(1,0);
            synchronized (binary) {
                binary.start("none",false);
                try (var t=queue.acquire(UUID.randomUUID(),System.nanoTime()+TimeUnit.MILLISECONDS.toNanos(150),()->true)) {
                    var seen=new ArrayList<Part>();
                    try { binary.require(t,seen::add); throw new AssertionError(); }
                    catch (OnlineMedia.Failure ex) { assert ex.key.equals("timeout"); }
                    assert seen.get(0).state()==State.CHECKING;
                }
            }
            try (var t=queue.acquire(UUID.randomUUID(),System.nanoTime()+TimeUnit.SECONDS.toNanos(5),()->true)) {
                try { binary.require(t); throw new AssertionError(); }
                catch (OnlineMedia.Failure ex) { assert ex.key.equals("binaryFailed"); }
                assert binary.snapshot(true).ytdlp().state()==State.MISSING;
            }
            var pending=new CompletableFuture<String>();
            try (var t=queue.acquire(UUID.randomUUID(),System.nanoTime()+TimeUnit.MILLISECONDS.toNanos(100),()->true)) {
                try { OnlineDownloader.await(pending,t); throw new AssertionError(); }
                catch (OnlineMedia.Failure ex) { assert ex.key.equals("timeout"); }
                assert pending.complete("stored");
            }
            long writer=YtBinary.use.writeLock();
            try (var t=queue.acquire(UUID.randomUUID(),System.nanoTime()+TimeUnit.SECONDS.toNanos(10),()->true)) {
                var waiting=new FutureTask<Long>(()->binary.readStamp(t));
                new Thread(waiting).start();
                Thread.sleep(150);
                t.cancel();
                try { waiting.get(2,TimeUnit.SECONDS); throw new AssertionError(); }
                catch (ExecutionException ex) { assert ex.getCause() instanceof OnlineMedia.Failure f && f.key.equals("cancelled"); }
            } finally { YtBinary.use.unlockWrite(writer); }
            long stamp=YtBinary.use.readLock();
            var done=new CountDownLatch(1);
            try {
                try { binary.idle(System.nanoTime()+TimeUnit.MILLISECONDS.toNanos(100)); throw new AssertionError(); }
                catch (java.io.IOException ex) { assert ex.getMessage().contains("still in use"); }
                binary.update(done::countDown);
                assert !done.await(100,TimeUnit.MILLISECONDS);
            } finally { YtBinary.use.unlockRead(stamp); }
            assert done.await(5,TimeUnit.SECONDS);
            assert binary.snapshot(true).runtime().state()==State.DISABLED;
            Path old=Files.writeString(bin.resolve("old"),"old");
            Path fresh=Files.writeString(bin.resolve("fresh"),"new");
            var publish=new FutureTask<Void>(()->{
                binary.publish(fresh,old,()->{});
                return null;
            });
            stamp=YtBinary.use.readLock();
            try {
                new Thread(publish).start();
                try { publish.get(100,TimeUnit.MILLISECONDS); throw new AssertionError(); }
                catch (TimeoutException expected) { assert Files.readString(old).equals("old"); }
            } finally { YtBinary.use.unlockRead(stamp); }
            publish.get(5,TimeUnit.SECONDS);
            assert Files.readString(old).equals("new");
        }
        String javaExe=ProcessHandle.current().info().command().orElseThrow();
        try (var binary=new YtBinary(bin,javaExe,false,0)) {
            binary.observedVersion("1.0");
            binary.failed("cannot start executable");
            assert binary.snapshot(false).ytdlp().state()==State.FAILED;
            assert binary.snapshot(false).ytdlp().detail().equals("cannot start executable");
            binary.started();
            assert binary.snapshot(false).ytdlp().state()==State.READY;
        }
        System.out.println("Phase 19 backend checks passed");
    }
}
