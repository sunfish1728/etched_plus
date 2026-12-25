package com.chenjin.etchedplus.audio;

import com.chenjin.etchedplus.shadow.jaad.aac.Decoder;
import java.io.*;
import static com.chenjin.etchedplus.audio.AudioFormatSniffer.Format.*;
import static com.chenjin.etchedplus.audio.Source.check;

/** ISO BMFF. Keep offsets into tables, never an array proportional to track length. */
final class Mp4 extends PcmDecoder {
    private record Box(String type,long start,long data,long end) {
        Box find(Source s,String name) throws IOException { return find(s,name,data); }
        Box find(Source s,String name,long from) throws IOException {
            while (from<end) {
                s.at(from);
                if (!s.more()) break;
                long size=s.u32();
                String tag=s.text(4);
                if (size==1) size=s.uint(8);
                else if (size==0) size=end-from;
                check(size>=s.pos-from && size<=end-from,"Invalid MP4 box "+tag);
                if (tag.equals(name)) return new Box(tag,from,s.pos,from+size);
                from+=size;
            }
            return null;
        }
        Box need(Source s,String name) throws IOException {
            Box b=find(s,name);
            check(b!=null,"Missing MP4 "+name);
            return b;
        }
        void seek(Source s,long offset,int bytes) throws IOException {
            check(offset>=0 && offset<=end-data-bytes,"Truncated "+type);
            s.at(data+offset);
        }
        long count(Source s,int stride) throws IOException {
            seek(s,4,4);
            long count=s.u32();
            check(count<=(end-data-8)/stride,"Invalid "+type+" count");
            return count;
        }
    }

    private static final int[] RATES={96000,88200,64000,48000,44100,32000,24000,22050,16000,12000,11025,8000,7350};
    private final Box root;
    private final long track;
    private final byte[] asc;
    private Decoder decoder;
    private int produced;
    private Box sizes,chunks,map,moof,traf,run;
    private long sampleCount,constant,chunkCount,entries,sample,chunk,mapRow,nextChunk=1,perChunk;
    private long remaining,offset,base,trex,defaultSize,runPos,nextMoof,nextTraf,nextRun;
    private int stride,flags;

    private Mp4(Source s,int hz,int channels,byte[] asc,Box root,long track) throws IOException {
        super(s,M4A_AAC_LC,hz,channels);
        this.asc=asc;
        this.root=root;
        this.track=track;
    }

    private static long descriptor(Source s,int tag,long end) throws IOException {
        check(s.u8()==tag,"Missing MPEG-4 descriptor "+tag);
        long length=0;
        for (int i=0;i<4;i++) {
            int b=s.u8();
            length=length*128+(b&127);
            if (b<128) {
                check(length<=end-s.pos,"Truncated esds");
                return s.pos+length;
            }
        }
        throw new IOException("Invalid esds length");
    }

    private static byte[] config(Source s,Box entry) throws IOException {
        entry.seek(s,8,2);
        int version=s.word();
        Box esds=entry.find(s,"esds",entry.data+(version==1 ? 44 : 28));
        check(esds!=null,"Missing AAC esds");
        esds.seek(s,4,1);
        long end=descriptor(s,3,esds.end);
        s.word();
        int flags=s.u8();
        if ((flags&128)!=0) s.word();
        if ((flags&64)!=0) { int n=s.u8(); s.at(s.pos+n); }
        if ((flags&32)!=0) s.word();
        end=descriptor(s,4,end);
        int object=s.u8();
        check(object==64 || object==103,"Not MPEG-4 AAC");
        s.at(s.pos+12);
        end=descriptor(s,5,end);
        check(end-s.pos>=2 && end-s.pos<=64,"Invalid AudioSpecificConfig");
        return s.bytes((int)(end-s.pos));
    }

    static PcmDecoder open(Source s) throws IOException {
        Box root=new Box("root",0,0,s.length), moov=root.need(s,"moov");
        for (long p=moov.data;p<moov.end;) {
            Box trak=moov.find(s,"trak",p);
            if (trak==null) break;
            p=trak.end;
            Box mdia=trak.need(s,"mdia");
            mdia.need(s,"hdlr").seek(s,8,4);
            if (!s.text(4).equals("soun")) continue;
            Box stbl=mdia.need(s,"minf").need(s,"stbl"), desc=stbl.need(s,"stsd");
            Box entry=desc.find(s,"mp4a",desc.data+8);
            if (entry==null) continue;
            byte[] asc=config(s,entry);
            int a=asc[0]&255, b=asc[1]&255;
            int profile=a>>>3, frequency=(a&7)*2+(b>>>7), channels=b>>>3&15;
            check(frequency<RATES.length && channels>=1 && channels<=7,"Unsupported AAC layout");
            if (channels==7) channels=8;
            int hz=RATES[frequency];
            // syncExtensionType 0x2b7, extensionAudioObjectType 5, sbrPresentFlag
            if (profile==5 || profile==29 || asc.length>=5 && asc[2]==0x56 && asc[3]==(byte)0xe5 && asc[4]<0)
                return AudioFormatSniffer.header(s,M4A_HE_AAC,hz,channels);
            check(profile==2 && (b&7)==0,"Only standard AAC-LC is supported");
            Box tk=trak.need(s,"tkhd");
            tk.seek(s,0,1);
            tk.seek(s,s.u8()==1 ? 20 : 12,4);
            Mp4 d=new Mp4(s,hz,channels,asc,root,s.u32());
            Box mdhd=mdia.need(s,"mdhd");
            mdhd.seek(s,0,1);
            boolean wide=s.u8()==1;
            mdhd.seek(s,wide ? 20 : 12,wide ? 12 : 8);
            long scale=s.u32(), duration=s.uint(wide ? 8 : 4);
            if (scale>0 && duration>0 && duration<0xffffffffL) d.durationMs=duration*1000/scale;
            d.tables(stbl,moov);
            return d;
        }
        throw new IOException("No AAC audio track");
    }

    private void tables(Box stbl,Box moov) throws IOException {
        sizes=stbl.find(in,"stsz");
        if (sizes!=null) {
            sizes.seek(in,4,8);
            constant=in.u32();
            sampleCount=in.u32();
        }
        if (sampleCount>0) {
            check(constant!=0 || sampleCount<=(sizes.end-sizes.data-12)/4,"Short stsz");
            chunks=stbl.find(in,"stco");
            stride=chunks==null ? 8 : 4;
            if (chunks==null) chunks=stbl.need(in,"co64");
            chunkCount=chunks.count(in,stride);
            map=stbl.need(in,"stsc");
            entries=map.count(in,12);
            check(chunkCount>0 && entries>0,"Empty MP4 sample tables");
            Box data=root.need(in,"mdat");
            check(data.end>data.data,"Empty mdat");
            // Verify the last chunk offset lies inside the file (catches truncated classic MP4s cheaply).
            chunks.seek(in,8+stride*(chunkCount-1),stride);
            long lastChunk=in.uint(stride);
            check(lastChunk>=data.data && lastChunk<in.length,"Truncated MP4 chunk offset");
        } else {
            Box mvex=moov.need(in,"mvex");
            for (long p=mvex.data;p<mvex.end;) {
                Box t=mvex.find(in,"trex",p);
                if (t==null) break;
                t.seek(in,4,16);
                if (in.u32()==track) { t.seek(in,16,4); trex=in.u32(); break; }
                p=t.end;
            }
            nextMoof=moov.end;
            check(nextFragment(),"Missing MP4 audio fragment");
            Box data=root.find(in,"mdat",moof.end);
            check(data!=null && data.end>data.data && offset>=data.data && offset<data.end,
                    "Missing fragment data or invalid trun offset");
        }
    }

    private int classic() throws IOException {
        if (sample==sampleCount) return 0;
        if (remaining==0) {
            check(++chunk<=chunkCount,"Missing MP4 chunk");
            if (chunk==nextChunk) {
                map.seek(in,8+12*mapRow,12);
                check(in.u32()==chunk,"Invalid stsc");
                perChunk=in.u32();
                check(perChunk>0 && in.u32()==1,"Unsupported sample description");
                nextChunk=++mapRow<entries ? in.u32() : Long.MAX_VALUE;
                check(nextChunk>chunk,"Invalid stsc order");
            }
            remaining=perChunk;
            chunks.seek(in,8+stride*(chunk-1),stride);
            offset=in.uint(stride);
        }
        sizes.seek(in,12+sample*(constant==0 ? 4 : 0),constant==0 ? 4 : 0);
        sample++;
        return (int)(constant==0 ? in.u32() : constant);
    }

    private boolean nextFragment() throws IOException {
        while (true) {
            if (traf!=null) {
                run=traf.find(in,"trun",nextRun);
                if (run!=null) {
                    nextRun=run.end;
                    run.seek(in,0,8);
                    flags=(int)in.u32();
                    remaining=in.u32();
                    if ((flags&1)!=0) offset=base+(int)in.u32();
                    if ((flags&4)!=0) in.u32();
                    runPos=in.pos;
                    int row=4*Integer.bitCount(flags&0xf00);
                    check(runPos+remaining*row<=run.end,"Short trun");
                    if (remaining>0) return true;
                    continue;
                }
                traf=null;
            }
            if (moof!=null) {
                Box t=moof.find(in,"traf",nextTraf);
                if (t!=null) {
                    nextTraf=t.end;
                    Box h=t.need(in,"tfhd");
                    h.seek(in,0,8);
                    int f=(int)in.u32();
                    if (in.u32()!=track) continue;
                    base=(f&1)!=0 ? in.uint(8) : moof.start;
                    if ((f&2)!=0) in.u32();
                    if ((f&8)!=0) in.u32();
                    defaultSize=(f&16)!=0 ? in.u32() : trex;
                    check(in.pos<=h.end,"Short tfhd");
                    offset=base;
                    traf=t;
                    nextRun=t.data;
                    continue;
                }
            }
            moof=root.find(in,"moof",nextMoof);
            if (moof==null) return false;
            nextMoof=moof.end;
            nextTraf=moof.data;
        }
    }

    private int fragmented() throws IOException {
        if (remaining==0 && !nextFragment()) return 0;
        in.at(runPos);
        if ((flags&256)!=0) in.u32();
        int size=(int)((flags&512)!=0 ? in.u32() : defaultSize);
        runPos=in.pos+4*Integer.bitCount(flags&0xc00);
        return size;
    }

    /** Bounded container scan for upload/import validation (does not disturb playback cursors). */
    void validateContainer() throws IOException {
        if (sampleCount>0 || in.length==Long.MAX_VALUE) return;
        long savedPos=in.pos;
        long cursor=moof!=null ? moof.end : nextMoof;
        for (int i=0;i<64 && cursor<in.length;i++) {
            Box next=root.find(in,"moof",cursor);
            if (next==null) break;
            Box data=root.find(in,"mdat",next.end);
            check(data!=null && data.end>data.data,"Truncated MP4 fragment mdat");
            cursor=data.end;
        }
        in.at(savedPos);
    }

    // Walk the same packet boundaries as playback, without decoding or allocating sample arrays.
    long scan(long maxSeconds,AudioFormatSniffer.Checkpoint checkpoint) throws IOException {
        long samples=0;
        while (true) {
            if (samples%(1024L*1024)==0) {
                checkpoint.check();
                in.beginRead();
            }
            int n=sampleCount>0 ? classic() : fragmented();
            if (n==0 && remaining==0) break;
            check(n>0 && n<=8192 && offset>=0 && offset<=in.length-n,"Invalid AAC packet");
            offset+=n;
            remaining--;
            samples+=1024;
            if (samples>maxSeconds*rate) return maxSeconds+1;
        }
        check(samples>0,"Empty AAC");
        return (samples+rate-1)/rate;
    }

    int frame() throws IOException {
        int n=sampleCount>0 ? classic() : fragmented();
        if (n==0 && remaining==0) return 0;
        check(n>0 && n<=8192 && offset>=0 && offset<=in.length-n,"Invalid AAC packet");
        in.at(offset);
        offset+=n;
        remaining--;
        if (decoder==null) decoder=Decoder.create(asc);
        produced=0;
        decoder.decodeFrame(in.bytes(n),(planes,count,hz)-> {
            // JAAD duplicates a mono plane by reference when PS detection is enabled.
            boolean duplicated=channels==1 && planes.size()==2 && planes.get(0)==planes.get(1);
            if (hz!=rate || count!=1024 || planes.size()!=channels && !duplicated)
                throw new IllegalArgumentException("HE-AAC or changing AAC layout unsupported");
            allocate(count);
            for (int c=0;c<channels;c++) {
                float[] plane=planes.get(c);
                for (int i=0;i<count;i++)
                    pcm[i*channels+c]=(short)Math.max(-32768,Math.min(32767,Math.round(plane[i])));
            }
            produced=count;
        });
        check(produced>0,"Corrupt AAC frame");
        return produced;
    }
}
