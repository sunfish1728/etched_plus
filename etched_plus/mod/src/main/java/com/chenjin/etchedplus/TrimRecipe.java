package com.chenjin.etchedplus;

import net.minecraft.core.*;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.inventory.CraftingContainer;
import net.minecraft.world.item.*;
import net.minecraft.world.item.crafting.*;
import net.minecraft.world.level.Level;
import net.minecraftforge.common.Tags;

final class TrimRecipe extends ShapelessRecipe {
    TrimRecipe(ShapelessRecipe recipe) {
        this(recipe,recipe.getResultItem(RegistryAccess.EMPTY));
    }
    TrimRecipe(ShapelessRecipe recipe, ItemStack blank) {
        super(recipe.getId(),recipe.getGroup(),recipe.category(),blank,recipe.getIngredients());
    }
    static final class Serializer implements RecipeSerializer<TrimRecipe> {
        @Override public TrimRecipe fromJson(ResourceLocation id,com.google.gson.JsonObject json) {
            return new TrimRecipe(RecipeSerializer.SHAPELESS_RECIPE.fromJson(id,json));
        }
        @Override public TrimRecipe fromNetwork(ResourceLocation id,net.minecraft.network.FriendlyByteBuf buf) {
            return new TrimRecipe(RecipeSerializer.SHAPELESS_RECIPE.fromNetwork(id,buf));
        }
        @Override public void toNetwork(net.minecraft.network.FriendlyByteBuf buf,TrimRecipe recipe) {
            RecipeSerializer.SHAPELESS_RECIPE.toNetwork(buf,recipe);
        }
    }
    static boolean shears(ItemStack stack) {
        return stack.getItem() instanceof ShearsItem || stack.is(Tags.Items.SHEARS);
    }
    @Override public boolean matches(CraftingContainer grid,Level level) {
        boolean tool=false, disc=false;
        for (int i=0;i<grid.getContainerSize();i++) {
            var stack=grid.getItem(i);
            if (stack.isEmpty()) continue;
            if (!tool && shears(stack)) tool=true;
            else if (!disc && stack.is(PressAssets.ROUGH.get())) disc=true;
            else return false;
        }
        return tool && disc;
    }
    @Override public ItemStack assemble(CraftingContainer grid,RegistryAccess access) {
        for (int i=0;i<grid.getContainerSize();i++)
            if (grid.getItem(i).is(PressAssets.ROUGH.get())) return PressAssets.blank(grid.getItem(i));
        return ItemStack.EMPTY;
    }
    @Override public NonNullList<ItemStack> getRemainingItems(CraftingContainer grid) {
        var remaining=NonNullList.withSize(grid.getContainerSize(),ItemStack.EMPTY);
        for (int i=0;i<grid.getContainerSize();i++) {
            var stack=grid.getItem(i);
            if (!shears(stack)) continue;
            var tool=stack.copyWithCount(1);
            if (!tool.hurt(PressRules.toolCost(PressRules.Action.TRIM),net.minecraft.util.RandomSource.create(),null))
                remaining.set(i,tool);
        }
        return remaining;
    }
    @Override public boolean canCraftInDimensions(int w,int h) { return w*h>=2; }
    @Override public RecipeSerializer<?> getSerializer() { return PressAssets.CUT.get(); }
}
