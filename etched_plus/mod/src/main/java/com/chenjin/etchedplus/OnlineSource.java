package com.chenjin.etchedplus;

import com.chenjin.etchedplus.OnlineMedia.Failure;
import com.mojang.logging.LogUtils;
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

public final class OnlineSource implements SoundDownloadSource {
    static final OnlineSource INSTANCE = new OnlineSource();
    private static volatile Session active;
    private record Session(YtBinary binary, OnlineDownloader downloader, ImportQueue slots, AudioStore store) {}

    static void start(AudioStore store, Path tmp) {
        var binary = new YtBinary(FMLPaths.GAMEDIR.get().resolve("etched_plus/bin"),
                Config.PATH.get(),Config.AUTO.get(),Config.HOURS.get());
        active = new Session(binary,new OnlineDownloader(binary,tmp,store),new ImportQueue(Config.DOWNLOADS.get(),Config.QUEUED.get()),store);
        if (Config.ONLINE.get()) binary.start();
    }
    // Accessed only by the server thread. Workers see only their own cancellation flag.
    private static final Map<UUID,Request> requests=new HashMap<>();
    static void stop() {
        requests.values().forEach(r->r.flag.cancel());
        requests.clear();
        var s = active;
        active = null;
        if (s!=null) { s.slots.stop(); s.downloader.close(); }
    }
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
    static final class RequestFlag {
        private final AtomicBoolean cancelled=new AtomicBoolean();
        void cancel() { cancelled.set(true); }
        boolean current() { return !cancelled.get(); }
    }
    public static final class Request implements DownloadProgressListener {
        private final RequestFlag flag=new RequestFlag();
        private final UUID owner;
        private final Executor server;
        private final ServerPlayer player;
        private final EtchSession request;

        private Request(ServerPlayer player,EtchSession request) {
            this.player=player;
            this.request=request;
            owner=player.getUUID();
            server=player.server;
        }
        public boolean current() { return flag.current(); }
        private void authorize(int level) throws Failure {
            if (!current()) throw new Failure("cancelled");
            int access=CompletableFuture.supplyAsync(()->{
                if (!current() || player.hasDisconnected() || server!=net.minecraftforge.server.ServerLifecycleHooks.getCurrentServer())
                    return -1;
                return level==0 || player.hasPermissions(level) ? 1 : 0;
            },server).join();
            if (access<0) throw new Failure("cancelled");
            if (access==0) throw new Failure("denied");
        }
        private void stage(EtchRules.Stage stage,int n,Component message) {
            if (request!=null) server.execute(()->{ if (current()) request.progress(stage,n,message); });
            else if (stage!=EtchRules.Stage.QUEUED) send(message,stage!=EtchRules.Stage.FAILED);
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
        public void onSuccess() { if (request==null) send(message("done"),true); }
        public void onFail() {}
    }
    public static void cancel(Player player) {
        if (!(player instanceof ServerPlayer)) return;
        var previous=requests.remove(player.getUUID());
        if (previous!=null) previous.flag.cancel();
        var s=active;
        if (s!=null) s.slots.cancel(player.getUUID());
    }
    public static Request begin(ServerPlayer player,EtchSession session) {
        cancel(player);
        var request=new Request(player,session);
        requests.put(request.owner,request);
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
        if (s==null || active!=s || link==null || !Config.ONLINE.get()
                || !(link.youtube()?Config.YOUTUBE:Config.BILI).get()) throw new Failure("disabled");
        int level=Config.ONLINE_LEVEL.get();
        if (request!=null) request.authorize(level);
        else if (level>0) throw new Failure("denied");
    }

    public List<TrackData> resolveTracks(String url,DownloadProgressListener listener,Proxy proxy) throws IOException {
        var link = OnlineLink.parse(url);
        var s = active;
        try {
            Request request = listener instanceof Request f ? f : null;
            authorize(s,link,request);
            if (link.id().equals("playlist")) throw new Failure("playlist");
            int timeout = Config.TIMEOUT.get();
            long deadline = System.nanoTime()+TimeUnit.SECONDS.toNanos(timeout);
            UUID owner = request==null ? UUID.randomUUID() : request.owner;
            try (var ticket = s.slots.acquire(owner,deadline,() -> current(listener), n -> {
                if (listener instanceof Request f) f.stage(EtchRules.Stage.QUEUED,n,Component.empty());
            })) {
                authorize(s,link,request);
                if (!current(listener)) throw new Failure("cancelled");
                var cached = s.store.online(link.id());
                ticket.remaining();
                if (cached!=null) return track(cached,link.id(),listener);
                var options = new OnlineDownloader.Options(Config.MINUTES.get(),timeout,
                        Config.STORAGE.get()*Config.MB,Config.COOKIES.get(),List.copyOf(Config.EXTRA.get()));
                var target = OnlineDownloader.expand(link,ticket);
                var e = s.downloader.download(target,options,new OnlineDownloader.Progress() {
                    public void stage(String key) {
                        if (listener instanceof Request f) f.stage(key.equals("verifying") ? EtchRules.Stage.VERIFYING
                                : EtchRules.Stage.RESOLVING,0,message(key));
                        else if (listener!=null) listener.progressStartRequest(message(key));
                    }
                    public void percent(int n) {
                        if (listener!=null) listener.progressStagePercentage(n);
                    }
                },ticket);
                ticket.remaining();
                if (!link.equals(target)) s.store.alias(e.hash(),target.id(),link.id()).join();
                return track(e,target.id(),listener);
            }
        } catch (Exception ex) {
            if (ex instanceof CompletionException && ex.getCause() instanceof Failure failure) ex = failure;
            if (ex instanceof InterruptedException) Thread.currentThread().interrupt();
            String key = ex instanceof Failure f ? f.key : ex instanceof SocketTimeoutException || ex instanceof TimeoutException ? "timeout" : "failed";
            if (key.equals("cancelled")) throw new IOException("Import cancelled",ex);
            if (key.equals("failed")) LogUtils.getLogger().warn("Online import failed ({})",ex.getClass().getSimpleName());
            Component text = message(key);
            if (listener!=null) listener.onFail();
            if (listener instanceof Request f) f.stage(EtchRules.Stage.FAILED,0,text);
            throw new IOException(text.getString(),ex);
        }
    }
}
