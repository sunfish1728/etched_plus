package com.chenjin.etchedplus;

import com.chenjin.etchedplus.client.CacheCheck;
import java.io.*;
import java.nio.file.*;
import java.util.concurrent.CompletionException;

public final class PhaseOneCheck {
    public static void main(String[] args) throws Exception {
        Path root = Files.createTempDirectory(Files.createDirectories(Path.of("build/checks").toAbsolutePath()), "audio-");
        Path dir = root.resolve("audio");
        AudioStore store = new AudioStore(dir);
        Path input = Files.copy(Path.of("src/smoke/resources/native.mp3"), root.resolve("Example track.bin"));
        var one = store.add(input, "Title", Files.size(input));
        var two = store.add(input, "Other", Files.size(input));
        var e = one.join();
        assert e.equals(two.join()) && store.snapshot().size() == 1;
        assert e.ext().equals("mp3") && e.title().equals("Title");
        assert e.hash().equals("933781dfe4596a43ecf7058e30a6a603497d0faad8fb927029df51e02097a430");
        String abc = "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad";
        assert Files.mismatch(store.file(e),input)==-1;
        try {
            store.add(Path.of("src/smoke/resources/vorbis.ogg").toAbsolutePath(), "", Files.size(input)).join();
            throw new AssertionError("Capacity ignored");
        } catch (CompletionException expected) { assert expected.getCause() instanceof IOException; }
        assert new AudioStore(dir).request(e.hash()).join().lastRequestedTime() > 0;
        assert Files.readString(dir.resolve("index.json")).contains(e.hash());
        try (var a = new AudioChunk.Assembly(root, 7, abc, 3)) {
            assert !a.append(new AudioChunk(7, abc, 3, 0, new byte[]{97}));
            assert a.append(new AudioChunk(7, abc, 3, 1, new byte[]{98,99}));
            a.publish(root.resolve("joined"));
        }
        assert Files.readString(root.resolve("joined")).equals("abc");
        for (var bad : new AudioChunk[]{
                new AudioChunk(7, abc, 3, 1, new byte[]{97}),
                new AudioChunk(7, abc, 4, 0, new byte[]{97}),
                new AudioChunk(7, abc, 3, 0, new byte[]{97,98,98})}) {
            try (var a = new AudioChunk.Assembly(root, 7, abc, 3)) {
                try { a.append(bad); throw new AssertionError("Accepted invalid chunk"); }
                catch (IOException expected) {}
                try { a.publish(root.resolve("bad")); throw new AssertionError("Published invalid chunk"); }
                catch (IOException expected) {}
            }
        }
        CacheCheck.run(root.resolve("cache"), abc+".mp3");
        System.out.println("Phase 1 store, assembly, cache and local URL checks passed");
    }
}
