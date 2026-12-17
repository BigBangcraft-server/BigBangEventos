package com.pedrodalben.bigbangeventos.fabric.arena.mixin;

import com.pedrodalben.bigbangeventos.fabric.arena.EventArena;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(ServerLevel.class)
abstract class ArenaEntityMixin {
    // ENTITY_LOAD fires after tracking starts. Reject blocked spawns before any client can see them.
    @Inject(method = "addEntity", at = @At("HEAD"), cancellable = true)
    private void bingo$spawn(Entity entity, CallbackInfoReturnable<Boolean> result) {
        if (EventArena.blocksEntity((ServerLevel) (Object) this, entity)) result.setReturnValue(false);
    }
}
