package com.chenjin.etchedplus;

import net.minecraft.core.particles.*;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.sounds.SoundEvent;
import net.minecraftforge.eventbus.api.IEventBus;
import net.minecraftforge.registries.*;

public final class EtchAssets {
    private static final DeferredRegister<SoundEvent> SOUNDS = DeferredRegister.create(ForgeRegistries.SOUND_EVENTS,"etched_plus");
    private static final DeferredRegister<ParticleType<?>> EFFECTS = DeferredRegister.create(ForgeRegistries.PARTICLE_TYPES,"etched_plus");
    public static final RegistryObject<SimpleParticleType> SPARK = EFFECTS.register("etch_spark",()->new SimpleParticleType(false));
    public static final RegistryObject<SoundEvent> READY = sound("ready"), FAIL = sound("fail"), POP = sound("pop");
    private static RegistryObject<SoundEvent> sound(String key) {
        String name = "etching."+key;
        return SOUNDS.register(name,()->SoundEvent.createVariableRangeEvent(new ResourceLocation("etched_plus",name)));
    }
    static void register(IEventBus bus) {
        sound("start");
        sound("scratch");
        sound("label");
        SOUNDS.register(bus);
        EFFECTS.register(bus);
    }
}
