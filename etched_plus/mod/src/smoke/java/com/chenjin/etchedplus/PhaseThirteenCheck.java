package com.chenjin.etchedplus;

import com.chenjin.etchedplus.boot.MixinPlugin;
import com.chenjin.etchedplus.boot.MixinPrecheck;
import com.chenjin.etchedplus.boot.MixinStatus;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.*;
import org.spongepowered.asm.mixin.extensibility.IMixinConfigPlugin;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.regex.Pattern;
import java.util.zip.ZipFile;

// Phase 13: mixins never crash the game. Pre-check against the real Etched 3.0.4 bytes, graceful
// "unsupported" on altered bytes, and a static scan of the mixin config and classes.
public final class PhaseThirteenCheck {
    private static final Path ETCHED = Path.of("libs/etched-3.0.4.jar");
    private static final Map<String, String> ETCHED_TARGETS = Map.of(
            "RadioScreenMixin", "gg/moonflower/etched/client/screen/RadioScreen",
            "RadioMenuMixin", "gg/moonflower/etched/common/menu/RadioMenu",
            "RadioBlockEntityMixin", "gg/moonflower/etched/common/blockentity/RadioBlockEntity",
            "EtchingMenuMixin", "gg/moonflower/etched/common/menu/EtchingMenu",
            "EtchingResultMixin", "gg/moonflower/etched/common/menu/EtchingMenu$2",
            "EtchingScreenMixin", "gg/moonflower/etched/client/screen/EtchingScreen",
            "OnlineAudioMixin", "gg/moonflower/etched/api/sound/AbstractOnlineSoundInstance",
            "RawAudioSourceMixin", "gg/moonflower/etched/api/sound/source/RawAudioSource");
    private static final Pattern NUMBERED_LAMBDA = Pattern.compile("lambda\\$\\w+\\$\\d+");

    public static void main(String[] args) throws Exception {
        realBytes();
        int altered = alteredBytes();
        int injectors = staticScan();
        System.out.println("Phase thirteen pre-check on Etched 3.0.4, " + altered + " altered targets degraded, "
                + injectors + " injectors scanned passed");
    }

    // (a) The shipped Etched build matches every expectation.
    private static void realBytes() throws Exception {
        for (var e : ETCHED_TARGETS.entrySet()) {
            var problems = MixinPrecheck.precheck(e.getKey(), node(e.getValue()));
            assert problems.isEmpty() : e.getKey() + " " + problems;
        }
        // Before transformation no hook is present: verify must say so, not throw.
        var missing = MixinPrecheck.verify("EtchingMenuMixin", node(ETCHED_TARGETS.get("EtchingMenuMixin")));
        assert missing.size() == MixinPrecheck.HOOKS.get("EtchingMenuMixin").size()
                + MixinPrecheck.MERGED.get("EtchingMenuMixin").size() : missing;
    }

    // (b) Other Etched builds: renamed/duplicated lambdas, removed calls, missing members.
    private static int alteredBytes() throws Exception {
        int n = 0;
        String menu = ETCHED_TARGETS.get("EtchingMenuMixin");
        String produce = "(Lnet/minecraft/world/item/ItemStack;Lnet/minecraft/world/item/ItemStack;Lnet/minecraft/world/level/Level;)Lnet/minecraft/world/item/ItemStack;";

        var renamed = node(menu);
        method(renamed, produce).name = "lambda$etch$0";
        n += degraded("EtchingMenuMixin", renamed, "result supplier");

        // Different javac numbering alone is fine: the selectors match a pattern plus descriptor.
        var renumbered = node(menu);
        for (var m : renumbered.methods)
            if (m.name.startsWith("lambda$setupResultSlot$")) m.name = "lambda$setupResultSlot$" + (40 + renumbered.methods.indexOf(m));
        assert MixinPrecheck.precheck("EtchingMenuMixin", renumbered).isEmpty() : "renumbered lambdas must still match";

        var duplicated = node(menu);
        var copy = method(duplicated, produce);
        var twin = new MethodNode(copy.access, "lambda$setupResultSlot$99", copy.desc, copy.signature, null);
        copy.accept(twin);
        duplicated.methods.add(twin);
        n += degraded("EtchingMenuMixin", duplicated, "2 candidates");

        var noCache = node(menu);
        var body = method(noCache, produce).instructions;
        for (var insn : body.toArray())
            if (insn instanceof MethodInsnNode call && call.owner.equals("com/google/common/cache/Cache")) body.remove(insn);
        n += degraded("EtchingMenuMixin", noCache, "Cache.get");

        var noAsync = node(menu);
        var setup = noAsync.methods.stream().filter(m -> m.name.equals("setupResultSlot")).findFirst().orElseThrow();
        for (var insn : setup.instructions.toArray())
            if (insn instanceof MethodInsnNode call && call.name.equals("supplyAsync")) call.name = "runAsync";
        n += degraded("EtchingMenuMixin", noAsync, "supplyAsync");

        var noResult = node(menu);
        noResult.fields.removeIf(f -> f.name.equals("result"));
        n += degraded("EtchingMenuMixin", noResult, "missing field result");

        var container = node(ETCHED_TARGETS.get("EtchingResultMixin"));
        container.superName = "java/lang/Object";
        n += degraded("EtchingResultMixin", container, "SimpleContainer");

        var screen = node(ETCHED_TARGETS.get("EtchingScreenMixin"));
        for (var m : screen.methods) if (m.name.startsWith("lambda$slotChanged$")) m.name = "onTrack";
        n += degraded("EtchingScreenMixin", screen, "slotChanged track callback");

        var screenLocals = node(ETCHED_TARGETS.get("EtchingScreenMixin"));
        for (var m : screenLocals.methods) if (m.name.equals("m_6375_"))
            for (var insn : m.instructions) if (insn instanceof VarInsnNode v && v.var == 8) v.var = 12;
        n += degraded("EtchingScreenMixin", screenLocals, "mouseClicked");

        var audio = node(ETCHED_TARGETS.get("OnlineAudioMixin"));
        for (var m : audio.methods) for (var insn : m.instructions.toArray())
            if (insn instanceof MethodInsnNode call && call.name.equals("mark")) call.name = "reset";
        n += degraded("OnlineAudioMixin", audio, "mark");

        // Nothing at all (class replaced by a stub): problems, no exception.
        for (String mixin : ETCHED_TARGETS.keySet()) {
            var empty = new ClassNode();
            empty.name = "Empty";
            n += degraded(mixin, empty, "");
            assert !MixinPrecheck.verify(mixin, empty).isEmpty() || !MixinPrecheck.HOOKS.containsKey(mixin)
                    && !MixinPrecheck.MERGED.containsKey(mixin) : mixin;
        }
        return n;
    }

    private static int degraded(String mixin, ClassNode node, String expected) {
        List<String> problems;
        try { problems = MixinPrecheck.precheck(mixin, node); }
        catch (Throwable t) { throw new AssertionError("precheck threw for " + mixin, t); }
        assert !problems.isEmpty() : mixin + " should be unsupported";
        assert String.join("; ", problems).contains(expected) : mixin + " " + problems;
        return 1;
    }

    // (c) Config: not required, defaultRequire 0, our plugin. Classes: no require>0, no numbered lambdas,
    // no hard local capture, and every handler listed for postApply verification.
    private static int staticScan() throws Exception {
        JsonObject json = JsonParser.parseString(Files.readString(Path.of("src/main/resources/etched_plus.mixins.json"),
                StandardCharsets.UTF_8)).getAsJsonObject();
        assert !json.get("required").getAsBoolean() : "config must not be required";
        assert json.getAsJsonObject("injectors").get("defaultRequire").getAsInt() == 0 : "defaultRequire";
        assert json.get("plugin").getAsString().equals(MixinPlugin.class.getName());
        assert IMixinConfigPlugin.class.isAssignableFrom(MixinPlugin.class);
        var listed = new TreeSet<String>();
        for (String list : List.of("mixins", "client")) json.getAsJsonArray(list).forEach(e -> listed.add(e.getAsString()));
        assert listed.equals(new TreeSet<>(MixinStatus.TARGETS.keySet())) : listed;
        var client = new TreeSet<String>();
        json.getAsJsonArray("client").forEach(e -> client.add(e.getAsString()));
        assert client.equals(new TreeSet<>(MixinStatus.CLIENT)) : client;
        // The plugin must stay outside the mixin package and free of game classes.
        assert !MixinPlugin.class.getPackageName().equals(json.get("package").getAsString());
        for (var type : List.of(MixinPlugin.class, MixinPrecheck.class, MixinStatus.class))
            for (String ref : references(type)) assert !ref.startsWith("net/minecraft/") && !ref.startsWith("gg/moonflower/")
                    && !ref.startsWith("com/mojang/") && !ref.startsWith("net/minecraftforge/") : type + " uses " + ref;

        Path classes = Path.of(EtchedPlus.class.getProtectionDomain().getCodeSource().getLocation().toURI());
        int injectors = 0;
        for (String mixin : listed) {
            var node = read(Files.readAllBytes(classes.resolve("com/chenjin/etchedplus/mixin/" + mixin + ".class")));
            var handlers = new TreeSet<String>();
            for (var m : node.methods) for (var a : annotations(m)) {
                String type = Type.getType(a.desc).getClassName();
                if (!type.startsWith("org.spongepowered.asm.mixin.injection.")) continue;
                if (!List.of("Inject", "Redirect", "ModifyArg", "ModifyArgs", "ModifyVariable", "ModifyConstant")
                        .contains(type.substring(type.lastIndexOf('.') + 1))) continue;
                injectors++;
                handlers.add(m.name.substring("etchedPlus$".length()));
                var values = values(a);
                Object require = values.get("require");
                assert require == null || (Integer) require <= 0 : mixin + "." + m.name + " require=" + require;
                if (values.get("locals") instanceof String[] locals)
                    assert locals[1].equals("CAPTURE_FAILSOFT") || locals[1].equals("NO_CAPTURE") : mixin + "." + m.name;
                for (String text : strings(a))
                    assert !NUMBERED_LAMBDA.matcher(text).find() : mixin + "." + m.name + " targets " + text;
            }
            assert handlers.equals(new TreeSet<>(MixinPrecheck.HOOKS.getOrDefault(mixin, List.of())))
                    : mixin + " handlers " + handlers + " vs verified " + MixinPrecheck.HOOKS.get(mixin);
        }
        return injectors;
    }

    // ---------------------------------------------------------------- helpers

    private static ClassNode node(String internal) throws Exception {
        try (var zip = new ZipFile(ETCHED.toFile())) {
            var entry = zip.getEntry(internal + ".class");
            assert entry != null : internal;
            try (var in = zip.getInputStream(entry)) { return read(in.readAllBytes()); }
        }
    }
    private static ClassNode read(byte[] bytes) {
        var node = new ClassNode();
        new ClassReader(bytes).accept(node, 0);
        return node;
    }
    private static MethodNode method(ClassNode c, String desc) {
        return c.methods.stream().filter(m -> m.desc.equals(desc) && m.name.startsWith("lambda$")).findFirst().orElseThrow();
    }
    private static List<AnnotationNode> annotations(MethodNode m) {
        var all = new ArrayList<AnnotationNode>();
        if (m.visibleAnnotations != null) all.addAll(m.visibleAnnotations);
        if (m.invisibleAnnotations != null) all.addAll(m.invisibleAnnotations);
        return all;
    }
    private static Map<String, Object> values(AnnotationNode a) {
        var map = new HashMap<String, Object>();
        if (a.values != null) for (int i = 0; i + 1 < a.values.size(); i += 2) map.put((String) a.values.get(i), a.values.get(i + 1));
        return map;
    }
    // Every string inside the annotation, nested @At included.
    private static List<String> strings(Object value) {
        var out = new ArrayList<String>();
        if (value instanceof String s) out.add(s);
        else if (value instanceof AnnotationNode a) values(a).values().forEach(v -> out.addAll(strings(v)));
        else if (value instanceof List<?> list) list.forEach(v -> out.addAll(strings(v)));
        return out;
    }
    private static Set<String> references(Class<?> type) throws Exception {
        var bytes = type.getClassLoader().getResourceAsStream(type.getName().replace('.', '/') + ".class").readAllBytes();
        var node = read(bytes);
        var refs = new TreeSet<String>();
        if (node.superName != null) refs.add(node.superName);
        refs.addAll(node.interfaces);
        for (var m : node.methods) for (var insn : m.instructions) {
            if (insn instanceof MethodInsnNode c) refs.add(c.owner);
            if (insn instanceof FieldInsnNode f) refs.add(f.owner);
            if (insn instanceof TypeInsnNode t) refs.add(t.desc);
        }
        return refs;
    }
}
