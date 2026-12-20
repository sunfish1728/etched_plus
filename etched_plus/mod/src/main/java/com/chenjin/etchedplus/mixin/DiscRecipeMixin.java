package com.chenjin.etchedplus.mixin;

import com.chenjin.etchedplus.Config;
import com.chenjin.etchedplus.PressRules;
import com.google.gson.JsonElement;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.crafting.RecipeManager;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import java.util.*;

@Mixin(value=RecipeManager.class,remap=false)
abstract class DiscRecipeMixin {
    // Filter the resolved map before either recipe index is built, independent of pack ordering.
    @ModifyVariable(method="m_5787_(Ljava/util/Map;Lnet/minecraft/server/packs/resources/ResourceManager;Lnet/minecraft/util/profiling/ProfilerFiller;)V",
            at=@At("HEAD"),argsOnly=true,ordinal=0)
    private Map<ResourceLocation,JsonElement> etchedPlus$recipes(Map<ResourceLocation,JsonElement> recipes) {
        boolean allow = Config.bool(Config.DISC_SMELTING);
        if (allow) return recipes;
        var copy = new LinkedHashMap<>(recipes);
        copy.keySet().removeIf(id -> !PressRules.keepRecipe(id.toString(),allow));
        return copy;
    }
}
