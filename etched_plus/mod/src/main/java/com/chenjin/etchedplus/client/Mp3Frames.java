package com.chenjin.etchedplus.client;

import gg.moonflower.etched.javazoom.jl.decoder.SampleBuffer;
import java.util.Arrays;

/** The decoded part of Etched's fixed 2304-sample MP3 buffer. */
public final class Mp3Frames {
    private Mp3Frames() {}

    public static short[] samples(SampleBuffer frame) {
        short[] all=frame.getBuffer();
        try {
            int used=frame.getBufferLength();
            // Layer III decodes nothing when a frame needs data from before the stream start. Keep its time.
            if (used<=0) used=frame.getChannelCount()*(frame.getSampleFrequency()<32000 ? 576 : 1152);
            return used>=all.length ? all : Arrays.copyOf(all,used);
        } catch (LinkageError otherDecoder) { return all; }
    }
}
