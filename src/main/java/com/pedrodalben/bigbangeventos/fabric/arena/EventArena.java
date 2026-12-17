package com.pedrodalben.bigbangeventos.fabric.arena;

import com.pedrodalben.bigbangeventos.BigBangEventos;
import java.io.IOException;
import java.util.function.Consumer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.ExperienceOrb;
import net.minecraft.server.level.ServerLevel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.HashSet;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Predicate;
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.event.player.UseBlockCallback;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;

import static com.pedrodalben.bigbangeventos.fabric.BigBangEventosMod.LOGGER;

/** An exclusive dimension with temporary inventory and a deterministic reset between rounds. */
public final class EventArena {
    private static final Map<ResourceKey<Level>, EventArena> ARENAS = new HashMap<>();
    // Signed and unsigned command checks may run off the server thread.
    private static final Map<UUID, EventArena> SESSIONS = new ConcurrentHashMap<>();
    private static final Set<UUID> RECOVERING = ConcurrentHashMap.newKeySet();
    private static final Set<UUID> DEFEATED = new HashSet<>();

    private final ResourceKey<Level> dimension;
    private final Vec3 spawn;
    private final Predicate<ServerPlayer> inside;
    private final Set<String> commands;
    private final Predicate<Entity> blockedEntity;
    private final Predicate<ServerPlayer> busy;
    private final ArenaReset reset;
    private MinecraftServer server;

    public EventArena(ResourceKey<Level> dimension, Vec3 spawn, Predicate<ServerPlayer> inside,
               Set<String> commands, ArenaReset.Layout layout, Predicate<Entity> blockedEntity,
               Predicate<ServerPlayer> busy, Consumer<Entity> cleanup) {
        this.dimension = dimension;
        this.spawn = spawn;
        this.inside = inside;
        this.commands = Set.copyOf(commands);
        this.reset = new ArenaReset(dimension, layout, cleanup);
        this.blockedEntity = blockedEntity;
        this.busy = busy;
    }

    public void register() {
        if (dimension == Level.OVERWORLD || dimension == Level.NETHER || dimension == Level.END
                || ARENAS.putIfAbsent(dimension, this) != null)
            throw new IllegalArgumentException("Dimensão de arena inválida ou duplicada: " + dimension.location());
    }

    public static boolean blocksEntity(ServerLevel level, Entity entity) {
        var arena = ARENAS.get(level.dimension());
        return arena != null && (entity instanceof ItemEntity || entity instanceof ExperienceOrb
                || arena.blockedEntity.test(entity));
    }

    public static boolean inventoryLocked(ServerPlayer player) {
        return inRun(player) || !Files.notExists(InventoryVault.path(player));
    }

    static boolean isArena(Level level) { return ARENAS.containsKey(level.dimension()); }

    public static boolean inRun(Player player) {
        return player != null && (SESSIONS.containsKey(player.getUUID()) || RECOVERING.contains(player.getUUID()));
    }

    public boolean contains(Player player) { return SESSIONS.get(player.getUUID()) == this; }

    public static boolean inMenu(ServerPlayer player) {
        return player.containerMenu instanceof EventMenu.Panel;
    }

    public static boolean allowsCommand(ServerPlayer player, String command) {
        if (RECOVERING.contains(player.getUUID())) return false;
        var arena = SESSIONS.get(player.getUUID());
        int separator = command.indexOf(' ');
        return arena == null || arena.commands.contains(separator < 0 ? command : command.substring(0, separator));
    }

    public static boolean restoreOnDeath(ServerPlayer player) {
        if (!inRun(player)) return false;
        player.setHealth(1);
        DEFEATED.add(player.getUUID());
        return true;
    }

    public static void registerCallbacks() {
        ServerPlayConnectionEvents.JOIN.register((handler, sender, server) -> {
            var player = handler.player;
            // Fabric JOIN can fire while PlayerList is still inserting the player
            // into the login dimension. Teleport only after placement has finished.
            if (!Files.notExists(InventoryVault.path(player))) RECOVERING.add(player.getUUID());
        });
        ServerPlayConnectionEvents.DISCONNECT.register((handler, server) -> release(handler.player));
        ServerTickEvents.END_SERVER_TICK.register(server -> {
            for (var player : server.getPlayerList().getPlayers()) {
                if (RECOVERING.contains(player.getUUID())) {
                    restore(player);
                    continue;
                }
                var arena = SESSIONS.get(player.getUUID());
                if (arena == null) {
                    if (isArena(player.level()) && Files.notExists(InventoryVault.path(player))) evacuate(player);
                } else if (player.level().dimension() != arena.dimension || DEFEATED.remove(player.getUUID())) {
                    arena.leave(player);
                } else if (!arena.inside.test(player)) {
                    player.teleportTo(arena.spawn.x(), arena.spawn.y(), arena.spawn.z());
                }
            }
            for (var arena : ARENAS.values()) arena.reset.tick(server.getLevel(arena.dimension));
        });
        ServerLivingEntityEvents.ALLOW_DAMAGE.register((entity, source, amount) ->
                !isArena(entity.level()) || !(entity instanceof Player)
                        || !(source.getEntity() instanceof Player));
        ServerLivingEntityEvents.ALLOW_DEATH.register((entity, source, amount) ->
                !(entity instanceof ServerPlayer player) || !restoreOnDeath(player));
        UseBlockCallback.EVENT.register((player, level, hand, hit) ->
                inRun(player) ? InteractionResult.FAIL : InteractionResult.PASS);
    }

    private static void evacuate(ServerPlayer player) {
        var world = player.server.overworld();
        var pos = world.getSharedSpawnPos();
        player.teleportTo(world, pos.getX() + .5, pos.getY(), pos.getZ() + .5, 0, 0);
    }

    public void start(MinecraftServer server, Path roundFile) {
        this.server = server;
        if (Files.exists(ArenaReset.marker(roundFile))) reset.begin(roundFile);
    }

    public boolean resetting() { return reset.active(); }

    public String resetStatus() { return reset.status(); }

    public void endRound(Path roundFile) throws IOException {
        ArenaReset.endRound(roundFile);
        reset.begin(roundFile);
        returnParticipants();
    }

    public void enter(ServerPlayer player, Map<Integer, ItemStack> kit) throws IOException {
        if (resetting()) throw new IllegalArgumentException(resetStatus());
        if (inRun(player) || isArena(player.level())
                || BigBangEventos.engine().sessionByPlayer(player.getUUID()).isPresent()
                || BigBangEventos.engine().snapshots().findPendingForPlayer(player.getUUID()) != null)
            throw new IllegalArgumentException("Saia da arena atual antes de entrar.");
        if (player.gameMode.getGameModeForPlayer() != GameType.SURVIVAL)
            throw new IllegalArgumentException("Entre em modo sobrevivência.");
        if (!player.isAlive() || player.isSleeping()) throw new IllegalArgumentException("Aguarde o fim do repouso ou renascimento.");
        if (player.isPassenger() || player.isFallFlying()) throw new IllegalArgumentException("Desmonte ou pouse antes de entrar.");
        if (!player.onGround() && player.level().noCollision(player, player.getBoundingBox().move(0, -.05, 0)))
            throw new IllegalArgumentException("Pise em solo firme antes de entrar.");
        if (busy.test(player)) throw new IllegalArgumentException("Conclua a batalha ou troca antes de entrar.");
        if (player.containerMenu != player.inventoryMenu && !inMenu(player))
            throw new IllegalArgumentException("Feche o menu atual antes de entrar.");
        kit.forEach((slot, stack) -> {
            if (slot == null || slot < 0 || slot >= player.getInventory().getContainerSize()
                    || stack == null || stack.isEmpty() || stack.getCount() > stack.getMaxStackSize())
                throw new IllegalArgumentException("Kit de arena inválido.");
        });
        var target = server.getLevel(dimension);
        if (target == null) throw new IOException("Dimensão da arena ausente.");
        if (!Files.notExists(InventoryVault.path(player))) throw new IOException("Cofre pendente.");
        SESSIONS.put(player.getUUID(), this);
        try {
            InventoryVault.enter(player, UUID.randomUUID());
            player.teleportTo(target, spawn.x(), spawn.y(), spawn.z(), 0, 0);
            if (player.level() != target) throw new IOException("Transferência bloqueada.");
            player.fallDistance = 0;
            kit.forEach((slot, stack) -> player.getInventory().setItem(slot, stack.copy()));
            player.inventoryMenu.sendAllDataToRemote();
        } catch (IOException | RuntimeException failure) {
            if (Files.notExists(InventoryVault.path(player))) release(player);
            else leave(player);
            throw failure;
        }
    }

    public boolean leave(ServerPlayer player) {
        return contains(player) && restore(player);
    }

    private static boolean restore(ServerPlayer player) {
        try {
            InventoryVault.restore(player);
            release(player);
            player.sendSystemMessage(Component.literal("Retorno da arena concluído. Inventário restaurado."));
            return true;
        } catch (IOException | RuntimeException failure) {
            LOGGER.error("Recuperação de inventário pendente para {}", player.getUUID(), failure);
            player.connection.disconnect(Component.literal("Falha na recuperação do inventário. Contate a equipe."));
            return false;
        }
    }

    private static void release(ServerPlayer player) {
        RECOVERING.remove(player.getUUID());
        SESSIONS.remove(player.getUUID());
        DEFEATED.remove(player.getUUID());
    }

    private void returnParticipants() {
        for (var player : List.copyOf(server.getPlayerList().getPlayers())) leave(player);
    }

    public void stop() {
        returnParticipants();
        reset.stop(server.getLevel(dimension));
        SESSIONS.values().removeIf(arena -> arena == this);
        ARENAS.remove(dimension, this);
        server = null;
    }
}
