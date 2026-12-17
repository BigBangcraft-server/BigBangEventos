package com.pedrodalben.bigbangeventos.fabric.arena.mixin;

import com.pedrodalben.bigbangeventos.fabric.arena.EventArena;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.damagesource.DamageSource;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(ServerPlayer.class)
abstract class PlayerGuardMixin {
    @Inject(method = "drop(Z)Z", at = @At("HEAD"), cancellable = true)
    private void bingo$keepItems(boolean all, CallbackInfoReturnable<Boolean> result) {
        if (EventArena.inRun((ServerPlayer) (Object) this)) result.setReturnValue(false);
    }

    @Inject(method = "die", at = @At("HEAD"), cancellable = true)
    private void bingo$returnInsteadOfDroppingItems(DamageSource source, CallbackInfo result) {
        if (EventArena.restoreOnDeath((ServerPlayer) (Object) this)) result.cancel();
    }
}
