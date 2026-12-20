package com.chenjin.etchedplus.compat.cinematic;

import dev.dyslexic.cinematic.api.client.AddonScenes;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.List;
import static com.chenjin.etchedplus.compat.cinematic.StationIds.*;

// Client only (Dist.CLIENT setup), after CinematicStations.register() ran in common setup,
// and only when the client config [compat] cinematicInteractions is true.
public final class CinematicScenes {
    private CinematicScenes() {}

    // Runs inside VinylModels' LinkageError catch. An incompatible Cinematic API stops here, at startup,
    // and no scene is registered. The factories cannot return null instead: AddonScenes.create requires a
    // non-null scene and Reach.planHere dereferences it.
    public static void register() {
        verify();
        if (CinematicStations.registered(ETCHING))
            try { AddonScenes.register(ETCHING,(pos,state,player,side)->new EtchingStation(pos,side)); }
            catch (IllegalArgumentException | LinkageError incompatible) {
                com.mojang.logging.LogUtils.getLogger().warn("Cinematic scene {} not registered: {}",ETCHING,incompatible.getMessage());
            }
        if (CinematicStations.registered(ALBUM))
            try { AddonScenes.register(ALBUM,(pos,state,player,side)->new AlbumJukeboxStation(pos,side)); }
            catch (IllegalArgumentException | LinkageError incompatible) {
                com.mojang.logging.LogUtils.getLogger().warn("Cinematic scene {} not registered: {}",ALBUM,incompatible.getMessage());
            }
    }

    // Loads and links every scene class now, so a missing or broken class fails here rather than when a
    // player opens a scene, and checks that the concrete scenes implement all abstract base methods.
    public static void verify() {
        load(TopStation.class);
        for (Class<?> scene:List.of(EtchingStation.class,AlbumJukeboxStation.class)) {
            load(scene);
            requireImplemented(scene);
        }
    }

    private static void load(Class<?> type) {
        try {
            Class.forName(type.getName(),true,type.getClassLoader());
        } catch (ClassNotFoundException missing) {
            throw new NoClassDefFoundError(type.getName());
        }
    }

    // Linking alone does not catch a renamed or removed abstract method. Without this check the concrete
    // class would only fail with AbstractMethodError the first time Cinematic calls the method.
    public static void requireImplemented(Class<?> type) {
        for (Class<?> base=type.getSuperclass(); base!=null && base!=Object.class; base=base.getSuperclass())
            for (Method method:base.getDeclaredMethods())
                if (Modifier.isAbstract(method.getModifiers()) && implementation(type,method)==null)
                    throw new AbstractMethodError(type.getName()+"."+method.getName()+" has no implementation");
    }

    // The most derived declaration with the same signature, or null if only an abstract one exists.
    private static Method implementation(Class<?> type,Method abstractMethod) {
        for (Class<?> c=type; c!=null && c!=Object.class; c=c.getSuperclass()) {
            try {
                var method=c.getDeclaredMethod(abstractMethod.getName(),abstractMethod.getParameterTypes());
                return Modifier.isAbstract(method.getModifiers()) ? null : method;
            } catch (NoSuchMethodException notHere) {
                // Not declared in this class; look at the superclass.
            }
        }
        return null;
    }
}
