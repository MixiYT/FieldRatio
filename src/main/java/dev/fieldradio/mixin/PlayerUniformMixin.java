package dev.fieldradio.mixin;

import dev.fieldradio.UniformModel;
import net.minecraft.client.model.HumanoidModel;
import net.minecraft.client.model.Model;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.renderer.entity.layers.HumanoidArmorLayer;
import net.minecraft.client.resources.PlayerSkin;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.PlayerModelPart;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.client.ClientHooks;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(HumanoidArmorLayer.class)
abstract class PlayerUniformMixin {
    @Unique private HumanoidModel<LivingEntity> fieldradio$uniform;
    @Unique private boolean fieldradio$slim, fieldradio$overlay;

    @Inject(method = "getArmorModelHook", at = @At("RETURN"), cancellable = true, remap = false)
    private void fieldradio$fitUniform(LivingEntity entity, ItemStack stack, EquipmentSlot slot,
            HumanoidModel<?> original, CallbackInfoReturnable<Model> result) {
        if (UniformModel.NARROW != null || slot != EquipmentSlot.CHEST || !(entity instanceof AbstractClientPlayer player)
                || !BuiltInRegistries.ITEM.getKey(stack.getItem()).getNamespace().equals("minerp")) return;
        boolean slim = player.getSkin().model() == PlayerSkin.Model.SLIM;
        boolean overlay = player.isModelPartShown(PlayerModelPart.LEFT_SLEEVE)
                || player.isModelPartShown(PlayerModelPart.RIGHT_SLEEVE);
        if (fieldradio$uniform == null || slim != fieldradio$slim || overlay != fieldradio$overlay) {
            fieldradio$uniform = UniformModel.create(slim, overlay ? .27f : .08f);
            fieldradio$slim = slim;
            fieldradio$overlay = overlay;
        }
        ClientHooks.copyModelProperties(original, fieldradio$uniform);
        result.setReturnValue(fieldradio$uniform);
    }
}
