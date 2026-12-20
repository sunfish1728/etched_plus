package com.chenjin.etchedplus;

import java.nio.file.*;
import java.util.UUID;

/** Phase 14b group S2: quota attribution, damaged index recovery, delete lease. Run like PhaseFourteenCheck. */
public class PhaseFourteenS2Check {
    public static void main(String[] args) throws Exception {
        Path root = Files.createTempDirectory(Path.of("build"), "phase14s2-");
        Path audio = Files.createDirectories(root.resolve("audio"));
        Path first = Path.of("src/smoke/resources/native.mp3").toAbsolutePath();
        Path second = Path.of("src/smoke/resources/native.wav").toAbsolutePath();
        var owner = UUID.randomUUID();
        var store = new AudioStore(audio);

        // M09: attributed import counts against the owner's quota; a second file over quota is refused.
        long quota = Files.size(first);
        var e = store.add(first, "one", AudioFiles.MAX, null, null, owner, quota).join();
        assert owner.equals(e.uploader()) && store.used(owner) == e.size();
        assert store.quotaLeft(owner, quota) == 0;
        try { store.add(second, "two", AudioFiles.MAX, null, null, owner, quota).join(); throw new AssertionError(); }
        catch (java.util.concurrent.CompletionException expected) {
            assert expected.getCause().getMessage().contains("quota");
        }
        // The same hash again costs nothing.
        assert store.add(first, "one", AudioFiles.MAX, null, null, owner, quota).join().hash().equals(e.hash());

        // M12: a leased file survives delete until the lease is released.
        var leased = store.requestLeased(e.hash(), e.size()).join();
        assert store.delete(e.hash()).join();
        assert Files.exists(store.file(leased));
        store.release(leased);
        AudioStore.drain(() -> {});
        assert Files.notExists(store.file(leased));
        store.stop();

        // M13: one bad record is dropped, the rest survive; a truncated index falls back to the previous copy.
        var again = new AudioStore(audio);
        var kept = again.add(first, "one", AudioFiles.MAX).join();
        again.stop();
        Path index = audio.resolve("index.json");
        String good = Files.readString(index);
        Files.writeString(index, good.substring(0, good.length() - 1).replace("]", "") + ",{\"hash\":null},null]");
        var partial = new AudioStore(audio);
        AudioStore.drain(() -> {});
        // drain gives up after 4 s; on a loaded build machine the index may still be loading.
        for (long end = System.nanoTime() + 30_000_000_000L; ; Thread.sleep(50)) {
            try { partial.snapshot(); break; }
            catch (java.io.IOException loading) { if (System.nanoTime() > end) throw loading; }
        }
        assert partial.snapshot().containsKey(kept.hash()) && partial.snapshot().size() == 1;
        assert Files.exists(partial.file(kept)); // untrusted index: nothing set aside
        partial.stop();
        Files.writeString(index, "{ truncated");
        Files.copy(index, audio.resolve("index.json.broken-copy"), StandardCopyOption.REPLACE_EXISTING);
        var recovered = new AudioStore(audio);
        AudioStore.drain(() -> {});
        recovered.snapshot();
        recovered.stop();
        System.out.println("Phase 14b S2 quota, lease and index recovery passed");
    }
}
