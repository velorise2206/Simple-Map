package com.velorise.simplemap.network;

import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.storage.LevelResource;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;

/** Server-safe persistent world UUID helper (zero client imports). */
public final class ServerWorldIdentityHelper {
    private static final Logger LOGGER = LogManager.getLogger();
    private static final String FILE_NAME = "simplemap_world_id.txt";
    private static final Pattern VALID_ID = Pattern.compile("[a-zA-Z0-9_-]{8,64}");
    private static final Map<Path, String> CACHE = new ConcurrentHashMap<>();

    private ServerWorldIdentityHelper() {
    }

    public static String sanitizeWorldUuid(String raw) {
        if (raw == null) return "";
        String trimmed = raw.trim();
        return VALID_ID.matcher(trimmed).matches() ? trimmed : "";
    }

    public static String getOrCreateWorldUuid(MinecraftServer server) {
        if (server == null) return "";
        try {
            Path idFile = server.getWorldPath(LevelResource.ROOT)
                    .resolve(FILE_NAME).toAbsolutePath().normalize();
            String cached = CACHE.get(idFile);
            if (cached != null && !cached.isEmpty()) return cached;

            synchronized (ServerWorldIdentityHelper.class) {
                cached = CACHE.get(idFile);
                if (cached != null && !cached.isEmpty()) return cached;

                if (Files.isRegularFile(idFile)) {
                    String existing = sanitizeWorldUuid(
                            Files.readString(idFile, StandardCharsets.UTF_8));
                    if (!existing.isEmpty()) {
                        CACHE.put(idFile, existing);
                        return existing;
                    }
                }

                String generated = UUID.randomUUID().toString();
                if (idFile.getParent() != null) {
                    Files.createDirectories(idFile.getParent());
                }
                Path temp = idFile.resolveSibling(idFile.getFileName() + ".tmp");
                Files.writeString(temp, generated, StandardCharsets.UTF_8);
                try {
                    Files.move(temp, idFile,
                            StandardCopyOption.ATOMIC_MOVE,
                            StandardCopyOption.REPLACE_EXISTING);
                } catch (AtomicMoveNotSupportedException ignored) {
                    Files.move(temp, idFile, StandardCopyOption.REPLACE_EXISTING);
                }
                CACHE.put(idFile, generated);
                return generated;
            }
        } catch (IOException exception) {
            LOGGER.warn("[SimpleMap] Could not read or persist server world UUID", exception);
            return "";
        }
    }
}
