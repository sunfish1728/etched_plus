package com.chenjin.etchedplus;

import com.google.gson.*;
import com.google.gson.stream.*;
import com.chenjin.etchedplus.OnlineMedia.Failure;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.*;
import org.apache.http.config.*;
import org.apache.http.client.config.RequestConfig;
import org.apache.http.client.methods.HttpGet;
import org.apache.http.impl.client.HttpClients;

final class SafeHttp {
    static final int JSON=2<<20;
    interface DNS { InetAddress[] resolve(String host) throws IOException; }
    interface Transport {
        Reply get(URI uri,InetAddress[] ips,boolean bili,boolean probe,ImportQueue.Ticket ticket) throws IOException;
    }
    record Reply(int status,String location,long length,InputStream body,Closeable release) implements Closeable {
        public void close() throws IOException { release.close(); }
    }
    static final class Problem extends IOException {
        Problem(String reason) { super(reason); }
    }
    private static final ThreadFactory THREADS=r->{ var t=new Thread(r,"Etched Plus HTTP"); t.setDaemon(true); return t; };
    private static final ExecutorService RESOLVERS=new ThreadPoolExecutor(0,16,30,TimeUnit.SECONDS,new SynchronousQueue<>(),THREADS);
    private static final ScheduledThreadPoolExecutor TIMER=new ScheduledThreadPoolExecutor(1,THREADS);
    static {
        TIMER.setRemoveOnCancelPolicy(true);
        TIMER.setKeepAliveTime(5,TimeUnit.SECONDS);
        TIMER.allowCoreThreadTimeOut(true);
    }
    private final Map<String,Long> cooldown=new ConcurrentHashMap<>();
    private final DNS dns;
    private final Transport transport;
    SafeHttp() { this(InetAddress::getAllByName,SafeHttp::connect); }
    SafeHttp(DNS dns,Transport transport) { this.dns=dns; this.transport=transport; }

    static boolean external(InetAddress ip) {
        if (ip.isAnyLocalAddress() || ip.isLoopbackAddress() || ip.isSiteLocalAddress()
                || ip.isLinkLocalAddress() || ip.isMulticastAddress()) return false;
        byte[] b=ip.getAddress();
        int a=b[0]&255,c=b[1]&255;
        if (b.length==16) return (a&224)==32 && !(a==32 && c==2);
        return a!=0 && a<224 && !(a==100 && (c&192)==64) && !(a==198 && (c==18 || c==19));
    }
    static String host(URI u) {
        if (!"https".equalsIgnoreCase(u.getScheme()) || u.getHost()==null || u.getRawUserInfo()!=null
                || u.getFragment()!=null || u.getPort()!=-1 && u.getPort()!=443 || u.toString().length()>16384)
            throw new IllegalArgumentException("Invalid origin");
        return u.getHost().toLowerCase(Locale.ROOT);
    }
    private InetAddress[] resolve(String host,ImportQueue.Ticket t) throws IOException {
        t.remaining();
        Future<InetAddress[]> task;
        try { task=RESOLVERS.submit(()->dns.resolve(host)); }
        catch (RejectedExecutionException ex) { throw new Problem("network"); }
        try {
            long end=System.nanoTime()+TimeUnit.SECONDS.toNanos(5);
            InetAddress[] ips;
            while (true) {
                long left=Math.min(t.remaining(),end-System.nanoTime());
                if (left<=0) throw new Problem("timeout");
                try { ips=task.get(Math.min(left,100_000_000L),TimeUnit.NANOSECONDS); break; }
                catch (TimeoutException waiting) { /* recheck cancellation */ }
            }
            if (ips.length==0 || !Arrays.stream(ips).allMatch(SafeHttp::external)) throw new Problem("refused");
            return ips;
        } catch (InterruptedException ex) { Thread.currentThread().interrupt(); throw new Failure("cancelled"); }
        catch (ExecutionException ex) { throw new Problem("network"); }
        finally { task.cancel(true); }
    }
    static Reply connect(URI uri,InetAddress[] ips,boolean bili,boolean probe,ImportQueue.Ticket t) throws IOException {
        int ms=(int)Math.max(1,Math.min(10000,t.remaining()/1000000));
        var request=new HttpGet(uri);
        request.setHeader("User-Agent","Mozilla/5.0");
        if (bili) request.setHeader("Referer","https://www.bilibili.com/");
        if (probe) request.setHeader("Range","bytes=0-4095");
        // Bilibili's CDN answers 567 to media requests without a range.
        else if (bili && Fallbacks.cdn(uri.getHost().toLowerCase(Locale.ROOT))) request.setHeader("Range","bytes=0-");
        request.setConfig(RequestConfig.custom().setConnectTimeout(ms).setSocketTimeout(ms).build());
        // Pin the checked addresses while preserving TLS hostname validation.
        var client=HttpClients.custom().disableRedirectHandling().disableCookieManagement().disableAutomaticRetries()
                .setDefaultConnectionConfig(ConnectionConfig.custom().setMessageConstraints(
                        MessageConstraints.custom().setMaxLineLength(16384).setMaxHeaderCount(100).build()).build())
                .disableContentCompression().setDnsResolver(name->ips).build();
        var watch=TIMER.scheduleAtFixedRate(()->{
            if (t.cancelled || !t.sourceValid.getAsBoolean() || System.nanoTime()>=t.attemptDeadline) request.abort();
        },100,100,TimeUnit.MILLISECONDS);
        Closeable release=()->{ watch.cancel(false); request.abort(); client.close(); };
        try {
            t.remaining();
            var response=client.execute(request);
            var location=response.getFirstHeader("Location");
            var e=response.getEntity();
            int status=response.getStatusLine().getStatusCode();
            if (status==206 && !probe) {
                var range=response.getFirstHeader("Content-Range");
                if (range==null || e==null || !range.getValue().equals("bytes 0-"+(e.getContentLength()-1)+"/"+e.getContentLength()))
                    throw new Problem("bad_response");
            }
            return new Reply(status,location==null?null:location.getValue(),e==null?0:e.getContentLength(),
                    e==null?InputStream.nullInputStream():e.getContent(),release);
        } catch (IOException|RuntimeException ex) { release.close(); throw ex; }
    }
    JsonElement json(String url,boolean bili,ImportQueue.Ticket t) throws IOException {
        var uri=URI.create(url);
        var out=new ByteArrayOutputStream();
        try { transfer(uri,host(uri)::equals,bili,false,t,JSON,out,n->{}); }
        catch (Failure f) {
            if ("full".equals(f.key)) throw new Problem("bad_response");
            throw f;
        }
        try (var reader=new JsonReader(new StringReader(out.toString(StandardCharsets.UTF_8)))) {
            var value=new Gson().getAdapter(JsonElement.class).read(reader);
            if (reader.peek()!=JsonToken.END_DOCUMENT || value.isJsonNull()) throw new Problem("bad_response");
            return value;
        } catch (RuntimeException|StackOverflowError|IOException ex) { throw new Problem("bad_response"); }
    }
    void transfer(URI uri,Predicate<String> allowed,boolean bili,boolean probe,ImportQueue.Ticket t,long limit,
                  OutputStream out,IntConsumer progress) throws IOException {
        try {
            boolean relayApi=!bili && uri.getPath().startsWith("/api/v1/videos/");
            for (int hop=0;hop<=3;hop++) {
                t.remaining();
                String name=host(uri);
                if (!allowed.test(name)) throw new Problem("refused");
                if (cooldown.getOrDefault(name,0L)>System.currentTimeMillis()) throw new Problem("rate_limited");
                var ips=resolve(name,t);
                t.remaining();
                try (var r=transport.get(uri,ips,bili,probe,t)) {
                    if (Set.of(301,302,303,307,308).contains(r.status) && r.location!=null) {
                        uri=uri.resolve(r.location);
                        continue;
                    }
                    if (Set.of(401,403,412,429).contains(r.status)) {
                        long now=System.currentTimeMillis();
                        cooldown.values().removeIf(expiry->expiry<=now);
                        if (cooldown.size()<1024) cooldown.put(name,now+60000);
                    }
                    if (r.status>=400 && relayApi) {
                        t.remaining();
                        byte[] bytes=r.body.readNBytes(16385);
                        if (bytes.length<=16384) {
                            try {
                                var error=JsonParser.parseString(new String(bytes,StandardCharsets.UTF_8)).getAsJsonObject().get("error");
                                if (error!=null && Fallbacks.definitive(error.getAsString())) throw new Failure("failed");
                            } catch (RuntimeException | StackOverflowError malformed) { /* keep HTTP status */ }
                        }
                    }
                    if (r.status==429) throw new Problem("rate_limited");
                    if (r.status==403 || r.status==412 || r.status==401) throw new Problem("refused");
                    if (r.status!=200 && r.status!=206) throw new Problem("bad_response");
                    if (r.length>limit) throw new Failure("full");
                    byte[] buffer=new byte[32768];
                    long total=0;
                    int last=-1;
                    while (true) {
                        t.remaining();
                        int n=r.body.read(buffer);
                        t.remaining();
                        if (n<0) break;
                        if ((total+=n)>limit) throw new Failure("full");
                        out.write(buffer,0,n);
                        if (probe && total>=16) return;
                        int pct=r.length>0?(int)Math.min(100,total*100/r.length):0;
                        if (pct>last) { progress.accept(pct); last=pct; }
                    }
                    if (total==0 || probe || r.length>=0 && total!=r.length) throw new Problem("bad_response");
                    return;
                }
            }
            throw new Problem("refused");
        } catch (Failure|Problem ex) { throw ex; }
        catch (SocketTimeoutException ex) { throw new Problem("timeout"); }
        catch (IOException|RuntimeException ex) { t.remaining(); throw new Problem("network"); }
    }
}
