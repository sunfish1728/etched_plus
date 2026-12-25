package com.chenjin.etchedplus;

import gg.moonflower.etched.api.record.TrackData;
import gg.moonflower.etched.api.sound.download.SoundDownloadSource;
import gg.moonflower.etched.api.util.DownloadProgressListener;
import net.minecraft.server.packs.resources.ResourceManager;

import java.io.IOException;
import java.net.*;
import java.util.*;
import java.util.function.Predicate;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.regex.*;

public final class PlusSource implements SoundDownloadSource {
    static final String PREFIX = "https://audio.etched-plus.invalid/";
    private static final Pattern URL_PATTERN = Pattern.compile(Pattern.quote(PREFIX)
            + "([a-fA-F0-9]{64})\\.([a-zA-Z0-9]{1,10})");

    public interface Resolver {
        URL resolve(String hash, String ext) throws IOException;
        default URL resolve(String hash, String ext, CancelToken token) throws IOException {
            return resolve(hash, ext);
        }
    }
    public interface Cancelable extends DownloadProgressListener { boolean isCancelled(); }

    /** Per-listener cancellation handle; cancels a waiter without interrupting shared worker threads. */
    public static final class CancelToken {
        private boolean cancelled;
        private Runnable onCancel;

        public boolean isCancelled() {
            synchronized (this) { return cancelled; }
        }

        public boolean cancel() {
            Runnable action;
            synchronized (this) {
                if (cancelled) return false;
                cancelled = true;
                action = onCancel;
                onCancel = null;
            }
            if (action != null) action.run();
            return true;
        }

        public void onCancel(Runnable action) {
            if (action == null) return;
            boolean runNow;
            synchronized (this) {
                runNow = cancelled;
                if (!runNow) onCancel = action;
            }
            if (runNow) action.run();
        }

        public void clear() {
            synchronized (this) { onCancel = null; }
        }
    }

    private static final class Entry {
        final String url;
        final CancelToken token;
        Entry(String url, CancelToken token) {
            this.url = url;
            this.token = token;
        }
    }

    public static volatile Resolver client = (hash, ext) -> { throw new IOException("No client connection"); };
    public static volatile Predicate<String> shared = url -> false;
    private static final IdentityHashMap<DownloadProgressListener, Entry> ACTIVE = new IdentityHashMap<>();

    public static boolean matches(String url) { return url != null && URL_PATTERN.matcher(url).matches(); }

    public static String url(String hash, String ext) {
        return (PREFIX + hash + "." + ext).toLowerCase(Locale.ROOT);
    }

    public static boolean isShared(String url) {
        return url != null && shared.test(url.toLowerCase(Locale.ROOT));
    }

    public static void cancel(DownloadProgressListener listener) {
        if (listener == null) return;
        Entry entry;
        synchronized (ACTIVE) {
            entry = ACTIVE.get(listener);
        }
        if (entry == null || shared.test(entry.url)) return;
        entry.token.cancel();
    }

    public boolean isValidUrl(String url) { return matches(url); }
    // Etched only retains metadata for files in its own persistent cache.
    public boolean isTemporary(String url) { return false; }
    public String getApiName() { return "Etched Plus"; }
    public Optional<String> resolveAlbumCover(String url, DownloadProgressListener listener,
                                              Proxy proxy, ResourceManager manager) { return Optional.empty(); }

    private Matcher parse(String url) throws IOException {
        Matcher m = URL_PATTERN.matcher(url.toLowerCase(Locale.ROOT));
        if (!m.matches()) throw new IOException("Invalid Etched Plus URL");
        return m;
    }

    static CompletableFuture<AudioStore.Entry> verify(String url) {
        AudioStore store=EtchedPlus.store;
        Matcher m=URL_PATTERN.matcher(url.toLowerCase(Locale.ROOT));
        if (store==null || !m.matches()) return CompletableFuture.failedFuture(new IOException(Network.UNAVAILABLE));
        return store.request(m.group(1),m.group(2)).thenApply(e->{
            if (store!=EtchedPlus.store)
                throw new CompletionException(new IOException(Network.UNAVAILABLE));
            return e;
        });
    }

    // Etching calls this synchronous Etched API on OnlineSource.LOOKUPS.
    public List<TrackData> resolveTracks(String url, DownloadProgressListener listener, Proxy proxy) throws IOException {
        try { return List.of(verify(url).join().track()); }
        catch (CompletionException ex) { throw new IOException(Network.UNAVAILABLE,ex); }
    }

    public List<URL> resolveUrl(String url, DownloadProgressListener listener, Proxy proxy) throws IOException {
        Matcher m = parse(url);
        String canonical = m.group(0);
        CancelToken token = null;
        Entry entry = null;
        if (listener instanceof Cancelable cancelable) {
            if (cancelable.isCancelled() && !shared.test(canonical))
                throw new IOException("Download cancelled");
            token = new CancelToken();
            entry = new Entry(canonical, token);
            synchronized (ACTIVE) {
                ACTIVE.put(listener, entry);
            }
            if (cancelable.isCancelled() && !shared.test(canonical)) {
                synchronized (ACTIVE) { ACTIVE.remove(listener, entry); }
                throw new IOException("Download cancelled");
            }
        }
        try {
            URL resolved = token == null
                    ? client.resolve(m.group(1), m.group(2))
                    : client.resolve(m.group(1), m.group(2), token);
            return List.of(resolved);
        } finally {
            if (entry != null) {
                entry.token.clear();
                synchronized (ACTIVE) { ACTIVE.remove(listener, entry); }
            }
        }
    }
}


