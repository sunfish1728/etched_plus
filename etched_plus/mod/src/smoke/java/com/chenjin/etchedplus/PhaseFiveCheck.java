package com.chenjin.etchedplus;

import com.chenjin.etchedplus.client.WindowCheck;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;

public final class PhaseFiveCheck {
    private static long deadline() { return System.nanoTime()+TimeUnit.SECONDS.toNanos(5); }

    private static String attempt(ImportQueue q, UUID owner, long until) throws InterruptedException {
        try (var t = q.acquire(owner,until,()->true)) {
            assert t.deadline==until;
            return "ok";
        } catch (OnlineMedia.Failure ex) { return ex.key; }
    }

    private static void waitQueued(ImportQueue q) throws InterruptedException {
        long until = deadline();
        while (q.queued()==0 && System.nanoTime()<until) Thread.sleep(2);
        assert q.queued()==1;
    }

    private static void queue() throws Exception {
        var q = new ImportQueue(1,1);
        var first = UUID.randomUUID();
        var second = UUID.randomUUID();
        var pool = Executors.newFixedThreadPool(2);
        try (var active = q.acquire(first,deadline(),()->true)) {
            var old = pool.submit(()->attempt(q,second,deadline()));
            waitQueued(q);
            assert attempt(q,UUID.randomUUID(),deadline()).equals("busy");
            var replacement = pool.submit(()->attempt(q,second,deadline()));
            assert old.get(2,TimeUnit.SECONDS).equals("cancelled");
            waitQueued(q);
            q.cancel(second);
            assert replacement.get(2,TimeUnit.SECONDS).equals("cancelled");
            assert attempt(q,second,System.nanoTime()+TimeUnit.MILLISECONDS.toNanos(80)).equals("timeout");
            assert q.queued()==0;
            var next = pool.submit(()->attempt(q,first,deadline()));
            waitQueued(q);
            assert active.cancelled && !next.isDone();
            active.close();
            assert next.get(2,TimeUnit.SECONDS).equals("ok");
            try (var ticket = q.acquire(first,System.nanoTime()+TimeUnit.MILLISECONDS.toNanos(80),()->true)) {
                var update = new CompletableFuture<Void>();
                try { ticket.awaitBinary(update); throw new AssertionError("Update wait exceeded deadline"); }
                catch (OnlineMedia.Failure ex) { assert ex.key.equals("timeout") && update.isCancelled(); }
            }
            try (var ticket = q.acquire(second,deadline(),()->true)) {
                var update = new CompletableFuture<Void>();
                var result = pool.submit(()->{
                    try { ticket.awaitBinary(update); return "ok"; }
                    catch (OnlineMedia.Failure ex) { return ex.key; }
                });
                q.stop();
                assert result.get(2,TimeUnit.SECONDS).equals("cancelled") && update.isCancelled();
            }
        } finally { q.stop(); pool.shutdownNow(); }
    }

    private static void downloads() throws Exception {
        var io = new ScheduledThreadPoolExecutor(1);
        var permits = new Semaphore(1);
        try {
            var lane = new Network.Lane(null, io, permits, TimeUnit.MINUTES.toNanos(30));
            var t = lane.acquire(7);
            assert permits.availablePermits()==0;
            var closed = new CountDownLatch(1);
            io.submit(() -> {
                t.input = new ByteArrayInputStream(new byte[1]) {
                    @Override public void close() { closed.countDown(); }
                };
                lane.queue.add(t);
            }).get();
            lane.cancel(7);
            lane.cancel(7);
            io.submit(()->{}).get();
            assert closed.getCount()==0 && lane.queue.isEmpty() && t.timer.isCancelled();
            assert permits.availablePermits()==1 && lane.pending.isEmpty();
            io.submit(t::finish).get();
            assert permits.availablePermits()==1;
            var replacement = lane.acquire(7);
            io.submit(() -> { assert !t.active(); t.finish(); }).get();
            assert permits.availablePermits()==0 && lane.pending.get(7L)==replacement;
            lane.cancel(7);
            io.submit(()->{}).get();

            var slow = new Network.Lane(null, io, permits, TimeUnit.MILLISECONDS.toNanos(50));
            var expired = slow.acquire(9);
            assert permits.tryAcquire(2,TimeUnit.SECONDS);
            assert slow.pending.isEmpty();
            io.submit(expired::finish).get();
            assert permits.availablePermits()==0;
            permits.release();
        } finally { io.shutdownNow(); }
    }

    private static void interruptedStop(AudioStore store) throws Exception {
        var block = new CompletableFuture<Void>();
        var started = new CountDownLatch(1);
        AudioStore.IO.execute(() -> { started.countDown(); block.join(); });
        started.await();
        var stopped = new FutureTask<Boolean>(() -> {
            Thread.currentThread().interrupt();
            store.stop();
            return Thread.interrupted();
        });
        var thread = new Thread(stopped);
        thread.start();
        try {
            long until = deadline();
            while (AudioStore.IO.getQueue().isEmpty() && !stopped.isDone() && System.nanoTime()<until)
                Thread.sleep(1);
            assert AudioStore.IO.getQueue().size()==1;
            thread.interrupt();
            try { stopped.get(100,TimeUnit.MILLISECONDS); throw new AssertionError("Early stop"); }
            catch (TimeoutException expected) {}
            assert AudioStore.IO.getQueue().size()==1;
        } finally { block.complete(null); }
        assert stopped.get(2,TimeUnit.SECONDS);
    }

    private static void store(Path root) throws Exception {
        Path audio = Files.createDirectories(root.resolve("audio"));
        Path tmp = Files.createDirectories(root.resolve("tmp"));
        Path bin = Files.createDirectories(root.resolve("bin"));
        Path cache = Files.createDirectories(root.resolve("cache"));
        var store = new AudioStore(audio);
        var e = store.add(Path.of("src/smoke/resources/native.mp3").toAbsolutePath(),"test",AudioFiles.MAX).join();
        Path index = audio.resolve("index.json");
        String initial = Files.readString(index);
        var block = new CountDownLatch(1);
        var started = new CountDownLatch(1);
        AudioStore.IO.execute(() -> {
            started.countDown();
            try { block.await(); } catch (InterruptedException ex) { throw new AssertionError(ex); }
        });
        started.await();
        try {
            for (long cap : new long[]{-1,0,e.size()-1})
                assert store.request(e.hash(),cap).isCompletedExceptionally();
            assert AudioStore.IO.getQueue().isEmpty();
            assert store.snapshot().get(e.hash()).lastRequestedTime()==0;
            while (AudioStore.IO.getQueue().remainingCapacity()>0) AudioStore.IO.execute(()->{});
            assert store.request(e.hash(),e.size()).isCompletedExceptionally();
        } finally { block.countDown(); }
        AudioStore.drain(()->{});
        for (int i=0;i<12;i++) assert store.request(e.hash(),e.size()).join().lastRequestedTime()>0;
        AudioStore.drain(()->store.flush(System.nanoTime(),false));
        assert initial.equals(Files.readString(index));
        AudioStore.drain(()->store.flush(System.nanoTime()+TimeUnit.SECONDS.toNanos(61),false));
        String flushed = Files.readString(index);
        assert !flushed.equals(initial);
        Thread.sleep(20);
        var latest = store.request(e.hash()).join();
        assert Files.readString(index).equals(flushed);
        interruptedStop(store);
        assert Files.readString(index).contains(Long.toString(latest.lastRequestedTime()));

        var debris = List.of(tmp.resolve("online-"+UUID.randomUUID()+".m4a.part-Frag1"),
                audio.resolve("index-123.tmp"),audio.resolve("import-456.tmp"),tmp.resolve("transfer-789.part"),
                bin.resolve("download-12.tmp"),bin.resolve("release-34.tmp"),cache.resolve("transfer-1.part"),
                audio.resolve("f".repeat(64)+".mp3"),audio.resolve(e.hash()+".ogg"));
        var keep = List.of(audio.resolve("notes.mp3"),tmp.resolve("online-notes.txt"),
                audio.resolve("index-backup.tmp"),bin.resolve("release-notes.tmp"),cache.resolve("other.part"));
        for (Path file:debris) Files.createFile(file);
        for (Path file:keep) Files.createFile(file);
        AudioFiles.cleanParts(cache);
        try (var binary = new YtBinary(bin,"",false,0)) {
            var reopened = new AudioStore(audio);
            assert reopened.request(e.hash()).join().size()==e.size();
            assert Files.exists(reopened.file(e));
            for (Path file:debris) assert Files.notExists(file) : file;
            for (Path file:keep) assert Files.exists(file) : file;
            reopened.stop();
        }
    }

    public static void main(String[] args) throws Exception {
        queue();
        var bucket = new RequestBucket(0);
        for (int i=0;i<8;i++) assert bucket.take(0,4);
        assert !bucket.take(0,4) && !bucket.take(249_000_000,4);
        assert bucket.take(250_000_000,4) && !bucket.take(250_000_000,4);
        downloads();
        WindowCheck.run();
        store(Files.createTempDirectory(Path.of("build"),"phase5-"));
        System.out.println("Phase 5 queue, rate, capacity, index batching, client limits and recovery passed");
    }
}
