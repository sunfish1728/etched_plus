package com.chenjin.etchedplus.compat;

import gg.moonflower.etched.client.screen.EtchingScreen;
import mezz.jei.api.IModPlugin;
import mezz.jei.api.JeiPlugin;
import mezz.jei.api.gui.handlers.IGuiContainerHandler;
import mezz.jei.api.registration.IGuiHandlerRegistration;
import net.minecraft.client.renderer.Rect2i;
import net.minecraft.resources.ResourceLocation;
import java.util.List;

/** Only loaded by JEI when it is installed: keeps JEI's overlays off our etching-table widgets. */
@JeiPlugin
public final class EtchedPlusJei implements IModPlugin {
    @Override public ResourceLocation getPluginUid() { return new ResourceLocation("etched_plus","jei"); }
    @Override public void registerGuiHandlers(IGuiHandlerRegistration r) {
        r.addGuiContainerHandler(EtchingScreen.class,new IGuiContainerHandler<EtchingScreen>() {
            @Override public List<Rect2i> getGuiExtraAreas(EtchingScreen s) {
                return com.chenjin.etchedplus.client.JeiAreas.of(s);
            }
        });
    }
}
