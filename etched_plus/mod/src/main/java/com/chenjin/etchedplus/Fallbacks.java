package com.chenjin.etchedplus;

import com.google.gson.*;
import com.chenjin.etchedplus.OnlineMedia.Failure;
import com.chenjin.etchedplus.SafeHttp.Problem;
import java.io.*;
import java.net.URI;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.function.IntConsumer;

final class Fallbacks {
    static final String BILI="https://www.bilibili.com/video/BV1ZE411S7NX?p=5", YT="https://youtu.be/jNQXAC9IVRw";
    static final String LIST="https://api.invidious.io/instances.json?sort_by=health";
    private static final String API="https://api.bilibili.com/x/player/";
    private final SafeHttp http;
    private boolean loading;
    private List<String> cached=List.of();
    private long refresh;
    Fallbacks(SafeHttp http) { this.http=http; }
    record Result(OnlineMedia media,String host) {}

    static boolean retry(String key) {
        return Set.of("binaryFailed","unavailable","failed","format","login","timeout").contains(key);
    }
    static boolean definitive(String message) {
        String s=message.toLowerCase(Locale.ROOT);
        return List.of("private video","video is private","video has been removed","video has been deleted",
                "removed by","video was removed","video was deleted","removed for violating","this video is no longer available",
                "video unavailable: deleted","this video has been blocked","uploader has closed","this video is live","members-only","members only","copyright claim",
                "permission denied","is live now","this live event will begin","premieres in","视频已删除","视频不存在")
                .stream().anyMatch(s::contains);
    }
    static long primaryDeadline(ImportQueue.Ticket ticket) throws Failure {
        return ticket.deadline-Math.min(ticket.remaining()/3,TimeUnit.SECONDS.toNanos(60));
    }
    static boolean cdn(String h) {
        return h.endsWith(".bilivideo.com") || h.endsWith(".bilivideo.cn");
    }
    /** Relays may hand media to a companion host under their own registrable domain. */
    static boolean relayMedia(String relay,String h) {
        if (h.equals(relay) || h.endsWith(".googlevideo.com")) return true;
        try {
            var own=com.google.common.net.InternetDomainName.from(relay);
            return own.isUnderPublicSuffix() && h.endsWith("."+own.topPrivateDomain());
        } catch (IllegalArgumentException|IllegalStateException invalid) { return false; }
    }
    static List<URI> media(JsonObject format) throws IOException {
        var urls=new ArrayList<URI>();
        var all=new ArrayList<JsonElement>();
        all.add(format.get("baseUrl"));
        if (format.has("backupUrl") && format.get("backupUrl").isJsonArray()) format.getAsJsonArray("backupUrl").forEach(all::add);
        for (var e:all) {
            try {
                var u=URI.create(e.getAsString());
                if (cdn(SafeHttp.host(u)) && !urls.contains(u) && urls.size()<3) urls.add(u);
            } catch (RuntimeException ignored) {}
        }
        if (urls.isEmpty()) throw new Problem("refused");
        return urls;
    }
    static String origin(String value) {
        try {
            URI u=URI.create(value);
            String host=SafeHttp.host(u);
            if (host.length()>128 || !host.contains(".") || host.matches("[0-9.]+") || u.getQuery()!=null
                    || !Set.of("","/").contains(u.getRawPath())) return null;
            return host;
        } catch (RuntimeException invalid) { return null; }
    }
    static List<String> filter(JsonElement data) {
        var hosts=new LinkedHashSet<String>();
        for (var row:data.getAsJsonArray()) {
            try {
                var pair=row.getAsJsonArray();
                var info=pair.get(1).getAsJsonObject();
                String host=origin(info.get("uri").getAsString());
                if ("https".equals(info.get("type").getAsString()) && host!=null && host.equalsIgnoreCase(pair.get(0).getAsString()))
                    hosts.add(host);
            } catch (RuntimeException ignored) {}
        }
        return List.copyOf(hosts);
    }
    List<String> list(ImportQueue.Ticket t) throws IOException {
        synchronized (this) {
            while (loading) {
                try { TimeUnit.NANOSECONDS.timedWait(this,Math.min(t.remaining(),100_000_000L)); }
                catch (InterruptedException ex) { Thread.currentThread().interrupt(); throw new Failure("cancelled"); }
            }
            t.remaining();
            if (System.currentTimeMillis()<refresh) return cached;
            loading=true;
        }
        try {
            var hosts=filter(http.json(LIST,false,t));
            if (hosts.isEmpty()) throw new Problem("bad_response");
            t.remaining();
            synchronized (this) {
                cached=hosts;
                refresh=System.currentTimeMillis()+TimeUnit.HOURS.toMillis(6);
                return cached;
            }
        } catch (IOException|RuntimeException ex) {
            t.remaining();
            synchronized (this) {
                if (!cached.isEmpty()) {
                    refresh=System.currentTimeMillis()+30000;
                    return cached;
                }
            }
            if (ex instanceof IOException io) throw io;
            throw new Problem("bad_response");
        } finally {
            synchronized (this) { loading=false; notifyAll(); }
        }
    }
    private static int duration(JsonObject o,String key,int minutes) throws IOException {
        int seconds=o.get(key).getAsBigDecimal().intValueExact();
        if (seconds<=0) throw new Problem("bad_response");
        if (seconds>minutes*60L) throw new Failure("long");
        return seconds;
    }
    static JsonObject audio(JsonArray formats,boolean bili) throws IOException {
        JsonObject best=null;
        long rank=-1;
        for (var item:formats) {
            if (!item.isJsonObject()) continue;
            var f=item.getAsJsonObject();
            try {
                String codec=f.get(bili?"codecs":"type").getAsString();
                if (bili?!codec.equals("mp4a.40.2"):!codec.matches("audio/mp4;\\s*codecs=\"mp4a\\.40\\.2\"")) continue;
                String key=bili?"bandwidth":"bitrate";
                long rate=f.has(key)?f.get(key).getAsLong():0;
                if (rate>rank && f.has(bili?"baseUrl":"url")) { best=f; rank=rate; }
            } catch (RuntimeException ignored) {}
        }
        if (best==null) throw new Problem("bad_response");
        return best;
    }
    private JsonElement bili(String path,ImportQueue.Ticket t) throws IOException {
        var response=http.json(API+path,true,t).getAsJsonObject();
        int code=response.get("code").getAsInt();
        if (code==-404 || code==62002 || code==62004) throw new Failure("failed");
        if (code!=0) throw new Problem(code==-412?"refused":"bad_response");
        return response.get("data");
    }
    private Result resolve(OnlineLink link,String host,int minutes,ImportQueue.Ticket t,Path file,long limit,IntConsumer progress) throws IOException {
        boolean youtube=link.youtube();
        String title,artist;
        int seconds;
        List<URI> urls;
        if (youtube) {
            String id=link.id().substring(3);
            URI root=URI.create("https://"+host+"/");
            var video=http.json(root+"api/v1/videos/"+id+"?local=true",false,t).getAsJsonObject();
            if (video.has("error") && definitive(video.get("error").getAsString())) throw new Failure("failed");
            if (!id.equals(video.get("videoId").getAsString())) throw new Problem("bad_response");
            if (video.has("liveNow") && video.get("liveNow").getAsBoolean()
                    || video.has("isUpcoming") && video.get("isUpcoming").getAsBoolean()) throw new Failure("live");
            seconds=duration(video,"lengthSeconds",minutes);
            title=OnlineMedia.label(video.get("title").getAsString(),id);
            artist=OnlineMedia.label(video.get("author").getAsString(),"Unknown");
            urls=List.of(root.resolve(audio(video.getAsJsonArray("adaptiveFormats"),false).get("url").getAsString()));
        } else {
            String[] parts=link.id().substring(5).split("\\?p=");
            String query=parts[0].startsWith("BV")?"bvid="+parts[0]:"aid="+parts[0].substring(2);
            JsonObject page=null;
            for (var element:bili("pagelist?"+query,t).getAsJsonArray()) {
                var p=element.getAsJsonObject();
                if (p.get("page").getAsInt()==Integer.parseInt(parts[1])) { page=p; break; }
            }
            if (page==null) throw new Problem("bad_response");
            seconds=duration(page,"duration",minutes);
            title=OnlineMedia.label(page.get("part").getAsString(),parts[0]);
            artist="Bilibili";
            long cid=page.get("cid").getAsBigDecimal().longValueExact();
            if (cid<=0) throw new Problem("bad_response");
            var data=bili("playurl?"+query+"&cid="+cid+"&fnval=16",t).getAsJsonObject();
            if (data.has("timelength") && data.get("timelength").getAsLong()>minutes*60000L) throw new Failure("long");
            urls=media(audio(data.getAsJsonObject("dash").getAsJsonArray("audio"),true));
        }
        for (int i=0;;i++) {
            try { save(urls.get(i),youtube,host,t,file,limit,progress); break; }
            catch (Problem ex) { if (i+1>=urls.size()) throw ex; }
        }
        return new Result(new OnlineMedia(link.id(),title,artist,"m4a","",seconds),host);
    }
    private void save(URI url,boolean youtube,String host,ImportQueue.Ticket t,Path file,long limit,IntConsumer progress) throws IOException {
        var head=new ByteArrayOutputStream();
        try (var out=file==null?head:Files.newOutputStream(file,StandardOpenOption.CREATE,StandardOpenOption.TRUNCATE_EXISTING,LinkOption.NOFOLLOW_LINKS)) {
            http.transfer(url,h->youtube?relayMedia(host,h):cdn(h),!youtube,file==null,t,limit,out,progress);
        }
        if (file==null && !head.toString(java.nio.charset.StandardCharsets.ISO_8859_1).startsWith("ftyp",4))
            throw new Problem("bad_response");
    }
    Result fetch(OnlineLink link,int minutes,ImportQueue.Ticket t,Path file,long limit,IntConsumer progress,
                 List<? extends String> configured,boolean auto) throws IOException {
        var hosts=new LinkedHashSet<String>();
        if (link.youtube()) {
            for (String raw:configured) {
                String h=origin(raw);
                if (h!=null) hosts.add(h);
                if (hosts.size()==3) break;
            }
        } else hosts.add("");
        IOException last=new Problem("no_instance");
        var tried=new HashSet<String>();
        for (int round=0;round<2;round++) {
            if (round==1) {
                if (!link.youtube() || !auto || tried.size()>=3) break;
                hosts.addAll(list(t));
            }
            for (String host:hosts) {
                if (tried.size()>=3) break;
                if (!tried.add(host)) continue;
                t.remaining();
                try { return resolve(link,host,minutes,t,file,limit,progress); }
                catch (Failure ex) { throw ex; }
                catch (IOException ex) { last=ex; }
                catch (RuntimeException malformed) { last=new Problem("bad_response"); }
            }
        }
        throw last;
    }
}
