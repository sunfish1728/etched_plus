package com.chenjin.etchedplus.client;

import com.chenjin.etchedplus.audio.Loudness.Result;
import java.io.*;
import java.nio.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.zip.CRC32;

final class LoudnessCache {
    private static final int VERSION=2, SIZE=40;
    private static final Result NONE=new Result(Double.NEGATIVE_INFINITY,0);
    private static final ThreadPoolExecutor WORKER=new ThreadPoolExecutor(1,1,0,TimeUnit.SECONDS,
            new ArrayBlockingQueue<>(64), r -> {
                var t=new Thread(r,"Etched Plus loudness");
                t.setPriority(Thread.MIN_PRIORITY);
                t.setDaemon(true);
                return t;
            });
    private final Map<String,Job> jobs=new LinkedHashMap<>(64,.75f,true);
    private volatile boolean stopped;

    private static final class Job {
        final CompletableFuture<Result> result=new CompletableFuture<>();
        Future<?> task;
    }

    synchronized void cancel() {
        stopped=true;
        for (var job:jobs.values()) {
            job.result.complete(NONE);
            job.task.cancel(true);
        }
        jobs.clear();
        WORKER.purge();
    }

    synchronized void remove(String hash) {
        Job job=jobs.remove(hash);
        if (job!=null) {
            job.result.complete(NONE);
            job.task.cancel(true);
        }
    }

    synchronized CompletableFuture<Result> lookup(String hash) {
        Job job=jobs.get(hash);
        return job==null ? null : job.result;
    }

    // Called on cache IO, only for files just verified by hit() or publish().
    synchronized void verified(Path file, DiskCache cache, Executor io) {
        String hash=file.getFileName().toString().substring(0,64);
        if (stopped || jobs.containsKey(hash)) return;
        if (jobs.size()>=256) {
            var it=jobs.values().iterator();
            while (it.hasNext()) if (it.next().result.isDone()) { it.remove(); break; }
        }
        Job job=new Job();
        try {
            job.task=WORKER.submit(() -> {
                if (stopped) return;
                cache.acquire(file);
                try {
                    Result result=load(file);
                    if (result==null) {
                        try { result=LoudnessReader.analyze(file,()->stopped).finish(); }
                        // Unsupported PCM or too long: remember it, so later sessions do not decode it again.
                        catch (IllegalArgumentException unsupported) { result=NONE; }
                        Result measured=result;
                        io.execute(()-> {
                            if (lookup(hash)==job.result && Files.isRegularFile(file,LinkOption.NOFOLLOW_LINKS))
                                save(file,measured);
                        });
                    }
                    job.result.complete(result);
                } catch (Exception | LinkageError ignored) {
                    job.result.complete(NONE);
                } finally { cache.release(file); }
            });
            jobs.put(hash,job);
        } catch (RejectedExecutionException ignored) { /* retry on next play */ }
    }

    static Path sidecar(Path file) { return file.resolveSibling(file.getFileName()+".lufs"); }

    private static int checksum(Path file, byte[] bytes) {
        CRC32 crc=new CRC32();
        crc.update(file.getFileName().toString().getBytes(java.nio.charset.StandardCharsets.UTF_8));
        crc.update(bytes,0,SIZE-4);
        return (int)crc.getValue();
    }

    static Result load(Path file) {
        try (var in=Files.newInputStream(sidecar(file),LinkOption.NOFOLLOW_LINKS)) {
            byte[] bytes=in.readNBytes(SIZE+1);
            if (bytes.length!=SIZE) return null;
            var b=ByteBuffer.wrap(bytes);
            if (b.getInt()!=VERSION) return null;
            var r=new Result(b.getDouble(),b.getDouble(),b.getDouble(),b.getDouble());
            if (b.getInt()==checksum(file,bytes) && valid(r.lufs(),r.peak()) && valid(r.first(),r.firstPeak())) return r;
        } catch (IOException | RuntimeException ignored) {}
        return null;
    }

    private static boolean valid(double lufs, double peak) {
        return peak>=0 && peak<=1 && (lufs==Double.NEGATIVE_INFINITY || lufs>=-70.001 && lufs<=20 && peak>0);
    }

    static void save(Path file, Result result) {
        var b=ByteBuffer.allocate(SIZE).putInt(VERSION).putDouble(result.lufs()).putDouble(result.peak())
                .putDouble(result.first()).putDouble(result.firstPeak());
        b.putInt(checksum(file,b.array()));
        try {
            Files.deleteIfExists(sidecar(file));
            Files.write(sidecar(file),b.array(),StandardOpenOption.CREATE_NEW);
        } catch (IOException | RuntimeException ignored) {}
    }

    static void remove(Path file) {
        try { Files.deleteIfExists(sidecar(file)); }
        catch (IOException | RuntimeException ignored) {}
    }
}
