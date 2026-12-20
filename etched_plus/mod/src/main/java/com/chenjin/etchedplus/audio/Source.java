package com.chenjin.etchedplus.audio;

import java.io.*;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;

/** Four fixed pages let MP4 walk sample tables independently of the media cursor. */
final class Source {
    final InputStream input;
    final FileChannel file;
    final long length;
    long pos;
    private int work=4<<20;
    void beginRead() { work=2<<20; }
    void spend(int units) throws IOException {
        check((work-=units)>=0,"Audio scan budget exceeded");
    }
    private long physical;
    private final byte[][] pages = new byte[4][8192];
    private final long[] starts = {-1,-1,-1,-1};
    private final int[] sizes = new int[4];
    private int current, next;

    Source(InputStream input) throws IOException {
        this(input, input instanceof ByteArrayInputStream ? input.available() : Long.MAX_VALUE);
    }

    Source(InputStream input, long knownLength) throws IOException {
        this.input = input;
        file = input instanceof FileInputStream f ? f.getChannel() : null;
        length = file == null ? knownLength : file.size();
    }

    static void check(boolean ok, String reason) throws IOException {
        if (!ok) throw new IOException(reason);
    }

    void rewind() throws IOException {
        if (file!=null) { pos = 0; physical = 0; }
        else check(input.skip(-physical)==-physical,"Cannot loop a non-seekable stream");
    }

    void at(long offset) throws IOException {
        check(offset >= 0 && offset <= length, "Truncated audio or invalid offset");
        spend(32);
        pos = offset;
    }

    private boolean page() throws IOException {
        if (pos >= length) return false;
        for (int i=0; i<4; i++) {
            if (pos >= starts[current] && pos-starts[current] < sizes[current]) return true;
            current = (current+1)%4;
        }
        if (file != null) {
            current = next++ & 3;
            starts[current] = pos;
            sizes[current] = file.read(ByteBuffer.wrap(pages[current]), pos);
            if (sizes[current] <= 0) return false;
            return true;
        }
        if (physical != pos) {
            // Zulu 17 Files.newInputStream on a disk file supports signed skip.
            if (pos<physical) check(input.skip(pos-physical)==pos-physical,
                    "This audio layout requires a seekable cache");
            else input.skipNBytes(pos-physical);
            physical = pos;
        }
        current = next++ & 3;
        starts[current] = pos;
        sizes[current] = input.read(pages[current]);
        if (sizes[current] <= 0) return false;
        physical += sizes[current];
        return true;
    }

    boolean more() throws IOException {
        return pos >= starts[current] && pos-starts[current] < sizes[current] || page();
    }

    int u8() throws IOException {
        spend(1);
        if (!more()) throw new EOFException("Truncated audio");
        return pages[current][(int)(pos++-starts[current])] & 255;
    }

    void read(byte[] b, int offset, int count) throws IOException {
        spend(count);
        while (count > 0) {
            if (!more()) throw new EOFException("Truncated packet");
            int index = (int)(pos-starts[current]);
            int n = Math.min(count,sizes[current]-index);
            System.arraycopy(pages[current], index, b, offset, n);
            offset += n;
            pos += n;
            count -= n;
        }
    }

    byte[] bytes(int n) throws IOException {
        check(n >= 0 && n <= 65536, "Oversized audio packet");
        byte[] b = new byte[n];
        read(b,0,n);
        return b;
    }

    String text(int n) throws IOException { return new String(bytes(n), StandardCharsets.ISO_8859_1); }
    long uint(int n) throws IOException {
        long x = 0;
        while (n-- > 0) x = x<<8 | u8();
        return x;
    }
    int word() throws IOException { return (int)uint(2); }
    long u32() throws IOException { return uint(4); }
    long le32() throws IOException { return Integer.reverseBytes((int)u32()) & 0xffffffffL; }
    int le16() throws IOException { return Short.reverseBytes((short)word()) & 65535; }
}
