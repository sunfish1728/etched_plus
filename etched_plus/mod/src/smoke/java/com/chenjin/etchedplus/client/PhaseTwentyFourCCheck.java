package com.chenjin.etchedplus.client;

import com.chenjin.etchedplus.*;
import com.chenjin.etchedplus.audio.*;
import com.mojang.blaze3d.audio.OggAudioStream;
import gg.moonflower.etched.api.util.*;
import net.minecraft.network.Connection;
import org.objectweb.asm.*;
import org.objectweb.asm.tree.*;

import java.io.*;
import java.net.URL;
import java.nio.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicLong;
import javax.sound.sampled.AudioFormat;
import static com.chenjin.etchedplus.audio.AudioFormatSniffer.Format.*;

/** Phase 24 C: playback probe, MP3 frame length, PCM WAV layouts, download retries. */
public final class PhaseTwentyFourCCheck {
    private static final Path DIR=Path.of("src/smoke/resources");
    private static final Path OUT=Path.of("build/checks/phase24c");

    public static void main(String[] args) throws Exception {
        Files.createDirectories(OUT);
        probe();
        wav();
        mp3();
        failedUrls();
        isolated();
        System.out.println("Phase 24 C passed");
    }

    // ------------------------------------------------------------ C-H1

    /** A file stream (seekable) and a network-like stream (no rewind) behind Etched's BufferedInputStream. */
    private static PcmDecoder select(byte[] data, boolean file, byte[][] left) throws Exception {
        Path path=OUT.resolve("probe.bin");
        Files.write(path,data);
        InputStream raw=file ? new FileInputStream(path.toFile()) : new FilterInputStream(new ByteArrayInputStream(data)) {
            @Override public long skip(long n) throws IOException { return n<0 ? 0 : super.skip(n); }
            @Override public boolean markSupported() { return false; }
            @Override public void reset() throws IOException { throw new IOException("no reset"); }
        };
        try (raw; var buffered=new BufferedInputStream(raw)) {
            var d=PcmDecoder.select(raw,buffered);
            if (d==null) left[0]=buffered.readAllBytes();
            else while (d.read(ByteBuffer.allocate(8192).order(ByteOrder.nativeOrder()))>0);
            return d;
        }
    }
    private static void untouched(String what, byte[] data) throws Exception {
        for (boolean file:List.of(true,false)) {
            var left=new byte[1][];
            assert select(data,file,left)==null : what;
            assert Arrays.equals(left[0],data) : what+" was consumed";
        }
    }
    private static byte[] join(byte[]... parts) {
        var out=new ByteArrayOutputStream();
        for (byte[] p:parts) out.writeBytes(p);
        return out.toByteArray();
    }
    private static byte[] ascii(String s) { return s.getBytes(java.nio.charset.StandardCharsets.ISO_8859_1); }

    private static void probe() throws Exception {
        byte[] mp3=Files.readAllBytes(DIR.resolve("native.mp3"));
        byte[] noise=new byte[300];
        new Random(5).nextBytes(noise);
        noise[0]=1;
        untouched("junk before MP3",join(noise,mp3));
        untouched("one byte before MP3",join(new byte[1],mp3));
        untouched("MP3 from mid-frame",Arrays.copyOfRange(mp3,1000,mp3.length));
        untouched("zero padding",join(new byte[2000],mp3));
        try (var in=new Mp3InputStream(new ByteArrayInputStream(join(noise,mp3)))) {
            assert in.readAllBytes().length>44100 : "Etched resyncs";
        }
        for (int n=0;n<12;n++) untouched("short "+n,Arrays.copyOf(noise,n));
        untouched("short Ogg",ascii("OggS\0\2"));
        byte[] ogg=Files.readAllBytes(DIR.resolve("vorbis.ogg"));
        untouched("Vorbis",ogg);
        byte[] speex=ogg.clone();
        System.arraycopy(ascii("Speex   "),0,speex,28,8);
        untouched("unknown Ogg codec",speex);
        untouched("other FORM",join(ascii("FORM\0\0\0\u0010ILBMBMHD"),new byte[40]));
        untouched("other RIFF",join(ascii("RIFF\u0010\0\0\0RMP3data"),mp3));
        untouched("text",ascii("<!DOCTYPE html><html><body>404</body></html>"));
        for (String name:List.of("tail.m4a","fast.m4a","dash.mp4","opus.ogg","opus.webm","high.flac","pcm.aiff","mono.aifc")) {
            assert select(Files.readAllBytes(DIR.resolve(name)),true,new byte[1][])!=null : name;
            if (name.equals("tail.m4a")) continue; // needs a seekable file
            assert select(Files.readAllBytes(DIR.resolve(name)),false,new byte[1][])!=null : name;
        }
        for (String broken:List.of("fLaC","FORM\0\0\0\u0010AIFF","\0\0\0\u0010ftypM4A "))
            fails(broken,ascii(broken));
        for (byte[] bad:List.of(join(noise,mp3),speex,new byte[200]))
            assert !AudioFormatSniffer.sniff(new ByteArrayInputStream(bad)).supported() : "upload check must stay strict";
    }
    private static void fails(String what, byte[] data) throws Exception {
        for (boolean file:List.of(true,false)) try {
            select(data,file,new byte[1][]);
            throw new AssertionError(what+" must fail");
        } catch (IOException expected) {}
    }

    // ------------------------------------------------------------ C-H3

    interface Sound { double at(int frame, int channel); }

    private static byte[] wavFile(int tag, int bits, int channels, int rate, int frames, int junk, Sound sound) {
        int width=(bits+7)/8, size=frames*channels*width;
        var b=ByteBuffer.allocate(44+(junk>0 ? 8+junk : 0)+size).order(ByteOrder.LITTLE_ENDIAN);
        b.put(ascii("RIFF")).putInt(b.capacity()-8).put(ascii("WAVE"));
        if (junk>0) { b.put(ascii("JUNK")).putInt(junk); b.position(b.position()+junk); }
        b.put(ascii("fmt ")).putInt(16).putShort((short)tag).putShort((short)channels).putInt(rate)
                .putInt(rate*channels*width).putShort((short)(channels*width)).putShort((short)bits);
        b.put(ascii("data")).putInt(size);
        for (int i=0;i<frames;i++) for (int c=0;c<channels;c++) {
            long v=Math.round(sound.at(i,c)*((1L<<bits-1)-1));
            if (bits==8) v+=128;
            for (int k=0;k<width;k++) b.put((byte)(v>>8*k));
        }
        return b.array();
    }

    private static short[] decode(byte[] data, int channels) throws Exception {
        Path path=OUT.resolve("wav.bin");
        Files.write(path,data);
        var info=AudioFormatSniffer.sniff(path);
        assert info.supported() && info.format()==WAV : info;
        try (var raw=new FileInputStream(path.toFile()); var buffered=new BufferedInputStream(raw)) {
            var d=PcmDecoder.select(raw,buffered);
            assert d!=null : "WAV left to Etched";
            var f=d.audioFormat();
            assert PcmDecoder.playable(f) && f.getSampleSizeInBits()==16 && f.getChannels()==channels : f;
            var out=new ByteArrayOutputStream();
            var b=ByteBuffer.allocate(8192).order(ByteOrder.nativeOrder());
            while (d.read(b.clear())>0) out.write(b.array(),0,b.position());
            assert d.restart().read(b.clear())>0 : "loop";
            var pcm=new short[out.size()/2];
            ByteBuffer.wrap(out.toByteArray()).order(ByteOrder.nativeOrder()).asShortBuffer().get(pcm);
            return pcm;
        }
    }

    private static void wav() throws Exception {
        int rate=44100, frames=30000;
        Sound sine=(i,c)->(c==0 ? .5 : .25)*Math.sin(2*Math.PI*440*i/rate);
        for (int bits:List.of(24,32)) for (int channels:List.of(1,2)) {
            short[] pcm=decode(wavFile(1,bits,channels,rate,frames,0,sine),channels);
            assert pcm.length==frames*channels : bits+" bit length "+pcm.length;
            for (int i=0;i<frames;i++) for (int c=0;c<channels;c++)
                assert Math.abs(pcm[i*channels+c]-sine.at(i,c)*32767)<=1.5 : bits+" bit sample "+i;
        }
        // Each speaker alone: left only, right only or both. WAV order, see WAVEFORMATEXTENSIBLE.
        String[] layouts={"","","","LRC","LRLR","LRCLR","LRCCLR","LRCCCLR","LRCCLRLR"};
        for (int channels=3;channels<=8;channels++) for (int bits:List.of(8,16,24)) for (int solo=0;solo<channels;solo++) {
            int only=solo;
            short[] pcm=decode(wavFile(1,bits,channels,48000,600,0,(i,c)->c==only ? .75 : 0),2);
            char side=layouts[channels].charAt(solo);
            assert pcm.length==1200;
            assert (pcm[600]>2000)==(side!='R') && (pcm[601]>2000)==(side!='L') : channels+" channels, speaker "+solo;
            assert Math.min(pcm[600],pcm[601])>-300;
        }
        // Formats OpenAL takes stay native, also behind a metadata chunk larger than the old probe.
        for (int junk:List.of(0,5000)) for (int bits:List.of(8,16)) for (int channels:List.of(1,2))
            untouched("native WAV",wavFile(1,bits,channels,rate,3000,junk,sine));
        assert decode(wavFile(1,24,2,rate,3000,5000,sine),2).length==6000;
        // Would leak a channel, or be refused by OpenAL.
        for (int tag:List.of(3,6,7,0xfffe)) {
            byte[] data=wavFile(tag,tag==3 ? 32 : tag==0xfffe ? 24 : 8,1,rate,3000,0,sine);
            fails("WAV tag "+tag,data);
            assert !AudioFormatSniffer.sniff(new ByteArrayInputStream(data)).supported() : tag;
        }
        fails("12-bit",wavFile(1,12,1,rate,3000,0,sine));
        fails("nine channels",wavFile(1,16,9,rate,3000,0,sine));
        fails("rate",wavFile(1,16,1,Integer.MAX_VALUE,3000,0,sine));
        // Every WAV Etched's own reader accepts is playable, ours or refused.
        for (int tag:List.of(1,2,6,7,0x55)) for (int bits:List.of(4,8,12,16,20,24,32,64)) for (int channels:List.of(1,2,3,6)) {
            byte[] data=wavFile(tag,bits,channels,rate,300,0,(i,c)->0);
            try { if (select(data,true,new byte[1][])!=null) continue; }
            catch (IOException refused) { continue; }
            try (var in=WaveDataReader.getAudioInputStream(new ByteArrayInputStream(data))) {
                assert PcmDecoder.playable(in.getFormat()) : in.getFormat();
            } catch (javax.sound.sampled.UnsupportedAudioFileException refused) {}
        }
        for (var bad:List.of(new AudioFormat(44100,24,2,true,false),new AudioFormat(44100,16,6,true,false),
                new AudioFormat(AudioFormat.Encoding.ULAW,8000,8,1,1,8000,false),new AudioFormat(0,16,1,true,false)))
            assert !PcmDecoder.playable(bad) : bad;
        try (var vorbis=new OggAudioStream(Files.newInputStream(DIR.resolve("vorbis.ogg")))) {
            assert PcmDecoder.playable(vorbis.getFormat());
        } catch (UnsatisfiedLinkError withoutNatives) {}
        // Loudness follows the same path: 24-bit must measure like 16-bit.
        Path deep=OUT.resolve("deep.wav"), plain=OUT.resolve("plain.wav");
        Files.write(deep,wavFile(1,24,2,rate,rate*2,0,sine));
        Files.write(plain,wavFile(1,16,2,rate,rate*2,0,sine));
        double a=LoudnessReader.analyze(deep,()->false).finish().lufs(), b=LoudnessReader.analyze(plain,()->false).finish().lufs();
        assert Double.isFinite(a) && Math.abs(a-b)<.05 : a+" "+b;
    }

    // ------------------------------------------------------------ C-H2

    /** Loads the class as the game does: transformed by our mixin, everything else shared. */
    private static ClassLoader transformed(String... names) throws Exception {
        var classes=check.TransformCheck.transform(names);
        // Outside the game Forge events have no listener list; drop Etched's logout listener.
        for (String name:names) if (name.endsWith("SoundTracker")) {
            var node=new ClassNode();
            new ClassReader(classes.get(name)).accept(node,0);
            for (var m:node.methods) for (var insn:m.instructions.toArray())
                if (insn instanceof MethodInsnNode call && call.name.equals("addListener"))
                    m.instructions.set(call,new InsnNode(Opcodes.POP2));
            var writer=new ClassWriter(0);
            node.accept(writer);
            classes.put(name,writer.toByteArray());
        }
        return new ClassLoader(PhaseTwentyFourCCheck.class.getClassLoader()) {
            @Override protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
                byte[] b=classes.get(name);
                if (b==null) return super.loadClass(name,resolve);
                var known=findLoadedClass(name);
                return known!=null ? known : defineClass(name,b,0,b.length);
            }
        };
    }

    private static boolean valid(byte[] mp3, int from) {
        try { return frames(Arrays.copyOfRange(mp3,from,mp3.length))>1; }
        catch (AssertionError | RuntimeException notAFrame) { return false; }
    }

    private static int frames(byte[] mp3) {
        int n=0;
        for (int p=0;p+4<=mp3.length;n++) {
            int h=ByteBuffer.wrap(mp3).getInt(p), version=h>>>19&3, index=h>>>12&15;
            assert h>>>21==2047 : "sample file";
            int rate=new int[]{44100,48000,32000}[h>>>10&3]>>(version==3 ? 0 : version==2 ? 1 : 2);
            int kbps=(version==3 ? new int[]{0,32,40,48,56,64,80,96,112,128,160,192,224,256,320}
                    : new int[]{0,8,16,24,32,40,48,56,64,80,96,112,128,144,160})[index];
            p+=(version==3 ? 144000 : 72000)*kbps/rate+(h>>>9&1);
        }
        return n;
    }

    private static void mp3() throws Exception {
        var loader=transformed("gg.moonflower.etched.api.util.Mp3InputStream","gg.moonflower.etched.api.sound.SoundTracker");
        var type=loader.loadClass("gg.moonflower.etched.api.util.Mp3InputStream").getConstructor(InputStream.class);
        for (var sample:List.of(Map.entry("mp3-44s",2),Map.entry("mp3-44m",1),Map.entry("mp3-22s",2),
                Map.entry("mp3-22m",1),Map.entry("mp3-16m",1),Map.entry("mp3-48f",2))) {
            String name=sample.getKey();
            byte[] data=Files.readAllBytes(DIR.resolve(name+".mp3"));
            byte[] before, after;
            try (var in=new Mp3InputStream(new ByteArrayInputStream(data))) { before=in.readAllBytes(); }
            AudioFormat format;
            try (var in=(InputStream)type.newInstance(new ByteArrayInputStream(data))) {
                after=in.readAllBytes();
                assert in.read()==-1 && in.read(new byte[8])==-1 : "end of stream";
                format=(AudioFormat)in.getClass().getMethod("getFormat").invoke(in);
            }
            boolean full=format.getChannels()==2 && format.getSampleRate()>=32000;
            int frame=(format.getSampleRate()<32000 ? 576 : 1152)*format.getFrameSize();
            assert format.getChannels()==sample.getValue();
            double seconds=after.length/(double)format.getFrameSize()/format.getSampleRate();
            System.out.printf(Locale.ROOT,"%s %.3f s (Etched alone %.3f s)%n",name,seconds,
                    before.length/(double)format.getFrameSize()/format.getSampleRate());
            assert Math.abs(after.length-(long)frames(data)*frame)<=frame : name+" length "+after.length;
            assert seconds>1.45 && seconds<1.7 : name+" "+seconds;
            assert full==Arrays.equals(before,after) : name+" compared to Etched";
            // One byte at a time must give the same data, also over frames without output.
            try (var in=(InputStream)type.newInstance(new ByteArrayInputStream(data))) {
                for (byte b:after) assert in.read()==(b&255) : name;
                assert in.read()==-1;
            }
            // Starting inside the stream: the first frames lack their bit reservoir.
            int cut=data.length/3;
            while (cut+1<data.length && !((data[cut]&255)==255 && data[cut+1]==data[1] && valid(data,cut))) cut++;
            byte[] late=Arrays.copyOfRange(data,cut,data.length);
            try (var in=(InputStream)type.newInstance(new ByteArrayInputStream(late))) {
                int n=0;
                while (in.read()>=0) n++;
                assert n%frame==0 && Math.abs(n-(long)frames(late)*frame)<=frame : name+" from the middle "+n;
            }
        }
        // Free format: same frames, bitrate index 0 (48 kHz has no padding, so all frames are equally long).
        byte[] free=Files.readAllBytes(DIR.resolve("mp3-48f.mp3"));
        int size=144000*64/48000;
        for (int p=0;p+4<=free.length;p+=size) free[p+2]&=0x0f;
        String[] results=new String[2];
        for (int i=0;i<2;i++) try (var in=i==0 ? new Mp3InputStream(new ByteArrayInputStream(free))
                : (InputStream)type.newInstance(new ByteArrayInputStream(free))) {
            results[i]=Arrays.hashCode(in.readAllBytes())+"";
        } catch (IOException | java.lang.reflect.InvocationTargetException unsupported) { results[i]="unsupported"; }
        System.out.println("free format: Etched alone "+results[0]+", with mixin "+results[1]);
        assert results[0].equals(results[1]) : "free format changed";
        tracker=loader;
    }
    private static ClassLoader tracker;

    // ------------------------------------------------------------ C-M1

    private static void failedUrls() throws Exception {
        var time=new AtomicLong();
        var set=new FailedUrls(time::get);
        String ours=PlusSource.url("a".repeat(64),"mp3"), other="https://example.com/a.mp3";
        assert !set.contains(ours) && set.add(ours) && !set.add(ours) && set.add(other) && set.size()==2;
        assert set.contains(ours) && set.contains(other) : "no immediate retry loop";
        time.addAndGet(TimeUnit.SECONDS.toNanos(31));
        assert !set.contains(ours) && set.contains(other) && set.size()==1 : "only our URL expires";
        assert set.add(ours) && set.contains(ours);
        set.clear();
        assert set.isEmpty() && !set.contains(other);
        // The mixin really installs it, in a static final field.
        var field=Class.forName("gg.moonflower.etched.api.sound.SoundTracker",true,tracker).getDeclaredField("FAILED_URLS");
        field.setAccessible(true);
        assert field.get(null) instanceof FailedUrls : field.get(null).getClass();
    }

    private static final BlockingQueue<Long> REQUESTS=new LinkedBlockingQueue<>();
    /** Called by the rewritten Network.request. */
    public static void sent(Connection c, long id, String hash, long capacity) { REQUESTS.add(id); }

    /**
     * Runs {@link #retry} against the real ClientAudio. A Forge channel cannot exist outside the game, so our
     * classes load once more with a Network whose channel is null and whose request() is recorded above.
     */
    private static void isolated() throws Exception {
        String self=PhaseTwentyFourCCheck.class.getName(), network="com.chenjin.etchedplus.Network";
        var loader=new ClassLoader(PhaseTwentyFourCCheck.class.getClassLoader()) {
            @Override protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
                if (!name.startsWith("com.chenjin.etchedplus.")) return super.loadClass(name,resolve);
                var known=findLoadedClass(name);
                if (known!=null) return known;
                byte[] b;
                try (var in=getResourceAsStream(name.replace('.','/')+".class")) {
                    if (in==null) throw new ClassNotFoundException(name);
                    b=in.readAllBytes();
                } catch (IOException ex) { throw new ClassNotFoundException(name,ex); }
                if (name.equals(network)) b=stub(b,self.replace('.','/'));
                return defineClass(name,b,0,b.length);
            }
        };
        loader.setDefaultAssertionStatus(true);
        try { loader.loadClass(self).getMethod("retry").invoke(null); }
        catch (java.lang.reflect.InvocationTargetException ex) { throw new AssertionError(ex.getCause()); }
    }
    private static byte[] stub(byte[] network, String self) {
        var node=new ClassNode();
        new ClassReader(network).accept(node,0);
        for (var m:node.methods) {
            for (var insn:m.instructions.toArray())
                if (insn instanceof MethodInsnNode call && call.name.equals("newSimpleChannel")) {
                    m.instructions.insertBefore(call,new InsnNode(Opcodes.POP2));
                    m.instructions.insertBefore(call,new InsnNode(Opcodes.POP2));
                    m.instructions.set(call,new InsnNode(Opcodes.ACONST_NULL));
                }
            if (!m.name.equals("request") && !m.name.equals("cancelDownload")) continue;
            m.instructions.clear();
            m.tryCatchBlocks.clear();
            m.localVariables=null;
            if (m.name.equals("request")) {
                m.visitVarInsn(Opcodes.ALOAD,0);
                m.visitVarInsn(Opcodes.LLOAD,1);
                m.visitVarInsn(Opcodes.ALOAD,3);
                m.visitVarInsn(Opcodes.LLOAD,4);
                m.visitMethodInsn(Opcodes.INVOKESTATIC,self,"sent",m.desc,false);
            }
            m.visitInsn(Opcodes.RETURN);
            m.maxStack=6;
        }
        var writer=new ClassWriter(0);
        node.accept(writer);
        return writer.toByteArray();
    }

    public static void retry() throws Exception {
        for (String reason:List.of("Audio server busy","Too many audio requests","Audio transfer failed",
                "Audio download timed out","Audio receive backlog"))
            assert DownloadRetry.allowed(0,new IOException(reason)) && DownloadRetry.allowed(1,new IOException(reason))
                    && !DownloadRetry.allowed(2,new IOException(reason)) : reason;
        for (String reason:List.of(Network.UNAVAILABLE,"Disconnected","No remaining listeners","Audio SHA-256 mismatch"))
            assert !DownloadRetry.allowed(0,new IOException(reason)) : reason;
        assert !DownloadRetry.allowed(0,new IOException());
        assert DownloadRetry.pauseMillis(0,1)<DownloadRetry.pauseMillis(1,0) && DownloadRetry.pauseMillis(0,0)>=1000
                && DownloadRetry.pauseMillis(0,0)!=DownloadRetry.pauseMillis(0,.9);

        net.minecraftforge.fml.loading.FMLPaths.loadAbsolutePaths(OUT.resolve("game").toAbsolutePath());
        var config=com.electronwill.nightconfig.core.CommentedConfig.inMemory();
        Config.CLIENT.correct(config);
        Config.CLIENT.acceptConfig(config);
        var link=new Connection(net.minecraft.network.protocol.PacketFlow.CLIENTBOUND);
        ClientAudio.login(new net.minecraftforge.client.event.ClientPlayerNetworkEvent.LoggingIn(null,null,link));
        byte[] song=new byte[5000];
        new Random().nextBytes(song);
        String hash=HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(song));
        var pool=Executors.newCachedThreadPool(r->{ var t=new Thread(r); t.setDaemon(true); return t; });
        Callable<URL> play=()->PlusSource.client.resolve(hash,"mp3");
        var first=pool.submit(play);
        long id=REQUESTS.poll(5,TimeUnit.SECONDS);
        Network.receiver.accept(link,new Network.Failure(id,"Audio server busy"));
        long paused=System.nanoTime();
        Thread.sleep(200);
        var second=pool.submit(play); // joins the pause, no extra request
        assert REQUESTS.poll(1500,TimeUnit.MILLISECONDS)==null : "retry without pause";
        long again=REQUESTS.poll(5,TimeUnit.SECONDS);
        assert again!=id && System.nanoTime()-paused>=1_900_000_000L;
        Network.receiver.accept(link,new AudioChunk(id,hash,song.length,0,song)); // late packet of the failed try
        assert !first.isDone();
        Network.receiver.accept(link,new AudioChunk(again,hash,song.length,0,song));
        assert first.get(5,TimeUnit.SECONDS)!=null && second.get(5,TimeUnit.SECONDS)!=null;
        assert REQUESTS.isEmpty() : "one request for both listeners";

        // A cancelled listener ends the pause and sends nothing more.
        String gone="b".repeat(64);
        var token=new PlusSource.CancelToken();
        var cancelled=pool.submit(()->PlusSource.client.resolve(gone,"mp3",token));
        Network.receiver.accept(link,new Network.Failure(REQUESTS.poll(5,TimeUnit.SECONDS),"Audio transfer failed"));
        Thread.sleep(200);
        token.cancel();
        failed(cancelled,"Download cancelled");
        // Logout during a pause.
        var leaving=pool.submit(()->PlusSource.client.resolve("c".repeat(64),"mp3"));
        Network.receiver.accept(link,new Network.Failure(REQUESTS.poll(5,TimeUnit.SECONDS),"Too many audio requests"));
        Thread.sleep(200);
        ClientAudio.logout(new net.minecraftforge.client.event.ClientPlayerNetworkEvent.LoggingOut(null,null,link));
        failed(leaving,"Disconnected");
        assert REQUESTS.poll(3500,TimeUnit.MILLISECONDS)==null : "request after cancel or logout";
    }
    private static void failed(Future<?> f, String reason) throws Exception {
        try { f.get(2,TimeUnit.SECONDS); throw new AssertionError("must fail: "+reason); }
        catch (ExecutionException ex) { assert reason.equals(ex.getCause().getMessage()) : ex; }
    }
}
