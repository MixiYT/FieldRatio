package dev.fieldradio;

import com.mojang.blaze3d.vertex.PoseStack;
import org.joml.Vector3f;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.concurrent.CompletableFuture;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.PlayerModel;
import net.minecraft.client.model.HumanoidModel;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.model.geom.ModelLayers;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.client.renderer.entity.HumanoidMobRenderer;
import net.minecraft.client.renderer.entity.layers.HumanoidArmorLayer;
import net.minecraft.client.renderer.texture.HttpTexture;
import net.minecraft.client.resources.PlayerSkin;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraft.world.item.component.ResolvableProfile;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.EntityRenderersEvent;

@EventBusSubscriber(modid = FieldRadio.ID, value = Dist.CLIENT, bus = EventBusSubscriber.Bus.MOD)
final class BotRenderer extends HumanoidMobRenderer<CombatBot, BotRenderer.BotModel> {
    private static final ResourceLocation TEXTURE = FieldRadio.id("textures/entity/combat_bot.png");
    private final BotModel standard, slim;
    private final HumanoidModel<CombatBot> slimUniform;
    private final Map<CombatBot, CachedSkin> skins = new WeakHashMap<>();

    private record CachedSkin(CompoundTag data, CompletableFuture<PlayerSkin> texture) {}

    BotRenderer(EntityRendererProvider.Context ctx) {
        super(ctx, new BotModel(ctx.bakeLayer(ModelLayers.PLAYER), false), 0.47f);
        standard = getModel();
        slimUniform = UniformModel.NARROW == null ? UniformModel.create(true, .08f)
                : new HumanoidModel<>(ctx.bakeLayer(UniformModel.NARROW));
        slim = new BotModel(ctx.bakeLayer(ModelLayers.PLAYER_SLIM), true);
        layers.removeIf(layer -> layer instanceof net.minecraft.client.renderer.entity.layers.ItemInHandLayer<?, ?>);
        addLayer(new SkinOverlay(this));
        addLayer(new BotWeaponLayer(this, ctx.getItemInHandRenderer()));
        addLayer(new HumanoidArmorLayer<>(this, new HumanoidModel<>(ctx.bakeLayer(ModelLayers.PLAYER_INNER_ARMOR)),
                new HumanoidModel<>(ctx.bakeLayer(ModelLayers.PLAYER_OUTER_ARMOR)), ctx.getModelManager()) {
            @Override protected net.minecraft.client.model.Model getArmorModelHook(CombatBot bot,
                    net.minecraft.world.item.ItemStack stack, net.minecraft.world.entity.EquipmentSlot slot,
                    HumanoidModel<CombatBot> original) {
                var result = super.getArmorModelHook(bot, stack, slot, original);
                if (slot == net.minecraft.world.entity.EquipmentSlot.CHEST && getParentModel().narrowArms
                        && net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(stack.getItem()).getNamespace().equals("minerp")) {
                    net.neoforged.neoforge.client.ClientHooks.copyModelProperties(original, slimUniform);
                    slimUniform.rightArm.xScale = slimUniform.leftArm.xScale = 1;
                    return slimUniform;
                }
                if (result instanceof HumanoidModel<?> armor) BotMotion.syncArmorArms(original, armor);
                return result;
            }
        });
    }

    @SubscribeEvent
    static void register(EntityRenderersEvent.RegisterRenderers event) {
        event.registerEntityRenderer(FieldRadio.BOT.get(), BotRenderer::new);
        event.registerEntityRenderer(FieldRadio.MOUNT.get(), PostRenderer::new);
    }

    @Override public ResourceLocation getTextureLocation(CombatBot bot) {
        PlayerSkin skin = skin(bot);
        return skin == null ? TEXTURE : skin.texture();
    }

    @Override public void render(CombatBot bot, float yaw, float delta, PoseStack stack, MultiBufferSource buffer, int light) {
        PlayerSkin skin = skin(bot);
        model = skin != null && skin.model() == PlayerSkin.Model.SLIM ? slim : standard;
        super.render(bot, yaw, delta, stack, buffer, light);
    }

    @Override protected float getFlipDegrees(CombatBot bot) { return 0; }

    @Override protected void setupRotations(CombatBot bot, PoseStack stack, float age, float yaw,
                                            float delta, float scale) {
        super.setupRotations(bot, stack, age, yaw, delta, scale);
        float prone = bot.isPassenger() ? 0f : bot.pronePose(delta);
        if (bot.deathTime > 0) {
            float collapse = Mth.clamp((bot.deathTime + delta) / 14f, 0, 1);
            collapse = collapse * collapse * (3 - 2 * collapse);
            stack.translate(0, -.2f * collapse, .25f * collapse);
            stack.mulPose(com.mojang.math.Axis.XP.rotationDegrees((1 - prone) * 78f * collapse));
            stack.mulPose(com.mojang.math.Axis.ZP.rotationDegrees((bot.getId() % 2 == 0 ? 1 : -1) * 14f * collapse));
        }
        if (prone > 0) {
            stack.translate(0, .33f * prone, 1.04f * prone);
            stack.mulPose(com.mojang.math.Axis.XP.rotationDegrees(-90f * prone));
        }
    }

    private PlayerSkin skin(CombatBot bot) {
        CompoundTag data = bot.skinData();
        if (data.isEmpty()) return null;
        var client = Minecraft.getInstance();
        var connection = client.getConnection();
        var online = connection == null ? null : connection.getPlayerInfo(data.getString("name"));
        if (online != null && !data.contains("url")) return online.getSkin();
        if (data.contains("url")) {
            var cached = skins.get(bot);
            if (cached == null || cached.data() != data || cached.texture().isDone() && cached.texture().getNow(null) == null) {
                cached = new CachedSkin(data, remoteSkin(client, data));
                skins.put(bot, cached);
            }
            var texture = cached.texture().getNow(null);
            return texture == null && online != null ? online.getSkin() : texture;
        }
        if (!data.contains("profile")) return null;
        var cached = skins.get(bot);
        if (cached == null || cached.data() != data) {
            var future = ResolvableProfile.CODEC.parse(NbtOps.INSTANCE, data.get("profile")).result()
                    .map(profile -> client.getSkinManager().getOrLoad(profile.gameProfile()).exceptionally(error -> null))
                    .orElseGet(() -> CompletableFuture.completedFuture(null));
            cached = new CachedSkin(data, future);
            skins.put(bot, cached);
        }
        return cached.texture().getNow(null);
    }

    private static final Map<String, CompletableFuture<PlayerSkin>> remote = new java.util.LinkedHashMap<>();

    private static CompletableFuture<PlayerSkin> remoteSkin(Minecraft client, CompoundTag data) {
        String url = data.getString("url");
        try {
            if (!SkinLookup.trustedTexture(java.net.URI.create(url)) || !url.startsWith("https://")) {
                return CompletableFuture.completedFuture(null);
            }
        } catch (IllegalArgumentException error) {
            return CompletableFuture.completedFuture(null);
        }
        String key = url + "#" + data.getBoolean("slim");
        var existing = remote.get(key);
        if (existing != null) {
            if (!existing.isDone() || existing.getNow(null) != null) return existing;
            remote.remove(key);
        }
        if (remote.size() >= 512) {
            remote.entrySet().removeIf(entry -> entry.getValue().isDone() && entry.getValue().getNow(null) == null);
            if (remote.size() >= 512) remote.remove(remote.keySet().iterator().next());
        }
        String hash = com.google.common.hash.Hashing.sha256().hashUnencodedChars(key).toString();
        var location = FieldRadio.id("skins/" + hash);
        var cache = new java.io.File(client.gameDirectory, "assets/fieldradio-skins/" + hash + ".png");
        var future = new CompletableFuture<PlayerSkin>();
        future.completeOnTimeout(null, 60, java.util.concurrent.TimeUnit.SECONDS);
        remote.put(key, future);
        var type = data.getBoolean("slim") ? PlayerSkin.Model.SLIM : PlayerSkin.Model.WIDE;
        client.getTextureManager().register(location, new HttpTexture(cache, url, TEXTURE, true,
                () -> future.completeAsync(() -> new PlayerSkin(location, url, null, null,
                        type == PlayerSkin.Model.SLIM || BotModel.slimPixels(cache) ? PlayerSkin.Model.SLIM : PlayerSkin.Model.WIDE,
                        false), net.minecraft.Util.backgroundExecutor())));
        return future;
    }

    private static final class SkinOverlay extends net.minecraft.client.renderer.entity.layers.RenderLayer<CombatBot, BotModel> {
        SkinOverlay(BotRenderer parent) { super(parent); }

        @Override public void render(PoseStack stack, MultiBufferSource buffers, int light, CombatBot bot,
                                     float stride, float movement, float delta, float age, float yaw, float pitch) {
            if (bot.isInvisible()) return;
            var vertices = buffers.getBuffer(net.minecraft.client.renderer.RenderType.entityTranslucent(getTextureLocation(bot)));
            int overlay = net.minecraft.client.renderer.entity.LivingEntityRenderer.getOverlayCoords(bot, 0);
            var model = getParentModel();
            var chest = bot.getItemBySlot(net.minecraft.world.entity.EquipmentSlot.CHEST);
            boolean uniform = UniformModel.NARROW == null && model.narrowArms && !chest.isEmpty()
                    && net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(chest.getItem()).getNamespace().equals("minerp");
            for (var part : model.outerParts()) {
                if (uniform && (part == model.rightSleeve || part == model.leftSleeve
                        || part == model.rightCloth || part == model.leftCloth)) continue;
                part.visible = true;
                part.skipDraw = false;
                part.render(stack, vertices, light, overlay);
            }
        }
    }

    static final class BotModel extends PlayerModel<CombatBot> {
        private final ModelPart right, left, rightCloth, leftCloth;
        private final java.util.List<ModelPart> bentParts, straightParts, straightOuter, bentOuter;
        float elbow;
        float weaponRest;
        Vector3f coverGrip;
        float coverYaw, coverPitch;
        private final ModelPart thighR = leg(0,16,0), thighL = leg(16,48,0);
        private final ModelPart pantsR = leg(0,32,.25f), pantsL = leg(0,48,.25f);
        private boolean knees;
        static boolean slimPixels(java.io.File file) {
            try (var stream = new java.io.FileInputStream(file);
                 var image = com.mojang.blaze3d.platform.NativeImage.read(stream)) {
                if (image.getWidth() != 64 || image.getHeight() != 64) return false;
                for (int y = 20; y < 32; y++) {
                    if ((image.getPixelRGBA(53,y) >>> 24) == 0) return false;
                    for (int x = 54; x < 56; x++)
                        if ((image.getPixelRGBA(x,y) >>> 24) != 0 || (image.getPixelRGBA(x-8,y+32) >>> 24) != 0)
                            return false;
                }
                return true;
            } catch (java.io.IOException | RuntimeException ignored) {
                return false;
            }
        }

        private final boolean narrowArms;

        private static ModelPart leg(int u, int v, float extra) {
            var mesh = new net.minecraft.client.model.geom.builders.MeshDefinition();
            var padding = new net.minecraft.client.model.geom.builders.CubeDeformation(extra);
            var thigh = mesh.getRoot().addOrReplaceChild("thigh",
                    net.minecraft.client.model.geom.builders.CubeListBuilder.create().texOffs(u,v)
                            .addBox(-2,0,-2,4,6,4,padding), net.minecraft.client.model.geom.PartPose.ZERO);
            thigh.addOrReplaceChild("shin", net.minecraft.client.model.geom.builders.CubeListBuilder.create()
                    .texOffs(u,v+6).addBox(-2,0,-2,4,6,4,padding), net.minecraft.client.model.geom.PartPose.offset(0,6,0));
            return mesh.getRoot().bake(64,64).getChild("thigh");
        }

        static void rigidLeg(ModelPart part, float flex, int side) {
            part.yScale = Mth.cos(flex);
        }

        private static void knee(ModelPart part, ModelPart base, float flex) {
            part.copyFrom(base);
            part.xRot -= flex;
            part.getChild("shin").xRot = 2 * flex;
        }

        private static void reach(ModelPart part, ModelPart base, BotMotion.Reach pose) {
            part.copyFrom(base);
            var angles = pose.shoulder().getEulerAnglesZYX(new Vector3f());
            part.setRotation(angles.x, angles.y, angles.z);
            pose.forearm().getEulerAnglesZYX(angles);
            part.getChild("forearm").setRotation(angles.x, angles.y, angles.z);
        }

        BotModel(ModelPart root, boolean slim) {
            super(root, slim);
            narrowArms = slim;
            right = arm(true, slim, 40, 16, 0);
            left = arm(false, slim, 32, 48, 0);
            rightCloth = arm(true, slim, 40, 32, .25f);
            leftCloth = arm(false, slim, 48, 48, .25f);
            bentParts = java.util.List.of(body, right, left, rightLeg, leftLeg);
            straightParts = java.util.List.of(body, rightArm, leftArm, rightLeg, leftLeg);
            straightOuter = java.util.List.of(hat, jacket, rightSleeve, leftSleeve, rightPants, leftPants);
            bentOuter = java.util.List.of(hat, jacket, rightCloth, leftCloth, rightPants, leftPants);
        }

        @Override public void copyPropertiesTo(HumanoidModel<CombatBot> target) {
            super.copyPropertiesTo(target);
            if (narrowArms) {
                target.rightArm.xScale *= .82f;
                target.leftArm.xScale *= .82f;
            }
        }

        private static ModelPart arm(boolean right, boolean slim, int u, int v, float extra) {
            var mesh = new net.minecraft.client.model.geom.builders.MeshDefinition();
            int width = slim ? 3 : 4;
            int x = right ? 1 - width : -1;
            var padding = new net.minecraft.client.model.geom.builders.CubeDeformation(extra);
            var upper = mesh.getRoot().addOrReplaceChild("upper",
                    net.minecraft.client.model.geom.builders.CubeListBuilder.create().texOffs(u, v)
                            .addBox(x, -2, -2, width, 6, 4, padding),
                    net.minecraft.client.model.geom.PartPose.ZERO);
            upper.addOrReplaceChild("forearm",
                    net.minecraft.client.model.geom.builders.CubeListBuilder.create().texOffs(u, v + 6)
                            .addBox(x, 0, -2, width, 6, 4, padding),
                    net.minecraft.client.model.geom.PartPose.offset(0, 4, 0));
            return mesh.getRoot().bake(64, 64).getChild("upper");
        }

        @Override protected Iterable<ModelPart> headParts() { return java.util.List.of(head); }

        @Override protected Iterable<ModelPart> bodyParts() {
            if (knees) return java.util.List.of(body, elbow > 0 ? right : rightArm, elbow > 0 ? left : leftArm, thighR, thighL);
            return elbow > 0 ? bentParts : straightParts;
        }

        java.util.List<ModelPart> outerParts() {
            if (knees) return java.util.List.of(hat, jacket, elbow > 0 ? rightCloth : rightSleeve,
                    elbow > 0 ? leftCloth : leftSleeve, pantsR, pantsL);
            return elbow > 0 ? bentOuter : straightOuter;
        }

        private static void bend(ModelPart part, ModelPart original, float amount) {
            part.copyFrom(original);
            part.visible = original.visible;
            part.xRot += amount * .6f;
            part.getChild("forearm").setRotation(-amount, 0, 0);
        }

        @Override public void setupAnim(CombatBot bot, float stride, float movement, float age, float yaw, float pitch) {
            elbow = 0;
            knees = false;
            rightLeg.yScale = leftLeg.yScale = 1;
            coverGrip = null;
            crouching = false;
            swimAmount = 0;
            super.setupAnim(bot, stride, movement, age, yaw, pitch);
            float delta = Mth.clamp(age - bot.tickCount, 0, 1);
            float prone = bot.isPassenger() ? 0 : bot.pronePose(delta);
            float step = stride * .6662f;
            float walk = bot.isPassenger() ? 0f : Mth.clamp(movement, 0, 1);
            float grounded = bot.onGround() ? 1f : 0f;
            float run = Mth.clamp((bot.motionPose(delta) - .30f) / .55f, 0, 1);
            float crouch = bot.isPassenger() ? 0 : bot.lowPose(delta) * (1 - prone);
            run *= 1 - crouch;
            walk *= 1 - .52f * crouch;
            float cycle = Mth.sin(step);
            float aim = bot.aimPose(delta);
            aim = aim * aim * (3 - 2 * aim);
            float rest = bot.restPose(delta) * (1 - prone) * (1 - aim);
            weaponRest = rest;
            float lift = Math.max(0, cycle);
            float oppositeLift = Math.max(0, -cycle);
            float counter = Mth.cos(step);
            float turn = Mth.clamp(Mth.wrapDegrees(bot.getYRot() - bot.yRotO) * .012f, -.16f, .16f);
            float upright = bot.isPassenger() ? 0f : (1 - prone);
            float bob = (.5f + .5f * Mth.cos(2 * step - .65f)) * walk * (.42f + run * .58f) * grounded;
            body.yRot = counter * walk * .10f * upright;
            body.zRot = (cycle * walk * .045f - turn) * upright;
            body.xRot = (walk * (.10f + run * .16f) + crouch * .22f) * upright;
            body.y = (bob + crouch * 2f) * upright;
            if (!bot.isPassenger()) {
                float reach = walk * grounded;
                rightLeg.xRot = Mth.lerp(prone, BotMotion.stride(step, run) * reach, cycle * walk * .24f);
                leftLeg.xRot = Mth.lerp(prone, BotMotion.stride(step + Mth.PI, run) * reach, -cycle * walk * .24f);
                rightLeg.zRot = Mth.lerp(prone, .025f + turn * .35f, .14f);
                leftLeg.zRot = Mth.lerp(prone, -.025f + turn * .35f, -.14f);
                rightLeg.y = 12f + crouch * 2f - lift * lift * walk * (1.1f + run * .5f) * upright;
                leftLeg.y = 12f + crouch * 2f - oppositeLift * oppositeLift * walk * (1.1f + run * .5f) * upright;
                rightLeg.z = Mth.lerp(prone, lift * walk * .8f, 0);
                leftLeg.z = Mth.lerp(prone, oppositeLift * walk * .8f, 0);
                if (!bot.onGround() && !bot.isInWater()) {
                    float falling = Mth.clamp((float) -bot.getDeltaMovement().y, 0, 1);
                    body.xRot = -.10f + falling * .15f;
                    rightLeg.xRot = -.45f + falling * .25f;
                    leftLeg.xRot = .35f;
                }
            }
            if (!bot.isPassenger() && bot.isInWater()) {
                float stroke = Mth.sin(age * .22f);
                body.xRot = .18f;
                rightArm.xRot = -2f + stroke * .65f;
                leftArm.xRot = -2f - stroke * .65f;
                rightLeg.xRot = stroke * .35f;
                leftLeg.xRot = -stroke * .35f;
            }
            var neck = BotMotion.neck(yaw, pitch, prone);
            head.setRotation(neck.x, neck.y, neck.z);
            float facing = Mth.clamp(Mth.wrapDegrees(yaw), -65, 65) * Mth.DEG_TO_RAD;
            if (crouch > 0) {
                knees = bot.getItemBySlot(net.minecraft.world.entity.EquipmentSlot.LEGS).isEmpty()
                        && bot.getItemBySlot(net.minecraft.world.entity.EquipmentSlot.FEET).isEmpty();
                var lowR=BotMotion.sneak(step,walk,true);
                var lowL=BotMotion.sneak(step,walk,false);
                float drop=lowR.drop()*crouch;
                rightLeg.y=Mth.lerp(crouch,rightLeg.y,12+lowR.drop());
                leftLeg.y=Mth.lerp(crouch,leftLeg.y,12+lowL.drop());
                rightLeg.xRot=Mth.lerp(crouch,rightLeg.xRot,lowR.angle());
                leftLeg.xRot=Mth.lerp(crouch,leftLeg.xRot,lowL.angle());
                rightLeg.z+=.8f*crouch;
                leftLeg.z+=.8f*crouch;
                if(knees) {
                    knee(thighR,rightLeg,lowR.bend()*crouch);
                    knee(pantsR,rightLeg,lowR.bend()*crouch);
                    knee(thighL,leftLeg,lowL.bend()*crouch);
                    knee(pantsL,leftLeg,lowL.bend()*crouch);
                } else {
                    rigidLeg(rightLeg,lowR.bend()*crouch,-1);
                    rigidLeg(leftLeg,lowL.bend()*crouch,1);
                }
                body.y=drop+bob*(1-crouch);
                body.z=-1.2f*crouch;
                body.xRot+=.05f*crouch;
                body.yRot+=.14f*crouch;
                rightArm.y = leftArm.y = 2 + body.y;
            } else body.z = 0;
            head.y = body.y;
            head.z = body.z;
            head.zRot += body.zRot * .28f;
            hat.copyFrom(head);
            jacket.copyFrom(body);
            rightPants.copyFrom(rightLeg);
            leftPants.copyFrom(leftLeg);
            if (bot.getMainHandItem().isEmpty() || bot.isInWater() && !bot.isPassenger()) {
                if (!bot.isInWater()) {
                rightArm.xRot = Mth.lerp(prone, rightArm.xRot, -1.15f + Mth.sin(step) * walk * .24f);
                leftArm.xRot = Mth.lerp(prone, leftArm.xRot, -1.15f - Mth.sin(step) * walk * .24f);
                }
                rightSleeve.copyFrom(rightArm);
                leftSleeve.copyFrom(leftArm);
                return;
            }

            float recoil = bot.recoilPose(delta);
            float reload = bot.reloadPose(delta);
            float sway = cycle * walk * (.06f + run * .06f) * (1 - aim * .75f);
            float breath = Mth.sin(age * 0.105f) * Mth.lerp(aim, .018f, .008f);
            var pose = BotMotion.profile(bot.carryStyle());
            float pace = run * walk * upright;
            float ready = Mth.lerp(pace, pose.ready(), pose.running()) + sway * pose.sway();
            rightArm.xRot = Mth.lerp(aim, ready, -1.57f + pitch * Mth.DEG_TO_RAD) - recoil * pose.kick() * .24f + breath;
            leftArm.xRot = Mth.lerp(aim, ready + pose.offset(), -1.53f + pitch * Mth.DEG_TO_RAD) - recoil * pose.kick() * .21f + breath;
            rightArm.yRot = Mth.lerp(aim, -.26f, head.yRot - .12f);
            leftArm.yRot = Mth.lerp(aim, pose.inward(), head.yRot + pose.inward() * .76f);
            float elevation = Mth.clamp(pitch * Mth.DEG_TO_RAD, -.95f, .95f);
            rightArm.xRot = Mth.lerp(prone, rightArm.xRot, -Mth.PI + elevation - recoil * .12f);
            leftArm.xRot = Mth.lerp(prone, leftArm.xRot, -3.08f + elevation - recoil * .08f);
            rightArm.yRot *= 1 - prone;
            leftArm.yRot *= 1 - prone;
            rightArm.zRot = -0.06f + Mth.sin(step) * walk * .04f * (1 - prone);
            rightArm.zRot = Mth.lerp(prone, rightArm.zRot, .14f - facing);
            leftArm.zRot = Mth.lerp(prone, .13f, -.67f - facing);
            if (reload >= 0) {
                var motion = BotMotion.reload(reload);
                float tilt = motion.tilt() * (1 - .68f * prone);
                rightArm.xRot += .36f * tilt - .08f * motion.settle();
                rightArm.yRot -= .32f * tilt;
                rightArm.zRot += .46f * tilt;
                leftArm.xRot += .28f * tilt + .9f * motion.reach() - .22f * motion.settle();
                leftArm.yRot += .22f * tilt - .5f * motion.reach();
                leftArm.zRot += .18f * tilt;
                head.xRot += .13f * tilt;
            }
            float sprint = run * walk * (1 - aim) * upright * (1 - rest);
            rightArm.yRot -= sprint * .12f;
            leftArm.yRot -= sprint * .12f;
            rightArm.zRot -= sprint * .13f;
            head.zRot -= aim * .085f * upright;
            hat.copyFrom(head);
            if (rest > 0) {
                float swing = counter * walk * (.46f + run * .31f);
                float release = BotMotion.phase(rest, 0, .34f);
                float arc = Mth.sin(rest * Mth.PI);
                rightArm.xRot = BotMotion.carryArm(rest, bot.sidearm(), rightArm.xRot, -.05f - swing + breath);
                rightArm.yRot = Mth.lerp(release, rightArm.yRot, 0);
                rightArm.zRot = Mth.lerp(release, rightArm.zRot, .09f) + arc * (bot.sidearm() ? .12f : .32f);
                leftArm.xRot = Mth.lerp(release, leftArm.xRot, -.05f + swing + breath);
                leftArm.yRot = Mth.lerp(release, leftArm.yRot, 0);
                leftArm.zRot = Mth.lerp(release, leftArm.zRot, -.09f);
            }
            if (!bot.isPassenger() && prone < .01f && aim < .1f && reload < 0 && bot.activity().equals("scouting")) {
                rightArm.xRot -= .2f;
                leftArm.xRot -= .24f;
                leftArm.yRot += .12f;
            }
            if(!bot.isPassenger() && prone<.01f && aim<.1f && reload<0) {
                if(bot.activity().equals("signal")) {
                    leftArm.xRot=-2.25f;
                    leftArm.zRot=-.45f+.16f*Mth.sin(age*.4f);
                } else if(bot.activity().equals("healing")) {
                    leftArm.xRot=-1.05f+.16f*Mth.sin(age*.45f);
                    leftArm.yRot=.65f;
                    head.xRot=.4f;
                } else if(walk<.05f && rest<.1f) {
                    float inspect=Math.max(0,Mth.sin((age+bot.getId()*13)*.045f)-.8f)*5;
                    rightArm.xRot-=.33f*inspect;
                    leftArm.xRot-=.33f*inspect;
                    head.xRot+=.24f*inspect;
                }
            }
            rightArm.y = leftArm.y = 2 + body.y;
            rightArm.z = body.z + 5 * Mth.sin(body.yRot);
            leftArm.z = 2 * body.z - rightArm.z;
            float kick = recoil * pose.kick() * 2.4f;
            rightArm.z += kick * upright;
            leftArm.z += kick * upright;
            rightArm.y += kick * prone;
            leftArm.y += kick * prone;
            head.z = body.z + kick * .22f * upright;
            if(!bot.isPassenger() && prone<.01f) {
                float limp=Mth.clamp(1-2*bot.getHealth()/bot.getMaxHealth(),0,1)*walk;
                rightLeg.xRot*=1-.6f*limp;
                body.zRot+=limp*.14f*Math.max(0,cycle);
                if(rest>.7f && bot.level().isRainingAt(bot.blockPosition()))head.xRot+=.12f*rest;
                if(rest>.7f && bot.level().isNight())head.yRot+=.12f*Mth.sin(age*.055f)*rest;
            }
            hat.copyFrom(head);
            rightArm.z -= prone * 1.8f;
            leftArm.z -= prone * 1.5f;
            if (bot.blindPose() && prone == 0) {
                rightArm.xRot = -2.13f + sway;
                leftArm.xRot = -1.96f + sway;
                rightArm.yRot = -.24f;
                leftArm.yRot = .66f;
                head.xRot += .22f;
                hat.copyFrom(head);
            }
            if (bot.coverSide() != 0 && prone == 0 && reload < 0) {
                int side = bot.coverSide();
                coverYaw = head.yRot;
                coverPitch = pitch * Mth.DEG_TO_RAD - recoil * .07f;
                var goal = BotMotion.coverOffset(side, yaw).add(0, body.y + 2, 0)
                        .add(new Vector3f(0, 0, -4 + kick).rotateY(coverYaw));
                boolean useRight = side == 2 || goal.x <= 0;
                for (int sign : new int[]{-1, 1}) {
                    boolean r = sign < 0;
                    var base = r ? rightArm : leftArm;
                    var root = new Vector3f(base.x, base.y, base.z);
                    var target = r == useRight ? goal : side == 2
                            ? new Vector3f(goal).add(2, 1, -2)
                            : new Vector3f(sign, body.y + 6, -5);
                    var result = BotMotion.reach(root, target, sign);
                    if (r == useRight) coverGrip = result.hand();
                    reach(r ? right : left, base, result);
                    reach(r ? rightCloth : leftCloth, base, result);
                    base.copyFrom(r ? right : left);
                }
                elbow = 1;
            }
            if(bot.coverSide()==0 && bot.getMainHandItem().getItem() instanceof com.atsuishio.superbwarfare.item.gun.GunItem) {
                String id=net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(bot.getMainHandItem().getItem()).getPath();
                var h=BotMotion.handling(id,bot.carryStyle());
                float amount=(1-rest)*upright;
                float settle=(1-aim)*amount;
                float gunLift=h.lift()*settle*(.4f+pace)+recoil*.045f*h.mass()*amount;
                rightArm.xRot-=gunLift;
                leftArm.xRot-=gunLift;
                rightArm.yRot+=turn*h.mass()*settle;
                leftArm.yRot+=turn*h.mass()*settle;
                float cycleShot=bot.cyclePose(delta)*amount;
                float change=reload<0?0:Mth.sin(Mth.PI*reload)*amount;
                float pull=change*h.reach();
                switch(h.action()) {
                    case BOLT -> {
                        rightArm.yRot-=.22f*cycleShot;
                        rightArm.zRot+=.19f*cycleShot;
                        rightArm.xRot+=.12f*cycleShot;
                        leftArm.xRot+=.09f*cycleShot;
                    }
                    case LEVER -> rightArm.xRot+=.21f*cycleShot;
                    case PUMP -> leftArm.z+=2.1f*cycleShot;
                    case BELT -> {leftArm.y-=pull*6;leftArm.zRot-=pull;rightArm.zRot+=pull;}
                    case TUBE -> {leftArm.xRot-=pull*2;leftArm.y-=pull*5;rightArm.xRot-=pull;}
                    case SLIDE -> {leftArm.yRot+=pull;leftArm.z-=pull*4;}
                    case ROTARY -> {rightArm.y+=amount;leftArm.y+=amount;leftArm.zRot-=pull;}
                    case MAGAZINE -> {leftArm.y+=pull*4;leftArm.yRot+=pull;rightArm.zRot+=pull*.6f;}
                }
            }
            boolean animated = bot.coverSide()==0 && prone<.01f && rest<.99f
                    && net.neoforged.fml.ModList.get().isLoaded("tacz") && net.neoforged.fml.ModList.get().isLoaded("playeranimator")
                    && TaczMotion.apply(this,bot,age,delta,aim,walk,run,crouch,rest,reload);
            if (!animated && bot.coverSide() == 0 && bot.getItemBySlot(net.minecraft.world.entity.EquipmentSlot.CHEST).isEmpty()
                    && bot.getOffhandItem().isEmpty() && bot.getMainArm() == net.minecraft.world.entity.HumanoidArm.RIGHT) {
                elbow = pose.bend() * (1 - rest) * upright * (1 - .72f * aim) * (1 + .18f * sprint);
                bend(right, rightArm, elbow);
                bend(rightCloth, rightArm, elbow);
                float support = elbow * pose.support();
                bend(left, leftArm, support);
                bend(leftCloth, leftArm, support);
            }
            body.xRot -= recoil * .045f * upright;
            if (bot.deathTime > 0) {
                float limp = Mth.clamp((bot.deathTime + delta) / 9f, 0, 1);
                rightArm.xRot = Mth.lerp(limp, rightArm.xRot, -.16f);
                leftArm.xRot = Mth.lerp(limp, leftArm.xRot, -.28f);
                rightArm.zRot = Mth.lerp(limp, rightArm.zRot, .28f);
                leftArm.zRot = Mth.lerp(limp, leftArm.zRot, -.34f);
                head.xRot = Mth.lerp(limp, head.xRot, .32f);
                rightLeg.xRot = Mth.lerp(limp, rightLeg.xRot, -.22f);
                leftLeg.xRot = Mth.lerp(limp, leftLeg.xRot, .12f);
                hat.copyFrom(head);
            }
            jacket.copyFrom(body);
            rightSleeve.copyFrom(rightArm);
            leftSleeve.copyFrom(leftArm);
        }
    }
}
