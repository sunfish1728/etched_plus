package com.chenjin.etchedplus.client;

import com.chenjin.etchedplus.Config;
import com.chenjin.etchedplus.audio.PcmDecoder;
import com.mojang.logging.LogUtils;
import net.minecraft.client.sounds.AudioStream;

import javax.sound.sampled.AudioFormat;
import java.io.*;
import java.nio.*;
import java.util.IdentityHashMap;

public final class DecodedStream implements AudioStream {
    private static final IdentityHashMap<InputStream, Integer> REFS = new IdentityHashMap<>();
    // Etched's file streams use identity equality. Keep even closed streams claimed
    // until their cached future is collected, without retaining them ourselves.
    private static final java.util.Set<InputStream> CLAIMED =
            java.util.Collections.newSetFromMap(new java.util.WeakHashMap<>());

    public static synchronized boolean claimPlayback(InputStream input) {
        return CLAIMED.add(input);
    }

    public static void closeUnowned(InputStream input) throws IOException {
        synchronized (REFS) {
            if (!REFS.containsKey(input)) input.close();
        }
    }

    public static void acquire(InputStream input) {
        if (input == null) return;
        synchronized (REFS) {
            REFS.merge(input, 1, Integer::sum);
        }
    }

    public static void release(InputStream input) throws IOException {
        if (input == null) return;
        boolean close;
        synchronized (REFS) {
            Integer count = REFS.get(input);
            if (count == null || count <= 1) {
                REFS.remove(input);
                close = true;
            } else {
                REFS.put(input, count - 1);
                close = false;
            }
        }
        if (close) input.close();
    }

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
        acquire(input);
    }

    public AudioFormat getFormat() { return format; }

    public ByteBuffer read(int requested) {
        if (done || requested<format.getFrameSize()) return ByteBuffer.allocateDirect(0);
        ByteBuffer out=ByteBuffer.allocateDirect(Math.min(128<<10,Math.min(requested,maxBytes))).order(ByteOrder.nativeOrder());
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

    public synchronized void close() throws IOException {
        if (done) return;
        done=true;
        decoder=null;
        release(input);
    }
}
