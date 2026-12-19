package com.chenjin.etchedplus.compat.cinematic;

import gg.moonflower.etched.common.menu.AlbumJukeboxMenu;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.world.phys.Vec3;

// Album jukebox scene: the nine menu slots are a 3x3 rack on the block's top face.
// Discs are laid in and lifted out by hand through normal menu slot clicks, so Etched's own
// slot rules (playable records only) and its playback logic stay in charge.
final class AlbumJukeboxStation extends TopStation<AlbumJukeboxMenu> {
    private static final double STEP=.27;

    AlbumJukeboxStation(BlockPos pos,Direction side) {
        super(pos,side,StationIds.ALBUM_MENU,StationIds.ALBUM_INPUTS,1.0);
    }

    @Override protected int slots() { return StationIds.ALBUM_INPUTS; }

    // Slot i is row i/3 (far to near), column i%3 (left to right), matching the screen's grid.
    @Override protected Vec3 restPoint(int slot) {
        int row=slot/3, col=slot%3;
        return top.add(right().scale((col-1)*STEP)).add(forward().scale((1-row)*STEP));
    }
    @Override protected float itemScale(int slot) { return .22f; }
    @Override public Component hint() { return Component.translatable("etched_plus.cinematic.hint.album"); }
}
