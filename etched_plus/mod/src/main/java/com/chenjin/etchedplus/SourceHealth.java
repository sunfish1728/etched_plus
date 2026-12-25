package com.chenjin.etchedplus;

import com.chenjin.etchedplus.client.SourceStatus.*;
import com.chenjin.etchedplus.OnlineMedia.Failure;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import net.minecraftforge.common.ForgeConfigSpec;

final class SourceHealth {
    private final OnlineDownloader downloader;
    private final Fallbacks fallbacks;
    private final Map<Source,Observation> results=new EnumMap<>(Source.class);
    private final ImportQueue checks=new ImportQueue(1,0);
    private final EnumSet<Source> pending=EnumSet.noneOf(Source.class);
    private final java.util.concurrent.atomic.AtomicLongArray generations=new java.util.concurrent.atomic.AtomicLongArray(Source.values().length);
    private long sequence;
    private boolean checking;
    private volatile boolean stopped;
    private record Work(Source source,long generation,long order) {}
    record Plan(Work first,Work second) {}
    synchronized Plan plan(OnlineLink link) {
        Source primary=link.youtube()?Source.YOUTUBE:Source.BILIBILI;
        return new Plan(start(primary),start(backup(primary)));
    }
    void bind(ImportQueue.Ticket t,Plan plan) throws Failure {
        t.plan=plan;
        t.sourceValid=()->valid(plan.first);
        t.remaining();
    }
    private Work start(Source s) {
        return new Work(s,generations.get(s.ordinal()),++sequence);
    }
    private boolean valid(Work w) {
        return !stopped && generations.get(w.source.ordinal())==w.generation && enabled(w.source);
    }
    private long nextCheck;
    private record Observation(boolean ok,String reason,String detail,long time,long order) {}
    SourceHealth(OnlineDownloader downloader,Fallbacks fallbacks) {
        this.downloader=downloader;
        this.fallbacks=fallbacks;
    }
    private static ForgeConfigSpec.BooleanValue setting(Source s) {
        return switch(s) {
            case YOUTUBE -> Config.YOUTUBE;
            case BILIBILI -> Config.BILI;
            case BILIBILI_DIRECT -> Config.DIRECT;
            case YOUTUBE_RELAY -> Config.RELAY;
        };
    }
    static Source main(Source s) {
        return s==Source.YOUTUBE_RELAY?Source.YOUTUBE:s==Source.BILIBILI_DIRECT?Source.BILIBILI:s;
    }
    static Source backup(Source s) {
        return s==Source.YOUTUBE?Source.YOUTUBE_RELAY:Source.BILIBILI_DIRECT;
    }
    static boolean enabled(Source s) {
        return Config.bool(Config.ONLINE) && Config.bool(setting(main(s))) && Config.bool(setting(s));
    }
    void set(Source s,boolean on) {
        if (Config.bool(setting(s))==on) return;
        setting(s).set(on); // Forge autosaves synchronously, outside the health lock.
        synchronized (this) {
            for (Source row:Source.values()) if (row==s || main(row)==s) {
                generations.incrementAndGet(row.ordinal());
                results.remove(row);
                pending.remove(row);
            }
        }
    }
    private static String reason(Exception e) {
        if (e instanceof SafeHttp.Problem) return e.getMessage();
        if (e instanceof TimeoutException) return "timeout";
        if (e instanceof Failure f) return switch(f.key) {
            case "binaryFailed","unavailable" -> "no_tool";
            case "timeout" -> "timeout";
            case "login","region" -> "refused";
            case "format" -> "bad_response";
            default -> "network";
        };
        return "network";
    }
    private synchronized void record(Work work,Exception error,String host) {
        Source s=work.source;
        var previous=results.get(s);
        if (!valid(work) || previous!=null && previous.order>work.order) return;
        results.put(s,new Observation(error==null,error==null?"":reason(error),host,System.currentTimeMillis(),work.order));
    }
    private Fallbacks.Result fetch(OnlineLink link,int minutes,ImportQueue.Ticket t,Path file,long limit,
                                   OnlineDownloader.Progress progress) throws IOException {
        return fallbacks.fetch(link,minutes,t,file,limit,progress::percent,Config.INSTANCES.get(),Config.bool(Config.AUTO_LIST));
    }
    record Download(OnlineMedia media,Work work,String host) {
        Source source() { return work.source; }
    }
    void verified(Download download,boolean ok) {
        record(download.work,ok?null:new Failure("format"),download.host);
    }
    Download download(OnlineLink link,OnlineDownloader.Options opt,OnlineDownloader.Progress progress,
                         ImportQueue.Ticket t,ImportLog log,long limit,String prefix,Path file) throws Exception {
        if (t.plan==null) bind(t,plan(link));
        Work first=t.plan.first,second=t.plan.second;
        t.remaining();
        boolean use=valid(second);
        if (use) t.attemptDeadline=Fallbacks.primaryDeadline(t);
        try {
            var media=downloader.primary(link,opt,progress,t,log,limit,prefix);
            return new Download(media,first,"");
        } catch (Failure|TimeoutException error) {
            if (log.definitive || error instanceof Failure f && !Fallbacks.retry(f.key)) throw error;
            record(first,error,"");
            if (!use || !valid(second)) throw error;
            log.line("Primary failed: "+reason(error));
        } finally { t.attemptDeadline=t.deadline; }
        t.remaining();
        t.sourceValid=()->valid(second);
        OnlineDownloader.await(t.writer,t);
        t.remaining();
        progress.stage("retry");
        Files.deleteIfExists(file);
        try {
            var result=fetch(link,opt.minutes(),t,file,limit,progress);
            return new Download(result.media(),second,result.host());
        } catch (IOException ex) {
            if (ex instanceof Failure f) throw f;
            record(second,ex,"");
            log.line("Fallback failed: "+reason(ex));
            throw new Failure(reason(ex).equals("timeout")?"timeout":"failed");
        }
    }

    synchronized Snapshot snapshot(boolean manage) {
        long now=System.currentTimeMillis();
        var rows=new ArrayList<Entry>();
        for (Source s:Source.values()) {
            var o=results.get(s);
            Health h=!enabled(s)?Health.DISABLED:pending.contains(s)?Health.CHECKING:o==null?Health.UNKNOWN:o.ok?Health.OK:Health.DOWN;
            if (h==Health.DOWN && main(s)==s && enabled(backup(s))) {
                var other=results.get(backup(s));
                if (other!=null && other.ok) h=Health.BACKUP_ONLY;
            }
            rows.add(new Entry(s,Config.bool(setting(s)),h,o==null?"":o.reason,o==null?"":o.detail,
                    o==null?-1:Math.max(0,(now-o.time)/1000)));
        }
        return new Snapshot(List.copyOf(rows),manage,true,checking,now);
    }
    synchronized boolean check(boolean force) {
        long now=System.currentTimeMillis();
        if (stopped || checking || now<nextCheck) return false;
        var batch=Arrays.stream(Source.values()).filter(SourceHealth::enabled)
                .filter(s->force || !results.containsKey(s) || now-results.get(s).time>=1800000).map(this::start).toList();
        if (batch.isEmpty()) return false;
        batch.forEach(w->pending.add(w.source));
        checking=true;
        nextCheck=now+10000;
        var worker=new Thread(()->{
            try {
                for (var work:batch) {
                    if (valid(work)) probe(work);
                    synchronized (this) { pending.remove(work.source); }
                }
            } finally { synchronized (this) { pending.clear(); checking=false; } }
        },"Etched Plus source check");
        worker.setDaemon(true);
        worker.start();
        return true;
    }
    private void probe(Work work) {
        Source s=work.source;
        var link=OnlineLink.parse(main(s)==Source.YOUTUBE?Fallbacks.YT:Fallbacks.BILI);
        var progress=new OnlineDownloader.Progress() {
            public void stage(String key) {}
            public void percent(int n) {}
        };
        try (var t=checks.acquire(UUID.randomUUID(),System.nanoTime()+TimeUnit.SECONDS.toNanos(60),()->true)) {
            t.sourceValid=()->valid(work);
            t.remaining();
            String host="";
            if (main(s)==s) {
                var opt=new OnlineDownloader.Options(20,30,AudioFiles.MAX,Config.COOKIES.get(),List.copyOf(Config.EXTRA.get()));
                downloader.primary(link,opt,progress,t,new ImportLog(),AudioFiles.MAX,null);
            } else host=fetch(link,20,t,null,AudioFiles.MAX,progress).host();
            record(work,null,host);
        } catch (Exception error) {
            record(work,error instanceof ExecutionException && error.getCause() instanceof Exception e?e:error,"");
        }
    }
    synchronized void stop() { stopped=true; pending.clear(); checking=false; checks.stop(); }
}
