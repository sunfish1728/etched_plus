package com.chenjin.etchedplus.audio;

import java.io.*;
import java.nio.file.Path;
import static com.chenjin.etchedplus.audio.Source.check;
import static com.chenjin.etchedplus.audio.AudioFormatSniffer.Format.*;

/** Header-only validation for imports and uploads. Duration -1 means unknown. */
public final class AudioFormatSniffer {
    public enum Format {
        MP3("mp3"), OGG_VORBIS("ogg"), WAV("wav"), FLAC("flac"), AIFF("aiff"),
        M4A_AAC_LC("m4a"), M4A_HE_AAC("m4a"), OPUS_OGG("opus"), OPUS_WEBM("webm"), UNSUPPORTED("");
        public final String extension;
        Format(String extension) { this.extension = extension; }
        public boolean builtin() {
            return this==FLAC || this==AIFF || this==M4A_AAC_LC || this==OPUS_OGG || this==OPUS_WEBM;
        }
    }

    public record Result(Format format, String reason, int rate, int channels, long durationMs) {
        public boolean supported() { return format != UNSUPPORTED && format != M4A_HE_AAC; }
    }

    public interface Checkpoint { void check() throws IOException; }
    public static long relaySeconds(Path path,int maxSeconds,Checkpoint checkpoint) throws IOException {
        try (var input=new FileInputStream(path.toFile())) {
            var decoder=Mp4.open(new Source(input));
            if (!(decoder instanceof Mp4 mp4)) throw new IOException("Expected AAC-LC");
            return mp4.scan(maxSeconds,checkpoint);
        }
    }

    public static Result sniff(Path path) {
        try (var input = new FileInputStream(path.toFile())) {
            return sniff(input);
        } catch (IOException e) { return failure(e); }
    }

    /** Consumes the stream. Use Path for MP4 with trailing metadata. */
    public static Result sniff(InputStream input) {
        try {
            var source = new Source(input);
            var d = parse(source);
            if (d.format != M4A_HE_AAC && d.builtin()) probeDecode(d);
            return new Result(d.format,d.format==M4A_HE_AAC ? "HE-AAC (SBR/PS) is unsupported" : "OK",
                    d.rate,d.channels,d.durationMs);
        } catch (IOException | RuntimeException e) { return failure(e); }
    }

    // Bounded decode probe (L03): decode one frame and verify container bounds so truncated/corrupt files
    // and invalid codec configs (e.g. bad Opus channel mapping) fail at upload/import instead of playback.
    private static void probeDecode(PcmDecoder d) throws IOException {
        d.in.beginRead();
        if (d instanceof Mp4 mp4) mp4.validateContainer();
        int produced = d.frame();
        check(produced > 0, "Corrupt audio: first frame produced no samples");
    }

    private static Result failure(Exception e) {
        String msg = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
        if (e instanceof EOFException || msg.startsWith("Truncated") || msg.startsWith("Corrupt")
                || msg.startsWith("Bad") || msg.startsWith("Short"))
            return new Result(UNSUPPORTED, "Corrupt or truncated audio (unsupported): " + msg, 0, 0, -1);
        if (msg.startsWith("Unknown"))
            return new Result(UNSUPPORTED, "Unknown or unsupported audio: " + msg, 0, 0, -1);
        return new Result(UNSUPPORTED, "Invalid or unsupported audio: " + msg, 0, 0, -1);
    }

    static PcmDecoder header(Source s, Format f, int rate, int channels) throws IOException {
        return new PcmDecoder(s,f,rate,channels) {
            int frame() throws IOException { throw new IOException("No decoder for "+format); }
        };
    }

    /** Bytes the playback probe may look at. WAV chunks before "fmt " can take several KB. */
    static final int PROBE=1<<16;

    /** Playback probe: does the stream start as something we decode? Uploads use the strict {@link #parse}. */
    static boolean claims(DataInputStream in) throws IOException {
        int magic=in.readInt();
        if (magic==0x52494646) return claimsWav(in);                     // RIFF
        if (magic>>>8==0x494433 || magic>>>24==255) return false;        // ID3, MP3 frame
        if (magic==0x664c6143 || magic==0x1a45dfa3) return true;         // fLaC, EBML
        int second=in.readInt();
        if (magic==0x464f524d) {                                         // FORM
            int type=in.readInt();
            return type==0x41494646 || type==0x41494643;                 // AIFF, AIFC
        }
        if (magic==0x4f676753) {                                         // OggS
            in.skipNBytes(18);
            in.skipNBytes(in.readUnsignedByte());
            return in.readLong()==0x4f70757348656164L;                   // OpusHead
        }
        return second==0x66747970 || second==0x6d6f6f76 || second==0x66726565 || second==0x6d646174; // MP4 boxes
    }

    /** Claims the PCM layouts OpenAL cannot take, and refuses encodings that would leak a sound channel. */
    private static boolean claimsWav(DataInputStream in) throws IOException {
        in.readInt();
        if (in.readInt()!=0x57415645) return false;                      // WAVE
        for (long pos=12;pos<PROBE-64;) {
            int id=in.readInt();
            long size=Integer.reverseBytes(in.readInt()) & 0xffffffffL;
            pos+=8;
            if (id==0x666d7420) {                                        // "fmt "
                int tag=Short.reverseBytes(in.readShort()) & 65535, channels=Short.reverseBytes(in.readShort()) & 65535;
                long rate=Integer.reverseBytes(in.readInt()) & 0xffffffffL;
                in.skipNBytes(6);
                int bits=Short.reverseBytes(in.readShort()) & 65535;
                // Float, A-law, mu-law and WAVE_FORMAT_EXTENSIBLE.
                check(tag!=3 && tag!=6 && tag!=7 && tag!=0xfffe,"Unsupported WAV encoding");
                return tag==1 && !(nativeWav(bits,channels) && rate>=1000 && rate<=384000);
            }
            size+=size&1;
            if (id==0x64617461 || (pos+=size)>=PROBE-64) return false;   // "data"
            in.skipNBytes(size);
        }
        return false;
    }

    private static boolean nativeWav(int bits, int channels) {
        return (bits==8 || bits==16) && channels<=2;
    }

    static PcmDecoder parse(Source s) throws IOException {
        String magic = s.text(4);
        return switch (magic) {
            case "fLaC" -> Flac.open(s);
            case "FORM" -> pcm(s,true);
            case "RIFF" -> pcm(s,false);
            case "OggS" -> Opus.ogg(s);
            default -> {
                s.at(0);
                if (s.u32()==0x1a45dfa3) yield Opus.webm(s);
                if (magic.startsWith("ID3") || magic.charAt(0)==255) yield mp3(s,magic.startsWith("ID3"));
                String box = s.text(4);
                check(box.equals("ftyp") || box.equals("moov") || box.equals("free") || box.equals("mdat"),
                        "Unknown audio signature");
                yield Mp4.open(s);
            }
        };
    }

    private static PcmDecoder mp3(Source s, boolean id3) throws IOException {
        s.at(0);
        if (id3) {
            s.at(5);
            int flags=s.u8(), size=0;
            for (int i=0;i<4;i++) {
                int x=s.u8();
                check(x<128,"Invalid ID3 size");
                size=size*128+x;
            }
            s.at(10L+size+((flags&16)!=0 ? 10 : 0));
        }
        int h=(int)s.u32(), version=h>>>19&3, bitrate=h>>>12&15, freq=h>>>10&3;
        check(h>>>21==2047 && version!=1 && (h>>>17&3)==1 && bitrate>0 && bitrate<15 && freq<3,
                "Invalid MP3 frame");
        int rate=new int[]{44100,48000,32000}[freq] >> (version==3 ? 0 : version==2 ? 1 : 2);
        int kbps=(version==3 ? new int[]{0,32,40,48,56,64,80,96,112,128,160,192,224,256,320}
                : new int[]{0,8,16,24,32,40,48,56,64,80,96,112,128,144,160})[bitrate];
        s.at(s.pos-4+(version==3 ? 144000 : 72000)*kbps/rate+(h>>>9&1)-1);
        s.u8();
        return header(s,MP3,rate,(h>>>6&3)==3 ? 1 : 2);
    }

    private static PcmDecoder pcm(Source s, boolean aiff) throws IOException {
        long end=8+(aiff ? s.u32() : s.le32());
        String type=s.text(4);
        check(end<=s.length && (aiff ? type.equals("AIFF") || type.equals("AIFC") : type.equals("WAVE")),
                "Truncated or invalid FORM/RIFF");
        int channels=0, rate=0, bits=0, align=0;
        long frames=0;
        while (s.pos+8<=end) {
            String id=s.text(4);
            long size=aiff ? s.u32() : s.le32(), next=s.pos+size;
            check(next<=end,"Truncated PCM chunk");
            if (aiff && id.equals("COMM")) {
                check(size>=18,"Short AIFF COMM");
                channels=s.word();
                frames=s.u32();
                bits=s.word();
                int exponent=s.word();
                rate=(int)Math.round(Math.scalb((double)(s.uint(8)>>>1),exponent-16383-62));
                if (type.equals("AIFC")) {
                    String compression=s.text(4);
                    check(size>=22 && (compression.equals("NONE") || compression.equals("twos")),
                            "Only uncompressed big-endian AIFC supported");
                }
            } else if (!aiff && id.equals("fmt ")) {
                check(size>=16 && s.le16()==1,"Expected PCM WAV");
                channels=s.le16();
                rate=(int)s.le32();
                s.at(s.pos+4);
                align=s.le16();
                bits=s.le16();
            } else if (id.equals(aiff ? "SSND" : "data")) {
                check(channels>0 && bits>=8 && bits<=32 && bits%8==0,"Invalid PCM layout");
                int width=bits/8;
                if (!aiff) {
                    check(size>=channels*width,"Empty WAV");
                    boolean etched=nativeWav(bits,channels);
                    check(etched || align==channels*width,"Invalid PCM layout");
                    var d=etched ? header(s,WAV,rate,channels)
                            : samples(s,WAV,rate,channels,width,size/(channels*width));
                    d.durationMs=size*1000/(channels*width)/rate;
                    return d;
                }
                long offset=s.u32();
                s.at(s.pos+4+offset);
                check(frames>0 && frames*channels*width<=next-s.pos,"Truncated AIFF samples");
                return samples(s,AIFF,rate,channels,width,frames);
            }
            s.at(next+(size&1));
        }
        throw new IOException("Missing PCM samples");
    }

    /** Integer PCM of any width, reduced to 16 bits. WAV is little-endian, with unsigned 8-bit samples. */
    private static PcmDecoder samples(Source s, Format format, int rate, int channels, int width, long total)
            throws IOException {
        boolean wav=format==WAV;
        return new PcmDecoder(s,format,rate,channels) {
            long remaining=total;
            { durationMs=total*1000/this.rate; }
            boolean builtin() { return true; }
            int frame() throws IOException {
                int count=(int)Math.min(remaining,1024);
                allocate(count);
                for (int i=0;i<count*this.channels;i++) {
                    int x=(int)s.uint(width);
                    x=wav && width>1 ? Integer.reverseBytes(x) : x << (32-width*8);
                    pcm[i]=(short)((wav && width==1 ? x^0x80000000 : x) >> 16);
                }
                remaining-=count;
                return count;
            }
        };
    }
}
