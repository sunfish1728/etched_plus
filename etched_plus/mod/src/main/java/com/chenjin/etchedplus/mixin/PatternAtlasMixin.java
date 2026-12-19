package com.chenjin.etchedplus.mixin;

import com.chenjin.etchedplus.client.PatternAtlas;
import net.minecraft.client.renderer.texture.*;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.*;
import java.util.List;

@Mixin(value=SpriteLoader.class,remap=false)
abstract class PatternAtlasMixin {
    @ModifyVariable(method="m_261295_",at=@At("HEAD"),argsOnly=true,ordinal=0)
    private List<SpriteContents> etchedPlus$shade(List<SpriteContents> sprites) {
        return PatternAtlas.shade(sprites);
    }
}
