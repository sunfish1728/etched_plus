package com.chenjin.etchedplus;

import java.io.*;
import java.nio.file.*;
import java.util.*;

public final class PhaseFourCheck {
    static void reject(String json,String key) throws Exception {
        try { OnlineMedia.select(json,1); throw new AssertionError(json); }
        catch (OnlineMedia.Failure f) { assert f.key.equals(key); }
    }
    public static void main(String[] args) throws Exception {
        String id="jNQXAC9IVRw", url="https://www.youtube.com/watch?v="+id;
        var link=OnlineLink.parse(url);
        assert link.url().equals(url);
        for (String prefix : List.of("youtu.be/","youtube.com/watch?v=","music.youtube.com/watch?v=",
                "www.youtube.com/shorts/","m.youtube.com/live/"))
            assert link.equals(OnlineLink.parse("http://"+prefix+id));
        assert link.equals(OnlineLink.parse(url+"&list=PLtest&t=30"));
        assert OnlineLink.parse("https://youtube.com/playlist?list=PLtest").id().equals("playlist");
        assert OnlineLink.parse("https://m.bilibili.com/video/BV1ZE411S7NX/?p=5&x=2").id().equals("bili:BV1ZE411S7NX?p=5");
        assert OnlineLink.parse("https://bilibili.com/video/av123").id().equals("bili:av123?p=1");
        assert OnlineLink.parse("https://b23.tv/test?x=1").url().equals("https://b23.tv/test");
        for (String bad : List.of("javascript:"+url,"file:"+url,"-"+url,url+"0",url+"&v="+id,
                url.replace(".com",".com.evil.com"),url.replace("www.","evil.com@"),
                "https://bilibili.com/video/av1?p=0","https://b23.tv/a/b","https://youtube.com/watch?v=short",
                "https://b23.tv.evil.com/abc",url+"\n","https://youtu.be:8080/"+id))
            assert OnlineLink.parse(bad)==null : bad;
        Path samples=Path.of("src/smoke/resources");
        String yt=Files.readString(samples.resolve("youtube.json")), bili=Files.readString(samples.resolve("bilibili.json"));
        assert OnlineMedia.select(yt,1).format().equals("140");
        assert OnlineMedia.select(yt.replace("40.2","40.29"),1).format().equals("251");
        var item=OnlineMedia.select(bili,1);
        assert item.format().equals("30280") && item.artist().equals("Sample");
        reject(bili.replace("40.2","40.5"),"format");
        reject(bili.replace("40.2","40.29"),"format");
        reject(yt.replace(":19",":61"),"long");
        reject(yt.replaceFirst("\\{","{\"is_live\":true,"),"live");
        assert OnlineMedia.percent("[download]   1.9% of 1MiB")==1;
        assert OnlineMedia.percent("[download] 100%")==100;
        assert OnlineMedia.percent("[other] 70%")==-1;
        for (String error : List.of("Sign in to confirm","HTTP Error 403","HTTP 412"))
            assert OnlineMedia.error(error).equals("login");
        assert YtBinary.asset("Windows 11","aarch64","").equals("yt-dlp.exe");
        assert YtBinary.asset("Windows 11","aarch64","yt-dlp_arm64.exe").equals("yt-dlp_arm64.exe");
        assert YtBinary.asset("Linux","aarch64","").equals("yt-dlp_linux_aarch64");
        assert YtBinary.asset("Mac OS X","x86_64","").equals("yt-dlp_macos");
        var opt=new OnlineDownloader.Options(1,30,1000000,"my cookies",List.of("--retries","2"));
        for (String f : new String[]{null,"140"}) {
            var cmd=OnlineDownloader.args(Path.of("test exe"),link,opt,f,"a b.%(ext)s",1234);
            assert cmd.subList(cmd.size()-4,cmd.size()).equals(List.of("--retries","2","--",url));
            assert cmd.containsAll(List.of("--ignore-config","--no-playlist","--no-warnings","--newline",
                    "--socket-timeout","--cookies","--fixup","never"));
            assert f==null ? cmd.contains("-J") : cmd.containsAll(List.of("-f","140","--max-filesize","1234","--no-part"));
        }
        Path sample=samples.resolve("dash.mp4").toAbsolutePath();
        try { YtBinary.verify(sample,"0".repeat(64)); throw new AssertionError(); }
        catch (IOException ex) { assert ex.getMessage().contains("mismatch"); }
        Path dir=Files.createTempDirectory(Path.of("build"),"online-test");
        try {
            var store=new AudioStore(dir);
            String hash="";
            for (String key:List.of("one","two")) {
                var e=store.add(sample,key,1000000,new AudioStore.Source(key,url,key,"artist")).join();
                hash=e.hash();
                assert e.uploader()==null && store.used(null)==Files.size(sample);
            }
            store.request(hash).join();
            store=new AudioStore(dir);
            assert store.online("one").hash().equals(hash) && store.online("two").sources().size()==2;
            store.alias(hash,"one","b23:sample").join();
            assert store.online("b23:sample").hash().equals(hash);
            assert store.delete(hash).join() && store.online("one")==null;
        } finally {
            try (var files=Files.walk(dir)) {
                for (Path path:files.sorted(Comparator.reverseOrder()).toList()) Files.delete(path);
            }
        }
        System.out.println("Phase four offline checks passed");
    }
}
