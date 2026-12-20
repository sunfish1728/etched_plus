package com.chenjin.etchedplus.client;

import java.io.*;
import java.net.*;
import java.nio.channels.*;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;

/** Etched 3.0.4 casts URL.openConnection() to HttpURLConnection, even for local audio. */
final class LocalUrl {
    record Handle(URL url, Runnable release) {}

    private static final class PendingLease {
        private final Runnable acquire;
        private final Runnable release;
        private boolean held;
        private ScheduledFuture<?> expiry;

        PendingLease(Runnable acquire, Runnable release) {
            this.acquire = acquire;
            this.release = release;
            this.acquire.run();
            this.held = true;
        }

        void arm(ScheduledExecutorService scheduler, long delay, TimeUnit unit) {
            ScheduledFuture<?> scheduled = scheduler.schedule(this::releasePending, delay, unit);
            boolean cancel;
            synchronized (this) {
                cancel = !held;
                if (!cancel) expiry = scheduled;
            }
            if (cancel) scheduled.cancel(false);
        }

        void releasePending() {
            ScheduledFuture<?> f;
            synchronized (this) {
                if (!held) return;
                held = false;
                f = expiry;
                expiry = null;
            }
            if (f != null) f.cancel(false);
            release.run();
        }

        Runnable claimForStream() {
            ScheduledFuture<?> f;
            boolean tookPending;
            synchronized (this) {
                tookPending = held;
                held = false;
                f = expiry;
                expiry = null;
            }
            if (f != null) f.cancel(false);
            if (!tookPending) acquire.run();
            var done = new AtomicBoolean();
            return () -> {
                if (done.compareAndSet(false, true)) release.run();
            };
        }
    }

    static URL of(Path file) throws IOException {
        return of(file, () -> {}, () -> {}, null, 0, TimeUnit.SECONDS).url();
    }

    static Handle of(Path file, Runnable acquire, Runnable release,
                     ScheduledExecutorService scheduler, long delay, TimeUnit unit) throws IOException {
        if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS))
            throw new IOException("Cached audio is not a regular file");
        Path realFile = file.toRealPath(LinkOption.NOFOLLOW_LINKS);
        Path expectedParent = realFile.getParent();
        BasicFileAttributes attrs = Files.readAttributes(realFile, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
        long size = attrs.size();
        Object fileKey = attrs.fileKey();
        PendingLease pending = new PendingLease(acquire, release);
        try {
            URL url = new URL(null, realFile.toUri().toASCIIString(), new URLStreamHandler() {
                @Override protected URLConnection openConnection(URL url) {
                    return new HttpURLConnection(url) {
                        @Override public void connect() { connected = true; }
                        @Override public void disconnect() { connected = false; }
                        @Override public boolean usingProxy() { return false; }
                        @Override public int getResponseCode() { return HTTP_OK; }
                        @Override public long getContentLengthLong() { return size; }
                        @Override public String getHeaderField(String name) {
                            return "Cache-Control".equalsIgnoreCase(name) ? "max-age=3600" : null;
                        }
                        @Override public InputStream getInputStream() throws IOException {
                            Runnable releaseStream = pending.claimForStream();
                            boolean returned = false;
                            try {
                                if (!Files.isRegularFile(realFile, LinkOption.NOFOLLOW_LINKS))
                                    throw new IOException("Cached audio file changed");
                                Path now = realFile.toRealPath(LinkOption.NOFOLLOW_LINKS);
                                if (expectedParent != null && !expectedParent.equals(now.getParent()))
                                    throw new IOException("Cached audio path escaped cache directory");
                                var channel = Files.newByteChannel(now, Set.of(StandardOpenOption.READ, LinkOption.NOFOLLOW_LINKS));
                                try {
                                    if (channel.size() != size)
                                        throw new IOException("Cached audio size changed");
                                    if (fileKey != null) {
                                        Object currentKey = Files.readAttributes(now, BasicFileAttributes.class,
                                                LinkOption.NOFOLLOW_LINKS).fileKey();
                                        if (!Objects.equals(fileKey, currentKey))
                                            throw new IOException("Cached audio file replaced");
                                    }
                                    InputStream wrapped = new FilterInputStream(Channels.newInputStream(channel)) {
                                        @Override public void close() throws IOException {
                                            try { super.close(); }
                                            finally { releaseStream.run(); }
                                        }
                                    };
                                    returned = true;
                                    return wrapped;
                                } catch (IOException | RuntimeException ex) {
                                    try { channel.close(); } catch (IOException close) { ex.addSuppressed(close); }
                                    throw ex;
                                }
                            } finally {
                                if (!returned) releaseStream.run();
                            }
                        }
                    };
                }
            });
            if (scheduler != null && delay > 0) pending.arm(scheduler, delay, unit);
            return new Handle(url, pending::releasePending);
        } catch (IOException | RuntimeException ex) {
            pending.releasePending();
            throw ex;
        }
    }
}
