package com.chenjin.etchedplus;

import com.google.gson.JsonParser;
import java.io.IOException;
import java.net.Proxy;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.nio.file.attribute.FileTime;
import java.util.*;

/** Phase 16 pure-logic offline checks (unwired; lead wires into build.gradle). */
public final class PhaseSixteenCheck {
    private static void expectIO(IOAction action, String what) {
        try {
            action.run();
            throw new AssertionError("Expected IOException for " + what);
        } catch (IOException expected) {}
    }

    private interface IOAction { void run() throws IOException; }

    private static void checkDirectResponse() throws IOException {
        for (String type : new String[]{null, "audio/mpeg", ""})
            expectIO(() -> OnlineSource.verifyDirectResponse(204, type), "204 " + type);
        for (String bad : List.of("text/html", "text/html; charset=utf-8", " TEXT/HTML ; charset=UTF-8",
                "application/xhtml+xml", "Application/XHTML+XML;charset=utf-8")) {
            expectIO(() -> OnlineSource.verifyDirectResponse(200, bad), "200 " + bad);
            expectIO(() -> OnlineSource.verifyDirectResponse(206, bad), "206 " + bad);
        }
        for (String ok : new String[]{null, "", "   ", "audio/mpeg", "audio/ogg; codecs=opus",
                "video/mp4", "video/webm", "application/octet-stream", "text/plain", "text/html5"}) {
            OnlineSource.verifyDirectResponse(200, ok);
            OnlineSource.verifyDirectResponse(206, ok);
        }
    }

    private static void checkStopWhenIdle() {
        OnlineSource.stop();
        OnlineSource.stop();
    }

    private static void checkPelletRecipe() throws Exception {
        Path recipe = Path.of("src/main/resources/data/etched_plus/recipes/vinyl_pellets.json");
        var result = JsonParser.parseString(Files.readString(recipe)).getAsJsonObject().getAsJsonObject("result");
        assert result.get("item").getAsString().equals("etched_plus:vinyl_pellets");
        assert result.get("count").getAsInt() == 2;
        assert !result.has("nbt");
    }

    private static void checkPublish(Path root) throws IOException {
        Path dir = Files.createDirectories(root.resolve("bin"));
        Path tmp = Files.createTempFile(dir, "download-", ".tmp");
        Path target = dir.resolve("yt-dlp-test");
        byte[] first = "binary-v1".getBytes(StandardCharsets.UTF_8);
        Files.write(tmp, first);
        boolean exec = tmp.toFile().setExecutable(true, true);
        AudioFiles.publish(tmp, target);
        assert Files.notExists(tmp) && Files.exists(target);
        assert Arrays.equals(Files.readAllBytes(target), first);
        assert !exec || Files.isExecutable(target);

        Path next = Files.createTempFile(dir, "download-", ".tmp");
        byte[] second = "binary-v2".getBytes(StandardCharsets.UTF_8);
        Files.write(next, second);
        exec = next.toFile().setExecutable(true, true);
        AudioFiles.publish(next, target);
        assert Files.notExists(next) && Arrays.equals(Files.readAllBytes(target), second);
        assert !exec || Files.isExecutable(target);
    }

    private static void checkDedupAndPlusSource(Path root) throws Exception {
        Path sample = Path.of("src/smoke/resources/native.mp3").toAbsolutePath();
        byte[] expected = Files.readAllBytes(sample);
        var store = new AudioStore(Files.createDirectories(root.resolve("audio")));
        var previous = EtchedPlus.store;
        try {
            var entry = store.add(sample, "one", AudioFiles.MAX).join();
            Path target = store.file(entry);
            FileTime initial = Files.getLastModifiedTime(target);
            Thread.sleep(50);

            // Intact file must not be overwritten during dedup (with or without source alias).
            var dup = store.add(sample, "dup", AudioFiles.MAX).join();
            assert dup.hash().equals(entry.hash());
            assert Files.getLastModifiedTime(target).equals(initial) : "Intact file should not be republished";
            var src = new AudioStore.Source("yt:test1234567", "https://www.youtube.com/watch?v=test1234567", "t", "a");
            var aliased = store.add(sample, "dup-src", AudioFiles.MAX, src).join();
            assert aliased.hash().equals(entry.hash()) && aliased.sources().containsKey(src.sourceId());
            assert Files.getLastModifiedTime(target).equals(initial) : "Intact file should not be republished on alias";

            // Missing file must be repaired.
            Files.delete(target);
            assert store.add(sample, "repair-missing", AudioFiles.MAX).join().hash().equals(entry.hash());
            assert Files.exists(target) && Arrays.equals(Files.readAllBytes(target), expected);

            // Wrong-size file must be repaired.
            Files.write(target, new byte[]{1, 2, 3});
            assert store.add(sample, "repair-size", AudioFiles.MAX).join().hash().equals(entry.hash());
            assert Files.size(target) == entry.size() && Arrays.equals(Files.readAllBytes(target), expected);

            // Direct PlusSource resolution sees deletions immediately without DATA_CACHE.
            String url = PlusSource.url(entry.hash(), entry.ext());
            assert PlusSource.matches(url)
                    && PlusSource.matches(PlusSource.PREFIX + entry.hash().toUpperCase(Locale.ROOT)
                            + "." + entry.ext().toUpperCase(Locale.ROOT));
            var source = new PlusSource();
            EtchedPlus.store = store;
            assert source.resolveTracks(url, null, Proxy.NO_PROXY).size() == 1;
            assert store.delete(entry.hash()).join();
            try {
                source.resolveTracks(url, null, Proxy.NO_PROXY);
                throw new AssertionError("Deleted PlusSource URL must fail immediately");
            } catch (IOException ex) {
                assert Network.UNAVAILABLE.equals(ex.getMessage()) : ex.getMessage();
            }
            EtchedPlus.store = null;
            expectIO(() -> source.resolveTracks(url, null, Proxy.NO_PROXY), "null store");
        } finally {
            EtchedPlus.store = previous;
            store.stop();
        }
    }

    private static void deleteTree(Path root) throws IOException {
        if (!Files.exists(root)) return;
        try (var walk = Files.walk(root)) {
            walk.sorted(Comparator.reverseOrder()).forEach(p -> {
                try { Files.deleteIfExists(p); } catch (IOException ignored) {}
            });
        }
    }

    public static void main(String[] args) throws Exception {
        checkDirectResponse();
        checkStopWhenIdle();
        checkPelletRecipe();
        Path root = Files.createTempDirectory(Files.createDirectories(Path.of("build/checks").toAbsolutePath()),
                "phase16-");
        try {
            checkPublish(root);
            checkDedupAndPlusSource(root);
        } finally {
            deleteTree(root);
        }
        System.out.println("Phase 16 offline checks passed");
    }
}
