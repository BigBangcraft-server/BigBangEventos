package br.com.bigbangcraft.eventos.bingo;

import com.pedrodalben.bigbangeventos.fabric.arena.EventArena;

import com.pedrodalben.bigbangeventos.fabric.arena.ArenaReset;

import com.cobblemon.mod.common.entity.pokemon.PokemonEntity;
import java.io.IOException;
import com.cobblemon.mod.common.api.events.CobblemonEvents;
import com.cobblemon.mod.common.battles.BattleRegistry;
import com.cobblemon.mod.common.trade.TradeManager;
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import net.fabricmc.fabric.api.event.player.PlayerBlockBreakEvents;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;

import static br.com.bigbangcraft.eventos.bingo.BingoTerrain.KEY;

public final class BingoArena {
    private final Map<BlockPos, Long> mined = new HashMap<>();
    private final EventArena arena = new EventArena(KEY, new net.minecraft.world.phys.Vec3(.5, 65, .5),
            player -> BingoTerrain.inside(player.getBlockX(), player.getBlockZ()) && player.getY() >= 55,
            Set.of("bingo"), new ArenaReset.Layout(-16, -16, 15, 15, new BingoTerrain()::restore),
            entity -> entity instanceof PokemonEntity p && BingoSpawns.prohibited(p),
            player -> BattleRegistry.getBattleByParticipatingPlayer(player) != null
                    || TradeManager.INSTANCE.getActiveTrade(player.getUUID()) != null,
            entity -> {
                if (entity instanceof PokemonEntity p && p.getPokemon().isPlayerOwned()) p.getPokemon().recall();
                else entity.discard();
            });
    private final BingoSpawns spawns = new BingoSpawns();
    private MinecraftServer server;

    boolean contains(Player player) { return arena.contains(player); }
    boolean resetting() { return arena.resetting(); }
    String resetStatus() { return arena.resetStatus(); }

    void register() {
        BingoTerrain.register();
        spawns.register();
        ServerLivingEntityEvents.ALLOW_DAMAGE.register((entity, source, amount) ->
                entity.level().dimension() != KEY || !(entity instanceof Player)
                        || !(source.getEntity() instanceof PokemonEntity));
        CobblemonEvents.BATTLE_STARTED_PRE.subscribe(event -> {
            var group = event.getBattle().getPlayers();
            if (group.size() > 1 && group.stream().anyMatch(this::contains)) event.cancel();
        });
        CobblemonEvents.HELD_ITEM_PRE.subscribe(event -> {
            var player = event.getPokemon().getOwnerPlayer();
            if (player != null && contains(player)) event.cancel();
        });
        PlayerBlockBreakEvents.BEFORE.register((level, player, pos, state, entity) -> {
            if (level.dimension() != KEY) return true;
            var ore = BingoTerrain.ore(pos.getX(), pos.getZ());
            return contains(player) && ore != null && state.is(ore);
        });
        PlayerBlockBreakEvents.AFTER.register((level, player, pos, state, entity) -> {
            if (level.dimension() == KEY) mined.put(pos.immutable(), level.getGameTime() + 600);
        });
    }

    void start(MinecraftServer server, java.nio.file.Path state) {
        this.server = server;
        arena.register();
        arena.start(server, state);
    }

    void configure(BingoRound round) {
        if (server.getLevel(KEY) == null) throw new IllegalStateException("Dimensão de bingo ausente.");
        for (var entry : round.rules().kit()) stack(entry);
        spawns.configure(round);
    }

    private ItemStack stack(ArenaRules.KitItem entry) {
        var item = BuiltInRegistries.ITEM.getOptional(ResourceLocation.parse(entry.item())).orElseThrow();
        var stack = new ItemStack(item, entry.count());
        if (stack.isEmpty() || stack.getCount() > stack.getMaxStackSize())
            throw new IllegalArgumentException("Kit inválido: " + entry.item());
        return stack;
    }

    void enter(ServerPlayer player, ArenaRules rules) throws IOException {
        var kit = new HashMap<Integer, ItemStack>();
        for (var entry : rules.kit()) kit.put(entry.slot(), stack(entry));
        arena.enter(player, kit);
    }

    boolean leave(ServerPlayer player) { return arena.leave(player); }

    void tick(BingoRound round) {
        var level = server.getLevel(KEY);
        if (level == null) return;
        mined.entrySet().removeIf(entry -> {
            var pos = entry.getKey();
            if (entry.getValue() > level.getGameTime() || !level.hasChunkAt(pos)) return false;
            var ore = BingoTerrain.ore(pos.getX(),pos.getZ());
            if (ore != null && level.getBlockState(pos).canBeReplaced()) {
                if (!level.getEntitiesOfClass(Player.class, new net.minecraft.world.phys.AABB(pos)).isEmpty()) return false;
                level.setBlockAndUpdate(pos, ore.defaultBlockState());
            }
            return true;
        });
        if (round != null) spawns.tick(level, round);
    }

    void endRound(java.nio.file.Path state) throws IOException {
        arena.endRound(state);
        mined.clear();
        spawns.clear(server.getLevel(KEY));
    }

    void stop() {
        arena.stop();
        mined.clear();
        spawns.clear(server.getLevel(KEY));
        server = null;
    }
}
