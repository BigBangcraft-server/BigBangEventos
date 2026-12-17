package com.pedrodalben.bigbangeventos.fabric.arena.mixin;

import com.pedrodalben.bigbangeventos.fabric.arena.EventArena;
import net.minecraft.network.chat.LastSeenMessages;
import net.minecraft.network.protocol.game.*;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ServerGamePacketListenerImpl.class)
abstract class ArenaPacketGuard {
    @Shadow public ServerPlayer player;

    @Inject(method = {"handleContainerClick","handleSetCreativeModeSlot","handlePlaceRecipe"}, at = @At("HEAD"), cancellable = true)
    private void bingo$inventory(CallbackInfo ci) {
        if (player.server.isSameThread() && EventArena.inRun(player) && !EventArena.inMenu(player)) {
            player.containerMenu.sendAllDataToRemote();
            ci.cancel();
        }
    }

    @Inject(method = "handlePlayerAction", at = @At("HEAD"), cancellable = true)
    private void bingo$swap(ServerboundPlayerActionPacket packet, CallbackInfo ci) {
        if (player.server.isSameThread() && EventArena.inRun(player)) {
            switch (packet.getAction()) {
                case DROP_ITEM, DROP_ALL_ITEMS, SWAP_ITEM_WITH_OFFHAND -> {
                    player.inventoryMenu.sendAllDataToRemote();
                    ci.cancel();
                }
                default -> {}
            }
        }
    }

    @Inject(method = "performUnsignedChatCommand", at = @At("HEAD"), cancellable = true)
    private void bingo$unsigned(String command, CallbackInfo ci) {
        if (!EventArena.allowsCommand(player, command)) ci.cancel();
    }

    @Inject(method = "performSignedChatCommand", at = @At("HEAD"), cancellable = true)
    private void bingo$signed(ServerboundChatCommandSignedPacket packet, LastSeenMessages seen, CallbackInfo ci) {
        if (!EventArena.allowsCommand(player, packet.command())) ci.cancel();
    }
}
