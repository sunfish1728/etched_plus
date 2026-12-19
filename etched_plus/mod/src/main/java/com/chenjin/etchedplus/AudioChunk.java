package com.chenjin.etchedplus;

import java.io.*;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.HexFormat;

/** Direction-independent, strictly ordered transfer. Only publish a completed temporary file. */
public record AudioChunk(long id, String hash, long total, long offset, byte[] bytes) {
    public static final int MAX_BYTES = 256 * 1024;

    public static final class Assembly implements AutoCloseable {
        private final Path temp;
        private final String hash;
        private final long id, limit;
        private final MessageDigest digest = AudioFiles.digest();
        private final OutputStream out;
        private long position, total;
        private boolean verified;

        public Assembly(Path dir, long id, String hash, long limit) throws IOException {
            this.id = id;
            this.hash = hash;
            this.limit = limit;
            temp = Files.createTempFile(dir, "transfer-", ".part");
            try { out = Files.newOutputStream(temp); }
            catch (IOException ex) { Files.deleteIfExists(temp); throw ex; }
        }

        public boolean append(AudioChunk c) throws IOException {
            if (c.id != id || !hash.equals(c.hash) || c.offset != position || c.total <= 0 ||
                    c.total > limit || (position != 0 && c.total != total) || c.bytes.length == 0 ||
                    c.bytes.length > MAX_BYTES || c.bytes.length > c.total - position)
                throw new IOException("Invalid audio chunk or file too large");
            total = c.total;
            out.write(c.bytes);
            digest.update(c.bytes);
            position += c.bytes.length;
            if (position < total) return false;
            out.close();
            if (!HexFormat.of().formatHex(digest.digest()).equals(hash)) throw new IOException("Audio SHA-256 mismatch");
            verified = true;
            return true;
        }

        Path verifiedPath() throws IOException {
            if (!verified) throw new IOException("Unverified transfer");
            return temp;
        }

        public void publish(Path target) throws IOException {
            if (total == 0 || position != total || !verified) throw new IOException("Unverified transfer");
            AudioFiles.publish(temp, target);
        }

        @Override public void close() throws IOException {
            try { out.close(); } finally { Files.deleteIfExists(temp); }
        }
    }
}

