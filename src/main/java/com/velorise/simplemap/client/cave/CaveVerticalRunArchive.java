package com.velorise.simplemap.client.cave;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Per-region 3D vertical-run cave archive (.scvr) compressed with Simple Map's
 * framed LZ4 codec. Allows projecting any arbitrary Top Y (including odd Y levels)
 * or FULL cave in ~1 ms without reopening Anvil .mca files.
 *
 * <p>Dedicated-server / multiplayer sessions without local .mca files never touch
 * this archive and continue using .scdat unchanged.</p>
 */
public final class CaveVerticalRunArchive {
    private static final int MAGIC = 0x53435652; // "SCVR"
    private static final byte VERSION = 1;
    private static final int PIXEL_COUNT = 512 * 512;
    private static final int MAX_RUNS_PER_COLUMN = 32;
    private static final int MAX_RAM_REGIONS = Runtime.getRuntime().maxMemory() <= (3L << 30) ? 24 : 48;

    public static final byte FLAG_PASSED_ROOF = 1;
    public static final byte FLAG_EXPOSED_SKY = 2;

    @FunctionalInterface
    public interface Lz4InputFactory {
        InputStream wrap(InputStream raw) throws IOException;
    }

    @FunctionalInterface
    public interface Lz4OutputFactory {
        OutputStream wrap(OutputStream raw) throws IOException;
    }

    private static final Map<String, Data> RAM_CACHE =
            new LinkedHashMap<String, Data>(32, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<String, Data> eldest) {
                    return size() > MAX_RAM_REGIONS;
                }
            };

    private CaveVerticalRunArchive() {
    }

    private static final int MAX_PAGE_BOUNDS_REGIONS = 512;

    private record BoundsKey(String dimension, int rx, int rz) {}

    private record PageBounds(short minY, short maxY, boolean hasCeiling, short[] pageMaxY) {
        boolean isPageEmptyAtLayer(int layerY, int pageX, int pageZ) {
            if (layerY == Integer.MIN_VALUE) return false;
            if (hasCeiling && layerY > 122) return false;
            int topY = Math.max(minY, Math.min(maxY, layerY));
            int minScanY = Math.max(minY, topY - 31);
            int idx = ((pageZ & 7) << 3) | (pageX & 7);
            return pageMaxY[idx] < minScanY;
        }
    }

    private static final ConcurrentHashMap<BoundsKey, PageBounds> PAGE_BOUNDS_CACHE =
            new ConcurrentHashMap<>();

    public static void clearRamCache() {
        synchronized (RAM_CACHE) {
            RAM_CACHE.clear();
        }
        PAGE_BOUNDS_CACHE.clear();
    }

    public static void recordPageBounds(String dimension, int rx, int rz, Data data) {
        if (data == null) return;
        String safeDim = (dimension == null || dimension.isBlank()) ? "minecraft:overworld" : dimension;
        if (PAGE_BOUNDS_CACHE.size() >= MAX_PAGE_BOUNDS_REGIONS) {
            PAGE_BOUNDS_CACHE.clear();
        }
        PAGE_BOUNDS_CACHE.put(new BoundsKey(safeDim, rx, rz), data.pageBounds);
    }

    public static boolean isPageKnownEmptyAtLayer(String dimension, int rx, int rz,
            int pageX, int pageZ, int layerY) {
        if (layerY == Integer.MIN_VALUE || PAGE_BOUNDS_CACHE.isEmpty()) return false;
        String safeDim = (dimension == null || dimension.isBlank()) ? "minecraft:overworld" : dimension;
        PageBounds bounds = PAGE_BOUNDS_CACHE.get(new BoundsKey(safeDim, rx, rz));
        return bounds != null && bounds.isPageEmptyAtLayer(layerY, pageX, pageZ);
    }

    public static File getArchiveFile(File regionBaseDir, int rx, int rz) {
        if (regionBaseDir == null) return null;
        return new File(new File(regionBaseDir, "vertical"), "r." + rx + "." + rz + ".scvr");
    }

    public static Data getFromRam(File scvrFile, long mcaMod, long mcaLen, int styleEpoch) {
        if (scvrFile == null) return null;
        String key = scvrFile.getPath();
        synchronized (RAM_CACHE) {
            Data cached = RAM_CACHE.get(key);
            if (cached != null && cached.matches(mcaMod, mcaLen, styleEpoch)) {
                return cached;
            }
            if (cached != null) {
                RAM_CACHE.remove(key);
            }
            return null;
        }
    }

    public static Data loadOrRead(File scvrFile, long mcaMod, long mcaLen, int styleEpoch,
            Lz4InputFactory lz4InputFactory) {
        Data ram = getFromRam(scvrFile, mcaMod, mcaLen, styleEpoch);
        if (ram != null) return ram;
        if (scvrFile == null || !scvrFile.isFile() || scvrFile.length() < 32L) return null;
        Data loaded = read(scvrFile, mcaMod, mcaLen, styleEpoch, lz4InputFactory);
        if (loaded != null) {
            putInRam(scvrFile, loaded);
        }
        return loaded;
    }

    public static void putInRam(File scvrFile, Data data) {
        if (scvrFile == null || data == null) return;
        String key = scvrFile.getPath();
        synchronized (RAM_CACHE) {
            RAM_CACHE.put(key, data);
        }
    }

    public static void putAndSave(File scvrFile, Data data, Lz4OutputFactory lz4OutputFactory) {
        if (scvrFile == null || data == null) return;
        putInRam(scvrFile, data);
        write(scvrFile, data, lz4OutputFactory);
    }

    private static Data read(File file, long expectedMcaMod, long expectedMcaLen,
            int expectedStyleEpoch, Lz4InputFactory lz4InputFactory) {
        try (BufferedInputStream bis = new BufferedInputStream(new FileInputStream(file), 32768);
             DataInputStream dis = new DataInputStream(lz4InputFactory.wrap(bis))) {
            if (dis.readInt() != MAGIC) return null;
            if (dis.readByte() != VERSION) return null;
            boolean hasCeiling = (dis.readByte() & 1) != 0;
            short minY = dis.readShort();
            short maxY = dis.readShort();
            long mcaMod = dis.readLong();
            long mcaLen = dis.readLong();
            int styleEpoch = dis.readInt();
            if (mcaMod != expectedMcaMod || mcaLen != expectedMcaLen || styleEpoch != expectedStyleEpoch) {
                return null;
            }

            int blockCount = dis.readUnsignedShort();
            List<String> blockPalette = new ArrayList<>(blockCount);
            for (int i = 0; i < blockCount; i++) {
                blockPalette.add(dis.readUTF());
            }
            int biomeCount = dis.readUnsignedShort();
            List<String> biomePalette = new ArrayList<>(biomeCount);
            for (int i = 0; i < biomeCount; i++) {
                biomePalette.add(dis.readUTF());
            }

            byte[] counts = new byte[PIXEL_COUNT];
            dis.readFully(counts);
            int[] offsets = new int[PIXEL_COUNT + 1];
            int totalRuns = 0;
            for (int i = 0; i < PIXEL_COUNT; i++) {
                offsets[i] = totalRuns;
                totalRuns += (counts[i] & 0xFF);
            }
            offsets[PIXEL_COUNT] = totalRuns;
            if (totalRuns < 0 || totalRuns > PIXEL_COUNT * MAX_RUNS_PER_COLUMN) return null;

            short[] floorY = new short[totalRuns];
            short[] openTopY = new short[totalRuns];
            int[] rawColor = new int[totalRuns];
            byte[] kind = new byte[totalRuns];
            byte[] blockLight = new byte[totalRuns];
            byte[] skyLight = new byte[totalRuns];
            byte[] flags = new byte[totalRuns];
            short[] blockIdx = new short[totalRuns];
            byte[] biomeIdx = new byte[totalRuns];

            for (int i = 0; i < totalRuns; i++) floorY[i] = dis.readShort();
            for (int i = 0; i < totalRuns; i++) openTopY[i] = dis.readShort();
            for (int i = 0; i < totalRuns; i++) rawColor[i] = dis.readInt();
            dis.readFully(kind);
            dis.readFully(blockLight);
            dis.readFully(skyLight);
            dis.readFully(flags);
            for (int i = 0; i < totalRuns; i++) blockIdx[i] = dis.readShort();
            dis.readFully(biomeIdx);

            return new Data(mcaMod, mcaLen, styleEpoch, minY, maxY, hasCeiling,
                    blockPalette, biomePalette, offsets,
                    floorY, openTopY, rawColor, kind, blockLight, skyLight, flags, blockIdx, biomeIdx);
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static void write(File file, Data data, Lz4OutputFactory lz4OutputFactory) {
        File parent = file.getParentFile();
        if (parent != null && !parent.exists()) {
            parent.mkdirs();
        }
        File temp = new File(parent, file.getName() + ".tmp." + Thread.currentThread().getId());
        try {
            try (BufferedOutputStream bos = new BufferedOutputStream(new FileOutputStream(temp), 32768);
                 DataOutputStream dos = new DataOutputStream(lz4OutputFactory.wrap(bos))) {
                dos.writeInt(MAGIC);
                dos.writeByte(VERSION);
                dos.writeByte(data.hasCeiling ? 1 : 0);
                dos.writeShort(data.minY);
                dos.writeShort(data.maxY);
                dos.writeLong(data.mcaMod);
                dos.writeLong(data.mcaLen);
                dos.writeInt(data.styleEpoch);

                int blockCount = Math.min(65535, data.blockPalette.size());
                dos.writeShort(blockCount);
                for (int i = 0; i < blockCount; i++) {
                    dos.writeUTF(data.blockPalette.get(i));
                }
                int biomeCount = Math.min(65535, data.biomePalette.size());
                dos.writeShort(biomeCount);
                for (int i = 0; i < biomeCount; i++) {
                    dos.writeUTF(data.biomePalette.get(i));
                }

                byte[] counts = new byte[PIXEL_COUNT];
                for (int i = 0; i < PIXEL_COUNT; i++) {
                    counts[i] = (byte) Math.min(255, data.offsets[i + 1] - data.offsets[i]);
                }
                dos.write(counts);

                int totalRuns = data.floorY.length;
                for (int i = 0; i < totalRuns; i++) dos.writeShort(data.floorY[i]);
                for (int i = 0; i < totalRuns; i++) dos.writeShort(data.openTopY[i]);
                for (int i = 0; i < totalRuns; i++) dos.writeInt(data.rawColor[i]);
                dos.write(data.kind);
                dos.write(data.blockLight);
                dos.write(data.skyLight);
                dos.write(data.flags);
                for (int i = 0; i < totalRuns; i++) dos.writeShort(data.blockIdx[i]);
                dos.write(data.biomeIdx);
            }
            Path src = temp.toPath();
            Path dst = file.toPath();
            try {
                Files.move(src, dst, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException ignored) {
                Files.move(src, dst, StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (Throwable ignored) {
            try {
                Files.deleteIfExists(temp.toPath());
            } catch (IOException ignored2) {
            }
        }
    }

    public static final class Data {
        final long mcaMod;
        final long mcaLen;
        final int styleEpoch;
        final short minY;
        final short maxY;
        final boolean hasCeiling;
        final List<String> blockPalette;
        final List<String> biomePalette;
        final int[] offsets;
        final short[] floorY;
        final short[] openTopY;
        final int[] rawColor;
        final byte[] kind;
        final byte[] blockLight;
        final byte[] skyLight;
        final byte[] flags;
        final short[] blockIdx;
        final byte[] biomeIdx;
        final PageBounds pageBounds;

        Data(long mcaMod, long mcaLen, int styleEpoch, short minY, short maxY, boolean hasCeiling,
                List<String> blockPalette, List<String> biomePalette, int[] offsets,
                short[] floorY, short[] openTopY, int[] rawColor, byte[] kind,
                byte[] blockLight, byte[] skyLight, byte[] flags,
                short[] blockIdx, byte[] biomeIdx) {
            this.mcaMod = mcaMod;
            this.mcaLen = mcaLen;
            this.styleEpoch = styleEpoch;
            this.minY = minY;
            this.maxY = maxY;
            this.hasCeiling = hasCeiling;
            this.blockPalette = blockPalette;
            this.biomePalette = biomePalette;
            this.offsets = offsets;
            this.floorY = floorY;
            this.openTopY = openTopY;
            this.rawColor = rawColor;
            this.kind = kind;
            this.blockLight = blockLight;
            this.skyLight = skyLight;
            this.flags = flags;
            this.blockIdx = blockIdx;
            this.biomeIdx = biomeIdx;

            short[] pageMaxY = new short[64];
            Arrays.fill(pageMaxY, Short.MIN_VALUE);
            for (int p = 0; p < PIXEL_COUNT; p++) {
                int start = offsets[p];
                int end = offsets[p + 1];
                if (start >= end) continue;
                int x = p & 511;
                int z = p >>> 9;
                int pageIdx = ((z >>> 6) << 3) | (x >>> 6);
                int curMax = pageMaxY[pageIdx];
                for (int i = start; i < end; i++) {
                    int runTopY = (kind[i] == 2) ? openTopY[i] : floorY[i];
                    if (runTopY > curMax) {
                        curMax = runTopY;
                    }
                }
                pageMaxY[pageIdx] = (short) curMax;
            }
            this.pageBounds = new PageBounds(minY, maxY, hasCeiling, pageMaxY);
        }

        public boolean matches(long expectedMcaMod, long expectedMcaLen, int expectedStyleEpoch) {
            return this.mcaMod == expectedMcaMod
                    && this.mcaLen == expectedMcaLen
                    && this.styleEpoch == expectedStyleEpoch;
        }

        public boolean project(int layerY, int worldMinY, int maxBuildY, boolean ceilingDim,
                short[] outHeights, int[] outRawColors, byte[] outKinds,
                byte[] outBlockLights, byte[] outSkyLights, short[] outBlockIds, byte[] outBiomeIds,
                List<String> outBlockPalette, List<String> outBiomePalette) {
            outBlockPalette.clear();
            outBlockPalette.addAll(this.blockPalette);
            outBiomePalette.clear();
            outBiomePalette.addAll(this.biomePalette);

            boolean isFull = (layerY == Integer.MIN_VALUE);
            int fullCeilingCap = ceilingDim ? Math.min(122, maxBuildY) : maxBuildY;
            int topY = Math.max(worldMinY, Math.min(maxBuildY, layerY));
            int minScanY = Math.max(worldMinY, topY - 31);
            boolean anyContent = false;
            short[] pageMax = isFull ? null : getOrComputeProjectPageMaxY();

            for (int pz = 0; pz < 8; pz++) {
                for (int px = 0; px < 8; px++) {
                    if (pageMax != null && pageMax[(pz << 3) | px] < minScanY) {
                        continue;
                    }
                    int baseZ = pz << 6;
                    int baseX = px << 6;
                    for (int dz = 0; dz < 64; dz++) {
                        int rowOffset = ((baseZ + dz) << 9) + baseX;
                        for (int dx = 0; dx < 64; dx++) {
                            int p = rowOffset + dx;
                            int start = offsets[p];
                            int end = offsets[p + 1];
                            if (start >= end) continue;
                int chosen = -1;
                if (isFull) {
                    for (int i = start; i < end; i++) {
                        if (ceilingDim && floorY[i] > fullCeilingCap) continue;
                        if (ceilingDim || (flags[i] & FLAG_PASSED_ROOF) != 0) {
                            chosen = i;
                            break;
                        }
                    }
                } else {
                    int waterMinFloorY = Math.max(worldMinY, minScanY - 48);
                    for (int i = start; i < end; i++) {
                        int fy = floorY[i];
                        if (fy > topY) continue;
                        boolean isWaterRun = (kind[i] == 2);
                        if (isWaterRun) {
                            int waterTopY = openTopY[i];
                            boolean surfaceInSlice = waterTopY >= minScanY && waterTopY <= topY;
                            boolean openSkyWaterCrossesTop = (flags[i] & FLAG_EXPOSED_SKY) != 0
                                    && waterTopY >= topY && fy >= waterMinFloorY;
                            if (surfaceInSlice || openSkyWaterCrossesTop) {
                                chosen = i;
                                break;
                            }
                            if (waterTopY < minScanY) {
                                break;
                            }
                            continue;
                        }
                        if (fy < minScanY) {
                            break;
                        }
                        int oy = openTopY[i];
                        // Accept floors with an open cave cavity below or at topY.
                        if (oy >= fy) {
                            chosen = i;
                            break;
                        }
                    }
                }
                if (chosen >= 0) {
                    outHeights[p] = floorY[chosen];
                    outRawColors[p] = rawColor[chosen];
                    outKinds[p] = kind[chosen];
                    outBlockLights[p] = blockLight[chosen];
                    outSkyLights[p] = isFull ? 0 : skyLight[chosen];
                    outBlockIds[p] = blockIdx[chosen];
                    outBiomeIds[p] = biomeIdx[chosen];
                    anyContent = true;
                }
                        }
                    }
                }
            }
            return anyContent;
        }

        private volatile short[] projectPageMaxY;

        private short[] getOrComputeProjectPageMaxY() {
            short[] cached = projectPageMaxY;
            if (cached != null) return cached;
            short[] computed = new short[64];
            Arrays.fill(computed, Short.MIN_VALUE);
            for (int p = 0; p < PIXEL_COUNT; p++) {
                int start = offsets[p];
                int end = offsets[p + 1];
                if (start >= end) continue;
                int pageIdx = ((p >>> 15) << 3) | ((p & 511) >>> 6);
                int curMax = computed[pageIdx];
                for (int i = start; i < end; i++) {
                    int runTopY = (kind[i] == 2) ? openTopY[i] : floorY[i];
                    if (runTopY > curMax) {
                        curMax = runTopY;
                    }
                }
                computed[pageIdx] = (short) curMax;
            }
            projectPageMaxY = computed;
            return computed;
        }
    }

    public static final class Builder {
        private final int[] head = new int[PIXEL_COUNT];
        private final byte[] colCount = new byte[PIXEL_COUNT];
        private int[] next;
        private short[] floorY;
        private short[] openTopY;
        private int[] rawColor;
        private byte[] kind;
        private byte[] blockLight;
        private byte[] skyLight;
        private byte[] flags;
        private short[] blockIdx;
        private byte[] biomeIdx;
        private int size;

        public Builder() {
            Arrays.fill(head, -1);
            int cap = 1 << 18; // 262,144 initial capacity (~1 run/col)
            this.next = new int[cap];
            this.floorY = new short[cap];
            this.openTopY = new short[cap];
            this.rawColor = new int[cap];
            this.kind = new byte[cap];
            this.blockLight = new byte[cap];
            this.skyLight = new byte[cap];
            this.flags = new byte[cap];
            this.blockIdx = new short[cap];
            this.biomeIdx = new byte[cap];
        }

        public void addRun(int regIdx, int fy, int oy, int color, byte k,
                byte bLight, byte sLight, byte flg, short blk, byte bio) {
            int count = colCount[regIdx] & 0xFF;
            if (count >= MAX_RUNS_PER_COLUMN) return;
            if (size >= next.length) {
                grow();
            }
            int idx = size++;
            next[idx] = head[regIdx];
            head[regIdx] = idx;
            colCount[regIdx] = (byte) (count + 1);
            floorY[idx] = (short) fy;
            openTopY[idx] = (short) oy;
            rawColor[idx] = color;
            kind[idx] = k;
            blockLight[idx] = bLight;
            skyLight[idx] = sLight;
            flags[idx] = flg;
            blockIdx[idx] = blk;
            biomeIdx[idx] = bio;
        }

        public int size() {
            return size;
        }

        private void grow() {
            int newCap = next.length + (next.length >> 1);
            next = Arrays.copyOf(next, newCap);
            floorY = Arrays.copyOf(floorY, newCap);
            openTopY = Arrays.copyOf(openTopY, newCap);
            rawColor = Arrays.copyOf(rawColor, newCap);
            kind = Arrays.copyOf(kind, newCap);
            blockLight = Arrays.copyOf(blockLight, newCap);
            skyLight = Arrays.copyOf(skyLight, newCap);
            flags = Arrays.copyOf(flags, newCap);
            blockIdx = Arrays.copyOf(blockIdx, newCap);
            biomeIdx = Arrays.copyOf(biomeIdx, newCap);
        }

        public Data build(long mcaMod, long mcaLen, int styleEpoch, int minY, int maxY,
                boolean hasCeiling, List<String> blockPalette, List<String> biomePalette) {
            int[] offsets = new int[PIXEL_COUNT + 1];
            int total = 0;
            for (int p = 0; p < PIXEL_COUNT; p++) {
                offsets[p] = total;
                total += (colCount[p] & 0xFF);
            }
            offsets[PIXEL_COUNT] = total;

            short[] outFloorY = new short[total];
            short[] outOpenTopY = new short[total];
            int[] outRawColor = new int[total];
            byte[] outKind = new byte[total];
            byte[] outBlockLight = new byte[total];
            byte[] outSkyLight = new byte[total];
            byte[] outFlags = new byte[total];
            short[] outBlockIdx = new short[total];
            byte[] outBiomeIdx = new byte[total];

            // Reverse each column's linked list so runs are stored in descending floorY order.
            for (int p = 0; p < PIXEL_COUNT; p++) {
                int writePos = offsets[p + 1] - 1;
                for (int cur = head[p]; cur != -1; cur = next[cur]) {
                    outFloorY[writePos] = floorY[cur];
                    outOpenTopY[writePos] = openTopY[cur];
                    outRawColor[writePos] = rawColor[cur];
                    outKind[writePos] = kind[cur];
                    outBlockLight[writePos] = blockLight[cur];
                    outSkyLight[writePos] = skyLight[cur];
                    outFlags[writePos] = flags[cur];
                    outBlockIdx[writePos] = blockIdx[cur];
                    outBiomeIdx[writePos] = biomeIdx[cur];
                    writePos--;
                }
            }

            return new Data(mcaMod, mcaLen, styleEpoch, (short) minY, (short) maxY, hasCeiling,
                    new ArrayList<>(blockPalette), new ArrayList<>(biomePalette), offsets,
                    outFloorY, outOpenTopY, outRawColor, outKind,
                    outBlockLight, outSkyLight, outFlags, outBlockIdx, outBiomeIdx);
        }
    }
}
