package dev.fieldradio.mixin;

import com.atsuishio.superbwarfare.event.ClientEventHandler;
import com.atsuishio.superbwarfare.tools.SeekTool;
import dev.fieldradio.LauncherTargets;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

@Mixin(ClientEventHandler.class)
abstract class SbwLauncherMixin {
    @Redirect(method = "lockWeaponSeeking", at = @At(value = "INVOKE",
            target = "Lcom/atsuishio/superbwarfare/tools/SeekTool$Builder;heightRange(DD)Lcom/atsuishio/superbwarfare/tools/SeekTool$Builder;"),
            remap = false)
    private SeekTool.Builder fieldradio$lockBotAircraft(SeekTool.Builder query, double min, double max,
                                                        Player player, ItemStack stack) {
        var id = BuiltInRegistries.ITEM.getKey(stack.getItem());
        if (id.getNamespace().equals("superbwarfare") && (id.getPath().equals("javelin") || id.getPath().equals("igla_9k38"))) {
            return query.custom(entity -> LauncherTargets.withinHeight(entity, min, max));
        }
        return query.heightRange(min, max);
    }
}
