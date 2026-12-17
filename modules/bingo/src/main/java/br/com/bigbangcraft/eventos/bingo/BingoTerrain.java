package br.com.bigbangcraft.eventos.bingo;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.HashMap;
import java.util.function.BiConsumer;
import java.util.Map;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerChunkEvents;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;

final class BingoTerrain {
    static final ResourceKey<Level> KEY = ResourceKey.create(Registries.DIMENSION,
            ResourceLocation.parse("bigbangcobbleevents:bingo"));
    private static final Block[] ORES = {Blocks.DIAMOND_ORE, Blocks.IRON_ORE, Blocks.COPPER_ORE,
            Blocks.GOLD_ORE, Blocks.REDSTONE_ORE, Blocks.LAPIS_ORE, Blocks.COAL_ORE, Blocks.EMERALD_ORE};
    private static final Map<BlockPos, BlockState> PLAZA = new HashMap<>();

    static void register() {
        try (var file = new BufferedReader(new InputStreamReader(
                BingoTerrain.class.getResourceAsStream("/bingo-spawn.csv"), StandardCharsets.UTF_8))) {
            for (String line : file.lines().toList()) {
                var cols = line.split(",");
                PLAZA.put(new BlockPos(Integer.parseInt(cols[0]), 65 + Integer.parseInt(cols[1]),
                        Integer.parseInt(cols[2])), BuiltInRegistries.BLOCK.getOptional(
                                ResourceLocation.parse(cols[3])).orElseThrow().defaultBlockState());
            }
        } catch (java.io.IOException e) {
            throw new IllegalStateException(e);
        }
        // A server restart must not leave depleted deposits permanently empty.
        ServerChunkEvents.CHUNK_LOAD.register((level, chunk) -> {
            if (level.dimension() != KEY) return;
            int x0 = chunk.getPos().getMinBlockX(), z0 = chunk.getPos().getMinBlockZ();
            for (int x=x0; x<x0+16; x++) for (int z=z0; z<z0+16; z++) {
                var ore = ore(x,z);
                if (ore == null) continue;
                var pos = new BlockPos(x,height(x,z),z);
                if (chunk.getBlockState(pos).isAir()) chunk.setBlockState(pos,ore.defaultBlockState(),false);
            }
        });
        ServerChunkEvents.CHUNK_GENERATE.register((level, chunk) -> {
            if (level.dimension() == KEY) generate(chunk.getPos(), (p, state) -> chunk.setBlockState(p, state, false));
        });
    }

    static boolean supports(Block block) {
        for (var ore : ORES) if (ore == block) return true;
        return false;
    }

    static boolean inside(int x, int z) {
        return x >= -250 && x < 250 && z >= -250 && z < 250;
    }

    static int height(int x, int z) {
        double scale = Math.clamp((Math.hypot(x,z) - 15) / 30, 0, 1);
        return Math.max(58,64 + (int) Math.round(scale * (3 * Math.sin(x * .094) + 3 * Math.cos(z * .075)
                + 2 * Math.sin((x - z) * .14))));
    }

    static Block ore(int x, int z) {
        if (Math.hypot(x,z) < 14 || !inside(x,z)) return null;
        int a = Math.floorMod(x, 24) - 12, b = Math.floorMod(z, 24) - 12;
        if (a * a + b * b > 10) return null;
        int index = Math.floorMod(Math.floorDiv(x,24) * 3 + Math.floorDiv(z,24) * 5, 8);
        return ORES[(index + Math.abs(a) + Math.abs(b) * 2) % ORES.length];
    }

    // The dimension JSON supplies bedrock at -64, stone up to 56 and air above.
    // Only the custom surface needs a buffer. Compare the entire vertical range,
    // including player-built structures above the pavilion and tunnels below it.
    private static final int FIRST = 57;
    private static final int LAST = 86;
    private final BlockState[] surface = new BlockState[(LAST - FIRST + 1) * 256];

    private int index(BlockPos p) {
        return (p.getY() - FIRST) * 256 + (p.getZ() & 15) * 16 + (p.getX() & 15);
    }

    int restore(ServerLevel level, LevelChunk chunk) {
        if (level.dimension() != KEY || chunk.getLevel() != level) throw new IllegalArgumentException("Dimensão inválida");
        var cp = chunk.getPos();
        Arrays.fill(surface, Blocks.AIR.defaultBlockState());
        generate(cp, (p, state) -> surface[index(p)] = state);
        var pos = new BlockPos.MutableBlockPos();
        int changes = 0;
        for (int section = 0; section < chunk.getSectionsCount(); section++) {
            var data = chunk.getSection(section);
            int bottom = chunk.getSectionYFromSectionIndex(section) * 16;
            if (bottom > LAST && data.hasOnlyAir()) continue;
            if (bottom > -64 && bottom + 15 < FIRST && !data.maybeHas(s -> !s.is(Blocks.STONE))) continue;
            for (int dy = 0; dy < 16; dy++) {
                int y = bottom + dy;
                var base = (y == -64 ? Blocks.BEDROCK : y < FIRST ? Blocks.STONE : Blocks.AIR).defaultBlockState();
                for (int z = 0; z < 16; z++) for (int x = 0; x < 16; x++) {
                    pos.set(cp.getMinBlockX() + x, y, cp.getMinBlockZ() + z);
                    var expected = y >= FIRST && y <= LAST ? surface[index(pos)] : base;
                    if (data.getBlockState(x, dy, z) == expected) continue;
                    if (!level.setBlock(pos, expected, Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE | Block.UPDATE_SUPPRESS_DROPS)
                            && level.getBlockState(pos) != expected)
                        throw new IllegalStateException("Falha ao restaurar " + pos);
                    changes++;
                }
            }
        }
        var box = new BoundingBox(cp.getMinBlockX(), level.getMinBuildHeight(), cp.getMinBlockZ(),
                cp.getMaxBlockX(), level.getMaxBuildHeight() - 1, cp.getMaxBlockZ());
        level.getBlockTicks().clearArea(box);
        level.getFluidTicks().clearArea(box);
        chunk.setUnsaved(true);
        return changes;
    }

    private static void generate(ChunkPos cp, BiConsumer<BlockPos, BlockState> place) {
        int startX = cp.getMinBlockX(), startZ = cp.getMinBlockZ();
        var pos = new BlockPos.MutableBlockPos();
        for (int x = startX; x < startX + 16; x++) for (int z = startZ; z < startZ + 16; z++) {
            if (!inside(x,z)) continue;
            int y = height(x,z);
            boolean edge = x == -250 || z == -250 || x == 249 || z == 249;
            boolean path = Math.abs(x) <= 2 || Math.abs(z) <= 2;
            int hash = (x * 73428767 ^ z * 912931) * 1777;
            Block ore = ore(x,z);
            var top = ore != null ? ore : path ? Blocks.DIRT_PATH : y <= 61 ? Blocks.SAND : Blocks.GRASS_BLOCK;
            for (int h = 57; h < y; h++)
                place.accept(pos.set(x,h,z), (h < y-2 || ore != null ? Blocks.STONE : Blocks.DIRT).defaultBlockState());
            place.accept(pos.set(x,y,z), top.defaultBlockState());
            for (int h = y+1; h <= 61; h++) place.accept(pos.set(x,h,z), Blocks.WATER.defaultBlockState());
            if (edge) {
                for (int h = y+1; h <= 86; h++) place.accept(pos.set(x,h,z),
                        (h < y+3 ? Blocks.MOSSY_STONE_BRICKS : Blocks.BARRIER).defaultBlockState());
            } else if (!path && y > 61 && ore == null && Math.hypot(x,z) > 15) {
                if (Math.floorMod(hash, 71) == 0 && (x & 15) >= 2 && (x & 15) <= 13 && (z & 15) >= 2 && (z & 15) <= 13) {
                    var leaves = (x > 0 ? Blocks.CHERRY_LEAVES : Blocks.OAK_LEAVES).defaultBlockState()
                            .setValue(LeavesBlock.PERSISTENT, true);
                    for (int i=-2; i<=2; i++) for (int j=-2; j<=2; j++) for (int h=3; h<=5; h++)
                        if (i*i+j*j+(h-3)*(h-3) <= 6) place.accept(pos.set(x+i,y+h,z+j), leaves);
                    for (int h=1; h<=4; h++) place.accept(pos.set(x,y+h,z),
                            (x > 0 ? Blocks.CHERRY_LOG : Blocks.OAK_LOG).defaultBlockState());
                } else if (Math.floorMod(hash, 9) == 0) {
                    place.accept(pos.set(x,y+1,z), (hash > 0 ? Blocks.POPPY : Blocks.DANDELION).defaultBlockState());
                }
            }
        }
        PLAZA.forEach((p, block) -> {
            if (cp.getMinBlockX() <= p.getX() && p.getX() <= cp.getMaxBlockX()
                    && cp.getMinBlockZ() <= p.getZ() && p.getZ() <= cp.getMaxBlockZ()) place.accept(p,block);
        });
    }
}
