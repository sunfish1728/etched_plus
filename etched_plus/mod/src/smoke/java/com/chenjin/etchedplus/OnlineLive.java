package com.chenjin.etchedplus;

import com.chenjin.etchedplus.audio.PcmDecoder;
import java.io.*;
import java.nio.*;
import java.nio.file.*;
import java.util.*;

public final class OnlineLive {
    // Optional diagnostic for hosts where the verified standalone packager cannot unpack.
    private static OnlineDownloader create(YtBinary binary, Path root, AudioStore store, String[] args) throws Exception {
        Path tmp = root.resolve("tmp");
        if (args.length==0) return new OnlineDownloader(binary,tmp,store);
        Path python = Path.of(args[0]).toAbsolutePath();
        var buf = new ByteArrayOutputStream();
        String tag = binary.fetch("SHA2-256SUMS",buf,1<<20);
        String hash = buf.toString().lines().filter(l -> l.endsWith(" yt-dlp") || l.endsWith("*yt-dlp"))
                .findFirst().orElseThrow().substring(0,64);
        Path zip = root.resolve("yt-dlp");
        try (var output = Files.newOutputStream(zip)) {
            if (!tag.equals(binary.fetch("yt-dlp",output,1<<25))) throw new IOException("Release changed");
        }
        YtBinary.verify(zip,hash);
        System.out.println("Smoke only: official Python archive "+tag);
        return new OnlineDownloader(binary,tmp,store) {
            @Override ProcessBuilder process(List<String> cmd) {
                cmd.remove(0);
                cmd.addAll(0,List.of(python.toString(),"-B",zip.toString()));
                return new ProcessBuilder(cmd);
            }
        };
    }

    public static void main(String[] args) throws Exception {
        var data = com.electronwill.nightconfig.core.CommentedConfig.inMemory();
        Config.SERVER.correct(data);
        Config.SERVER.acceptConfig(data);
        data = com.electronwill.nightconfig.core.CommentedConfig.inMemory();
        Config.COMMON.correct(data);
        Config.COMMON.acceptConfig(data);
        Path root = Files.createTempDirectory(Path.of("build").toAbsolutePath(),"live-");
        AudioStore store = new AudioStore(root.resolve("audio"));
        var binary = new YtBinary(Path.of(".gradle/online-bin"),"",true,24);
        var options = new OnlineDownloader.Options(10,180,100L<<20,"",List.of());
        binary.start("auto",false);
        int failures = 0;
        try (binary; var downloader = create(binary,root,store,args)) {
            for (String url : List.of("https://www.youtube.com/watch?v=jNQXAC9IVRw","https://www.youtube.com/watch?v=kJQP7kiw5Fk",
                    "https://www.bilibili.com/video/BV1ZE411S7NX?p=5")) {
                System.out.println(url);
                long began = System.nanoTime();
                try {
                    var e = downloader.download(OnlineLink.parse(url),options,new OnlineDownloader.Progress() {
                        public void stage(String key) { System.out.println(key); }
                        public void percent(int n) { System.out.println(n+"%"); }
                    });
                    assert e.sources().containsKey(OnlineLink.parse(url).id());
                    System.out.println(e.sources());
                    assert downloader.download(OnlineLink.parse(url),options,null).hash().equals(e.hash());
                    try (var file = Files.newInputStream(store.file(e))) {
                        var d = PcmDecoder.select(file,new BufferedInputStream(file));
                        ByteBuffer b = ByteBuffer.allocate(32768).order(ByteOrder.nativeOrder());
                        long bytes = 0;
                        while (d.read(b.clear())>0) bytes += b.position();
                        assert bytes>0;
                        System.out.println(e.name()+" PCM bytes="+bytes);
                    }
                } catch (Exception ex) { failures++; ex.printStackTrace(); }
                System.out.println("seconds="+(System.nanoTime()-began)/1_000_000_000);
                System.out.println(binary.status());
            }
            if (failures>0) throw new AssertionError("Failed live imports: "+failures);
        } finally {
            try (var paths = Files.walk(root)) {
                for (var f : paths.sorted(Comparator.reverseOrder()).toList()) Files.delete(f);
            }
        }
    }
}
