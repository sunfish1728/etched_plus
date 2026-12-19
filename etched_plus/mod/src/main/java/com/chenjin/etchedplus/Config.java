package com.chenjin.etchedplus;

import net.minecraftforge.common.ForgeConfigSpec;
import java.util.List;

public final class Config {
    public static final ForgeConfigSpec SERVER, CLIENT;
    public static final ForgeConfigSpec.IntValue STORAGE, CHUNK, RATE, CACHE, BUFFER_MS;
    public static final long MB = 1024L * 1024;

    static final ForgeConfigSpec.BooleanValue ENABLED;
    public static final ForgeConfigSpec.BooleanValue TOASTS, DYNAMIC_LIGHTS, FANCY_PARTICLES, CINEMATIC;
    static final ForgeConfigSpec.IntValue MAX_FILE, LEVEL, QUOTA, COOLDOWN, CONCURRENT;
    static final ForgeConfigSpec.ConfigValue<List<? extends String>> FORMATS;

    static final ForgeConfigSpec.BooleanValue ONLINE;
    static final ForgeConfigSpec.BooleanValue YOUTUBE;
    static final ForgeConfigSpec.BooleanValue BILI;
    static final ForgeConfigSpec.IntValue ONLINE_LEVEL;
    static final ForgeConfigSpec.IntValue MINUTES;
    static final ForgeConfigSpec.IntValue TIMEOUT;
    static final ForgeConfigSpec.IntValue DOWNLOADS, QUEUED, REQUESTS;
    static final ForgeConfigSpec.BooleanValue AUTO;
    static final ForgeConfigSpec.ConfigValue<String> PATH;
    static final ForgeConfigSpec.IntValue HOURS;
    static final ForgeConfigSpec.ConfigValue<String> COOKIES;
    static final ForgeConfigSpec.ConfigValue<List<? extends String>> EXTRA;
    public enum Eject { POP, INVENTORY }
    public static final ForgeConfigSpec.BooleanValue ETCH, PREVIEW, PARTICLES;
    public static final ForgeConfigSpec.DoubleValue SECONDS, VOLUME, RECORD_VOLUME;
    static final ForgeConfigSpec.EnumValue<Eject> EJECT;
    static final ForgeConfigSpec.IntValue PICKUP;
    public static final ForgeConfigSpec.BooleanValue PRESS_ENABLED, DISC_SMELTING;
    public static final ForgeConfigSpec.IntValue COOL, BLACK_COOL, MAX_LAYERS, PUMPS;
    static final ForgeConfigSpec COMMON;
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
        b.comment("Days since last request before removal. Zero keeps files forever (reserved).")
                .defineInRange("deleteUnusedAfterDays", 0, 0, 36500);
        b.pop().push("online");
        ONLINE = b.comment("Enable online imports.").define("enabled", true);
        YOUTUBE = b.comment("Allow YouTube links.").define("allowYoutube", true);
        BILI = b.comment("Allow Bilibili links.").define("allowBilibili", true);
        ONLINE_LEVEL = b.comment("Minimum operator level for online imports.").defineInRange("permissionLevel", 0, 0, 4);
        MINUTES = b.comment("Maximum track length in minutes.").defineInRange("maxDurationMinutes", 20, 1, 1440);
        TIMEOUT = b.comment("Total timeout in seconds including queue wait.").defineInRange("downloadTimeoutSeconds", 180, 1, 86400);
        DOWNLOADS = b.comment("Simultaneous online downloads.").defineInRange("maxConcurrentDownloads", 2, 1, 32);
        QUEUED = b.comment("Server-wide waiting slots.").defineInRange("maxQueuedDownloads", 8, 0, 256);
        b.pop().push("ytdlp");
        AUTO = b.comment("Fetch yt-dlp automatically.").define("autoDownload", true);
        PATH = b.comment("Executable path. Empty selects the managed copy.").define("path", "");
        HOURS = b.comment("Update interval in hours.").defineInRange("autoUpdateHours", 24, 0, 8760);
        COOKIES = b.comment("Optional cookies file path.").define("cookiesFile", "");
        EXTRA = b.comment("Extra arguments, one per element.").defineListAllowEmpty("extraArgs", List.<String>of(), String.class::isInstance);
        b.pop().push("transfer");
        CHUNK = b.comment("Maximum download payload per packet in KiB.").defineInRange("chunkSizeKB", 32, 1, 256);
        REQUESTS = b.comment("Download requests per second per connection, burst 8.").defineInRange("maxRequestsPerSecond", 4, 1, 128);
        RATE = b.comment("Combined KiB/s per player. Zero is unlimited.").defineInRange("maxKBpsPerPlayer", 2048, 0, 1048576);
        b.pop();
        b.push("etching");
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
        CINEMATIC = b.comment("Cinematic Interactions scenes for the etching table and album jukebox. Restart to apply.").define("cinematicInteractions",true);
        b.pop();
        b.push("audio");
        RECORD_VOLUME = b.comment("Multiplier for jukebox and music-disc sounds, which are in the Records category (vanilla and Etched discs). Note blocks are excluded. 1.0 is vanilla loudness; applied after the vanilla clamp, so values above 1 really are louder. Hearing distance is unchanged.").defineInRange("recordVolumeMultiplier",1.5,0.0,4.0);
        b.pop();
        CLIENT = b.build();
    }
}
