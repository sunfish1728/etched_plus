package com.chenjin.etchedplus.mixin;

import com.chenjin.etchedplus.EtchCompat;
import com.chenjin.etchedplus.EtchLayout;
import com.chenjin.etchedplus.client.EtchPanel;
import gg.moonflower.etched.client.screen.EtchingScreen;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.events.GuiEventListener;
import org.spongepowered.asm.mixin.*;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value=EtchingScreen.class,remap=false)
abstract class EtchingScreenMixin implements EtchPanel.ErrorSource {
    @Shadow private String invalidReason;
    @Shadow private EditBox url;
    @Unique private int etchedPlus$pattern;

    public String etchedPlus$error() { return invalidReason; }

    // Etched 3.0.4 slotChanged gates visibility, editing and focus on both inputs.
    @ModifyVariable(method="m_7934_",at=@At("STORE"),index=4)
    private boolean etchedPlus$editable(boolean original) {
        boolean enabled=EtchCompat.etchingClient();
        etchedPlus$applyFocus=EtchLayout.focusUrl(enabled,original,etchedPlus$initialized!=url);
        etchedPlus$initialized=url;
        return original || enabled;
    }

    @Unique private EditBox etchedPlus$initialized;
    @Unique private boolean etchedPlus$applyFocus = true;

    @Redirect(method="m_7934_",at=@At(value="INVOKE",
            target="Lnet/minecraft/client/gui/components/EditBox;m_93692_(Z)V"))
    private void etchedPlus$boxFocus(EditBox box,boolean focused) {
        if (!EtchCompat.etchingClient() || etchedPlus$applyFocus) box.setFocused(focused);
    }

    @Redirect(method="m_7934_",at=@At(value="INVOKE",
            target="Lgg/moonflower/etched/client/screen/EtchingScreen;m_7522_(Lnet/minecraft/client/gui/components/events/GuiEventListener;)V"))
    private void etchedPlus$screenFocus(EtchingScreen screen,GuiEventListener target) {
        if (!EtchCompat.etchingClient() || etchedPlus$applyFocus) screen.setFocused(target);
    }

    @Redirect(method="m_7934_",at=@At(value="INVOKE",
            target="Lnet/minecraft/client/gui/components/EditBox;m_94144_(Ljava/lang/String;)V"))
    private void etchedPlus$keepInput(EditBox box,String value) {
        if (!EtchCompat.etchingClient()) box.setValue(value);
    }

    // Etched's track callback in slotChanged (lambda$slotChanged$1 in 3.0.4), matched by pattern + descriptor.
    @Inject(method="/^lambda\\$slotChanged\\$\\d+$/ desc=/^\\(Lgg\\/moonflower\\/etched\\/api\\/record\\/TrackData;\\)V$/",
            at=@At("HEAD"),cancellable=true)
    private void etchedPlus$keepTypedUrl(CallbackInfo ci) {
        if (EtchCompat.etchingClient() && !url.getValue().isBlank()) ci.cancel();
    }

    // Both loops store x=left+46+14*i, then y=top+65. Keep native selection and packets.
    @ModifyVariable(method="m_7286_",at=@At("STORE"),index=6)
    private int etchedPlus$drawX(int x) { return etchedPlus$patternX(x); }
    @ModifyVariable(method="m_7286_",at=@At("STORE"),index=7)
    private int etchedPlus$drawY(int y) { return etchedPlus$patternY(y); }
    @ModifyVariable(method="m_6375_",at=@At("STORE"),index=7)
    private int etchedPlus$clickX(int x) { return etchedPlus$patternX(x); }
    @ModifyVariable(method="m_6375_",at=@At("STORE"),index=8)
    private int etchedPlus$clickY(int y) { return etchedPlus$patternY(y); }

    @Unique private int etchedPlus$patternX(int x) {
        if (!EtchCompat.etchingClient()) return x;
        int left=((EtchingScreen)(Object)this).getGuiLeft();
        etchedPlus$pattern=(x-left-46)/14;
        return left+EtchLayout.pattern(etchedPlus$pattern).x();
    }
    @Unique private int etchedPlus$patternY(int y) {
        return EtchCompat.etchingClient()?y-65+EtchLayout.pattern(etchedPlus$pattern).y():y;
    }

    // The error texture extends down to y=60, past the button. Skip that blit.
    @ModifyArg(method="m_7286_",index=5,at=@At(value="INVOKE",ordinal=1,
            target="Lnet/minecraft/client/gui/GuiGraphics;m_280218_(Lnet/minecraft/resources/ResourceLocation;IIIIII)V"))
    private int etchedPlus$cross(int width) { return EtchCompat.etchingClient()?0:width; }

    // Replace only the old arrow tooltip. Input and inventory tooltips stay native.
    @Inject(method="m_280072_",at=@At("HEAD"),cancellable=true)
    private void etchedPlus$arrow(GuiGraphics g,int x,int y,CallbackInfo ci) {
        if (!EtchCompat.etchingClient()) return;
        var screen=(EtchingScreen)(Object)this;
        int dx=x-screen.getGuiLeft(),dy=y-screen.getGuiTop();
        if (dx>=83 && dx<110 && dy>=44 && dy<61) ci.cancel();
    }
}
