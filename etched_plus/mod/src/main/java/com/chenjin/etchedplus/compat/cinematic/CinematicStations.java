package com.chenjin.etchedplus.compat.cinematic;

import dev.dyslexic.cinematic.api.AddonStations;
import static com.chenjin.etchedplus.compat.cinematic.StationIds.*;

// Common side (server and client). Called only when ModList has "cinematic".
// The definitions must match the server's, so they do not follow the client config:
// with the config off the client registers no scene and Cinematic opens Etched's normal screen.
public final class CinematicStations {
    private CinematicStations() {}
    public static void register() {
        add(new AddonStations.Definition(ETCHING,ETCHING_BLOCK,ETCHING_MENU,StationIds::sides));
        add(new AddonStations.Definition(ALBUM,ALBUM_BLOCK,ALBUM_MENU,StationIds::sides));
    }
    private static void add(AddonStations.Definition definition) {
        try {
            AddonStations.register(definition);
        } catch (IllegalArgumentException | LinkageError taken) {
            // Another addon (or Etched itself) already owns this block, or the API differs.
            com.mojang.logging.LogUtils.getLogger().warn("Cinematic station {} not registered: {}",definition.id(),taken.getMessage());
        }
    }
    public static boolean registered(net.minecraft.resources.ResourceLocation id) {
        try {
            return AddonStations.byId(id)!=null;
        } catch (LinkageError | RuntimeException incompatible) {
            com.mojang.logging.LogUtils.getLogger().warn("Cinematic station lookup {} failed: {}",id,incompatible.getMessage());
            return false;
        }
    }
}
