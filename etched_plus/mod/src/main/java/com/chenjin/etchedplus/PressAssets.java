package com.chenjin.etchedplus;

import gg.moonflower.etched.core.registry.*;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.world.item.*;
import net.minecraft.world.item.crafting.*;
import net.minecraft.world.level.ItemLike;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.eventbus.api.IEventBus;
import net.minecraftforge.registries.*;

public final class PressAssets {
    public static final DeferredRegister<Item> ITEMS = DeferredRegister.create(ForgeRegistries.ITEMS,"etched_plus");
    private static final DeferredRegister<Block> BLOCKS = DeferredRegister.create(ForgeRegistries.BLOCKS,"etched_plus");
    private static final DeferredRegister<BlockEntityType<?>> TYPES = DeferredRegister.create(ForgeRegistries.BLOCK_ENTITY_TYPES,"etched_plus");
    private static final DeferredRegister<SoundEvent> SOUNDS = DeferredRegister.create(ForgeRegistries.SOUND_EVENTS,"etched_plus");
    private static final DeferredRegister<RecipeSerializer<?>> RECIPES = DeferredRegister.create(ForgeRegistries.RECIPE_SERIALIZERS,"etched_plus");

    static final RegistryObject<Block> PRESS = BLOCKS.register("record_press",RecordPress::new);
    public static final RegistryObject<BlockEntityType<PressEntity>> TYPE = TYPES.register("record_press",
            () -> BlockEntityType.Builder.of(PressEntity::new,PRESS.get()).build(null));
    public static final RegistryObject<Item> MACHINE = ITEMS.register("record_press",()->new BlockItem(PRESS.get(),new Item.Properties()));
    public static final RegistryObject<Item> PELLETS = item("vinyl_pellets"), COLD = item("cold_vinyl_puck"), ROUGH = item("rough_vinyl_disc");
    public static final RegistryObject<Item> HOT = ITEMS.register("hot_vinyl_puck",HotPuck::new);
    public static final RegistryObject<Item> RESIN=item("resin_pellets"), DYED=item("dyed_vinyl_pellets");
    static final RegistryObject<RecipeSerializer<DyeRecipe>> DYE=RECIPES.register("dye_vinyl",DyeRecipe.Serializer::new);
    static final RegistryObject<SoundEvent> STEP = sound("step"), SLAM = sound("slam"), HISS = sound("hiss"), TRIM = sound("trim");
    static final RegistryObject<RecipeSerializer<TrimRecipe>> CUT = RECIPES.register("trim",
            TrimRecipe.Serializer::new);
    public static final java.util.Map<VinylPattern,RegistryObject<Item>> TEMPLATES=new java.util.EnumMap<>(VinylPattern.class);
    static VinylPattern pattern(ItemStack stack) {
        for (var entry:TEMPLATES.entrySet()) if (stack.is(entry.getValue().get())) return entry.getKey();
        return null;
    }
    static {
        for (var pattern:VinylPattern.values()) if (pattern.level>0) TEMPLATES.put(pattern,item(pattern.template()));
    }
    // The cooking recipes report their own serializer so synced copies keep the dynamic NBT behaviour.
    static final RegistryObject<VinylCooking<SmeltingRecipe>> HEAT_SERIALIZER=RECIPES.register("smelting",
            ()->new VinylCooking<SmeltingRecipe>(RecipeSerializer.SMELTING_RECIPE,VinylCooking.Heat::new));
    static final RegistryObject<VinylCooking<BlastingRecipe>> RECYCLE_SERIALIZER=RECIPES.register("blasting",
            ()->new VinylCooking<BlastingRecipe>(RecipeSerializer.BLASTING_RECIPE,VinylCooking.Recycle::new));
    private static final DeferredRegister<CreativeModeTab> TABS=DeferredRegister.create(Registries.CREATIVE_MODE_TAB,"etched_plus");
    static final RegistryObject<CreativeModeTab> TAB=TABS.register("main",()->CreativeModeTab.builder()
            .title(Component.translatable("itemGroup.etched_plus"))
            .withTabsBefore(CreativeModeTabs.SPAWN_EGGS)
            .icon(()->blank(VinylData.SAMPLE.with(java.util.List.of(new VinylData.Layer(VinylPattern.MARBLE,0xfff5ec,false))).stack(ROUGH.get(),1)))
            .displayItems((parameters,output)->contents().forEach(output::accept)).build());

    /** Everything from Etched and this mod, in the order it is used. */
    static java.util.List<ItemStack> contents() {
        var all=new java.util.ArrayList<ItemStack>();
        for (var item:java.util.List.<ItemLike>of(EtchedBlocks.ETCHING_TABLE.get(),MACHINE.get(),EtchedBlocks.ALBUM_JUKEBOX.get(),
                EtchedBlocks.RADIO.get(),EtchedItems.BOOMBOX.get(),EtchedItems.JUKEBOX_MINECART.get(),
                EtchedItems.BLANK_MUSIC_DISC.get(),EtchedItems.MUSIC_LABEL.get(),EtchedItems.ALBUM_COVER.get()))
            all.add(new ItemStack(item));
        all.add(VinylData.CLEAR.stack(RESIN.get(),1));
        all.add(VinylData.SAMPLE.stack(DYED.get(),1));
        for (var item:java.util.List.of(PELLETS,HOT,COLD,ROUGH)) all.add(VinylData.make(item.get(),ItemStack.EMPTY));
        TEMPLATES.values().forEach(item->all.add(new ItemStack(item.get())));
        return all;
    }
    static ItemStack blank(ItemStack source) {
        return VinylData.blank(EtchedItems.BLANK_MUSIC_DISC.get(),source);
    }
    private static RegistryObject<Item> item(String name) { return ITEMS.register(name,()->new Item(new Item.Properties())); }
    private static RegistryObject<SoundEvent> sound(String name) {
        String path = "press."+name;
        return SOUNDS.register(path,()->SoundEvent.createVariableRangeEvent(new ResourceLocation("etched_plus",path)));
    }
    static void register(IEventBus bus) {
        TemplateLoot.register(bus);
        BLOCKS.register(bus);
        ITEMS.register(bus);
        TYPES.register(bus);
        SOUNDS.register(bus);
        RECIPES.register(bus);
        TABS.register(bus);
        var events = MinecraftForge.EVENT_BUS;
        events.addListener(HotPuck::slots);
        events.addListener(HotPuck::smelt);
        events.addListener(HotPuck::crafted);
    }
}
