package com.chenjin.etchedplus;

import com.chenjin.etchedplus.OnlineMedia.Failure;
import gg.moonflower.etched.api.record.TrackData;
import gg.moonflower.etched.api.sound.download.SoundDownloadSource;
import gg.moonflower.etched.api.util.DownloadProgressListener;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.world.entity.player.Player;
import net.minecraftforge.fml.loading.FMLPaths;
import java.io.IOException;
import java.net.*;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

public final class OnlineSource implements SoundDownloadSource {
    static final OnlineSource INSTANCE = new OnlineSource();
    private static final AtomicLong GENERATION = new AtomicLong();
    private static volatile Session active;
    private record Session(YtBinary binary, OnlineDownloader downloader, ImportQueue slots, AudioStore store, long gen) {}

    static void start(AudioStore store, Path tmp) {
        long gen = GENERATION.incrementAndGet();
        var binary = new YtBinary(FMLPaths.GAMEDIR.get().resolve("etched_plus/bin"),
                Config.PATH.get(),Config.bool(Config.AUTO),Config.HOURS.get());
        active = new Session(binary,new OnlineDownloader(binary,tmp,store),new ImportQueue(Config.DOWNLOADS.get(),Config.QUEUED.get()),store,gen);
        if (Config.bool(Config.ONLINE)) binary.start(Config.JS.get(),Config.bool(Config.AUTO_JS));
    }
    // Guarded by synchronized (requests) because degraded-mode lookups may run off the server thread.
    // Workers see only their own cancellation flag.
    private static final Map<UUID,Request> requests=new HashMap<>();
    private static final Map<UUID,Request> radios=new HashMap<>();
    private static final Map<UUID,Request> background=new HashMap<>();

    // Held only while downloading. The animation itself does not block further lookups.
    private static boolean occupied(UUID owner) { return background.containsKey(owner); }

    // Forge fires Close after removed. Keep the worker cancellable by the
    // next lookup, so it cannot acquire a late ticket over a newer request.
    static void storeOnly(Request r) {
        synchronized (requests) {
            r.detached=r.storeOnly=true;
            if (r.lookupFinished) requests.remove(r.owner,r);
        }
    }
    static boolean reserve(Request r) {
        synchronized (requests) {
            if (active==null || !r.current() || occupied(r.owner)) return false;
            r.detached=true;
            requests.remove(r.owner,r);
            background.put(r.owner,r);
            return true;
        }
    }
    static void stop() {
        GENERATION.incrementAndGet();
        RadioNet.stop();
        List<Request> cancelled;
        synchronized (requests) {
            cancelled = new ArrayList<>(requests.values());
            cancelled.addAll(radios.values());
            cancelled.addAll(background.values());
            background.clear();
            radios.clear();
            requests.clear();
        }
        cancelled.forEach(r->r.flag.cancel());
        var s = active;
        active = null;
        if (s!=null) { s.slots.stop(); s.downloader.close(); }
    }
    static SourceHealth sources() { var s=active; return s==null?null:s.downloader.sources; }
    static YtBinary binary() { var s = active; return s == null ? null : s.binary; }
    public boolean isValidUrl(String url) { return OnlineLink.parse(url)!=null; }
    public boolean isTemporary(String url) { return false; }
    public String getApiName() { return "Etched Plus"; }
    public Optional<Component> getBrandText(String url) {
        var link = OnlineLink.parse(url);
        return link==null ? Optional.empty() : Optional.of(Component.literal(link.youtube() ? "YouTube" : "bilibili")
                .withStyle(style -> style.withColor(link.youtube() ? 0xff3333 : 0x00a1d6)));
    }
    public Optional<String> resolveAlbumCover(String url,DownloadProgressListener listener,Proxy proxy,ResourceManager manager) {
        return Optional.empty();
    }
    public List<URL> resolveUrl(String url,DownloadProgressListener listener,Proxy proxy) throws IOException {
        throw new IOException("Etch this video first to obtain a stored audio URL.");
    }
    private static Component message(String key,Object... args) {
        return Component.translatable("etched_plus.online."+key,args);
    }
    static Component manualHint(Component reason) {
        return reason.copy().append(" ").append(message("hint.manual"));
    }
    static final class RequestFlag {
        private final AtomicBoolean cancelled=new AtomicBoolean();
        void cancel() { cancelled.set(true); }
        boolean current() { return !cancelled.get(); }
    }
    interface Progress {
        void progress(EtchRules.Stage stage,int value,Component reason);
        default void retry(Component reason) { progress(EtchRules.Stage.RESOLVING,0,reason); }
    }
    public static final class Request implements DownloadProgressListener {
        private final ImportLog log=new ImportLog();
        private final long deadline=log.start+TimeUnit.SECONDS.toNanos(Config.TIMEOUT.get());
        private volatile boolean expired;
        private volatile boolean waiting;
        private Component failure(String key,String reason) {
            if (waiting && key.equals("timeout")) return Component.translatable("etched_plus.tools.status.wait");
            if (key.equals("binaryFailed")) return Component.translatable("etched_plus.tools.status.failed",reason);
            return message(key);
        }
        private final RequestFlag flag=new RequestFlag();
        private final UUID owner;
        private final Executor server;
        private final ServerPlayer player;
        private final Progress request;

        private final Boolean radioPermission;
        private boolean busy;
        private boolean detached,storeOnly,lookupFinished;
        boolean timedOut() { return System.nanoTime()-deadline>=0; }

        private Request(ServerPlayer player,Progress request,Boolean radioPermission) {
            this.radioPermission=radioPermission;
            this.player=player;
            this.request=request;
            owner=player.getUUID();
            server=player.server;
        }
        public boolean current() { return flag.current(); }
        private void authorize(int level) throws Failure {
            if (!current()) throw new Failure("cancelled");
            if (radioPermission!=null) {
                if (!radioPermission) throw new Failure("denied");
                return;
            }
            int access=CompletableFuture.supplyAsync(()->{
                if (!current() || (!detached && player.hasDisconnected()) || server!=net.minecraftforge.server.ServerLifecycleHooks.getCurrentServer())
                    return -1;
                return level==0 || player.hasPermissions(level) ? 1 : 0;
            },server).orTimeout(Math.max(0,Math.min(deadline-System.nanoTime(),TimeUnit.SECONDS.toNanos(10))),TimeUnit.NANOSECONDS).join();
            if (access<0) throw new Failure("cancelled");
            if (access==0) throw new Failure("denied");
        }
        private void stage(EtchRules.Stage stage,int n,Component message) {
            if (expired && stage!=EtchRules.Stage.FAILED) return;
            if (stage==EtchRules.Stage.FAILED) server.execute(()->{ if (current() && !detached && !player.hasDisconnected()) ToolNet.hint(player,true); });
            if (request!=null) server.execute(()->{ if (current()) request.progress(stage,n,message); });
            else if (stage==EtchRules.Stage.FAILED) send(manualHint(message),false);
            else if (stage!=EtchRules.Stage.QUEUED) send(message,true);
        }
        private void send(Component text,boolean overlay) {
            server.execute(() -> {
                if (current() && !player.hasDisconnected()) player.displayClientMessage(text,overlay);
            });
        }
        public void progressStartRequest(Component text) { send(text,true); }
        public void progressStagePercentage(int percent) { stage(EtchRules.Stage.DOWNLOADING,percent,message("percent",percent)); }
        public void progressStartDownload(float size) {}
        public void progressStartLoading() {}
        public void onSuccess() { if (!expired && request==null) send(message("done"),true); }
        public void onFail() {}
    }
    public static void cancel(Player player) {
        if (!(player instanceof ServerPlayer)) return;
        synchronized (requests) {
            var request=requests.get(player.getUUID());
            if (request!=null && (!request.storeOnly || request.player.hasDisconnected())) cancelRequest(request);
        }
    }
    static void cancelRequest(Request request) {
        synchronized (requests) {
            request.flag.cancel();
            boolean removed=requests.remove(request.owner,request) || radios.remove(request.owner,request)
                    || background.remove(request.owner,request);
            var session=active;
            if (removed && !request.busy && session!=null) session.slots.cancel(request.owner);
        }
    }
    private static final ThreadPoolExecutor LOOKUPS = new ThreadPoolExecutor(8,8,0,TimeUnit.SECONDS,
            new ArrayBlockingQueue<>(16),r -> {
                Thread t=new Thread(r,"Etched Plus URL lookup");
                t.setDaemon(true);
                return t;
            });
    private static final Map<UUID,Integer> pending=new HashMap<>();

    // Include time waiting for a lookup worker, DNS and store callbacks in the UI deadline.
    public static <T> CompletableFuture<T> lookup(UUID owner,String input,Request request,java.util.function.Supplier<T> task) {
        var link=OnlineLink.parse(input);
        var future=lookup(owner,task);
        if (request!=null) future.whenComplete((v,e)->{
            synchronized (requests) {
                request.lookupFinished=true;
                if (request.storeOnly) requests.remove(owner,request);
            }
        });
        if (link==null || request==null) return future;
        return future.orTimeout(Math.max(0,request.deadline-System.nanoTime()),TimeUnit.NANOSECONDS)
                .whenComplete((value,error)->{
                    if (error==null || !request.current()) return;
                    String key=error instanceof TimeoutException ? "timeout" :
                            error instanceof RejectedExecutionException || error instanceof IOException ? "busy" : "failed";
                    if (error instanceof TimeoutException) request.expired=true;
                    if (request.log.failed(link,key)) request.stage(EtchRules.Stage.FAILED,0,request.failure(key,""));
                });
    }

    public static synchronized <T> CompletableFuture<T> lookup(UUID owner,java.util.function.Supplier<T> task) {
        var result=new CompletableFuture<T>();
        if (pending.getOrDefault(owner,0)>=2)
            return CompletableFuture.failedFuture(new IOException("Too many pending lookups"));
        try {
            LOOKUPS.execute(()->{
                try {
                    if (!result.isDone()) result.complete(task.get());
                } catch (Throwable error) { result.completeExceptionally(error); }
                finally {
                    synchronized (OnlineSource.class) {
                        pending.computeIfPresent(owner,(k,n)->n==1 ? null : n-1);
                    }
                }
            });
            pending.merge(owner,1,Integer::sum);
        } catch (RejectedExecutionException full) { result.completeExceptionally(full); }
        return result.orTimeout(Config.TIMEOUT.get()+15L,TimeUnit.SECONDS);
    }

    // A third-party source may ignore cancellation. Keep its permit until its actual
    // future finishes, even after the menu has stopped waiting for it.
    private static final Semaphore NATIVE=new Semaphore(8);
    public static CompletableFuture<TrackData[]> nativeTracks(String input) throws IOException {
        if (!NATIVE.tryAcquire()) throw new IOException("Audio sources busy");
        try {
            var future=gg.moonflower.etched.api.sound.download.SoundSourceManager.resolveTracks(input,null,Proxy.NO_PROXY);
            future.whenComplete((value,error)->NATIVE.release());
            return future;
        } catch (IOException | RuntimeException | Error failure) {
            NATIVE.release();
            throw failure;
        }
    }

    public static void checkDirect(String input) throws IOException {
        URL url=new URL(input);
        long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(15);
        for (int hop=0;hop<=4;hop++) {
            if (!Set.of("http","https").contains(url.getProtocol()) || url.getUserInfo()!=null || url.getHost().isBlank())
                throw new IOException("Expected public HTTP(S) audio");
            for (var ip:InetAddress.getAllByName(url.getHost())) {
                if (ip.isAnyLocalAddress() || ip.isLoopbackAddress() || ip.isSiteLocalAddress()
                        || ip.isLinkLocalAddress() || ip.isMulticastAddress()
                        || (ip instanceof Inet4Address && isNonPublicV4(ip.getAddress()))
                        || ip instanceof Inet6Address && (ip.getAddress()[0]&254)==252)
                    throw new IOException("Non-public audio address");
            }
            int left=(int)TimeUnit.NANOSECONDS.toMillis(deadline-System.nanoTime());
            if (left<=0) throw new IOException("Audio lookup timed out");
            var c=(HttpURLConnection)url.openConnection(Proxy.NO_PROXY);
            try {
                c.setInstanceFollowRedirects(false);
                c.setConnectTimeout(Math.min(left,5000));
                c.setReadTimeout(Math.min(left,5000));
                if (!url.getHost().equals("www.dropbox.com")) c.setRequestMethod("HEAD");
                SoundDownloadSource.getDownloadHeaders().forEach(c::setRequestProperty);
                int status=c.getResponseCode();
                if (status>=200 && status<300) {
                    verifyDirectResponse(status,c.getContentType());
                    return;
                }
                String location=c.getHeaderField("Location");
                if (status<300 || status>=400 || location==null) throw new IOException("HTTP "+status);
                url=new URL(url,location);
            } finally { c.disconnect(); }
        }
        throw new IOException("Too many redirects");
    }

    static void verifyDirectResponse(int status, String contentType) throws IOException {
        if (status==204) throw new IOException("HTTP 204");
        if (contentType==null) return;
        int semi=contentType.indexOf(';');
        String mime=(semi>=0 ? contentType.substring(0,semi) : contentType).trim().toLowerCase(Locale.ROOT);
        if (mime.equals("text/html") || mime.equals("application/xhtml+xml"))
            throw new IOException("Unsupported content type: "+contentType);
    }

    private static boolean isNonPublicV4(byte[] b) {
        int a = b[0] & 0xFF, c = b[1] & 0xFF;
        return a == 0 || (a == 100 && (c & 0xC0) == 64);
    }

    public static boolean isManagedUrl(String url) {
        return INSTANCE.isValidUrl(url) || PlusSource.matches(url);
    }

    public static CompletableFuture<TrackData[]> resolveManagedDirect(Player player, String input) {
        if (PlusSource.matches(input)) {
            if (player instanceof ServerPlayer sp) sp.server.execute(()->ToolNet.hint(sp,false));
            return lookup(player.getUUID(), () -> {
                try {
                    return new PlusSource().resolveTracks(input, null, Proxy.NO_PROXY).toArray(TrackData[]::new);
                } catch (IOException ex) { throw new CompletionException(ex); }
            });
        }
        Request request = player instanceof ServerPlayer sp ? begin(sp, null) : null;
        var future = lookup(player.getUUID(),input,request, () -> {
            try {
                return INSTANCE.resolveTracks(input, request, Proxy.NO_PROXY).toArray(TrackData[]::new);
            } catch (IOException ex) { throw new CompletionException(ex); }
        });
        if (request!=null) future.whenComplete((v,e)->finish(request));
        return future;
    }

    static void finish(Request request) {
        synchronized (requests) {
            requests.remove(request.owner, request);
            radios.remove(request.owner, request);
        }
    }

    public static Request begin(ServerPlayer player,EtchSession session) {
        var r=beginProgress(player,session==null ? null : new Progress() {
            public void progress(EtchRules.Stage stage,int n,Component reason) { session.progress(stage,n,reason); }
            public void retry(Component reason) { session.retry(reason); }
        });
        if (session!=null) session.request=r;
        return r;
    }
    static Request beginProgress(ServerPlayer player,Progress session) {
        return beginProgress(player,session,null);
    }
    static Request beginRadio(ServerPlayer player,Progress progress) {
        int level=Config.ONLINE_LEVEL.get();
        return beginProgress(player,progress,level==0 || player.hasPermissions(level));
    }
    private static Request beginProgress(ServerPlayer player,Progress session,Boolean permission) {
        var request=new Request(player,session,permission);
        request.server.execute(()->{ if (request.current()) ToolNet.hint(player,false); });
        synchronized (requests) {
            // Foreground lookups retain their own cancellation even when the
            // player's online slot is reserved by a background radio or etch.
            request.busy=radios.containsKey(request.owner) || occupied(request.owner);
            if (permission==null || !request.busy) {
                var previous=requests.get(request.owner);
                if (previous!=null) cancelRequest(previous);
                (permission==null ? requests : radios).put(request.owner,request);
            }
        }
        return request;
    }

    public static CompletableFuture<TrackData[]> menu(String url,Request listener) {
        if (!INSTANCE.isValidUrl(url)) return null;
        try {
            var tracks = INSTANCE.resolveTracks(url,listener,Proxy.NO_PROXY);
            return CompletableFuture.completedFuture(tracks.toArray(TrackData[]::new));
        } catch (IOException ex) { return CompletableFuture.failedFuture(ex); }
    }

    private static List<TrackData> track(AudioStore.Entry e,String id,DownloadProgressListener listener) {
        var data = e.sources().get(id);
        if (listener!=null) listener.onSuccess();
        return List.of(new TrackData(PlusSource.PREFIX+e.name(),data.artist(),Component.literal(data.title())));
    }

    private static boolean current(DownloadProgressListener listener) {
        return !(listener instanceof Request f) || f.current();
    }

    private static void authorize(Session s, OnlineLink link, Request request) throws Failure {
        if (s==null || active!=s || s.gen!=GENERATION.get() || link==null || !Config.bool(Config.ONLINE)
                || !Config.bool(link.youtube()?Config.YOUTUBE:Config.BILI)) throw new Failure("disabled");
        int level=Config.ONLINE_LEVEL.get();
        if (request!=null) request.authorize(level);
        else if (level>0) throw new Failure("denied");
    }

    public List<TrackData> resolveTracks(String url,DownloadProgressListener listener,Proxy proxy) throws IOException {
        var link = OnlineLink.parse(url);
        var s = active;
        Request request = listener instanceof Request f ? f : null;
        ImportLog log=request==null ? new ImportLog() : request.log;
        try {
            authorize(s,link,request);
            if (link.id().equals("playlist")) throw new Failure("playlist");
            int timeout = Config.TIMEOUT.get();
            long deadline = request==null ? log.start+TimeUnit.SECONDS.toNanos(timeout) : request.deadline;
            UUID owner = request==null ? UUID.randomUUID() : request.owner;
            // Never acquire (or cancel) another ticket for the background owner.
            if (request!=null && request.busy) {
                var cached=s.store.online(link.id());
                if (cached!=null && System.nanoTime()<deadline) return track(cached,link.id(),listener);
                throw new Failure("background");
            }
            var plan=s.downloader.sources.plan(link);
            try (var ticket = s.slots.acquire(owner,deadline,() -> current(listener), n -> {
                if (listener instanceof Request f) f.stage(EtchRules.Stage.QUEUED,n,Component.empty());
            })) {
                s.downloader.sources.bind(ticket,plan);
                authorize(s,link,request);
                if (!current(listener)) throw new Failure("cancelled");
                var cached = s.store.online(link.id());
                ticket.remaining();
                if (cached!=null) return track(cached,link.id(),listener);
                var options = new OnlineDownloader.Options(Config.MINUTES.get(),timeout,
                        Config.STORAGE.get()*Config.MB,Config.COOKIES.get(),List.copyOf(Config.EXTRA.get()),
                        request==null ? null : request.owner,(long)Config.QUOTA.get()*Config.MB);
                var target = OnlineDownloader.expand(link,ticket);
                var e = s.downloader.download(target,options,new OnlineDownloader.Progress() {
                    public void binary(com.chenjin.etchedplus.client.ToolStatus.Part part) {
                        int n=part.percent();
                        Component text=n<0 ? message("binary") : Component.translatable("etched_plus.tools.status.progress",n);
                        if (request!=null) request.stage(EtchRules.Stage.RESOLVING,Math.max(0,n),text);
                        else if (listener!=null) listener.progressStartRequest(text);
                    }
                    public void stage(String key) {
                        if (request!=null) request.waiting=key.equals("binary");
                        if (key.equals("retry") && request!=null && request.request!=null) {
                            request.server.execute(()->{
                                if (request.current() && !request.expired) request.request.retry(message("info"));
                            });
                            return;
                        }
                        if (key.equals("retry")) key="info";
                        if (listener instanceof Request f) f.stage(key.equals("verifying") ? EtchRules.Stage.VERIFYING
                                : EtchRules.Stage.RESOLVING,0,message(key));
                        else if (listener!=null) listener.progressStartRequest(message(key));
                    }
                    public void percent(int n) {
                        if (listener!=null) listener.progressStagePercentage(n);
                    }
                },ticket,log);
                ticket.remaining();
                authorize(s,link,request);
                ticket.remaining();
                if (!link.equals(target)) OnlineDownloader.await(s.store.alias(e.hash(),target.id(),link.id()),ticket);
                ticket.remaining();
                return track(e,target.id(),listener);
            }
        } catch (Exception ex) {
            if (ex instanceof CompletionException && ex.getCause() instanceof Failure failure) ex = failure;
            if (ex instanceof InterruptedException) Thread.currentThread().interrupt();
            String key = ex instanceof Failure f ? f.key : ex instanceof SocketTimeoutException || ex instanceof TimeoutException ? "timeout" : "failed";
            if (key.equals("cancelled")) throw new IOException("Import cancelled",ex);
            boolean first=log.failed(link,key);
            Component text = request==null ? message(key) : request.failure(key,ex.getMessage());
            if (listener!=null) listener.onFail();
            if (first && listener instanceof Request f) f.stage(EtchRules.Stage.FAILED,0,text);
            throw new IOException(text.getString(),ex);
        }
    }
}
