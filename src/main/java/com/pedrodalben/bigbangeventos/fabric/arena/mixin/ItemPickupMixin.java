package com.pedrodalben.bigbangeventos.fabric.arena.mixin;

import com.pedrodalben.bigbangeventos.fabric.arena.EventArena;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Player;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ItemEntity.class)
abstract class ItemPickupMixin {
    @Inject(method = "playerTouch", at = @At("HEAD"), cancellable = true)
    private void bingo$protectInventory(Player player, CallbackInfo callback) {
        if (EventArena.inRun(player)) callback.cancel();
    }
}
