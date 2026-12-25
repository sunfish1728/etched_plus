package com.chenjin.etchedplus.audio;

import java.io.*;
import java.nio.file.*;

/** Playing time of a whole file in milliseconds, or -1. Reads the file, so never call it on the server thread. */
public final class AudioLength {
    private AudioLength() {}

    public static long millis(Path path) {
        try {
            var info=AudioFormatSniffer.sniff(path);
            if (info.durationMs()>0) return info.durationMs();
            return switch (info.format()) {
                case OGG_VORBIS -> ogg(path,info.rate(),false);
                case OPUS_OGG -> ogg(path,48000,true);
                case OPUS_WEBM -> webm(path);
                case M4A_AAC_LC -> AudioFormatSniffer.relaySeconds(path,86400,()->{})*1000;
                case MP3, UNSUPPORTED -> mp3(path);
                default -> -1;
            };
        } catch (IOException | RuntimeException bad) { return -1; }
    }

    private static DataInputStream open(Path path) throws IOException {
        return new DataInputStream(new BufferedInputStream(Files.newInputStream(path),65536));
    }

    private static long mp3(Path path) throws IOException {
        long samples=0;
        int frames=0, first=0, rate=0;
        try (var in=open(path)) {
            in.mark(16);
            byte[] tag=in.readNBytes(10);
            in.reset();
            if (tag.length==10 && tag[0]=='I' && tag[1]=='D' && tag[2]=='3')
                in.skipNBytes(10L+((tag[6]&127)<<21|(tag[7]&127)<<14|(tag[8]&127)<<7|tag[9]&127)+((tag[5]&16)!=0 ? 10 : 0));
            int h=in.readInt();
            while (true) {
                int version=h>>>19&3, bitrate=h>>>12&15, freq=h>>>10&3;
                boolean valid=h>>>21==2047 && version!=1 && (h>>>17&3)==1 && bitrate>0 && bitrate<15 && freq<3
                        && (first==0 || ((h^first)&0xfffe0c00)==0);
                if (!valid) {
                    if (frames<3) { first=0; frames=0; samples=0; } // a chance match, not the start of the audio
                    h=h<<8|in.readUnsignedByte();
                    continue;
                }
                first=h;
                rate=new int[]{44100,48000,32000}[freq] >> (version==3 ? 0 : version==2 ? 1 : 2);
                int kbps=(version==3 ? new int[]{0,32,40,48,56,64,80,96,112,128,160,192,224,256,320}
                        : new int[]{0,8,16,24,32,40,48,56,64,80,96,112,128,144,160})[bitrate];
                samples+=version==3 ? 1152 : 576;
                frames++;
                in.skipNBytes((version==3 ? 144000 : 72000)*kbps/rate+(h>>>9&1)-4);
                h=in.readInt();
            }
        } catch (EOFException end) {
            return frames<3 ? -1 : samples*1000/rate;
        }
    }

    // The last page's granule position is the sample count. Chained streams add up.
    private static long ogg(Path path,int rate,boolean opus) throws IOException {
        long total=0, last=0, skip=0;
        int serial=0;
        boolean started=false;
        try (var in=open(path)) {
            while (in.readInt()==0x4f676753) {
                in.skipNBytes(2);
                long granule=Long.reverseBytes(in.readLong());
                int id=in.readInt();
                in.skipNBytes(8);
                int size=0;
                for (int n=in.readUnsignedByte();n>0;n--) size+=in.readUnsignedByte();
                boolean head=!started || id!=serial;
                if (head) {
                    total+=Math.max(0,last-skip);
                    last=skip=0;
                    serial=id;
                    started=true;
                }
                if (head && opus && size>=12) {
                    in.skipNBytes(10);
                    skip=Short.toUnsignedInt(Short.reverseBytes(in.readShort()));
                    size-=12;
                }
                if (granule>last) last=granule; // -1: no packet ends on this page
                in.skipNBytes(size);
            }
        } catch (EOFException end) { /* a cut-off file still has the length read so far */ }
        total+=Math.max(0,last-skip);
        return total>0 && rate>0 ? total*1000/rate : -1;
    }

    private static long webm(Path path) throws IOException {
        long samples=0;
        try (var input=new FileInputStream(path.toFile())) {
            var source=new Source(input);
            if (source.u32()!=0x1a45dfa3) return -1;
            var packets=new Webm(source);
            packets.header();
            while (true) {
                source.beginRead();
                int n=packets.next();
                if (n<=0) break;
                // Opus TOC byte: frame size, then the number of frames.
                int toc=packets.packet[0]&255, config=toc>>>3, code=toc&3;
                int frame=config>=16 ? 120<<(config&3) : config>=12 ? 480<<(config&1)
                        : (config&3)==3 ? 2880 : 480<<(config&3);
                samples+=frame*(code==0 ? 1 : code<3 ? 2 : n>1 ? packets.packet[1]&63 : 0);
            }
        }
        return samples>0 ? samples/48 : -1;
    }
}
