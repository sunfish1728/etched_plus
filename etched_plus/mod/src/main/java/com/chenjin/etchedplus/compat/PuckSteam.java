package com.chenjin.etchedplus.compat;

import com.chenjin.etchedplus.*;
import net.minecraft.client.Minecraft;
import net.minecraft.core.particles.SimpleParticleType;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.entity.BlockEntityTicker;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.registries.ForgeRegistries;
import java.util.Map;
import java.util.WeakHashMap;

public final class PuckSteam {
    // Client only. Per press block entity (weak keys): whether this cycle's ring has played, and the age seen last tick.
    private static final Map<PressEntity,Cycle> rings=new WeakHashMap<>();
    private static final class Cycle {
        long lastAge=-1;
        boolean played;
    }
    private static boolean enabled() {
        return Config.CLIENT.isLoaded() && Config.bool(Config.FANCY_PARTICLES);
    }
    public static BlockEntityTicker<PressEntity> register() {
        var type=ForgeRegistries.PARTICLE_TYPES.getValue(new ResourceLocation("subtle_effects","steam"));
        if (!(type instanceof SimpleParticleType steam)) return null;
        MinecraftForge.EVENT_BUS.addListener((TickEvent.ClientTickEvent event)->{
            if (event.phase!=TickEvent.Phase.END || !enabled()) return;
            var mc=Minecraft.getInstance();
            var level=mc.level;
            if (level==null || mc.player==null || mc.isPaused() || level.getGameTime()%10!=0) return;
            for (var entity:level.entitiesForRendering()) {
                if (entity.distanceToSqr(mc.player)>1024) continue;
                long now=level.getGameTime();
                if (entity instanceof ItemEntity drop && hot(drop.getItem(),now))
                    level.addParticle(steam,drop.getX(),drop.getY()+.3,drop.getZ(),0,.025,0);
                if (entity instanceof LivingEntity mob && (hot(mob.getMainHandItem(),now) || hot(mob.getOffhandItem(),now))) {
                    var p=mob.getEyePosition().add(mob.getLookAngle().scale(.55)).add(0,-.4,0);
                    level.addParticle(steam,p.x,p.y,p.z,0,.025,0);
                }
            }
        });
        return (level,pos,state,press)->{
            // The ring plays once per pressing cycle while the age is in 4..8, so a late sync or a skipped tick still shows it.
            // It re-arms when the age drops below 4 or goes backwards (a new cycle).
            long age=press.pressingAge();
            var cycle=rings.computeIfAbsent(press,k->new Cycle());
            if (age<4 || age<cycle.lastAge) cycle.played=false;
            cycle.lastAge=age;
            if (cycle.played || age<4 || age>8 || !enabled()) return;
            cycle.played=true;
            for (int i=0;i<8;i++) {
                double angle=i*Math.PI/4;
                level.addParticle(steam,pos.getX()+.5+.36*Math.cos(angle),pos.getY()+.5,
                        pos.getZ()+.5+.36*Math.sin(angle),.04*Math.cos(angle),.05,.04*Math.sin(angle));
            }
        };
    }
    private static boolean hot(ItemStack stack,long now) {
        return stack.is(PressAssets.HOT.get()) && HotPuck.light(stack,now)>0;
    }
}
