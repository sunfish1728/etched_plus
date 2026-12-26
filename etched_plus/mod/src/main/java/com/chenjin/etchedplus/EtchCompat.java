package com.chenjin.etchedplus;

import com.chenjin.etchedplus.boot.MixinStatus;
import net.minecraft.world.entity.player.Player;
import net.minecraftforge.fml.loading.FMLEnvironment;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Which mixin-backed features this game instance can use. A mixin that did not apply (Etched build
 * mismatch, conflicting mod) only switches its feature off; Etched's original behaviour is used instead.
 *
 * <p>Etching flow (Etch button, panel, animation, Cinematic etching scene, result-slot hiding) also needs
 * the other side: the server tells the client whether it runs the flow, the client tells the server
 * whether it can show it (optional {@link CompatNet} channel). Menus are closed while a reply is pending.
 */
public final class EtchCompat {
    private static final Map<String, Boolean> CACHE = new ConcurrentHashMap<>();
    /** Client only: does the connected server run the Etched Plus etching flow? */
    static volatile boolean serverEtching = true;
    /** Server only: players whose client cannot show the etching flow. */
    private static final Set<UUID> CLIENT_UNSUPPORTED = ConcurrentHashMap.newKeySet();

    /** Mixin-provided result-container hook (EtchingResultMixin). */
    public interface Owned { void etchedPlus$owner(Player player); }

    private EtchCompat() {}

    private static boolean client() {
        try { return FMLEnvironment.dist != null && FMLEnvironment.dist.isClient(); }
        catch (Throwable standalone) { return false; }
    }

    private static boolean fmlActive() {
        try { return FMLEnvironment.dist != null; }
        catch (Throwable standalone) { return false; }
    }

    /** True when the named mixin fully applied. Loads its target classes first if needed. */
    public static boolean supported(String mixin) {
        var known = CACHE.get(mixin);
        if (known != null) return known;
        if (!MixinStatus.pluginActive()) {
            // Only standalone checks (no Forge Dist, or explicit opt-in) treat missing Mixin as available.
            if (Boolean.getBoolean("etched_plus.standalone") || !fmlActive()) return true;
            CACHE.put(mixin, false);
            return false;
        }
        load(mixin);
        String status = MixinStatus.get(mixin);
        // Still nothing: Mixin dropped the mixin with an error before postApply, or the target is absent.
        boolean ok = MixinStatus.OK.equals(status);
        CACHE.put(mixin, ok);
        return ok;
    }

    private static boolean exists(String type) {
        return EtchCompat.class.getClassLoader().getResource(type.replace('.','/') + ".class") != null;
    }

    private static void load(String mixin) {
        if (MixinStatus.CLIENT.contains(mixin) && !client()) return;
        for (String target : MixinStatus.TARGETS.getOrDefault(mixin, List.of())) {
            try { Class.forName(target, false, EtchCompat.class.getClassLoader()); }
            catch (Throwable missing) { MixinStatus.fail(mixin,"class loading failed: "+missing);
                com.mojang.logging.LogUtils.getLogger().error("Cannot load required class {}. Feature fallback may be impossible",target,missing);
             }
        }
    }

    /** This instance can run the etching flow: menu hooks, result container and (client) screen hooks. */
    public static boolean etchingSupported() {
        return supported("EtchingMenuMixin") && supported("EtchingResultMixin")
                && (!client() || supported("EtchingScreenMixin"));
    }

    /** Server-wide flow switch, without per-player state (config and local mixins). */
    public static boolean etching() {
        return Config.bool(Config.ETCH) && etchingSupported();
    }

    /** Flow switch for one player's menu. Client side: also needs the server; server side: also needs the client. */
    public static boolean etching(Player player) {
        if (!etching()) return false;
        if (player == null) return true;
        if (player.level().isClientSide) return serverEtching;
        return !CLIENT_UNSUPPORTED.contains(player.getUUID());
    }

    /** Client code without a player at hand (screens, Cinematic scene). */
    public static boolean etchingClient() { return etching() && serverEtching; }

    public static boolean radio() {
        return supported("RadioMenuMixin") && supported("RadioBlockEntityMixin");
    }

    public static boolean decoder() { return supported("OnlineAudioMixin"); }
    public static boolean patterns() { return supported("PatternAtlasMixin"); }
    public static boolean recordVolume() { return (directGain() || supported("SoundEngineMixin")) && supported("ChannelMixin"); }
    /** The gain is applied to the final channel volume; SoundEngineMixin then does nothing. */
    public static boolean directGain() { return supported("SoundGainMixin"); }

    static void clientReport(UUID player, boolean supported) {
        if (supported) CLIENT_UNSUPPORTED.remove(player);
        else CLIENT_UNSUPPORTED.add(player);
    }
    static void forget(UUID player) { CLIENT_UNSUPPORTED.remove(player); }

    // Feature each mixin backs, for the log line.
    private static final Map<String, String> FEATURE = Map.ofEntries(
            Map.entry("RadioScreenMixin", "radio panel"),
            Map.entry("RadioMenuMixin", "radio imports"),
            Map.entry("RadioBlockEntityMixin", "radio imports and original links"),
            Map.entry("RawAudioSourceMixin", "independent streams for concurrent playback of the same track"),
            Map.entry("Mp3InputStreamMixin", "correct speed of mono and low sample rate MP3"),
            Map.entry("SoundTrackerMixin", "playing a disc again after its download failed (needs a new login)"),
            Map.entry("EtchingMenuMixin", "Etched Plus etching flow (Etched's original etching table is used; uploads still work)"),
            Map.entry("EtchingResultMixin", "Etched Plus etching flow (Etched's original etching table is used)"),
            Map.entry("EtchingScreenMixin", "Etched Plus etching panel (Etched's original screen is used)"),
            Map.entry("OnlineAudioMixin", "built-in decoder (only Etched's mp3/ogg/wav play)"),
            Map.entry("PatternAtlasMixin", "vinyl pattern rendering"),
            Map.entry("BackpackDiscMixin", "real song length in backpack jukeboxes for older discs"),
            Map.entry("SoundGainMixin", "record volume multiplier together with mods that replace the volume calculation"),
            Map.entry("SoundEngineMixin", "fallback for the record volume multiplier"),
            Map.entry("ChannelMixin", "record volume multiplier (vanilla volume)"),
            Map.entry("DiscRecipeMixin", "pressing.allowDiscSmelting=false (Etched's disc smelting recipe stays)"),
            Map.entry("FurnaceMixin", "hot puck timer start on furnace extraction (starts on the next inventory tick)"),
            Map.entry("TurntableMixin", "jukebox disc appearance and progress"),
            Map.entry("HopperMixin", "hopper pickup lock for freshly etched discs"));

    /** One WARN line listing every mixin that did not apply and what was switched off. Never throws. */
    public static void report() {
        try {
            if (!MixinStatus.pluginActive()) {
                if (fmlActive() && !Boolean.getBoolean("etched_plus.standalone"))
                    com.mojang.logging.LogUtils.getLogger().warn(
                            "Etched Plus compatibility: Mixin plugin did not load; all mixin-backed features are disabled.");
                return;
            }
            boolean client = client();
            var failed = new ArrayList<String>();
            var off = new LinkedHashSet<String>();
            for (String mixin : MixinStatus.TARGETS.keySet()) {
                if (MixinStatus.CLIENT.contains(mixin) && !client) continue;
                if (MixinStatus.OPTIONAL.contains(mixin) && MixinStatus.TARGETS.get(mixin).stream().noneMatch(EtchCompat::exists)) continue;
                if (supported(mixin)) continue;
                String status = MixinStatus.get(mixin);
                failed.add(mixin + " [" + (status == null ? "not applied (see Mixin errors above)" : status) + "]");
                off.add(FEATURE.getOrDefault(mixin, mixin));
            }
            var log = com.mojang.logging.LogUtils.getLogger();
            if (failed.isEmpty()) log.info("Etched Plus: all mixins applied");
            else log.warn("Etched Plus compatibility: {} mixin(s) did not apply: {} -> disabled: {}.",
                    failed.size(), String.join(" | ", failed), String.join("; ", off));
        } catch (Throwable ignored) {
            // Reporting must never break loading.
        }
    }
}
