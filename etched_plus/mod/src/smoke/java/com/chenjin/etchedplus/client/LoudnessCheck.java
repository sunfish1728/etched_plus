package com.chenjin.etchedplus.client;

import com.chenjin.etchedplus.audio.Loudness;
import net.minecraft.client.sounds.AudioStream;
import javax.sound.sampled.AudioFormat;
import java.io.*;
import java.nio.*;
import java.nio.file.*;
import java.lang.management.ManagementFactory;

public final class LoudnessCheck {
    public static void main(String[] args) throws Exception {
        if (args.length>0) {
            for (String file:args) {
                long t=System.nanoTime();
                var meter=LoudnessReader.analyze(Path.of(file),()->false);
                System.out.printf("%.0f s audio, %d ms, %s%n",meter.seconds(),(System.nanoTime()-t)/1000000,meter.finish());
            }
            return;
        }
        for (int rate:new int[]{44100,48000}) {
            near(tone(rate,2,20,-23).lufs(),-23);
            near(tone(rate,1,20,-23).lufs(),-26.01);
            near(tone(rate,2,100,-23,-45).lufs(),-23);
            assert tone(rate,2,10,-76).gainDb(-14,6)==0;
            assert tone(rate,2,10,-200).gainDb(-14,6)==0;
            assert tone(rate,2,3,-23).gainDb(-14,6)==0;
        }
        // In-world playback uses the first channel only: mono and centred stereo must end up equally loud.
        for (int channels:new int[]{1,2}) near(tone(48000,channels,20,-23).first(),-23);
        var uneven=new Loudness(new AudioFormat(48000,16,2,true,false));
        var pcm=ByteBuffer.allocate(48000*4).order(ByteOrder.LITTLE_ENDIAN);
        for (int i=0;i<48000;i++) {
            short s=(short)Math.round(3276.8*Math.sin(2*Math.PI*997*i/48000));
            pcm.putShort((short)(s/10)).putShort(s);
        }
        uneven.accept(pcm.flip());
        var one=uneven.finish();
        near(one.first(),-40);
        near(one.lufs(),-22.97);
        assert one.firstPeak()<.011 && one.peak()>.09;
        assert Math.abs(one.gainDb(-24,12,true)-12)<.01 && Math.abs(one.gainDb(-24,12,false)+1.03)<.3;
        var full=new Loudness.Result(-30,1);
        assert full.gainDb(-14,6)==-1;
        assert new Loudness.Result(-35,.1).gainDb(-14,6)==6;
        assert new Loudness.Result(-2,.99).gainDb(-24,6)==-15;
        for (boolean big:new boolean[]{true,false}) wrapper(big);
        Path dir=Files.createTempDirectory(Path.of("build"),"lufs");
        Path path=dir.resolve("a".repeat(64)+".wav");
        Files.copy(Path.of("src/smoke/resources/native.wav"),path);
        LoudnessCache.save(path,full);
        assert full.equals(LoudnessCache.load(path));
        Path side=LoudnessCache.sidecar(path);
        byte[] b=Files.readAllBytes(side);
        for (int i:new int[]{3,8,24,39}) {
            b[i]^=1;
            Files.write(side,b);
            assert LoudnessCache.load(path)==null;
            b[i]^=1;
        }
        Files.write(side,new byte[3]);
        assert LoudnessCache.load(path)==null;
        int[] checks={0};
        try {
            LoudnessReader.analyze(path,()->++checks[0]>3);
            throw new AssertionError();
        } catch (InterruptedIOException expected) {}
        var disk=new DiskCache(dir);
        var jobs=new LoudnessCache();
        var workerDisk=new DiskCache(dir);
        jobs.verified(path,workerDisk,Runnable::run);
        var first=jobs.lookup("a".repeat(64));
        jobs.verified(path,workerDisk,Runnable::run);
        assert first==jobs.lookup("a".repeat(64));
        var measured=first.get(5,java.util.concurrent.TimeUnit.SECONDS);
        assert Double.isFinite(measured.lufs()) && measured.equals(LoudnessCache.load(path));
        jobs.remove("a".repeat(64));
        var refused=new Loudness.Result(Double.NEGATIVE_INFINITY,0);
        LoudnessCache.save(path,refused);
        assert refused.equals(LoudnessCache.load(path)) && refused.gainDb(-14,6,true)==0;
        jobs.cancel();
        jobs.verified(path,workerDisk,Runnable::run);
        assert jobs.lookup("a".repeat(64))==null;
        disk.trim(0,null);
        assert !Files.exists(side);
        Files.delete(dir);
        long start=System.nanoTime();
        try (var samples=Files.list(Path.of("src/smoke/resources"))) {
            for (Path sample:samples.sorted().toList())
                if (Files.isRegularFile(sample) && !sample.toString().endsWith(".json")) bench(sample);
        }
        System.out.println("Codec checks seconds "+(System.nanoTime()-start)/1e9);
    }

    private static void bench(Path path) throws Exception {
        var bean=(com.sun.management.ThreadMXBean)ManagementFactory.getThreadMXBean();
        Loudness warm=LoudnessReader.analyze(path,()->false);
        var result=warm.finish();
        assert Double.isFinite(result.lufs()) && result.peak()>0 : path;
        int n=3;
        long bytes=bean.getCurrentThreadAllocatedBytes(), start=System.nanoTime();
        for (int i=0;i<n;i++) {
            var next=LoudnessReader.analyze(path,()->false).finish();
            // AAC perceptual noise substitution can vary between decodes.
            near(next.lufs(),result.lufs());
            assert next.peak()>0 && next.peak()<=1;
        }
        double seconds=n*warm.seconds();
        double ms=(System.nanoTime()-start)*60e-6/seconds;
        double allocation=(bean.getCurrentThreadAllocatedBytes()-bytes)/seconds;
        System.out.printf(java.util.Locale.ROOT,"%s %.2f LUFS %.1f ms/min %.0f B/s%n",
                path.getFileName(),result.lufs(),ms,allocation);
    }

    private static void near(double value,double expected) {
        assert Math.abs(value-expected)<.3 : value;
    }

    private static Loudness.Result tone(int rate,int channels,int hops,double... levels) {
        var meter=new Loudness(new AudioFormat(rate,16,channels,true,false));
        var buf=ByteBuffer.allocate(rate/10*channels*2).order(ByteOrder.LITTLE_ENDIAN);
        for (double db:levels) for (int i=0;i<hops;i++) {
            buf.clear();
            for (int j=0;j<rate/10;j++) {
                short s=(short)Math.round(32768*Math.pow(10,db/20)*Math.sin(2*Math.PI*997*(i*rate/10+j)/rate));
                for (int c=0;c<channels;c++) buf.putShort(s);
            }
            meter.accept(buf.flip());
        }
        return meter.finish();
    }

    private static void wrapper(boolean big) throws Exception {
        var order=big?ByteOrder.BIG_ENDIAN:ByteOrder.LITTLE_ENDIAN;
        var data=ByteBuffer.allocateDirect(12).order(order).position(1);
        data.putShort((short)22000).putShort((short)-22000).putShort((short)33).putShort((short)-33)
                .putShort((short)42).flip().position(1).order(ByteOrder.BIG_ENDIAN);
        var source=new AudioStream() {
            boolean closed;
            public AudioFormat getFormat() { return new AudioFormat(48000,16,2,true,big); }
            public ByteBuffer read(int n) { return data; }
            public void close() { closed=true; }
        };
        assert LoudnessStream.wrap(source,0)==source && source.read(10)==data;
        try (var stream=LoudnessStream.wrap(source,6)) {
            assert LoudnessStream.wrap(stream,6)==stream;
            var b=stream.read(10);
            assert b.position()==1 && b.limit()==11 && b.order()==ByteOrder.BIG_ENDIAN;
            b.order(order);
            assert b.getShort()==32767 && b.getShort()==-32768;
            assert b.getShort()==66 && b.getShort()==-66 && b.getShort()==42;
        }
        assert source.closed;
    }
}
