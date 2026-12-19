package check;

import java.io.*;
import java.net.URL;
import java.util.*;
import org.objectweb.asm.*;
import org.objectweb.asm.tree.*;
import org.spongepowered.asm.launch.MixinBootstrap;
import org.spongepowered.asm.launch.platform.container.*;
import org.spongepowered.asm.mixin.*;
import org.spongepowered.asm.mixin.transformer.*;
import org.spongepowered.asm.service.*;

/** Isolated bytecode test. No Minecraft launch or Etched class initialization. */
public final class TransformCheck extends MixinServiceAbstract implements IClassProvider,
        IClassBytecodeProvider, IGlobalPropertyService {
    private static final Map<IPropertyKey,Object> properties=new HashMap<>();
    private record Key(String name) implements IPropertyKey {}
    public IPropertyKey resolveKey(String name) { return new Key(name); }
    public void setProperty(IPropertyKey k,Object v) { properties.put(k,v); }
    @SuppressWarnings("unchecked")
    public <T> T getProperty(IPropertyKey k,T fallback) { return (T)properties.getOrDefault(k,fallback); }
    public <T> T getProperty(IPropertyKey k) { return getProperty(k,null); }
    public String getPropertyString(IPropertyKey k,String fallback) { return getProperty(k,fallback); }
    public String getName() { return "EtchedPlusTest"; }
    public boolean isValid() { return true; }
    public IClassProvider getClassProvider() { return this; }
    public IClassBytecodeProvider getBytecodeProvider() { return this; }
    public ITransformerProvider getTransformerProvider() { return null; }
    public IClassTracker getClassTracker() { return null; }
    public IMixinAuditTrail getAuditTrail() { return null; }
    public Collection<String> getPlatformAgents() { return List.of(); }
    public IContainerHandle getPrimaryContainer() { return new ContainerHandleVirtual("test"); }
    public InputStream getResourceAsStream(String path) { return getClass().getClassLoader().getResourceAsStream(path); }
    public URL[] getClassPath() { return new URL[0]; }
    public Class<?> findClass(String name) throws ClassNotFoundException { return findClass(name,false); }
    public Class<?> findClass(String name,boolean init) throws ClassNotFoundException {
        return Class.forName(name,init,getClass().getClassLoader());
    }
    public Class<?> findAgentClass(String name,boolean init) throws ClassNotFoundException { return findClass(name,init); }
    public ClassNode getClassNode(String name,boolean run) throws IOException,ClassNotFoundException {
        return getClassNode(name);
    }
    public ClassNode getClassNode(String name) throws IOException,ClassNotFoundException {
        ClassNode node=new ClassNode();
        try (var in=getResourceAsStream(name.replace('.','/')+".class")) {
            if (in==null) throw new ClassNotFoundException(name);
            new ClassReader(in).accept(node,ClassReader.EXPAND_FRAMES);
        }
        return node;
    }
    public MixinEnvironment.Phase getInitialPhase() { return MixinEnvironment.Phase.DEFAULT; }

    // Check the production enabled branch returns EMPTY before any mutation,
    // and the disabled branch delegates to the inherited vanilla implementation.
    private static void refusal(ClassNode type,String name) {
        var method=type.methods.stream().filter(m->m.name.equals(name)).findFirst().orElseThrow();
        var code=Arrays.stream(method.instructions.toArray()).filter(i->i.getOpcode()>=0).toList();
        assert code.get(0) instanceof FieldInsnNode f && f.name.equals("ETCH");
        int branch=0;
        while (!(code.get(branch) instanceof JumpInsnNode)) branch++;
        assert code.get(branch).getOpcode()==Opcodes.IFEQ;
        var empty=code.get(branch+1);
        if (name.equals("m_150641_")) assert empty instanceof MethodInsnNode m && m.name.equals("empty");
        else if (name.equals("m_19195_")) assert empty instanceof MethodInsnNode m && m.name.equals("of");
        else assert empty instanceof FieldInsnNode f && f.name.equals("f_41583_") : name;
        var exit=code.get(branch+2);
        if (exit instanceof JumpInsnNode jump && exit.getOpcode()==Opcodes.GOTO) {
            exit=jump.label;
            while (exit.getOpcode()<0) exit=exit.getNext();
        }
        assert exit.getOpcode()==Opcodes.ARETURN : name;
        assert code.stream().anyMatch(i->i instanceof MethodInsnNode m && m.getOpcode()==Opcodes.INVOKESPECIAL
                && m.name.equals(name) && m.owner.equals(type.superName)) : name;
    }

    // Method calls in order, by name. Mixin's own callback setup appears here too.
    private static List<String> calls(MethodNode method) {
        var names=new ArrayList<String>();
        for (var insn:method.instructions) if (insn instanceof MethodInsnNode call) names.add(call.name);
        return names;
    }

    // The hook must come before the first vanilla call it wraps.
    private static void before(MethodNode method,String hook,String original) {
        var names=calls(method);
        int hookAt=-1;
        for (int i=0;i<names.size() && hookAt<0;i++) if (names.get(i).contains(hook)) hookAt=i;
        int originalAt=names.indexOf(original);
        assert hookAt>=0 && originalAt>hookAt : hook+" before "+original;
    }

    public static void main(String[] args) throws Exception {
        MixinBootstrap.init();
        var env=MixinEnvironment.getDefaultEnvironment().setSide(MixinEnvironment.Side.CLIENT);
        Mixins.addConfiguration("etched_plus.mixins.json");
        var service=(TransformCheck)MixinService.getService();
        var transformer=service.getInternal(IMixinTransformerFactory.class).createTransformer();
        String name="gg.moonflower.etched.api.sound.AbstractOnlineSoundInstance";
        var node=service.getClassNode(name);
        assert transformer.transformClass(env,name,node);
        int injected=0;
        for (var method:node.methods) if (method.name.equals("lambda$getStream$3"))
            for (var insn:method.instructions)
                if (insn instanceof MethodInsnNode m && m.name.contains("etchedPlus$decode")) injected++;
        assert injected==1 : "Missing production injection";
        name="gg.moonflower.etched.client.screen.EtchingScreen";
        node=service.getClassNode(name);
        assert transformer.transformClass(env,name,node);
        for (String hook:List.of("editable","boxFocus","screenFocus","keepInput","keepTypedUrl","drawX","drawY","clickX","clickY","arrow","cross")) {
            long count=node.methods.stream().flatMap(m->Arrays.stream(m.instructions.toArray()))
                    .filter(i->i instanceof MethodInsnNode m && m.name.contains("etchedPlus$"+hook)).count();
            assert count==1 : hook;
        }
        name="gg.moonflower.etched.common.menu.EtchingMenu";
        node=service.getClassNode(name);
        assert transformer.transformClass(env,name,node);
        var start=node.methods.stream().filter(m->m.name.endsWith("etchedPlus$start")).findFirst().orElseThrow();
        var async=Arrays.stream(start.instructions.toArray())
                .filter(i->i instanceof MethodInsnNode m && m.name.equals("supplyAsync")).findFirst().orElseThrow();
        assert async.getPrevious() instanceof VarInsnNode executor && executor.var==2;
        assert async.getPrevious().getPrevious() instanceof VarInsnNode task && task.var==1;
        assert async.getNext().getOpcode()==Opcodes.ARETURN;
        assert async.getPrevious().getPrevious().getPrevious().getOpcode()==Opcodes.IFNE
                : "Only the disabled path should return the original future";
        assert Arrays.stream(start.instructions.toArray()).filter(i->i instanceof FieldInsnNode)
                .findFirst().orElseThrow() instanceof FieldInsnNode flag && flag.name.equals("ETCH");
        for (var i=start.instructions.getFirst();i!=async;i=i.getNext())
            assert !(i instanceof MethodInsnNode m && m.name.equals("begin"));
        for (String hook:List.of("tracks","status")) {
            var redirect=node.methods.stream().filter(m->m.name.endsWith("etchedPlus$"+hook)).findFirst().orElseThrow();
            assert Arrays.stream(redirect.instructions.toArray()).anyMatch(i->i instanceof MethodInsnNode m
                    && m.name.equals(hook.equals("tracks")?"get":"checkStatus"));
        }
        var waiting=service.getClassNode("com.chenjin.etchedplus.EtchSession").methods.stream()
                .filter(m->m.name.equals("waitingForMaterials")).findFirst().orElseThrow();
        assert Arrays.stream(waiting.instructions.toArray()).anyMatch(i->i instanceof FieldInsnNode f
                && f.name.equals("IDLE") && i.getNext().getOpcode()==Opcodes.ICONST_0);
        int redirects=0;
        for (var method:node.methods) if (method.name.equals("lambda$setupResultSlot$6"))
            for (var insn:method.instructions)
                if (insn instanceof MethodInsnNode m && m.name.contains("etchedPlus$tracks")) redirects++;
        assert redirects==1 : "Missing EtchingMenu redirect";
        assert node.methods.stream().filter(m->m.name.equals("setUrl"))
                .flatMap(m->Arrays.stream(m.instructions.toArray()))
                .anyMatch(i->i instanceof MethodInsnNode m && m.name.contains("etchedPlus$change"));
        for (String hook:List.of("vinyl","lock","quick","reset","start","idle","ready","url","status")) {
            long count=node.methods.stream().flatMap(m->Arrays.stream(m.instructions.toArray()))
                    .filter(i->i instanceof MethodInsnNode m && m.name.contains("etchedPlus$"+hook)).count();
            assert count>0 : hook;
        }
        int adds=0;
        for (var method:node.methods) if (method.name.equals("<init>"))
            for (var insn:method.instructions) if (insn instanceof MethodInsnNode call) {
                if (call.name.contains("etchedPlus$lock")) assert adds==2 : "expected result slot";
                if (call.name.equals("m_38897_")) adds++;
            }
        for (var method:node.methods) if (Set.of("lambda$setupResultSlot$2","lambda$setupResultSlot$6").contains(method.name))
            for (var insn:method.instructions) assert !(insn instanceof FieldInsnNode f && f.name.equals("url"))
                    : "Unpinned URL in "+method.name;
        assert node.methods.stream().anyMatch(m->m.name.equals("m_150399_")) : "clicked";
        var slot=service.getClassNode("com.chenjin.etchedplus.EtchSession$1");
        assert slot.methods.stream().filter(m->m.name.equals("m_6659_"))
                .flatMap(m->Arrays.stream(m.instructions.toArray()))
                .anyMatch(i->i instanceof MethodInsnNode m && m.name.equals("hidden"));
        assert slot.methods.stream().anyMatch(m->m.name.equals("m_8010_")) : "mayPickup";
        for (var method:List.of("m_6201_","m_150641_","m_150647_")) refusal(slot,method);
        name="gg.moonflower.etched.common.menu.EtchingMenu$2";
        node=service.getClassNode(name);
        assert transformer.transformClass(env,name,node);
        for (var method:List.of("m_7407_","m_8016_","m_19170_","m_19195_")) refusal(node,method);
        name="net.minecraft.world.level.block.entity.HopperBlockEntity";
        node=service.getClassNode(name);
        // ForgeGradle supplies Mojmap Minecraft classes, production uses SRG.
        var collect=node.methods.stream().filter(m->m.name.equals("addItem") &&
                m.desc.equals("(Lnet/minecraft/world/Container;Lnet/minecraft/world/entity/item/ItemEntity;)Z"))
                .findFirst().orElseThrow();
        collect.name="m_59331_";
        assert transformer.transformClass(env,name,node);
        assert Arrays.stream(collect.instructions.toArray()).anyMatch(i->i instanceof MethodInsnNode m
                && m.name.contains("etchedPlus$pickup"));
        name="net.minecraft.world.level.block.entity.AbstractFurnaceBlockEntity";
        node=service.getClassNode(name);
        var remove=node.methods.stream().filter(m->m.name.equals("removeItem")).findFirst().orElseThrow();
        var take=node.methods.stream().filter(m->m.name.equals("removeItemNoUpdate")).findFirst().orElseThrow();
        remove.name="m_7407_";
        take.name="m_8016_";
        assert transformer.transformClass(env,name,node);
        for (var method:List.of(remove,take)) {
            String hook=method==remove?"etchedPlus$remove":"etchedPlus$removeNoUpdate";
            assert Arrays.stream(method.instructions.toArray()).anyMatch(i->i instanceof MethodInsnNode m
                    && m.name.endsWith(hook)) : method.name;
        }
        name="net.minecraft.world.item.crafting.ShapelessRecipe";
        node=service.getClassNode(name);
        var display=node.methods.stream().filter(m->m.name.equals("getResultItem")).findFirst().orElseThrow();
        display.name="m_8043_";
        assert !transformer.transformClass(env,name,node) : "ShapelessRecipe must stay untouched";
        name="net.minecraft.world.item.crafting.RecipeManager";
        node=service.getClassNode(name);
        var apply=node.methods.stream().filter(m->m.name.equals("apply") && m.desc.startsWith("(Ljava/util/Map;"))
                .findFirst().orElseThrow();
        apply.name="m_5787_";
        assert transformer.transformClass(env,name,node);
        assert Arrays.stream(apply.instructions.toArray()).anyMatch(i->i instanceof MethodInsnNode m
                && m.name.contains("etchedPlus$recipes"));
        for (var hook:List.of(
                List.of("net.minecraft.client.renderer.texture.SpriteLoader","stitch","m_261295_","etchedPlus$shade"),
                List.of("net.minecraft.client.color.item.ItemColors","getColor","m_92676_","etchedPlus$tint"))) {
            name=hook.get(0);
            node=service.getClassNode(name);
            var method=node.methods.stream().filter(m->m.name.equals(hook.get(1))).findFirst().orElseThrow();
            method.name=hook.get(2);
            assert transformer.transformClass(env,name,node);
            assert Arrays.stream(method.instructions.toArray()).anyMatch(i->i instanceof MethodInsnNode m
                    && m.name.contains(hook.get(3))) : name;
        }
        // Record volume: vanilla classes are renamed to the production SRG names first (joined.tsrg:
        // play c(SoundInstance)V = m_120312_, calculateVolume h(SoundInstance)F = m_120327_,
        // calculateVolume a(float,SoundSource)F = m_235257_).
        name="net.minecraft.client.sounds.SoundEngine";
        node=service.getClassNode(name);
        var play=node.methods.stream().filter(m->m.name.equals("play")
                && m.desc.equals("(Lnet/minecraft/client/resources/sounds/SoundInstance;)V")).findFirst().orElseThrow();
        var volume=node.methods.stream().filter(m->m.name.equals("calculateVolume")
                && m.desc.equals("(Lnet/minecraft/client/resources/sounds/SoundInstance;)F")).findFirst().orElseThrow();
        var calc=node.methods.stream().filter(m->m.name.equals("calculateVolume")
                && m.desc.equals("(FLnet/minecraft/sounds/SoundSource;)F")).findFirst().orElseThrow();
        play.name="m_120312_";
        volume.name="m_120327_";
        calc.name="m_235257_";
        assert transformer.transformClass(env,name,node);
        // Each entry point pushes its instance before the vanilla code runs and pops it on return.
        before(play,"etchedPlus$playStart","playSound");
        before(volume,"etchedPlus$volumeStart","getVolume");
        assert calls(play).stream().anyMatch(c->c.contains("etchedPlus$playEnd")) : "play return";
        assert calls(volume).stream().anyMatch(c->c.contains("etchedPlus$volumeEnd")) : "volume return";
        // The float overload scales the gain on return, after the vanilla clamp.
        assert calls(calc).stream().anyMatch(c->c.contains("etchedPlus$records")) : name;
        name="com.mojang.blaze3d.audio.Channel";
        node=service.getClassNode(name);
        var gain=node.methods.stream().filter(m->m.name.equals("setVolume")).findFirst().orElseThrow();
        gain.name="m_83666_";
        node.fields.stream().filter(f->f.name.equals("source")).findFirst().orElseThrow().name="f_83642_";
        for (var insn:gain.instructions) if (insn instanceof FieldInsnNode f && f.name.equals("source")) f.name="f_83642_";
        assert transformer.transformClass(env,name,node);
        assert Arrays.stream(gain.instructions.toArray()).anyMatch(i->i instanceof MethodInsnNode m
                && m.name.contains("etchedPlus$gain")) : name;
        var stream=service.getClassNode("com.chenjin.etchedplus.client.DecodedStream");
        for (String expected:List.of("m_6206_","m_7118_"))
            assert stream.methods.stream().anyMatch(m->m.name.equals(expected)) : expected;
        System.out.println("Etched 3.0.4 production Mixin transformation and SRG methods passed");
    }
}
