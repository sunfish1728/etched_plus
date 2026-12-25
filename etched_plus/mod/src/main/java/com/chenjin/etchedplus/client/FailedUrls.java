package com.chenjin.etchedplus.client;

import com.chenjin.etchedplus.PlusSource;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.LongSupplier;

/**
 * Replaces SoundTracker.FAILED_URLS, a plain HashSet that Etched fills from worker threads and only empties
 * on logout. Our own URLs expire, so a disc can be tried again by reinserting it. The delay keeps an album
 * jukebox whose songs all fail from looping through them. Other URLs stay until logout, as in Etched.
 */
public final class FailedUrls extends AbstractSet<String> {
    private static final long DELAY = TimeUnit.SECONDS.toNanos(30);
    private final Map<String, Long> failed = new ConcurrentHashMap<>();
    private final LongSupplier clock;

    public FailedUrls() { this(System::nanoTime); }
    FailedUrls(LongSupplier clock) { this.clock = clock; }

    @Override public boolean add(String url) { return failed.put(url, clock.getAsLong()) == null; }
    @Override public boolean contains(Object url) {
        Long since = url == null ? null : failed.get(url);
        if (since == null) return false;
        if (clock.getAsLong() - since < DELAY || !PlusSource.matches((String) url)) return true;
        failed.remove(url, since);
        return false;
    }
    @Override public boolean remove(Object url) { return url != null && failed.remove(url) != null; }
    @Override public void clear() { failed.clear(); }
    @Override public Iterator<String> iterator() { return failed.keySet().iterator(); }
    @Override public int size() { return failed.size(); }
}
