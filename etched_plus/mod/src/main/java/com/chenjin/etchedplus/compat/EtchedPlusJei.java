package com.chenjin.etchedplus.compat;

import com.chenjin.etchedplus.Config;
import com.chenjin.etchedplus.PressAssets;
import gg.moonflower.etched.core.registry.EtchedBlocks;
import gg.moonflower.etched.core.registry.EtchedItems;
import mezz.jei.api.gui.builder.IRecipeLayoutBuilder;
import mezz.jei.api.gui.drawable.IDrawable;
import mezz.jei.api.gui.ingredient.IRecipeSlotsView;
import mezz.jei.api.gui.ingredient.ICraftingGridHelper;
import mezz.jei.api.recipe.category.extensions.vanilla.crafting.ICraftingCategoryExtension;
import net.minecraft.world.item.crafting.ShapelessRecipe;
import com.chenjin.etchedplus.DyeRecipe;
import net.minecraft.core.RegistryAccess;
import mezz.jei.api.helpers.IGuiHelper;
import mezz.jei.api.recipe.*;
import mezz.jei.api.recipe.category.IRecipeCategory;
import mezz.jei.api.registration.*;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.*;
import static mezz.jei.api.recipe.RecipeIngredientRole.*;
import mezz.jei.api.IModPlugin;
import mezz.jei.api.JeiPlugin;
import net.minecraft.resources.ResourceLocation;
import java.util.List;

@JeiPlugin
public final class EtchedPlusJei implements IModPlugin {
    @Override public ResourceLocation getPluginUid() { return new ResourceLocation("etched_plus","jei"); }
    private enum Step { PUMP, PATTERNS, TRIM, ETCH }
    private static final RecipeType<Step> PRESS=RecipeType.create("etched_plus","pressing",Step.class);
    private static final RecipeType<Step> ETCH=RecipeType.create("etched_plus","etching",Step.class);

    // Keep JEI's overlays clear of the online-failure guide card next to the etching table.
    @Override public void registerGuiHandlers(IGuiHandlerRegistration r) {
        r.addGuiContainerHandler(gg.moonflower.etched.client.screen.EtchingScreen.class,
                new mezz.jei.api.gui.handlers.IGuiContainerHandler<gg.moonflower.etched.client.screen.EtchingScreen>() {
            @Override public List<net.minecraft.client.renderer.Rect2i> getGuiExtraAreas(gg.moonflower.etched.client.screen.EtchingScreen screen) {
                return com.chenjin.etchedplus.client.EtchPanel.extraAreas();
            }
        });
        r.addGuiContainerHandler(gg.moonflower.etched.client.screen.RadioScreen.class,
                new mezz.jei.api.gui.handlers.IGuiContainerHandler<gg.moonflower.etched.client.screen.RadioScreen>() {
            @Override public List<net.minecraft.client.renderer.Rect2i> getGuiExtraAreas(gg.moonflower.etched.client.screen.RadioScreen screen) {
                return com.chenjin.etchedplus.client.RadioPanel.extraAreas();
            }
        });
    }
    @Override public void registerVanillaCategoryExtensions(IVanillaCategoryExtensionRegistration r) {
        r.getCraftingCategory().addCategoryExtension(ShapelessRecipe.class,
                recipe -> recipe instanceof DyeRecipe || List.of(PressAssets.PELLETS,PressAssets.RESIN).stream()
                        .anyMatch(item->recipe.getId().equals(item.getId())
                                && recipe.getResultItem(RegistryAccess.EMPTY).is(item.get())),
                PelletDisplay::new);
    }

    public record PelletDisplay(ShapelessRecipe recipe) implements ICraftingCategoryExtension {
        @Override public ResourceLocation getRegistryName() { return recipe.getId(); }
        @Override public void setRecipe(IRecipeLayoutBuilder b,ICraftingGridHelper grid,IFocusGroup focuses) {
            if (recipe instanceof DyeRecipe) {
                var pellets=new java.util.ArrayList<ItemStack>();
                var dyes=new java.util.ArrayList<ItemStack>();
                var outputs=new java.util.ArrayList<ItemStack>();
                for (var dye:DyeColor.values()) for (boolean redye:List.of(false,true)) {
                    pellets.add(new ItemStack(redye?PressAssets.DYED.get():PressAssets.RESIN.get()));
                    dyes.add(new ItemStack(DyeItem.byColor(dye)));
                    outputs.add(DyeRecipe.example(redye,dye));
                }
                var slots=grid.createAndSetInputs(b,List.of(pellets,dyes),0,0);
                b.createFocusLink(slots.get(0),slots.get(1),grid.createAndSetOutputs(b,outputs));
                b.setShapeless();
                return;
            }
            grid.createAndSetIngredients(b,recipe.getIngredients(),0,0);
            var display=recipe.getResultItem(RegistryAccess.EMPTY).copy();
            display.removeTagKey("etched_plus:vinyl");
            grid.createAndSetOutputs(b,List.of(display));
            b.setShapeless();
        }
    }

    @Override public void onRuntimeAvailable(mezz.jei.api.runtime.IJeiRuntime runtime) {
        var manager=runtime.getRecipeManager();
        var hide=manager.createRecipeLookup(mezz.jei.api.constants.RecipeTypes.SMELTING).includeHidden().get()
                .filter(recipe->HEAT_DYED.equals(recipe.getId())).toList();
        if (!hide.isEmpty()) manager.hideRecipes(mezz.jei.api.constants.RecipeTypes.SMELTING,hide);
    }

    @Override public void registerCategories(IRecipeCategoryRegistration r) {
        var gui=r.getJeiHelpers().getGuiHelper();
        r.addRecipeCategories(new Workstation(gui,PRESS,new ItemStack(PressAssets.MACHINE.get())),
                new Workstation(gui,ETCH,new ItemStack(EtchedBlocks.ETCHING_TABLE.get())));
    }
    @Override public void registerRecipeCatalysts(IRecipeCatalystRegistration r) {
        r.addRecipeCatalyst(new ItemStack(PressAssets.MACHINE.get()),PRESS);
        r.addRecipeCatalyst(new ItemStack(EtchedBlocks.ETCHING_TABLE.get()),ETCH);
    }
    private static final ResourceLocation HEAT_DYED=new ResourceLocation("etched_plus","heat_dyed_vinyl_pellets");
    @Override public void registerRecipes(IRecipeRegistration r) {
        // The JSON result is a bare puck (assemble decides the colour); show a white example instead.
        r.addRecipes(mezz.jei.api.constants.RecipeTypes.SMELTING,List.of(new net.minecraft.world.item.crafting.SmeltingRecipe(
                new ResourceLocation("etched_plus","jei/heat_dyed_vinyl_pellets"),"",
                net.minecraft.world.item.crafting.CookingBookCategory.MISC,
                net.minecraft.world.item.crafting.Ingredient.of(PressAssets.DYED.get()),
                DyeRecipe.heatExample(),0.2f,200)));
        r.addRecipes(PRESS,List.of(Step.PUMP,Step.PATTERNS,Step.TRIM));
        r.addRecipes(ETCH,List.of(Step.ETCH));
        PressAssets.TEMPLATES.forEach((pattern,item)->r.addIngredientInfo(item.get(),
                text("template",Component.translatable(pattern.key()))));
        var items = com.chenjin.etchedplus.PressAssets.ITEMS.getEntries();
        for (var item : items) {
            String path = item.getId().getPath();
            if (List.of("record_press","hot_vinyl_puck","rough_vinyl_disc","dyed_vinyl_pellets").contains(path))
                r.addIngredientInfo(item.get(), net.minecraft.network.chat.Component.translatable("jei.etched_plus."+path));
        }
    }

    private static Component text(String key,Object... args) {
        return Component.translatable("jei.etched_plus."+key,args);
    }

    private static final class Workstation implements IRecipeCategory<Step> {
        private final RecipeType<Step> type;
        private final IDrawable icon,arrow,plus;
        Workstation(IGuiHelper gui,RecipeType<Step> type,ItemStack machine) {
            this.type=type;
            icon=gui.createDrawableItemStack(machine);
            arrow=gui.getRecipeArrow();
            plus=gui.getRecipePlusSign();
        }
        @Override public RecipeType<Step> getRecipeType() { return type; }
        @Override public Component getTitle() { return text(type==PRESS?"pressing":"etching"); }
        @Override public int getWidth() { return 150; }
        @Override public int getHeight() { return 78; }
        @Override public IDrawable getIcon() { return icon; }
        @Override public ResourceLocation getRegistryName(Step step) {
            return new ResourceLocation("etched_plus", "jei/"+step.name().toLowerCase(java.util.Locale.ROOT));
        }

        @Override public void setRecipe(IRecipeLayoutBuilder b,Step step,IFocusGroup focuses) {
            Item input=switch(step) {
                case PUMP,PATTERNS -> PressAssets.HOT.get();
                case TRIM -> PressAssets.ROUGH.get();
                case ETCH -> EtchedItems.BLANK_MUSIC_DISC.get();
            };
            Item output=switch(step) {
                case PUMP,PATTERNS -> PressAssets.ROUGH.get();
                case TRIM -> EtchedItems.BLANK_MUSIC_DISC.get();
                case ETCH -> EtchedItems.ETCHED_MUSIC_DISC.get();
            };
            b.addSlot(INPUT,step==Step.PUMP?49:17,5).setStandardSlotBackground().addItemStack(new ItemStack(input));
            if (step==Step.PATTERNS) {
                b.addSlot(INPUT,49,5).setStandardSlotBackground().addItemStacks(List.of(new ItemStack(PressAssets.HOT.get()),
                        new ItemStack(PressAssets.PELLETS.get()),new ItemStack(PressAssets.RESIN.get()),
                        new ItemStack(PressAssets.DYED.get()),new ItemStack(Items.RED_DYE)));
                b.addSlot(CATALYST,131,5).setStandardSlotBackground().addItemStacks(
                        PressAssets.TEMPLATES.values().stream().map(item->new ItemStack(item.get())).toList());
            }
            if (step==Step.TRIM)
                b.addSlot(CATALYST,49,5).setStandardSlotBackground().addItemStack(new ItemStack(Items.SHEARS))
                        .addTooltipCallback((slot,tip)->tip.add(text("durability")));
            if (step==Step.ETCH)
                b.addSlot(INPUT,49,5).setStandardSlotBackground().addItemStacks(List.of(
                        new ItemStack(EtchedItems.MUSIC_LABEL.get()),new ItemStack(EtchedItems.COMPLEX_MUSIC_LABEL.get())));
            b.addSlot(OUTPUT,109,5).setOutputSlotBackground().addItemStack(new ItemStack(output));
        }
        @Override public void draw(Step step,IRecipeSlotsView slots,GuiGraphics g,double x,double y) {
            if (step!=Step.PUMP) plus.draw(g,35,7);
            arrow.draw(g,74,5);
            Component note=switch(step) {
                case PUMP -> text("pump",Config.SERVER.isLoaded()?Config.PUMPS.get():4,
                        Config.SERVER.isLoaded()?Config.BLACK_COOL.get():90,
                        Config.SERVER.isLoaded()?Config.COOL.get():60);
                case PATTERNS -> text("patterns");
                case TRIM -> text("durability");
                case ETCH -> text("url");
            };
            var font=Minecraft.getInstance().font;
            int yPos=28;
            for (var line:font.split(note,getWidth()-4)) {
                g.drawString(font,line,(getWidth()-font.width(line))/2,yPos,0xff444444,false);
                yPos+=font.lineHeight+1;
            }
        }
    }
}
