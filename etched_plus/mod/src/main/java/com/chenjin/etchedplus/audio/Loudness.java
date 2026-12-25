package com.chenjin.etchedplus.audio;

import java.nio.*;
import java.util.Arrays;
import javax.sound.sampled.AudioFormat;

/** BS.1770 integrated loudness and unweighted sample peak, after codec channel mapping. */
public final class Loudness {
    /** first/firstPeak: the first channel alone, counted as dual mono. Etched plays only that channel in the world. */
    public record Result(double lufs, double peak, double first, double firstPeak) {
        public Result(double lufs, double peak) { this(lufs,peak,lufs,peak); }
        public double gainDb(double target, double boost, boolean mono) {
            return mono ? gainDb(first,firstPeak,target,boost) : gainDb(target,boost);
        }
        public double gainDb(double target, double boost) { return gainDb(lufs,peak,target,boost); }
        private static double gainDb(double lufs, double peak, double target, double boost) {
            if (!Double.isFinite(lufs) || !(peak > 0)) return 0;
            return Math.max(-15, Math.min(Math.min(boost, target-lufs), -1-20*Math.log10(peak)));
        }
    }

    private static final double ABSOLUTE = Math.pow(10, (-70+.691)/10);
    private final int channels, rate;
    private final ByteOrder order;
    private final Weight left, right;
    private final Gate all = new Gate(), first = new Gate();
    private int hop;
    private long frames, next;

    public Loudness(AudioFormat format) {
        rate = Math.round(format.getSampleRate());
        channels = format.getChannels();
        if (!supports(format) || rate < 1000 || rate > 384000) throw new IllegalArgumentException("Unsupported PCM");
        order = format.isBigEndian() ? ByteOrder.BIG_ENDIAN : ByteOrder.LITTLE_ENDIAN;
        left = new Weight(rate);
        right = new Weight(rate);
        next = boundary(1);
    }

    public static boolean supports(AudioFormat f) {
        return f.getEncoding().equals(AudioFormat.Encoding.PCM_SIGNED) && f.getSampleSizeInBits()==16
                && (f.getChannels()==1 || f.getChannels()==2) && f.getFrameSize()==2*f.getChannels();
    }

    private long boundary(int index) { return (index*(long)rate+5)/10; }

    public void accept(ByteBuffer buffer) {
        buffer.order(order);
        while (buffer.remaining() >= 2*channels) {
            int sample = buffer.getShort();
            double e = square(left, sample);
            first.add(2*e, sample);
            all.add(e, sample);
            if (channels==2) {
                sample = buffer.getShort();
                all.add(square(right, sample), sample);
            }
            if (++frames==next) {
                hop++;
                long length = hop>=4 ? frames-boundary(hop-4) : 0;
                all.hop(hop, length);
                first.hop(hop, length);
                if (hop>72000) throw new IllegalArgumentException("Analysis exceeds two hours");
                next=boundary(hop+1);
            }
        }
    }

    private static double square(Weight weight, int sample) {
        double y=weight.filter(sample/32768.0);
        return y*y;
    }

    public double seconds() { return (double)frames/rate; }

    public Result finish() {
        return new Result(all.lufs(),all.peak/32768.0,first.lufs(),first.peak/32768.0);
    }

    private static final class Gate {
        final double[] hops = new double[4];
        double[] blocks = new double[1024];
        double energy;
        int count, peak;

        void add(double value, int sample) {
            energy += value;
            peak = Math.max(peak, Math.abs(sample));
        }

        void hop(int hop, long length) {
            hops[(hop-1) & 3] = energy;
            energy = 0;
            if (length==0) return;
            double block = (hops[0]+hops[1]+hops[2]+hops[3])/length;
            if (block > ABSOLUTE) {
                if (count==blocks.length) blocks=Arrays.copyOf(blocks,count*2);
                blocks[count++]=block;
            }
        }

        double lufs() {
            double sum=0;
            for (int i=0;i<count;i++) sum+=blocks[i];
            double gate=sum/(10.0*count);
            sum=0;
            int kept=0;
            for (int i=0;i<count;i++) if (blocks[i]>gate) {
                sum+=blocks[i];
                kept++;
            }
            return kept==0 ? Double.NEGATIVE_INFINITY : -.691+10*Math.log10(sum/kept);
        }
    }

    // Bilinear transform of the K shelf and RLB high pass. RLB numerator stays unscaled.
    private static final class Weight {
        final double b0,b1,b2,a1,a2,h1,h2;
        double s1,s2,t1,t2;

        Weight(int rate) {
            double v=Math.pow(10,3.999843853973347/20);
            double k=Math.tan(Math.PI*Math.min(1681.974450955533,rate*.499)/rate);
            double q=k/.7071752369554196, d=1+q+k*k;
            b0=(v+Math.pow(v,.4996667741545416)*q+k*k)/d;
            b1=2*(k*k-v)/d;
            b2=(v-Math.pow(v,.4996667741545416)*q+k*k)/d;
            a1=2*(k*k-1)/d;
            a2=(1-q+k*k)/d;
            k=Math.tan(Math.PI*38.13547087602444/rate);
            q=k/.5003270373238773;
            d=1+q+k*k;
            h1=2*(k*k-1)/d;
            h2=(1-q+k*k)/d;
        }

        double filter(double x) {
            double y=b0*x+s1;
            s1=b1*x-a1*y+s2;
            s2=b2*x-a2*y;
            double z=y+t1;
            t1=-2*y-h1*z+t2;
            t2=y-h2*z;
            return z;
        }
    }
}
