package com.chenjin.etchedplus;

import gg.moonflower.etched.api.record.TrackData;
import gg.moonflower.etched.api.sound.download.SoundDownloadSource;
import gg.moonflower.etched.api.util.DownloadProgressListener;
import net.minecraft.server.packs.resources.ResourceManager;

import java.io.IOException;
import java.net.*;
import java.util.*;
import java.util.regex.*;

public final class PlusSource implements SoundDownloadSource {
    static final String PREFIX = "https://audio.etched-plus.invalid/";
    private static final Pattern URL_PATTERN = Pattern.compile(Pattern.quote(PREFIX)
            + "([a-fA-F0-9]{64})\\.([a-zA-Z0-9]{1,10})");

    public interface Resolver { URL resolve(String hash, String ext) throws IOException; }
    public static volatile Resolver client = (hash, ext) -> { throw new IOException("No client connection"); };

    public boolean isValidUrl(String url) { return url != null && URL_PATTERN.matcher(url).matches(); }
    public boolean isTemporary(String url) { return false; }
    public String getApiName() { return "Etched Plus"; }
    public Optional<String> resolveAlbumCover(String url, DownloadProgressListener listener,
                                              Proxy proxy, ResourceManager manager) { return Optional.empty(); }

    private Matcher parse(String url) throws IOException {
        Matcher m = URL_PATTERN.matcher(url.toLowerCase(Locale.ROOT));
        if (!m.matches()) throw new IOException("Invalid Etched Plus URL");
        return m;
    }

    public List<TrackData> resolveTracks(String url, DownloadProgressListener listener, Proxy proxy) throws IOException {
        Matcher m = parse(url);
        AudioStore store = EtchedPlus.store;
        var e = store == null ? null : store.snapshot().get(m.group(1));
        if (e == null || !e.ext().equals(m.group(2))) throw new IOException(Network.UNAVAILABLE);
        return List.of(e.track());
    }

    public List<URL> resolveUrl(String url, DownloadProgressListener listener, Proxy proxy) throws IOException {
        Matcher m = parse(url);
        return List.of(client.resolve(m.group(1), m.group(2)));
    }
}


