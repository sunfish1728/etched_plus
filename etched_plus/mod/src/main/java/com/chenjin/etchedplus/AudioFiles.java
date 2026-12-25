package com.chenjin.etchedplus;

import java.io.*;
import java.nio.channels.*;
import java.nio.file.*;
import java.security.*;
import java.util.HexFormat;
import java.util.Set;
import java.util.regex.Pattern;

public final class AudioFiles {
    public static final Pattern HASH = Pattern.compile("[0-9a-f]{64}");
    public static final Pattern NAME = Pattern.compile("([0-9a-f]{64})\\.(mp3|ogg|wav|flac|aiff|m4a|opus|webm)");
    public static final long MAX = 100L * 1024 * 1024; // Etched AudioSource.downloadTo
    public static void cleanParts(Path dir) throws IOException {
        clean(dir, Pattern.compile("transfer-[A-Za-z0-9_-]+[.]part"));
    }

    /** True when dir itself is a symlink or NTFS junction (without flagging OS parent links like /var). */
    static boolean isRedirectedDir(Path dir) throws IOException {
        if (Files.isSymbolicLink(dir)) return true;
        Path abs = dir.toAbsolutePath().normalize();
        Path parent = abs.getParent();
        if (parent == null) return false;
        return !parent.toRealPath().resolve(abs.getFileName()).equals(dir.toRealPath());
    }

    static void clean(Path dir, Pattern pattern) throws IOException {
        if (!Files.isDirectory(dir, LinkOption.NOFOLLOW_LINKS) || isRedirectedDir(dir)) return;
        Path realDir = dir.toRealPath();
        try (var files = Files.newDirectoryStream(dir)) {
            for (Path p : files) {
                if (!pattern.matcher(p.getFileName().toString()).matches()
                        || !Files.isRegularFile(p, LinkOption.NOFOLLOW_LINKS)) continue;
                Path realChild = p.toRealPath(LinkOption.NOFOLLOW_LINKS);
                if (!realDir.equals(realChild.getParent())) continue;
                try { Files.deleteIfExists(p); }
                catch (IOException locked) {
                    com.mojang.logging.LogUtils.getLogger().warn("Cannot remove leftover file {} ({})",p.getFileName(),locked.getClass().getSimpleName());
                }
            }
        }
    }

    /** The file is readable but certainly not the indexed audio. */
    static final class Damaged extends IOException {
        Damaged() { super("Audio size mismatch"); }
    }

    /** Open a regular file once, verifying no symlink, directory containment, and exact size on the same handle. */
    static InputStream openVerified(Path expectedRealDir, Path file, long expectedSize) throws IOException {
        if (expectedRealDir == null || !Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS))
            throw new IOException("Audio unavailable");
        Path realFile = file.toRealPath(LinkOption.NOFOLLOW_LINKS);
        if (!expectedRealDir.equals(realFile.getParent()))
            throw new IOException("Audio path escaped store directory");
        var channel = Files.newByteChannel(realFile, Set.of(StandardOpenOption.READ, LinkOption.NOFOLLOW_LINKS));
        try {
            if (expectedSize >= 0 && channel.size() != expectedSize)
                throw new Damaged();
            return Channels.newInputStream(channel);
        } catch (IOException | RuntimeException ex) {
            try { channel.close(); } catch (IOException close) { ex.addSuppressed(close); }
            throw ex;
        }
    }

    public static MessageDigest digest() {
        try { return MessageDigest.getInstance("SHA-256"); }
        catch (NoSuchAlgorithmException impossible) { throw new AssertionError(impossible); }
    }

    public static String copyAndHash(Path input, OutputStream output, long limit) throws IOException {
        var digest = digest();
        try (var in = new DigestInputStream(Files.newInputStream(input), digest)) {
            byte[] block = new byte[65536];
            for (int n; (n = in.read(block)) != -1;) {
                if ((limit -= n) < 0) throw new IOException("Audio exceeds size limit");
                output.write(block, 0, n);
            }
        }
        return HexFormat.of().formatHex(digest.digest());
    }

    /** Best-effort fsync of a file before it becomes visible under its final name. */
    public static void force(Path file) {
        try (var channel = java.nio.channels.FileChannel.open(file, StandardOpenOption.WRITE)) { channel.force(true); }
        catch (IOException | RuntimeException ignored) {}
    }

    /** Best-effort directory sync so renames survive a power cut. Unsupported on Windows; ignored there. */
    public static void forceDirectory(Path dir) {
        try (var channel = java.nio.channels.FileChannel.open(dir, StandardOpenOption.READ)) { channel.force(true); }
        catch (IOException | RuntimeException ignored) {}
    }

    public static void publish(Path from, Path to) throws IOException {
        force(from);
        try { Files.move(from, to, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING); }
        catch (AtomicMoveNotSupportedException e) { Files.move(from, to, StandardCopyOption.REPLACE_EXISTING); }
        if (to.getParent() != null) forceDirectory(to.getParent());
    }
}
