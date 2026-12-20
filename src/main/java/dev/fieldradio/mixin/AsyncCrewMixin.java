package dev.fieldradio.mixin;

import dev.fieldradio.BotSeats;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Pseudo
@Mixin(targets="com.axalotl.async.common.ParallelProcessor", remap=false)
abstract class AsyncCrewMixin {
    @Inject(method="shouldTickSynchronously(Lnet/minecraft/world/entity/Entity;)Z", at=@At("HEAD"),
            cancellable=true, require=0, remap=false)
    private static void fieldradio$crew(Entity entity, CallbackInfoReturnable<Boolean> result) {
        if (BotSeats.needsServerThread(entity)) result.setReturnValue(true);
    }
}
