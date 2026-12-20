package com.chenjin.etchedplus;

import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.zip.*;
import java.util.concurrent.*;

public final class PhaseSeventeenCheck {
    private static Path executable(Path dir,String name) throws IOException {
        Path path=Files.createFile(dir.resolve(name+(File.separatorChar=='\\'?".exe":"")));
        if (!path.toFile().setExecutable(true) && !Files.isExecutable(path)) throw new IOException("chmod");
        return path;
    }
    private static void zip(String entry,boolean valid) throws IOException {
        var data=new ByteArrayOutputStream();
        try (var zip=new ZipOutputStream(data)) {
            zip.putNextEntry(new ZipEntry(entry));
            zip.write(42);
        }
        var out=new ByteArrayOutputStream();
        try {
            JsRuntime.unpack(new ByteArrayInputStream(data.toByteArray()),"deno",out);
            assert valid && out.size()==1;
        } catch (IOException expected) { assert !valid && out.size()==0; }
    }
    public static void main(String[] args) throws Exception {
        Path dir=Files.createTempDirectory("runtime test ").toAbsolutePath();
        try {
            Path node=executable(dir,"node"), bun=executable(dir,"bun"), deno=executable(dir,"deno");
            String path=dir.toString();
            assert JsRuntime.select("none",deno,path)==null;
            assert JsRuntime.select(node.toString(),deno,path).equals("node:"+node);
            assert JsRuntime.select("auto",deno,"").equals("deno:"+deno);
            assert JsRuntime.select("auto",null,path).equals("deno:"+deno);
            assert JsRuntime.select("  ",deno,path).equals("deno:"+deno);
            Path relative=Path.of("").toAbsolutePath().relativize(node);
            assert JsRuntime.select(relative.toString(),deno,path)==null;
            if (File.separatorChar=='\\')
                assert JsRuntime.select("auto",null," ;\"\";\""+path+"\"").equals("deno:"+deno);
            String name=JsRuntime.asset(System.getProperty("os.name"),System.getProperty("os.arch"));
            String digest=AudioFiles.copyAndHash(deno,OutputStream.nullOutputStream(),1);
            Files.write(dir.resolve("deno.txt"),List.of("v2.0.0",name,"aa".repeat(32),digest,"1"));
            var stale=List.of("download","release","deno-bin","deno-zip","deno-state");
            for (String prefix:stale) Files.createFile(dir.resolve(prefix+"-123.tmp"));
            Path keep=Files.createFile(dir.resolve("deno-bin-user.tmp"));
            Path yt=executable(dir,"yt-dlp");
            Files.write(dir.resolve("release.txt"),List.of("1",yt.getFileName().toString(),digest,"1"));
            try (var binary=new YtBinary(dir,"",false,0);
                 var ticket=new ImportQueue(1,0).acquire(UUID.randomUUID(),
                         System.nanoTime()+TimeUnit.SECONDS.toNanos(15),()->true)) {
                for (String prefix:stale) assert Files.notExists(dir.resolve(prefix+"-123.tmp"));
                assert Files.exists(keep);
                assert binary.require(ticket).equals(yt);
                synchronized (binary) {
                    var read=new FutureTask<Path>(()->binary.require(ticket));
                    new Thread(read).start();
                    assert read.get(3,TimeUnit.SECONDS).equals(yt);
                }
                var unsupported=new JsRuntime(dir,"auto",true,0,binary);
                unsupported.check("FreeBSD","amd64",1);
                unsupported.check(System.getProperty("os.name"),System.getProperty("os.arch"),Long.MAX_VALUE-1);
                assert !("deno:"+deno).equals(unsupported.runtime());

                var cached=new JsRuntime(dir,"auto",false,0,binary);
                cached.run();
                assert cached.runtime().equals("deno:"+deno);
                Files.writeString(deno,"modified");
                assert cached.runtime(path).equals("node:"+node);
                assert cached.runtime("")==null;
                var changed=new JsRuntime(dir,"auto",false,0,binary);
                changed.run();
                assert !("deno:"+deno).equals(changed.runtime());
                Files.delete(deno);
                assert cached.runtime(path).equals("node:"+node);
            }
            String runtime=JsRuntime.select("auto",null,path);
            assert runtime.equals("node:"+node);
            Files.delete(node);
            assert JsRuntime.select("auto",null,path).equals("bun:"+bun);
            assert JsRuntime.select("auto",null,".")==null;
            var link=OnlineLink.parse("https://youtu.be/jNQXAC9IVRw");
            var opt=new OnlineDownloader.Options(20,30,100,"",List.of());
            var cmd=OnlineDownloader.args(bun,link,opt,"140","-",100,runtime);
            assert cmd.contains("--js-runtimes") && cmd.get(cmd.indexOf("--js-runtimes")+1).equals(runtime);
            assert !OnlineDownloader.args(bun,link,opt,null,null,100).contains("--js-runtimes");
            assert Collections.indexOfSubList(cmd,List.of("--retries","3","--fragment-retries","3","--extractor-retries","2"))>0;
        } finally {
            try (var paths=Files.newDirectoryStream(dir)) { for (Path p:paths) Files.delete(p); }
            Files.delete(dir);
        }
        for (String arch:List.of("amd64","arm64")) {
            String prefix=arch.equals("amd64")?"deno-x86_64-":"deno-aarch64-";
            assert JsRuntime.asset("Windows 11",arch).equals(prefix+"pc-windows-msvc.zip");
            assert JsRuntime.asset("Mac OS X",arch).equals(prefix+"apple-darwin.zip");
            assert JsRuntime.asset("Linux",arch).equals(prefix+"unknown-linux-gnu.zip");
        }
        try { JsRuntime.asset("Linux","i386"); throw new AssertionError(); } catch (IOException expected) {}
        String sha="af".repeat(32);
        assert JsRuntime.checksum(sha+"  deno.zip\n","deno.zip").equals(sha);
        assert JsRuntime.checksum(sha+" *deno.zip","deno.zip").equals(sha);
        for (String bad:List.of(sha+"  other.zip","123")) try {
            JsRuntime.checksum(bad,"deno.zip"); throw new AssertionError();
        } catch (IOException expected) {}
        zip("deno",true); zip("../deno",false); zip("..\\deno",false); zip("/deno",false);
        for (String line:List.of("Cookie: SID=private","Authorization: Bearer private","token=private","sig =private","Signature: private",
                "https://host/a?sig=private","/a?key=private")) assert !ImportLog.redact(line).contains("private");
        String diagnostic="ERROR: [youtube] abc: Signature extraction failed";
        assert ImportLog.redact(diagnostic).equals(diagnostic);
        var log=new ImportLog();
        assert !log.failed(null,"cancelled");
        var uri=java.net.URI.create("https://github.com/");
        for (String location:new String[]{null," "}) try {
            YtBinary.redirect(uri,location);
            throw new AssertionError();
        } catch (IOException expected) { assert expected.getMessage().equals("Missing redirect location"); }
        assert YtBinary.redirect(uri,"release").equals(uri.resolve("release"));
        var seen=new ArrayList<Integer>();
        String stream="old line\n".repeat(5000)+"[download]  1.2%\r[download] 45.0%\n[download] 43.0%\n"
                +"Cookie: private\nERROR: [youtube] abc https://host/a?key=private";
        String end=OnlineDownloader.read(new ByteArrayInputStream(stream.getBytes(java.nio.charset.StandardCharsets.UTF_8)),
                32768,seen::add,log);
        assert end.contains("ERROR: [youtube]") && seen.equals(List.of(1,45));
        assert !log.detail().contains("private") && !log.detail().contains("old line") && log.detail().contains("abc");
        assert log.extractor;
        var limit=new YtBinary.EarlyCheck();
        assert limit.allow(0) && !limit.allow(1799999) && limit.allow(1800000);
        System.out.println("Phase 17 offline checks passed");
    }
}
