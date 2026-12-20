package com.chenjin.etchedplus.boot;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.objectweb.asm.tree.ClassNode;
import org.spongepowered.asm.mixin.extensibility.IMixinConfigPlugin;
import org.spongepowered.asm.mixin.extensibility.IMixinInfo;
import org.spongepowered.asm.service.MixinService;
import java.util.List;
import java.util.Set;

/**
 * Mixin config plugin for etched_plus.mixins.json. Checks known incompatibilities before and after injection:
 * <ol>
 *   <li>shouldApplyMixin: reads the untouched Etched target bytes and drops a mixin whose targets are
 *       not all there (see {@link MixinPrecheck#precheck}).</li>
 *   <li>postApply: confirms every handler is actually called from the target. Injectors use require=0,
 *       so a failed match is silent; the result is recorded in {@link MixinStatus}.</li>
 * </ol>
 * Game code reads the result through {@code EtchCompat} and falls back to Etched's own behaviour.
 * Must not reference Minecraft or Etched classes: it runs while Mixin is still selecting mixins.
 */
public final class MixinPlugin implements IMixinConfigPlugin {
    private static final Logger LOG = LogManager.getLogger("etched_plus");

    @Override public void onLoad(String mixinPackage) { MixinStatus.pluginLoaded(); }
    @Override public String getRefMapperConfig() { return null; }
    @Override public void acceptTargets(Set<String> mine, Set<String> others) {}
    @Override public List<String> getMixins() { return null; }
    @Override public void preApply(String target, ClassNode node, String mixin, IMixinInfo info) {}

    @Override public boolean shouldApplyMixin(String target, String mixinClass) {
        String mixin = MixinStatus.simpleName(mixinClass);

        ClassNode node;
        try {
            node = MixinService.getService().getBytecodeProvider().getClassNode(target.replace('/', '.'), false);
            if (node == null) throw new IllegalStateException("Missing bytecode");
        } catch (Throwable unreadable) {
            MixinStatus.fail(mixin, "Cannot inspect " + target + ": " + unreadable);
            LOG.warn("etched_plus: cannot read {} for pre-check", target, unreadable);
            return false;
        }
        var problems = MixinPrecheck.precheck(mixin, node);
        if (problems.isEmpty()) return true;
        MixinStatus.fail(mixin, "target " + target + " does not match: " + String.join("; ", problems));
        LOG.warn("etched_plus: skipping {} - {} does not match this Etched build: {}", mixin, target, problems);
        return false;
    }

    @Override public void postApply(String target, ClassNode node, String mixinClass, IMixinInfo info) {
        String mixin = MixinStatus.simpleName(mixinClass);
        try {
            var problems = MixinPrecheck.verify(mixin, node);
            if (problems.isEmpty()) MixinStatus.ok(mixin);
            else {
                MixinStatus.fail(mixin, "partially applied to " + target + ": " + String.join("; ", problems));
                LOG.warn("etched_plus: {} only partially applied to {}: {}", mixin, target, problems);
            }
        } catch (Throwable unexpected) {
            MixinStatus.fail(mixin, "verification error " + unexpected);
        }
    }
}
