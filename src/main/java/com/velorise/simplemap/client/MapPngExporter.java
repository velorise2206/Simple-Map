package com.velorise.simplemap.client;

import com.velorise.simplemap.client.cave.CaveMode;
import com.velorise.simplemap.client.cave.CaveTextureManager.CaveMapManager;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.BufferedOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.FilterOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import java.util.zip.CRC32;
import java.util.zip.Deflater;
import java.util.zip.DeflaterOutputStream;

/**
 * Streams explored surface or cave map bounds into a standard 32-bit RGBA PNG file
 * without requiring OpenGL readbacks or allocating full-map heap images.
 */
public final class MapPngExporter {
    private static final Logger LOGGER = LoggerFactory.getLogger("SimpleMap");
    private static final int MAX_EXPORT_DIMENSION = 8192;
    private static final DateTimeFormatter FILE_TIME_FMT =
            DateTimeFormatter.ofPattern("yyyy-MM-dd_HH-mm-ss", Locale.ROOT);
    private static final AtomicBoolean EXPORT_IN_PROGRESS = new AtomicBoolean(false);

    public enum ExportScope {
        SELECTION,
        VIEW,
        FULL
    }

    public record ExportPlan(
            ExportScope scope,
            boolean caveMode,
            int caveLayerY,
            String dimensionId,
            String worldId,
            int minBlockX,
            int maxBlockX,
            int minBlockZ,
            int maxBlockZ,
            int scaleDivisor,
            int outputWidth,
            int outputHeight,
            int regionCount) {
    }

    public record ExportResult(
            boolean success,
            boolean empty,
            Path outputFile,
            int width,
            int height,
            String errorMessage) {
    }

    private MapPngExporter() {
    }

    public static boolean isExportInProgress() {
        return EXPORT_IN_PROGRESS.get();
    }

    public static Path getExportsDirectory(Minecraft mc) {
        File base = mc != null && mc.gameDirectory != null ? mc.gameDirectory : new File(".");
        return base.toPath().resolve("simplemap").resolve("exports");
    }

    public static void openExportsFolder(Minecraft mc) {
        try {
            Path dir = getExportsDirectory(mc);
            Files.createDirectories(dir);
            File target = dir.toFile();
            String os = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
            if (os.contains("win")) {
                new ProcessBuilder("explorer.exe", target.getAbsolutePath()).start();
            } else if (os.contains("mac")) {
                new ProcessBuilder("open", target.getAbsolutePath()).start();
            } else {
                new ProcessBuilder("xdg-open", target.getAbsolutePath()).start();
            }
        } catch (Throwable t) {
            LOGGER.warn("Failed to open exports directory", t);
        }
    }

    public static ExportPlan buildPlan(Minecraft mc, ExportScope scope,
            boolean hasSelection, int selMinX, int selMaxX, int selMinZ, int selMaxZ,
            int viewMinX, int viewMaxX, int viewMinZ, int viewMaxZ) {
        MapManager manager = MapManager.getInstance();
        boolean caveActive = mc != null && CaveMode.isActive(mc);
        int layerY = caveActive
                ? (CaveMode.getCaveType(mc) == CaveMode.CaveType.LAYERED ? CaveMode.getSelectedTopY(mc) : Integer.MIN_VALUE)
                : Integer.MIN_VALUE;
        String dimId = manager.getCurrentDimensionResourceId();
        String worldId = manager.getCurrentWorldId();

        int minX;
        int maxX;
        int minZ;
        int maxZ;

        if (scope == ExportScope.SELECTION && hasSelection) {
            minX = Math.min(selMinX, selMaxX);
            maxX = Math.max(selMinX, selMaxX);
            minZ = Math.min(selMinZ, selMaxZ);
            maxZ = Math.max(selMinZ, selMaxZ);
        } else if (scope == ExportScope.FULL) {
            MapManager.KnownRegionBounds bounds = manager.knownRegionBounds();
            if (caveActive) {
                bounds = CaveMapManager.getInstance().expandBoundsWithLoadedCaveRegions(bounds);
            }
            if (bounds == null || bounds.empty()) {
                return null;
            }
            minX = bounds.minRegionX() * 512;
            maxX = bounds.maxRegionX() * 512 + 511;
            minZ = bounds.minRegionZ() * 512;
            maxZ = bounds.maxRegionZ() * 512 + 511;
        } else {
            minX = Math.min(viewMinX, viewMaxX);
            maxX = Math.max(viewMinX, viewMaxX);
            minZ = Math.min(viewMinZ, viewMaxZ);
            maxZ = Math.max(viewMinZ, viewMaxZ);
        }

        long rawWidth = Math.max(1L, (long) maxX - minX + 1L);
        long rawHeight = Math.max(1L, (long) maxZ - minZ + 1L);
        int divisor = (int) Math.max(1L,
                (Math.max(rawWidth, rawHeight) + MAX_EXPORT_DIMENSION - 1L) / MAX_EXPORT_DIMENSION);
        int outW = (int) Math.max(1L, (rawWidth + divisor - 1L) / divisor);
        int outH = (int) Math.max(1L, (rawHeight + divisor - 1L) / divisor);
        int minRx = Math.floorDiv(minX, 512);
        int maxRx = Math.floorDiv(maxX, 512);
        int minRz = Math.floorDiv(minZ, 512);
        int maxRz = Math.floorDiv(maxZ, 512);
        int regionCount = Math.max(1, (maxRx - minRx + 1) * (maxRz - minRz + 1));

        return new ExportPlan(scope, caveActive, layerY, dimId, worldId,
                minX, maxX, minZ, maxZ, divisor, outW, outH, regionCount);
    }

    public static CompletableFuture<ExportResult> exportAsync(Minecraft mc, ExportPlan plan,
            Consumer<ExportResult> onClientFinished) {
        if (mc == null || plan == null) {
            return CompletableFuture.completedFuture(
                    new ExportResult(false, true, null, 0, 0, "Invalid export bounds"));
        }
        if (!EXPORT_IN_PROGRESS.compareAndSet(false, true)) {
            return CompletableFuture.completedFuture(
                    new ExportResult(false, false, null, 0, 0, "Export already in progress"));
        }

        return CompletableFuture.supplyAsync(() -> {
            Path outputFile = null;
            try {
                Path exportDir = getExportsDirectory(mc);
                Files.createDirectories(exportDir);

                String dimSlug = sanitizeSlug(plan.dimensionId() == null ? "overworld"
                        : plan.dimensionId().replace(':', '_'));
                String modeSlug = plan.caveMode()
                        ? (plan.caveLayerY() == Integer.MIN_VALUE ? "cave_full" : "cave_y" + plan.caveLayerY())
                        : "surface";
                String worldSlug = sanitizeSlug(plan.worldId());
                if (worldSlug.length() > 28) worldSlug = worldSlug.substring(0, 28);
                String timestamp = FILE_TIME_FMT.format(LocalDateTime.now());
                String fileName = (worldSlug.isEmpty() ? "map" : worldSlug)
                        + "_" + dimSlug + "_" + modeSlug + "_" + timestamp + ".png";
                outputFile = exportDir.resolve(fileName);

                long writtenPixels = writeMapPng(mc, plan, outputFile);
                if (writtenPixels <= 0L) {
                    Files.deleteIfExists(outputFile);
                    return new ExportResult(false, true, null,
                            plan.outputWidth(), plan.outputHeight(), null);
                }
                return new ExportResult(true, false, outputFile,
                        plan.outputWidth(), plan.outputHeight(), null);
            } catch (Throwable t) {
                LOGGER.error("Failed to export SimpleMap PNG", t);
                if (outputFile != null) {
                    try {
                        Files.deleteIfExists(outputFile);
                    } catch (IOException ignored) {
                    }
                }
                return new ExportResult(false, false, null,
                        plan.outputWidth(), plan.outputHeight(),
                        t.getMessage() != null ? t.getMessage() : t.getClass().getSimpleName());
            } finally {
                EXPORT_IN_PROGRESS.set(false);
            }
        }, runnable -> {
            Thread thread = new Thread(runnable, "SimpleMap-PNG-Export");
            thread.setDaemon(true);
            thread.start();
        }).whenComplete((result, throwable) -> {
            ExportResult finalResult = result != null ? result
                    : new ExportResult(false, false, null, 0, 0,
                            throwable != null ? throwable.getMessage() : "Unknown error");
            mc.execute(() -> {
                if (mc.player != null) {
                    if (finalResult.success()) {
                        String rel = "simplemap/exports/" + finalResult.outputFile().getFileName();
                        //? if >=26.1 {
                        mc.player.sendSystemMessage(Component.translatable(
                                "gui.simplemap.export.success",
                                finalResult.width(), finalResult.height(), rel));
                        //?} else {
                        /*mc.player.displayClientMessage(Component.translatable(
                                "gui.simplemap.export.success",
                                finalResult.width(), finalResult.height(), rel), false);
                        *///?}
                    } else if (finalResult.empty()) {
                        //? if >=26.1 {
                        mc.player.sendSystemMessage(Component.translatable("gui.simplemap.export.empty"));
                        //?} else {
                        /*mc.player.displayClientMessage(Component.translatable("gui.simplemap.export.empty"), false);
                        *///?}
                    } else {
                        //? if >=26.1 {
                        mc.player.sendSystemMessage(Component.translatable(
                                "gui.simplemap.export.failed",
                                finalResult.errorMessage() == null ? "Unknown error" : finalResult.errorMessage()));
                        //?} else {
                        /*mc.player.displayClientMessage(Component.translatable(
                                "gui.simplemap.export.failed",
                                finalResult.errorMessage() == null ? "Unknown error" : finalResult.errorMessage()), false);
                        *///?}
                    }
                }
                if (onClientFinished != null) {
                    onClientFinished.accept(finalResult);
                }
            });
        });
    }

    private static long writeMapPng(Minecraft mc, ExportPlan plan, Path outputFile) throws IOException {
        int outW = plan.outputWidth();
        int outH = plan.outputHeight();
        int step = plan.scaleDivisor();
        int minRx = Math.floorDiv(plan.minBlockX(), 512);
        int maxRx = Math.floorDiv(plan.maxBlockX(), 512);
        int rxSpan = maxRx - minRx + 1;

        long nonEmptyPixels = 0L;
        byte[] scanline = new byte[1 + outW * 4];
        scanline[0] = 0; // Filter None

        MapManager manager = MapManager.getInstance();
        MapTextureManager surfaceTextures = MapTextureManager.getInstance();
        CaveMapManager caveManager = CaveMapManager.getInstance();

        int currentStripRz = Integer.MIN_VALUE;
        int[][] stripRegions = new int[rxSpan][];

        try (BufferedOutputStream fileOut = new BufferedOutputStream(new FileOutputStream(outputFile.toFile()), 65536)) {
            // PNG Signature
            fileOut.write(new byte[] { (byte) 137, 80, 78, 71, 13, 10, 26, 10 });

            // IHDR
            byte[] ihdr = new byte[13];
            putIntBE(ihdr, 0, outW);
            putIntBE(ihdr, 4, outH);
            ihdr[8] = 8; // bit depth
            ihdr[9] = 6; // color type RGBA
            ihdr[10] = 0;
            ihdr[11] = 0;
            ihdr[12] = 0;
            writeChunk(fileOut, "IHDR", ihdr, ihdr.length);

            IdatChunkOutputStream idatOut = new IdatChunkOutputStream(fileOut);
            Deflater deflater = new Deflater(6);
            try {
                DeflaterOutputStream zipOut = new DeflaterOutputStream(idatOut, deflater, 32768);
                for (int py = 0; py < outH; py++) {
                    int worldZ = plan.minBlockZ() + py * step;
                    int rz = Math.floorDiv(worldZ, 512);
                    if (rz != currentStripRz) {
                        currentStripRz = rz;
                        for (int i = 0; i < rxSpan; i++) {
                            int rx = minRx + i;
                            if (plan.caveMode()) {
                                stripRegions[i] = caveManager.renderRegionPixelsForExport(
                                        plan.caveLayerY(), rx, rz);
                            } else {
                                RegionDataStore.StoredRegion snap = manager.readRegionSnapshotForExport(rx, rz);
                                stripRegions[i] = snap == null ? null
                                        : surfaceTextures.colorizeRegionPixelsForExport(mc, snap);
                            }
                        }
                    }
                    int localZ = Math.floorMod(worldZ, 512);
                    int rowOffset = localZ * 512;

                    for (int px = 0; px < outW; px++) {
                        int worldX = plan.minBlockX() + px * step;
                        int rx = Math.floorDiv(worldX, 512);
                        int[] regionPixels = stripRegions[rx - minRx];
                        int abgr = 0;
                        if (regionPixels != null) {
                            abgr = regionPixels[rowOffset + Math.floorMod(worldX, 512)];
                        }
                        int outPos = 1 + px * 4;
                        if (abgr == 0) {
                            scanline[outPos] = 0;
                            scanline[outPos + 1] = 0;
                            scanline[outPos + 2] = 0;
                            scanline[outPos + 3] = 0;
                        } else {
                            // Input is ABGR: (A << 24) | (B << 16) | (G << 8) | R
                            scanline[outPos] = (byte) (abgr & 0xFF);
                            scanline[outPos + 1] = (byte) ((abgr >>> 8) & 0xFF);
                            scanline[outPos + 2] = (byte) ((abgr >>> 16) & 0xFF);
                            scanline[outPos + 3] = (byte) ((abgr >>> 24) & 0xFF);
                            nonEmptyPixels++;
                        }
                    }
                    zipOut.write(scanline);
                }
                zipOut.finish();
                zipOut.flush();
                idatOut.flushChunk();
            } finally {
                deflater.end();
            }

            // IEND
            writeChunk(fileOut, "IEND", new byte[0], 0);
            fileOut.flush();
        }

        return nonEmptyPixels;
    }

    private static String sanitizeSlug(String value) {
        if (value == null || value.isBlank()) return "";
        return value.replaceAll("[^a-zA-Z0-9._-]+", "_").replaceAll("^_+|_+$", "");
    }

    private static void putIntBE(byte[] buf, int offset, int value) {
        buf[offset] = (byte) (value >>> 24);
        buf[offset + 1] = (byte) (value >>> 16);
        buf[offset + 2] = (byte) (value >>> 8);
        buf[offset + 3] = (byte) value;
    }

    private static void writeChunk(OutputStream out, String type, byte[] data, int len) throws IOException {
        byte[] typeBytes = type.getBytes(StandardCharsets.US_ASCII);
        byte[] header = new byte[4];
        putIntBE(header, 0, len);
        out.write(header);
        out.write(typeBytes);
        if (len > 0) {
            out.write(data, 0, len);
        }
        CRC32 crc = new CRC32();
        crc.update(typeBytes);
        if (len > 0) {
            crc.update(data, 0, len);
        }
        putIntBE(header, 0, (int) crc.getValue());
        out.write(header);
    }

    private static final class IdatChunkOutputStream extends FilterOutputStream {
        private static final int CHUNK_CAP = 65536;
        private final byte[] buffer = new byte[CHUNK_CAP];
        private int count = 0;

        private IdatChunkOutputStream(OutputStream out) {
            super(out);
        }

        @Override
        public void write(int b) throws IOException {
            buffer[count++] = (byte) b;
            if (count >= CHUNK_CAP) {
                flushChunk();
            }
        }

        @Override
        public void write(byte[] b, int off, int len) throws IOException {
            int remaining = len;
            int srcPos = off;
            while (remaining > 0) {
                int space = CHUNK_CAP - count;
                int copy = Math.min(space, remaining);
                System.arraycopy(b, srcPos, buffer, count, copy);
                count += copy;
                srcPos += copy;
                remaining -= copy;
                if (count >= CHUNK_CAP) {
                    flushChunk();
                }
            }
        }

        private void flushChunk() throws IOException {
            if (count > 0) {
                writeChunk(out, "IDAT", buffer, count);
                count = 0;
            }
        }
    }
}
