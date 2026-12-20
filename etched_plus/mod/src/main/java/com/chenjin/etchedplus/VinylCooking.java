package com.chenjin.etchedplus;

import com.google.gson.JsonObject;
import net.minecraft.core.RegistryAccess;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.Container;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.*;
import java.util.function.Function;

// Keep the vanilla cooking types and wire formats. Forge calls assemble with the furnace inventory.
record VinylCooking<T extends AbstractCookingRecipe>(RecipeSerializer<T> delegate, Function<T,T> wrap)
        implements RecipeSerializer<T> {
    public T fromJson(ResourceLocation id,JsonObject json) { return wrap.apply(delegate.fromJson(id,json)); }
    public T fromNetwork(ResourceLocation id,FriendlyByteBuf buf) { return wrap.apply(delegate.fromNetwork(id,buf)); }
    public void toNetwork(FriendlyByteBuf buf,T recipe) { delegate.toNetwork(buf,recipe); }

    static final class Heat extends SmeltingRecipe {
        Heat(SmeltingRecipe r) {
            super(r.getId(),r.getGroup(),r.category(),r.getIngredients().get(0),r.getResultItem(RegistryAccess.EMPTY),
                    r.getExperience(),r.getCookingTime());
        }
        @Override public RecipeSerializer<?> getSerializer() { return PressAssets.HEAT_SERIALIZER.get(); }
        @Override public ItemStack assemble(Container furnace, RegistryAccess access) {
            var input=furnace.getItem(0);
            if (input.is(PressAssets.RESIN.get())) return VinylData.CLEAR.stack(PressAssets.HOT.get(),1);
            if (input.is(PressAssets.DYED.get())) return VinylData.pellet(input).stack(PressAssets.HOT.get(),1);
            return VinylData.make(PressAssets.HOT.get(),input);
        }
    }
    static final class Recycle extends BlastingRecipe {
        Recycle(BlastingRecipe r) {
            super(r.getId(),r.getGroup(),r.category(),r.getIngredients().get(0),r.getResultItem(RegistryAccess.EMPTY),
                    r.getExperience(),r.getCookingTime());
        }
        @Override public RecipeSerializer<?> getSerializer() { return PressAssets.RECYCLE_SERIALIZER.get(); }
        @Override public ItemStack assemble(Container furnace, RegistryAccess access) {
            return VinylData.body(furnace.getItem(0).getTag()).recycle().stack(getResultItem(access).getItem(),1);
        }
    }
}
