package com.chenjin.etchedplus.boot;

import java.util.*;

/**
 * Which etched_plus mixins really applied. Pure Java, no Minecraft or ASM types.
 *
 * <p>The Mixin config plugin may be loaded by a different class loader than the game code that reads
 * the result, so results travel through JVM system properties ({@code etched_plus.mixin.<Name>}),
 * which every loader sees. Value {@code ok}, or {@code fail:<reason>}.
 */
public final class MixinStatus {
    public static final String OK = "ok";
    private static final String PREFIX = "etched_plus.mixin.";
    private static final String PLUGIN = PREFIX + "plugin";

    /** Mixin simple name -> target classes (binary names), in the order to force-load them. */
    public static final Map<String, List<String>> TARGETS;
    /** Mixins applied on the client only. */
    public static final Set<String> CLIENT = Set.of("RadioScreenMixin", "PatternAtlasMixin", "SoundGainMixin", "OnlineAudioMixin",
            "EtchingScreenMixin", "SoundEngineMixin", "ChannelMixin", "RawAudioSourceMixin",
            "Mp3InputStreamMixin", "SoundTrackerMixin");
    /** Mixins into other optional mods; nothing is wrong when the target does not exist. */
    public static final Set<String> OPTIONAL = Set.of("BackpackDiscMixin");
    static {
        var m = new LinkedHashMap<String, List<String>>();
        m.put("RadioScreenMixin", List.of("gg.moonflower.etched.client.screen.RadioScreen"));
        m.put("RadioMenuMixin", List.of("gg.moonflower.etched.common.menu.RadioMenu"));
        m.put("RadioBlockEntityMixin", List.of("gg.moonflower.etched.common.blockentity.RadioBlockEntity"));
        m.put("EtchingMenuMixin", List.of("gg.moonflower.etched.common.menu.EtchingMenu"));
        m.put("EtchingResultMixin", List.of("gg.moonflower.etched.common.menu.EtchingMenu$2"));
        m.put("TurntableMixin", List.of("net.minecraft.world.level.block.entity.JukeboxBlockEntity"));
        m.put("HopperMixin", List.of("net.minecraft.world.level.block.entity.HopperBlockEntity"));
        m.put("DiscRecipeMixin", List.of("net.minecraft.world.item.crafting.RecipeManager"));
        m.put("FurnaceMixin", List.of("net.minecraft.world.level.block.entity.AbstractFurnaceBlockEntity"));
        m.put("PatternAtlasMixin", List.of("net.minecraft.client.renderer.texture.SpriteLoader"));
        m.put("OnlineAudioMixin", List.of("gg.moonflower.etched.api.sound.AbstractOnlineSoundInstance"));
        m.put("EtchingScreenMixin", List.of("gg.moonflower.etched.client.screen.EtchingScreen"));
        m.put("SoundEngineMixin", List.of("net.minecraft.client.sounds.SoundEngine"));
        m.put("SoundGainMixin", List.of("net.minecraft.client.sounds.SoundEngine"));
        m.put("ChannelMixin", List.of("com.mojang.blaze3d.audio.Channel"));
        m.put("RawAudioSourceMixin", List.of("gg.moonflower.etched.api.sound.source.RawAudioSource"));
        m.put("BackpackDiscMixin", List.of("com.absolutebuddies.sophisticatedbackpacksetchedintegration.EtchedDiscHandler"));
        m.put("Mp3InputStreamMixin", List.of("gg.moonflower.etched.api.util.Mp3InputStream"));
        m.put("SoundTrackerMixin", List.of("gg.moonflower.etched.api.sound.SoundTracker"));
        TARGETS = Collections.unmodifiableMap(m);
    }

    private MixinStatus() {}

    static void pluginLoaded() { System.setProperty(PLUGIN, "1"); }
    /** False when no plugin ran (standalone smoke checks): every feature then counts as available. */
    public static boolean pluginActive() { return System.getProperty(PLUGIN) != null; }

    public static void ok(String mixin) {
        // A failure recorded earlier for the same mixin (another target) is kept.
        if (get(mixin) == null) System.setProperty(PREFIX + mixin, OK);
    }
    public static void fail(String mixin, String reason) {
        System.setProperty(PREFIX + mixin, "fail:" + reason);
    }
    /** {@code ok}, {@code fail:...}, or null when the mixin never reached postApply (not loaded or dropped). */
    public static String get(String mixin) { return System.getProperty(PREFIX + mixin); }
    /** Test hook: forget a result. */
    public static void clear(String mixin) { System.clearProperty(PREFIX + mixin); }

    public static String simpleName(String mixinClass) {
        return mixinClass.substring(mixinClass.lastIndexOf('.') + 1);
    }
}
