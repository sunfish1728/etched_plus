package com.chenjin.etchedplus.mixin;

import com.chenjin.etchedplus.client.RadioPanel;
import gg.moonflower.etched.client.screen.RadioScreen;
import gg.moonflower.etched.common.menu.RadioMenu;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Inventory;
import org.spongepowered.asm.mixin.*;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Etched 3.0.4 RadioScreen: taller window (status strip), own background, original link in the field.
 *  Widgets are added by {@link RadioPanel} on ScreenEvent.Init.Post. Channel absent: vanilla. */
@Mixin(value=RadioScreen.class,remap=false)
abstract class RadioScreenMixin extends AbstractContainerScreen<RadioMenu> implements RadioPanel.Host {
    @Shadow private EditBox url;
    @Shadow private boolean canEdit;
    @Unique private boolean etchedPlus$radio;

    private RadioScreenMixin(RadioMenu menu,Inventory inv,Component title) { super(menu,inv,title); }

    public boolean etchedPlus$radio() { return etchedPlus$radio; }
    public EditBox etchedPlus$url() { return url; }
    public boolean etchedPlus$canEdit() { return canEdit; }

    // Constructor stores imageHeight=39; runs before init(), so leftPos/topPos and the Done button follow the new height.
    @Inject(method="<init>",at=@At("TAIL"))
    private void etchedPlus$create(RadioMenu menu,Inventory inv,Component title,CallbackInfo ci) {
        etchedPlus$radio=RadioPanel.enabled();
        if (etchedPlus$radio) imageHeight=RadioPanel.H;
    }

    @Inject(method="m_7286_",at=@At("HEAD"),cancellable=true)
    private void etchedPlus$background(GuiGraphics g,float partial,int mx,int my,CallbackInfo ci) {
        if (etchedPlus$radio) { RadioPanel.background(g,this); ci.cancel(); }
    }

    @Inject(method="receiveUrl",at=@At("TAIL"))
    private void etchedPlus$received(String value,CallbackInfo ci) {
        if (etchedPlus$radio) RadioPanel.received(this);
    }
}
