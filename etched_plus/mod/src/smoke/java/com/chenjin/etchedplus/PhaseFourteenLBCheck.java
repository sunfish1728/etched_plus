package com.chenjin.etchedplus;

import com.chenjin.etchedplus.audio.AudioFormatSniffer;
import com.chenjin.etchedplus.client.RecordGain;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.sounds.SoundSource;
import java.io.*;
import java.lang.reflect.Proxy;
import java.net.URL;
import java.nio.file.*;
import java.util.*;
import static com.chenjin.etchedplus.audio.AudioFormatSniffer.Format.*;

public final class PhaseFourteenLBCheck {
    private static final Path RES = Path.of("src/smoke/resources");

    public static void main(String[] args) throws Exception {
        Path work = Files.createTempDirectory(Files.createDirectories(Path.of("build/checks")), "phase14lb-").toAbsolutePath();
        checkL03(work);
        checkL04();
        checkL07(work);
        System.out.println("Phase 14 LB checks passed");
    }

    private static void checkL03(Path work) throws Exception {
        // Valid fixtures still pass bounded decode probe.
        for (String name : List.of("tail.m4a", "dash.mp4", "opus.ogg", "surround.ogg", "lossless.flac", "mono.aifc")) {
            var r = AudioFormatSniffer.sniff(RES.resolve(name));
            assert r.supported() : name + " rejected: " + r;
        }
        // Unknown signature is distinguished and still mentions unsupported.
        var unknown = AudioFormatSniffer.sniff(new ByteArrayInputStream("not an audio file at all!!".getBytes()));
        assert unknown.format() == UNSUPPORTED && unknown.reason().contains("Unknown") && unknown.reason().contains("unsupported") : unknown;

        // Truncated MP4 fails at sniff time instead of waiting until playback.
        byte[] m4a = Files.readAllBytes(RES.resolve("tail.m4a"));
        Path truncated = Files.write(work.resolve("trunc.m4a"), Arrays.copyOf(m4a, m4a.length / 2));
        var badMp4 = AudioFormatSniffer.sniff(truncated);
        assert badMp4.format() == UNSUPPORTED : badMp4;

        // Invalid Opus channel mapping byte in surround.ogg fails at sniff time.
        byte[] ogg = Files.readAllBytes(RES.resolve("surround.ogg"));
        int head = indexOf(ogg, "OpusHead".getBytes(java.nio.charset.StandardCharsets.US_ASCII));
        assert head >= 0;
        ogg[head + 21] = 99; // invalid channel map index (neither < streams+coupled nor 255)
        Path badOpus = Files.write(work.resolve("badmap.ogg"), ogg);
        var badOgg = AudioFormatSniffer.sniff(badOpus);
        assert badOgg.format() == UNSUPPORTED : badOgg;
    }

    private static void checkL04() {
        SoundInstance disc = fake(SoundSource.RECORDS, "music_disc.cat");
        SoundInstance other = fake(SoundSource.MASTER, "ui.button.click");
        RecordGain.push(RecordGain.KIND_PLAY, disc);
        RecordGain.push(RecordGain.KIND_VOLUME, other); // simulate leaked nested frame
        // Popping an unknown call must not disturb the stack.
        RecordGain.pop(RecordGain.KIND_VOLUME, disc);
        // Scale for non-RECORDS is always untouched.
        assert RecordGain.scale(0.75f, SoundSource.MASTER) == 0.75f;
        // Popping the outer PLAY frame unwinds the leaked inner VOLUME frame cleanly.
        RecordGain.pop(RecordGain.KIND_PLAY, disc);
        assert RecordGain.scale(0.5f, SoundSource.RECORDS) == 0.5f;
    }

    private static void checkL07(Path work) throws Exception {
        Path dir = Files.createDirectories(work.resolve("store"));
        Path otherDir = Files.createDirectories(work.resolve("other"));
        assert !AudioFiles.isRedirectedDir(dir);

        Path sample = dir.resolve("sample.bin");
        byte[] data = "hello audio".getBytes(java.nio.charset.StandardCharsets.UTF_8);
        Files.write(sample, data);
        Path realDir = dir.toRealPath();
        try (var in = AudioFiles.openVerified(realDir, sample, data.length)) {
            assert Arrays.equals(in.readAllBytes(), data);
        }
        expectIO(() -> AudioFiles.openVerified(realDir, sample, data.length + 1).close(), "wrong size");
        expectIO(() -> AudioFiles.openVerified(otherDir.toRealPath(), sample, data.length).close(), "escaped dir");

        var localUrlOf = Class.forName("com.chenjin.etchedplus.client.LocalUrl").getDeclaredMethod("of", Path.class);
        localUrlOf.setAccessible(true);
        var url = (URL) localUrlOf.invoke(null, sample);
        try (var in = url.openStream()) {
            assert Arrays.equals(in.readAllBytes(), data);
        }
        Files.write(sample, "changed size payload".getBytes(java.nio.charset.StandardCharsets.UTF_8));
        expectIO(() -> url.openStream().close(), "local url size change");

        var store = new AudioStore(Files.createDirectories(work.resolve("audio")));
        var entry = store.add(RES.resolve("native.mp3").toAbsolutePath(), "Test", AudioFiles.MAX).join();
        try (var in = store.openStream(entry)) {
            assert in.readAllBytes().length == entry.size();
        }
    }

    private static int indexOf(byte[] haystack, byte[] needle) {
        outer:
        for (int i = 0; i <= haystack.length - needle.length; i++) {
            for (int j = 0; j < needle.length; j++)
                if (haystack[i + j] != needle[j]) continue outer;
            return i;
        }
        return -1;
    }

    private interface IOAction { void run() throws IOException; }
    private static void expectIO(IOAction action, String what) {
        try {
            action.run();
            throw new AssertionError("Expected IOException for " + what);
        } catch (IOException expected) { }
    }

    private static SoundInstance fake(SoundSource src, String path) {
        // Proxy.newProxyInstance would initialise SoundManager (needs bootstrapped registries);
        // allocate a plain instance instead. Only object identity matters for the stack check.
        try {
            var f = sun.misc.Unsafe.class.getDeclaredField("theUnsafe");
            f.setAccessible(true);
            var u = (sun.misc.Unsafe) f.get(null);
            return (SoundInstance) u.allocateInstance(net.minecraft.client.resources.sounds.SimpleSoundInstance.class);
        } catch (ReflectiveOperationException e) { throw new AssertionError(e); }
    }
}
