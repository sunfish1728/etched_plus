package com.chenjin.etchedplus.boot;

import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.*;
import java.util.*;
import java.util.regex.Pattern;

/**
 * Bytecode checks for the etched_plus mixins. Uses ASM tree only: safe to run while Mixin is selecting
 * mixins, before any game class is loaded, and from the standalone smoke checks.
 *
 * <ul>
 *   <li>{@link #precheck}: does the (untransformed) target still contain every method, field and call
 *       our injectors expect? Run on Etched targets only, where another Etched build may differ.</li>
 *   <li>{@link #verify}: after Mixin applied, does the target call every one of our handlers?
 *       Injectors use require=0, so a target that did not match is skipped silently; this finds it.</li>
 * </ul>
 * Both return the list of problems; empty means fine. They never throw on unexpected bytecode.
 */
public final class MixinPrecheck {
    private static final String MENU = "gg/moonflower/etched/common/menu/EtchingMenu";
    private static final String STACK = "Lnet/minecraft/world/item/ItemStack;";
    static final Pattern SETUP_LAMBDA = Pattern.compile("^lambda\\$setupResultSlot\\$\\d+$");
    static final Pattern SLOT_LAMBDA = Pattern.compile("^lambda\\$slotChanged\\$\\d+$");
    static final Pattern STREAM_LAMBDA = Pattern.compile("^lambda\\$getStream\\$\\d+$");
    static final String PRODUCE_DESC = "(" + STACK + STACK + "Lnet/minecraft/world/level/Level;)" + STACK;
    static final String READY_DESC = "(I" + STACK + ")V";
    static final String LOADER_DESC = "()Ljava/util/concurrent/CompletableFuture;";
    static final String TRACK_DESC = "(Lgg/moonflower/etched/api/record/TrackData;)V";
    static final String DECODE_DESC = "(Lgg/moonflower/etched/api/sound/AbstractOnlineSoundInstance$OnlineSound;Z"
            + "Lnet/minecraft/client/resources/sounds/Sound;Ljava/io/InputStream;)Lnet/minecraft/client/sounds/AudioStream;";

    /** Handler names (without the etchedPlus$ prefix) each mixin must leave behind in its target. */
    public static final Map<String, List<String>> HOOKS = Map.ofEntries(
            Map.entry("RadioScreenMixin", List.of("create","background","received")),
            Map.entry("RadioMenuMixin", List.of("captureRadio")),
            Map.entry("RadioBlockEntityMixin", List.of("loadSource","saveSource","resetSource")),
            Map.entry("EtchingMenuMixin", List.of("vinyl", "lock", "quick", "reset", "start", "idle", "ready",
                    "url", "change", "tracks", "status", "music", "disc", "label", "removed", "closed")),
            Map.entry("EtchingScreenMixin", List.of("editable", "boxFocus", "screenFocus", "keepInput",
                    "keepTypedUrl", "drawX", "drawY", "clickX", "clickY", "arrow", "cross")),
            Map.entry("OnlineAudioMixin", List.of("claim", "decode", "guard", "normalize")),
            Map.entry("RawAudioSourceMixin", List.of("freshStream")),
            Map.entry("Mp3InputStreamMixin", List.of("samples")),
            Map.entry("SoundTrackerMixin", List.of("failed")),
            Map.entry("TurntableMixin", List.of("start", "stop")),
            Map.entry("HopperMixin", List.of("pickup")),
            Map.entry("FurnaceMixin", List.of("remove", "removeNoUpdate")),
            Map.entry("DiscRecipeMixin", List.of("recipes")),
            Map.entry("PatternAtlasMixin", List.of("shade")),
            Map.entry("BackpackDiscMixin", List.of("length")),
            Map.entry("SoundGainMixin", List.of("playGain", "refreshGain")),
            Map.entry("SoundEngineMixin", List.of("playStart", "playEnd", "volumeStart", "volumeEnd", "records")),
            Map.entry("ChannelMixin", List.of("gain")));
    /** Methods merged (not injected) into the target; their presence is the proof of application. */
    public static final Map<String, List<String>> MERGED = Map.of(
            "TurntableMixin", List.of("etchedPlus$turntable","m_5995_","m_58483_","handleUpdateTag","onDataPacket","getRenderBoundingBox"),
            "RadioScreenMixin", List.of("etchedPlus$radio","etchedPlus$url","etchedPlus$canEdit"),
            "RadioMenuMixin", List.of("etchedPlus$radio"),
            "RadioBlockEntityMixin", List.of("etchedPlus$source","etchedPlus$remember","etchedPlus$id","etchedPlus$revision","etchedPlus$advance"),
            "EtchingResultMixin", List.of("m_7407_", "m_19170_", "m_8016_", "m_19195_", "etchedPlus$owner"),
            "EtchingMenuMixin", List.of("m_150399_", "etchedPlus$session", "etchedPlus$submit", "etchedPlus$pos",
                    "etchedPlus$etching"));

    private MixinPrecheck() {}

    /** Expected shape of an Etched target before transformation. Unknown mixins pass. */
    public static List<String> precheck(String mixin, ClassNode target) {
        var problems = new ArrayList<String>();
        try {
            switch (mixin) {
                case "TurntableMixin" -> {
                    field(target,"f_238695_","J",problems);
                    field(target,"f_238572_","J",problems);
                    need(target,"m_271687_","()V",problems);
                    need(target,"m_272088_","()V",problems);
                    for (var m:target.methods)
                        if (MERGED.get(mixin).contains(m.name)) problems.add("existing method "+m.name);
                }
                case "DiscRecipeMixin" -> need(target,target.methods.stream().anyMatch(m->m.name.equals("m_5787_")) ? "m_5787_" : "apply",
                        "(Ljava/util/Map;Lnet/minecraft/server/packs/resources/ResourceManager;Lnet/minecraft/util/profiling/ProfilerFiller;)V",problems);
                case "RadioScreenMixin" -> {
                    field(target,"url","Lnet/minecraft/client/gui/components/EditBox;",problems);
                    field(target,"canEdit","Z",problems);
                    need(target,"<init>","(Lgg/moonflower/etched/common/menu/RadioMenu;"
                            +"Lnet/minecraft/world/entity/player/Inventory;Lnet/minecraft/network/chat/Component;)V",problems);
                    need(target,"m_7286_","(Lnet/minecraft/client/gui/GuiGraphics;FII)V",problems);
                    need(target,"receiveUrl","(Ljava/lang/String;)V",problems);
                }
                case "RadioMenuMixin" -> {
                    field(target,"urlConsumer","Ljava/util/function/Consumer;",problems);
                    need(target,"<init>","(ILnet/minecraft/world/entity/player/Inventory;"
                            +"Lnet/minecraft/world/inventory/ContainerLevelAccess;Ljava/util/function/Consumer;)V",problems);
                    need(target,"setUrl","(Ljava/lang/String;)V",problems);
                    need(target,"m_6875_","(Lnet/minecraft/world/entity/player/Player;)Z",problems);
                }
                case "RadioBlockEntityMixin" -> {
                    need(target,"m_142466_","(Lnet/minecraft/nbt/CompoundTag;)V",problems);
                    need(target,"m_183515_","(Lnet/minecraft/nbt/CompoundTag;)V",problems);
                    need(target,"setUrl","(Ljava/lang/String;)V",problems);
                    need(target,"getUrl","()Ljava/lang/String;",problems);
                }
                case "EtchingMenuMixin" -> menu(target, problems);
                case "EtchingResultMixin" -> {
                    if (!"net/minecraft/world/SimpleContainer".equals(target.superName))
                        problems.add("result container is not a SimpleContainer");
                    if (method(target, "<init>", "(L" + MENU + ";I)V") == null)
                        problems.add("result container constructor");
                }
                case "EtchingScreenMixin" -> screen(target, problems);
                case "OnlineAudioMixin" -> audio(target, problems);
                case "RawAudioSourceMixin" -> raw(target, problems);
                case "Mp3InputStreamMixin" -> {
                    var fill = need(target, "fillBuffer", "()Z", problems);
                    if (fill != null && count(fill, "gg/moonflower/etched/javazoom/jl/decoder/SampleBuffer", "getBuffer", "()[S") != 1)
                        problems.add("fillBuffer no longer reads one SampleBuffer");
                }
                case "SoundTrackerMixin" -> {
                    if (target.fields.stream().noneMatch(f -> f.name.equals("FAILED_URLS") && f.desc.equals("Ljava/util/Set;")
                            && (f.access & Opcodes.ACC_STATIC) != 0)) problems.add("missing field FAILED_URLS");
                    if (method(target, "<clinit>", "()V") == null) problems.add("missing static initializer");
                }
                default -> { }
            }
        } catch (RuntimeException unexpected) {
            problems.add("precheck error " + unexpected);
        }
        return problems;
    }

    /** Hooks missing from a transformed target. */
    public static List<String> verify(String mixin, ClassNode target) {
        var problems = new ArrayList<String>();
        try {
            for (String hook : HOOKS.getOrDefault(mixin, List.of()))
                if (!calls(target, hook)) problems.add("hook " + hook + " not applied");
            if (problems.isEmpty() && mixin.equals("EtchingMenuMixin")) {
                expect(target, "<init>", null, "lock",5,problems);
                expect(target, "setupResultSlot", "()V", "start",1,problems);
                expect(target, "m_6877_", "(Lnet/minecraft/world/entity/player/Player;)V", "removed",1,problems);
                expect(target, null, READY_DESC, "closed",1,problems);
                expect(target, null, PRODUCE_DESC, "disc",1,problems);
                expect(target, null, PRODUCE_DESC, "label",1,problems);
                expect(target, null, PRODUCE_DESC, "tracks",1,problems);
                expect(target, null, PRODUCE_DESC, "status",1,problems);
                expect(target, null, PRODUCE_DESC, "music",1,problems);
                expect(target, null, PRODUCE_DESC, "url",8,problems);
                expect(target, null, LOADER_DESC, "url",1,problems);
            }
            // Each path exactly once: a second hook would scale the gain twice.
            if (problems.isEmpty() && mixin.equals("SoundGainMixin")) {
                expect(target, "m_120312_", null, "playGain",1,problems);
                expect(target, "m_120326_", null, "refreshGain",1,problems);
                expect(target, "m_120279_", null, "refreshGain",1,problems);
            }
            for (String merged : MERGED.getOrDefault(mixin, List.of()))
                if (target.methods.stream().noneMatch(m -> m.name.equals(merged)))
                    problems.add("method " + merged + " not merged");
        } catch (RuntimeException unexpected) {
            problems.add("verify error " + unexpected);
        }
        return problems;
    }

    // ---------------------------------------------------------------- targets

    private static void menu(ClassNode c, List<String> p) {
        field(c, "access", "Lnet/minecraft/world/inventory/ContainerLevelAccess;", p);
        field(c, "currentRequest", "Ljava/util/concurrent/CompletableFuture;", p);
        field(c, "DATA_CACHE", "Lcom/google/common/cache/Cache;", p);
        field(c, "player", "Lnet/minecraft/world/entity/player/Player;", p);
        field(c, "url", "Ljava/lang/String;", p);
        field(c, "result", "Lnet/minecraft/world/Container;", p);
        var setup = need(c, "setupResultSlot", "()V", p);
        need(c, "checkStatus", "(Ljava/lang/String;)V", p);
        need(c, "m_6877_", "(Lnet/minecraft/world/entity/player/Player;)V", p);
        need(c, "m_7648_", "(Lnet/minecraft/world/entity/player/Player;I)" + STACK, p);
        var setUrl = need(c, "setUrl", "(Ljava/lang/String;)V", p);
        var init = need(c, "<init>", "(ILnet/minecraft/world/entity/player/Inventory;"
                + "Lnet/minecraft/world/inventory/ContainerLevelAccess;)V", p);
        if (setup != null && !invokes(setup, "java/util/concurrent/CompletableFuture", "supplyAsync",
                "(Ljava/util/function/Supplier;Ljava/util/concurrent/Executor;)Ljava/util/concurrent/CompletableFuture;"))
            p.add("setupResultSlot no longer calls supplyAsync(Supplier,Executor)");
        if (setUrl != null && !invokes(setUrl, MENU, "setupResultSlot", "()V"))
            p.add("setUrl no longer calls setupResultSlot");
        if (init != null) {
            if (count(init, MENU, "m_38897_", "(Lnet/minecraft/world/inventory/Slot;)Lnet/minecraft/world/inventory/Slot;") != 5)
                p.add("unexpected slot layout");
            // Etched's result container is the anonymous EtchingMenu$2 stored in 'result'.
            boolean resultContainer = false;
            for (var insn : init.instructions)
                if (insn instanceof FieldInsnNode f && f.getOpcode() == Opcodes.PUTFIELD && f.name.equals("result")) {
                    var prev = previousReal(insn);
                    resultContainer = prev instanceof MethodInsnNode m && m.owner.equals(MENU + "$2");
                }
            if (!resultContainer) p.add("result container is not EtchingMenu$2");
        }
        var produce = lambda(c, SETUP_LAMBDA, PRODUCE_DESC, "result supplier", p);
        if (produce != null) {
            if (!invokes(produce, "com/google/common/cache/Cache", "get",
                    "(Ljava/lang/Object;Ljava/util/concurrent/Callable;)Ljava/lang/Object;"))
                p.add("result supplier no longer calls Cache.get");
            if (!invokes(produce, MENU, "checkStatus", "(Ljava/lang/String;)V"))
                p.add("result supplier no longer calls checkStatus");
            if (count(produce, "gg/moonflower/etched/common/item/EtchedMusicDiscItem", "setMusic",
                    "(" + STACK + "[Lgg/moonflower/etched/api/record/TrackData;)V") != 1)
                p.add("result supplier no longer calls setMusic");
            if (urlReads(produce)!=8) p.add("result supplier no longer reads url");
        }
        lambda(c, SETUP_LAMBDA, READY_DESC, "result consumer", p);
        var loader = lambda(c, SETUP_LAMBDA, LOADER_DESC, "track loader", p);
        if (loader != null && urlReads(loader)!=1) p.add("track loader no longer reads url");
    }

    private static void screen(ClassNode c, List<String> p) {
        String box = "net/minecraft/client/gui/components/EditBox";
        field(c, "invalidReason", "Ljava/lang/String;", p);
        field(c, "url", "L" + box + ";", p);
        var changed = need(c, "m_7934_", "(Lnet/minecraft/world/inventory/AbstractContainerMenu;I" + STACK + ")V", p);
        if (changed != null) {
            if (!stores(changed, Opcodes.ISTORE, 4)) p.add("slotChanged local 4");
            if (!invokes(changed, box, "m_93692_", "(Z)V")) p.add("slotChanged EditBox.setFocused");
            if (!invokes(changed, c.name, "m_7522_", "(Lnet/minecraft/client/gui/components/events/GuiEventListener;)V"))
                p.add("slotChanged setFocused");
            if (!invokes(changed, box, "m_94144_", "(Ljava/lang/String;)V")) p.add("slotChanged EditBox.setValue");
        }
        lambda(c, SLOT_LAMBDA, TRACK_DESC, "slotChanged track callback", p);
        var bg = need(c, "m_7286_", "(Lnet/minecraft/client/gui/GuiGraphics;FII)V", p);
        if (bg != null) {
            if (!stores(bg, Opcodes.ISTORE, 6) || !stores(bg, Opcodes.ISTORE, 7)) p.add("renderBg pattern locals 6/7");
            long blits = count(bg, "net/minecraft/client/gui/GuiGraphics", "m_280218_",
                    "(Lnet/minecraft/resources/ResourceLocation;IIIIII)V");
            if (blits < 2) p.add("renderBg error blit");
        }
        var click = need(c, "m_6375_", "(DDI)Z", p);
        if (click != null && (!stores(click, Opcodes.ISTORE, 7) || !stores(click, Opcodes.ISTORE, 8)))
            p.add("mouseClicked pattern locals 7/8");
        need(c, "m_280072_", "(Lnet/minecraft/client/gui/GuiGraphics;II)V", p);
    }

    private static void audio(ClassNode c, List<String> p) {
        need(c, "getStream", "(Lnet/minecraft/client/sounds/AudioStream;Lnet/minecraft/client/resources/sounds/Sound;)"
                + "Lnet/minecraft/client/sounds/AudioStream;", p);
        var decode = lambda(c, STREAM_LAMBDA, DECODE_DESC, "stream factory", p);
        if (decode != null && !invokes(decode, "java/io/InputStream", "mark", "(I)V"))
            p.add("stream factory no longer marks its input");
    }

    private static void raw(ClassNode c, List<String> p) {
        var open = method(c, "openStream", "()Ljava/util/concurrent/CompletableFuture;");
        if (open == null) { p.add("missing method openStream"); return; }
        boolean first = false, location = false;
        for (var insn : open.instructions) if (insn instanceof FieldInsnNode f && f.getOpcode() == Opcodes.GETFIELD) {
            if (f.name.equals("locationFuture")) location = true;
            if (!first && f.name.equals("stream")) {
                first = true;
                var next = nextReal(insn);
                if (!(next != null && next.getOpcode() == Opcodes.IFNULL)) p.add("openStream first stream read is not a null check");
            }
        }
        if (!first) p.add("openStream no longer reads stream");
        if (!location) p.add("openStream no longer reads locationFuture");
    }
    private static AbstractInsnNode nextReal(AbstractInsnNode insn) {
        var n = insn.getNext();
        while (n != null && n.getOpcode() < 0) n = n.getNext();
        return n;
    }

    // ---------------------------------------------------------------- helpers

    private static MethodNode method(ClassNode c, String name, String desc) {
        for (var m : c.methods) if (m.name.equals(name) && m.desc.equals(desc)) return m;
        return null;
    }
    private static MethodNode need(ClassNode c, String name, String desc, List<String> p) {
        var m = method(c, name, desc);
        if (m != null && ((m.access & (Opcodes.ACC_ABSTRACT|Opcodes.ACC_NATIVE))!=0 ||
                ((m.access & Opcodes.ACC_STATIC)!=0) != (name.equals("checkStatus") || name.equals("getStream"))))
            p.add("unexpected flags "+name);
        if (m == null) p.add("missing method " + name + desc);
        return m;
    }
    private static void field(ClassNode c, String name, String desc, List<String> p) {
        if (c.fields.stream().noneMatch(f -> f.name.equals(name) && f.desc.equals(desc) && ((f.access & Opcodes.ACC_STATIC)!=0)==name.equals("DATA_CACHE")))
            p.add("missing field " + name);
    }
    /**
     * The regex selectors name a lambda by name pattern plus descriptor. Mixin 0.8.5 (Forge 47) lets the
     * descriptor alone decide (MemberMatcher keeps only the last pattern's result), newer Mixin checks both.
     * So require exactly one method in the class with this descriptor, and that it matches the name pattern:
     * then both Mixin versions select the same single method.
     */
    private static MethodNode lambda(ClassNode c, Pattern name, String desc, String what, List<String> p) {
        MethodNode found = null;
        int n = 0;
        for (var m : c.methods) if (m.desc.equals(desc)) { found = m; n++; }
        if (n != 1) { p.add(what + ": " + n + " candidates"); return null; }
        if (!name.matcher(found.name).matches()) { p.add(what + ": unexpected name " + found.name); return null; }
        if (((found.access & Opcodes.ACC_STATIC)!=0)!=desc.equals(DECODE_DESC)) p.add("lambda flags "+what);
        return found;
    }
    private static boolean invokes(MethodNode m, String owner, String name, String desc) {
        long n=count(m, owner, name, desc);
        return MENU.equals(owner) || name.equals("supplyAsync") || name.equals("get") ? n==1 : n>0;
    }
    private static long count(MethodNode m, String owner, String name, String desc) {
        long n = 0;
        for (var insn : m.instructions)
            if (insn instanceof MethodInsnNode call && call.name.equals(name) && call.desc.equals(desc)
                    && (owner == null || call.owner.equals(owner))) n++;
        return n;
    }
    private static int urlReads(MethodNode m) {
        int n=0;
        for (var insn : m.instructions)
            if (insn instanceof FieldInsnNode f && f.getOpcode() == Opcodes.GETFIELD && f.owner.equals(MENU)
                    && f.name.equals("url") && f.desc.equals("Ljava/lang/String;")) n++;
        return n;
    }
    private static boolean stores(MethodNode m, int opcode, int index) {
        for (var insn : m.instructions)
            if (insn instanceof VarInsnNode v && v.getOpcode() == opcode && v.var == index) return true;
        return false;
    }
    private static AbstractInsnNode previousReal(AbstractInsnNode insn) {
        var prev = insn.getPrevious();
        while (prev != null && prev.getOpcode() < 0) prev = prev.getPrevious();
        return prev;
    }
    /** Any call to our handler, whatever prefix Mixin gave the merged method. */
    private static void expect(ClassNode c,String name,String desc,String hook,int expected,List<String> problems) {
        int n=0;
        for (var m:c.methods) {
            if (name!=null && !name.equals(m.name) || desc!=null && !desc.equals(m.desc)) continue;
            for (var insn:m.instructions)
                if (insn instanceof MethodInsnNode call && call.owner.equals(c.name)
                        && call.name.endsWith("$etchedPlus$"+hook)) n++;
        }
        if (n!=expected) problems.add(hook+" count "+n+" in "+name+desc);
    }
    private static boolean calls(ClassNode c, String hook) {
        String plain = "etchedPlus$" + hook, renamed = "$" + plain;
        for (var m : c.methods)
            for (var insn : m.instructions)
                if (insn instanceof MethodInsnNode call && call.owner.equals(c.name)
                        && (call.name.equals(plain) || call.name.endsWith(renamed))) return true;
        return false;
    }
}
