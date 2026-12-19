package com.chenjin.etchedplus.client;

import com.chenjin.etchedplus.Config;
import com.chenjin.etchedplus.audio.PcmDecoder;
import com.mojang.logging.LogUtils;
import net.minecraft.client.sounds.AudioStream;

import javax.sound.sampled.AudioFormat;
import java.io.*;
import java.nio.*;

public final class DecodedStream implements AudioStream {
    private final InputStream input;
    private final boolean repeat;
    private final AudioFormat format;
    private final int maxBytes;
    private PcmDecoder decoder;
    private boolean done;

    public DecodedStream(InputStream input, PcmDecoder decoder, boolean repeat) {
        this.input=input;
        this.decoder=decoder;
        this.repeat=repeat;
        format=decoder.audioFormat();
        maxBytes=(int)(format.getSampleRate()*Config.BUFFER_MS.get()/1000)*format.getFrameSize();
    }

    public AudioFormat getFormat() { return format; }

    public ByteBuffer read(int requested) {
        if (done || requested<format.getFrameSize()) return ByteBuffer.allocateDirect(0);
        ByteBuffer out=ByteBuffer.allocateDirect(Math.min(requested,maxBytes)).order(ByteOrder.nativeOrder());
        try {
            if (decoder.read(out)==0) {
                if (repeat) decoder=decoder.restart();
                if (!repeat || decoder.read(out)==0) close();
            }
        } catch (IOException | RuntimeException e) {
            LogUtils.getLogger().warn("Etched Plus stopped decoding invalid audio",e);
            try { close(); } catch (IOException ignored) {}
        }
        return out.flip();
    }

    public void close() throws IOException {
        if (done) return;
        done=true;
        decoder=null;
        input.close();
    }
}
