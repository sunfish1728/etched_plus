package com.chenjin.etchedplus.audio;

import java.io.*;
import static com.chenjin.etchedplus.audio.Source.check;

final class Flac extends PcmDecoder {
    private final int depth, maxBlock;
    private final long total;
    private long decoded, cache;
    private int available;
    private long[][] samples;
    private final int[] coefficients=new int[32];

    static Flac open(Source s) throws IOException {
        int flag=s.u8();
        check((flag&127)==0 && s.uint(3)==34,"Missing FLAC STREAMINFO");
        s.word();
        int max=s.word();
        s.at(s.pos+6);
        long info=s.uint(8);
        s.at(s.pos+16);
        while ((flag&128)==0) {
            flag=s.u8();
            long size=s.uint(3);
            s.at(s.pos+size);
        }
        long start=s.pos;
        check((s.word()&0xfffe)==0xfff8,"Missing FLAC frame");
        s.at(start);
        return new Flac(s,max,info);
    }

    private Flac(Source s,int max,long info) throws IOException {
        super(s,AudioFormatSniffer.Format.FLAC,(int)(info>>>44),1+(int)(info>>>41&7));
        depth=1+(int)(info>>>36&31);
        total=info&0xfffffffffL;
        maxBlock=max;
        check(depth>=4 && max>=16,"Invalid FLAC STREAMINFO");
        if (total>0) durationMs=total*1000/rate;
    }

    private long bits(int n) throws IOException {
        while (available<n) {
            cache=cache<<8|in.u8();
            available+=8;
        }
        available-=n;
        return cache>>>available & ((1L<<n)-1);
    }

    private long signed(int n) throws IOException {
        return n==0 ? 0 : bits(n)<<(64-n)>>(64-n);
    }

    private int unary() throws IOException {
        int zeros=0;
        while (bits(1)==0) check(++zeros<=1<<16,"Invalid FLAC unary code");
        in.spend(zeros/2);
        return zeros;
    }

    private void residual(long[] a,int n,int order) throws IOException {
        int width=4+(int)bits(2);
        check(width<=5,"Reserved FLAC residual type");
        int partitions=1<<(int)bits(4), block=n/partitions;
        check(n%partitions==0 && block>=order,"Invalid FLAC partition");
        int i=order;
        for (int end=block;end<=n;end+=block) {
            int k=(int)bits(width);
            if (k==(1<<width)-1) {
                int raw=(int)bits(5);
                while (i<end) a[i++]=signed(raw);
            } else while (i<end) {
                long u=((long)unary()<<k)|bits(k);
                a[i++]=(u>>>1)^-(u&1);
            }
        }
    }

    private static final int[][] FIXED={{},{1},{2,-1},{3,-3,1},{4,-6,4,-1}};

    private void subframe(long[] a,int n,int width) throws IOException {
        int header=(int)bits(8), type=header>>>1;
        int wasted=(header&1)==0 ? 0 : unary()+1;
        width-=wasted;
        check(width>0 && type<64,"Invalid FLAC subframe");
        if (type==0) java.util.Arrays.fill(a,0,n,signed(width));
        else if (type==1) {
            for (int i=0;i<n;i++) a[i]=signed(width);
        } else {
            boolean lpc=type>=32;
            int order=lpc ? type-31 : type-8;
            check(order>=0 && (lpc || order<=4) && order<=n,"Invalid FLAC predictor");
            for (int i=0;i<order;i++) a[i]=signed(width);
            int shift=0;
            int[] coeff;
            if (lpc) {
                int precision=(int)bits(4)+1;
                shift=(int)signed(5);
                check(precision<=15 && shift>=0,"Invalid FLAC LPC");
                coeff=coefficients;
                for (int i=0;i<order;i++) coeff[i]=(int)signed(precision);
            } else coeff=FIXED[order];
            residual(a,n,order);
            for (int i=order;i<n;i++) {
                long sum=0;
                for (int j=0;j<order;j++) sum+=coeff[j]*a[i-j-1];
                a[i]+=sum>>shift;
            }
        }
        if (wasted>0) for (int i=0;i<n;i++) a[i]<<=wasted;
    }

    int frame() throws IOException {
        if (total>0 && decoded==total || total==0 && !in.more()) return 0;
        check((in.word()&0xfffe)==0xfff8,"Bad FLAC sync");
        int codes=in.u8(), block=codes>>>4, freq=codes&15, layout=in.u8()>>>4;
        check(block>0 && freq!=15 && (layout<8 ? layout+1==channels : layout<=10 && channels==2),
                "Invalid FLAC frame header");
        int leading=Integer.numberOfLeadingZeros(~(in.u8()<<24));
        check(leading!=1 && leading<=7,"Invalid FLAC frame number");
        for (int i=1;i<leading;i++) check((in.u8()&192)==128,"Invalid FLAC frame number");
        int n=switch(block) {
            case 1 -> 192;
            case 2,3,4,5 -> 576<<(block-2);
            case 6 -> in.u8()+1;
            case 7 -> in.word()+1;
            default -> 256<<(block-8);
        };
        check(n<=maxBlock && (total==0 || decoded+n<=total),"Invalid FLAC block size");
        if (freq==12) in.u8();
        if (freq>=13) in.word();
        in.u8(); // header CRC
        if (samples==null) samples=new long[channels][maxBlock];
        allocate(n);
        for (int c=0;c<channels;c++) {
            int extra=(layout==9 && c==0 || (layout==8 || layout==10) && c==1) ? 1 : 0;
            subframe(samples[c],n,depth+extra);
        }
        available=0;
        in.word(); // frame CRC
        for (int i=0;i<n;i++) {
            if (layout==8) samples[1][i]=samples[0][i]-samples[1][i];
            if (layout==9) samples[0][i]+=samples[1][i];
            if (layout==10) {
                long side=samples[1][i];
                samples[1][i]=samples[0][i]-(side>>1);
                samples[0][i]=samples[1][i]+side;
            }
            for (int c=0;c<channels;c++)
                pcm[i*channels+c]=(short)(samples[c][i]<<(32-depth)>>16);
        }
        decoded+=n;
        return n;
    }
}
