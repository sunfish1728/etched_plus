package com.chenjin.etchedplus.client;

import com.chenjin.etchedplus.audio.*;
import com.mojang.blaze3d.audio.OggAudioStream;
import gg.moonflower.etched.api.util.Mp3InputStream;
import gg.moonflower.etched.api.util.WaveDataReader;

import java.io.*;
import java.nio.*;
import java.nio.file.Path;
import java.util.function.BooleanSupplier;
import javax.sound.sampled.*;

final class LoudnessReader {
    private static final int CHUNK=16384;

    static Loudness analyze(Path path, BooleanSupplier cancelled) throws IOException, UnsupportedAudioFileException {
        check(cancelled);
        try (var raw=new FileInputStream(path.toFile())) {
            var in=new BufferedInputStream(raw);
            var decoder=PcmDecoder.select(raw,in);
            if (decoder!=null) {
                var meter=new Loudness(decoder.audioFormat());
                var pcm=ByteBuffer.allocate(CHUNK).order(ByteOrder.nativeOrder());
                while (true) {
                    check(cancelled);
                    if (decoder.read(pcm.clear())==0) return meter;
                    meter.accept(pcm.flip());
                }
            }
            in.mark(4);
            int magic=new DataInputStream(in).readInt();
            in.reset();
            if (magic==0x4f676753) {
                try (var ogg=new OggAudioStream(in)) {
                    var meter=new Loudness(ogg.getFormat());
                    while (true) {
                        check(cancelled);
                        var pcm=ogg.read(CHUNK);
                        if (!pcm.hasRemaining()) return meter;
                        meter.accept(pcm);
                    }
                }
            }
            if (magic==0x52494646) {
                try (var wave=WaveDataReader.getAudioInputStream(in)) {
                    return measure(wave,wave.getFormat(),cancelled);
                }
            }
            try (var mp3=new Mp3InputStream(in)) {
                return measure(mp3,mp3.getFormat(),cancelled);
            }
        }
    }

    private static Loudness measure(InputStream in, AudioFormat format, BooleanSupplier cancelled) throws IOException {
        var meter=new Loudness(format);
        var pcm=ByteBuffer.allocate(CHUNK);
        while (true) {
            check(cancelled);
            int n=in.readNBytes(pcm.array(),0,CHUNK);
            if (n==0) return meter;
            if (n%format.getFrameSize()!=0) throw new IOException("Partial audio frame");
            meter.accept(pcm.clear().limit(n));
        }
    }

    private static void check(BooleanSupplier cancelled) throws InterruptedIOException {
        if (cancelled.getAsBoolean() || Thread.currentThread().isInterrupted()) throw new InterruptedIOException();
    }
}
