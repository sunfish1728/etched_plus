package com.chenjin.etchedplus.audio;

import java.io.*;
import java.nio.*;
import javax.sound.sampled.AudioFormat;
import static com.chenjin.etchedplus.audio.Source.check;

/** A single codec frame, drained only by read(). The caller owns the input. */
public abstract class PcmDecoder {
    final Source in;
    final int rate, channels;
    final AudioFormatSniffer.Format format;
    long durationMs = -1;
    short[] pcm;
    int first, limit;
    // L/R contribute to one side, C (including LFE and rear centre) to both.
    private final String layout;

    PcmDecoder(Source in, AudioFormatSniffer.Format format, int rate, int channels) throws IOException {
        check(rate >= 1000 && rate <= 384000 && channels >= 1 && channels <= 8, "Invalid rate or channel count");
        this.in = in;
        this.format = format;
        this.rate = rate;
        this.channels = channels;
        boolean opus=format==AudioFormatSniffer.Format.OPUS_OGG || format==AudioFormatSniffer.Format.OPUS_WEBM;
        layout=switch (channels) {
            case 3 -> opus ? "LCR" : format==AudioFormatSniffer.Format.M4A_AAC_LC ? "CLR" : "LRC";
            case 4 -> format==AudioFormatSniffer.Format.M4A_AAC_LC ? "CLRC" : "LRLR";
            case 5 -> opus ? "LCRLR" : format==AudioFormatSniffer.Format.M4A_AAC_LC ? "CLRLR" : "LRCLR";
            case 6 -> opus ? "LCRLRC" : format==AudioFormatSniffer.Format.M4A_AAC_LC ? "CLRLRC" : "LRCCLR";
            case 7 -> opus ? "LCRLRCC" : "LRCCCLR";
            case 8 -> opus ? "LCRLRLRC" : format==AudioFormatSniffer.Format.M4A_AAC_LC ? "CLRLRLRC" : "LRCCLRLR";
            default -> "";
        };
    }

    public AudioFormat audioFormat() {
        return new AudioFormat(rate,16,Math.min(channels,2),true,ByteOrder.nativeOrder()==ByteOrder.BIG_ENDIAN);
    }

    /** Probe through Etched's own markable wrapper. Native audio stays at byte zero. */
    public static PcmDecoder select(InputStream raw, InputStream buffered) throws IOException {
        int before=raw.available();
        buffered.mark(512);
        var probe=new DataInputStream(buffered);
        int magic=probe.readInt();
        if (magic==0x4f676753) {
            probe.skipNBytes(22);
            int segments=probe.readUnsignedByte();
            probe.skipNBytes(segments);
            long packet=probe.readLong();
            if (packet>>>8==0x01766f72626973L) {
                buffered.reset();
                return null;
            }
            check(packet==0x4f70757348656164L,"Unsupported Ogg codec");
        } else if (magic==0x52494646 || magic>>>8==0x494433 || magic>>>24==255) {
            buffered.reset();
            return null;
        }
        buffered.reset();
        int consumed=before-raw.available();
        if (consumed>0) {
            long moved=raw.skip(-consumed);
            if (moved==-consumed) return open(new Source(raw,before));
            check(moved==0,"Cannot rewind audio probe");
        }
        return open(buffered);
    }

    public static PcmDecoder open(InputStream input) throws IOException {
        return open(new Source(input));
    }

    private static PcmDecoder open(Source source) throws IOException {
        PcmDecoder d = AudioFormatSniffer.parse(source);
        check(d.format.builtin(), d.format == AudioFormatSniffer.Format.M4A_HE_AAC ?
                "HE-AAC (SBR/PS) is unsupported" : "Use Etched's native decoder");
        return d;
    }

    public PcmDecoder restart() throws IOException {
        in.rewind();
        return open(new Source(in.input,in.length));
    }

    void allocate(int frames) {
        if (pcm == null || pcm.length < frames*channels) pcm = new short[frames*channels];
    }

    abstract int frame() throws IOException;

    public int read(ByteBuffer dst) throws IOException {
        in.beginRead();
        int frames=0;
        int start = dst.position();
        while (dst.remaining() >= Math.min(2,channels)*2) {
            if (first == limit) {
                if (++frames>256) break;
                first = 0;
                limit = frame();
                if (limit == 0) break;
                check(limit > first && limit*channels <= pcm.length, "Invalid decoded frame");
            }
            int p = first++ * channels;
            if (channels <= 2) {
                dst.putShort(pcm[p]);
                if (channels == 2) dst.putShort(pcm[p+1]);
            } else {
                // Average each side, sharing the centre channel.
                int left=0, right=0, nl=0, nr=0;
                for (int c=0; c<channels; c++) {
                    if (layout.charAt(c)!='R') { left+=pcm[p+c]; nl++; }
                    if (layout.charAt(c)!='L') { right+=pcm[p+c]; nr++; }
                }
                dst.putShort((short)(left/nl)).putShort((short)(right/nr));
            }
        }
        return dst.position()-start;
    }
}
