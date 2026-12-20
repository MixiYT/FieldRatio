package dev.fieldradio;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.block.BlockRenderDispatcher;
import net.minecraft.client.renderer.entity.EntityRenderer;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;

final class PostRenderer extends EntityRenderer<PostEntity> {
    private final BlockRenderDispatcher blocks;
    PostRenderer(EntityRendererProvider.Context context) {
        super(context);
        blocks = context.getBlockRenderDispatcher();
        shadowRadius = .52f;
    }
    @Override public ResourceLocation getTextureLocation(PostEntity post) {
        return net.minecraft.world.inventory.InventoryMenu.BLOCK_ATLAS;
    }
    @Override public void render(PostEntity post, float yaw, float delta, PoseStack stack, MultiBufferSource buffer, int light) {
        var state = post.model().defaultBlockState().setValue(BlockStateProperties.HORIZONTAL_FACING, net.minecraft.core.Direction.NORTH);
        stack.pushPose();
        stack.translate(-.5, 0, -.5);
        blocks.renderSingleBlock(state.setValue(GuardPost.PART, 1), stack, buffer, light, OverlayTexture.NO_OVERLAY);
        stack.translate(.5, .94, .5);
        stack.mulPose(Axis.YP.rotationDegrees(180 - Mth.rotLerp(delta, post.yRotO, post.getYRot())));
        stack.pushPose();
        stack.translate(-.5, -.94, -.5);
        blocks.renderSingleBlock(state.setValue(GuardPost.PART, 2), stack, buffer, light, OverlayTexture.NO_OVERLAY);
        stack.popPose();
        stack.mulPose(Axis.XP.rotationDegrees(-Mth.lerp(delta, post.xRotO, post.getXRot())));
        stack.translate(-.5, -.94, -.5);
        blocks.renderSingleBlock(state.setValue(GuardPost.PART, 3), stack, buffer, light, OverlayTexture.NO_OVERLAY);
        stack.popPose();
        super.render(post, yaw, delta, stack, buffer, light);
    }
}
