package com.chenjin.etchedplus;

import com.electronwill.nightconfig.core.CommentedConfig;
import com.electronwill.nightconfig.core.file.CommentedFileConfig;
import com.mojang.logging.LogUtils;
import net.minecraftforge.common.ForgeConfigSpec;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.config.ConfigTracker;
import net.minecraftforge.fml.config.ModConfig;
import net.minecraftforge.fml.event.config.ModConfigEvent;
import java.io.IOException;
import java.nio.file.*;
import java.util.List;

public final class Config {
    public static final ForgeConfigSpec SERVER, CLIENT;
    public static final ForgeConfigSpec.IntValue STORAGE, UNUSED, TRASH, CHUNK, RATE, CACHE, BUFFER_MS;
    public static final long MB = 1024L * 1024;

    static final ForgeConfigSpec.BooleanValue ENABLED;
    static final ForgeConfigSpec.BooleanValue LIBRARY, SHARE_UPLOADS;
    public static final ForgeConfigSpec.BooleanValue TOASTS, DYNAMIC_LIGHTS, FANCY_PARTICLES;
    static final ForgeConfigSpec.IntValue MAX_FILE, LEVEL, QUOTA, COOLDOWN, CONCURRENT;
    static final ForgeConfigSpec.ConfigValue<List<? extends String>> FORMATS;

    static final ForgeConfigSpec.BooleanValue ONLINE;
    static final ForgeConfigSpec.BooleanValue YOUTUBE;
    static final ForgeConfigSpec.BooleanValue BILI, DIRECT, RELAY, AUTO_LIST;
    static final ForgeConfigSpec.ConfigValue<List<? extends String>> INSTANCES;
    static final ForgeConfigSpec.IntValue ONLINE_LEVEL;
    static final ForgeConfigSpec.IntValue MINUTES;
    static final ForgeConfigSpec.IntValue TIMEOUT;
    static final ForgeConfigSpec.IntValue DOWNLOADS, QUEUED, REQUESTS;
    static final ForgeConfigSpec.BooleanValue AUTO, AUTO_JS;
    static final ForgeConfigSpec.ConfigValue<String> PATH, JS;
    static final ForgeConfigSpec.IntValue HOURS;
    static final ForgeConfigSpec.ConfigValue<String> COOKIES;
    static final ForgeConfigSpec.ConfigValue<List<? extends String>> EXTRA;
    // Only read by migrate(). Forge sends the whole server file to every client.
    private static final ForgeConfigSpec.ConfigValue<String> OLD_COOKIES;
    private static final ForgeConfigSpec.ConfigValue<List<? extends String>> OLD_EXTRA;
    public enum Eject { POP, INVENTORY }
    public static final ForgeConfigSpec.BooleanValue CONTINUE;
    public static final ForgeConfigSpec.BooleanValue ETCH, PREVIEW, PARTICLES;
    public static final ForgeConfigSpec.DoubleValue SECONDS, VOLUME, RECORD_VOLUME;
    public static final ForgeConfigSpec.BooleanValue NORMALIZE_LOUDNESS, TURNTABLE, HORN;
    public static final ForgeConfigSpec.DoubleValue TARGET_LOUDNESS, MAX_LOUDNESS_BOOST;
    static final ForgeConfigSpec.EnumValue<Eject> EJECT;
    static final ForgeConfigSpec.IntValue PICKUP;
    public static final ForgeConfigSpec.BooleanValue PRESS_ENABLED, DISC_SMELTING;
    public static final ForgeConfigSpec.IntValue COOL, BLACK_COOL, MAX_LAYERS, PUMPS;
    static final ForgeConfigSpec COMMON;
    private static final List<ForgeConfigSpec.BooleanValue> SERVER_BOOLS, COMMON_BOOLS, CLIENT_BOOLS;
    static {
        var b = new ForgeConfigSpec.Builder();
        b.push("upload");
        ENABLED = b.comment("Allow player uploads.").define("enabled", true);
        MAX_FILE = b.comment("Maximum upload in MiB. Etched playback caps the effective limit at 100.").defineInRange("maxFileSizeMB", 15, 1, 4096);
        FORMATS = b.comment("Permitted file extensions without dots.").defineListAllowEmpty("allowedFormats",
                List.of("mp3","ogg","wav","flac","m4a","aac","opus","webm","aiff"),
                v -> v instanceof String s && s.matches("[a-z0-9]{1,10}"));
        LEVEL = b.comment("Minimum operator level for uploads.").defineInRange("permissionLevel", 0, 0, 4);
        QUOTA = b.comment("Total upload allowance per player in MiB.").defineInRange("playerQuotaMB", 200, 1, 1048576);
        COOLDOWN = b.comment("Seconds between uploads.").defineInRange("cooldownSeconds", 10, 0, 86400);
        CONCURRENT = b.defineInRange("maxConcurrentUploads", 4, 1, 32);
        b.pop().push("storage");
        STORAGE = b.comment("World audio capacity in MiB.").defineInRange("maxTotalSizeMB", 4096, 1, 16777216);
        TRASH = b.comment("Days to keep recoverable audio in trash before permanent removal.").defineInRange("trashDays", 30, 1, 3650);
        UNUSED = b.comment("Move audio to trash after this many days since addition or last request/cache playback, whichever is later. Zero disables automatic moves.")
                .defineInRange("deleteUnusedAfterDays", 0, 0, 36500);
        b.pop().push("library");
        LIBRARY = b.define("enabled",true);
        SHARE_UPLOADS = b.define("shareUploads",true);
        b.pop().push("online");
        ONLINE = b.comment("Enable online imports.").define("enabled", true);
        YOUTUBE = b.comment("Allow YouTube links.").define("allowYoutube", true);
        BILI = b.comment("Allow Bilibili links.").define("allowBilibili", true);
        DIRECT = b.define("bilibiliDirect",true);
        RELAY = b.comment("Send YouTube video IDs to third-party Invidious instances.").define("youtubeRelay",false);
        INSTANCES = b.defineListAllowEmpty("relayInstances",List.<String>of(),String.class::isInstance);
        AUTO_LIST = b.define("relayAutoList",true);
        ONLINE_LEVEL = b.comment("Minimum operator level for online imports.").defineInRange("permissionLevel", 0, 0, 4);
        MINUTES = b.comment("Maximum track length in minutes.").defineInRange("maxDurationMinutes", 20, 1, 1440);
        JS = b.comment("auto (also blank), none, or trusted absolute executable path (deno, node, bun, qjs).").define("jsRuntime","auto");
        AUTO_JS = b.comment("Download verified Deno in auto mode.").define("autoDownloadJsRuntime",true);
        TIMEOUT = b.comment("Total timeout in seconds including queue wait.").defineInRange("downloadTimeoutSeconds", 180, 1, 86400);
        DOWNLOADS = b.comment("Simultaneous online downloads.").defineInRange("maxConcurrentDownloads", 2, 1, 32);
        QUEUED = b.comment("Server-wide waiting slots.").defineInRange("maxQueuedDownloads", 8, 0, 256);
        b.pop().push("ytdlp");
        AUTO = b.comment("Fetch yt-dlp automatically.").define("autoDownload", true);
        PATH = b.comment("Executable path (fully trusted by server operator). Empty selects the managed copy.").define("path", "");
        HOURS = b.comment("Update interval in hours.").defineInRange("autoUpdateHours", 24, 0, 8760);
        OLD_COOKIES = b.comment("Moved to config/etched_plus-common.toml. Leave empty: this file is sent to every player.").define("cookiesFile", "");
        OLD_EXTRA = b.comment("Moved to config/etched_plus-common.toml. Leave empty: this file is sent to every player.").defineListAllowEmpty("extraArgs", List.<String>of(), String.class::isInstance);
        b.pop().push("transfer");
        CHUNK = b.comment("Maximum download payload per packet in KiB.").defineInRange("chunkSizeKB", 32, 1, 256);
        REQUESTS = b.comment("Download requests per second per connection, burst 8.").defineInRange("maxRequestsPerSecond", 4, 1, 128);
        RATE = b.comment("Combined KiB/s per player. Zero is unlimited.").defineInRange("maxKBpsPerPlayer", 2048, 0, 1048576);
        b.pop();
        b.push("etching");
        CONTINUE = b.define("continueAfterClose",true);
        ETCH = b.define("enabled",true);
        SECONDS = b.defineInRange("durationSeconds",20.0,3.0,60.0);
        EJECT = b.defineEnum("ejectMode",Eject.POP);
        PICKUP = b.defineInRange("ownerPickupSeconds",5,0,60);
        b.pop();
        b.push("pressing");
        PRESS_ENABLED = b.define("enabled",true);
        MAX_LAYERS = b.defineInRange("maxLayers",3,1,6);
        BLACK_COOL = b.defineInRange("blackCoolSeconds",90,10,600);
        COOL = b.defineInRange("coolSeconds",60,10,600);
        PUMPS = b.defineInRange("pumpsRequired",4,1,20);
        b.pop();
        SERVER = b.build();

        b = new ForgeConfigSpec.Builder();
        DISC_SMELTING = b.define("pressing.allowDiscSmelting",true);
        b.push("ytdlp");
        COOKIES = b.comment("Optional cookies file path. Used by the server or the single-player host, never sent to players.").define("cookiesFile", "");
        EXTRA = b.comment("Extra arguments, one per element. Dangerous flags (exec, output, config, etc.) are rejected. Never sent to players.")
                .defineListAllowEmpty("extraArgs", List.<String>of(), String.class::isInstance);
        b.pop();
        COMMON = b.build();

        b = new ForgeConfigSpec.Builder();
        CACHE = b.comment("Verified audio cache capacity in MiB.").defineInRange("cache.maxSizeMB", 1024, 1, 1048576);
        BUFFER_MS = b.comment("Decoder buffer in milliseconds.").defineInRange("decoder.bufferMs", 500, 20, 10000);
        TOASTS = b.comment("Show progress notifications.").define("ui.showProgressToasts", true);
        b.push("etching");
        PREVIEW = b.define("previewAudio",true);
        VOLUME = b.defineInRange("previewVolume",0.35,0.0,1.0);
        PARTICLES = b.define("particles",true);
        b.pop();
        b.push("compat");
        DYNAMIC_LIGHTS = b.define("dynamicLights",true);
        FANCY_PARTICLES = b.define("fancyParticles",true);
        b.pop();
        b.push("audio");
        NORMALIZE_LOUDNESS = b.define("normalizeLoudness",true);
        TARGET_LOUDNESS = b.defineInRange("targetLoudness",-10.0,-24.0,-5.0);
        MAX_LOUDNESS_BOOST = b.defineInRange("maxLoudnessBoostDb",6.0,0.0,12.0);
        RECORD_VOLUME = b.comment("Multiplier for jukebox and music-disc sounds, which are in the Records category (vanilla and Etched discs). Note blocks are excluded. 1.0 is vanilla loudness; applied after the vanilla clamp, so values above 1 really are louder. Hearing distance is unchanged.").defineInRange("recordVolumeMultiplier",1.5,0.0,4.0);
        b.pop();
        b.push("turntable");
        TURNTABLE = b.comment("Show the vinyl player on vanilla jukeboxes.").define("enabled",true);
        HORN = b.comment("Show the brass horn on the vinyl player.").define("horn",true);
        b.pop();
        CLIENT = b.build();

        SERVER_BOOLS = List.of(ENABLED, ONLINE, YOUTUBE, BILI, DIRECT, RELAY, AUTO_LIST, AUTO, AUTO_JS, ETCH, CONTINUE, PRESS_ENABLED, LIBRARY, SHARE_UPLOADS);
        COMMON_BOOLS = List.of(DISC_SMELTING);
        CLIENT_BOOLS = List.of(TOASTS, PREVIEW, PARTICLES, DYNAMIC_LIGHTS, FANCY_PARTICLES, NORMALIZE_LOUDNESS, TURNTABLE, HORN);
    }

    public static boolean bool(ForgeConfigSpec.BooleanValue value) {
        try {
            Boolean v = value.get();
            return v != null ? v : value.getDefault();
        } catch (ClassCastException ex) {
            boolean fallback = value.getDefault();
            LogUtils.getLogger().warn("Invalid boolean config {}, using default {}", value.getPath(), fallback);
            return fallback;
        }
    }

    static boolean coerceBoolean(Object raw, boolean fallback) {
        if (raw instanceof Boolean b) return b;
        if (raw instanceof String s) {
            String trimmed = s.trim();
            if (trimmed.equalsIgnoreCase("true")) return true;
            if (trimmed.equalsIgnoreCase("false")) return false;
        }
        return fallback;
    }

    public static void sanitizeBooleans(CommentedConfig data, List<ForgeConfigSpec.BooleanValue> values) {
        if (data == null) return;
        for (var value : values) {
            List<String> path = value.getPath();
            Object raw = data.getRaw(path);
            if (raw == null || raw instanceof Boolean) continue;
            boolean coerced = coerceBoolean(raw, value.getDefault());
            data.set(path, coerced);
            LogUtils.getLogger().warn("Normalized non-boolean config {} ({}) to {}",
                    path, raw.getClass().getSimpleName(), coerced);
        }
    }

    /** Before players can join: move private yt-dlp settings out of the world's synchronised file. */
    static void migrate() {
        for (ModConfig config : ConfigTracker.INSTANCE.configSets().get(ModConfig.Type.SERVER)) {
            // Values received from a server are not backed by a file and stay untouched.
            if (config.getSpec() == SERVER && config.getConfigData() instanceof CommentedFileConfig file) migrate(file);
        }
    }

    static void migrate(CommentedFileConfig file) {
        try {
            boolean cookies = !OLD_COOKIES.get().isBlank(), extra = !OLD_EXTRA.get().isEmpty();
            if (!cookies && !extra) return;
            Path path = file.getNioPath(), backup = path.resolveSibling(path.getFileName() + ".bak");
            if (Files.exists(backup, LinkOption.NOFOLLOW_LINKS))
                backup = path.resolveSibling(path.getFileName() + "." + System.currentTimeMillis() + ".bak");
            Files.copy(path, backup);
            // Save the new place first, so that a crash in between never loses a value.
            if (cookies) move(OLD_COOKIES, COOKIES, COOKIES.get().isBlank());
            if (extra) move(OLD_EXTRA, EXTRA, EXTRA.get().isEmpty());
            COMMON.save();
            if (cookies) OLD_COOKIES.set("");
            if (extra) OLD_EXTRA.set(List.of());
            file.save();
            LogUtils.getLogger().info("Moved private yt-dlp settings from {} to the common config; the old file is kept as {}",
                    path.getFileName(), backup.getFileName());
        } catch (IOException | RuntimeException ex) {
            LogUtils.getLogger().error("Cannot move ytdlp.cookiesFile and ytdlp.extraArgs out of the server config. They are still sent to players ({})",
                    ex.getClass().getSimpleName());
        }
    }

    private static <T> void move(ForgeConfigSpec.ConfigValue<T> from, ForgeConfigSpec.ConfigValue<T> to, boolean empty) {
        if (empty) to.set(from.get());
        else if (!from.get().equals(to.get()))
            LogUtils.getLogger().warn("Ignored the old server value of {}: the common config already sets it", String.join(".", to.getPath()));
    }

    private static void sanitize(ModConfig config) {
        var spec = config.getSpec();
        CommentedConfig data = config.getConfigData();
        if (spec == SERVER) sanitizeBooleans(data, SERVER_BOOLS);
        else if (spec == COMMON) sanitizeBooleans(data, COMMON_BOOLS);
        else if (spec == CLIENT) sanitizeBooleans(data, CLIENT_BOOLS);
    }

    @Mod.EventBusSubscriber(modid = "etched_plus", bus = Mod.EventBusSubscriber.Bus.MOD)
    public static final class Events {
        @SubscribeEvent
        public static void onLoad(ModConfigEvent.Loading event) { sanitize(event.getConfig()); }
        @SubscribeEvent
        public static void onReload(ModConfigEvent.Reloading event) { sanitize(event.getConfig()); }
    }
}
