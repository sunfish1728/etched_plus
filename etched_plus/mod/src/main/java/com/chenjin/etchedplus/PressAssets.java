package com.chenjin.etchedplus;

import net.minecraft.resources.ResourceLocation;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.world.item.*;
import net.minecraft.world.item.crafting.*;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.BuildCreativeModeTabContentsEvent;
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
    static ItemStack blank(ItemStack source) {
        return VinylData.blank(gg.moonflower.etched.core.registry.EtchedItems.BLANK_MUSIC_DISC.get(),source);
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
        bus.addListener((BuildCreativeModeTabContentsEvent event)->{
            if (event.getTabKey()==CreativeModeTabs.FUNCTIONAL_BLOCKS) event.accept(MACHINE.get());
            if (event.getTabKey()==CreativeModeTabs.INGREDIENTS) {
                TEMPLATES.values().forEach(item->event.accept(item.get()));
                event.accept(VinylData.CLEAR.stack(RESIN.get(),1));
                event.accept(VinylData.SAMPLE.stack(DYED.get(),1));
                for (var item : java.util.List.of(PELLETS,HOT,COLD,ROUGH))
                    event.accept(VinylData.make(item.get(),ItemStack.EMPTY));
            }
        });
        var events = MinecraftForge.EVENT_BUS;
        events.addListener(HotPuck::slots);
        events.addListener(HotPuck::smelt);
        events.addListener(HotPuck::crafted);
    }
}
