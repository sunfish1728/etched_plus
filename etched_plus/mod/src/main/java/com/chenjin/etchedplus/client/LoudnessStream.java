package com.chenjin.etchedplus.client;

import com.chenjin.etchedplus.audio.Loudness;
import net.minecraft.client.sounds.AudioStream;
import java.io.IOException;
import java.nio.*;
import javax.sound.sampled.AudioFormat;

public final class LoudnessStream implements AudioStream {
    private final AudioStream source;
    private final double factor;
    private final ByteOrder order;
    private final int frame;

    public static AudioStream wrap(AudioStream source, double db) {
        if (db==0 || !Double.isFinite(db) || source instanceof LoudnessStream
                || !Loudness.supports(source.getFormat())) return source;
        return new LoudnessStream(source,db);
    }

    private LoudnessStream(AudioStream source, double db) {
        this.source=source;
        factor=Math.pow(10,db/20);
        order=getFormat().isBigEndian() ? ByteOrder.BIG_ENDIAN : ByteOrder.LITTLE_ENDIAN;
        frame=getFormat().getFrameSize();
    }

    public AudioFormat getFormat() { return source.getFormat(); }
    public void close() throws IOException { source.close(); }

    public ByteBuffer read(int requested) throws IOException {
        var buffer=source.read(requested);
        if (buffer.isReadOnly()) {
            var copy=ByteBuffer.allocateDirect(buffer.remaining()).order(buffer.order());
            buffer=copy.put(buffer.duplicate()).flip();
        }
        var pcm=buffer.duplicate().order(order);
        int end=pcm.limit()-pcm.remaining()%frame;
        for (int i=pcm.position();i<end;i+=2) {
            long value=Math.round(pcm.getShort(i)*factor);
            pcm.putShort(i,(short)Math.max(Short.MIN_VALUE,Math.min(Short.MAX_VALUE,value)));
        }
        return buffer;
    }
}
