package check;

import java.io.*;
import java.net.URL;
import java.util.*;
import java.nio.file.Path;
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
        if ("precheck".equals(mode) && name.replace('/','.').equals("gg.moonflower.etched.common.menu.EtchingMenu")) rename(node);
        if (name.replace('/','.').equals("net.minecraft.client.sounds.SoundEngine")) sounds(node);
        if (name.replace('/','.').equals("net.minecraft.world.level.block.entity.JukeboxBlockEntity")) {
            for (var f:node.fields) {
                if (f.name.equals("tickCount")) f.name="f_238695_";
                if (f.name.equals("recordStartedTick")) f.name="f_238572_";
            }
            for (var m:node.methods) {
                if (m.name.equals("startPlaying")) m.name="m_271687_";
                if (m.name.equals("stopPlaying")) m.name="m_272088_";
            }
        }
        return node;
    }
    // Here rather than on the transformed node: Mixin reads the class again to compute its locals.
    private static void sounds(ClassNode node) {
        String sound="Lnet/minecraft/client/resources/sounds/SoundInstance;";
        for (var method:node.methods) {
            if (method.desc.equals("("+sound+"Lnet/minecraft/client/sounds/ChannelAccess$ChannelHandle;)V")
                    && calls(method).contains("calculateVolume")) method.name="m_120279_";
            method.name=sounds(method.name,method.desc);
            for (var insn:method.instructions) if (insn instanceof MethodInsnNode call && call.owner.equals(node.name))
                call.name=sounds(call.name,call.desc);
        }
    }
    private static String sounds(String name,String desc) {
        return switch (name+desc) {
            case "play(Lnet/minecraft/client/resources/sounds/SoundInstance;)V" -> "m_120312_";
            case "calculateVolume(Lnet/minecraft/client/resources/sounds/SoundInstance;)F" -> "m_120327_";
            case "calculateVolume(FLnet/minecraft/sounds/SoundSource;)F" -> "m_235257_";
            case "tickNonPaused()V" -> "m_120326_";
            default -> name;
        };
    }
    public MixinEnvironment.Phase getInitialPhase() { return MixinEnvironment.Phase.DEFAULT; }

    // Check the production enabled branch returns EMPTY before any mutation,
    // and the disabled branch delegates to the inherited vanilla implementation,
    // or (when allowDelegate is true) directly to a field of type superName.
    private static void refusal(ClassNode type,String name) {
        refusal(type,name,false);
    }
    private static void refusal(ClassNode type,String name,boolean allowDelegate) {
        var method=type.methods.stream().filter(m->m.name.equals(name)).findFirst().orElseThrow();
        var code=Arrays.stream(method.instructions.toArray()).filter(i->i.getOpcode()>=0).toList();
        int branch=0;
        while (!(code.get(branch) instanceof JumpInsnNode)) branch++;
        // The gate right before the branch: EtchCompat.etching(owner) or the result container's helper.
        assert code.get(branch-1) instanceof MethodInsnNode gate
                && (gate.name.equals("etching") || gate.name.contains("etchedPlus$locked")) : name;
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
        boolean callsSuper=code.stream().anyMatch(i->i instanceof MethodInsnNode m && m.getOpcode()==Opcodes.INVOKESPECIAL
                && m.name.equals(name) && m.owner.equals(type.superName));
        assert callsSuper || (allowDelegate && delegates(type,method,code,branch)) : name;
    }
    private static boolean delegates(ClassNode type,MethodNode method,List<AbstractInsnNode> code,int branch) {
        AbstractInsnNode target=((JumpInsnNode)code.get(branch)).label;
        while (target!=null && target.getOpcode()<0) target=target.getNext();
        int from=target==null ? -1 : code.indexOf(target);
        var args=Type.getArgumentTypes(method.desc);
        int callAt=from+2+args.length;
        if (from<0 || callAt+1>=code.size()) return false;
        if (!(code.get(from) instanceof VarInsnNode self && self.getOpcode()==Opcodes.ALOAD && self.var==0))
            return false;
        String fieldDesc="L"+type.superName+";";
        if (!(code.get(from+1) instanceof FieldInsnNode field && field.getOpcode()==Opcodes.GETFIELD
                && field.owner.equals(type.name) && field.desc.equals(fieldDesc))) return false;
        int slotIndex=1;
        for (int a=0;a<args.length;a++) {
            if (!(code.get(from+2+a) instanceof VarInsnNode v && v.var==slotIndex
                    && v.getOpcode()==args[a].getOpcode(Opcodes.ILOAD))) return false;
            slotIndex+=args[a].getSize();
        }
        return code.get(callAt) instanceof MethodInsnNode m && m.getOpcode()==Opcodes.INVOKEVIRTUAL
                && m.owner.equals(type.superName) && m.name.equals(method.name) && m.desc.equals(method.desc)
                && code.get(callAt+1).getOpcode()==Opcodes.ARETURN;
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

    /** Class bytes after our production mixins, for checks that run the transformed code. */
    public static Map<String,byte[]> transform(String... names) throws Exception {
        MixinBootstrap.init();
        var env=MixinEnvironment.getDefaultEnvironment().setSide(MixinEnvironment.Side.CLIENT);
        Mixins.addConfiguration("etched_plus.mixins.json");
        var service=(TransformCheck)MixinService.getService();
        var transformer=service.getInternal(IMixinTransformerFactory.class).createTransformer();
        var classes=new HashMap<String,byte[]>();
        for (String name:names) {
            var node=service.getClassNode(name);
            assert transformer.transformClass(env,name,node) : name;
            var writer=new ClassWriter(ClassWriter.COMPUTE_MAXS);
            node.accept(writer);
            classes.put(name,writer.toByteArray());
        }
        return classes;
    }

    public static void main(String[] args) throws Exception {
        if (args.length>0) { mode=args[0]; broken(); return; }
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
        assert node.methods.stream().flatMap(m->Arrays.stream(m.instructions.toArray()))
                .anyMatch(i->i instanceof MethodInsnNode m && m.name.contains("etchedPlus$claim")) : "claim hook";
        name="gg.moonflower.etched.api.sound.source.RawAudioSource";
        node=service.getClassNode(name);
        assert transformer.transformClass(env,name,node);
        assert node.methods.stream().flatMap(m->Arrays.stream(m.instructions.toArray()))
                .anyMatch(i->i instanceof MethodInsnNode m && m.name.contains("etchedPlus$freshStream")) : "freshStream hook";
        for (var hook:Map.of("gg.moonflower.etched.api.util.Mp3InputStream","etchedPlus$samples",
                "gg.moonflower.etched.api.sound.SoundTracker","etchedPlus$failed").entrySet()) {
            name=hook.getKey();
            node=service.getClassNode(name);
            assert transformer.transformClass(env,name,node) : name;
            assert node.methods.stream().flatMap(m->Arrays.stream(m.instructions.toArray()))
                    .filter(i->i instanceof MethodInsnNode m && m.name.contains(hook.getValue())).count()==1 : hook;
        }
        for (var target : com.chenjin.etchedplus.boot.MixinStatus.TARGETS.entrySet())
            if (target.getKey().startsWith("Radio")) {
                name=target.getValue().get(0);
                node=service.getClassNode(name);
                assert transformer.transformClass(env,name,node) : name;
            }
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
        assert Arrays.stream(start.instructions.toArray()).filter(i->i instanceof MethodInsnNode)
                .findFirst().orElseThrow() instanceof MethodInsnNode flag && flag.name.equals("etching");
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
        // The lock handler sees every addSlot argument (no ordinal) and wraps only the result container's slot.
        int adds=0,locks=0;
        for (var method:node.methods) if (method.name.equals("<init>"))
            for (var insn:method.instructions) if (insn instanceof MethodInsnNode call) {
                if (call.name.contains("etchedPlus$lock")) locks++;
                if (call.name.equals("m_38897_")) adds++;
            }
        assert adds>=3 && locks==adds : "lock on every addSlot "+locks+"/"+adds;
        for (var method:node.methods) if (Set.of("lambda$setupResultSlot$2","lambda$setupResultSlot$6").contains(method.name))
            for (var insn:method.instructions) assert !(insn instanceof FieldInsnNode f && f.name.equals("url"))
                    : "Unpinned URL in "+method.name;
        assert node.methods.stream().anyMatch(m->m.name.equals("m_150399_")) : "clicked";
        var slot=service.getClassNode("com.chenjin.etchedplus.EtchSession$1");
        assert slot.methods.stream().filter(m->m.name.equals("m_6659_"))
                .flatMap(m->Arrays.stream(m.instructions.toArray()))
                .anyMatch(i->i instanceof MethodInsnNode m && m.name.equals("hidden"));
        assert slot.methods.stream().anyMatch(m->m.name.equals("m_8010_")) : "mayPickup";
        for (var method:List.of("m_6201_","m_150641_","m_150647_")) refusal(slot,method,true);
        name="gg.moonflower.etched.common.menu.EtchingMenu$2";
        node=service.getClassNode(name);
        assert transformer.transformClass(env,name,node);
        for (var method:List.of("m_7407_","m_8016_","m_19170_","m_19195_")) refusal(node,method);
        name="net.minecraft.world.level.block.entity.JukeboxBlockEntity";
        node=service.getClassNode(name);
        var save=node.methods.stream().filter(m->m.name.equals("saveAdditional")).findFirst().orElseThrow();
        var diskCalls=calls(save);
        assert transformer.transformClass(env,name,node) : name;
        assert node.methods.contains(save) && calls(save).equals(diskCalls);
        assert com.chenjin.etchedplus.boot.MixinPrecheck.verify("TurntableMixin",node).isEmpty();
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
                List.of("net.minecraft.client.renderer.texture.SpriteLoader","stitch","m_261295_","etchedPlus$shade"))) {
            name=hook.get(0);
            node=service.getClassNode(name);
            var method=node.methods.stream().filter(m->m.name.equals(hook.get(1))).findFirst().orElseThrow();
            method.name=hook.get(2);
            assert transformer.transformClass(env,name,node);
            assert Arrays.stream(method.instructions.toArray()).anyMatch(i->i instanceof MethodInsnNode m
                    && m.name.contains(hook.get(3))) : name;
        }
        // Record volume: sounds() renames the vanilla class to the production SRG names first (joined.tsrg:
        // play c(SoundInstance)V = m_120312_, calculateVolume h(SoundInstance)F = m_120327_,
        // calculateVolume a(float,SoundSource)F = m_235257_).
        name="net.minecraft.client.sounds.SoundEngine";
        node=service.getClassNode(name);
        var play=node.methods.stream().filter(m->m.name.equals("m_120312_")
                && m.desc.equals("(Lnet/minecraft/client/resources/sounds/SoundInstance;)V")).findFirst().orElseThrow();
        var volume=node.methods.stream().filter(m->m.name.equals("m_120327_")
                && m.desc.equals("(Lnet/minecraft/client/resources/sounds/SoundInstance;)F")).findFirst().orElseThrow();
        var calc=node.methods.stream().filter(m->m.name.equals("m_235257_")
                && m.desc.equals("(FLnet/minecraft/sounds/SoundSource;)F")).findFirst().orElseThrow();
        assert transformer.transformClass(env,name,node);
        // Each entry point pushes its instance before the vanilla code runs and pops it on return.
        before(play,"etchedPlus$playStart","playSound");
        before(volume,"etchedPlus$volumeStart","getVolume");
        assert calls(play).stream().anyMatch(c->c.contains("etchedPlus$playEnd")) : "play return";
        assert calls(volume).stream().anyMatch(c->c.contains("etchedPlus$volumeEnd")) : "volume return";
        // The final value is scaled right after play() stores its channel gain (the float overload's result).
        var stores=Arrays.stream(play.instructions.toArray()).filter(i->i instanceof MethodInsnNode m
                && m.name.contains("etchedPlus$playGain")).toList();
        assert stores.size()==1 : "play gain "+stores.size();
        var kept=stores.get(0).getNext();
        while (kept.getOpcode()<0) kept=kept.getNext();
        int gainSlot=((VarInsnNode)kept).var;
        var computed=Arrays.stream(play.instructions.toArray()).filter(i->i instanceof MethodInsnNode m
                && m.name.equals("m_235257_")).findFirst().orElseThrow().getNext();
        assert computed instanceof VarInsnNode v && v.getOpcode()==Opcodes.FSTORE && v.var==gainSlot : "wrong local";
        // The other two paths: ticking sounds and a category volume change.
        for (String path:List.of("m_120326_","m_120279_")) {
            var refresh=calls(node.methods.stream().filter(m->m.name.equals(path)).findFirst().orElseThrow());
            assert refresh.stream().filter(c->c.contains("etchedPlus$refreshGain")).count()==1 && !refresh.contains("m_120327_") : path;
        }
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
        // Every mixin was verified by the config plugin after it applied.
        for (String mixin:com.chenjin.etchedplus.boot.MixinStatus.TARGETS.keySet())
            if (!com.chenjin.etchedplus.boot.MixinStatus.OPTIONAL.contains(mixin))
            assert com.chenjin.etchedplus.boot.MixinStatus.OK.equals(com.chenjin.etchedplus.boot.MixinStatus.get(mixin))
                    : mixin+" "+com.chenjin.etchedplus.boot.MixinStatus.get(mixin);
        // Mismatching Etched builds, each in a fresh JVM (Mixin memoizes per-class state).
        for (String mode:List.of("inject","precheck")) {
            var java=Path.of(System.getProperty("java.home"),"bin","java").toString();
            var child=new ProcessBuilder(java,"-ea","-cp",System.getProperty("java.class.path"),
                    TransformCheck.class.getName(),mode).inheritIO().start();
            assert child.waitFor()==0 : "broken Etched build, mode "+mode;
        }
        System.out.println("Etched 3.0.4 production Mixin transformation and SRG methods passed");
    }

    // A different Etched build. "precheck": the result-supplier lambda is renamed, the plugin reads the
    // altered bytes and skips the mixin. "inject": the plugin sees the real bytes but the transformed class
    // lacks the Cache.get call, the require=0 redirect finds nothing and postApply reports it. Neither may throw.
    static String mode;
    private static void rename(ClassNode node) {
        for (var method:node.methods)
            if (method.desc.equals("(Lnet/minecraft/world/item/ItemStack;Lnet/minecraft/world/item/ItemStack;Lnet/minecraft/world/level/Level;)Lnet/minecraft/world/item/ItemStack;"))
                method.name="renamedSupplier";
    }
    private static void broken() throws Exception {
        MixinBootstrap.init();
        var env=MixinEnvironment.getDefaultEnvironment().setSide(MixinEnvironment.Side.CLIENT);
        Mixins.addConfiguration("etched_plus.mixins.json");
        var service=(TransformCheck)MixinService.getService();
        var transformer=service.getInternal(IMixinTransformerFactory.class).createTransformer();
        String name="gg.moonflower.etched.common.menu.EtchingMenu";
        var node=service.getClassNode(name);
        if (mode.equals("inject")) // same shape, but the call the tracks redirect wants is gone
            for (var method:node.methods) for (var insn:method.instructions)
                if (insn instanceof MethodInsnNode call && call.owner.equals("com/google/common/cache/Cache")
                        && call.name.equals("get")) call.name="getUnchecked2";
        try {
            transformer.transformClass(env,name,node);
        } catch (Throwable t) {
            throw new AssertionError("Mismatching Etched build must not fail the transformation",t);
        }
        String status=com.chenjin.etchedplus.boot.MixinStatus.get("EtchingMenuMixin");
        assert status!=null && status.startsWith("fail:") : status;
        if (mode.equals("inject")) assert status.contains("hook tracks not applied") : status;
        else {
            assert status.contains("result supplier") : status;
            assert Arrays.stream(node.methods.stream().flatMap(m->Arrays.stream(m.instructions.toArray())).toArray())
                    .noneMatch(i->i instanceof MethodInsnNode m && m.name.contains("etchedPlus$")) : "skipped mixin left hooks";
            assert !node.interfaces.contains("com/chenjin/etchedplus/EtchSession$Access") : "skipped mixin added its interface";
        }
        System.out.println("Mismatching EtchingMenu ("+mode+") degraded gracefully: "+status);
    }

}
