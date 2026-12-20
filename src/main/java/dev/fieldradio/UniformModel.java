package dev.fieldradio;

import net.minecraft.client.model.HumanoidModel;
import net.minecraft.client.model.geom.PartPose;
import net.minecraft.client.model.geom.builders.CubeDeformation;
import net.minecraft.client.model.geom.builders.CubeListBuilder;
import net.minecraft.world.entity.LivingEntity;

public final class UniformModel {
    private UniformModel() {}

    public static final net.minecraft.client.model.geom.ModelLayerLocation NARROW = narrowLayer();

    private static net.minecraft.client.model.geom.ModelLayerLocation narrowLayer() {
        try {
            return (net.minecraft.client.model.geom.ModelLayerLocation) Class.forName("minerp.client.SlimArmorClientExtensions")
                    .getField("NARROW_OUTER_ARMOR").get(null);
        } catch (ReflectiveOperationException | LinkageError ignored) {
            return null;
        }
    }

    public static <T extends LivingEntity> HumanoidModel<T> create(boolean slim, float margin) {
        var mesh = HumanoidModel.createMesh(new CubeDeformation(.38f), 0);
        var root = mesh.getRoot();
        // Keep four texture columns on the sleeve, even for the three-pixel arm.
        float inset = slim ? .5f : 0;
        var extra = new CubeDeformation(margin - inset, margin, margin);
        root.addOrReplaceChild("right_arm", CubeListBuilder.create().texOffs(40,16)
                .addBox(-3 + inset,-2,-2,4,12,4,extra), PartPose.offset(-5,2,0));
        root.addOrReplaceChild("left_arm", CubeListBuilder.create().texOffs(40,16).mirror()
                .addBox(-1 - inset,-2,-2,4,12,4,extra), PartPose.offset(5,2,0));
        return new HumanoidModel<>(root.bake(64,32));
    }
}
