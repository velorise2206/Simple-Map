package com.velorise.simplemap.client;

import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.PushbackInputStream;
import java.util.Arrays;
import java.util.zip.GZIPInputStream;

/**
 * Shared framed LZ4 codec ("SCLZ" magic + 64 KiB blocks) used across
 * Surface (.smdat), LOD branch disk cache (SLOD), and Cave caches.
 * Reads transparently auto-detect legacy GZIP streams for full backwards compatibility.
 */
public final class SimpleMapLz4Codec {
    public static final int LZ4_BLOCK_SIZE = 65536;
    private static final int LZ4_HASH_BITS = 12;
    private static final int LZ4_MIN_MATCH = 4;
    private static final int LZ4_MFLIMIT = 12;
    private static final int LZ4_LAST_LITERALS = 5;

    private static final int MAGIC_0 = 0x53; // 'S'
    private static final int MAGIC_1 = 0x43; // 'C'
    private static final int MAGIC_2 = 0x4C; // 'L'
    private static final int MAGIC_3 = 0x5A; // 'Z'

    private static final ThreadLocal<Scratch> THREAD_SCRATCH = ThreadLocal.withInitial(Scratch::new);

    private static final class Scratch {
        final byte[] rawBuf = new byte[LZ4_BLOCK_SIZE];
        final byte[] compBuf = new byte[LZ4_BLOCK_SIZE];
        final int[] hashTable = new int[1 << LZ4_HASH_BITS];
        boolean inUse;
    }

    private SimpleMapLz4Codec() {
    }

    private static Scratch acquireScratch() {
        Scratch s = THREAD_SCRATCH.get();
        if (!s.inUse) {
            s.inUse = true;
            return s;
        }
        Scratch fresh = new Scratch();
        fresh.inUse = true;
        return fresh;
    }

    private static void releaseScratch(Scratch s) {
        if (s != null) {
            s.inUse = false;
        }
    }

    /** Wraps an OutputStream with framed LZ4 ("SCLZ" magic). */
    public static OutputStream openLz4Output(OutputStream out) {
        Scratch s = acquireScratch();
        return new Lz4ChunkOutputStream(out, s);
    }

    /**
     * Auto-detecting compressed InputStream: reads "SCLZ" framed LZ4 directly,
     * and transparently falls back to GZIPInputStream for legacy files.
     */
    public static InputStream openAutoInput(InputStream in) throws IOException {
        PushbackInputStream pb = new PushbackInputStream(in, 4);
        byte[] header = new byte[4];
        int n = 0;
        while (n < 4) {
            int r = pb.read(header, n, 4 - n);
            if (r < 0) break;
            n += r;
        }
        if (n == 4
                && (header[0] & 0xFF) == MAGIC_0
                && (header[1] & 0xFF) == MAGIC_1
                && (header[2] & 0xFF) == MAGIC_2
                && (header[3] & 0xFF) == MAGIC_3) {
            Scratch s = acquireScratch();
            return new Lz4ChunkInputStream(pb, s);
        }
        if (n > 0) {
            pb.unread(header, 0, n);
        }
        return new GZIPInputStream(pb, 32 * 1024);
    }

    private static int lz4CompressBlock(byte[] src, int srcLen, byte[] dst, int[] hashTable) {
        if (srcLen <= LZ4_MFLIMIT) return -1;
        Arrays.fill(hashTable, -1);
        int anchor = 0;
        int sOff = 0;
        int dOff = 0;
        int mfLimit = srcLen - LZ4_MFLIMIT;
        int matchLimit = srcLen - LZ4_LAST_LITERALS;
        int maxDst = srcLen - 1;

        while (sOff < mfLimit) {
            int seq = (src[sOff] & 0xFF)
                    | ((src[sOff + 1] & 0xFF) << 8)
                    | ((src[sOff + 2] & 0xFF) << 16)
                    | ((src[sOff + 3] & 0xFF) << 24);
            int h = (seq * 0x9E3779B1) >>> (32 - LZ4_HASH_BITS);
            int ref = hashTable[h];
            hashTable[h] = sOff;
            int offset = sOff - ref;
            if (ref >= 0 && offset > 0 && offset <= 65535
                    && src[ref] == src[sOff]
                    && src[ref + 1] == src[sOff + 1]
                    && src[ref + 2] == src[sOff + 2]
                    && src[ref + 3] == src[sOff + 3]) {
                int matchLen = LZ4_MIN_MATCH;
                while (sOff + matchLen < matchLimit && src[ref + matchLen] == src[sOff + matchLen]) {
                    matchLen++;
                }
                int litLen = sOff - anchor;
                int mlCode = matchLen - LZ4_MIN_MATCH;
                int needed = 1 + (litLen >= 15 ? ((litLen - 15) / 255 + 1) : 0)
                        + litLen + 2
                        + (mlCode >= 15 ? ((mlCode - 15) / 255 + 1) : 0);
                if (dOff + needed >= maxDst) return -1;

                dst[dOff++] = (byte) ((Math.min(litLen, 15) << 4) | Math.min(mlCode, 15));
                if (litLen >= 15) {
                    int rem = litLen - 15;
                    while (rem >= 255) {
                        dst[dOff++] = (byte) 255;
                        rem -= 255;
                    }
                    dst[dOff++] = (byte) rem;
                }
                if (litLen > 0) {
                    System.arraycopy(src, anchor, dst, dOff, litLen);
                    dOff += litLen;
                }
                dst[dOff++] = (byte) (offset & 0xFF);
                dst[dOff++] = (byte) ((offset >>> 8) & 0xFF);
                if (mlCode >= 15) {
                    int rem = mlCode - 15;
                    while (rem >= 255) {
                        dst[dOff++] = (byte) 255;
                        rem -= 255;
                    }
                    dst[dOff++] = (byte) rem;
                }
                sOff += matchLen;
                anchor = sOff;
            } else {
                sOff++;
            }
        }

        int lastLit = srcLen - anchor;
        int needed = 1 + (lastLit >= 15 ? ((lastLit - 15) / 255 + 1) : 0) + lastLit;
        if (dOff + needed >= maxDst) return -1;
        dst[dOff++] = (byte) (Math.min(lastLit, 15) << 4);
        if (lastLit >= 15) {
            int rem = lastLit - 15;
            while (rem >= 255) {
                dst[dOff++] = (byte) 255;
                rem -= 255;
            }
            dst[dOff++] = (byte) rem;
        }
        if (lastLit > 0) {
            System.arraycopy(src, anchor, dst, dOff, lastLit);
            dOff += lastLit;
        }
        return dOff;
    }

    private static void lz4DecompressBlock(byte[] src, int srcLen, byte[] dst, int expectedLen) throws IOException {
        int sOff = 0;
        int dOff = 0;
        while (sOff < srcLen) {
            int token = src[sOff++] & 0xFF;
            int litLen = token >>> 4;
            if (litLen == 15) {
                int b;
                while (true) {
                    if (sOff >= srcLen) throw new IOException("Truncated LZ4 literal length");
                    b = src[sOff++] & 0xFF;
                    litLen += b;
                    if (b != 255) break;
                }
            }
            if (sOff + litLen > srcLen || dOff + litLen > expectedLen) {
                throw new IOException("Corrupt LZ4 literal block");
            }
            if (litLen > 0) {
                System.arraycopy(src, sOff, dst, dOff, litLen);
                sOff += litLen;
                dOff += litLen;
            }
            if (sOff >= srcLen) break;
            if (sOff + 2 > srcLen) throw new IOException("Truncated LZ4 offset");
            int offset = (src[sOff++] & 0xFF) | ((src[sOff++] & 0xFF) << 8);
            if (offset <= 0 || offset > dOff) {
                throw new IOException("Invalid LZ4 offset: " + offset);
            }
            int matchLen = (token & 0x0F) + LZ4_MIN_MATCH;
            if ((token & 0x0F) == 15) {
                int b;
                while (true) {
                    if (sOff >= srcLen) throw new IOException("Truncated LZ4 match length");
                    b = src[sOff++] & 0xFF;
                    matchLen += b;
                    if (b != 255) break;
                }
            }
            if (dOff + matchLen > expectedLen) {
                throw new IOException("Corrupt LZ4 match length");
            }
            int matchPos = dOff - offset;
            for (int i = 0; i < matchLen; i++) {
                dst[dOff++] = dst[matchPos++];
            }
        }
        if (dOff != expectedLen) {
            throw new IOException("LZ4 decoded size mismatch: " + dOff + " != " + expectedLen);
        }
    }

    private static final class Lz4ChunkOutputStream extends OutputStream {
        private final OutputStream out;
        private final Scratch scratch;
        private int pos;
        private boolean headerWritten;
        private boolean closed;

        Lz4ChunkOutputStream(OutputStream out, Scratch scratch) {
            this.out = out;
            this.scratch = scratch;
        }

        private void ensureHeader() throws IOException {
            if (!headerWritten) {
                headerWritten = true;
                out.write(MAGIC_0);
                out.write(MAGIC_1);
                out.write(MAGIC_2);
                out.write(MAGIC_3);
            }
        }

        private void writeIntBE(int v) throws IOException {
            out.write((v >>> 24) & 0xFF);
            out.write((v >>> 16) & 0xFF);
            out.write((v >>> 8) & 0xFF);
            out.write(v & 0xFF);
        }

        private void flushBlock() throws IOException {
            if (pos <= 0) return;
            ensureHeader();
            int cLen = lz4CompressBlock(scratch.rawBuf, pos, scratch.compBuf, scratch.hashTable);
            if (cLen > 0 && cLen < pos) {
                writeIntBE(cLen);
                writeIntBE(pos);
                out.write(scratch.compBuf, 0, cLen);
            } else {
                writeIntBE(-pos);
                out.write(scratch.rawBuf, 0, pos);
            }
            pos = 0;
        }

        @Override
        public void write(int b) throws IOException {
            if (pos >= LZ4_BLOCK_SIZE) flushBlock();
            scratch.rawBuf[pos++] = (byte) b;
        }

        @Override
        public void write(byte[] b, int off, int len) throws IOException {
            while (len > 0) {
                int space = LZ4_BLOCK_SIZE - pos;
                if (space == 0) {
                    flushBlock();
                    space = LZ4_BLOCK_SIZE;
                }
                int copy = Math.min(space, len);
                System.arraycopy(b, off, scratch.rawBuf, pos, copy);
                pos += copy;
                off += copy;
                len -= copy;
            }
        }

        @Override
        public void flush() throws IOException {
            flushBlock();
            out.flush();
        }

        @Override
        public void close() throws IOException {
            if (closed) return;
            closed = true;
            try {
                ensureHeader();
                flushBlock();
                writeIntBE(0);
                out.flush();
            } finally {
                releaseScratch(scratch);
                out.close();
            }
        }
    }

    private static final class Lz4ChunkInputStream extends InputStream {
        private final InputStream in;
        private final Scratch scratch;
        private int pos;
        private int limit;
        private boolean eof;
        private boolean closed;

        Lz4ChunkInputStream(InputStream in, Scratch scratch) {
            this.in = in;
            this.scratch = scratch;
        }

        private int readIntBE() throws IOException {
            int b0 = in.read();
            int b1 = in.read();
            int b2 = in.read();
            int b3 = in.read();
            if ((b0 | b1 | b2 | b3) < 0) throw new EOFException("Unexpected EOF in LZ4 stream");
            return (b0 << 24) | (b1 << 16) | (b2 << 8) | b3;
        }

        private void readFully(byte[] dst, int len) throws IOException {
            int off = 0;
            while (off < len) {
                int r = in.read(dst, off, len - off);
                if (r < 0) throw new EOFException("Truncated LZ4 chunk");
                off += r;
            }
        }

        private boolean refill() throws IOException {
            if (eof) return false;
            int header = readIntBE();
            if (header == 0) {
                eof = true;
                return false;
            }
            if (header < 0) {
                int rawLen = -header;
                if (rawLen <= 0 || rawLen > LZ4_BLOCK_SIZE) {
                    throw new IOException("Invalid raw LZ4 block size: " + rawLen);
                }
                readFully(scratch.rawBuf, rawLen);
                pos = 0;
                limit = rawLen;
                return true;
            }
            int compLen = header;
            int rawLen = readIntBE();
            if (compLen <= 0 || compLen > LZ4_BLOCK_SIZE || rawLen <= 0 || rawLen > LZ4_BLOCK_SIZE) {
                throw new IOException("Invalid compressed LZ4 block header");
            }
            readFully(scratch.compBuf, compLen);
            lz4DecompressBlock(scratch.compBuf, compLen, scratch.rawBuf, rawLen);
            pos = 0;
            limit = rawLen;
            return true;
        }

        @Override
        public int read() throws IOException {
            if (pos >= limit && !refill()) return -1;
            return scratch.rawBuf[pos++] & 0xFF;
        }

        @Override
        public int read(byte[] b, int off, int len) throws IOException {
            if (len <= 0) return 0;
            if (pos >= limit && !refill()) return -1;
            int avail = Math.min(len, limit - pos);
            System.arraycopy(scratch.rawBuf, pos, b, off, avail);
            pos += avail;
            return avail;
        }

        @Override
        public void close() throws IOException {
            if (closed) return;
            closed = true;
            try {
                in.close();
            } finally {
                releaseScratch(scratch);
            }
        }
    }
}
