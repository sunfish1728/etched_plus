package com.chenjin.etchedplus;

import com.chenjin.etchedplus.audio.*;
import com.sun.management.ThreadMXBean;
import java.io.*;
import java.lang.management.ManagementFactory;
import java.nio.*;
import java.nio.file.*;
import java.util.*;
import static com.chenjin.etchedplus.audio.AudioFormatSniffer.Format.*;

public final class PhaseTwoCheck {
    static final Path DIR=Path.of("src/smoke/resources");

    public static void main(String[] args) throws Exception {
        check("tail.m4a",M4A_AAC_LC,44100,1);
        check("fast.m4a",M4A_AAC_LC,48000,2);
        check("dash.mp4",M4A_AAC_LC,44100,2);
        check("opus.ogg",OPUS_OGG,48000,1);
        check("opus.webm",OPUS_WEBM,48000,2);
        check("lossless.flac",FLAC,44100,1);
        check("high.flac",FLAC,48000,2);
        check("surround.ogg",OPUS_OGG,48000,6);
        check("surround.m4a",M4A_AAC_LC,48000,6);
        check("surround.flac",FLAC,48000,6);
        check("mono.aifc",AIFF,48000,1);
        check("pcm.aiff",AIFF,44100,2);
        check("native.wav",WAV,44100,1);
        check("native.mp3",MP3,44100,1);
        check("vorbis.ogg",OGG_VORBIS,44100,1);
        co64();
        Path folder=Files.createTempDirectory(Path.of("build/checks"),"imports-").toAbsolutePath();
        AudioStore store=new AudioStore(folder);
        for (String name:List.of("tail.m4a","dash.mp4","opus.ogg","opus.webm","high.flac","mono.aifc",
                "native.mp3","native.wav","vorbis.ogg")) {
            Path source=DIR.resolve(name).toAbsolutePath();
            var entry=store.add(source,"",AudioFiles.MAX).join();
            assert entry.ext().equals(AudioFormatSniffer.sniff(source).format().extension);
            assert AudioFiles.NAME.matcher(entry.name()).matches();
            assert Files.mismatch(store.file(entry),source)==-1;
        }
        byte[] garbage=new byte[256];
        new Random(42).nextBytes(garbage);
        assert AudioFormatSniffer.sniff(new ByteArrayInputStream(garbage)).format()==UNSUPPORTED;
        try {
            store.add(Files.write(folder.resolve("invalid.mp3"),garbage),"",AudioFiles.MAX).join();
            throw new AssertionError("Accepted fake MP3");
        } catch (java.util.concurrent.CompletionException e) {
            assert e.getCause() instanceof IOException;
        }
        byte[] he=Files.readAllBytes(DIR.resolve("fast.m4a"));
        int esds=new String(he,java.nio.charset.StandardCharsets.ISO_8859_1).indexOf("esds");
        int asc=esds+4;
        while (!(he[asc]==0x11 && he[asc+1]==(byte)0x90)) asc++;
        he[asc]=(byte)(5<<3|1);
        var result=AudioFormatSniffer.sniff(new ByteArrayInputStream(he));
        assert result.format()==M4A_HE_AAC && !result.supported() : result;
        benchmark();
    }

    // Expand the single stco entry in a tail-moov fixture without shifting mdat.
    static void co64() throws Exception {
        byte[] data=Files.readAllBytes(DIR.resolve("tail.m4a"));
        String text=new String(data,java.nio.charset.StandardCharsets.ISO_8859_1);
        ByteBuffer b=ByteBuffer.wrap(data);
        for (String name:List.of("moov","trak","mdia","minf","stbl","stco")) {
            int p=text.indexOf(name)-4;
            b.putInt(p,b.getInt(p)+4);
        }
        int tag=text.indexOf("stco");
        assert b.getInt(tag+8)==1;
        b.putInt(tag,0x636f3634);
        Path path=Files.createDirectories(Path.of("build/checks")).resolve("co64.m4a");
        try (var out=Files.newOutputStream(path)) {
            out.write(data,0,tag+12);
            out.write(new byte[4]);
            out.write(data,tag+12,data.length-tag-12);
        }
        System.out.println("co64");
        decode(path,3,44100,1,false);
    }

    static void check(String name,AudioFormatSniffer.Format format,int rate,int channels) throws Exception {
        Path path=DIR.resolve(name);
        var info=AudioFormatSniffer.sniff(path);
        System.out.println(name+" "+info);
        assert info.format()==format && info.rate()==rate && info.channels()==channels;
        try (var file=Files.newInputStream(path)) {
            assert AudioFormatSniffer.sniff(new ByteArrayInputStream(file.readNBytes(16))).format()==UNSUPPORTED;
        }
        try (var raw=Files.newInputStream(path); var buffered=new BufferedInputStream(raw)) {
            var selected=PcmDecoder.select(raw,buffered);
            if (!format.builtin()) {
                assert selected==null && buffered.read()==(Files.readAllBytes(path)[0]&255);
                return;
            }
            assert selected!=null;
        }
        decode(path,3,rate,Math.min(2,channels),false);
    }

    static void decode(Path path,int seconds,int rate,int channels,boolean measure) throws Exception {
        var runtime=Runtime.getRuntime();
        var bean=(ThreadMXBean)ManagementFactory.getThreadMXBean();
        long id=Thread.currentThread().getId();
        if (measure) System.gc();
        long baseline=runtime.totalMemory()-runtime.freeMemory(), peak=baseline;
        long allocated=bean.getThreadAllocatedBytes(id), start=System.nanoTime();
        long frames=0,energy=0,rightEnergy=0,crossings=0;
        int last=0;
        try (var file=Files.newInputStream(path)) {
            var d=PcmDecoder.select(file,new BufferedInputStream(file));
            var f=d.audioFormat();
            assert f.getChannels()==channels && f.getSampleRate()==rate && f.getSampleSizeInBits()==16;
            ByteBuffer b=ByteBuffer.allocate(measure ? rate*channels : 4092).order(ByteOrder.nativeOrder());
            while (d.read(b)>0) {
                b.flip();
                frames+=b.remaining()/f.getFrameSize();
                while (b.hasRemaining()) {
                    short v=b.getShort();
                    if (channels==2) {
                        short right=b.getShort();
                        rightEnergy+=right*right;
                    }
                    energy+=v*v;
                    if (last<=0 && v>500) crossings++;
                    if (Math.abs((int)v)>500) last=v;
                }
                b.clear();
                peak=Math.max(peak,runtime.totalMemory()-runtime.freeMemory());
            }
            assert d.restart().read(b.clear())>0;
        }
        double speed=seconds*1e9/(System.nanoTime()-start);
        long allocation=bean.getThreadAllocatedBytes(id)-allocated;
        double rms=Math.sqrt((double)energy/frames), hz=crossings*(double)rate/frames;
        System.out.printf(Locale.ROOT,"%d frames, %.1f Hz, RMS %.1f, %.1fx, peak delta %d B, allocated %d B%n",
                frames,hz,rms,speed,peak-baseline,allocation);
        assert channels==1 || rightEnergy>frames*500L*500;
        assert Math.abs(frames-(long)seconds*rate)<2300 && rms>900 && rms<5000 && Math.abs(hz-440)<12;
    }

    static void benchmark() throws Exception {
        Path file=Files.createDirectories(Path.of("build/checks")).resolve("five-minutes.aiff");
        // Repeat only the PCM payload on disk and update FORM, COMM, SSND lengths.
        try (var out=new RandomAccessFile(file.toFile(),"rw")) {
            out.setLength(0);
            for (int i=0;i<100;i++) try (var in=Files.newInputStream(DIR.resolve("pcm.aiff"))) {
                if (i!=0) in.skipNBytes(54);
                byte[] b=new byte[16384];
                for (int n;(n=in.read(b))>0;) out.write(b,0,n);
            }
            out.seek(4); out.writeInt((int)out.length()-8);
            out.seek(22); out.writeInt(44100*300);
            out.seek(42); out.writeInt((int)out.length()-46);
        }
        System.out.println("300 s AIFF, disk bytes "+Files.size(file));
        try { decode(file,300,44100,2,true); }
        finally { Files.deleteIfExists(file); }

    }
}
