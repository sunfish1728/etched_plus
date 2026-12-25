package com.chenjin.etchedplus;

import gg.moonflower.etched.api.sound.download.SoundSourceManager;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.RegisterCommandsEvent;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.event.server.ServerStartingEvent;
import net.minecraftforge.event.server.ServerStoppingEvent;
import net.minecraftforge.fml.ModLoadingContext;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.config.ModConfig;
import net.minecraftforge.fml.event.lifecycle.FMLCommonSetupEvent;
import net.minecraftforge.fml.javafmlmod.FMLJavaModLoadingContext;

@Mod("etched_plus")
public final class EtchedPlus {
    static volatile AudioStore store;

    public EtchedPlus() {
        var bus = FMLJavaModLoadingContext.get().getModEventBus();
        EtchAssets.register(bus);
        PressAssets.register(bus);
        var mods = ModLoadingContext.get();
        mods.registerConfig(ModConfig.Type.COMMON, Config.COMMON);
        mods.registerConfig(ModConfig.Type.SERVER, Config.SERVER);
        mods.registerConfig(ModConfig.Type.CLIENT, Config.CLIENT);
        bus.addListener(this::setup);
        var events = MinecraftForge.EVENT_BUS;
        events.addListener((net.minecraftforge.event.server.ServerAboutToStartEvent e) -> Config.migrate());
        events.addListener((ServerStartingEvent e) -> {
            var root = e.getServer().getWorldPath(LevelResource.ROOT).resolve("etched_plus");
            // M14: a previous world that never reached its stop event must not keep writing next to the new one.
            var stale = store;
            if (stale != null) { stale.closing(); OnlineSource.stop(); UploadNetwork.stop(); Network.stop(); }
            store = new AudioStore(root.resolve("audio"));
            OnlineSource.start(store,root.resolve("tmp"));
            UploadNetwork.start(store, root.resolve("tmp"));
        });
        events.addListener((net.minecraftforge.event.entity.player.PlayerContainerEvent.Open e) -> {
            if (e.getEntity() instanceof ServerPlayer player && e.getContainer() instanceof gg.moonflower.etched.common.menu.RadioMenu menu)
                RadioNet.open(player,menu);
        });
        events.addListener((net.minecraftforge.event.entity.player.PlayerContainerEvent.Close e) -> {
            if (e.getContainer() instanceof gg.moonflower.etched.common.menu.EtchingMenu)
                OnlineSource.cancel(e.getEntity());
        });
        events.addListener((PlayerEvent.PlayerLoggedInEvent e) -> {
            if (e.getEntity() instanceof ServerPlayer player) {
                UploadNetwork.login(player);
                CompatNet.login(player);
                RadioNet.login(player);
                LibraryNet.login(player.connection.connection);
            }
        });
        events.addListener((net.minecraftforge.event.TickEvent.ServerTickEvent e) -> {
            if (e.phase == net.minecraftforge.event.TickEvent.Phase.END) {
                RadioNet.tick();
                LibraryNet.tick(e.getServer());
                UploadNetwork.tick(e.getServer());
            }
        });
        events.addListener((ServerStoppingEvent e) -> {
            OnlineSource.stop();
            var previous = store;
            if (previous!=null) previous.closing();
            store = null;
            LibraryNet.stop();
            Network.stop();
            UploadNetwork.stop();
            if (previous!=null) previous.stop();
        });
        events.addListener((RegisterCommandsEvent e) -> DiscCommands.register(e.getDispatcher()));
        events.addListener((PlayerEvent.PlayerLoggedOutEvent e) -> {
            if (e.getEntity() instanceof ServerPlayer player) {
                OnlineSource.cancel(player);
                CompatNet.logout(player);
                LibraryNet.logout(player.connection.connection);
                Network.logout(player.connection.connection);
                UploadNetwork.logout(player.connection.connection);
            }
        });
    }

    private void setup(FMLCommonSetupEvent event) {
        event.enqueueWork(() -> {
            Network.register();
            CompatNet.register();
            ToolNet.register();
            SourceNet.register();
            LibraryNet.register();
            UsageNet.register();
            RadioNet.register();
            // Load every mixin target now and log one line for anything that did not apply.
            EtchCompat.report();
            SoundSourceManager.registerSource(new PlusSource());
            SoundSourceManager.registerSource(OnlineSource.INSTANCE);
            // Cinematic Interactions support is switched off (StationIds.ENABLED); the code stays for later.
            if (com.chenjin.etchedplus.compat.cinematic.StationIds.ENABLED && net.minecraftforge.fml.ModList.get().isLoaded("cinematic")) {
                try { com.chenjin.etchedplus.compat.cinematic.CinematicStations.register(); }
                catch (LinkageError | RuntimeException old) { com.mojang.logging.LogUtils.getLogger().warn("Cinematic Interactions API not usable",old); }
            }
        });
    }
}
