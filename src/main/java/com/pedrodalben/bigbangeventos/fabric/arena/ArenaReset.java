package com.pedrodalben.bigbangeventos.fabric.arena;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayDeque;
import java.util.Comparator;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.TicketType;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.phys.AABB;

import static com.pedrodalben.bigbangeventos.fabric.BigBangEventosMod.LOGGER;

/** A renamed round journal is the durable work order. A restart replays the whole sweep. */
public final class ArenaReset {
    private static final TicketType<ChunkPos> TICKET = TicketType.create("bigbang_arena_reset",
            Comparator.comparingLong(ChunkPos::toLong));
    private static final int WINDOW = 16;
    private static final int PER_TICK = 4;
    private static final long BUDGET_NS = 4_000_000L;
    @FunctionalInterface
    public interface RestoreChunk {
        int restore(ServerLevel level, net.minecraft.world.level.chunk.LevelChunk chunk);
    }

    public record Layout(int minX, int minZ, int maxX, int maxZ, RestoreChunk restore) {
        public Layout {
            if (maxX < minX || maxZ < minZ) throw new IllegalArgumentException("Limites de arena inválidos.");
            java.util.Objects.requireNonNull(restore);
        }

        int width() { return maxX - minX + 1; }
        int total() { return width() * (maxZ - minZ + 1); }
        int x(int index) {
            int column = index % width();
            return minX + ((index / width()) % 2 == 0 ? column : width() - 1 - column);
        }
        int z(int index) { return minZ + index / width(); }
    }

    private final net.minecraft.resources.ResourceKey<net.minecraft.world.level.Level> dimension;
    private final Layout layout;
    private final java.util.function.Consumer<Entity> cleanup;

    ArenaReset(net.minecraft.resources.ResourceKey<net.minecraft.world.level.Level> dimension, Layout layout, java.util.function.Consumer<Entity> cleanup) {
        this.dimension = dimension;
        this.layout = layout;
        this.cleanup = cleanup;
    }

    private final ArrayDeque<ChunkPos> pending = new ArrayDeque<>();
    private Path marker;
    private int requested, completed, changed, waitTicks, retryTicks;

    static Path marker(Path state) {
        String name = state.getFileName().toString();
        return state.resolveSibling(name.endsWith(".json") ? name.substring(0, name.length() - 5) + ".reset" : name + ".reset");
    }

    static void endRound(Path state) throws IOException {
        if (Files.exists(marker(state))) throw new IOException("Regeneração anterior pendente");
        Files.move(state, marker(state), StandardCopyOption.ATOMIC_MOVE);
    }

    void begin(Path state) {
        marker = marker(state);
        requested = completed = changed = waitTicks = retryTicks = 0;
        LOGGER.info("Regeneração em {} iniciada: {} chunks", dimension.location(), layout.total());
    }

    boolean active() { return marker != null; }

    String status() {
        return "Regenerando a arena: " + completed + "/" + layout.total() + " chunks.";
    }

    void tick(ServerLevel level) {
        if (!active() || level == null || level.dimension() != dimension || !level.players().isEmpty()) return;
        if (retryTicks > 0) {
            retryTicks--;
            return;
        }
        try {
            var source = level.getChunkSource();
            while (requested < layout.total() && pending.size() < WINDOW) {
                var pos = new ChunkPos(layout.x(requested), layout.z(requested));
                source.addRegionTicket(TICKET, pos, 0, pos);
                pending.addLast(pos);
                requested++;
            }
            long start = System.nanoTime();
            for (int i = 0; i < PER_TICK && !pending.isEmpty(); i++) {
                var pos = pending.getFirst();
                var chunk = source.getChunkNow(pos.x, pos.z);
                if (chunk == null || !level.areEntitiesLoaded(pos.toLong())) {
                    if (++waitTicks > 1200) throw new IOException("Chunk indisponível: " + pos);
                    break;
                }
                waitTicks = 0;
                var area = new AABB(pos.getMinBlockX(), level.getMinBuildHeight(), pos.getMinBlockZ(),
                        pos.getMaxBlockX() + 1, level.getMaxBuildHeight(), pos.getMaxBlockZ() + 1);
                for (var entity : level.getEntities((Entity) null, area, e -> !(e instanceof Player))) remove(entity);
                changed += layout.restore().restore(level, chunk);
                source.removeRegionTicket(TICKET, pos, 0, pos);
                pending.removeFirst();
                completed++;
                if (System.nanoTime() - start >= BUDGET_NS) break;
            }
            if (completed == layout.total() && !level.noSave()) {
                for (var entity : level.getAllEntities()) remove(entity);
                level.save(null, true, false);
                Files.delete(marker);
                marker = null;
                LOGGER.info("Arena {} regenerada: {} chunks, {} blocos restaurados.", dimension.location(), completed, changed);
            }
        } catch (IOException | RuntimeException error) {
            LOGGER.error("Falha ao regenerar a arena ({}/{}). Nova tentativa em 10 s.", completed, layout.total(), error);
            waitTicks = 0;
            retryTicks = 200;
        }
    }

    private void remove(Entity entity) {
        if (entity instanceof Player || entity.isRemoved()) return;
        cleanup.accept(entity);
    }

    void stop(ServerLevel level) {
        if (level != null) {
            for (var pos : pending) level.getChunkSource().removeRegionTicket(TICKET, pos, 0, pos);
        }
        pending.clear();
        marker = null;
    }
}
