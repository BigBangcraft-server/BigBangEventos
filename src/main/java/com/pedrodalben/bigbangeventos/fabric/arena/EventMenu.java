package com.pedrodalben.bigbangeventos.fabric.arena;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BooleanSupplier;
import net.fabricmc.fabric.api.screenhandler.v1.ExtendedScreenHandlerFactory;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.SimpleMenuProvider;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.ItemLore;

/** Same server-owned cards and callbacks for the Addons Central and vanilla clients. */
public final class EventMenu implements ExtendedScreenHandlerFactory<CompoundTag> {
    private final MenuType<?> central = BuiltInRegistries.MENU.getOptional(
            ResourceLocation.parse("bigminecraftaddons:service_v1")).orElse(null);
    private final SimpleContainer items = new SimpleContainer(54);
    private final Map<Integer, Runnable> actions = new HashMap<>();
    private final ServerPlayer owner;
    private final String page;
    private final Component title;
    private final BooleanSupplier valid;

    public EventMenu(ServerPlayer owner, String page, String title, BooleanSupplier valid) {
        this.owner = owner;
        this.page = page;
        this.title = Component.literal(title);
        this.valid = valid;
    }

    public void card(int slot, Item item, String label, Runnable action, Component... lines) {
        var stack = new ItemStack(item);
        stack.set(DataComponents.CUSTOM_NAME, Component.literal(label));
        stack.set(DataComponents.LORE, new ItemLore(List.of(lines)));
        items.setItem(slot, stack);
        if (action != null) actions.put(slot, action);
    }

    public void open() {
        owner.openMenu(central == null ? new SimpleMenuProvider(this::createMenu, title) : this);
    }

    @Override public Component getDisplayName() { return title; }

    @Override public CompoundTag getScreenOpeningData(ServerPlayer player) {
        var data = new CompoundTag();
        data.putString("page", page);
        data.putInt("rows", 6);
        data.putInt("back", -1);
        data.putInt("close", -1);
        long mask = 0;
        for (int slot : actions.keySet()) mask |= 1L << slot;
        data.putLong("primary", mask);
        return data;
    }

    abstract static class Panel extends ChestMenu {
        Panel(MenuType<?> type, int id, Inventory inv, SimpleContainer items, int rows) {
            super(type, id, inv, items, rows);
        }
    }

    @Override public AbstractContainerMenu createMenu(int id, Inventory inventory, Player player) {
        if (player != owner || !valid.getAsBoolean()) return null;
        return new Panel(central == null ? MenuType.GENERIC_9x6 : central, id, inventory, items, 6) {
            @Override public boolean stillValid(Player actor) {
                return actor == owner && valid.getAsBoolean();
            }

            @Override public ItemStack quickMoveStack(Player actor, int slot) { return ItemStack.EMPTY; }

            @Override public void clicked(int slot, int button, ClickType type, Player actor) {
                if (actor != owner || owner.containerMenu != this) return;
                if (!stillValid(actor)) {
                    owner.closeContainer();
                    return;
                }
                var action = actions.get(slot);
                if (action != null && button == 0 && type == ClickType.PICKUP && getCarried().isEmpty())
                    action.run();
                if (owner.containerMenu == this) sendAllDataToRemote();
            }
        };
    }
}
