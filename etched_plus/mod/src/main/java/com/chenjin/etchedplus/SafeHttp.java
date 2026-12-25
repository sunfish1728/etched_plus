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
import javax.net.ssl.*;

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
    private static void abort(Socket socket) {
        // Close the plain socket. SSLSocket.close may wait for a blocked handshake or write.
        try { socket.close(); } catch (IOException ignored) {}
    }
    /** One GET without proxy, redirects, cookies or retries. Callers check the URI with host(); plain http is for local tests. */
    static Reply connect(URI uri,InetAddress[] ips,boolean bili,boolean probe,ImportQueue.Ticket t) throws IOException {
        boolean tls=!"http".equalsIgnoreCase(uri.getScheme());
        int port=uri.getPort()!=-1?uri.getPort():tls?443:80;
        var current=new java.util.concurrent.atomic.AtomicReference<Socket>();
        var watch=TIMER.scheduleAtFixedRate(()->{
            var open=current.get();
            if (open!=null && (t.cancelled || !t.sourceValid.getAsBoolean() || System.nanoTime()>=t.attemptDeadline)) abort(open);
        },100,100,TimeUnit.MILLISECONDS);
        Closeable release=()->{ watch.cancel(false); var open=current.get(); if (open!=null) abort(open); };
        try {
            // Use only the checked addresses.
            Socket socket=null;
            IOException failed=new ConnectException("No address");
            for (var ip:ips) {
                int ms=(int)Math.max(1,Math.min(10000,t.remaining()/1000000));
                var next=new Socket(Proxy.NO_PROXY);
                current.set(next);
                try {
                    next.connect(new InetSocketAddress(ip,port),ms);
                    next.setSoTimeout(ms);
                    socket=next;
                    break;
                } catch (IOException ex) { abort(next); failed=ex; }
            }
            if (socket==null) throw failed;
            t.remaining();
            if (tls) {
                // The original host name gives SNI and certificate validation.
                SSLSocketFactory factory;
                try { factory=SSLContext.getDefault().getSocketFactory(); }
                catch (java.security.NoSuchAlgorithmException ex) { throw new IOException(ex); }
                var secure=(SSLSocket)factory.createSocket(socket,uri.getHost().replaceAll("[\\[\\]]",""),port,true);
                var parameters=secure.getSSLParameters();
                parameters.setEndpointIdentificationAlgorithm("HTTPS");
                secure.setSSLParameters(parameters);
                secure.startHandshake();
                socket=secure;
            }
            var ascii=URI.create(uri.toASCIIString());
            String path=ascii.getRawPath()==null || ascii.getRawPath().isEmpty()?"/":ascii.getRawPath();
            var request=new StringBuilder("GET ").append(path);
            if (ascii.getRawQuery()!=null) request.append('?').append(ascii.getRawQuery());
            request.append(" HTTP/1.1\r\nHost: ").append(ascii.getHost());
            if (uri.getPort()!=-1) request.append(':').append(port);
            request.append("\r\nUser-Agent: Mozilla/5.0\r\nAccept: */*\r\nAccept-Encoding: identity\r\nConnection: close\r\n");
            if (bili) request.append("Referer: https://www.bilibili.com/\r\n");
            if (probe) request.append("Range: bytes=0-4095\r\n");
            // Bilibili's CDN answers 567 to media requests without a range.
            else if (bili && Fallbacks.cdn(uri.getHost().toLowerCase(Locale.ROOT))) request.append("Range: bytes=0-\r\n");
            var output=socket.getOutputStream();
            output.write(request.append("\r\n").toString().getBytes(StandardCharsets.US_ASCII));
            output.flush();
            return response(new BufferedInputStream(socket.getInputStream(),16384),probe,release);
        } catch (IOException|RuntimeException ex) { release.close(); throw ex; }
    }

    static final int MAX_LINE=16384, MAX_HEADERS=100;
    private static IOException malformed(String what) { return new ProtocolException("Invalid HTTP "+what); }
    private static String line(InputStream in) throws IOException {
        var line=new StringBuilder();
        for (int b;(b=in.read())!='\n';) {
            if (b<0) throw new EOFException("Truncated HTTP response");
            if (line.length()>=MAX_LINE) throw new ProtocolException("HTTP line exceeds the maximum length");
            line.append((char)b);
        }
        int end=line.length()-1;
        if (end>=0 && line.charAt(end)=='\r') line.setLength(end);
        for (int i=0;i<line.length();i++) {
            char c=line.charAt(i);
            if (c<32 && c!='\t' || c==127) throw malformed("line");
        }
        return line.toString();
    }
    private static Map<String,List<String>> headers(InputStream in) throws IOException {
        var headers=new HashMap<String,List<String>>();
        int count=0;
        for (String line;!(line=line(in)).isEmpty();) {
            if (++count>MAX_HEADERS) throw new ProtocolException("HTTP header count exceeds the maximum");
            int colon=line.indexOf(':');
            if (colon<1 || !line.substring(0,colon).matches("[!#$%&'*+.^_`|~0-9A-Za-z-]+")) throw malformed("header");
            headers.computeIfAbsent(line.substring(0,colon).toLowerCase(Locale.ROOT),k->new ArrayList<>()).add(line.substring(colon+1).strip());
        }
        return headers;
    }
    static Reply response(InputStream in,boolean probe,Closeable release) throws IOException {
        int status;
        boolean old;
        Map<String,List<String>> headers;
        for (int interim=0;;interim++) {
            String line=line(in);
            if (!line.matches("HTTP/1\\.[01] [1-5][0-9]{2}( .*)?")) throw malformed("status line");
            old=line.charAt(7)=='0';
            status=Integer.parseInt(line.substring(9,12));
            headers=headers(in);
            if (status>=200) break;
            if (status==101 || interim>=5) throw malformed("interim response");
        }
        var encodings=headers.getOrDefault("transfer-encoding",List.of());
        var lengths=new HashSet<>(headers.getOrDefault("content-length",List.of()));
        if (lengths.size()>1 || !lengths.stream().allMatch(v->v.matches("[0-9]{1,18}"))) throw malformed("content length");
        if (!encodings.isEmpty() && (old || !lengths.isEmpty() || encodings.size()>1 || !encodings.get(0).equalsIgnoreCase("chunked")))
            throw malformed("transfer encoding");
        long length=lengths.isEmpty()?-1:Long.parseLong(lengths.iterator().next());
        InputStream body;
        if (status==204 || status==304) { length=0; body=InputStream.nullInputStream(); }
        else body=!encodings.isEmpty() || length>=0?new Body(in,length):in;
        if (status==206 && !probe) {
            var range=headers.get("content-range");
            if (range==null || !range.get(0).equals("bytes 0-"+(length-1)+"/"+length)) throw new Problem("bad_response");
        }
        var location=headers.get("location");
        return new Reply(status,location==null?null:location.get(0),length,body,release);
    }
    /** Body of a known length, or chunked when the length is negative. Ending early is an error. */
    private static final class Body extends InputStream {
        private final InputStream in;
        private final boolean chunked;
        private long left;
        private boolean first=true,done;
        Body(InputStream in,long length) { this.in=in; chunked=length<0; left=Math.max(0,length); }
        private boolean next() throws IOException {
            if (left>0) return true;
            if (done || !chunked) return false;
            if (!first && !line(in).isEmpty()) throw malformed("chunk");
            first=false;
            String size=line(in).split(";",2)[0].strip();
            if (!size.matches("[0-9a-fA-F]{1,15}")) throw malformed("chunk size");
            left=Long.parseLong(size,16);
            if (left==0) { headers(in); done=true; }
            return !done;
        }
        @Override public int read() throws IOException {
            byte[] one=new byte[1];
            return read(one,0,1)<0?-1:one[0]&255;
        }
        @Override public int read(byte[] b,int off,int len) throws IOException {
            if (len==0) return 0;
            if (!next()) return -1;
            int n=in.read(b,off,(int)Math.min(len,left));
            if (n<0) throw new EOFException("Truncated HTTP body");
            left-=n;
            return n;
        }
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
