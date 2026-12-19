package com.chenjin.etchedplus;

import net.minecraft.core.RegistryAccess;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.inventory.CraftingContainer;
import net.minecraft.world.item.*;
import net.minecraft.world.item.crafting.*;
import net.minecraft.world.level.Level;

public final class DyeRecipe extends ShapelessRecipe {
    DyeRecipe(ShapelessRecipe recipe) {
        super(recipe.getId(),recipe.getGroup(),recipe.category(),recipe.getResultItem(RegistryAccess.EMPTY),recipe.getIngredients());
    }
    static final class Serializer implements RecipeSerializer<DyeRecipe> {
        @Override public DyeRecipe fromJson(ResourceLocation id,com.google.gson.JsonObject json) {
            return new DyeRecipe(RecipeSerializer.SHAPELESS_RECIPE.fromJson(id,json));
        }
        @Override public DyeRecipe fromNetwork(ResourceLocation id,net.minecraft.network.FriendlyByteBuf buf) {
            return new DyeRecipe(RecipeSerializer.SHAPELESS_RECIPE.fromNetwork(id,buf));
        }
        @Override public void toNetwork(net.minecraft.network.FriendlyByteBuf buf,DyeRecipe recipe) {
            RecipeSerializer.SHAPELESS_RECIPE.toNetwork(buf,recipe);
        }
    }
    @Override public RecipeSerializer<?> getSerializer() { return PressAssets.DYE.get(); }
    @Override public boolean matches(CraftingContainer grid,Level level) {
        return !assemble(grid,RegistryAccess.EMPTY).isEmpty();
    }
    @Override public ItemStack assemble(CraftingContainer grid,RegistryAccess access) {
        var output=getResultItem(access).getItem();
        var mix=new Mix();
        int pellets=0,dyes=0;
        for (int i=0;i<grid.getContainerSize();i++) {
            var stack=grid.getItem(i);
            if (stack.isEmpty()) continue;
            if (getIngredients().get(0).test(stack)) {
                pellets++;
                if (stack.is(output)) mix.add(VinylData.pellet(stack).color());
            } else if (getIngredients().get(1).test(stack)) {
                DyeColor color=stack.getItem() instanceof DyeItem dye?dye.getDyeColor():DyeColor.getColor(stack);
                if (color==null && stack.is(DyeColor.BLACK.getTag())) color=DyeColor.BLACK;
                if (color==null) return ItemStack.EMPTY;
                mix.dye(color);
                dyes++;
            } else return ItemStack.EMPTY;
        }
        if (pellets==0 || dyes==0 || pellets+dyes>9) return ItemStack.EMPTY;
        return VinylData.dyed(mix.rgb()).pellets(output,pellets);
    }

    // JEI example for heating untagged dyed pellets: they count as white dye.
    public static ItemStack heatExample() {
        return VinylData.dyed(VinylData.WHITE).stack(PressAssets.HOT.get(),1);
    }

    public static ItemStack example(boolean redye,DyeColor dye) {
        var mix=new Mix();
        if (redye) mix.add(VinylData.WHITE);
        mix.dye(dye);
        return VinylData.dyed(mix.rgb()).pellets(PressAssets.DYED.get(),1);
    }

    // Same integer channel averages and floating-point brightness correction as dyeArmor.
    static final class Mix {
        private int r,g,b,brightness,count;
        void dye(DyeColor color) {
            float[] c=color.getTextureDiffuseColors();
            add((int)(255*c[0])<<16 | (int)(255*c[1])<<8 | (int)(255*c[2]));
        }
        void add(int rgb) {
            int x=rgb>>16&255,y=rgb>>8&255,z=rgb&255;
            r+=x; g+=y; b+=z;
            brightness+=Math.max(x,Math.max(y,z));
            count++;
        }
        int rgb() {
            int x=r/count,y=g/count,z=b/count;
            float average=(float)brightness/count, peak=Math.max(x,Math.max(y,z));
            if (peak==0) return 0;
            return (int)(x*average/peak)<<16 | (int)(y*average/peak)<<8 | (int)(z*average/peak);
        }
    }
}
