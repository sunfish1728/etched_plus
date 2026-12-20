package com.chenjin.etchedplus.audio;

import java.io.*;
import static com.chenjin.etchedplus.audio.Source.check;

/** Matroska EBML reader. Unrelated elements including video blocks are skipped. */
final class Webm extends Opus.Packets {
    private long segment, cluster, track, blockEnd, groupEnd;
    private int width,index,count,padding;
    private final int[] sizes=new int[256];

    Webm(Source s) { super(s); }

    private long vint(boolean id) throws IOException {
        if (id) s.spend(512);
        int first=s.u8();
        width=Integer.numberOfLeadingZeros(first)-23;
        check(width<=(id ? 4 : 8),"Invalid EBML integer");
        return ((long)(id ? first : first & (255>>>width))<<((width-1)*8)) | s.uint(width-1);
    }

    private long end(long parent) throws IOException {
        long size=vint(false);
        if (size==(1L<<(7*width))-1) return parent;
        check(size<=parent-s.pos,"Truncated WebM element");
        return s.pos+size;
    }

    private long find(long parent,long id) throws IOException {
        while (s.pos<parent && s.more()) {
            long tag=vint(true), e=end(parent);
            if (id==tag) return e;
            s.at(e);
        }
        return -1;
    }

    private long number(long e) throws IOException {
        check(e-s.pos>=1 && e-s.pos<=8,"Bad WebM number");
        return s.uint((int)(e-s.pos));
    }

    int header() throws IOException {
        s.at(end(s.length));
        segment=find(s.length,0x18538067);
        long tracks=find(segment,0x1654ae6b);
        for (long entry;(entry=find(tracks,0xae))>=0;) {
            int size=0;
            long number=0;
            boolean opus=false;
            while (s.pos<entry) {
                long tag=vint(true), e=end(entry);
                if (tag==0xd7) number=number(e);
                if (tag==0x86 && e-s.pos==6) opus=s.text(6).equals("A_OPUS");
                if (tag==0x63a2 && e-s.pos<=512) {
                    size=(int)(e-s.pos);
                    s.read(packet,0,size);
                }
                s.at(e);
            }
            if (opus && number>0) {
                track=number;
                s.at(tracks);
                cluster=find(segment,0x1f43b675);
                check(cluster>s.pos,"Missing Opus cluster");
                return size;
            }
        }
        throw new IOException("No WebM A_OPUS track");
    }

    private boolean block(long e) throws IOException {
        if (vint(false)!=track) return false;
        s.word();
        int mode=s.u8()>>1&3;
        count=mode==0 ? 1 : s.u8()+1;
        index=0;
        blockEnd=e;
        long total=0;
        for (int i=0;i<count-1;i++) {
            long size=0;
            if (mode==1) {
                int b;
                do {
                    b=s.u8();
                    size+=b;
                    check(size<=packet.length,"Oversized Xiph lace");
                } while (b==255);
            } else if (mode==2) size=(e-s.pos)/count;
            else {
                size=vint(false);
                if (i>0) size+=sizes[i-1]-((1L<<(width*7-1))-1);
            }
            check(size>0 && size<=packet.length,"Invalid WebM lace");
            sizes[i]=(int)size;
            total+=size;
        }
        long last=e-s.pos-total;
        check(last>0 && last<=packet.length,"Invalid WebM block");
        sizes[count-1]=(int)last;
        return true;
    }

    private void discardPadding(long e) throws IOException {
        int shift=64-(int)(e-s.pos)*8;
        long ns=number(e)<<shift>>shift;
        if (ns>0 && ns<=120000000) padding=(int)((ns*48+500000)/1000000);
    }

    int next() throws IOException {
        discard=0;
        while (index==count) {
            if (s.pos>=cluster) cluster=find(segment,0x1f43b675);
            if (cluster<0 || !s.more()) return -1;
            long tag=vint(true), e=end(cluster);
            padding=0;
            groupEnd=0;
            if (tag==0x1f43b675) { cluster=e; continue; }
            if (tag==0xa3 && block(e)) break;
            if (tag==0xa0) {
                while (s.pos<e) {
                    long child=vint(true), stop=end(e);
                    if (child==0x75a2) discardPadding(stop);
                    if (child==0xa1 && block(stop)) { groupEnd=e; break; }
                    s.at(stop);
                }
                if (groupEnd>0) break;
            }
            s.at(e);
        }
        int n=sizes[index++];
        s.read(packet,0,n);
        if (index==count && groupEnd>blockEnd) {
            while (s.pos<groupEnd) {
                long tag=vint(true), e=end(groupEnd);
                if (tag==0x75a2) discardPadding(e);
                s.at(e);
            }
        }
        if (index==count) discard=padding;
        return n;
    }
}
