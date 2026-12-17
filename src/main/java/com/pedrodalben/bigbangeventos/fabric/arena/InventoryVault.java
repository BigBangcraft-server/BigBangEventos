package com.pedrodalben.bigbangeventos.fabric.arena;

import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.Tag;
import net.minecraft.network.protocol.game.ClientboundSetCarriedItemPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Container;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.storage.LevelResource;

import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;

/** One durable, immutable inventory per player. All calls run on the server thread. */
final class InventoryVault {
    private InventoryVault() {}

    static Path path(ServerPlayer player) {
        var root = player.server.getWorldPath(LevelResource.ROOT);
        var name = player.getStringUUID() + ".nbt";
        var current = root.resolve("bigbangeventos/arena-vault").resolve(name);
        if (!Files.notExists(current)) return current;
        for (String directory : java.util.List.of("bigbangcobbleevents/vault", "bigbang-bingo/vault")) {
            var legacy = root.resolve(directory).resolve(name);
            if (!Files.notExists(legacy)) return legacy;
        }
        return current;
    }

    private static void handsFree(ServerPlayer player) throws IOException {
        require(player.containerMenu.getCarried().isEmpty() && player.inventoryMenu.getCarried().isEmpty()
                && player.inventoryMenu.getCraftSlots().isEmpty(), "Esvazie o cursor e a grade de criação.");
    }

    static void enter(ServerPlayer player, UUID runId) throws IOException {
        require(Files.notExists(path(player)), "Recuperação de inventário pendente.");
        handsFree(player);
        player.stopUsingItem();
        player.closeContainer();
        var extras = accessories(player);
        Path file = path(player);
        var image = snapshot(player, extras);
        validate(player, image);
        image.putString("World", player.level().dimension().location().toString());
        image.putDouble("X", player.getX());
        image.putDouble("Y", player.getY());
        image.putDouble("Z", player.getZ());
        image.putFloat("Yaw", player.getYRot());
        image.putFloat("Pitch", player.getXRot());
        image.putFloat("Health", player.getHealth());
        image.putInt("XpLevel", player.experienceLevel);
        image.putInt("XpTotal", player.totalExperience);
        image.putFloat("Xp", player.experienceProgress);
        player.getFoodData().addAdditionalSaveData(image);
        image.putUUID("Run", runId);
        image.putUUID("Owner", player.getUUID());
        writeAtomically(file, image);
        require(image.equals(read(file, player.getUUID(), runId)), "Falha ao conferir o cofre do evento.");
        player.getInventory().clearContent();
        extras.values().forEach(Container::clearContent);
        sync(player, 0);
    }

    static void restore(ServerPlayer player) throws IOException {
        var file = path(player);
        // A failure before enter, or a crash between finish and closing the ledger.
        require(Files.exists(file), "Cofre de inventário ausente.");
        var runId = NbtIo.readCompressed(file, NbtAccounter.create(16L << 20)).getUUID("Run");
        var image = read(file, player.getUUID(), runId);
        var target = player.server.getLevel(net.minecraft.resources.ResourceKey.create(
                net.minecraft.core.registries.Registries.DIMENSION,
                net.minecraft.resources.ResourceLocation.parse(image.getString("World"))));
        require(target != null && !EventArena.isArena(target), "Mundo de origem indisponível.");
        validate(player, image);
        var extras = accessories(player);
        var saved = image.getCompound("Extras");
        Map<String, Map<Integer, ItemStack>> decoded = new TreeMap<>();
        for (String name : saved.getAllKeys()) {
            Container container = extras.get(name);
            require(container != null && saved.contains(name, Tag.TAG_COMPOUND), "Acessório ausente: " + name);
            CompoundTag slots = saved.getCompound(name);
            var decodedSlots = new TreeMap<Integer, ItemStack>();
            for (String key : slots.getAllKeys()) {
                int slot;
                try {
                    slot = Integer.parseInt(key);
                } catch (NumberFormatException invalid) {
                    throw new IOException("Posição de acessório inválida", invalid);
                }
                require(slot >= 0 && slot < container.getContainerSize(), "Acessório sem espaço.");
                decodedSlots.put(slot, ItemStack.parse(player.registryAccess(), slots.getCompound(key))
                        .orElseThrow(() -> new IOException("Acessório incompatível: " + name)));
            }
            decoded.put(name, decodedSlots);
        }
        player.stopUsingItem();
        player.closeContainer();
        // Replace, never append. Retrying after a failed player save is idempotent.
        player.teleportTo(target, image.getDouble("X"), image.getDouble("Y"), image.getDouble("Z"),
                image.getFloat("Yaw"), image.getFloat("Pitch"));
        require(player.level() == target && player.distanceToSqr(image.getDouble("X"), image.getDouble("Y"),
                image.getDouble("Z")) < .01, "Retorno bloqueado.");
        player.setHealth(image.getFloat("Health"));
        player.getFoodData().readAdditionalSaveData(image);
        player.experienceLevel = image.getInt("XpLevel");
        player.totalExperience = image.getInt("XpTotal");
        player.experienceProgress = image.getFloat("Xp");
        player.giveExperiencePoints(0);
        player.clearFire();
        player.fallDistance = 0;
        player.getInventory().load(image.getList("Inventory", Tag.TAG_COMPOUND).copy());
        extras.values().forEach(Container::clearContent);
        decoded.forEach((name, slots) -> slots.forEach(extras.get(name)::setItem));
        sync(player, image.getInt("SelectedItemSlot"));
        var restored = snapshot(player, extras);
        for (String key : restored.getAllKeys()) {
            require(restored.get(key).equals(image.get(key)), "Inventário divergente ao restaurar " + key);
        }
        ((com.pedrodalben.bigbangeventos.fabric.arena.mixin.PlayerListAccess) player.server.getPlayerList()).bingo$save(player);
        finish(player, runId);
    }

    // Called only after saving the player and confirming their return position.
    static void finish(ServerPlayer player, UUID runId) throws IOException {
        var file = path(player);
        if (Files.notExists(file)) return;
        var data = player.server.getWorldPath(LevelResource.PLAYER_DATA_DIR).resolve(player.getStringUUID() + ".dat");
        force(data);
        force(data.getParent());
        confirm(file, player.getUUID(), runId, NbtIo.readCompressed(data, NbtAccounter.create(16L << 20)));
        force(file.getParent());
    }

    static void confirm(Path file, UUID owner, UUID runId, CompoundTag disk) throws IOException {
        var image = read(file, owner, runId);
        var pos = disk.getList("Pos", Tag.TAG_DOUBLE);
        require(pos.size() == 3 && Math.abs(pos.getDouble(0) - image.getDouble("X")) < .01
                && Math.abs(pos.getDouble(1) - image.getDouble("Y")) < .01
                && Math.abs(pos.getDouble(2) - image.getDouble("Z")) < .01
                && image.getString("World").equals(disk.getString("Dimension"))
                && image.get("Inventory").equals(disk.get("Inventory"))
                && image.get("SelectedItemSlot").equals(disk.get("SelectedItemSlot")),
                "Gravação do inventário de retorno não confirmada.");
        Files.delete(file);
    }

    static CompoundTag read(Path file, UUID owner, UUID runId) throws IOException {
        var image = NbtIo.readCompressed(file, NbtAccounter.create(16L << 20));
        require(image.hasUUID("Run") && image.getUUID("Run").equals(runId)
                && image.hasUUID("Owner") && image.getUUID("Owner").equals(owner)
                && image.contains("Inventory", Tag.TAG_LIST) && image.contains("Extras", Tag.TAG_COMPOUND)
                && image.contains("SelectedItemSlot", Tag.TAG_INT)
                && Inventory.isHotbarSlot(image.getInt("SelectedItemSlot")),
                "Cofre incompatível com a expedição.");
        return image;
    }

    private static void validate(ServerPlayer player, CompoundTag image) throws IOException {
        var test = new Inventory(player);
        test.load(image.getList("Inventory", Tag.TAG_COMPOUND).copy());
        require(test.save(new ListTag()).equals(image.get("Inventory")), "Inventário incompatível com o evento.");
    }

    private static CompoundTag snapshot(ServerPlayer player, Map<String, Container> extras) {
        var image = new CompoundTag();
        image.put("Inventory", player.getInventory().save(new ListTag()));
        image.putInt("SelectedItemSlot", player.getInventory().selected);
        var saved = new CompoundTag();
        extras.forEach((name, container) -> {
            var slots = new CompoundTag();
            for (int i = 0; i < container.getContainerSize(); i++) {
                var stack = container.getItem(i);
                if (!stack.isEmpty()) slots.put(Integer.toString(i), stack.save(player.registryAccess()));
            }
            if (!slots.isEmpty()) saved.put(name, slots);
        });
        image.put("Extras", saved);
        return image;
    }

    private static void sync(ServerPlayer player, int slot) {
        player.getInventory().selected = slot;
        player.getInventory().setChanged();
        player.connection.send(new ClientboundSetCarriedItemPacket(slot));
        player.inventoryMenu.sendAllDataToRemote();
    }

    private static Map<String, Container> accessories(ServerPlayer player) throws IOException {
        var result = new TreeMap<String, Container>();
        if (!FabricLoader.getInstance().isModLoaded("accessories")) return result;
        try {
            Class<?> api = Class.forName("io.wispforest.accessories.api.AccessoriesCapability");
            Class<?> type = Class.forName("io.wispforest.accessories.api.AccessoriesContainer");
            Object capability = api.getMethod("get", LivingEntity.class).invoke(null, player);
            require(capability != null, "Accessories indisponível.");
            for (var entry : ((Map<?, ?>) api.getMethod("getContainers").invoke(capability)).entrySet()) {
                for (String method : new String[]{"getAccessories", "getCosmeticAccessories"}) {
                    result.put(entry.getKey() + "/" + method, (Container) type.getMethod(method).invoke(entry.getValue()));
                }
            }
        } catch (ReflectiveOperationException | LinkageError error) {
            throw new IOException("Não foi possível isolar Accessories.", error);
        }
        return result;
    }

    private static void require(boolean ok, String error) throws IOException {
        if (!ok) throw new IOException(error);
    }
    static void writeAtomically(Path path, net.minecraft.nbt.CompoundTag snapshot) throws IOException {
        var parent = path.toAbsolutePath().getParent();
        Files.createDirectories(parent);
        Path temporary = Files.createTempFile(parent, ".event-", ".nbt");
        try {
            NbtIo.writeCompressed(snapshot, temporary);
            force(temporary);
            Files.move(temporary, path, StandardCopyOption.ATOMIC_MOVE);
            force(parent);
        } finally {
            Files.deleteIfExists(temporary);
        }
    }

    static void force(Path path) throws IOException {
        try (var file = FileChannel.open(path, StandardOpenOption.READ)) {
            file.force(true);
        }
    }

}
