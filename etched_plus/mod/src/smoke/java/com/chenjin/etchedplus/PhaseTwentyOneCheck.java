package com.chenjin.etchedplus;

import com.chenjin.etchedplus.client.SourceStatus.*;
import com.chenjin.etchedplus.OnlineMedia.Failure;
import com.google.gson.JsonParser;
import io.netty.buffer.Unpooled;
import net.minecraft.network.FriendlyByteBuf;
import java.io.*;
import java.net.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import com.chenjin.etchedplus.audio.AudioFormatSniffer;

public final class PhaseTwentyOneCheck {
    interface Task { void run() throws Exception; }
    static void reject(Task task) throws Exception {
        try { task.run(); throw new AssertionError("accepted"); }
        catch (IOException|RuntimeException expected) {}
    }
    static ImportQueue.Ticket ticket() throws Exception {
        return new ImportQueue(1,0).acquire(UUID.randomUUID(),System.nanoTime()+TimeUnit.SECONDS.toNanos(30),()->true);
    }
    static SafeHttp fake(SafeHttp.Transport transport) {
        return new SafeHttp(h->new InetAddress[]{InetAddress.getByName(h.equals("private.test")?"127.0.0.1":"8.8.8.8")},transport);
    }
    static SafeHttp.Reply reply(int code,String redirect,long size,byte[] body) {
        return new SafeHttp.Reply(code,redirect,size,new ByteArrayInputStream(body),()->{});
    }
    static SafeHttp.Reply json(String body) { return reply(200,null,-1,body.getBytes(java.nio.charset.StandardCharsets.UTF_8)); }
    static void headers() throws Exception {
        for (String header:List.of("OK: yes\r\n","X: "+"a".repeat(20000)+"\r\n","X: a\r\n".repeat(110))) {
            var loop=InetAddress.getByName("127.0.0.1");
            try (var server=new ServerSocket(0,1,loop); var t=ticket()) {
                server.setSoTimeout(3000);
                var sent=CompletableFuture.runAsync(()->{
                    try (var socket=server.accept()) {
                        socket.setSoTimeout(3000);
                        var reader=new BufferedReader(new InputStreamReader(socket.getInputStream()));
                        while (!reader.readLine().isEmpty()) {}
                        socket.getOutputStream().write(("HTTP/1.1 200 OK\r\n"+header+"Content-Length: 0\r\n\r\n").getBytes());
                    } catch (IOException e) { throw new UncheckedIOException(e); }
                });
                URI uri=URI.create("http://127.0.0.1:"+server.getLocalPort()+"/");
                try (var response=SafeHttp.connect(uri,new InetAddress[]{loop},false,false,t)) {
                    assert header.startsWith("OK") && response.status()==200;
                } catch (IOException expected) {
                    assert !header.startsWith("OK") && expected.toString().toLowerCase(Locale.ROOT).contains("maximum"):expected;
                }
                sent.get(4,TimeUnit.SECONDS);
            }
        }
    }
    static void timer() throws Exception {
        var field=SafeHttp.class.getDeclaredField("TIMER");
        field.setAccessible(true);
        var timer=(ScheduledThreadPoolExecutor)field.get(null);
        assert timer.allowsCoreThreadTimeOut() && timer.getKeepAliveTime(TimeUnit.SECONDS)<=5;
        assert timer.getRemoveOnCancelPolicy() && timer.getQueue().isEmpty();
    }
    static void dnsCancel() throws Exception {
        try (var t=ticket()) {
            var entered=new CountDownLatch(1);
            var http=new SafeHttp(h->{
                entered.countDown();
                try { Thread.sleep(4000); } catch (InterruptedException ignored) {}
                throw new IOException();
            },(u,a,b,p,q)->{throw new AssertionError();});
            var request=CompletableFuture.runAsync(()->{
                try { http.json("https://a.test",false,t); throw new AssertionError(); }
                catch (IOException e) { assert e instanceof Failure f && f.key.equals("cancelled"); }
            });
            assert entered.await(2,TimeUnit.SECONDS);
            t.cancel();
            request.get(1,TimeUnit.SECONDS);
        }
    }
    static void http() throws Exception {
        for (String ip:List.of("0.0.0.0","127.0.0.1","10.2.3.4","172.16.0.1","192.168.0.1","169.254.0.1",
                "100.64.0.1","100.127.255.255","224.0.0.1","::1","fe80::1","fc00::1","fd00::1","ff02::1"))
            assert !SafeHttp.external(InetAddress.getByName(ip));
        for (String u:List.of("http://a.test","https://u@a.test","https://a.test:444","https://a.test/#x"))
            reject(()->SafeHttp.host(URI.create(u)));
        assert Fallbacks.cdn("x.bilivideo.com") && !Fallbacks.cdn("evilbilivideo.com") && !Fallbacks.cdn("a.bilivideo.com.evil");
        try (var t=ticket()) {
            long end=t.deadline;
            t.attemptDeadline=System.nanoTime()-1;
            reject(t::remaining);
            t.attemptDeadline=end;
            assert t.remaining()>0;
            int[] calls={0};
            for (String next:List.of("https://private.test","https://evil.test","http://a.test","/again")) {
                calls[0]=0;
                var http=fake((u,a,b,p,q)->{ calls[0]++; return reply(302,next,0,new byte[0]); });
                reject(()->http.transfer(URI.create("https://a.test"),h->!h.equals("evil.test"),false,false,t,20,OutputStream.nullOutputStream(),n->{}));
                assert calls[0]==(next.startsWith("/")?4:1);
            }
            for (var response:List.of(json("{"),json("{'x':1}"),json("{}[]"),reply(200,null,SafeHttp.JSON+1,new byte[0]),
                    reply(200,null,-1,new byte[SafeHttp.JSON+1]),reply(429,null,0,new byte[0]))) {
                reject(()->fake((u,a,b,p,q)->response).json("https://a.test",false,t));
            }
            calls[0]=0;
            var refused=fake((u,a,b,p,q)->{calls[0]++; return reply(403,null,0,new byte[0]);});
            for (int i=0;i<2;i++) reject(()->refused.json("https://a.test",false,t));
            assert calls[0]==1;
            for (long length:List.of(-1L,11L)) reject(()->fake((u,a,b,p,q)->reply(200,null,length,new byte[11]))
                    .transfer(URI.create("https://a.test"),h->true,false,false,t,10,OutputStream.nullOutputStream(),n->{}));
        }
    }
    static final String PAGES="""
            {"code":0,"data":[{"page":1,"cid":31,"duration":1000},{"page":5,"cid":42,"duration":12,"part":"five"}]}
            """;
    static final String PLAY="""
            {"code":0,"data":{"dash":{"audio":[{"codecs":"mp4a.40.29","baseUrl":"https://bad","bandwidth":999},
            {"codecs":"mp4a.40.2","baseUrl":"https://low.bilivideo.com","bandwidth":5},
            {"codecs":"mp4a.40.2","baseUrl":"https://best.bilivideo.com","bandwidth":99}]}}}
            """;
    static final String VIDEO="""
            {"videoId":"jNQXAC9IVRw","lengthSeconds":19,"title":"test","author":"a",
            "adaptiveFormats":[{"type":"audio/mp4; codecs=\\"mp4a.40.2\\"","url":"/sound"}]}
            """;
    static void relays() throws Exception {
        var data=JsonParser.parseString("""
            [["a.test",{"type":"https","api":false,"uri":"https://a.test"}],
            ["b.test",{"type":"http","uri":"https://b.test"}],["c.test",{"type":"https","uri":"https://d.test"}],null]
            """);
        assert Fallbacks.filter(data).equals(List.of("a.test"));
        assert Fallbacks.origin("https://a.test/path")==null;
        var hosts=new ArrayList<String>();
        var fallback=new Fallbacks(fake((u,a,b,p,q)->{
            hosts.add(u.getHost());
            if (u.toString().equals(Fallbacks.LIST)) return json(data.toString());
            return reply(502,null,0,new byte[0]);
        }));
        try (var t=ticket()) {
            for (int i=0;i<2;i++) reject(()->fallback.fetch(OnlineLink.parse(Fallbacks.YT),1,t,null,100,n->{},List.of("https://b.test"),true));
            assert hosts.equals(List.of("b.test","api.invidious.io","a.test","b.test","a.test")):hosts;
            hosts.clear();
            reject(()->fallback.fetch(OnlineLink.parse(Fallbacks.YT),1,t,null,100,n->{},
                    List.of("http://x.test","https://a.test","https://a.test","https://b.test","https://c.test","https://d.test"),true));
            assert hosts.equals(List.of("a.test","b.test","c.test"));
            var bad=new Fallbacks(fake((u,a,b,p,q)->{
                assert u.getHost().equals("a.test");
                return json(VIDEO.replace("/sound","https://evilgooglevideo.com/sound"));
            }));
            reject(()->bad.fetch(OnlineLink.parse(Fallbacks.YT),1,t,null,100,n->{},List.of("https://a.test"),false));
        }
    }
    static void lists() throws Exception {
        var count=new AtomicInteger();
        var started=new CountDownLatch(1);
        var release=new CountDownLatch(1);
        var f=new Fallbacks(fake((u,a,b,p,t)->{
            if (count.incrementAndGet()==1) t.cancel();
            else {
                started.countDown();
                try { assert release.await(2,TimeUnit.SECONDS); }
                catch (InterruptedException e) { throw new IOException(e); }
            }
            return json("[[\"a.test\",{\"type\":\"https\",\"uri\":\"https://a.test\"}]]");
        }));
        try (var t=ticket()) { reject(()->f.list(t)); }
        Callable<List<String>> get=()->{ try (var t=ticket()) { return f.list(t); } };
        var pool=Executors.newFixedThreadPool(2);
        try {
            var one=pool.submit(get);
            assert started.await(2,TimeUnit.SECONDS);
            var two=pool.submit(get);
            assert !two.isDone();
            release.countDown();
            assert one.get().equals(List.of("a.test")) && two.get().equals(one.get()) && count.get()==2;
        } finally { pool.shutdownNow(); }
    }
    static void refusal() throws Exception {
        try { OnlineMedia.select("{\"duration\":61}",1); throw new AssertionError(); }
        catch (Failure e) { assert e.key.equals("long"); }
        for (String reason:List.of("Private video","Endpoint disabled")) {
            var calls=new AtomicInteger();
            var f=new Fallbacks(fake((u,a,b,p,t)->{
                calls.incrementAndGet();
                return reply(403,null,-1,("{\"error\":\""+reason+"\"}").getBytes());
            }));
            try (var t=ticket()) {
                reject(()->f.fetch(OnlineLink.parse(Fallbacks.YT),1,t,null,100,n->{},List.of("https://a.test","https://b.test"),false));
                assert calls.get()==(reason.startsWith("Private")?1:2);
            }
        }
    }
    static void samples(Path root,byte[] audio) throws Exception {
        for (String name:List.of("fast.m4a","tail.m4a","dash.mp4")) {
            var file=Path.of("src/smoke/resources",name);
            long seconds=AudioFormatSniffer.relaySeconds(file,60,()->{});
            assert seconds>=3 && seconds<=4:seconds;
        }
        int start=new String(audio,java.nio.charset.StandardCharsets.ISO_8859_1).indexOf("moof")-4;
        var file=root.resolve("long.mp4");
        try (var out=Files.newOutputStream(file)) {
            out.write(audio,0,start);
            for (int i=0;i<24;i++) out.write(audio,start,audio.length-start);
        }
        assert AudioFormatSniffer.relaySeconds(file,60,()->{})==61;
        int[] checks={0};
        reject(()->AudioFormatSniffer.relaySeconds(file,60,()->{ if (++checks[0]==2) throw new Failure("cancelled"); }));
        assert checks[0]==2;
    }
    static void pipeline() throws Exception {
        var data=com.electronwill.nightconfig.core.CommentedConfig.inMemory();
        Config.SERVER.correct(data);
        Config.SERVER.acceptConfig(data);
        var common=com.electronwill.nightconfig.core.CommentedConfig.inMemory();
        Config.COMMON.correct(common);
        Config.COMMON.acceptConfig(common);
        assert Config.bool(Config.DIRECT) && !Config.bool(Config.RELAY);
        Config.YOUTUBE.set(false);
        Config.RELAY.set(true);
        assert !SourceHealth.enabled(Source.YOUTUBE_RELAY);
        Config.YOUTUBE.set(true);
        Config.INSTANCES.set(List.of("https://a.test"));
        Config.AUTO_LIST.set(false);
        var events=new ArrayList<String>();
        var root=Files.createTempDirectory(Path.of("build"),"phase21-");
        var tmp=root.resolve("tmp");
        var store=new AudioStore(root.resolve("audio"));
        byte[] audio=Files.readAllBytes(Path.of("src/smoke/resources/dash.mp4"));
        samples(root,audio);
        boolean[] cancel={true};
        Runnable[] toggle={null};
        var http=fake((u,a,b,p,t)->{
            assert t.attemptDeadline==t.deadline;
            events.add(u.getHost());
            if (u.getPath().endsWith("pagelist")) return json(PAGES);
            if (u.getPath().endsWith("playurl")) { assert u.getQuery().contains("&cid=42&"); return json(PLAY); }
            if (toggle[0]!=null) {
                toggle[0].run();
                return reply(502,null,0,new byte[0]);
            }
            if (u.getPath().contains("/videos/")) return json(VIDEO);
            assert b?u.getHost().equals("best.bilivideo.com"):u.getHost().equals("a.test") && u.getPath().equals("/sound");
            if (cancel[0]) return new SafeHttp.Reply(200,null,audio.length,new ByteArrayInputStream(audio) {
                @Override public synchronized int read(byte[] dst,int off,int len) {
                    if (pos>0) t.cancel();
                    return super.read(dst,off,Math.min(16,len));
                }
            },()->{});
            return reply(200,null,audio.length,audio);
        });
        var options=new OnlineDownloader.Options(1,30,AudioFiles.MAX,"",List.of());
        var progress=new OnlineDownloader.Progress() {
            public void stage(String key) {}
            public void percent(int n) {}
        };
        var yt=OnlineLink.parse(Fallbacks.YT);
        var bili=OnlineLink.parse(Fallbacks.BILI);
        String[] error={"failed"};
        int[] refused={0};
        var opened=new CountDownLatch(1);
        var finish=new CountDownLatch(1);
        var probeStarted=new CountDownLatch(1);
        var probeFinish=new CountDownLatch(1);
        try (var binary=new YtBinary(Files.createDirectories(root.resolve("bin")),Path.of(System.getProperty("java.home"),"bin",
                System.getProperty("os.name").startsWith("Windows")?"java.exe":"java").toString(),false,0);
             var downloader=new OnlineDownloader(binary,tmp,store,http) {
                 @Override OnlineMedia extract(OnlineLink l,Options o,Progress p,ImportQueue.Ticket t,ImportLog log,long limit,String prefix,String client) throws Exception {
                     if (prefix==null) {
                         probeStarted.countDown();
                         assert probeFinish.await(3,TimeUnit.SECONDS);
                         throw new Failure("failed");
                     }
                     if (error[0].equals("slow")) {
                         writeAudio(new InputStream() {
                             public int read() throws IOException {
                                 opened.countDown();
                                 try { if (!finish.await(3,TimeUnit.SECONDS)) throw new IOException(); }
                                 catch (InterruptedException e) { throw new IOException(e); }
                                 return -1;
                             }
                         },tmp.resolve(prefix+"audio"),limit,t);
                         assert opened.await(2,TimeUnit.SECONDS);
                         t.cancel();
                         throw new Failure("cancelled");
                     }
                     if (error[0].equals("pipe")) {
                         var out=writeAudio(new InputStream() {
                             public int read() throws IOException { throw new IOException("pipe"); }
                         },tmp.resolve(prefix+"audio"),limit,t);
                         output(out,t,true);
                         throw new AssertionError();
                     }
                     assert t.attemptDeadline<t.deadline && t.remaining()>0;
                     events.add(client);
                     if (refused[0]-->0) {
                         assert log.plain && client.isEmpty();
                         log.line("ERROR: unable to download video data: HTTP Error 403: Forbidden");
                         throw new Failure("failed");
                     }
                     log.extractor=true;
                     log.definitive=Fallbacks.definitive(error[0]);
                     throw new Failure(log.definitive?"failed":error[0]);
                 }
             }) {
            store.quotaLeft(UUID.randomUUID(),AudioFiles.MAX);
            for (String key:List.of("private video","video has been removed","live","long","full","denied","disabled","cancelled","region")) {
                error[0]=key;
                events.clear();
                reject(()->downloader.download(yt,options,progress));
                assert events.equals(List.of("")):events;
            }
            error[0]="slow";
            try (var t=ticket()) {
                reject(()->downloader.download(yt,options,progress,t,new ImportLog()));
                assert !t.writer.isDone();
                try (var files=Files.list(tmp)) { assert files.count()==1; }
                reject(()->store.reserve(1,AudioFiles.MAX,false));
                finish.countDown();
                t.writer.get(2,TimeUnit.SECONDS);
                long available=store.reserve(AudioFiles.MAX,AudioFiles.MAX,true);
                assert available==AudioFiles.MAX;
                store.release(available);
            }
            try (var files=Files.list(tmp)) { assert files.findAny().isEmpty(); }
            try (var t=ticket()) {
                var target=tmp.resolve("test");
                var full=downloader.writeAudio(new ByteArrayInputStream(new byte[2]),target,1,t);
                try { OnlineDownloader.output(full,t,true); throw new AssertionError(); }
                catch (Failure e) { assert e.key.equals("full"); }
                var disk=downloader.writeAudio(InputStream.nullInputStream(),target,1,t);
                try { OnlineDownloader.output(disk,t,true); throw new AssertionError(); }
                catch (FileAlreadyExistsException expected) {}
                Files.delete(target);
            }
            var health=downloader.sources;
            assert !java.lang.reflect.Modifier.isSynchronized(SourceHealth.class
                    .getDeclaredMethod("set",Source.class,boolean.class).getModifiers());
            error[0]="pipe";
            Config.INSTANCES.set(List.of("https://a.test","https://b.test"));
            for (Source row:List.of(Source.YOUTUBE_RELAY,Source.YOUTUBE)) {
                events.clear();
                toggle[0]=()->{ health.set(row,false); health.set(row,true); };
                reject(()->downloader.download(yt,options,progress));
                assert events.equals(List.of("a.test")):events;
            }
            toggle[0]=null;
            Config.INSTANCES.set(List.of("https://a.test"));
            error[0]="failed";
            events.clear();
            try { downloader.download(bili,options,progress); throw new AssertionError(); }
            catch (Failure ex) { assert ex.key.equals("cancelled"); }
            try (var files=Files.list(tmp)) { assert files.findAny().isEmpty(); }
            assert store.online(bili.id())==null;
            cancel[0]=false;
            events.clear();
            var entry=downloader.download(yt,options,progress);
            assert events.equals(List.of("","web_safari","tv","a.test","a.test")):events;
            assert entry.sources().containsKey(yt.id());
            assert entry.sources().get(yt.id()).seconds()==AudioFormatSniffer.relaySeconds(Path.of("src/smoke/resources/dash.mp4"),60,()->{});
            assert downloader.sources.snapshot(false).entries().get(0).health()==Health.BACKUP_ONLY;
            long second=1_000_000_000L;
            assert !OnlineDownloader.tooSlow(19*second,0,60*second) && OnlineDownloader.tooSlow(20*second,0,60*second);
            assert !OnlineDownloader.tooSlow(20*second,50,60*second) && OnlineDownloader.tooSlow(20*second,20,60*second);
            assert !OnlineDownloader.tooSlow(150*second,20,30*second);
            // A refused link gets one more lookup without a JS runtime.
            refused[0]=1;
            events.clear();
            var again=OnlineLink.parse("https://youtu.be/dQw4w9WgXcQ");
            try { downloader.download(again,options,progress); } catch (Exception otherVideo) { /* the fake relay only knows one */ }
            assert events.subList(0,4).equals(List.of("","","web_safari","tv")):events;
            error[0]="binaryFailed";
            entry=downloader.download(bili,options,progress);
            assert entry.sources().get(bili.id()).title().equals("five");
            health.set(Source.YOUTUBE,false);
            assert !Config.bool(Config.YOUTUBE);
            health.set(Source.YOUTUBE,true);
            assert Config.bool(Config.YOUTUBE);
            assert health.snapshot(true).entries().get(3).health()==Health.UNKNOWN;
            health.set(Source.YOUTUBE_RELAY,false);
            assert health.check(false);
            assert !health.check(true);
            assert probeStarted.await(2,TimeUnit.SECONDS);
            var rows=health.snapshot(true).entries();
            assert rows.get(0).health()==Health.CHECKING && rows.get(2).health()==Health.OK;
            try (var t=ticket()) {
                health.bind(t,health.plan(yt));
                health.set(Source.YOUTUBE_RELAY,true);
                assert t.remaining()>0;
                health.verified(new SourceHealth.Download(null,t.plan.first(),""),true);
            }
            probeFinish.countDown();
            long end=System.nanoTime()+TimeUnit.SECONDS.toNanos(2);
            while (health.snapshot(true).checking() && System.nanoTime()<end) Thread.sleep(10);
            assert !health.snapshot(true).checking() && health.snapshot(true).entries().get(0).health()==Health.OK;
            assert !health.check(true);
            try (var t=ticket()) {
                var plan=health.plan(yt);
                health.set(Source.YOUTUBE,false);
                health.set(Source.YOUTUBE,true);
                reject(()->health.bind(t,plan));
            }
        } finally {
            store.stop();
            try (var files=Files.walk(root)) {
                for (var f:files.sorted(Comparator.reverseOrder()).toList()) Files.deleteIfExists(f);
            }
        }
    }
    static void packets() throws Exception {
        var initial=com.chenjin.etchedplus.client.SourceStatus.class.getDeclaredMethod("initial",boolean.class);
        initial.setAccessible(true);
        var missing=(Snapshot)initial.invoke(null,false);
        assert !missing.serverSupports() && !missing.canManage() && !missing.checking() && missing.entries().size()==4;
        for (Source source:Source.values()) assert missing.entries().get(source.ordinal()).source()==source;
        assert SourceNet.ACCEPT.test(net.minecraftforge.network.NetworkRegistry.ABSENT.version());
        assert SourceNet.ACCEPT.test("1") && !SourceNet.ACCEPT.test("2");
        assert ToolNet.allowed(true,0) && ToolNet.allowed(false,3) && !ToolNet.allowed(false,2);
        assert SourceNet.allow(null,0,100)==1 && SourceNet.allow(null,0,599)<0 && SourceNet.allow(null,0,600)==0;
        assert Fallbacks.relayMedia("yt.example.com","yt-comp6.example.com") && Fallbacks.relayMedia("yt.example.com","a.googlevideo.com");
        assert !Fallbacks.relayMedia("yt.example.com","example.org") && !Fallbacks.relayMedia("yt.example.com","notexample.com")
                && !Fallbacks.relayMedia("inv.co.uk","other.co.uk");
        var format=com.google.gson.JsonParser.parseString("{\"baseUrl\":\"https://upos.akamaized.net/a\",\"backupUrl\":[\"https://x.bilivideo.com/a\"]}").getAsJsonObject();
        assert Fallbacks.media(format).equals(List.of(java.net.URI.create("https://x.bilivideo.com/a")));
        assert SourceNet.allow(null,1,100)==0 && SourceNet.allow(null,1,10099)<0 && SourceNet.allow(null,1,10100)==0;
        assert SourceNet.allow(null,2,200)==0 && SourceNet.allow(null,9,699)<0 && SourceNet.allow(null,9,700)==0;
        var rows=Arrays.stream(Source.values()).map(s->new Entry(s,true,Health.OK,"","a".repeat(128),-1)).toList();
        var packet=new Snapshot(rows,true,true,false,0);
        var b=new FriendlyByteBuf(Unpooled.buffer());
        try {
            SourceNet.encode(packet,b);
            assert SourceNet.decode(b).entries().equals(rows);
            b.clear();
            SourceNet.encode(new Snapshot(rows,true,true,false,1,7),b);
            var ack=SourceNet.decode(b);
            assert ack.acceptedSince(6) && !ack.acceptedSince(7);
            for (int index:List.of(0,1,2)) {
                b.clear();
                SourceNet.encode(packet,b);
                b.setByte(index,255);
                reject(()->SourceNet.decode(b));
            }
            b.clear();
            SourceNet.encode(packet,b);
            b.writeByte(0);
            reject(()->SourceNet.decode(b));
            b.clear().writeByte(1).writeByte(2).writeByte(0);
            b.writeUtf("x".repeat(129));
            reject(()->SourceNet.decode(b));
            b.clear().writeZero(1601);
            reject(()->SourceNet.decode(b));
            b.clear().writeByte(10);
            reject(()->ToolNet.single(b,9));
            b.clear().writeShort(1);
            reject(()->ToolNet.single(b,9));
        } finally { b.release(); }
    }
    public static void main(String[] args) throws Exception {
        long start=System.nanoTime();
        headers();
        timer();
        dnsCancel();
        lists();
        refusal();
        http();
        relays();
        packets();
        pipeline();
        System.out.println("Phase 21 offline checks passed in "+TimeUnit.NANOSECONDS.toMillis(System.nanoTime()-start)+" ms");
    }
}
