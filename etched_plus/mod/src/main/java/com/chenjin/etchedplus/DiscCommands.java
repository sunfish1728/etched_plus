package com.chenjin.etchedplus;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.StringArgumentType;
import gg.moonflower.etched.core.registry.EtchedItems;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.fml.loading.FMLPaths;

import java.io.IOException;
import java.nio.file.*;
import java.util.Locale;
import java.util.regex.Pattern;
import static net.minecraft.commands.Commands.*;

final class DiscCommands {
    // Greedy input preserves literal Windows backslashes. Quotes disambiguate paths with spaces.
    private static final Pattern INPUT = Pattern.compile("(?:\"([^\"]+)\"|(\\S+))(?:\\s+(.+))?");

    private static int downloader(CommandSourceStack source, boolean update) {
        var binary = OnlineSource.binary();
        if (binary==null) return fail(source,"world");
        Runnable status = () -> source.sendSuccess(() -> binary.statusMessage(),false);
        if (update) {
            source.sendSuccess(() -> message("checking"),false);
            binary.update(() -> source.getServer().execute(status));
        } else status.run();
        return 1;
    }

    static void register(CommandDispatcher<CommandSourceStack> dispatcher) {
        dispatcher.register(literal("etchedplus")
                .then(Cleanup.command())
                .then(literal("ytdlp").requires(s -> s.hasPermission(2))
                        .then(literal("status").executes(c -> downloader(c.getSource(),false)))
                        .then(literal("update").executes(c -> downloader(c.getSource(),true))))
                .then(literal("quota").executes(c -> quota(c.getSource(), c.getSource().getPlayerOrException()))
                        .then(argument("player", net.minecraft.commands.arguments.EntityArgument.player())
                                .requires(s -> s.hasPermission(2))
                                .executes(c -> quota(c.getSource(), net.minecraft.commands.arguments.EntityArgument.getPlayer(c,"player")))))
                .then(literal("delete").requires(s -> s.hasPermission(2))
                        .then(argument("hash", StringArgumentType.word()).executes(c -> {
                            var source = c.getSource();
                            var store = EtchedPlus.store;
                            String hash = StringArgumentType.getString(c,"hash").toLowerCase(Locale.ROOT);
                            if (store == null || !AudioFiles.HASH.matcher(hash).matches()) return fail(source,"invalid");
                            store.delete(hash).whenComplete((deleted,error) -> source.getServer().execute(() -> {
                                if (error != null) fail(source,"delete_failed");
                                else if (!deleted) fail(source,"unknown");
                                else source.sendSuccess(() -> message("deleted",hash), true);
                            }));
                            return 1;
                        })))
                .then(literal("list").requires(s -> s.hasPermission(2)).executes(c -> show(c.getSource(), null)))
                .then(literal("info").requires(s -> s.hasPermission(2)).then(argument("hash", StringArgumentType.word())
                        .executes(c -> show(c.getSource(), StringArgumentType.getString(c, "hash").toLowerCase(Locale.ROOT)))))
                .then(literal("import").requires(s -> s.hasPermission(2)).then(argument("pathAndTitle", StringArgumentType.greedyString())
                        .executes(c -> {
                            var source = c.getSource();
                            var player = source.getEntity() instanceof net.minecraft.server.level.ServerPlayer p ? p : null;
                            if (player == null && !source.hasPermission(4))
                                return fail(source, "permission");
                            var store = EtchedPlus.store;
                            var m = INPUT.matcher(StringArgumentType.getString(c, "pathAndTitle").trim());
                            if (store == null) return fail(source, "store");
                            if (!m.matches()) return fail(source, source.hasPermission(4)
                                    ? "absolute"
                                    : "relative");
                            String raw = m.group(1) == null ? m.group(2) : m.group(1);
                            boolean absolute = source.hasPermission(4);
                            String title = m.group(3) == null ? "" : m.group(3).replaceFirst("^\"(.*)\"$", "$1");
                            var server = source.getServer();
                            long capacity = Config.STORAGE.get() * Config.MB;
                            AudioStore.submit(() -> {
                                try { return resolveImportPath(absolute,raw); }
                                catch (IOException ex) { throw new java.util.concurrent.CompletionException(ex); }
                            }).thenCompose(path -> store.add(path,title,capacity)).thenCompose(e -> DiscMusic.prepare(store,e)).whenComplete((e, error) ->
                                    server.execute(() -> {
                                        if (store != EtchedPlus.store || (player != null && server.getPlayerList().getPlayer(player.getUUID()) != player)) return;
                                        if (error != null) {
                                            com.mojang.logging.LogUtils.getLogger().warn("Audio import failed",error);
                                            fail(source,"failed");
                                            return;
                                        }
                                        var track = e.track();
                                        if (player != null) {
                                            var disc = new ItemStack(EtchedItems.ETCHED_MUSIC_DISC.get());
                                            DiscMusic.write(disc, new gg.moonflower.etched.api.record.TrackData[]{title.isBlank() ? track : track.withTitle(title)}, true);
                                            if (!player.addItem(disc)) player.drop(disc, false);
                                        }
                                        source.sendSuccess(() -> Component.literal(track.url()), false);
                                    }));
                            return 1;
                        }))));
    }

    private static int quota(CommandSourceStack s, net.minecraft.server.level.ServerPlayer player) {
        try {
            if (EtchedPlus.store == null) return fail(s, "store");
            long bytes = EtchedPlus.store.used(player.getUUID());
            s.sendSuccess(() -> message("quota",player.getGameProfile().getName(),bytes,
                    String.format(Locale.ROOT,"%.2f",bytes/(double)Config.MB),Config.QUOTA.get()), false);
            return 1;
        } catch (java.io.IOException ex) { return fail(s,"store"); }
    }

    private static int show(CommandSourceStack s, String hash) {
        try {
            if (EtchedPlus.store == null) return fail(s, "store");
            var entries = EtchedPlus.store.snapshot();
            if (hash != null) {
                var e = entries.get(hash);
                if (e == null) return fail(s, "unknown");
                s.sendSuccess(() -> message("info",e.track().title(),e.artist()==null?"":e.artist(),e.size(),e.track().url()), false);
            } else {
                s.sendSuccess(() -> message("tracks",entries.size()), false);
                entries.values().forEach(e -> s.sendSuccess(() ->
                        Component.literal(e.track().title().getString() + " " + e.hash()), false));
            }
            return 1;
        } catch (java.io.IOException ex) { return fail(s,"store"); }
    }

    private static Path resolveImportPath(boolean absolute, String raw) throws IOException {
        Path candidate = Path.of(raw);
        Path root = FMLPaths.GAMEDIR.get().resolve("etched_plus/imports").toAbsolutePath().normalize();
        if (absolute && candidate.isAbsolute()) {
            return candidate.normalize();
        }
        Path resolved = (candidate.isAbsolute() ? candidate : root.resolve(candidate)).toAbsolutePath().normalize();
        if (!resolved.startsWith(root)) {
            throw new IllegalArgumentException("Delegated admins may only import files under etched_plus/imports/");
        }
        Files.createDirectories(root);
        Path realRoot = root.toRealPath();
        if (!Files.exists(resolved, LinkOption.NOFOLLOW_LINKS)) {
            throw new IllegalArgumentException("Import file not found under etched_plus/imports/");
        }
        Path realTarget = resolved.toRealPath();
        if (!realTarget.startsWith(realRoot)) {
            throw new IllegalArgumentException("Import path escapes etched_plus/imports/");
        }
        if (!Files.isRegularFile(realTarget, LinkOption.NOFOLLOW_LINKS)) {
            throw new IllegalArgumentException("Import path must be a regular file under etched_plus/imports/");
        }
        return realTarget;
    }

    static Component message(String key,Object... args) {
        // Dedicated servers may have no mod language resources.
        String fallback=switch (key) {
            case "invalid" -> "Invalid hash or store unavailable";
            case "failed" -> "Operation failed. See server log.";
            case "expired" -> "Preview missing or expired. Run /etchedplus cleanup again.";
            case "status" -> "Trash: %s tracks, %s bytes. Automatic cleanup after %s days (0 = off). Trash retention: %s days.";
            case "preview" -> "Unused for %s days: %s tracks, %s bytes. Oldest: %s. Run /etchedplus cleanup confirm within 60 seconds.";
            case "restored" -> "Restored %s tracks (%s bytes).";
            case "moved" -> "Moved %s tracks to trash (%s bytes).";
            case "world" -> "No running world";
            case "checking" -> "Checking yt-dlp...";
            case "delete_failed" -> "Audio deletion failed";
            case "unknown" -> "Unknown hash";
            case "deleted" -> "Deleted %s. Existing discs cannot download this audio anymore. Cached copies may still play.";
            case "permission" -> "Only a player or level-4 console may run import";
            case "store" -> "Store unavailable";
            case "absolute" -> "Expected absolute path or path under etched_plus/imports/, and optional title";
            case "relative" -> "Expected path under etched_plus/imports/ and optional title";
            case "quota" -> "%s: %s bytes (%s / %s MiB)";
            case "tracks" -> "%s tracks";
            case "info" -> "%s — %s (%s bytes) %s";
            case "tool" -> "Path %s, version %s, checked %s, error %s, last process error %s";
            default -> key;
        };
        return Component.translatableWithFallback("etched_plus.command."+key,fallback,args);
    }

    static int fail(CommandSourceStack s,String key) {
        s.sendFailure(message(key));
        return 0;
    }
}
