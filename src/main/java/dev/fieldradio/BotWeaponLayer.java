package dev.fieldradio;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import net.minecraft.client.renderer.ItemInHandRenderer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.entity.layers.ItemInHandLayer;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;

final class BotWeaponLayer extends ItemInHandLayer<CombatBot, BotRenderer.BotModel> {
    private final ItemInHandRenderer items;


    BotWeaponLayer(BotRenderer parent, ItemInHandRenderer items) {
        super(parent, items);
        this.items = items;
    }

    @Override protected void renderArmWithItem(LivingEntity entity, ItemStack stack, ItemDisplayContext context,
                                               HumanoidArm hand, PoseStack pose, MultiBufferSource buffer, int light) {
        var bot = (CombatBot) entity;
        if (bot.activity().equals("post") && hand == bot.getMainArm()) return;
        var rig = getParentModel();
        if (rig.coverGrip != null && hand == bot.getMainArm() && !stack.isEmpty()) {
            var grip = rig.coverGrip;
            pose.pushPose();
            pose.translate(grip.x / 16, grip.y / 16, grip.z / 16);
            pose.mulPose(Axis.YP.rotation(rig.coverYaw));
            pose.mulPose(Axis.XP.rotation(rig.coverPitch - Mth.PI));
            pose.mulPose(Axis.YP.rotationDegrees(180));
            items.renderItem(entity, stack, context, hand == HumanoidArm.LEFT, pose, buffer, light);
            pose.popPose();
            return;
        }
        float rest = hand == bot.getMainArm()
                ? BotMotion.attachment(rig.weaponRest, bot.sidearm()) : 0;
        float bend = hand == bot.getMainArm() ? getParentModel().elbow : 0;
        if ((rest <= 0 && bend == 0) || stack.isEmpty()) {
            super.renderArmWithItem(entity, stack, context, hand, pose, buffer, light);
            return;
        }
        var model = getParentModel();
        var arm = hand == HumanoidArm.LEFT ? model.leftArm : model.rightArm;
        float side = hand == HumanoidArm.LEFT ? -1 : 1;
        pose.pushPose();
        boolean pistol = bot.sidearm();
        var body = model.body;
        // Interpolate the grip point, not the shoulder pivot. The final pose is torso-local.
        var rotation = new org.joml.Quaternionf().rotationZYX(arm.zRot, arm.yRot, arm.xRot);
        var grip = rotation.transform(BotMotion.grip(side, bend)).add(arm.x, arm.y, arm.z);
        var torso = new org.joml.Quaternionf().rotationZYX(body.zRot, body.yRot, body.xRot);
        var anchor = pistol ? new org.joml.Vector3f(-side * 4.7f, 10, .6f)
                : new org.joml.Vector3f(side * .75f, 7, bot.getArmorValue() > 0 ? 4.3f : 3.25f);
        torso.transform(anchor).add(body.x, body.y, body.z);
        grip.lerp(anchor, rest);
        if (!pistol) grip.x -= side * 2.5f * Mth.sin(rest * Mth.PI);
        torso.rotateZ(side * (pistol ? -.06f : -.53f)).rotateX(pistol ? 0 : -Mth.PI);
        if (!pistol) torso.rotateY(Mth.HALF_PI);
        pose.translate(grip.x / 16, grip.y / 16, grip.z / 16);
        pose.mulPose(rotation.slerp(torso, rest));
        pose.mulPose(Axis.XP.rotationDegrees(-90));
        pose.mulPose(Axis.YP.rotationDegrees(180));
        items.renderItem(entity, stack, context, hand == HumanoidArm.LEFT, pose, buffer, light);
        pose.popPose();
    }
}
