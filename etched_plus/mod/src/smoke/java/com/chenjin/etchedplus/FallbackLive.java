package com.chenjin.etchedplus;

import com.chenjin.etchedplus.audio.PcmDecoder;
import java.io.*;
import java.nio.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.TimeUnit;

public final class FallbackLive {
    public static void main(String[] args) throws Exception {
        var fallbacks=new Fallbacks(new SafeHttp());
        int failures=0;
        for (String url:List.of(Fallbacks.BILI,Fallbacks.YT)) {
            var link=OnlineLink.parse(url);
            Path file=Files.createTempFile(Path.of("build"),"fallback-",".m4a");
            try (var t=new ImportQueue(1,0).acquire(UUID.randomUUID(),System.nanoTime()+TimeUnit.SECONDS.toNanos(120),()->true)) {
                fallbacks.fetch(link,20,t,file,AudioFiles.MAX,n->{},List.of("https://yt.chocolatemoo53.com"),true);
                try (var input=Files.newInputStream(file)) {
                    var decoder=PcmDecoder.select(input,new BufferedInputStream(input));
                    var pcm=ByteBuffer.allocate(32768).order(ByteOrder.nativeOrder());
                    if (decoder==null || decoder.read(pcm)<=0 || pcm.position()==0) throw new IOException();
                    System.out.println(link.id()+" PCM bytes="+pcm.position());
                }
            } catch (Exception ex) {
                failures++;
                System.err.println(link.id()+" failed "+(ex instanceof SafeHttp.Problem?ex.getMessage():ex.getClass().getSimpleName()));
            } finally { Files.deleteIfExists(file); }
        }
        if (failures>0) throw new AssertionError("Failed live checks: "+failures);
    }
}
