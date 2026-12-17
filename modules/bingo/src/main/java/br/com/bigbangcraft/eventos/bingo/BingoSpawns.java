package br.com.bigbangcraft.eventos.bingo;

import com.pedrodalben.bigbangeventos.fabric.arena.EventArena;

import com.cobblemon.mod.common.api.events.CobblemonEvents;
import com.cobblemon.mod.common.api.pokemon.PokemonProperties;
import com.cobblemon.mod.common.api.pokemon.PokemonSpecies;
import com.cobblemon.mod.common.entity.pokemon.PokemonEntity;
import com.cobblemon.mod.common.pokemon.Species;
import java.util.ArrayList;
import java.util.List;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerEntityEvents;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.levelgen.Heightmap;

import static br.com.bigbangcraft.eventos.bingo.BingoTerrain.KEY;

final class BingoSpawns {
    private record Pool(int index, List<String> ids) {}
    private List<Pool> targets = List.of();
    private List<String> ambient = List.of();
    private static boolean legends;
    private int pulse;

    static boolean prohibited(PokemonEntity p) {
        return !legends && p.getPokemon().isWild() && (p.getPokemon().isLegendary() || p.getPokemon().isMythical());
    }

    void register() {
        CobblemonEvents.ENTITY_SPAWN.subscribe(event -> {
            if (event.getEntity() instanceof PokemonEntity p && p.level().dimension() == KEY) event.cancel();
        });
        ServerEntityEvents.ENTITY_LOAD.register((entity, level) -> {
            if (level.dimension() == KEY && entity instanceof PokemonEntity p && prohibited(p)) p.discard();
        });
    }

    private boolean allowed(Species species, boolean allow) {
        return species != null && species.getImplemented() && (allow ||
                !species.getLabels().contains("legendary") && !species.getLabels().contains("mythical"));
    }

    private String species(String name, boolean allow) {
        String id = name.contains(":") ? name : "cobblemon:" + name;
        if (!allowed(PokemonSpecies.getByIdentifier(ResourceLocation.parse(id)), allow))
            throw new IllegalArgumentException("Espécie indisponível ou bloqueada no bingo: " + id);
        return id;
    }

    void configure(BingoRound round) {
        var rules = round.rules();
        boolean enabled = rules.allowLegendaries();
        var pools = new ArrayList<Pool>();
        var base = rules.ambient().stream().map(n -> species(n, enabled)).toList();
        for (int i=0; i<round.config().missions().size(); i++) {
            var mission = round.config().missions().get(i);
            if (mission.kind() == BingoConfig.Kind.MINE) continue;
            var ids = mission.kind() == BingoConfig.Kind.CAPTURE_SPECIES
                    ? List.of(species(mission.target(), enabled))
                    : PokemonSpecies.getSpecies().stream().filter(s -> allowed(s,enabled))
                            .filter(s -> s.getPrimaryType().getName().equalsIgnoreCase(mission.target())
                                    || s.getSecondaryType()!=null && s.getSecondaryType().getName().equalsIgnoreCase(mission.target()))
                            .map(s -> s.getResourceIdentifier().toString()).toList();
            if (ids.isEmpty()) throw new IllegalArgumentException("Sem candidatos: " + mission.target());
            pools.add(new Pool(i,ids));
        }
        targets = pools;
        ambient = base;
        legends = enabled;
        pulse = 0;
    }

    void tick(ServerLevel level, BingoRound round) {
        var rules = round.rules();
        if (pulse++ % rules.spawnIntervalSeconds() != 0) return;
        var random = level.random;
        for (var player : level.players()) {
            if (!EventArena.inRun(player)) continue;
            var progress = round.cards().get(player.getUUID());
            if (progress == null || level.getEntitiesOfClass(PokemonEntity.class,
                    player.getBoundingBox().inflate(35), e -> e.getPokemon().isWild()).size() >= rules.nearbyLimit()) continue;
            var pending = targets.stream().filter(pool -> progress[pool.index] <
                    round.config().missions().get(pool.index).count()).toList();
            var ids = !pending.isEmpty() && random.nextInt(100) < rules.targetPercent()
                    ? pending.get(random.nextInt(pending.size())).ids : ambient;
            var name = ids.get(random.nextInt(ids.size()));
            for (int attempt=0; attempt<8; attempt++) {
                int x = player.getBlockX()+random.nextInt(41)-20, z = player.getBlockZ()+random.nextInt(41)-20;
                if (!BingoTerrain.inside(x,z) || Math.hypot(x,z)<12 || !level.hasChunkAt(new BlockPos(x,64,z))) continue;
                int y = level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES,x,z);
                if (y < 62 || !level.getFluidState(new BlockPos(x,y-1,z)).isEmpty()) continue;
                var entity = PokemonProperties.Companion.parse("species=" + name + " level=5").createEntity(level,null);
                if (!legends && (entity.getPokemon().isLegendary() || entity.getPokemon().isMythical())) break;
                entity.moveTo(x+.5,y,z+.5,random.nextFloat()*360,0);
                if (!level.noCollision(entity,entity.getBoundingBox())) continue;
                level.addFreshEntity(entity);
                break;
            }
        }
    }

    void clear(ServerLevel level) {
        legends = false;
        if (level == null) return;
        for (var entity : level.getAllEntities()) {
            if (entity instanceof PokemonEntity p && p.getPokemon().isWild() && !p.isBusy()) p.discard();
        }
    }
}
