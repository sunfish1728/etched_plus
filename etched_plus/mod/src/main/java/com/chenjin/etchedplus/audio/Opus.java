package com.chenjin.etchedplus.audio;

import com.chenjin.etchedplus.shadow.concentus.*;
import java.io.*;
import java.nio.*;
import java.nio.charset.StandardCharsets;
import static com.chenjin.etchedplus.audio.AudioFormatSniffer.Format.*;
import static com.chenjin.etchedplus.audio.Source.check;

final class Opus extends PcmDecoder {
    private final Packets packets;
    private int skip, gain, streams, coupled;
    private short[] mapping;
    private long decoded;
    private OpusDecoder single;
    private OpusMSDecoder multi;

    abstract static class Packets {
        final Source s;
        final byte[] packet=new byte[65536];
        long endSample=Long.MAX_VALUE;
        int discard;
        Packets(Source s) { this.s=s; }
        abstract int next() throws IOException;
    }

    private Opus(Packets packets,int size,AudioFormatSniffer.Format format) throws IOException {
        super(packets.s,format,48000,packets.packet[9]&255);
        this.packets=packets;
        ByteBuffer h=ByteBuffer.wrap(packets.packet,0,size).order(ByteOrder.LITTLE_ENDIAN);
        check(size>=19 && h.getLong()==0x646165487375704fL && (h.get(8)&255)<16,"Invalid OpusHead");
        skip=h.getShort(10)&65535;
        gain=h.getShort(16);
        if (h.get(18)==0) check(channels<=2,"Invalid Opus channels");
        else {
            check(h.get(18)==1 && size>=21+channels,"Unsupported Opus mapping");
            streams=h.get(19)&255;
            coupled=h.get(20)&255;
            check(streams>0 && coupled<=streams && streams+coupled<=8,"Invalid Opus stream count");
            mapping=new short[channels];
            for (int i=0;i<channels;i++) {
                int m=h.get(21+i)&255;
                check(m<streams+coupled || m==255,"Invalid Opus channel mapping");
                mapping[i]=(short)m;
            }
        }
    }

    static PcmDecoder ogg(Source s) throws IOException {
        s.at(0);
        Ogg p=new Ogg(s);
        int n=p.next();
        if (n>=30 && p.packet[0]==1 && new String(p.packet,1,6,StandardCharsets.US_ASCII).equals("vorbis")) {
            ByteBuffer h=ByteBuffer.wrap(p.packet).order(ByteOrder.LITTLE_ENDIAN);
            check(h.getInt(7)==0 && (h.get(29)&1)!=0,"Invalid Vorbis header");
            return AudioFormatSniffer.header(s,OGG_VORBIS,h.getInt(12),h.get(11)&255);
        }
        Opus d=new Opus(p,n,OPUS_OGG);
        check(p.packet(true)>=8 && new String(p.packet,0,8,StandardCharsets.US_ASCII).equals("OpusTags"),
                "Missing OpusTags");
        check(s.more(),"Missing Opus audio");
        return d;
    }

    static PcmDecoder webm(Source s) throws IOException {
        Webm p=new Webm(s);
        return new Opus(p,p.header(),OPUS_WEBM);
    }

    int frame() throws IOException {
        try {
            if (pcm==null) {
                allocate(5760);
                if (mapping==null) {
                    single=new OpusDecoder(rate,channels);
                    single.setGain(gain);
                } else {
                    multi=OpusMSDecoder.create(rate,channels,streams,coupled,mapping);
                    multi.setGain(gain);
                }
            }
            for (int skipped=0;;skipped++) {
                check(skipped<64,"Too many discarded Opus packets");
                int n=packets.next();
                if (n<0) return 0;
                check(n>0,"Empty Opus packet");
                int count=single!=null ? single.decode(packets.packet,0,n,pcm,0,5760,false)
                        : multi.decodeMultistream(packets.packet,0,n,pcm,0,5760,0);
                check(count>0 && count<=5760,"Corrupt Opus packet");
                first=Math.min(skip,count);
                skip-=first;
                int keep=(int)Math.min(count-packets.discard,packets.endSample-decoded);
                decoded+=count;
                if (keep>first) return keep;
                in.spend(32768);
                first=0;
            }
        } catch (OpusException e) { throw new IOException("Invalid Opus stream",e); }
    }

    private static final class Ogg extends Packets {
        final byte[] lace=new byte[255];
        int index,count;
        long serial=-1;
        boolean eos;
        Ogg(Source s) { super(s); }

        int next() throws IOException { return packet(false); }

        int packet(boolean tags) throws IOException {
            int n=0;
            while (true) {
                if (index==count) {
                    if (eos || !s.more()) {
                        check(n==0,"Truncated Ogg packet");
                        return -1;
                    }
                    check(s.u32()==0x4f676753 && s.u8()==0,"Invalid Ogg page");
                    int flags=s.u8();
                    long granule=Long.reverseBytes(s.uint(8)), id=s.le32();
                    if (serial<0) serial=id;
                    check(serial==id && ((flags&1)!=0)==(n>0),"Invalid Ogg continuation");
                    eos=(flags&4)!=0;
                    if (eos && granule>=0) endSample=granule;
                    s.at(s.pos+8);
                    count=s.u8();
                    index=0;
                    s.read(lace,0,count);
                    if (count==0) continue;
                }
                int part=lace[index++]&255;
                if (tags && n>=8) s.at(s.pos+part); // skip cover art/comments across pages
                else {
                    check(n+part<=packet.length,"Oversized Ogg packet");
                    s.read(packet,n,part);
                    n+=part;
                }
                if (part<255) return n;
            }
        }
    }
}
