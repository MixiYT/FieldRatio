package dev.fieldradio;

import net.minecraft.client.model.PlayerModel;
import net.minecraft.client.model.geom.builders.CubeDeformation;
import java.util.HashSet;

public final class SkinOverlayCheck {
    public static void main(String[] args) throws java.io.IOException {
        for(boolean right:new boolean[]{true,false})for(int i=0;i<256;i++) {
            float step=(float)(i*Math.PI/128);
            var leg=BotMotion.sneak(step,1,right);
            double foot=leg.drop()+12*Math.cos(leg.bend())*Math.cos(leg.angle());
            if(!Double.isFinite(foot) || foot>12.01 || foot<10.6)throw new AssertionError("crouch foot "+foot);
            if(Math.abs(BotMotion.sneak(step,0,right).angle()-BotMotion.sneak(0,0,right).angle())>.001)
                throw new AssertionError("sliding stationary foot");
        }
        if(!BotMotion.upperClip(.2f,.1f,1,1,1,1,false).equals("reload_upper")
                || !BotMotion.upperClip(-1,.1f,1,1,1,1,false).equals("aim_fire_upper")
                || !BotMotion.upperClip(-1,-1,0,1,0,1,false).equals("crouch_walk_upper"))
            throw new AssertionError("clip priority");
        for (float body : new float[]{0, 90, 180, 270}) {
            for (float relative : new float[]{-60, 0, 60}) {
                for (int side : new int[]{-1, 1, 2}) {
                    var local = BotMotion.coverOffset(side, relative).div(16);
                    var root = new org.joml.Vector3f(local.x > 0 ? 5 : -5, 2, 0);
                    var goal = new org.joml.Vector3f(local).mul(16).add(0,2,-4);
                    var rig = BotMotion.reach(root, goal, Math.signum(root.x));
                    var joint = rig.shoulder().transform(new org.joml.Vector3f(0,4,0)).add(root);
                    var wrist = rig.shoulder().transform(rig.forearm().transform(
                            new org.joml.Vector3f(0,6,0))).add(joint);
                    if (wrist.distance(rig.hand()) > .001f || wrist.distance(root) > 10.001f
                            || (goal.distance(root) < 9.95f && wrist.distance(goal) > .001f))
                        throw new AssertionError("detached hand");
                    var world = new org.joml.Matrix4f().rotateY((180-body)*(float)Math.PI/180)
                            .scale(-1,-1,1).transformDirection(local);
                    float head = (body+relative)*(float)Math.PI/180;
                    var expected = side == 2 ? new org.joml.Vector3f(0,.65f,0)
                            : new org.joml.Vector3f(side*.8f*(float)Math.cos(head),0,side*.8f*(float)Math.sin(head));
                    if (world.distance(expected) > .0001f) throw new AssertionError("cover offset direction");
                }
            }
        }
        for (float turn : new float[]{-60,0,60}) for (float prone : new float[]{0,.5f,1}) {
            var neck = BotMotion.neck(turn,0,prone);
            var side = new org.joml.Quaternionf().rotationX(prone * (float)Math.PI / 2)
                    .rotateZYX(neck.z, neck.y, neck.x).transform(new org.joml.Vector3f(1,0,0));
            if (side.distance(new org.joml.Vector3f(1,0,0).rotateY((float)Math.toRadians(turn))) > .001)
                throw new AssertionError("neck roll during turn");
        }
        var assets = java.nio.file.Path.of("src/main/resources/assets/fieldradio");
        for (String suffix : new String[]{"", "_ru", "_us", "_fr", "_de", "_jp"}) {
            String id = "guard_post" + suffix;
            var states = com.google.gson.JsonParser.parseString(java.nio.file.Files.readString(
                    assets.resolve("blockstates/" + id + ".json"))).getAsJsonObject().getAsJsonObject("variants");
            var remaining = new java.util.ArrayList<com.google.gson.JsonElement>();
            for (int part = 0; part <= 3; part++) {
                String key = id + (part == 0 ? "" : "_" + part);
                for (String facing : new String[]{"north", "south", "east", "west"}) {
                    if (!states.getAsJsonObject("facing=" + facing + ",part=" + part).get("model").getAsString()
                            .equals("fieldradio:block/" + key)) throw new AssertionError(key);
                }
                var elements = com.google.gson.JsonParser.parseString(java.nio.file.Files.readString(
                        assets.resolve("models/block/" + key + ".json"))).getAsJsonObject().getAsJsonArray("elements");
                if (elements.isEmpty()) throw new AssertionError(key);
                for (var element : elements) {
                    if (part == 0) remaining.add(element);
                    else if (!remaining.remove(element)) throw new AssertionError("extra element " + key);
                    for (var face : element.getAsJsonObject().getAsJsonObject("faces").entrySet()) {
                        for (var uv : face.getValue().getAsJsonObject().getAsJsonArray("uv"))
                            if (uv.getAsFloat() < 0 || uv.getAsFloat() > 16) throw new AssertionError("UV " + key);
                    }
                }
            }
            if (!remaining.isEmpty()) throw new AssertionError("missing elements " + id);
        }
        System.out.println("Six post model checks passed");
        for (boolean slim : new boolean[]{true, false}) {
            for (float margin : new float[]{.08f, .27f}) {
                var uniform = UniformModel.create(slim, margin);
                for (var arm : java.util.List.of(uniform.leftArm, uniform.rightArm)) {
                    float[] bounds = {Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY};
                    var type = com.mojang.blaze3d.vertex.VertexConsumer.class;
                    var sink = (com.mojang.blaze3d.vertex.VertexConsumer)java.lang.reflect.Proxy.newProxyInstance(
                            type.getClassLoader(), new Class<?>[]{type}, (proxy, method, values) -> {
                                if (method.getName().equals("addVertex") && values[0] instanceof Float x) {
                                    bounds[0] = Math.min(bounds[0], x * 16);
                                    bounds[1] = Math.max(bounds[1], x * 16);
                                }
                                return proxy;
                            });
                    arm.render(new com.mojang.blaze3d.vertex.PoseStack(), sink, 0, 0);
                    float inner = arm == uniform.leftArm ? bounds[0] : -bounds[1];
                    float outer = arm == uniform.leftArm ? bounds[1] : -bounds[0];
                    if (Math.abs(inner - (4 - margin)) > .001 || Math.abs(outer - ((slim ? 7 : 8) + margin)) > .001)
                        throw new AssertionError("uniform bounds " + inner + " " + outer);
                }
            }
            var root = PlayerModel.createMesh(CubeDeformation.NONE, slim).getRoot().bake(64, 64);
            var model = new BotRenderer.BotModel(root, slim);
            var original = new net.minecraft.client.model.HumanoidModel<CombatBot>(
                    net.minecraft.client.model.HumanoidModel.createMesh(new CubeDeformation(.5f),0).getRoot().bake(64,32));
            var custom = new net.minecraft.client.model.HumanoidModel<CombatBot>(
                    net.minecraft.client.model.HumanoidModel.createMesh(new CubeDeformation(.38f),0).getRoot().bake(64,32));
            model.copyPropertiesTo(original);
            BotMotion.syncArmorArms(original, custom);
            float expectedWidth = slim ? .82f : 1f;
            if (Math.abs(custom.leftArm.xScale - expectedWidth) > .001f || Math.abs(custom.rightArm.xScale - expectedWidth) > .001f)
                throw new AssertionError("custom armor arm width");
            for (float flex : new float[]{0, .45f, .92f}) {
                model.rightLeg.xRot = 0;
                BotRenderer.BotModel.rigidLeg(model.rightLeg, flex, -1);
                var armor = new net.minecraft.client.model.HumanoidModel<CombatBot>(
                        net.minecraft.client.model.HumanoidModel.createMesh(new CubeDeformation(.5f),0).getRoot().bake(64,32));
                model.copyPropertiesTo(armor);
                var leg = armor.rightLeg;
                if (Math.abs(leg.yScale * Math.cos(leg.xRot) - Math.cos(flex)) > .001)
                    throw new AssertionError("armor foot height");
            }
            for (float bend : new float[]{0, .8f, 0}) {
                model.elbow = bend;
                var parts = model.outerParts();
                if (new HashSet<>(parts).size() != 6 || !parts.containsAll(java.util.List.of(
                        model.hat, model.jacket, model.leftPants, model.rightPants))) throw new AssertionError("outer skin");
                for (int i = 2; i <= 3; i++) {
                    if (parts.get(i).hasChild("forearm") != (bend > 0)) throw new AssertionError("sleeve");
                }
                for (var base : model.bodyParts()) if (parts.contains(base)) throw new AssertionError("duplicate");
            }
        }
        System.out.println("Skin overlay checks passed");
    }
}
