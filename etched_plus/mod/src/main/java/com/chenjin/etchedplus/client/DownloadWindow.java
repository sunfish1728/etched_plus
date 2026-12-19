package com.chenjin.etchedplus.client;

import java.io.IOException;
import java.util.*;

// Owned by the cache worker. Waiting IDs cannot receive data or reserve disk space.
final class DownloadWindow {
    private final Queue<Long> waiting = new ArrayDeque<>();
    private final Map<Long,Long> active = new HashMap<>();
    private long reserved;

    void enqueue(long id) throws IOException {
        if (waiting.size() >= 32) throw new IOException("Audio queue full");
        waiting.add(id);
    }

    Long next() {
        if (active.size() >= 4 || waiting.isEmpty()) return null;
        long id = waiting.remove();
        active.put(id,0L);
        return id;
    }

    boolean active(long id) { return active.containsKey(id); }

    void reserve(long id, long total, long limit) throws IOException {
        if (!active(id) || active.get(id)!=0 || total<=0 || total>limit || total>(256L<<20)-reserved)
            throw new IOException("Audio exceeds temporary download capacity");
        active.put(id,total);
        reserved += total;
    }

    void remove(long id) {
        Long bytes = active.remove(id);
        if (bytes==null) waiting.remove(id);
        else reserved -= bytes;
    }
}
