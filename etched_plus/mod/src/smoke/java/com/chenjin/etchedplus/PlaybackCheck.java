package com.chenjin.etchedplus;

import com.chenjin.etchedplus.audio.PcmDecoder;
import com.chenjin.etchedplus.client.DecodedStream;
import com.chenjin.etchedplus.shadow.concentus.OpusDecoder;
import com.sun.management.ThreadMXBean;
import java.io.*;
import java.lang.management.ManagementFactory;
import java.nio.*;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;

public final class PlaybackCheck {
    private static final ThreadMXBean BEAN = (ThreadMXBean) ManagementFactory.getThreadMXBean();

    private record Result(String hash, long allocated, long cpu, double seconds) {}

    // Include startup PCM in the hash. Time only subsequent reads, excluding
    // decoder construction, lazy initialization, and digest updates.
    private static Result play(Path data, boolean measure) throws Exception {
        var digest = MessageDigest.getInstance("SHA-256");
        var input = new FileInputStream(data.toFile());
        try (var stream = new DecodedStream(input, PcmDecoder.open(input), false)) {
            var format = stream.getFormat();
            ByteBuffer first = stream.read(8192);
            digest.update(first);
            long id = Thread.currentThread().getId();
            long start = BEAN.getThreadAllocatedBytes(id);
            long cpu = BEAN.getCurrentThreadCpuTime();
            int bytes = 0;
            while (true) {
                ByteBuffer block = stream.read(32768);
                if (!block.hasRemaining()) break;
                bytes += block.remaining();
                if (!measure) digest.update(block);
            }
            long elapsed = BEAN.getCurrentThreadCpuTime() - cpu;
            long allocated = BEAN.getThreadAllocatedBytes(id) - start;
            double seconds = bytes / (format.getSampleRate() * format.getFrameSize());
            return new Result(measure ? null : HexFormat.of().formatHex(digest.digest()), allocated, elapsed, seconds);
        }
    }

    // First libopus packets of synthetic tones (777 and 1999 radians/s).
    // Config 9-11 SILK, 15 hybrid, 28-31 CELT. Switch sizes and modes on one decoder.
    private static String edges(int channels) throws Exception {
        String[] packets = {
            "SIJchhaQ6Tx8GIh7xvo1PTECYwPOnfPXdgk8C2BgIdJ4T3pMIjv7LgZhYXNVzIoq+k/m21Phz7kU6dcIj3GA", // 20 ms, TOC config 9
            "UMEBQwtIi36sKnGTbjPzfFlhBTMMrUiH6suqNpnMRXw7Qf7Tt0ZrKYTggN58nQqlIQtq9s7Vc1fLwNSJp+rC88bG4PAafc5UcbtSSeg2MIuSkGVxFD5JCHDck8J9j0iOk8yTs2CcXPAftfIc8jmuKtWufL6aW7Q=", // 40 ms, TOC config 10
            "WOCAlkWkRcIIRkB3q84duLJsmD+aoyx0U879di2kG6K6C57t0OvsQMIgZcOVOslXtBzTssq7S1qT9i3vEeqzhBh/w6DeeF2kqmaLtnIrpncrap8GjV2IwQBr02hevPjyf8V5DmySmt1M0OBQYnKO1NxDj5gNYWBRkAwTI1W7btYc5XRU7WEGqT4zybrNFmOd+1zbGYMim/MHiYhB+8oxI5rC", // 60 ms, TOC config 11
            "8H3rN/OFSx3Kd66pd8l/zdKrafhPKYI9Rp3TofGfdLO50d69yJOR09zSHrIKAj5t6RU=", // 10 ms, TOC config 30
            "eIHVkN6c5llOlC0MlLqqFDFuEZco1fCI7QmR1HbnjpzzXFeQ1xp2ea6wa/jFvzszkB+6gxy+nauuJcH7z/Obzlxi2duXXtchWKzN/fJhokbAnYe4iszjJ5K3c94dNrD8ajCeu3hfbIzK0ZqD", // 20 ms, TOC config 15
            "4IpRdFvRarGtXSVbEg6CZmap840pjW0tvz4HDrN5FlRlyiK+WZxgurBUHcLEYA==", // 2.5 ms, TOC config 28
            "6Ip8uWSKeDRhJp7FTEITzqprSJ2YI9oNuHeRGBjGDoucnm3W2wRkiwqeqxhSOZGlqniKAAAAAAAAAAAAAQzYkU4UmUNoJaVVEW9l6q+eLdFmJfCwk9CwwTRcDz6h9ck30FHjx7KBr8jg", // 5 ms, TOC config 29
            "8H3rN/OFSx6EAlmD8u9t8REeuvup3HAhwFexs1sEDKWOHSH4yDlh+fame9+q3pG54G1R3ZhFODoUDi9hbELceAn4TGZOh66FT68h0t/2DX2JBANUXRTRmMVAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAD98pUz4QhpPBiuocsXUOW2tWwQZ/gohz6Ihz6bqny3qkS3YvUZHUqbhQTHGrkOqgYu/NpRNwg/ThWAQKMsfWgRQkPV/+jVnTKuwTUlv7ER1RKXZES7P3gmZ0kV6eu+uUnNGJSZc8efJ9hvdBRU", // 10 ms, TOC config 30
            "+H3OyQp0sT85anuq3yh6W+HGbvQIHo84KQGNS30CKerfq+DSSAZyxGIKfKXsEJ0EmD2QxezzvxSHn7DCQn/depXdNW9eM6TNu3ULj0I04jXKGxfVJquKVxK/iqJx1EcnySste0NQ5bwmcpmHffP7vg5kWjkAC6a2BBA5nX93c83zYy1JHMBLYX4zuLsTJIT1t2n+z6r+G004r0BrrgYJR4w14v30Lm5IxBqkEeKPDiG++EdmfAZkhHwPzZCdQsNt4j0whWVquEvx8gcqFkzxOWHU+nGUQucOqUMG/2NN/AYvAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAC87lUz4QhpPBiXUOWLqHLDB6co7sFBg9OUd2Cg2tWwQZ/gtEOfQiHPoVux6HGiuK3YljjRXGt2JbdU+XeqRK7sXqGR1Khll+M3vTPC/L0yfopxqfIdKgYXxt6I2eirhtc/IM5yZQBMsAKBwhTk+YK35wzFAwtRqQGLDGhoUcBLKT9mvHti3zTDm4eo1yXp9IX57r83oqwglOdhyTonqyfXcCw2XadfXRs=", // 20 ms, TOC config 31
            "SIKJY96c3wWZJlx5R0j8I3U2y2jt0RGbYzn3g7CEDtKQAahKnqNkTwfj", // 20 ms, TOC config 9
            "VMFF4aCl3Oer+xWwKuwMfO53siy3BM0MDocrfWblG+SbExbLZfFEQIDebF3k0Dl5/Fm9esFOgw930S616QqU2P9K/T4Q++AOndySOEHtQo00pWDORvJdn7R3tx+zMsz78Goh+HB9Ms5bEtXuj5Wx37ajw/F7DofrUs6fdoFP1wsJ", // 40 ms, TOC config 10
            "XO5RZblEzq2r+xUn4icoDYLIYtBqxAf6sfcbiCEmXLTbkTR5omnFHZGmFu2NvXXct94/ZHQdc7VA8QSUrODR8CUnK6D7ZCsJjmU/3XFTuGnNS4kGgKr6ShMK/yX1NMK+JEtk7XAYRENCBwnYrwLyi7JS0Nr0+K0TJpHrPZcWt07ingoTB7vXuBrJJ42eKiEwj+EpYWLAAFRSdNYaBFbPs1EAnEqf1RfPpQnx+glZ+uOri+iFPN9ZZ3Ucgua5uDpUGK5FdWn35jQTixYpGZR7qgXHCuiSzcja/Ax4YPym2uwMgdBV7aA=", // 60 ms, TOC config 11
            "9H3QsLmTW5aoWLUFY3t68+KY/lekE7g0/c1uirifDmPET3c0h3aP7IzxjQ==", // 10 ms, TOC config 30
            "fKUTEHfQeQhYfxB3+dLkVFPHXpsY+vTOM9hHNwy2Zevolmcpu4I/QvbVGEaVeQ1CFyMyDNmhQxcrHbxGNaEyvL8JuMUNJDrPdGqygk31M4lQdQ==", // 20 ms, TOC config 15
            "5Hw9giWEEhT2pDYyP4UlDmxDE0UUX6cf0040jSvs02845Dwfgv8DOkkt", // 2.5 ms, TOC config 28
            "7IqfwZohAOxMPQxPOEDO7zRlAWaTjfZ0XISDti1lHWnE/aEdLvR3eRTn51/UtH2s+9D+s9ZM2MzteMKAdmFpVURb2Xs2Scg/fYnjM/BBCaL7twXBP9RnxiSWEgk11eIvImsDcLVA", // 5 ms, TOC config 29
            "9H3sx11xvmVuWtdCFVEFUkTtH/KBge33KAn90WBG22GyufikPZaZxf/zItfrqcPVi98+UKzOPPLR6HRKoNvtkrIOANi0+5kB0BeZa8ETY7YcvvEqDsHn5A5QSW8Va/dgZu37q7xwcn1bsEAAa3jzDMNUz4QjSeDF1Dll1DltrVsIMzO0Q59EQ59N1T5b1SJV8V/sjqVFwcMKS5ZzqgZTRYLFtuB8lpqMwufE16sMcBn9GrMf5u8KVhf2PKGUx7kCGVBo0rjhdHlzhoVL6kJWHzkJ5fA/PuZ7F+6s0JI=", // 10 ms, TOC config 30
            "/H3ZbUBAygdhULXZ0K2Eauqc0Bm0mmf8oR0nnPxViWdmp+HgCXokHi1quiULJ7OUpLfCDH7QIQI3qXwlS602vnVa8izLs7OIqYrG79NpcLcS2b9wO1+gGoSAbbeSxkMu/vO7nhQv4IKWaPE3xWN1qmOJmt6F3CcwooMc737I3EehYGztNlOGWXk+LxIik6XibYiS1RQdS0Z+O5nZsgIDawnvECE0WXTfUYlTVSvo1VZMrxFBTf3TySQYq48H5tXSsgRPRwYXveLAYj1q4YDu+MukutxYR6kHc3A+R6U+s3E+T0oW0Y47Wnwm8LzP+QAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAATUQb3pz0z4QhpPBiXUOWLqHLG1q2CDMztIhz6EQ59DdU+VeqRKr4r/MjqVBMh3plbPeF+n6Jx/HkOlQMMOi5xsq4bXPyDEzAMATKUFfN/J8ZL6P5mgSX9EGNOhROqO4PPmGu4SnWn/vd2pCQx6LdNAo7cX2AINVlsK1I8WpoGWqGG7ekgUKL5NcboSGsH2YEdyHiK2voTh/mBo/H3o9h686GY=", // 20 ms, TOC config 31
        };
        var decoder = new OpusDecoder(48000, channels);
        var hash = MessageDigest.getInstance("SHA-256");
        short[] pcm = new short[5760 * channels];
        for (int pass = 0; pass < 2; pass++) {
            for (String encoded : packets) {
                byte[] packet = Base64.getDecoder().decode(encoded);
                int count = decoder.decode(packet, 0, packet.length, pcm, 0, 5760, false);
                update(hash, pcm, count, channels);
                int lost = decoder.decode(null, 0, 0, pcm, 0, count, false);
                update(hash, pcm, lost, channels);
            }
            try {
                decoder.decode(new byte[]{(byte) 0xff, 0}, 0, 2, pcm, 0, 5760, false);
                throw new AssertionError("accepted zero-frame packet");
            } catch (com.chenjin.etchedplus.shadow.concentus.OpusException expected) {
                hash.update(expected.getMessage().getBytes(java.nio.charset.StandardCharsets.UTF_8));
            }
        }
        return HexFormat.of().formatHex(hash.digest());
    }

    private static void update(MessageDigest hash, short[] pcm, int frames, int channels) {
        if (frames <= 0) throw new AssertionError("no PCM");
        hash.update((byte) frames);
        hash.update((byte) (frames >> 8));
        for (int i = 0; i < frames * channels; i++) {
            hash.update((byte) pcm[i]);
            hash.update((byte) (pcm[i] >> 8));
        }
    }

    private record Sample(String name, String hash, int ceiling) {
        Path path() { return Path.of("src/smoke/resources", name); }

        void verify() throws Exception {
            if (!hash.equals(play(path(), false).hash())) throw new AssertionError(name);
        }

        void benchmark() throws Exception {
            for (int i = 0; i < 4; i++) play(path(), true);
            long allocated = 0, cpu = 0;
            double seconds = 0;
            for (int i = 0; i < 10; i++) {
                Result result = play(path(), true);
                allocated += result.allocated();
                cpu += result.cpu();
                seconds += result.seconds();
            }
            double rate = allocated / seconds;
            System.out.printf(Locale.ROOT, "%s %.0f heap B/s, %.2f CPU ms/s%n", name, rate, cpu / seconds / 1e6);
            if (!(rate <= ceiling)) throw new AssertionError(name + " exceeds " + ceiling + " B/s");
        }
    }

    public static void main(String[] args) throws Exception {
        var config = com.electronwill.nightconfig.core.CommentedConfig.inMemory();
        Config.CLIENT.correct(config);
        Config.CLIENT.acceptConfig(config);
        if (!BEAN.isThreadAllocatedMemoryEnabled()) BEAN.setThreadAllocatedMemoryEnabled(true);
        if (!BEAN.isThreadCpuTimeEnabled()) BEAN.setThreadCpuTimeEnabled(true);
        // SHA-256 of all PCM bytes on little-endian Java 17 before the codec overlay.
        List<Sample> samples = List.of(
                new Sample("opus.webm", "c8c268853902abe05be746935ef0a3863a3792ec55bad1ed19cb514e826689f3", 300000),
                new Sample("opus.ogg", "185e345c4a947b56369a999bd99222530040e88eb149211af9e8b19e331f1b2a", 300000),
                new Sample("surround.ogg", "b4f46c9a01fe23a78c9bb79a53bb080329be89ddf4b8787d85a9437e3c809d25", 1150000),
                new Sample("fast.m4a", "52a5436a586d3b3c65bf4310e340533fb922219a6b48ce90d42425e3aa88ef84", 150000),
                new Sample("tail.m4a", "fadbcc17a559f933cad5113fcffbc9a8fed619d58b7a71ab8ce22dad52abdf25", 120000),
                new Sample("dash.mp4", "86931d1032a53928ecc1ad97b44478a4a249d390b99079a45f8b61cbfe696bd7", 150000),
                new Sample("surround.m4a", "0c028e2a9e580aee395cbfc2873dfa6d1b9e174cefafb531e84b5f815db45aaa", 240000),
                new Sample("high.flac", "dd5035e9806a16ec47485cddd7ddb0f60a9526597b86a14880b178df280aae28", 30000),
                new Sample("lossless.flac", "1c3a21142e00117cf8c49670046e5e3ae97f68ff1bf633ad7b4e2fe73c798538", 30000),
                new Sample("surround.flac", "01331a16b71ed1e0cd4dbe74672151159cab46d0715fd123a56c78482211fe93", 30000),
                new Sample("mono.aifc", "f1676f2fa0ed6c09d9fb03fcac8c16e24ebdcb746f723cec49bc19dfee52dda2", 30000),
                new Sample("pcm.aiff", "c7b9746adcc376540f06a5d48518fd1f5f47142a56909dc77e0920ada969e5af", 30000));
        // JAAD's PNS generator is process-wide. Verify in a fixed order before
        // any benchmarks can advance its state.
        for (Sample sample : samples) sample.verify();
        for (Sample sample : samples) sample.benchmark();
        for (String name : List.of("native.mp3", "native.wav", "vorbis.ogg")) {
            try (var in = Files.newInputStream(Path.of("src/smoke/resources", name));
                 var buffered = new BufferedInputStream(in)) {
                if (PcmDecoder.select(in, buffered) != null) throw new AssertionError(name);
            }
        }
        if (!edges(1).equals("51dceadbb2b3ca38a67cc31828483b3d38135d81505a8eaf3b2a72a52adf8f91")
                || !edges(2).equals("cfd593556daa45b84dda67e327148040bf64d08fc2b63060339833b0579cb4c5"))
            throw new AssertionError("Opus packet sequence changed");

        var pool = java.util.concurrent.Executors.newFixedThreadPool(2);
        try {
            var barrier = new java.util.concurrent.CyclicBarrier(2);
            var tasks = new ArrayList<java.util.concurrent.Future<Void>>();
            for (Sample sample : samples.subList(0, 2)) {
                tasks.add(pool.submit(() -> {
                    barrier.await();
                    for (int i = 0; i < 4; i++) sample.verify();
                    return null;
                }));
            }
            for (var task : tasks) task.get();
        } finally {
            pool.shutdownNow();
        }
    }
}
