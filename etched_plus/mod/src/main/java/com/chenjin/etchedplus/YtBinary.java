package com.chenjin.etchedplus;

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
        if (custom && version.matches("[a-zA-Z0-9._-]{1,64}")) tag = version+" (admin-managed)";
    }

    void failed(String key) {
        processError = key;
        LogUtils.getLogger().warn("yt-dlp process failed ({})", key);
    }
    private volatile boolean closed;
    private final Set<HttpURLConnection> connections=ConcurrentHashMap.newKeySet();
    private final EarlyCheck early=new EarlyCheck();
    private JsRuntime js;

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
        try { timer.execute(()->check(false,true)); }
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
        if (!auto) {
            timer.execute(() -> check(false));
            return;
        }
        timer.scheduleWithFixedDelay(() -> {
            if (checked == 0 || retry != 0 || (hours > 0 &&
                    System.currentTimeMillis()-checked >= TimeUnit.HOURS.toMillis(hours))) check(false);
        },0,1,TimeUnit.MINUTES);
    }
    void update(Runnable done) { timer.execute(() -> { check(true); done.run(); }); }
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
    Path require(ImportQueue.Ticket ticket) throws Exception {
        ticket.remaining();
        // A cached executable needs neither the update monitor nor a free scheduler thread.
        Executable current = executable;
        if (!closed && valid(current)) {
            ticket.remaining();
            if (!closed) return current.file;
        }
        return ticket.awaitBinary(timer.submit(this::requireBinary));
    }

    private synchronized Path requireBinary() throws IOException {
        if (closed) throw new OnlineMedia.Failure("unavailable");
        if (valid(executable)) return executable.file;
        check(false);
        if (closed || !valid(executable)) throw new OnlineMedia.Failure("unavailable",error);
        return executable.file;
    }
    private void check(boolean force) { check(force,false); }
    private synchronized void check(boolean force,boolean early) {
        if (closed || (!force && System.currentTimeMillis() < retry)) return;
        try {
            if (custom) {
                if (!valid(executable)) throw new IOException("Configured executable unavailable");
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
            if (!force && !early && executable != null && retry == 0 && checked != 0 &&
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
            if (force || !release.equals(tag) || executable == null || !target.equals(executable.file) || !expected.equals(executable.sha) || !valid(executable)) {
                Path tmp = Files.createTempFile(bin,"download-", ".tmp");
                try {
                    try (var out = Files.newOutputStream(tmp)) {
                        if (!release.equals(fetch(name,out,128L<<20))) throw new IOException("Release changed during download");
                    }
                    verify(tmp,expected);
                    if (!name.endsWith(".exe") && !tmp.toFile().setExecutable(true,true)) throw new IOException("chmod failed");
                    if (closed) return;
                    AudioFiles.publish(tmp,target);
                } finally { Files.deleteIfExists(tmp); }
            }
            executable = new Executable(target,expected); tag = release;
            Path temp = Files.createTempFile(bin,"release-", ".tmp");
            try {
                Files.write(temp,List.of(tag,name,expected,Long.toString(now)));
                AudioFiles.publish(temp,state);
            } finally { Files.deleteIfExists(temp); }
            error = "-"; retry = 0; delay = 60;
        } catch (Exception ex) {
            error = ex.toString();
            retry = System.currentTimeMillis()+delay*1000;
            LogUtils.getLogger().warn("yt-dlp check failed, retry in {} s: {}",delay,error);
            delay = Math.min(3600,delay*2);
        }
    }
    static URI redirect(URI uri,String location) throws IOException {
        if (location==null || location.isBlank()) throw new IOException("Missing redirect location");
        return uri.resolve(location);
    }
    // Both latest/download redirects must identify the same tagged release.
    String fetch(String name, OutputStream out, long left) throws IOException {
        return fetch(BASE,name,out,left);
    }
    String fetch(String base,String name,OutputStream out,long left) throws IOException {
        URI uri = URI.create(base+"latest/download/"+name);
        String release = null;
        long deadline = System.nanoTime()+TimeUnit.SECONDS.toNanos(120);
        for (int i=0;i<6 && !closed;i++) {
            long remainingMs = TimeUnit.NANOSECONDS.toMillis(deadline-System.nanoTime());
            if (remainingMs<=0) throw new IOException("Release transfer timed out");
            if (!"https".equals(uri.getScheme()) || !Set.of("github.com","release-assets.githubusercontent.com",
                    "objects.githubusercontent.com","github-releases.githubusercontent.com").contains(uri.getHost()))
                throw new IOException("Unexpected release redirect");
            var c = (HttpURLConnection)uri.toURL().openConnection();
            connections.add(c);
            try {
                c.setConnectTimeout((int)Math.min(15000,remainingMs));
                c.setReadTimeout((int)Math.min(30000,remainingMs));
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
                try (var in = c.getInputStream()) {
                    byte[] block = new byte[65536];
                    for (int n;(n=in.read(block))!=-1;) {
                        if (closed || System.nanoTime()>=deadline || (left-=n)<0)
                            throw new IOException("Release transfer aborted");
                        out.write(block,0,n);
                    }
                }
                return release;
            } finally { c.disconnect(); connections.remove(c); }
        }
        throw new IOException("Release redirect failed");
    }
    public void close() {
        closed = true;
        timer.shutdownNow();
        connections.forEach(HttpURLConnection::disconnect);
    }
}
