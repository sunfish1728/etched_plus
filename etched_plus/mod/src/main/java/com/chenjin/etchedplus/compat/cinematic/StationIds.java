package com.chenjin.etchedplus.compat.cinematic;

import gg.moonflower.etched.common.menu.AlbumJukeboxMenu;
import gg.moonflower.etched.common.menu.EtchingMenu;
import net.minecraft.core.Direction;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.DirectionProperty;
import java.util.ArrayList;
import java.util.List;

// Plain data shared by the Cinematic stations. No Cinematic types, so smoke checks can load it.
public final class StationIds {
    private StationIds() {}
    /** Cinematic Interactions support is off: no stations or scenes are registered. Flip to re-enable. */
    public static final boolean ENABLED = false;
    public static final ResourceLocation ETCHING=new ResourceLocation("etched_plus","etching_table");
    public static final ResourceLocation ALBUM=new ResourceLocation("etched_plus","album_jukebox");
    public static final ResourceLocation ETCHING_BLOCK=new ResourceLocation("etched","etching_table");
    public static final ResourceLocation ALBUM_BLOCK=new ResourceLocation("etched","album_jukebox");
    public static final Class<EtchingMenu> ETCHING_MENU=EtchingMenu.class;
    public static final Class<AlbumJukeboxMenu> ALBUM_MENU=AlbumJukeboxMenu.class;
    // Etched menu slots: etching table disc 0, label 1 (result 2 stays hidden); album jukebox 0-8.
    public static final int ETCHING_INPUTS=2, ALBUM_INPUTS=9;

    // The block's front first, then the other horizontal sides. Never a vertical side.
    public static List<Direction> sides(Direction facing) {
        var sides=new ArrayList<Direction>(4);
        if (facing!=null && facing.getAxis().isHorizontal()) sides.add(facing);
        for (var d:Direction.Plane.HORIZONTAL) if (!sides.contains(d)) sides.add(d);
        return List.copyOf(sides);
    }
    public static List<Direction> sides(BlockState state) {
        Direction facing=null;
        for (var property:state.getProperties())
            if (property instanceof DirectionProperty d && d.getName().equals("facing")) facing=state.getValue(d);
        return sides(facing);
    }
}
