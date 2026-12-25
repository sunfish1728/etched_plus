package com.chenjin.etchedplus;

import com.chenjin.etchedplus.client.ToolStatus.*;
import com.mojang.logging.LogUtils;
import java.io.*;
import java.net.*;
import java.nio.file.*;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.*;

final class YtBinary implements AutoCloseable {
    private static final String BASE = "https://github.com/yt-dlp/yt-dlp/releases/";
    private final Path bin;
    private final boolean custom, auto;
    private final int hours;
    private final ScheduledThreadPoolExecutor timer = new ScheduledThreadPoolExecutor(2,r -> {
        Thread t = new Thread(r,"Etched Plus updates"); t.setDaemon(true); return t;
    });
    private record Executable(Path file,String sha) {}
    private volatile Executable executable;
    private volatile String tag = "-", error = "-";
    private volatile long checked;
    private volatile long retry;
    private long delay = 60;
    private volatile String processError = "-";

    void observedVersion(String version) {
        if (custom && version.matches("[a-zA-Z0-9._-]{1,64}")) { tag=version; part=new Part(State.READY,version,-1,""); }
    }

    void started() { processError="-"; }
    void failed(String key) {
        processError = key;
        LogUtils.getLogger().warn("yt-dlp process failed ({})", key);
    }
    private volatile boolean closed;
    private final Set<HttpURLConnection> connections=ConcurrentHashMap.newKeySet();
    private final EarlyCheck early=new EarlyCheck();
    private volatile JsRuntime js;
    private volatile Part part=new Part(State.DISABLED,"",-1,"");
    private final java.util.concurrent.atomic.AtomicBoolean pending=new java.util.concurrent.atomic.AtomicBoolean();
    private volatile long nextAction;
    // Shared across integrated-world changes. Hold a read stamp from validation through process exit.
    static final java.util.concurrent.locks.StampedLock use=new java.util.concurrent.locks.StampedLock();
    // A forced termination can return before the operating system reaps a child.
    private static final Set<ProcessHandle> stopping=ConcurrentHashMap.newKeySet();
    static void terminating(ProcessHandle process) {
        if (process.isAlive()) {
            stopping.add(process);
            process.onExit().thenRun(()->stopping.remove(process));
        }
    }
    private static final long POLL=TimeUnit.MILLISECONDS.toNanos(100);
    private static final long LOCK_WAIT=TimeUnit.SECONDS.toNanos(5);

    long idle(long deadline) throws IOException,InterruptedException {
        while (!closed) {
            long left=deadline-System.nanoTime();
            if (left<=0) throw new IOException("Tools still in use");
            long stamp=use.tryWriteLock(Math.min(left,POLL),TimeUnit.NANOSECONDS);
            if (stamp==0) continue;
            boolean ready=false;
            try {
                ready=stopping.stream().noneMatch(ProcessHandle::isAlive);
                if (ready) return stamp;
            } finally { if (!ready) use.unlockWrite(stamp); }
            // Do not block new imports while an old child is being reaped.
            TimeUnit.NANOSECONDS.sleep(Math.min(POLL,deadline-System.nanoTime()));
        }
        throw new InterruptedIOException();
    }

    long readStamp(ImportQueue.Ticket ticket) throws IOException,InterruptedException {
        long deadline=System.nanoTime()+LOCK_WAIT;
        while (!closed) {
            long left=ticket==null ? deadline-System.nanoTime() : ticket.remaining();
            if (left<=0) throw new IOException("Tools still in use");
            long stamp=use.tryReadLock(Math.min(left,POLL),TimeUnit.NANOSECONDS);
            if (stamp!=0) {
                try {
                    if (closed) throw new InterruptedIOException();
                    if (ticket!=null) ticket.remaining();
                    return stamp;
                } catch (IOException ex) { use.unlockRead(stamp); throw ex; }
            }
        }
        throw new InterruptedIOException();
    }
    void publish(Path tmp,Path target,Runnable published) throws IOException,InterruptedException {
        long stamp=idle(System.nanoTime()+LOCK_WAIT);
        try {
            if (closed) throw new InterruptedIOException();
            AudioFiles.publish(tmp,target);
            published.run();
        } finally { use.unlockWrite(stamp); }
    }
    static String reason(Exception ex) {
        String s=Objects.toString(ex.getMessage(),"");
        if (s.matches("(GitHub [a-zA-Z0-9._-]+ HTTP [0-9]+.*|[A-Za-z0-9 ._-]{1,100})") && !(ex instanceof FileSystemException))
            return s.substring(0,Math.min(100,s.length()));
        return ex.getClass().getSimpleName();
    }
    static Part progress(String version,long bytes,long total) {
        return new Part(State.DOWNLOADING,version,total<=0?-1:(int)Math.min(99,bytes*100/total),"");
    }
    Snapshot snapshot(boolean manage) {
        JsRuntime runtime=js;
        Part status=part;
        String failure=processError;
        if (status.state()==State.READY && failure.equals("cannot start executable"))
            status=new Part(State.FAILED,status.version(),-1,failure);
        return new Snapshot(status,runtime==null ? new Part(State.DISABLED,"",-1,"") : runtime.part,
                runtime==null?"":runtime.name(),manage,true,0);
    }
    void action(Action action) { if (js!=null) schedule(action,()->{}); }
    private void schedule(Action action,Runnable done) {
        if (closed || System.currentTimeMillis()<nextAction || !pending.compareAndSet(false,true)) {
            done.run();
            return;
        }
        nextAction=System.currentTimeMillis()+10000;
        try {
            timer.execute(()->{
                try {
                    long idle=idle(System.nanoTime()+LOCK_WAIT);
                    use.unlockWrite(idle);
                    if (closed) return;
                    if (action!=Action.REDOWNLOAD_RUNTIME) check(true,action==Action.REDOWNLOAD_YTDLP);
                    if (js!=null && action!=Action.REDOWNLOAD_YTDLP) js.force(action==Action.REDOWNLOAD_RUNTIME);
                } catch (InterruptedException stop) { Thread.currentThread().interrupt(); }
                catch (IOException busy) {
                    if (!closed) {
                        String detail=reason(busy);
                        Part old=part;
                        if (action!=Action.REDOWNLOAD_RUNTIME) part=new Part(old.state(),old.version(),old.percent(),detail);
                        if (js!=null && action!=Action.REDOWNLOAD_YTDLP) js.busy(detail);
                    }
                }
                finally { pending.set(false); done.run(); }
            });
        } catch (RejectedExecutionException stopped) { pending.set(false); done.run(); }
    }
    // Only trusted configured executables and the runtime selected by JsRuntime are probed.
    String probeVersion(String path) {
        long stamp=0;
        Process proc=null;
        RunFolder temp=null;
        try {
            stamp=readStamp(null);
            var builder=new ProcessBuilder(path,"--version").redirectErrorStream(true);
            try { temp=new RunFolder(bin); temp.use(builder); }
            catch (IOException readOnly) { /* a configured executable works without our folder */ }
            proc=builder.start();
            proc.getOutputStream().close();
            try (var output=proc.getInputStream()) {
                if (proc.waitFor(5,TimeUnit.SECONDS) && proc.exitValue()==0) {
                    String line=new String(output.readNBytes(Math.min(output.available(),256)),java.nio.charset.StandardCharsets.UTF_8);
                    var match=java.util.regex.Pattern.compile("(?m)^(?:deno )?(v?[0-9]+[.][0-9][0-9.]{0,50})").matcher(line);
                    if (match.find()) return match.group(1);
                }
            }
        } catch (InterruptedException ex) { Thread.currentThread().interrupt(); }
        catch (IOException ignored) { /* version unavailable */ }
        finally {
            var tree=proc==null ? List.<ProcessHandle>of() : RunFolder.tree(proc);
            if (proc!=null && proc.isAlive()) OnlineDownloader.killSignals(proc);
            if (temp!=null) temp.release(tree);
            if (stamp!=0) use.unlockRead(stamp);
        }
        return "";
    }
    private String version() { return tag.matches("[a-zA-Z0-9._-]{1,64}") && !tag.equals("-") && !tag.equals("admin-managed") ? tag : ""; }


    static final class EarlyCheck {
        private long next;
        synchronized boolean allow(long now) {
            if (now<next) return false;
            next=now+TimeUnit.MINUTES.toMillis(30);
            return true;
        }
    }
    void extractorFailed() {
        if (!auto || hours==0 || closed || !early.allow(System.currentTimeMillis())) return;
        try { timer.execute(()->{ if (System.currentTimeMillis()>=retry) check(true,false); }); }
        catch (RejectedExecutionException stopped) { /* shutting down */ }
    }
    String runtime() { return js==null ? null : js.runtime(); }
    void start(String mode,boolean download) {
        js=new JsRuntime(bin,mode,download,hours,this);
        timer.scheduleWithFixedDelay(js,0,1,TimeUnit.MINUTES);
        start();
    }

    YtBinary(Path bin, String override, boolean auto, int hours) {
        this.bin = bin.toAbsolutePath();
        timer.setRemoveOnCancelPolicy(true);
        try { AudioFiles.clean(this.bin, java.util.regex.Pattern.compile("(download|release|deno-(zip|bin|state))-[0-9]+[.]tmp")); }
        catch (IOException ex) { LogUtils.getLogger().warn("Cannot clean yt-dlp update files",ex); }
        RunFolder.sweep(this.bin);
        custom = !override.isBlank();
        this.auto = auto && !custom;
        this.hours = hours;
        if (custom) {
            try { executable = new Executable(Path.of(override).toAbsolutePath(),null); }
            catch (InvalidPathException ex) { error = "Invalid configured executable path"; }
            tag = "admin-managed";
        }
    }
    void start() {
        part=new Part(State.CHECKING,"",-1,"");
        if (!auto) {
            timer.execute(() -> check(false));
            return;
        }
        timer.scheduleWithFixedDelay(() -> {
            if (checked == 0 || retry != 0 || (hours > 0 &&
                    System.currentTimeMillis()-checked >= TimeUnit.HOURS.toMillis(hours))) check(false);
        },0,1,TimeUnit.MINUTES);
    }
    void update(Runnable done) { schedule(Action.CHECK_UPDATE,done); }
    net.minecraft.network.chat.Component statusMessage() {
        Executable current=executable;
        return DiscCommands.message("tool",String.valueOf(current==null ? bin : current.file),tag,
                checked==0 ? "-" : Instant.ofEpochMilli(checked).toString(),error,processError);
    }

    String status() {
        Executable current = executable;
        return "path="+(current == null ? bin : current.file)+" version="+tag+" checked="+
                (checked == 0 ? "-" : Instant.ofEpochMilli(checked))+" error="+error+" lastProcessError="+processError;
    }
    static String asset(String os, String arch, String sums) throws IOException {
        os = os.toLowerCase(Locale.ROOT);
        boolean arm = arch.equals("aarch64") || arch.equals("arm64");
        boolean x64 = arch.equals("amd64") || arch.equals("x86_64");
        if (os.startsWith("windows")) {
            if (arm && sums.contains("yt-dlp_arm64.exe")) return "yt-dlp_arm64.exe";
            if (arm || x64) return "yt-dlp.exe";
            if (arch.matches("x86|i[3-6]86")) return "yt-dlp_x86.exe";
        }
        if (os.startsWith("mac")) return "yt-dlp_macos";
        if (os.startsWith("linux") && (arm || x64)) return arm ? "yt-dlp_linux_aarch64" : "yt-dlp_linux";
        throw new IOException("Unsupported OS/architecture: "+os+"/"+arch);
    }
    static void verify(Path path, String expected) throws IOException {
        if (!AudioFiles.HASH.matcher(expected).matches() || !Files.isRegularFile(path,LinkOption.NOFOLLOW_LINKS)
                || !AudioFiles.copyAndHash(path,OutputStream.nullOutputStream(),128L<<20).equals(expected))
            throw new IOException("yt-dlp SHA-256 mismatch");
    }
    private boolean valid(Executable current) {
        if (current == null) return false;
        Path file = current.file;
        if (!Files.isExecutable(file) || !Files.isRegularFile(file)) return false;
        if (custom) return true; // explicitly trusted by server operator
        try { verify(file,current.sha); return true; }
        catch (IOException ex) { return false; }
    }
    Path verified() throws OnlineMedia.Failure {
        var current=executable;
        if (closed || !valid(current)) throw new OnlineMedia.Failure("unavailable");
        return current.file;
    }
    Path require(ImportQueue.Ticket ticket) throws Exception {
        return require(ticket,p->{});
    }
    Path require(ImportQueue.Ticket ticket,java.util.function.Consumer<Part> report) throws Exception {
        ticket.remaining();
        // A cached executable needs neither the update monitor nor a free scheduler thread.
        Executable current = executable;
        if (!closed && valid(current)) {
            ticket.remaining();
            if (!closed) return current.file;
        }
        Future<Path> check=timer.submit(this::requireBinary);
        try {
            Part last=null;
            while (true) {
                Part now=part;
                if (!now.equals(last)) { report.accept(now); last=now; }
                try { return check.get(Math.min(ticket.remaining(),TimeUnit.MILLISECONDS.toNanos(250)),TimeUnit.NANOSECONDS); }
                catch (TimeoutException waiting) { ticket.remaining(); }
                catch (ExecutionException ex) {
                    if (ex.getCause() instanceof OnlineMedia.Failure failure) throw failure;
                    throw ex;
                }
            }
        } finally { check.cancel(false); }
    }

    private synchronized Path requireBinary() throws IOException {
        if (closed) throw new OnlineMedia.Failure("unavailable");
        if (valid(executable)) return executable.file;
        check(false);
        if (closed || !valid(executable)) throw new OnlineMedia.Failure("binaryFailed",part.detail());
        return executable.file;
    }
    private void check(boolean force) { check(force,false); }
    private synchronized void check(boolean force,boolean reinstall) {
        if (closed || (!force && System.currentTimeMillis() < retry)) return;
        part=new Part(State.CHECKING,version(),-1,"");
        String detail="";
        try {
            if (custom) {
                if (!valid(executable)) throw new IOException("Configured executable unavailable");
                String detected=probeVersion(executable.file.toString());
                if (!detected.isEmpty()) { tag=detected; started(); }
                error = force ? "Configured path is managed by the administrator" : "-";
                return;
            }
            Path state = bin.resolve("release.txt");
            if (executable == null && Files.isRegularFile(state)) {
                var lines = Files.readAllLines(state);
                if (lines.size()==4 && lines.get(0).matches("[0-9.]+") && lines.get(1).matches("yt-dlp[._a-z0-9]*")) {
                    tag = lines.get(0);
                    checked = lines.get(3).matches("[0-9]{1,15}") ? Long.parseLong(lines.get(3)) : 0;
                    executable = new Executable(bin.resolve(lines.get(1)),lines.get(2));
                }
            }
            long now = System.currentTimeMillis();
            if (!force && executable != null && retry == 0 && checked != 0 &&
                    (hours == 0 || now-checked < TimeUnit.HOURS.toMillis(hours)) && valid(executable)) return;
            if (!force && !auto) {
                if (!valid(executable)) throw new IOException("Automatic yt-dlp downloads disabled");
                return;
            }
            checked = now;
            Files.createDirectories(bin);
            var buf = new ByteArrayOutputStream();
            String release = fetch("SHA2-256SUMS",buf,1<<20);
            String sums = buf.toString(java.nio.charset.StandardCharsets.UTF_8);
            String name = asset(System.getProperty("os.name"),System.getProperty("os.arch"),sums);
            Path target = bin.resolve(name);
            String expected = sums.lines().map(l -> l.trim().split("\\s+\\*?",2))
                    .filter(a -> a.length==2 && a[1].equals(name)).map(a -> a[0]).findFirst()
                    .orElseThrow(() -> new IOException("Missing checksum for "+name));
            if (reinstall || !release.equals(tag) || executable == null || !target.equals(executable.file) || !expected.equals(executable.sha) || !valid(executable)) {
                Path tmp = Files.createTempFile(bin,"download-", ".tmp");
                try {
                    try (var out = Files.newOutputStream(tmp)) {
                        if (!release.equals(fetch(name,out,128L<<20))) throw new IOException("Release changed during download");
                    }
                    verify(tmp,expected);
                    if (!name.endsWith(".exe") && !tmp.toFile().setExecutable(true,true)) throw new IOException("chmod failed");
                    if (closed) return;
                    publish(tmp,target,()->executable=new Executable(target,expected));
                } finally { Files.deleteIfExists(tmp); }
            }
            executable = new Executable(target,expected); tag = release;
            Path temp = Files.createTempFile(bin,"release-", ".tmp");
            try {
                Files.write(temp,List.of(tag,name,expected,Long.toString(now)));
                AudioFiles.publish(temp,state);
            } finally { Files.deleteIfExists(temp); }
            if (processError.equals("cannot start executable") && !probeVersion(target.toString()).isEmpty()) started();
            error = "-"; retry = 0; delay = 60;
        } catch (Exception ex) {
            detail=reason(ex);
            error = ex.toString();
            retry = System.currentTimeMillis()+delay*1000;
            LogUtils.getLogger().warn("yt-dlp check failed, retry in {} s: {}",delay,error);
            delay = Math.min(3600,delay*2);
        } finally {
            State state=valid(executable)?State.READY:custom?State.MISSING:!auto && !force?State.DISABLED:State.FAILED;
            part=new Part(state,state==State.READY?version():"",-1,detail);
        }
    }
    static URI redirect(URI uri,String location) throws IOException {
        if (location==null || location.isBlank()) throw new IOException("Missing redirect location");
        return uri.resolve(location);
    }
    // Slow connections may take long. A transfer without data ends at the read timeout.
    static final long TRANSFER=TimeUnit.MINUTES.toNanos(20);
    private static final int STALL=30000;
    // Both latest/download redirects must identify the same tagged release.
    String fetch(String name, OutputStream out, long left) throws IOException {
        return fetch(BASE,name,out,left);
    }
    String fetch(String base,String name,OutputStream out,long left) throws IOException {
        URI uri = URI.create(base+"latest/download/"+name);
        String release = null;
        long deadline = System.nanoTime()+TRANSFER;
        for (int i=0;i<6 && !closed;i++) {
            long remainingMs = TimeUnit.NANOSECONDS.toMillis(deadline-System.nanoTime());
            if (remainingMs<=0) throw new IOException("Release transfer timed out");
            if (!"https".equals(uri.getScheme()) || !Set.of("github.com","release-assets.githubusercontent.com",
                    "objects.githubusercontent.com","github-releases.githubusercontent.com").contains(uri.getHost()))
                throw new IOException("Unexpected release redirect");
            var c = (HttpURLConnection)uri.toURL().openConnection();
            connections.add(c);
            try {
                if (closed) throw new IOException("Release transfer aborted");
                c.setConnectTimeout((int)Math.min(15000,remainingMs));
                c.setReadTimeout((int)Math.min(STALL,remainingMs));
                c.setInstanceFollowRedirects(false);
                int code = c.getResponseCode();
                if (code>=300 && code<400) {
                    uri = redirect(uri,c.getHeaderField("Location"));
                    if (uri.toString().startsWith(base+"download/")) {
                        release = uri.getPath().split("/")[5];
                        if (!release.matches(base.equals(BASE)?"[0-9.]+":"v[0-9.]+")) throw new IOException("Unexpected release tag");
                    }
                    continue;
                }
                if (code!=200 || release==null) throw new IOException("GitHub "+name+" HTTP "+code+" tag="+release);
                long total=c.getContentLengthLong(),bytes=0;
                boolean payload=left==(128L<<20);
                if (payload) downloading(base,0,total);
                try (var in = c.getInputStream()) {
                    byte[] block = new byte[65536];
                    for (int n;(n=in.read(block))!=-1;) {
                        if (closed || System.nanoTime()>=deadline || (left-=n)<0)
                            throw new IOException("Release transfer aborted");
                        out.write(block,0,n);
                        if (payload) downloading(base,bytes+=n,total);
                    }
                }
                return release;
            } finally { c.disconnect(); connections.remove(c); }
        }
        throw new IOException("Release redirect failed");
    }
    private void downloading(String base,long bytes,long total) {
        if (base.equals(BASE)) part=progress(version(),bytes,total);
        else if (js!=null) js.downloading(bytes,total);
    }
    public void close() {
        closed = true;
        timer.shutdownNow();
        if (connections.isEmpty()) return;
        // Disconnecting waits for a blocked read, so never do it on the server thread.
        var abort=new Thread(()->connections.forEach(HttpURLConnection::disconnect),"Etched Plus update abort");
        abort.setDaemon(true);
        abort.start();
    }
}
