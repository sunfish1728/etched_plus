package com.chenjin.etchedplus;

import com.chenjin.etchedplus.audio.AudioFormatSniffer;
import com.chenjin.etchedplus.OnlineMedia.Failure;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.IntConsumer;

class OnlineDownloader implements AutoCloseable {
    record Options(int minutes, int timeout, long capacity, String cookies, List<? extends String> extra) {}
    interface Progress {
        void stage(String key);
        void percent(int value);
    }
    private final YtBinary binary;
    private final Path tmp;
    private final AudioStore store;
    private final Set<Process> running = ConcurrentHashMap.newKeySet();
    private final ExecutorService pipes = Executors.newCachedThreadPool(r -> {
        var t = new Thread(r,"Etched Plus downloader output"); t.setDaemon(true); return t;
    });
    private boolean closed;

    OnlineDownloader(YtBinary binary, Path tmp, AudioStore store) {
        this.binary = binary; this.tmp = tmp.toAbsolutePath(); this.store = store;
    }

    static List<String> args(Path exe, OnlineLink link, Options opt, String format, String output, long limit) {
        var cmd = new ArrayList<>(List.of(exe.toString(),"--ignore-config","--no-playlist","--no-warnings",
                "--newline","--socket-timeout",Integer.toString(Math.min(30,opt.timeout)),
                "--encoding","utf-8","--no-cache-dir","--no-plugin-dirs","--downloader","native","--fixup","never"));
        if (format == null) cmd.add("-J");
        else cmd.addAll(List.of("-f",format,"--no-part","--max-filesize",Long.toString(limit),
                "--progress","--progress-template","download:[download] %(progress._percent_str)s","-o",output));
        if (!opt.cookies.isBlank()) cmd.addAll(List.of("--cookies",Path.of(opt.cookies).toAbsolutePath().toString()));
        cmd.addAll(opt.extra);
        cmd.add("--"); cmd.add(link.url());
        return cmd;
    }

    static OnlineLink expand(OnlineLink link, ImportQueue.Ticket ticket) throws IOException {
        if (!link.id().startsWith("b23:")) return link;
        var c = (HttpURLConnection)new URL(link.url()).openConnection();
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
            return download(link,opt,progress,ticket);
        }
    }

    AudioStore.Entry download(OnlineLink link, Options opt, Progress progress, ImportQueue.Ticket ticket) throws Exception {
        ticket.remaining();
        var hit = store.online(link.id());
        if (hit!=null) return hit;
        long limit = Math.min(AudioFiles.MAX,opt.capacity-store.used(null));
        if (limit<=0) throw new Failure("full");
        progress.stage("binary");
        Path exe = binary.require(ticket);
        Files.createDirectories(tmp);
        String prefix = "online-"+UUID.randomUUID()+".";
        String template = tmp.toString().replace("%","%%")+File.separator+prefix+"%(ext)s";
        progress.stage("info");
        String json = run(args(exe,link,opt,null,null,limit),ticket,null,null,limit);
        OnlineMedia media = OnlineMedia.select(json,opt.minutes);
        binary.observedVersion(media.version());
        if (link.youtube() && !link.id().equals("yt:"+media.id())) throw new Failure("failed");
        try {
            progress.percent(0);
            run(args(binary.require(ticket),link,opt,media.format(),template,limit),ticket,progress::percent,prefix,limit);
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
            return store.add(result,media.title(),opt.capacity,source,ticket).join();
        } finally {
            try (var files = Files.newDirectoryStream(tmp,prefix+"*")) {
                for (Path f : files) Files.deleteIfExists(f);
            }
        }
    }

    private static String read(InputStream input, int max, IntConsumer progress) throws IOException {
        var buf = new StringBuilder();
        try (var reader = new InputStreamReader(input,StandardCharsets.UTF_8)) {
            char[] chunk = new char[8192];
            StringBuilder line = new StringBuilder();
            int last = -1;
            for (int n;(n=reader.read(chunk))!=-1;) {
                buf.append(chunk,0,Math.min(n,max-buf.length()));
                if (progress!=null) for (int i=0;i<n;i++) {
                    if (chunk[i]=='\n' || chunk[i]=='\r') {
                        int value = OnlineMedia.percent(line.toString());
                        if (value>last) { progress.accept(value); last=value; }
                        line.setLength(0);
                    } else if (line.length()<512) line.append(chunk[i]);
                }
            }
        }
        return buf.toString();
    }
    ProcessBuilder process(List<String> args) { return new ProcessBuilder(args); }

    private String run(List<String> args,ImportQueue.Ticket ticket,IntConsumer progress,String prefix,long limit) throws Exception {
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
        try {
            proc.getOutputStream().close();
            var out = pipes.submit(() -> read(proc.getInputStream(),prefix==null ? 8<<20 : 32768,progress));
            var err = pipes.submit(() -> read(proc.getErrorStream(),32768,progress));
            while (!proc.waitFor(Math.min(ticket.remaining(),TimeUnit.MILLISECONDS.toNanos(200)),TimeUnit.NANOSECONDS)) {
                ticket.remaining();
                if (prefix!=null) try (var files = Files.newDirectoryStream(tmp,prefix+"*")) {
                    for (Path f : files) try {
                        if (Files.size(f)>limit) throw new Failure("full");
                    } catch (NoSuchFileException ignored) { /* completed fragment */ }
                }
            }
            String detail = err.get(ticket.remaining(),TimeUnit.NANOSECONDS).strip();
            String stdout = out.get(ticket.remaining(),TimeUnit.NANOSECONDS);
            if (proc.exitValue()!=0) {
                String key = detail.contains("[PYI-") ? "unavailable" : OnlineMedia.error(detail);
                binary.failed("exit "+proc.exitValue()+" ("+key+")");
                throw new Failure(key,detail);
            }
            return stdout;
        } finally {
            if (proc.isAlive()) kill(proc);
            running.remove(proc);
        }
    }
    private static void kill(Process process) {
        var children = process.descendants().toList();
        for (int i=children.size()-1;i>=0;i--) children.get(i).destroyForcibly();
        process.destroyForcibly();
        try { process.waitFor(2,TimeUnit.SECONDS); }
        catch (InterruptedException ex) { Thread.currentThread().interrupt(); }
    }
    public synchronized void close() {
        closed = true;
        running.forEach(OnlineDownloader::kill);
        pipes.shutdownNow();
        binary.close();
    }
}
