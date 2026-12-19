package com.chenjin.etchedplus.client;

import gg.moonflower.etched.client.screen.EtchingScreen;
import net.minecraft.client.renderer.Rect2i;
import java.util.List;

public final class JeiAreas {
    private JeiAreas() {}
    public static List<Rect2i> of(EtchingScreen s) { return EtchPanel.areas(s); }
}
