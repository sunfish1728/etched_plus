package com.chenjin.etchedplus;

import java.io.*;
import java.nio.file.*;
import java.security.*;
import java.util.HexFormat;
import java.util.regex.Pattern;

public final class AudioFiles {
    public static final Pattern HASH = Pattern.compile("[0-9a-f]{64}");
    public static final Pattern NAME = Pattern.compile("([0-9a-f]{64})\\.(mp3|ogg|wav|flac|aiff|m4a|opus|webm)");
    public static final long MAX = 100L * 1024 * 1024; // Etched AudioSource.downloadTo
    public static void cleanParts(Path dir) throws IOException {
        clean(dir, Pattern.compile("transfer-[A-Za-z0-9_-]+[.]part"));
    }

    static void clean(Path dir, Pattern pattern) throws IOException {
        if (!Files.isDirectory(dir, LinkOption.NOFOLLOW_LINKS)) return;
        try (var files = Files.newDirectoryStream(dir)) {
            for (Path p : files) if (pattern.matcher(p.getFileName().toString()).matches()
                    && Files.isRegularFile(p, LinkOption.NOFOLLOW_LINKS)) Files.deleteIfExists(p);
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

    public static void publish(Path from, Path to) throws IOException {
        try { Files.move(from, to, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING); }
        catch (AtomicMoveNotSupportedException e) { Files.move(from, to, StandardCopyOption.REPLACE_EXISTING); }
    }
}
