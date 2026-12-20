package com.chenjin.etchedplus;

import com.chenjin.etchedplus.client.CacheLeaseCheck;
import net.minecraft.network.chat.Component;

import java.io.*;
import java.net.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;

public final class PhaseFifteenCCheck {
    private static final class TestListener implements PlusSource.Cancelable {
        volatile boolean cancelled;
        public boolean isCancelled() { return cancelled; }
        public void progressStartRequest(Component text) {}
        public void progressStartDownload(float size) {}
        public void progressStagePercentage(int percentage) {}
        public void progressStartLoading() {}
        public void onSuccess() {}
        public void onFail() {}
    }

    private static void tokenChecks() {
        var hits = new AtomicInteger();
        var token = new PlusSource.CancelToken();
        token.onCancel(hits::incrementAndGet);
        assert !token.isCancelled();
        assert token.cancel() && token.isCancelled() && hits.get() == 1;
        assert !token.cancel() && hits.get() == 1;
        token.onCancel(hits::incrementAndGet);
        assert hits.get() == 2;

        var clearedHits = new AtomicInteger();
        var cleared = new PlusSource.CancelToken();
        cleared.onCancel(clearedHits::incrementAndGet);
        cleared.clear();
        assert cleared.cancel() && clearedHits.get() == 0;
    }

    private static void cancelChecks() throws Exception {
        String hash = "a".repeat(64);
        String url = PlusSource.url(hash, "mp3");
        URL dummy = new URL("https://example.invalid/audio.mp3");
        var previousClient = PlusSource.client;
        var previousShared = PlusSource.shared;
        var workerPool = Executors.newSingleThreadExecutor();
        try {
            var source = new PlusSource();

            // 1. Cancel unblocks the waiter via CancelToken without interrupting the worker thread.
            var started = new CountDownLatch(1);
            var workerRef = new AtomicReference<Thread>();
            var interrupted = new AtomicBoolean();
            PlusSource.shared = u -> false;
            PlusSource.client = new PlusSource.Resolver() {
                public URL resolve(String h, String ext) throws IOException {
                    throw new AssertionError("Expected token overload");
                }
                public URL resolve(String h, String ext, PlusSource.CancelToken token) throws IOException {
                    workerRef.set(Thread.currentThread());
                    var wait = new CompletableFuture<URL>();
                    token.onCancel(() -> wait.completeExceptionally(new IOException("Download cancelled")));
                    started.countDown();
                    try {
                        return wait.get(5, TimeUnit.SECONDS);
                    } catch (InterruptedException ex) {
                        interrupted.set(true);
                        Thread.currentThread().interrupt();
                        throw new IOException("Interrupted", ex);
                    } catch (ExecutionException ex) {
                        throw new IOException(ex.getCause().getMessage(), ex.getCause());
                    } catch (TimeoutException ex) {
                        throw new IOException("Timed out", ex);
                    }
                }
            };
            var listener = new TestListener();
            var task = workerPool.submit(() -> {
                try {
                    source.resolveUrl(url, listener, Proxy.NO_PROXY);
                    return "ok";
                } catch (IOException ex) {
                    return ex.getMessage();
                }
            });
            assert started.await(2, TimeUnit.SECONDS);
            PlusSource.cancel(listener);
            assert task.get(2, TimeUnit.SECONDS).equals("Download cancelled");
            assert !interrupted.get() && !workerRef.get().isInterrupted();

            // 2. Shared URL keeps downloading even if the preview listener requests cancellation.
            var sharedStarted = new CountDownLatch(1);
            var sharedWait = new CompletableFuture<URL>();
            var tokenCancelled = new AtomicBoolean();
            PlusSource.shared = u -> u.equals(url);
            PlusSource.client = new PlusSource.Resolver() {
                public URL resolve(String h, String ext) throws IOException {
                    throw new AssertionError("Expected token overload");
                }
                public URL resolve(String h, String ext, PlusSource.CancelToken token) throws IOException {
                    token.onCancel(() -> tokenCancelled.set(true));
                    sharedStarted.countDown();
                    try { return sharedWait.get(5, TimeUnit.SECONDS); }
                    catch (Exception ex) { throw new IOException(ex); }
                }
            };
            var sharedListener = new TestListener();
            var sharedTask = workerPool.submit(() -> source.resolveUrl(url, sharedListener, Proxy.NO_PROXY));
            assert sharedStarted.await(2, TimeUnit.SECONDS);
            PlusSource.cancel(sharedListener);
            assert !tokenCancelled.get() && !sharedTask.isDone();
            sharedWait.complete(dummy);
            assert sharedTask.get(2, TimeUnit.SECONDS).equals(List.of(dummy));

            // 3. Pre-cancelled listener aborts when unshared, proceeds when shared.
            var calls = new AtomicInteger();
            PlusSource.client = (h, ext) -> { calls.incrementAndGet(); return dummy; };
            var preCancelled = new TestListener();
            preCancelled.cancelled = true;
            PlusSource.shared = u -> false;
            try {
                source.resolveUrl(url, preCancelled, Proxy.NO_PROXY);
                throw new AssertionError("Expected pre-cancelled rejection");
            } catch (IOException expected) {}
            assert calls.get() == 0;

            PlusSource.shared = u -> u.equals(url);
            assert source.resolveUrl(url, preCancelled, Proxy.NO_PROXY).equals(List.of(dummy));
            assert calls.get() == 1;
        } finally {
            PlusSource.client = previousClient;
            PlusSource.shared = previousShared;
            workerPool.shutdownNow();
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
        tokenChecks();
        cancelChecks();
        Path root = Files.createTempDirectory(Files.createDirectories(Path.of("build/checks").toAbsolutePath()),
                "phase15-c-");
        try {
            CacheLeaseCheck.run(root);
        } finally {
            deleteTree(root);
        }
        System.out.println("Phase 15 C cancellation and cache lease checks passed");
    }
}
