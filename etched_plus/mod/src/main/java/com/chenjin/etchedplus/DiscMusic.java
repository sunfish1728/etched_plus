package com.chenjin.etchedplus;

import com.chenjin.etchedplus.audio.AudioLength;
import gg.moonflower.etched.api.record.TrackData;
import gg.moonflower.etched.api.sound.download.SoundDownloadSource;
import gg.moonflower.etched.common.item.EtchedMusicDiscItem;
import net.minecraft.nbt.*;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.fml.ModList;
import java.io.*;
import java.net.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.BooleanSupplier;

/**
 * Writes a disc's music. Sophisticated Backpacks Etched Integration (SBEI) hooks TrackData.save to download the
 * whole song, without a timeout, and stores its length as {@code Duration} (int, ticks) in each track tag; its
 * jukebox upgrade stops the disc after that time. With SBEI present we write the same NBT without TrackData.save,
 * using a length found earlier on a background thread. Without SBEI, Etched writes the disc as always.
 */
public final class DiscMusic {
    private DiscMusic() {}
    private static final String DURATION="Duration";
    /** SBEI's own value when it could not read the song, which is always the case for our addresses. */
    private static final int SBEI_FAILED=200;
    /** Played time for a disc whose length is unknown. Too long only delays the next disc. */
    static final int SAFE_TICKS=20*60*20;
    static final int PROBE_SECONDS=20;
    private static final long PROBE_BYTES=64L<<20, RETRY=TimeUnit.MINUTES.toNanos(1);

    private static final ThreadPoolExecutor POOL=new ThreadPoolExecutor(2,2,30,TimeUnit.SECONDS,
            new ArrayBlockingQueue<>(16),r->{
                var t=new Thread(r,"Etched Plus song length");
                t.setDaemon(true);
                return t;
            });
    static { POOL.allowCoreThreadTimeOut(true); }

    // Ticks by URL; 0 = failed or in progress, not tried again before retryAt.
    private record Length(int ticks,long retryAt) {}
    private static final Map<String,Length> LENGTHS=Collections.synchronizedMap(new LinkedHashMap<>(64,.75f,true) {
        @Override protected boolean removeEldestEntry(Map.Entry<String,Length> e) { return size()>1024; }
    });

    static boolean backpacks() {
        var mods=ModList.get();
        return mods!=null && mods.isLoaded("sophisticatedbackpacksetchedintegration");
    }

    /** Same result as EtchedMusicDiscItem.setMusic. replay: on the server thread, where nothing may block. */
    public static void write(ItemStack disc,TrackData[] tracks,boolean replay) {
        if (!backpacks() || !replay && Arrays.stream(tracks).noneMatch(t->PlusSource.matches(t.url())))
            EtchedMusicDiscItem.setMusic(disc,tracks);
        else put(disc,tracks);
    }

    static void put(ItemStack disc,TrackData... tracks) {
        if (tracks.length==0) {
            disc.removeTagKey("Music");
            disc.removeTagKey("Album");
            return;
        }
        var tag=disc.getOrCreateTag();
        if (tracks.length==1) {
            tag.put("Music",save(tracks[0]));
            tag.remove("Album");
            return;
        }
        var list=new ListTag();
        for (int i=1;i<tracks.length;i++) list.add(save(tracks[i]));
        tag.put("Music",list);
        tag.put("Album",save(tracks[0]));
    }

    private static CompoundTag save(TrackData track) {
        var tag=new CompoundTag();
        if (track.url()!=null) tag.putString("Url",track.url());
        if (track.title()!=null) tag.putString("Title",Component.Serializer.toJson(track.title()));
        if (track.artist()!=null) tag.putString("Author",track.artist());
        int ticks=known(track.url());
        if (ticks>0) tag.putInt(DURATION,ticks);
        return tag;
    }

    static int ticks(long ms) {
        // Video sites report whole seconds; one more second avoids cutting the end off.
        return (int)Math.min(Integer.MAX_VALUE,(ms+49)/50+(ms%1000==0 ? 20 : 0));
    }

    private static AudioStore.Entry entry(String url) {
        var store=EtchedPlus.store;
        if (store==null || !PlusSource.matches(url)) return null;
        String name=url.substring(PlusSource.PREFIX.length()).toLowerCase(Locale.ROOT);
        try { return store.snapshot().get(name.substring(0,64)); }
        catch (IOException loading) { return null; }
    }

    /** Length in ticks, or 0. Never blocks. */
    static int known(String url) {
        if (url==null) return 0;
        var entry=entry(url);
        if (entry!=null && entry.durationMs()>0) return ticks(entry.durationMs());
        var length=LENGTHS.get(entry==null ? url : entry.track().url());
        return length==null ? 0 : length.ticks;
    }

    // Reads the stored file on the calling thread.
    private static void measure(AudioStore store,AudioStore.Entry entry) {
        long ms=-1;
        try {
            store.openStream(entry).close(); // refuses links and damaged files
            ms=AudioLength.millis(store.file(entry));
        } catch (IOException | RuntimeException unavailable) { /* unknown length */ }
        LENGTHS.put(entry.track().url(),new Length(ms>0 ? ticks(ms) : 0,System.nanoTime()+RETRY));
    }

    /** Lookup threads only: learn the length of stored songs before their disc is written. */
    public static TrackData[] prepare(TrackData[] tracks) {
        var store=EtchedPlus.store;
        if (store!=null && tracks!=null && backpacks())
            for (var track:tracks) {
                var entry=entry(track.url());
                if (entry!=null && known(track.url())==0) measure(store,entry);
            }
        return tracks;
    }

    static CompletableFuture<AudioStore.Entry> prepare(AudioStore store,AudioStore.Entry entry) {
        if (!backpacks() || known(entry.track().url())>0) return CompletableFuture.completedFuture(entry);
        try {
            return CompletableFuture.runAsync(()->measure(store,entry),POOL).handle((done,error)->entry);
        } catch (RejectedExecutionException busy) { return CompletableFuture.completedFuture(entry); }
    }

    /** Length SBEI should use for a disc, given the one it read. Older discs carry 200 or nothing. */
    public static int length(ItemStack disc,int stored) {
        var tag=disc.getTag();
        return length(tag==null ? "" : tag.getCompound("Music").getString("Url"),stored);
    }

    static int length(String url,int stored) {
        if (!PlusSource.matches(url)) return stored>0 ? stored : SAFE_TICKS;
        int ticks=known(url);
        if (ticks>0) return ticks;
        var store=EtchedPlus.store;
        var entry=entry(url);
        if (entry!=null) {
            String key=entry.track().url();
            var previous=LENGTHS.get(key);
            long now=System.nanoTime();
            if (previous==null || now-previous.retryAt>=0) {
                LENGTHS.put(key,new Length(0,now+RETRY));
                try { POOL.execute(()->measure(store,entry)); }
                catch (RejectedExecutionException busy) { /* next play tries again */ }
            }
        }
        return stored>0 && stored!=SBEI_FAILED ? stored : SAFE_TICKS;
    }

    /** Lookup threads only: length of a direct link, which must have passed OnlineSource.checkDirect. */
    public static void probe(String input,BooleanSupplier current) {
        if (backpacks() && known(input)==0) probe(input,current,PROBE_SECONDS*1000L);
    }

    static void probe(String input,BooleanSupplier current,long limitMs) {
        long deadline=System.nanoTime()+TimeUnit.MILLISECONDS.toNanos(limitMs);
        var download=new Download(input,deadline);
        Future<Long> result;
        try { result=POOL.submit(download); }
        catch (RejectedExecutionException busy) { return; }
        try {
            while (current.getAsBoolean() && System.nanoTime()<deadline) {
                try {
                    long ms=result.get(100,TimeUnit.MILLISECONDS);
                    if (ms>0) LENGTHS.put(input,new Length(ticks(ms),0));
                    return;
                } catch (TimeoutException waiting) { /* check the request again */ }
            }
        } catch (InterruptedException stop) { Thread.currentThread().interrupt(); }
        catch (ExecutionException failed) { /* no Duration */ }
        finally {
            if (!result.isDone()) download.stop();
            result.cancel(false);
        }
    }

    private static final class Download implements Callable<Long> {
        private final String input;
        private final long deadline;
        private volatile boolean stopped;
        private volatile HttpURLConnection connection;
        Download(String input,long deadline) { this.input=input; this.deadline=deadline; }
        void stop() {
            stopped=true;
            var c=connection;
            // Ends a blocked read. Elsewhere, because disconnect may itself wait for the read timeout.
            if (c!=null) CompletableFuture.runAsync(c::disconnect);
        }
        private int left() throws IOException {
            long ms=TimeUnit.NANOSECONDS.toMillis(deadline-System.nanoTime());
            if (stopped || ms<=0) throw new IOException("Stopped");
            return (int)Math.min(ms,5000);
        }
        public Long call() throws IOException {
            Path temp=Files.createTempFile("etched_plus-length-",".tmp");
            try {
                fetch(temp);
                return AudioLength.millis(temp);
            } finally { Files.deleteIfExists(temp); }
        }
        private void fetch(Path temp) throws IOException {
            var url=new URL(input);
            for (int hop=0;hop<=4;hop++) {
                var c=(HttpURLConnection)url.openConnection(Proxy.NO_PROXY);
                connection=c;
                try {
                    c.setInstanceFollowRedirects(false);
                    c.setConnectTimeout(left());
                    c.setReadTimeout(left());
                    SoundDownloadSource.getDownloadHeaders().forEach(c::setRequestProperty);
                    int status=c.getResponseCode();
                    if (status==200) {
                        if (c.getContentLengthLong()>PROBE_BYTES) throw new IOException("Too large");
                        try (var in=c.getInputStream(); var out=Files.newOutputStream(temp)) {
                            byte[] buffer=new byte[16384];
                            long total=0;
                            for (int n;(n=in.read(buffer))>=0;) {
                                left();
                                if ((total+=n)>PROBE_BYTES) throw new IOException("Too large");
                                out.write(buffer,0,n);
                            }
                        }
                        return;
                    }
                    String location=c.getHeaderField("Location");
                    if (status<300 || status>=400 || location==null) throw new IOException("HTTP "+status);
                    url=new URL(url,location);
                } finally { c.disconnect(); }
                OnlineSource.checkDirect(url.toString());
            }
            throw new IOException("Too many redirects");
        }
    }
}
