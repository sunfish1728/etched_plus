package com.chenjin.etchedplus;

import com.mojang.logging.LogUtils;
import java.io.*;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.*;
import java.util.concurrent.*;

/** Private TEMP folder for one external process. A killed yt-dlp cannot remove what it unpacked there. */
final class RunFolder {
    private static final java.util.regex.Pattern OLD=java.util.regex.Pattern.compile(
            "r-[0-9a-f]{8}|run-[0-9a-f]{8}-(?:[0-9a-f]{4}-){3}[0-9a-f]{12}|_MEI[A-Za-z0-9_]{1,32}");
    private static final Set<Path> ACTIVE=ConcurrentHashMap.newKeySet();
    private static final ThreadPoolExecutor CLEANER=new ThreadPoolExecutor(1,1,5,TimeUnit.SECONDS,new LinkedBlockingQueue<>(),r->{
        var t=new Thread(r,"Etched Plus temporary files"); t.setDaemon(true); return t;
    });
    static { CLEANER.allowCoreThreadTimeOut(true); }
    final Path path;

    RunFolder(Path parent) throws IOException {
        // Short: yt-dlp unpacks deep paths here and Windows allows 260 characters by default.
        Path free;
        do free=parent.toAbsolutePath().resolve("r-"+UUID.randomUUID().toString().substring(0,8));
        while (Files.exists(free,LinkOption.NOFOLLOW_LINKS) || !ACTIVE.add(free)); // active before it exists, so that a sweep never sees it as a leftover
        path=free;
        try { Files.createDirectories(path); }
        catch (IOException | RuntimeException ex) { ACTIVE.remove(path); throw ex; }
    }
    void use(ProcessBuilder builder) {
        for (String key:List.of("TEMP","TMP","TMPDIR")) builder.environment().put(key,path.toString());
    }
    static List<ProcessHandle> tree(Process process) {
        var all=new ArrayList<ProcessHandle>();
        try (var children=process.descendants()) {
            children.forEach(all::add);
            all.add(process.toHandle());
        } catch (UnsupportedOperationException ignored) { /* deletion is retried anyway */ }
        return all;
    }
    /** Removes the folder once the given processes are gone. Never blocks on them. */
    void release(List<ProcessHandle> processes) {
        if (processes.stream().noneMatch(ProcessHandle::isAlive) && delete(path)==null) {
            ACTIVE.remove(path);
            return;
        }
        CLEANER.execute(()->{
            try {
                long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(10);
                for (var process:processes) {
                    try { process.onExit().get(Math.max(0,deadline-System.nanoTime()),TimeUnit.NANOSECONDS); }
                    catch (ExecutionException | TimeoutException ignored) { /* try to delete what is not locked */ }
                }
                IOException problem=null;
                // Windows can keep an executable locked for a moment after its process has ended.
                for (int i=0;i<6;i++) {
                    if ((problem=delete(path))==null) return;
                    Thread.sleep(500);
                }
                LogUtils.getLogger().warn("Temporary files are left until the next start ({})",problem.getClass().getSimpleName());
            } catch (InterruptedException stop) { Thread.currentThread().interrupt(); }
            finally { ACTIVE.remove(path); }
        });
    }
    /** Removes what earlier sessions left behind. */
    static void sweep(Path parent) {
        CLEANER.execute(()->{
            try {
                if (!Files.isDirectory(parent,LinkOption.NOFOLLOW_LINKS) || AudioFiles.isRedirectedDir(parent)) return;
                int failed=0;
                try (var files=Files.newDirectoryStream(parent)) {
                    for (Path p:files) {
                        if (!OLD.matcher(p.getFileName().toString()).matches() || ACTIVE.contains(p.toAbsolutePath())
                                || !Files.isDirectory(p,LinkOption.NOFOLLOW_LINKS)) continue;
                        if (delete(p)!=null) failed++;
                    }
                }
                if (failed>0) LogUtils.getLogger().warn("{} old temporary folders are still in use",failed);
            } catch (IOException | RuntimeException ex) { LogUtils.getLogger().warn("Cannot clean temporary folders",ex); }
        });
    }
    /** Deletes as much as possible. Links and junctions are removed, never entered. */
    static IOException delete(Path root) {
        var problem=new IOException[1];
        try {
            Files.walkFileTree(root,new SimpleFileVisitor<>() {
                private void remove(Path p) {
                    try { Files.deleteIfExists(p); }
                    catch (IOException locked) { problem[0]=locked; }
                }
                @Override public FileVisitResult preVisitDirectory(Path dir,BasicFileAttributes a) {
                    if (!a.isOther()) return FileVisitResult.CONTINUE; // an NTFS junction is a directory and "other"
                    remove(dir);
                    return FileVisitResult.SKIP_SUBTREE;
                }
                @Override public FileVisitResult visitFile(Path file,BasicFileAttributes a) {
                    remove(file);
                    return FileVisitResult.CONTINUE;
                }
                @Override public FileVisitResult visitFileFailed(Path file,IOException ex) {
                    if (!(ex instanceof NoSuchFileException)) problem[0]=ex;
                    return FileVisitResult.CONTINUE;
                }
                @Override public FileVisitResult postVisitDirectory(Path dir,IOException ex) {
                    remove(dir);
                    return FileVisitResult.CONTINUE;
                }
            });
        } catch (IOException ex) { problem[0]=ex; }
        return problem[0];
    }
}
