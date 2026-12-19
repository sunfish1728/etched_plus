package com.chenjin.etchedplus;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.*;
import net.minecraft.world.item.trading.MerchantOffer;
import net.minecraft.world.level.storage.loot.LootContext;
import net.minecraft.world.level.storage.loot.predicates.LootItemCondition;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.common.loot.*;
import net.minecraftforge.event.village.VillagerTradesEvent;
import net.minecraftforge.eventbus.api.IEventBus;
import net.minecraftforge.registries.*;

final class TemplateLoot extends LootModifier {
    static final String BARD="etched:bard";
    private static final DeferredRegister<Codec<? extends IGlobalLootModifier>> TYPES=
            DeferredRegister.create(ForgeRegistries.Keys.GLOBAL_LOOT_MODIFIER_SERIALIZERS,"etched_plus");
    private static final RegistryObject<Codec<TemplateLoot>> CODEC=TYPES.register("template",
            ()->RecordCodecBuilder.create(instance->codecStart(instance).apply(instance,TemplateLoot::new)));

    static void register(IEventBus bus) {
        TYPES.register(bus);
        MinecraftForge.EVENT_BUS.addListener(TemplateLoot::trades);
    }
    private static void trades(VillagerTradesEvent event) {
        if (!new ResourceLocation(BARD).equals(ForgeRegistries.VILLAGER_PROFESSIONS.getKey(event.getType()))) return;
        PressAssets.TEMPLATES.forEach((pattern,item)->event.getTrades().get(pattern.level).add((seller,random)->
                new MerchantOffer(new ItemStack(Items.EMERALD,pattern.level*3),new ItemStack(item.get()),4,10,.05f)));
    }
    private TemplateLoot(LootItemCondition[] conditions) { super(conditions); }
    @Override public Codec<? extends IGlobalLootModifier> codec() { return CODEC.get(); }
    @Override protected ObjectArrayList<ItemStack> doApply(ObjectArrayList<ItemStack> loot,LootContext context) {
        var choices=PressAssets.TEMPLATES.values().stream().toList();
        loot.add(new ItemStack(choices.get(context.getRandom().nextInt(choices.size())).get()));
        return loot;
    }
}
