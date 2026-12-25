package com.chenjin.etchedplus;

import com.chenjin.etchedplus.client.ToolStatus.*;
import com.mojang.logging.LogUtils;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;
import java.util.zip.ZipInputStream;

final class JsRuntime implements Runnable {
    private static final String BASE="https://github.com/denoland/deno/releases/";
    private static final long MAX=384L<<20;
    private static final boolean WINDOWS=File.separatorChar=='\\';
    private final Path bin;
    private final String mode;
    private final boolean download;
    private final int hours;
    private final YtBinary releases;
    private long next,delay=60;
    volatile Part part=new Part(State.CHECKING,"",-1,"");
    private String version="";
    String name() {
        Selection s=selected;
        return s==null || s.value==null ? "" : s.value.split(":",2)[0];
    }
    void busy(String detail) {
        Part old=part;
        part=new Part(old.state(),old.version(),old.percent(),detail);
    }
    void downloading(long bytes,long total) { part=YtBinary.progress(version,bytes,total); }
    synchronized void force(boolean reinstall) {
        next=0;
        check(System.getProperty("os.name"),System.getProperty("os.arch"),System.currentTimeMillis(),true,reinstall);
    }
    private boolean initialized;
    private record Selection(String value,Path managed,String digest) {}
    private volatile Selection selected;
    private final Path target;

    JsRuntime(Path bin,String mode,boolean download,int hours,YtBinary releases) {
        this.bin=bin; this.mode=mode.isBlank()?"auto":mode.strip(); this.download=download; this.hours=hours; this.releases=releases;
        target=bin.resolve(WINDOWS?"deno.exe":"deno");
    }

    static String asset(String os,String arch) throws IOException {
        os=os.toLowerCase(Locale.ROOT);
        String cpu=switch (arch.toLowerCase(Locale.ROOT)) {
            case "amd64","x86_64","x64" -> "x86_64";
            case "arm64","aarch64" -> "aarch64";
            default -> throw new IOException("Unsupported Deno architecture");
        };
        String platform=os.startsWith("windows")?"pc-windows-msvc":os.startsWith("linux")?"unknown-linux-gnu":
                os.startsWith("mac") || os.startsWith("darwin")?"apple-darwin":null;
        if (platform==null) throw new IOException("Unsupported Deno OS");
        return "deno-"+cpu+"-"+platform+".zip";
    }
    /** The published file is wrong. Trying again soon cannot help. */
    static final class Invalid extends IOException {
        Invalid(String reason) { super(reason); }
    }
    private static final Pattern DIGEST=Pattern.compile("(?<![a-zA-Z0-9])[a-fA-F0-9]{64}(?![a-zA-Z0-9])");
    private static final Pattern LISTED=Pattern.compile("[a-fA-F0-9]{64}(?:\\s+\\*?(\\S+))?");
    // Deno's Windows files are PowerShell Get-FileHash output. Long values may continue on an indented line.
    private static final Pattern HASH=Pattern.compile("(?m)^Hash\\s*:\\s*[a-fA-F0-9]{64}\\s*$");
    private static final Pattern FILE=Pattern.compile("(?m)^Path\\s*:\\s*(?:.*[\\\\/])?([^\\\\/\\r\\n]*?)\\s*$");
    static String checksum(String text,String name) throws IOException {
        text=text.strip().replaceAll("\\r?\\n[ \\t]+(?=\\S)","");
        var digest=DIGEST.matcher(text);
        if (!digest.find()) throw new Invalid("Invalid Deno checksum");
        String value=digest.group().toLowerCase(Locale.ROOT), file=null;
        boolean known=!digest.find();
        var listed=LISTED.matcher(text);
        if (listed.matches()) file=listed.group(1);
        else {
            known&=HASH.matcher(text).find();
            var path=FILE.matcher(text);
            if (path.find()) file=path.group(1);
        }
        if (!known || file!=null && !file.equals(name)) throw new Invalid("Invalid Deno checksum");
        return value;
    }
    static void unpack(InputStream input,String name,OutputStream output) throws IOException {
        try (var zip=new ZipInputStream(input)) {
            var entry=zip.getNextEntry();
            // Never resolve archive paths. Only a single top-level executable is allowed.
            if (entry==null || !entry.getName().equals(name)) throw new Invalid("Unexpected Deno zip entry");
            byte[] block=new byte[65536];
            long left=MAX;
            for (int n;(n=zip.read(block))!=-1;) {
                if ((left-=n)<0) throw new Invalid("Deno too large");
                output.write(block,0,n);
            }
            if (left==MAX || zip.getNextEntry()!=null) throw new Invalid("Invalid Deno archive");
        }
    }
    private static boolean usable(Path p) {
        return p!=null && p.isAbsolute() && Files.isRegularFile(p) && Files.isExecutable(p);
    }
    static String select(String mode,Path managed,String path) {
        return select(mode,managed,path,null);
    }
    private static String select(String mode,Path managed,String path,Path excluded) {
        if (mode.equalsIgnoreCase("none")) return null;
        if (!mode.isBlank() && !mode.equalsIgnoreCase("auto")) {
            try {
                Path p=Path.of(mode);
                if (!usable(p)) return null;
                String name=p.getFileName().toString().toLowerCase(Locale.ROOT).replaceFirst("\\.exe$","");
                return switch (name) {
                    case "node","bun","deno" -> name+":"+p;
                    case "nodejs" -> "node:"+p;
                    case "qjs","quickjs","qjs-ng" -> "quickjs:"+p;
                    default -> null;
                };
            } catch (InvalidPathException invalid) { return null; }
        }
        if (usable(managed)) return "deno:"+managed;
        if (path!=null) for (String name:List.of("deno","node","bun"))
            for (String dir:path.split(File.pathSeparator)) try {
                if (WINDOWS && dir.length()>=2 && dir.startsWith("\"") && dir.endsWith("\""))
                    dir=dir.substring(1,dir.length()-1);
                if (dir.isBlank()) continue;
                Path p=Path.of(dir).resolve(name+(WINDOWS?".exe":""));
                if (!usable(p)) continue;
                if (excluded!=null && Files.exists(excluded,LinkOption.NOFOLLOW_LINKS)
                        && Files.isSameFile(p,excluded)) continue;
                return name+":"+p;
            } catch (IOException | InvalidPathException ignored) {}
        return null;
    }
    private static String hash(Path path,long max) throws IOException {
        return AudioFiles.copyAndHash(path,OutputStream.nullOutputStream(),max);
    }
    String runtime() { return runtime(System.getenv("PATH")); }
    String runtime(String path) {
        Selection current=selected;
        if (current==null || current.managed==null) return current==null ? null : current.value;
        try {
            if (!Files.isSymbolicLink(current.managed) && usable(current.managed)
                    && hash(current.managed,MAX).equals(current.digest)) return current.value;
        } catch (IOException ignored) { /* use system runtime */ }
        return select("auto",null,path,target);
    }
    public void run() {
        check(System.getProperty("os.name"),System.getProperty("os.arch"),System.currentTimeMillis());
    }
    void check(String os,String arch,long now) {
        check(os,arch,now,false,false);
    }
    private synchronized void check(String os,String arch,long now,boolean force,boolean reinstall) {
        if (now<next) return;
        part=new Part(State.CHECKING,version,-1,"");
        String detail="";
        try {
            Path state=bin.resolve("deno.txt");
            boolean auto=mode.equalsIgnoreCase("auto");
            String name;
            try { name=auto ? asset(os,arch) : ""; }
            catch (IOException unsupported) {
                detail="Unsupported Deno platform";
                next=Long.MAX_VALUE;
                choose(null,null);
                if (download) LogUtils.getLogger().warn("Managed Deno unavailable on {}/{}",os,arch);
                return;
            }
            try {
                String old="",verified="";
                long checked=0;
                if (auto && usable(target) && !Files.isSymbolicLink(target) && Files.isRegularFile(state)) {
                    var lines=Files.readAllLines(state);
                    if (lines.size()==5 && lines.get(1).equals(name) && lines.get(4).matches("[0-9]{1,15}")
                            && hash(target,MAX).equals(lines.get(3))) {
                        version=lines.get(0).matches("v[0-9.]{1,63}")?lines.get(0):"";
                        verified=lines.get(3);
                        old=lines.get(2);
                        checked=Long.parseLong(lines.get(4));
                    }
                }
                choose(checked>0 ? target : null,verified);
                if (!auto || !download) { next=Long.MAX_VALUE; return; }
                if (!force && checked>0 && (hours==0 || now-checked<TimeUnit.HOURS.toMillis(hours))) {
                    next=hours==0 ? Long.MAX_VALUE : checked+TimeUnit.HOURS.toMillis(hours);
                    return;
                }
                Files.createDirectories(bin);
                var sums=new ByteArrayOutputStream();
                String tag=releases.fetch(BASE,name+".sha256sum",sums,4096);
                String expected=checksum(sums.toString(java.nio.charset.StandardCharsets.UTF_8),name);
                String digest=!reinstall && expected.equals(old) && checked>0 ? verified : install(name,tag,expected,target);
                Path tmp=Files.createTempFile(bin,"deno-state-", ".tmp");
                try {
                    Files.write(tmp,List.of(tag,name,expected,digest,Long.toString(now)));
                    AudioFiles.publish(tmp,state);
                } finally { Files.deleteIfExists(tmp); }
                version=tag;
                choose(target,digest);
                next=hours==0 ? Long.MAX_VALUE : now+TimeUnit.HOURS.toMillis(hours);
                delay=60;
            } catch (Exception ex) {
                detail=YtBinary.reason(ex);
                if (!initialized || !auto || !usable(target)) choose(null,null);
                boolean retry=auto && download;
                String type=ex.getClass().getSimpleName();
                LogUtils.getLogger().warn("Deno check failed ({})",detail.equals(type) ? type : type+": "+detail);
                if (ex instanceof Invalid) {
                    next=retry && hours>0 ? now+TimeUnit.HOURS.toMillis(hours) : Long.MAX_VALUE;
                    delay=60;
                } else {
                    next=retry ? System.currentTimeMillis()+delay*1000 : Long.MAX_VALUE;
                    delay=Math.min(3600,delay*2);
                }
            }
        } finally {
            State state=mode.equalsIgnoreCase("none")?State.DISABLED:!name().isEmpty()?State.READY:
                    detail.isEmpty()?State.MISSING:State.FAILED;
            String detected=state!=State.READY ? "" : selected.managed!=null ? version :
                    releases.probeVersion(selected.value.substring(selected.value.indexOf(':')+1));
            part=new Part(state,detected,-1,detail);
        }
    }
    private void choose(Path managed,String digest) {
        String value=select(mode,managed,System.getenv("PATH"),target);
        if (value==null && !mode.equalsIgnoreCase("auto") && !mode.equalsIgnoreCase("none"))
            LogUtils.getLogger().warn("Invalid jsRuntime setting, expected an absolute path to a supported executable");
        if (!initialized || !Objects.equals(value,selected.value))
            LogUtils.getLogger().info("yt-dlp JS runtime: {}",value==null?"none":value);
        selected=new Selection(value,managed,digest);
        initialized=true;
    }
    // A verified GNU/Linux release may still lack its dynamic loader on musl.
    private static void probe(Path tmp) throws IOException {
        Process process=new ProcessBuilder(tmp.toAbsolutePath().toString(),"--version")
                .redirectOutput(ProcessBuilder.Redirect.DISCARD).redirectError(ProcessBuilder.Redirect.DISCARD).start();
        try {
            if (!process.waitFor(5,TimeUnit.SECONDS) || process.exitValue()!=0)
                throw new IOException("Deno version check failed");
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new InterruptedIOException();
        } finally { if (process.isAlive()) process.destroyForcibly(); }
    }
    private String install(String name,String tag,String expected,Path target) throws IOException,InterruptedException {
        Path zip=Files.createTempFile(bin,"deno-zip-", ".tmp");
        try {
            try (var out=Files.newOutputStream(zip)) {
                if (!tag.equals(releases.fetch(BASE,name,out,128L<<20))) throw new IOException("Deno release changed");
            }
            if (!expected.equals(hash(zip,128L<<20))) throw new Invalid("Deno SHA-256 mismatch");
            Path tmp=Files.createTempFile(bin,"deno-bin-", ".tmp");
            try {
                try (var out=Files.newOutputStream(tmp)) {
                    unpack(Files.newInputStream(zip),target.getFileName().toString(),out);
                }
                if (!WINDOWS && !tmp.toFile().setExecutable(true,true)) throw new IOException("chmod failed");
                if (Thread.currentThread().isInterrupted()) throw new InterruptedIOException();
                String digest=hash(tmp,MAX);
                if (name.endsWith("-linux-gnu.zip")) probe(tmp);
                releases.publish(tmp,target,()->choose(target,digest));
                return digest;
            } finally { Files.deleteIfExists(tmp); }
        } finally { Files.deleteIfExists(zip); }
    }
}
