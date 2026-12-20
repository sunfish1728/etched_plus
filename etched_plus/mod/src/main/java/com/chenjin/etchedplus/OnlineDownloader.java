package com.chenjin.etchedplus;

import com.chenjin.etchedplus.audio.AudioFormatSniffer;
import com.chenjin.etchedplus.OnlineMedia.Failure;
import com.mojang.logging.LogUtils;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.IntConsumer;

class OnlineDownloader implements AutoCloseable {
    record Options(int minutes, int timeout, long capacity, String cookies, List<? extends String> extra, UUID owner, long ownerQuota) {
        Options(int minutes, int timeout, long capacity, String cookies, List<? extends String> extra) { this(minutes,timeout,capacity,cookies,extra,null,0L); }
    }
    private final java.util.concurrent.atomic.AtomicInteger inflight = new java.util.concurrent.atomic.AtomicInteger();
    interface Progress {
        void stage(String key);
        void percent(int value);
    }
    private static final Set<String> DISALLOWED_ARGS = Set.of(
            "--", "--exec", "--exec-before-download", "--print", "--print-to-file",
            "--output", "--paths", "--cache-dir", "--temp-dir",
            "--batch-file", "--config-location", "--config-locations",
            "--plugin-dirs", "--download-archive", "--write-info-json",
            "--write-description", "--write-thumbnail", "--write-all-thumbnails",
            "--write-subs", "--write-auto-subs", "--cookies", "--cookies-from-browser",
            "--ffmpeg-location", "--external-downloader", "--downloader",
            "--external-downloader-args", "--downloader-args", "--postprocessor-args",
            "--ppa", "--use-postprocessor", "--no-max-filesize", "--max-filesize",
            "--js-runtimes", "--no-js-runtimes", "--yes-playlist", "--update", "--update-to");
    // Short options are case-sensitive in yt-dlp (-p is password, -u is username; -P is paths, -U is update).
    private static final String DISALLOWED_SHORT = "oPaOU";
    // Valueless short options that may precede an attached disallowed flag (e.g. -qo/tmp/x).
    private static final String SHORT_FLAGS = "46iqvwskxc";

    static void validateExtra(List<? extends String> extra) {
        if (extra == null) return;
        for (String arg : extra) {
            if (arg == null) throw new IllegalArgumentException("Null yt-dlp extraArg");
            if (arg.startsWith("--")) {
                int eq = arg.indexOf('=');
                String flag = (eq >= 0 ? arg.substring(0, eq) : arg).toLowerCase(Locale.ROOT);
                if (DISALLOWED_ARGS.contains(flag))
                    throw new IllegalArgumentException("Disallowed yt-dlp extraArg: " + arg);
            } else if (arg.length() >= 2 && arg.charAt(0) == '-') {
                for (int i = 1; i < arg.length(); i++) {
                    char ch = arg.charAt(i);
                    if (DISALLOWED_SHORT.indexOf(ch) >= 0)
                        throw new IllegalArgumentException("Disallowed yt-dlp extraArg: " + arg);
                    if (SHORT_FLAGS.indexOf(ch) < 0) break;
                }
            }
        }
    }

    private final YtBinary binary;
    private final Path tmp;
    private final AudioStore store;
    private final Set<Process> running = ConcurrentHashMap.newKeySet();
    private final ExecutorService pipes = new ThreadPoolExecutor(0, 64, 30, TimeUnit.SECONDS,
            new SynchronousQueue<>(), r -> {
                var t = new Thread(r,"Etched Plus downloader output"); t.setDaemon(true); return t;
            });
    private boolean closed;

    OnlineDownloader(YtBinary binary, Path tmp, AudioStore store) {
        this.binary = binary; this.tmp = tmp.toAbsolutePath(); this.store = store;
    }

    static List<String> args(Path exe, OnlineLink link, Options opt, String format, String output, long limit) {
        return args(exe,link,opt,format,output,limit,null);
    }
    static List<String> args(Path exe,OnlineLink link,Options opt,String format,String output,long limit,String runtime) {
        var cmd = new ArrayList<>(List.of(exe.toString(),"--ignore-config","--no-playlist","--no-warnings",
                "--retries","3","--fragment-retries","3","--extractor-retries","2","--color","never",
                "--newline","--socket-timeout",Integer.toString(Math.min(30,opt.timeout)),
                "--encoding","utf-8","--no-cache-dir","--no-plugin-dirs","--downloader","native","--fixup","never"));
        cmd.add("--no-js-runtimes");
        if (runtime!=null) cmd.addAll(List.of("--js-runtimes",runtime));
        if (format == null) cmd.add("-J");
        else cmd.addAll(List.of("-f",format,"--no-part","--max-filesize",Long.toString(limit),
                "--progress","--progress-template","download:[download] %(progress._percent_str)s","-o",output));
        if (!opt.cookies.isBlank()) cmd.addAll(List.of("--cookies",Path.of(opt.cookies).toAbsolutePath().toString()));
        validateExtra(opt.extra);
        cmd.addAll(opt.extra);
        cmd.add("--"); cmd.add(link.url());
        return cmd;
    }

    static OnlineLink expand(OnlineLink link, ImportQueue.Ticket ticket) throws IOException {
        if (!link.id().startsWith("b23:")) return link;
        var c = (HttpURLConnection)new URL(link.url()).openConnection(Proxy.NO_PROXY);
        try {
            c.setInstanceFollowRedirects(false);
            c.setRequestMethod("HEAD");
            int millis = (int)Math.max(1,Math.min(10000,TimeUnit.NANOSECONDS.toMillis(ticket.remaining())/2));
            c.setConnectTimeout(millis);
            c.setReadTimeout(millis);
            int code = c.getResponseCode();
            if (code==403 || code==412) throw new Failure("login");
            var target = OnlineLink.parse(c.getHeaderField("Location"));
            if (code<300 || code>=400 || target==null || !target.id().startsWith("bili:")) throw new Failure("failed");
            return target;
        } finally { c.disconnect(); }
    }

    AudioStore.Entry download(OnlineLink link, Options opt, Progress progress) throws Exception {
        try (var ticket = new ImportQueue(1,0).acquire(UUID.randomUUID(),
                System.nanoTime()+TimeUnit.SECONDS.toNanos(opt.timeout), () -> true)) {
            var log=new ImportLog();
            try { return download(link,opt,progress,ticket,log); }
            catch (Exception ex) {
                log.failed(link,ex instanceof Failure f ? f.key : "failed");
                throw ex;
            }
        }
    }

    AudioStore.Entry download(OnlineLink link, Options opt, Progress progress, ImportQueue.Ticket ticket,ImportLog log) throws Exception {
        inflight.incrementAndGet();
        try { return download0(link,opt,progress,ticket,log); }
        finally { inflight.decrementAndGet(); }
    }

    private AudioStore.Entry download0(OnlineLink link, Options opt, Progress progress, ImportQueue.Ticket ticket,ImportLog log) throws Exception {
        ticket.remaining();
        var hit = store.online(link.id());
        if (hit!=null) return hit;
        long cap = AudioFiles.MAX;
        if (opt.owner()!=null) {
            long left = store.quotaLeft(opt.owner(),opt.ownerQuota());
            if (left<=0) throw new Failure("full");
            cap = Math.min(cap,left);
        }
        long limit;
        try { limit=store.reserve(cap,opt.capacity,true); }
        catch (IOException full) { throw new Failure("full"); }
        try {
            progress.stage("binary");
            Path exe = binary.require(ticket);
            Files.createDirectories(tmp);
            String prefix = "online-"+UUID.randomUUID()+".";
            String template = "-";
            progress.stage("info");
            String runtime=binary.runtime();
            String json = run(args(exe,link,opt,null,null,limit,runtime),ticket,null,null,limit,log);
            OnlineMedia media = OnlineMedia.select(json,opt.minutes);
            binary.observedVersion(media.version());
            if (link.youtube() && !link.id().equals("yt:"+media.id())) throw new Failure("failed");
            try {
                progress.percent(0);
                run(args(binary.require(ticket),link,opt,media.format(),template,limit,binary.runtime()),ticket,progress::percent,prefix,limit,log);
                Path result;
                try (var files = Files.newDirectoryStream(tmp,prefix+"*")) {
                    var it = files.iterator();
                    if (!it.hasNext()) throw new Failure("full");
                    result = it.next();
                    if (it.hasNext() || !Files.isRegularFile(result,LinkOption.NOFOLLOW_LINKS)) throw new Failure("format");
                }
                if (Files.size(result)>limit) throw new Failure("full");
                progress.stage("verifying");
                var sniff = AudioFormatSniffer.sniff(result);
                switch (sniff.format()) {
                    case M4A_AAC_LC, OPUS_WEBM, OPUS_OGG -> {}
                    default -> throw new Failure("format",sniff.reason());
                }
                if (sniff.durationMs()>60000L*opt.minutes+1000) throw new Failure("long");
                var source = new AudioStore.Source(link.id(),link.url(),media.title(),media.artist(),media.seconds());
                synchronized (this) {
                    if (closed) throw new Failure("unavailable");
                }
                ticket.remaining();
                try {
                    return store.add(result,media.title(),opt.capacity,source,ticket,opt.owner(),opt.ownerQuota()).join();
                } catch (CompletionException ex) {
                    Throwable cause = ex.getCause();
                    if (cause instanceof IOException io && io.getMessage()!=null
                            && (io.getMessage().contains("quota") || io.getMessage().contains("storage is full")))
                        throw new Failure("full",io.getMessage());
                    throw ex;
                }
            } finally {
                try (var files = Files.newDirectoryStream(tmp,prefix+"*")) {
                    for (Path f : files) Files.deleteIfExists(f);
                }
            }
        } finally { store.release(limit); }
    }

    static String capture(InputStream input,Path target,long limit) throws IOException {
        try (input; var output=Files.newOutputStream(target,StandardOpenOption.CREATE_NEW)) {
            byte[] buffer=new byte[32768];
            for (int n;(n=input.read(buffer))>=0;) {
                if ((limit-=n)<0) throw new Failure("full");
                output.write(buffer,0,n);
            }
        }
        return "";
    }

    static String read(InputStream input, int max, IntConsumer progress,ImportLog log) throws IOException {
        var buf = new StringBuilder();
        try (var reader = new InputStreamReader(input,StandardCharsets.UTF_8)) {
            char[] chunk = new char[8192];
            StringBuilder line = new StringBuilder();
            int last = -1;
            for (int n;(n=reader.read(chunk))!=-1;) {
                if (log==null) buf.append(chunk,0,Math.min(n,max-buf.length()));
                else {
                    buf.append(chunk,0,n);
                    if (buf.length()>max) buf.delete(0,buf.length()-max);
                }
                if (log!=null) for (int i=0;i<n;i++) {
                    if (chunk[i]=='\n' || chunk[i]=='\r') {
                        log.line(line.toString());
                        int value = progress==null ? -1 : OnlineMedia.percent(line.toString());
                        if (value>last) { progress.accept(value); last=value; }
                        line.setLength(0);
                    } else if (line.length()<4096) line.append(chunk[i]);
                }
            }
            if (log!=null && !line.isEmpty()) {
                log.line(line.toString());
                int value=progress==null ? -1 : OnlineMedia.percent(line.toString());
                if (value>last) progress.accept(value);
            }
        }
        return buf.toString();
    }
    ProcessBuilder process(List<String> args) { return new ProcessBuilder(args); }

    private String run(List<String> args,ImportQueue.Ticket ticket,IntConsumer progress,String prefix,long limit,ImportLog log) throws Exception {
        log.exit="n/a"; log.extractor=false;
        var builder = process(args);
        // Keep the standalone executable isolated from external media programs and user caches.
        builder.environment().put("PATH",tmp.resolve("no-external-tools").toString());
        for (String key : List.of("TEMP","TMP","TMPDIR")) builder.environment().put(key,tmp.toString());
        Process proc;
        synchronized (this) {
            if (closed) throw new Failure("unavailable");
            ticket.remaining();
            try { proc = builder.start(); }
            catch (IOException ex) {
                binary.failed("cannot start executable");
                throw new Failure("unavailable",ex.toString());
            }
            running.add(proc);
        }
        Future<String> out = null, err = null;
        try {
            proc.getOutputStream().close();
            try {
                out = pipes.submit(() -> prefix==null ? read(proc.getInputStream(),8<<20,null,null) : capture(proc.getInputStream(),tmp.resolve(prefix+"audio"),limit));
                err = pipes.submit(() -> read(proc.getErrorStream(),32768,progress,log));
            } catch (RejectedExecutionException busy) {
                throw new Failure("busy",busy.toString());
            }
            while (!proc.waitFor(Math.min(ticket.remaining(),TimeUnit.MILLISECONDS.toNanos(200)),TimeUnit.NANOSECONDS)) {
                ticket.remaining();
                if (out.isDone()) out.get();
            }
            log.exit=Integer.toString(proc.exitValue());
            String detail = err.get(ticket.remaining(),TimeUnit.NANOSECONDS).strip();
            if (proc.exitValue()!=0) {
                if (log.extractor) binary.extractorFailed();
                String key = detail.contains("[PYI-") ? "unavailable" : OnlineMedia.error(detail);
                binary.failed("exit "+proc.exitValue()+" ("+key+")");
                throw new Failure(key);
            }
            return out.get(ticket.remaining(),TimeUnit.NANOSECONDS);
        } finally {
            if (out!=null) out.cancel(true);
            if (err!=null) err.cancel(true);
            if (proc.isAlive() || hasDescendants(proc)) kill(proc);
            closeQuietly(proc.getInputStream());
            closeQuietly(proc.getErrorStream());
            running.remove(proc);
        }
    }
    private static void closeQuietly(Closeable c) {
        if (c==null) return;
        try { c.close(); } catch (IOException ignored) {}
    }
    private static boolean hasDescendants(Process process) {
        try (var stream = process.descendants()) { return stream.findAny().isPresent(); }
        catch (UnsupportedOperationException ex) { return false; }
    }
    private static void killSignals(Process process) {
        List<ProcessHandle> children;
        try (var stream = process.descendants()) { children = stream.toList(); }
        catch (UnsupportedOperationException ex) { children = List.of(); }
        for (int i=children.size()-1;i>=0;i--) children.get(i).destroyForcibly();
        process.destroyForcibly();
    }
    private static void kill(Process process) {
        killSignals(process);
        long deadline = System.nanoTime()+TimeUnit.SECONDS.toNanos(2);
        try {
            long left = deadline-System.nanoTime();
            if (left>0) process.waitFor(left,TimeUnit.NANOSECONDS);
        } catch (InterruptedException ex) { Thread.currentThread().interrupt(); }
        if (hasDescendants(process)) {
            killSignals(process);
        }
        if (process.isAlive() || hasDescendants(process)) {
            LogUtils.getLogger().warn("yt-dlp process {} or its descendants may still be running after kill", process.pid());
        }
    }
    public void close() {
        List<Process> snapshot;
        synchronized (this) {
            closed = true;
            snapshot = List.copyOf(running);
            running.clear();
        }
        for (Process p : snapshot) {
            killSignals(p);
            closeQuietly(p.getInputStream());
            closeQuietly(p.getErrorStream());
        }
        pipes.shutdownNow();
        binary.close();
        long wait = System.nanoTime()+TimeUnit.SECONDS.toNanos(5);
        while (inflight.get()>0 && System.nanoTime()<wait) {
            try { Thread.sleep(25); } catch (InterruptedException ex) { Thread.currentThread().interrupt(); break; }
        }
        if (!snapshot.isEmpty()) {
            Thread reaper = new Thread(() -> {
                long deadline = System.nanoTime()+TimeUnit.SECONDS.toNanos(2);
                for (Process p : snapshot) {
                    long left = deadline-System.nanoTime();
                    if (left>0) {
                        try { p.waitFor(left,TimeUnit.NANOSECONDS); }
                        catch (InterruptedException ex) { Thread.currentThread().interrupt(); break; }
                    }
                    if (p.isAlive() || hasDescendants(p)) {
                        killSignals(p);
                        LogUtils.getLogger().warn("yt-dlp process {} may still be running after shutdown", p.pid());
                    }
                }
            }, "Etched Plus process reaper");
            reaper.setDaemon(true);
            reaper.start();
        }
    }
}
