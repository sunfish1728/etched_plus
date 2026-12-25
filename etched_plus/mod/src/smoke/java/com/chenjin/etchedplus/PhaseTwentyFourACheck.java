package com.chenjin.etchedplus;

import com.electronwill.nightconfig.core.file.CommentedFileConfig;
import com.google.gson.JsonParser;
import java.io.*;
import java.lang.reflect.InvocationTargetException;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.zip.*;
import javax.net.ssl.*;
import org.objectweb.asm.*;

/** Arguments: vanilla server.jar, Forge userdev jar. */
public final class PhaseTwentyFourACheck {
    interface Task { void run() throws Exception; }
    static String rejected(Task task) throws Exception {
        try { task.run(); }
        catch (IOException expected) { return expected.toString(); }
        throw new AssertionError("accepted");
    }
    static ImportQueue.Ticket ticket(long millis) throws Exception {
        return new ImportQueue(1,0).acquire(UUID.randomUUID(),System.nanoTime()+TimeUnit.MILLISECONDS.toNanos(millis),()->true);
    }
    static void remove(Path root) { RunFolder.delete(root); }

    // ---- B-C1: a dedicated server has only these classes ----

    static List<URL> serverClasses(Path serverJar,Path userdev,Path temp) throws Exception {
        var urls=new ArrayList<URL>();
        try (var jar=new ZipFile(serverJar.toFile())) {
            for (var entry:Collections.list(jar.entries())) {
                if (!entry.getName().startsWith("META-INF/libraries/") || !entry.getName().endsWith(".jar")) continue;
                Path lib=temp.resolve(Path.of(entry.getName()).getFileName().toString());
                try (var in=jar.getInputStream(entry)) { Files.copy(in,lib); }
                urls.add(lib.toUri().toURL());
            }
        }
        assert urls.size()>=25;
        var names=new HashSet<String>();
        try (var jar=new ZipFile(userdev.toFile()); var in=new InputStreamReader(jar.getInputStream(jar.getEntry("config.json")))) {
            for (var lib:JsonParser.parseReader(in).getAsJsonObject().getAsJsonArray("libraries")) {
                String[] p=lib.getAsString().split(":");
                names.add(p[1]+"-"+p[2]+(p.length>3?"-"+p[3]:"")+".jar");
            }
        }
        for (String path:System.getProperty("java.class.path").split(File.pathSeparator)) {
            Path p=Path.of(path);
            String name=p.getFileName().toString();
            if (path.replace('\\','/').contains("/main") && Files.isDirectory(p) || name.equals("codecs.jar")
                    || name.startsWith("etched-") || name.startsWith("forge-") || names.contains(name)) urls.add(p.toUri().toURL());
        }
        return urls;
    }
    static void server(Path root,Path serverJar,Path userdev) throws Exception {
        try (var loader=new URLClassLoader(serverClasses(serverJar,userdev,Files.createDirectories(root.resolve("libraries"))).toArray(URL[]::new),
                ClassLoader.getPlatformClassLoader())) {
            assert loader.getResource("org/apache/http/client/HttpClient.class")==null && loader.getResource("org/lwjgl/system/MemoryUtil.class")==null;
            scan(loader);
            Class<?> yt=loader.loadClass("com.chenjin.etchedplus.YtBinary"), audio=loader.loadClass("com.chenjin.etchedplus.AudioStore"),
                    type=loader.loadClass("com.chenjin.etchedplus.OnlineDownloader");
            var binary=yt.getDeclaredConstructor(Path.class,String.class,boolean.class,int.class);
            var store=audio.getDeclaredConstructor(Path.class);
            var downloader=type.getDeclaredConstructor(yt,Path.class,audio);
            for (var c:List.of(binary,store,downloader)) c.setAccessible(true);
            try {
                var made=downloader.newInstance(binary.newInstance(root.resolve("server-bin"),"",false,0),root.resolve("server-tmp"),
                        store.newInstance(root.resolve("server-audio")));
                Class.forName("com.chenjin.etchedplus.SafeHttp",true,loader);
                ((AutoCloseable)made).close();
            } catch (InvocationTargetException ex) { throw new AssertionError("Dedicated server start",ex.getCause()); }
        }
    }
    private static final Set<String> CLIENT=Set.of("PressRenderer","VinylModels");
    private static final List<String> CLIENT_ONLY=List.of("net/minecraft/client/","com/mojang/blaze3d/","net/minecraftforge/client/");
    static boolean client(String name,Set<String> mixins) {
        if (name.startsWith("client/")) return !name.matches("client/(ToolStatus|SourceStatus)[$].*");
        String top=name.split("[$]")[0];
        return name.startsWith("compat/") || CLIENT.contains(top) || mixins.contains(top);
    }
    static void scan(ClassLoader server) throws Exception {
        String base="com/chenjin/etchedplus/";
        Path classes=Path.of(YtBinary.class.getProtectionDomain().getCodeSource().getLocation().toURI()).resolve(base);
        var mixins=new HashSet<String>();
        try (var in=new InputStreamReader(YtBinary.class.getResourceAsStream("/etched_plus.mixins.json"))) {
            for (var m:JsonParser.parseReader(in).getAsJsonObject().getAsJsonArray("client")) mixins.add("mixin/"+m.getAsString());
        }
        assert !mixins.isEmpty();
        var missing=new TreeSet<String>();
        int count=0;
        List<Path> files;
        try (var all=Files.walk(classes)) { files=all.filter(p->p.toString().endsWith(".class")).toList(); }
        for (Path file:files) {
            String name=classes.relativize(file).toString().replace('\\','/').replace(".class","");
            if (client(name,mixins)) continue;
            count++;
            var reader=new ClassReader(Files.readAllBytes(file));
            var used=new HashSet<String>();
            new ClassReader(reader.b).accept(new org.objectweb.asm.commons.ClassRemapper(new ClassWriter(0),new org.objectweb.asm.commons.Remapper() {
                @Override public String map(String type) { used.add(type); return type; }
            }),0);
            for (String type:used) if (server.getResource(type+".class")==null || CLIENT_ONLY.stream().anyMatch(type::startsWith))
                missing.add(name+" -> "+type);
        }
        assert count>80:count;
        assert missing.isEmpty():missing;
    }
    // ---- B-C1: the HTTP client itself ----

    static byte[] body(String raw,boolean probe,int[] status) throws IOException {
        var in=new ByteArrayInputStream(raw.getBytes(StandardCharsets.ISO_8859_1));
        try (var r=SafeHttp.response(in,probe,()->{})) {
            if (status!=null) status[0]=r.status();
            byte[] bytes=r.body().readAllBytes();
            assert r.length()<0 || r.length()==bytes.length;
            return bytes;
        }
    }
    static void parser() throws Exception {
        String ok="HTTP/1.1 200 OK\r\n";
        for (String raw:List.of(ok+"Content-Length: 5\r\n\r\nhelloEXTRA", ok+"Content-Length: 5\r\ncontent-length: 5\r\n\r\nhello", ok+"\r\nhello",
                "HTTP/1.0 200\r\n\r\nhello", ok+"Transfer-Encoding: Chunked\r\n\r\n2;x=y\r\nhe\r\n003\r\nllo\r\n0\r\nTrailer: x\r\n\r\n",
                "HTTP/1.1 103 Early Hints\r\nLink: x\r\n\r\nHTTP/1.1 100 Continue\r\n\r\n"+ok+"Content-Length: 5\r\n\r\nhello"))
            assert new String(body(raw,false,null),StandardCharsets.US_ASCII).equals("hello"):raw;
        int[] status={0};
        for (int code:new int[]{204,304}) assert body("HTTP/1.1 "+code+" x\r\nContent-Length: 9\r\n\r\n",false,status).length==0 && status[0]==code;
        assert body("HTTP/1.1 206 x\r\nContent-Length: 2\r\nContent-Range: bytes 0-1/2\r\n\r\nab",false,null).length==2;
        assert body("HTTP/1.1 206 x\r\nContent-Length: 2\r\nContent-Range: bytes 0-1/9\r\n\r\nab",true,null).length==2;
        for (String bad:List.of("", "HTTP/1.1 200 OK\r\nA: b", "junk\r\n\r\n", "HTTP/2 200 OK\r\n\r\n", "HTTP/1.1 101 Up\r\n\r\n",
                "HTTP/1.1 100 C\r\n\r\n".repeat(9)+ok+"\r\n",
                ok+"Content-Length: 5\r\n\r\nhell", ok+"Content-Length: 5\r\nContent-Length: 6\r\n\r\nhello!", ok+"Content-Length: -1\r\n\r\n",
                ok+"Content-Length: +5\r\n\r\nhello", ok+"Content-Length: 5, 5\r\n\r\nhello", ok+"Content-Length: 99999999999999999999\r\n\r\n",
                ok+"Content-Length: 5\r\nTransfer-Encoding: chunked\r\n\r\n0\r\n\r\n", ok+"Transfer-Encoding: gzip, chunked\r\n\r\n0\r\n\r\n",
                ok+"Transfer-Encoding: chunked\r\nTransfer-Encoding: chunked\r\n\r\n0\r\n\r\n", "HTTP/1.0 200 OK\r\nTransfer-Encoding: chunked\r\n\r\n0\r\n\r\n",
                ok+"Transfer-Encoding: chunked\r\n\r\n5\r\nhel", ok+"Transfer-Encoding: chunked\r\n\r\n5\r\nhello\r\n", ok+"Transfer-Encoding: chunked\r\n\r\n2\r\nhello\r\n0\r\n\r\n",
                ok+"Transfer-Encoding: chunked\r\n\r\n-2\r\nhe\r\n0\r\n\r\n", ok+"Transfer-Encoding: chunked\r\n\r\nFFFFFFFFFFFFFFFFF\r\n",
                ok+"A : b\r\n\r\n", ok+"A: b\r\n folded\r\n\r\n", ok+"no colon\r\n\r\n", ok+"A: b\rc\r\n\r\n", ok+"A: "+"a".repeat(16384)+"\r\n\r\n",
                ok+"A: b\r\n".repeat(101)+"\r\n", "HTTP/1.1 206 x\r\nContent-Length: 2\r\nContent-Range: bytes 0-1/9\r\n\r\nab",
                "HTTP/1.1 206 x\r\nContent-Length: 2\r\n\r\nab")) rejected(()->body(bad,false,null));
        assert body(ok+"A: b\r\n".repeat(100)+"\r\nhello",false,null).length==5;
    }
    /** Accepts connections until closed. A null answer means silence. */
    static final class TlsServer implements AutoCloseable {
        final ServerSocket server;
        final List<String> requests=new CopyOnWriteArrayList<>();
        final List<Socket> open=new CopyOnWriteArrayList<>();
        volatile byte[] answer;
        volatile boolean handshake=true;
        final CountDownLatch stalled=new CountDownLatch(1);
        TlsServer(Path keys) throws Exception {
            var store=java.security.KeyStore.getInstance(keys.toFile(),"changeit".toCharArray());
            var manager=KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
            manager.init(store,"changeit".toCharArray());
            var context=SSLContext.getInstance("TLS");
            context.init(manager.getKeyManagers(),null,null);
            server=new ServerSocket(0,50,InetAddress.getByName("127.0.0.1"));
            var accept=new Thread(()->{
                while (!server.isClosed()) {
                    try {
                        var raw=server.accept();
                        open.add(raw);
                        if (!handshake) { stalled.countDown(); continue; }
                        var tls=(SSLSocket)context.getSocketFactory().createSocket(raw,null,true);
                        tls.setUseClientMode(false);
                        tls.startHandshake();
                        var names=((ExtendedSSLSession)tls.getSession()).getRequestedServerNames();
                        var request=new StringBuilder(names.isEmpty()?"":((SNIHostName)names.get(0)).getAsciiName()+"\n");
                        var reader=new BufferedReader(new InputStreamReader(tls.getInputStream()));
                        for (String line;!(line=reader.readLine()).isEmpty();) request.append(line).append('\n');
                        requests.add(request.toString());
                        tls.getOutputStream().write(answer);
                        tls.getOutputStream().flush();
                        if (new String(answer,StandardCharsets.ISO_8859_1).contains("X-Stall")) stalled.countDown();
                        else tls.close();
                    } catch (IOException | NullPointerException closed) { /* next connection */ }
                }
            });
            accept.setDaemon(true);
            accept.start();
        }
        URI uri(String host,String path) { return URI.create("https://"+host+":"+server.getLocalPort()+path); }
        public void close() throws IOException { server.close(); for (var s:open) s.close(); }
    }
    static void tls(Path keys) throws Exception {
        var loop=InetAddress.getByName("127.0.0.1");
        var dead=InetAddress.getByAddress(new byte[]{127,0,0,9});
        byte[] ok="HTTP/1.1 200 OK\r\nTransfer-Encoding: chunked\r\n\r\n5\r\nhello\r\n0\r\n\r\n".getBytes();
        try (var server=new TlsServer(keys)) {
            server.answer=ok;
            System.setProperty("https.proxyHost","127.0.0.1");
            System.setProperty("https.proxyPort","1");
            System.setProperty("socksProxyHost","127.0.0.1");
            System.setProperty("socksProxyPort","1");
            try (var t=ticket(15000); var r=SafeHttp.connect(server.uri("media.test","/a%20b?x=%2F1"),new InetAddress[]{dead,loop},false,true,t)) {
                assert new String(r.body().readAllBytes()).equals("hello") && r.status()==200;
            } finally { for (String key:List.of("https.proxyHost","https.proxyPort","socksProxyHost","socksProxyPort")) System.clearProperty(key); }
            String seen=server.requests.get(0);
            assert seen.startsWith("media.test\nGET /a%20b?x=%2F1 HTTP/1.1\nHost: media.test:"+server.server.getLocalPort()+"\n"):seen;
            for (String line:List.of("User-Agent: Mozilla/5.0","Connection: close","Accept-Encoding: identity","Range: bytes=0-4095")) assert seen.contains(line+"\n"):seen;
            assert !seen.contains("Referer") && !seen.contains("Cookie");
            try (var t=ticket(10000); var r=SafeHttp.connect(server.uri("a.bilivideo.com",""),new InetAddress[]{loop},true,false,t)) { assert r.status()==200; }
            seen=server.requests.get(1);
            assert seen.contains("GET / HTTP/1.1") && seen.contains("Range: bytes=0-\n") && seen.contains("Referer: https://www.bilibili.com/"):seen;
            // The certificate must match the requested name, not the address.
            try (var t=ticket(10000)) {
                assert rejected(()->SafeHttp.connect(server.uri("other.test","/"),new InetAddress[]{loop},false,false,t)).contains("SSL");
            }
            server.answer="HTTP/1.1 200 OK\r\nX-Stall: 1\r\nContent-Length: 9\r\n\r\nabc".getBytes();
            stall(server,loop,true);
            server.handshake=false;
            stall(server,loop,true);
            stall(server,loop,false);
        }
        // Blocked connect. A network without this route may refuse at once, which is fine too.
        stop(URI.create("https://media.test/"),InetAddress.getByAddress(new byte[]{(byte)192,0,2,1}),ticket(20000),true,null);
    }
    static void stall(TlsServer server,InetAddress ip,boolean cancel) throws Exception {
        stop(server.uri("media.test","/"),ip,ticket(cancel?20000:700),cancel,server.stalled);
    }
    static void stop(URI uri,InetAddress ip,ImportQueue.Ticket t,boolean cancel,CountDownLatch ready) throws Exception {
        try (t) {
            var running=CompletableFuture.supplyAsync(()->{
                try {
                    try (var r=SafeHttp.connect(uri,new InetAddress[]{ip},false,false,t)) { r.body().readAllBytes(); }
                    throw new AssertionError("accepted");
                } catch (IOException expected) { return System.nanoTime(); }
            });
            if (cancel) {
                if (ready!=null) assert ready.await(5,TimeUnit.SECONDS);
                Thread.sleep(150);
            }
            long start=System.nanoTime();
            if (cancel) t.cancel();
            assert running.get(5,TimeUnit.SECONDS)-start<TimeUnit.MILLISECONDS.toNanos(cancel?1000:1500);
        }
    }

    // ---- B-H1, B-L9: song library ----

    static AudioStore open(Path dir) throws Exception {
        var store=new AudioStore(dir);
        store.quotaLeft(UUID.randomUUID(),1);
        store.snapshot();
        return store;
    }
    static AudioStore.Entry add(AudioStore store,String sample) throws Exception {
        return store.add(Path.of("src/smoke/resources",sample).toAbsolutePath(),sample,AudioFiles.MAX).get(10,TimeUnit.SECONDS);
    }
    static void library(Path root) throws Exception {
        Path dir=root.resolve("world/audio"), index=dir.resolve("index.json"), backup=dir.resolve("index.json.bak"), quarantine=dir.resolve("quarantine");
        var store=open(dir);
        assert Files.notExists(dir.resolve("keep-unindexed")):"a new world is trusted";
        var one=add(store,"native.wav");
        var two=add(store,"high.flac");
        store.stop();
        // Unindexed audio is still set aside while the index is sound.
        Path orphan=dir.resolve("ab".repeat(32)+".mp3");
        Files.writeString(orphan,"orphan");
        open(dir).stop();
        assert Files.notExists(orphan) && Files.exists(quarantine.resolve(orphan.getFileName())) && Files.exists(backup);

        Files.delete(index);
        Files.writeString(orphan,"newer than the backup");
        store=open(dir);
        assert store.snapshot().size()==2 && Files.exists(index):"recovered index is saved at once";
        assert Files.exists(store.file(one)) && Files.exists(store.file(two)) && Files.exists(orphan);
        store.stop();
        open(dir).stop();
        assert Files.exists(orphan):"a later start must not set it aside either";

        // Songs the old bug set aside return, but only with the right content.
        Files.move(dir.resolve(one.name()),quarantine.resolve(one.name()));
        Files.move(dir.resolve(two.name()),quarantine.resolve(two.name()));
        byte[] damaged=Files.readAllBytes(quarantine.resolve(two.name()));
        damaged[damaged.length-1]^=1;
        Files.write(quarantine.resolve(two.name()),damaged);
        store=open(dir);
        assert Files.exists(store.file(one)) && Files.notExists(store.file(two)) && Files.exists(quarantine.resolve(two.name()));
        store.stop();

        // Nothing usable is left: keep every file, also after new songs created a fresh index.
        Files.delete(dir.resolve("keep-unindexed"));
        Files.delete(index);
        Files.writeString(backup,"broken");
        store=open(dir);
        assert store.snapshot().isEmpty() && Files.exists(dir.resolve(one.name()));
        add(store,"opus.ogg");
        store.stop();
        store=open(dir);
        assert store.snapshot().size()==1 && Files.exists(dir.resolve(one.name())) && Files.exists(orphan);
        store.stop();

        // A leftover that cannot be deleted must not disable the library.
        Path tmp=Files.createDirectories(root.resolve("world/tmp")), locked=tmp.resolve("online-"+UUID.randomUUID()+".audio");
        Path free=tmp.resolve("transfer-1.part");
        Files.writeString(free,"x");
        try (var hold=new FileOutputStream(locked.toFile())) {
            store=open(dir);
            assert store.snapshot().size()==1 && Files.notExists(free);
            store.stop();
        }
    }

    // ---- B-M1, B-M3: tool downloads ----

    static final String DENO="deno-x86_64-pc-windows-msvc.zip";
    // Published with v2.9.10, byte for byte.
    static final String WINDOWS="\r\nAlgorithm : SHA256\r\nHash      : A450F28DE01BCAD49005EB4A1963883E871C19A0A1F642292882E5D079F3482D\r\n"
            +"Path      : C:\\a\\deno\\deno\\target\\release\\deno-x86_64-pc-windows-msvc.zip\r\n\r\n";
    static void checksum() throws Exception {
        String sha="a450f28de01bcad49005eb4a1963883e871c19a0a1f642292882e5d079f3482d";
        assert JsRuntime.checksum(WINDOWS,DENO).equals(sha);
        assert JsRuntime.checksum(WINDOWS.replace("release\\","release\\\r\n            "),DENO).equals(sha):"wrapped by a narrow console";
        for (String text:List.of(sha,sha+"\n",sha+"  "+DENO+"\n",sha+" *"+DENO)) assert JsRuntime.checksum(text,DENO).equals(sha);
        for (String bad:List.of("",WINDOWS.replace("x86_64","aarch64"),WINDOWS+WINDOWS,WINDOWS.replace("3482D","3482"),WINDOWS.replace("3482D","3482DA"),
                sha+"  other.zip",sha+"\n"+sha,"<html>"+sha+"</html>",sha+"  x "+DENO))
            assert rejected(()->JsRuntime.checksum(bad,DENO)).contains("Invalid Deno checksum"):bad;
    }
    static final Map<String,byte[]> FILES=new ConcurrentHashMap<>();
    static final List<Integer> READ_TIMEOUTS=new CopyOnWriteArrayList<>();
    static volatile CountDownLatch blocked;
    static final class Fake extends HttpURLConnection {
        private final String name;
        private final boolean latest;
        Fake(URL url) {
            super(url);
            name=url.getPath().substring(url.getPath().lastIndexOf('/')+1);
            latest=url.getPath().contains("/latest/");
        }
        @Override public void setReadTimeout(int ms) { READ_TIMEOUTS.add(ms); }
        @Override public int getResponseCode() { return latest?302:FILES.containsKey(name)?200:404; }
        @Override public String getHeaderField(String key) {
            return latest && key.equals("Location")?"https://github.com/denoland/deno/releases/download/v2.9.10/"+name:null;
        }
        @Override public long getContentLengthLong() { return FILES.get(name).length; }
        @Override public InputStream getInputStream() {
            var latch=blocked;
            if (latch==null) return new ByteArrayInputStream(FILES.get(name));
            return new InputStream() {
                public int read() throws IOException {
                    latch.countDown();
                    try { Thread.sleep(3000); } catch (InterruptedException ignored) {}
                    throw new SocketException("closed");
                }
            };
        }
        // Like the JDK, which waits for a blocked read before it closes the connection.
        @Override public void disconnect() {
            if (blocked!=null && !latest) try { Thread.sleep(3000); } catch (InterruptedException ignored) {}
        }
        @Override public boolean usingProxy() { return false; }
        @Override public void connect() {}
    }
    static Object field(Object owner,String name) throws Exception {
        var field=owner.getClass().getDeclaredField(name);
        field.setAccessible(true);
        return field.get(owner);
    }
    static void downloads(Path root) throws Exception {
        URL.setURLStreamHandlerFactory(protocol->!protocol.equals("https")?null:new URLStreamHandler() {
            @Override protected URLConnection openConnection(URL url) { return new Fake(url); }
        });
        Path bin=Files.createDirectories(root.resolve("bin"));
        String exe=File.separatorChar=='\\'?"deno.exe":"deno";
        var zip=new ByteArrayOutputStream();
        try (var out=new ZipOutputStream(zip)) { out.putNextEntry(new ZipEntry(exe)); out.write("deno".getBytes()); }
        Path file=root.resolve("deno.zip");
        Files.write(file,zip.toByteArray());
        String sha=AudioFiles.copyAndHash(file,OutputStream.nullOutputStream(),AudioFiles.MAX).toUpperCase(Locale.ROOT);
        String sums=WINDOWS.replace("A450F28DE01BCAD49005EB4A1963883E871C19A0A1F642292882E5D079F3482D",sha);
        FILES.put(DENO,zip.toByteArray());
        try (var binary=new YtBinary(bin,"",false,0)) {
            long now=System.currentTimeMillis(), day=TimeUnit.HOURS.toMillis(24);
            var js=new JsRuntime(bin,"auto",true,24,binary);
            js.check("Windows 11","amd64",now);
            assert (long)field(js,"next")<now+600000:"network errors are retried soon";
            var broken=new JsRuntime(bin,"auto",true,24,binary);
            FILES.put(DENO+".sha256sum",WINDOWS.getBytes()); // well-formed, but not the hash of this file
            broken.check("Windows 11","amd64",now);
            assert broken.part.detail().isEmpty() || broken.part.detail().equals("Deno SHA-256 mismatch"):broken.part;
            assert (long)field(broken,"next")==now+day && Files.notExists(bin.resolve(exe));
            FILES.put(DENO+".sha256sum",sums.getBytes());
            READ_TIMEOUTS.clear();
            broken.check("Windows 11","amd64",now+day);
            assert Files.readString(bin.resolve(exe)).equals("deno") && broken.name().equals("deno"):broken.part;
            assert (long)field(broken,"next")==now+2*day;
            assert YtBinary.TRANSFER==TimeUnit.MINUTES.toNanos(20) && READ_TIMEOUTS.stream().allMatch(ms->ms==30000):READ_TIMEOUTS;

            var latch=blocked=new CountDownLatch(1);
            var running=CompletableFuture.supplyAsync(()->{
                try { return binary.fetch("https://github.com/denoland/deno/releases/",DENO,OutputStream.nullOutputStream(),1<<20); }
                catch (IOException expected) { return ""; }
            });
            assert latch.await(3,TimeUnit.SECONDS);
            long start=System.nanoTime();
            binary.close();
            assert System.nanoTime()-start<TimeUnit.MILLISECONDS.toNanos(500):"close waited for a stalled download";
            assert running.get(8,TimeUnit.SECONDS).isEmpty();
        } finally { blocked=null; }
    }

    // ---- B-M2: temporary folders ----

    /** Stands in for yt-dlp: unpacks into TEMP, starts a child and hangs. */
    public static final class Hanging {
        public static void main(String[] args) throws Exception {
            Path temp=Path.of(System.getenv("TEMP")), unpacked=Files.createDirectories(temp.resolve("_MEI"+args[0]));
            try (var keep=new FileOutputStream(unpacked.resolve("python.dll").toFile())) {
                keep.write(1);
                if (args[0].equals("1")) {
                    var command=new ArrayList<>(List.of(ProcessHandle.current().info().command().orElseThrow(),"-Xmx32m","-cp",System.getProperty("java.class.path"),Hanging.class.getName(),"2"));
                    new ProcessBuilder(command).redirectOutput(ProcessBuilder.Redirect.DISCARD).redirectError(ProcessBuilder.Redirect.DISCARD).start();
                }
                Thread.sleep(30000);
            }
        }
    }
    static List<Path> list(Path dir) throws IOException {
        try (var files=Files.list(dir)) { return files.sorted().toList(); }
    }
    static void until(Callable<Boolean> done,String message) throws Exception {
        for (long end=System.nanoTime()+TimeUnit.SECONDS.toNanos(10);!done.call();Thread.sleep(50)) if (System.nanoTime()>end) throw new AssertionError(message);
    }
    static void folders(Path root) throws Exception {
        Path tmp=Files.createDirectories(root.resolve("run/tmp")), outside=Files.createDirectories(root.resolve("outside"));
        Path precious=outside.resolve("precious.txt");
        Files.writeString(precious,"keep");
        for (String old:List.of("_MEI0000a3b42/lib/base_library.zip","_MEI1234/a","run-"+UUID.randomUUID()+"/b","r-0123abcd/b","notes/c","_MEI-mine/d")) {
            Files.createDirectories(tmp.resolve(old).getParent());
            Files.writeString(tmp.resolve(old),"x");
        }
        Path link=tmp.resolve("_MEI1234/link");
        boolean linked;
        if (File.separatorChar=='\\') linked=new ProcessBuilder("cmd","/c","mklink","/J",link.toString(),outside.toString())
                .redirectOutput(ProcessBuilder.Redirect.DISCARD).start().waitFor()==0;
        else { Files.createSymbolicLink(link,outside); linked=true; }
        assert linked && Files.exists(link.resolve("precious.txt"));
        String java=Path.of(System.getProperty("java.home"),"bin",File.separatorChar=='\\'?"java.exe":"java").toString();
        var store=open(root.resolve("run/audio"));
        try (var binary=new YtBinary(root.resolve("run/bin"),java,false,0);
             var downloader=new OnlineDownloader(binary,tmp,store) {
                 @Override ProcessBuilder process(List<String> args) {
                     return new ProcessBuilder(java,"-Xmx32m","-cp",System.getProperty("java.class.path"),Hanging.class.getName(),"1");
                 }
             }) {
            until(()->Set.copyOf(list(tmp)).equals(Set.of(tmp.resolve("_MEI-mine"),tmp.resolve("notes"))),"old folders remain");
            assert Files.exists(precious):"links are never followed";
            var progress=new OnlineDownloader.Progress() {
                public void stage(String key) {}
                public void percent(int n) {}
            };
            var options=new OnlineDownloader.Options(1,30,AudioFiles.MAX,"",List.of());
            try (var t=ticket(20000)) {
                var running=CompletableFuture.runAsync(()->{
                    try { downloader.extract(OnlineLink.parse(Fallbacks.YT),options,progress,t,new ImportLog(),100,null,""); throw new AssertionError(); }
                    catch (IOException expected) { /* cancelled */ }
                    catch (Exception ex) { throw new CompletionException(ex); }
                });
                until(()->{
                    for (Path p:list(tmp)) if (Files.exists(p.resolve("_MEI1/python.dll")) && Files.exists(p.resolve("_MEI2/python.dll"))) return true;
                    return running.isDone();
                },"process did not start");
                assert !running.isDone() && Files.notExists(tmp.resolve("_MEI1")):"TEMP is private";
                t.cancel();
                running.get(8,TimeUnit.SECONDS);
            }
            until(()->list(tmp).size()==2,"a killed run leaves its files");
            assert !binary.probeVersion(java).isEmpty() || list(root.resolve("run/bin")).isEmpty();
            until(()->list(root.resolve("run/bin")).isEmpty(),"version probe leaves files");
        }
        store.stop();
        if (File.separatorChar=='\\') {
            Path folder=Files.createDirectories(tmp.resolve("notes/locked"));
            Files.writeString(folder.resolve("free"),"x");
            try (var hold=new FileOutputStream(folder.resolve("held").toFile())) {
                assert RunFolder.delete(folder)!=null && Files.notExists(folder.resolve("free"));
            }
            assert RunFolder.delete(folder)==null && Files.notExists(folder);
        }
    }

    // ---- B-M4: private settings ----

    static CommentedFileConfig config(Path file) {
        var data=CommentedFileConfig.builder(file).sync().preserveInsertionOrder().autosave()
                .writingMode(com.electronwill.nightconfig.core.io.WritingMode.REPLACE).build();
        data.load();
        return data;
    }
    static void settings(Path root) throws Exception {
        Path world=Files.createDirectories(root.resolve("serverconfig")), server=world.resolve("etched_plus-server.toml"), common=root.resolve("etched_plus-common.toml");
        String old="[ytdlp]\ncookiesFile = \"/srv/secret/cookies.txt\"\nextraArgs = [\"--proxy\", \"http://user:hunter2@proxy\"]\nautoUpdateHours = 7\n";
        for (int round=0;round<3;round++) {
            Files.writeString(server,old);
            if (round==0) Files.writeString(common,"[pressing]\nallowDiscSmelting = false\n");
            if (round==2) Files.writeString(common,"[ytdlp]\ncookiesFile = \"/new\"\nextraArgs = []\n");
            try (var a=config(server); var b=config(common)) {
                Config.SERVER.acceptConfig(a);
                Config.COMMON.acceptConfig(b);
                Config.migrate(a);
                // Exactly what ConfigSync reads and sends at login.
                String sent=Files.readString(a.getNioPath());
                assert !sent.contains("secret") && !sent.contains("hunter2") && !sent.contains("--proxy"):sent;
                assert sent.contains("autoUpdateHours = 7") && Config.HOURS.get()==7;
                assert Config.COOKIES.get().equals(round==2?"/new":"/srv/secret/cookies.txt");
                assert Config.EXTRA.get().equals(List.of("--proxy","http://user:hunter2@proxy"));
                String saved=Files.readString(common);
                assert saved.contains("hunter2") && saved.contains(round==2?"/new":"/srv/secret/cookies.txt"):saved;
                assert round==2 || !Config.bool(Config.DISC_SMELTING);
                int backups=list(world).size()-1;
                assert backups==round+1:backups;
                String kept=Files.readString(world.resolve("etched_plus-server.toml.bak")); // Forge has added missing keys by then
                assert kept.contains("/srv/secret/cookies.txt") && kept.contains("hunter2");
                Config.migrate(a); // nothing left to move
                assert list(world).size()-1==backups;
            }
        }
    }

    public static void main(String[] args) throws Exception {
        Path root=Files.createTempDirectory(Path.of("build").toAbsolutePath(),"phase24a 測試 ");
        try {
            Path keys=root.resolve("keys.p12");
            var keytool=new ProcessBuilder(Path.of(System.getProperty("java.home"),"bin","keytool").toString(),"-genkeypair","-alias","test","-keyalg","EC",
                    "-dname","CN=test","-ext","SAN=dns:media.test,dns:a.bilivideo.com","-storetype","PKCS12","-storepass","changeit","-keystore",keys.toString())
                    .redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD).start();
            assert keytool.waitFor()==0;
            System.setProperty("javax.net.ssl.trustStore",keys.toString());
            System.setProperty("javax.net.ssl.trustStorePassword","changeit");
            long start=System.nanoTime();
            for (Task task:List.<Task>of(()->server(root,Path.of(args[0]),Path.of(args[1])),()->parser(),()->tls(keys),()->checksum(),()->library(root),
                    ()->folders(root),()->settings(root),()->downloads(root))) {
                task.run();
                System.out.println((System.nanoTime()-start)/1000000+" ms");
            }
        } finally { remove(root); }
        System.out.println("Phase 24A checks passed");
    }
}
