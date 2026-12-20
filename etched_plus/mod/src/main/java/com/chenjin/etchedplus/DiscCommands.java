package com.chenjin.etchedplus;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.StringArgumentType;
import gg.moonflower.etched.common.item.EtchedMusicDiscItem;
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
        if (binary==null) return fail(source,"No running world");
        Runnable status = () -> source.sendSuccess(() -> Component.literal(binary.status()),false);
        if (update) {
            source.sendSuccess(() -> Component.literal("Checking yt-dlp..."),false);
            binary.update(() -> source.getServer().execute(status));
        } else status.run();
        return 1;
    }

    static void register(CommandDispatcher<CommandSourceStack> dispatcher) {
        dispatcher.register(literal("etchedplus")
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
                            if (store == null || !AudioFiles.HASH.matcher(hash).matches()) return fail(source,"Invalid hash or store unavailable");
                            store.delete(hash).whenComplete((deleted,error) -> source.getServer().execute(() -> {
                                if (error != null) fail(source,"Audio deletion failed");
                                else if (!deleted) fail(source,"Unknown hash");
                                else source.sendSuccess(() -> Component.literal("Deleted " + hash +
                                        ". Existing discs cannot download this audio anymore. Cached copies may still play."), true);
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
                                return fail(source, "Only a player or level-4 console may run import");
                            var store = EtchedPlus.store;
                            var m = INPUT.matcher(StringArgumentType.getString(c, "pathAndTitle").trim());
                            if (store == null) return fail(source, "Store unavailable");
                            if (!m.matches()) return fail(source, source.hasPermission(4)
                                    ? "Expected absolute path or path under etched_plus/imports/, and optional title"
                                    : "Expected path under etched_plus/imports/ and optional title");
                            try {
                                String raw = m.group(1) == null ? m.group(2) : m.group(1);
                                Path path = resolveImportPath(source, raw);
                                String title = m.group(3) == null ? "" : m.group(3).replaceFirst("^\"(.*)\"$", "$1");
                                var server = source.getServer();
                                store.add(path, title, Config.STORAGE.get() * Config.MB).whenComplete((e, error) ->
                                        server.execute(() -> {
                                            if (store != EtchedPlus.store || (player != null && server.getPlayerList().getPlayer(player.getUUID()) != player)) return;
                                            if (error != null) {
                                                fail(source, (error.getCause() == null ? error : error.getCause()).toString());
                                                return;
                                            }
                                            var track = e.track();
                                            if (player != null) {
                                                var disc = new ItemStack(EtchedItems.ETCHED_MUSIC_DISC.get());
                                                EtchedMusicDiscItem.setMusic(disc, title.isBlank() ? track : track.withTitle(title));
                                                if (!player.addItem(disc)) player.drop(disc, false);
                                            }
                                            source.sendSuccess(() -> Component.literal(track.url()), false);
                                        }));
                                return 1;
                            } catch (IllegalArgumentException | IOException ex) { return fail(source, ex.getMessage()); }
                        }))));
    }

    private static int quota(CommandSourceStack s, net.minecraft.server.level.ServerPlayer player) {
        try {
            if (EtchedPlus.store == null) return fail(s, "Store unavailable");
            long bytes = EtchedPlus.store.used(player.getUUID());
            s.sendSuccess(() -> Component.literal(String.format(Locale.ROOT, "%s: %,d bytes (%.2f / %d MiB)",
                    player.getGameProfile().getName(), bytes, bytes/(double)Config.MB, Config.QUOTA.get())), false);
            return 1;
        } catch (java.io.IOException ex) { return fail(s, ex.getMessage()); }
    }

    private static int show(CommandSourceStack s, String hash) {
        try {
            if (EtchedPlus.store == null) return fail(s, "Store unavailable");
            var entries = EtchedPlus.store.snapshot();
            if (hash != null) {
                var e = entries.get(hash);
                if (e == null) return fail(s, "Unknown audio hash");
                s.sendSuccess(() -> Component.literal(e + "\n" + e.track().url()), false);
            } else {
                s.sendSuccess(() -> Component.literal(entries.size() + " tracks"), false);
                entries.values().forEach(e -> s.sendSuccess(() ->
                        Component.literal(e.track().title().getString() + " " + e.hash()), false));
            }
            return 1;
        } catch (java.io.IOException ex) { return fail(s, ex.getMessage()); }
    }

    private static Path resolveImportPath(CommandSourceStack source, String raw) throws IOException {
        Path candidate = Path.of(raw);
        Path root = FMLPaths.GAMEDIR.get().resolve("etched_plus/imports").toAbsolutePath().normalize();
        if (source.hasPermission(4) && candidate.isAbsolute()) {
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

    private static int fail(CommandSourceStack s, String message) {
        s.sendFailure(Component.literal(message));
        return 0;
    }
}

