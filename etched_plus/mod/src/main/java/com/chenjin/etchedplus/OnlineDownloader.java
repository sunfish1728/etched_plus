package com.chenjin.etchedplus;

import com.chenjin.etchedplus.audio.AudioFormatSniffer;
import com.chenjin.etchedplus.OnlineMedia.Failure;
import com.mojang.logging.LogUtils;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.nio.ByteBuffer;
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
        default void binary(com.chenjin.etchedplus.client.ToolStatus.Part part) {}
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
        this(binary,tmp,store,new SafeHttp());
    }
    OnlineDownloader(YtBinary binary,Path tmp,AudioStore store,SafeHttp http) {
        sources=new SourceHealth(this,new Fallbacks(http));
        this.binary = binary; this.tmp = tmp.toAbsolutePath(); this.store = store;
        RunFolder.sweep(this.tmp);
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
        CompletableFuture<AudioStore.Entry> submitted=null;
        try {
            Files.createDirectories(tmp);
            submitted=attempt(link,opt,progress,ticket,log,limit);
            return await(submitted,ticket);
        } catch (ExecutionException ex) {
            if (ex.getCause() instanceof IOException io && io.getMessage()!=null
                    && (io.getMessage().contains("quota") || io.getMessage().contains("storage is full")))
                throw new Failure("full",io.getMessage());
            if (ex.getCause() instanceof Failure failure) throw failure;
            throw ex;
        } finally {
            if (submitted==null) ticket.writer=ticket.writer.whenComplete((v,error)->store.release(limit));
            else submitted.whenComplete((entry,error)->store.release(limit));
        }
    }

    // Never cancel the store's future: it owns the input and reservation through commit.
    static <T> T await(CompletableFuture<T> future,ImportQueue.Ticket ticket) throws Exception {
        while (true) {
            try { return future.get(Math.min(ticket.remaining(),TimeUnit.MILLISECONDS.toNanos(100)),TimeUnit.NANOSECONDS); }
            catch (TimeoutException waiting) { ticket.remaining(); }
        }
    }

    static final List<String> CLIENTS=List.of("","web_safari","tv");
    static List<String> clientArgs(List<String> args,OnlineLink link,String client) {
        if (link.youtube() && !client.isEmpty()) {
            if (!CLIENTS.contains(client)) throw new IllegalArgumentException("Unknown player client");
            // yt-dlp uses the last dictionary for each extractor. Edit only that value.
            String flag="--extractor-args";
            for (int i=args.size()-3;i>0;i--) {
                String arg=args.get(i);
                String prefix=arg.startsWith(flag+"=") ? flag+"=" : "";
                if (prefix.isEmpty() && !args.get(i-1).equals(flag)) continue;
                String value=arg.substring(prefix.length());
                if (!value.regionMatches(true,0,"youtube:",0,8)) continue;
                var options=new StringJoiner(";");
                for (String option:value.substring(8).split(";")) {
                    if (!option.isEmpty() && !option.split("=",2)[0].trim().equalsIgnoreCase("player_client"))
                        options.add(option);
                }
                args.set(i,prefix+"youtube:"+options.add("player_client="+client));
                return args;
            }
            args.addAll(args.size()-2,List.of(flag,"youtube:player_client="+client));
        }
        return args;
    }

    final SourceHealth sources;

    OnlineMedia primary(OnlineLink link,Options opt,Progress progress,ImportQueue.Ticket ticket,
                        ImportLog log,long limit,String prefix) throws Exception {
        progress.stage("binary");
        binary.require(ticket,progress::binary);
        // Without a JS runtime yt-dlp skips YouTube's player script (2.5 MB, often throttled), which usually works and
        // takes seconds instead of a minute. Its media links are refused about half the time, or very slow (with a runtime
        // too); another lookup gets new ones.
        for (int i=0;link.youtube() && i<3;i++) {
            log.plain=true;
            log.hurry=i<2;
            log.extractor=log.forbidden=log.slow=false;
            try { return extract(link,opt,progress,ticket,log,limit,prefix,""); }
            catch (Failure failure) {
                if (log.definitive || !Fallbacks.retry(failure.key)) throw failure;
                ticket.remaining();
                discard(ticket,prefix);
                if (log.forbidden || log.slow) continue;
                if (binary.runtime()==null && !log.extractor) throw failure;
                break;
            } finally { log.plain=log.hurry=false; }
        }
        for (String client:link.youtube()?CLIENTS:List.of("")) {
            if (link.youtube() && client.isEmpty() && binary.runtime()==null) continue; // same as above
            log.extractor=false;
            try {
                return extract(link,opt,progress,ticket,log,limit,prefix,client);
            } catch (Failure failure) {
                if (log.definitive || !log.extractor || !link.youtube() || !Fallbacks.retry(failure.key)
                        || client.equals(CLIENTS.get(CLIENTS.size()-1))) throw failure;
                discard(ticket,prefix);
            }
        }
        throw new Failure("failed");
    }
    private void discard(ImportQueue.Ticket ticket,String prefix) throws Exception {
        if (prefix==null) return;
        await(ticket.writer,ticket);
        cleanup(prefix);
    }

    OnlineMedia extract(OnlineLink link,Options opt,Progress progress,ImportQueue.Ticket ticket,
                                ImportLog log,long limit,String prefix,String client) throws Exception {
        progress.stage(client.isEmpty() && !log.again?"info":"retry");
        log.again=true;
        OnlineMedia media;
        long stamp=binary.readStamp(ticket);
        try {
            Path exe=binary.verified();
            String runtime=log.plain ? null : binary.runtime();
            String json=run(clientArgs(args(exe,link,opt,null,null,limit,runtime),link,client),ticket,null,null,limit,log);
            try { media=OnlineMedia.select(json,opt.minutes); }
            catch (RuntimeException malformed) { log.extractor=true; throw new Failure("format"); }
            catch (Failure ex) {
                if ("format".equals(ex.key)) { log.extractor=true; if (!log.plain) binary.extractorFailed(); }
                throw ex;
            }
            binary.observedVersion(media.version());
            if (link.youtube() && !link.id().equals("yt:"+media.id())) throw new Failure("failed");
            progress.percent(0);
            run(clientArgs(args(binary.verified(),link,opt,media.format(),"-",limit,runtime),link,client),
                    ticket,progress::percent,prefix==null?"":prefix,limit,log);
        } finally { YtBinary.use.unlockRead(stamp); }
        return media;
    }

    private CompletableFuture<AudioStore.Entry> attempt(OnlineLink link,Options opt,Progress progress,ImportQueue.Ticket ticket,
                                     ImportLog log,long limit) throws Exception {
        String prefix="online-"+UUID.randomUUID()+".";
        CompletableFuture<AudioStore.Entry> submitted=null;
        try {
            var download=sources.download(link,opt,progress,ticket,log,limit,prefix,tmp.resolve(prefix+"audio"));
            var media=download.media();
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
                default -> {
                    sources.verified(download,false);
                    throw new Failure("format",sniff.reason());
                }
            }
            if (sniff.durationMs()>60000L*opt.minutes+1000) throw new Failure("long");
            int seconds=media.seconds();
            if (download.source()==com.chenjin.etchedplus.client.SourceStatus.Source.YOUTUBE_RELAY) {
                try { seconds=(int)AudioFormatSniffer.relaySeconds(result,opt.minutes*60,ticket::remaining); }
                catch (Failure failure) { throw failure; }
                catch (IOException invalid) {
                    sources.verified(download,false);
                    throw new Failure("format");
                }
                if (seconds>opt.minutes*60) throw new Failure("long");
            }
            ticket.remaining();
            if (!SourceHealth.enabled(download.source())) throw new Failure("disabled");
            sources.verified(download,true);
            var source = new AudioStore.Source(link.id(),link.url(),media.title(),media.artist(),seconds);
            synchronized (this) {
                if (closed) throw new Failure("unavailable");
            }
            ticket.remaining();
            submitted=store.add(result,media.title(),opt.capacity,source,ticket,opt.owner(),opt.ownerQuota());
            return submitted;
        } finally {
            if (submitted==null) ticket.writer=ticket.writer.thenRun(()->cleanup(prefix));
            else submitted.whenComplete((entry,error)->cleanup(prefix));
        }
    }

    private void cleanup(String prefix) {
        try (var files = Files.newDirectoryStream(tmp,prefix+"*")) {
            for (Path f : files) Files.deleteIfExists(f);
        } catch (IOException ex) { LogUtils.getLogger().warn("Cannot remove import temporary file",ex); }
    }

    static String capture(InputStream input,Path target,long limit) throws IOException {
        try (input; var output=Files.newOutputStream(target,StandardOpenOption.CREATE_NEW)) {
            byte[] buffer=new byte[32768];
            while (true) {
                int n;
                try { n=input.read(buffer); }
                catch (IOException pipe) { throw new Failure("failed"); }
                if (n<0) break;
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
    private static String probeBytes(InputStream input) throws IOException {
        byte[] bytes=input.readNBytes(4096);
        String head=new String(bytes,StandardCharsets.ISO_8859_1);
        if (bytes.length<16 || !(head.startsWith("ftyp",4) || head.startsWith("OggS")
                || ByteBuffer.wrap(bytes).getInt()==0x1a45dfa3)) throw new Failure("format");
        return "";
    }
    ProcessBuilder process(List<String> args) { return new ProcessBuilder(args); }

    static String output(Future<String> out,ImportQueue.Ticket ticket,boolean writing) throws Exception {
        try {
            while (true) {
                try { return out.get(Math.min(ticket.remaining(),100_000_000L),TimeUnit.NANOSECONDS); }
                catch (TimeoutException waiting) { ticket.remaining(); }
            }
        } catch (ExecutionException ex) {
            ticket.remaining();
            if (ex.getCause() instanceof Failure failure) throw failure;
            if (ex.getCause() instanceof IOException io) {
                if (writing) throw io; // capture already classified pipe reads. Disk errors are terminal.
                throw new Failure("failed");
            }
            throw ex;
        }
    }

    Future<String> writeAudio(InputStream input,Path target,long limit,ImportQueue.Ticket ticket) {
        // A queued writer must also signal completion. Never cancel this future.
        var done=new CompletableFuture<Void>();
        var future=pipes.submit(()->{
            try {
                ticket.remaining();
                return capture(input,target,limit);
            } finally { done.complete(null); }
        });
        ticket.writer=done;
        return future;
    }

    private String run(List<String> args,ImportQueue.Ticket ticket,IntConsumer progress,String prefix,long limit,ImportLog log) throws Exception {
        log.exit="n/a"; log.extractor=false;
        var builder = process(args);
        // Keep the standalone executable isolated from external media programs and user caches.
        builder.environment().put("PATH",tmp.resolve("no-external-tools").toString());
        var temp = new RunFolder(tmp);
        temp.use(builder);
        Process proc = null;
        try {
            synchronized (this) {
                if (closed) throw new Failure("unavailable");
                ticket.remaining();
                try { proc = builder.start(); }
                catch (IOException ex) {
                    binary.failed("cannot start executable");
                    throw new Failure("unavailable",ex.toString());
                }
                binary.started();
                running.add(proc);
            }
            return run(proc,ticket,progress,prefix,limit,log,temp);
        } finally { if (proc==null) temp.release(List.of()); }
    }
    private String run(Process proc,ImportQueue.Ticket ticket,IntConsumer progress,String prefix,long limit,
                       ImportLog log,RunFolder temp) throws Exception {
        Future<String> out = null, err = null;
        boolean writing=prefix!=null && !prefix.isEmpty();
        long[] began={0};
        int[] done={0};
        IntConsumer watched=progress==null ? null : n->{
            synchronized (done) { if (began[0]==0) began[0]=System.nanoTime(); done[0]=n; }
            progress.accept(n);
        };
        try {
            proc.getOutputStream().close();
            try {
                if (writing) out=writeAudio(proc.getInputStream(),tmp.resolve(prefix+"audio"),limit,ticket);
                else out=pipes.submit(()->prefix==null ? read(proc.getInputStream(),8<<20,null,null) :
                        probeBytes(proc.getInputStream()));
                err = pipes.submit(() -> read(proc.getErrorStream(),32768,watched,log));
            } catch (RejectedExecutionException busy) {
                throw new Failure("busy",busy.toString());
            }
            while (!proc.waitFor(Math.min(ticket.remaining(),TimeUnit.MILLISECONDS.toNanos(200)),TimeUnit.NANOSECONDS)) {
                ticket.remaining();
                if (out.isDone()) {
                    String value=output(out,ticket,writing);
                    if ("".equals(prefix)) return value;
                }
                if (writing && log.hurry) synchronized (done) {
                    if (began[0]!=0 && tooSlow(System.nanoTime()-began[0],done[0],ticket.remaining())) {
                        log.slow=true;
                        throw new Failure("timeout");
                    }
                }
            }
            log.exit=Integer.toString(proc.exitValue());
            String detail = output(err,ticket,false).strip();
            if (proc.exitValue()!=0) {
                log.definitive|=Fallbacks.definitive(detail);
                if (writing) output(out,ticket,true);
                if (log.extractor && !log.plain) binary.extractorFailed();
                String key = detail.contains("[PYI-") ? "unavailable" : OnlineMedia.error(detail);
                binary.failed("exit "+proc.exitValue()+" ("+key+")");
                throw new Failure(key);
            }
            return output(out,ticket,writing);
        } finally {
            if (out!=null && !writing) out.cancel(true);
            if (err!=null) err.cancel(true);
            var tree=RunFolder.tree(proc);
            if (proc.isAlive() || hasDescendants(proc)) kill(proc,ticket.attemptDeadline);
            closeQuietly(proc.getInputStream());
            closeQuietly(proc.getErrorStream());
            running.remove(proc);
            temp.release(tree);
        }
    }
    /** After 20 seconds, whether a download at this speed would miss the deadline and a new one could still make it. */
    static boolean tooSlow(long elapsed,int percent,long remaining) {
        return elapsed>=TimeUnit.SECONDS.toNanos(20) && remaining>TimeUnit.SECONDS.toNanos(45)
                && (double)elapsed*(99-percent)/(percent+1)>remaining; // percent is rounded down
    }
    private static void closeQuietly(Closeable c) {
        if (c==null) return;
        try { c.close(); } catch (IOException ignored) {}
    }
    private static boolean hasDescendants(Process process) {
        try (var stream = process.descendants()) { return stream.findAny().isPresent(); }
        catch (UnsupportedOperationException ex) { return false; }
    }
    static void killSignals(Process process) {
        List<ProcessHandle> children;
        try (var stream = process.descendants()) { children = stream.toList(); }
        catch (UnsupportedOperationException ex) { children = List.of(); }
        for (int i=children.size()-1;i>=0;i--) {
            YtBinary.terminating(children.get(i));
            children.get(i).destroyForcibly();
        }
        try { YtBinary.terminating(process.toHandle()); }
        catch (UnsupportedOperationException ignored) {}
        process.destroyForcibly();
    }
    private void kill(Process process,long expires) {
        killSignals(process);
        long now=System.nanoTime();
        long deadline=now+Math.min(expires-now,TimeUnit.SECONDS.toNanos(2));
        try {
            long left = deadline-System.nanoTime();
            if (left>0) process.waitFor(left,TimeUnit.NANOSECONDS);
        } catch (InterruptedException ex) { Thread.currentThread().interrupt(); }
        if (process.isAlive() || hasDescendants(process)) {
            try {
                pipes.execute(()->{
                    try {
                        if (!process.waitFor(2,TimeUnit.SECONDS) || hasDescendants(process)) killSignals(process);
                    } catch (InterruptedException ex) { Thread.currentThread().interrupt(); }
                });
            } catch (RejectedExecutionException busy) {
                // Already signalled and tracked by YtBinary until exit.
                LogUtils.getLogger().warn("No free reaper for yt-dlp process {}",process.pid());
            }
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
        sources.stop();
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
