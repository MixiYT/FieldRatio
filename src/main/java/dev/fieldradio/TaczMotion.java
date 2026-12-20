package dev.fieldradio;

import com.tacz.guns.api.TimelessAPI;
import com.tacz.guns.api.item.IGun;
import com.tacz.guns.compat.playeranimator.animation.PlayerAnimatorAssetManager;
import dev.kosmx.playerAnim.api.layered.KeyframeAnimationPlayer;
import dev.kosmx.playerAnim.core.data.KeyframeAnimation;
import dev.kosmx.playerAnim.api.TransformType;
import dev.kosmx.playerAnim.core.util.Vec3f;
import java.lang.reflect.Method;
import java.util.Optional;
import java.util.WeakHashMap;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;

/** Client only. TaCZ owns the resource cache and replaces clips when gun packs reload. */
final class TaczMotion {
    private static final WeakHashMap<CombatBot,TaczMotion> states=new WeakHashMap<>();
    private static Method lookup;
    private static boolean warned;
    private KeyframeAnimation last;
    private ResourceLocation lastGun;
    private KeyframeAnimationPlayer sampler;
    private int frame;
    private float since;
    private Pose fromRight, fromLeft, right, left;
    private record Pose(float x,float y,float z,float pitch,float yaw,float roll) {
        Pose(ModelPart p) {this(p.x,p.y,p.z,p.xRot,p.yRot,p.zRot);}
        private static float lerpAngle(float t,float a,float b) {
            return a+t*Mth.wrapDegrees((b-a)*Mth.RAD_TO_DEG)*Mth.DEG_TO_RAD;
        }
        void blend(ModelPart p,float factor) {
            p.x=Mth.lerp(factor,x,p.x);p.y=Mth.lerp(factor,y,p.y);p.z=Mth.lerp(factor,z,p.z);
            p.xRot=lerpAngle(factor,pitch,p.xRot);
            p.yRot=lerpAngle(factor,yaw,p.yRot);
            p.zRot=lerpAngle(factor,roll,p.zRot);
        }
    }

    private static KeyframeAnimation clip(ResourceLocation id,String name) throws ReflectiveOperationException {
        if(lookup==null) {
            lookup=PlayerAnimatorAssetManager.class.getDeclaredMethod("getAnimations",ResourceLocation.class,String.class);
            lookup.setAccessible(true);
        }
        var result=(Optional<?>)lookup.invoke(PlayerAnimatorAssetManager.get(),id,name);
        return (KeyframeAnimation)result.orElse(null);
    }

    static boolean apply(BotRenderer.BotModel model,CombatBot b,float age,float delta,float aim,float walk,
                         float run,float crouch,float rest,float reload) {
        var stack=b.getMainHandItem();
        var gun=IGun.getIGunOrNull(stack);
        if(gun==null || b.activity().equals("signal") || b.activity().equals("healing"))return false;
        try {
            var display=TimelessAPI.getGunDisplay(stack).orElse(null);
            if(display==null || display.getPlayerAnimator3rd()==null)return false;
            float fire=b.firePhase(delta);
            String name=BotMotion.upperClip(reload,fire,aim,walk,run,crouch,b.swinging);
            var data=clip(display.getPlayerAnimator3rd(),name);
            if(data==null)return false;
            var state=states.computeIfAbsent(b,ignored -> new TaczMotion());
            float progress=reload>=0?reload:fire>=0?fire:b.swinging?b.getAttackAnim(delta):-1;
            state.sample(model,b,data,age,progress,aim,rest,gun.getGunId(stack),name);
            return true;
        } catch(ReflectiveOperationException | RuntimeException | LinkageError failure) {
            if(!warned)com.mojang.logging.LogUtils.getLogger().warn("NPC animation fallback",failure);
            warned=true;
            return false;
        }
    }

    static void arm(KeyframeAnimationPlayer player,float partial,String name,ModelPart part) {
        var pos=player.get3DTransform(name,TransformType.POSITION,partial,new Vec3f(part.x,part.y,part.z));
        var rot=player.get3DTransform(name,TransformType.ROTATION,partial,new Vec3f(part.xRot,part.yRot,part.zRot));
        part.setPos(pos.getX(),pos.getY(),pos.getZ());
        part.setRotation(rot.getX(),rot.getY(),rot.getZ());
    }

    static void recoil(ModelPart arm, float kick, float aim, float yaw) {
        float rise = kick * Mth.lerp(aim, .14f, .09f);
        followAim(arm, -rise, 0);
        arm.x -= Mth.sin(yaw) * kick * 1.6f;
        arm.z += Mth.cos(yaw) * kick * 1.6f;
    }

    static void followAim(ModelPart arm, float pitch, float yaw) {
        var aim = new org.joml.Quaternionf().rotationYXZ(yaw, pitch, 0);
        var pivot = aim.transform(new org.joml.Vector3f(arm.x, arm.y - 2, arm.z));
        var orientation = aim.mul(new org.joml.Quaternionf().rotationZYX(arm.zRot, arm.yRot, arm.xRot));
        var basis = new org.joml.Matrix3f().set(orientation);
        double horizontal = Math.hypot(basis.m00(), basis.m01());
        float x = horizontal > 1e-5 ? (float) Math.atan2(basis.m12(), basis.m22()) : 0;
        float y = (float) Math.atan2(-basis.m02(), horizontal);
        float z = horizontal > 1e-5 ? (float) Math.atan2(basis.m01(), basis.m00())
                : (float) Math.atan2(-basis.m10(), basis.m11());
        arm.setPos(pivot.x, pivot.y + 2, pivot.z);
        arm.setRotation(x, y, z);
    }

    private void sample(BotRenderer.BotModel m,CombatBot b,KeyframeAnimation data,float age,float phase,
                        float aim,float rest,ResourceLocation gun,String name) {
        boolean changed=data!=last || !gun.equals(lastGun);
        lastGun=gun;
        if(changed) {
            since=age;
            fromRight=right;fromLeft=left;
        }
        int length=Math.max(1,data.endTick);
        float time=phase>=0?Math.min(length-.001f,phase*length):(age-since)%length;
        int tick=Math.max(0,(int)time);
        if(changed || tick!=frame) {
            sampler=new KeyframeAnimationPlayer(data,tick);
            frame=tick;
            last=data;
        }
        sampler.setupAnim(time-tick);
        var r=m.rightArm;var l=m.leftArm;
        var fallbackR=new Pose(r);var fallbackL=new Pose(l);
        try {
            arm(sampler,time-tick,"rightArm",r);
            arm(sampler,time-tick,"leftArm",l);
            float weight=BotMotion.weaponWeight(gun.getPath(),b.carryStyle());
            float sway=Mth.sin(age*.12f)*.014f*weight*(1-aim);
            r.xRot += sway;
            l.xRot += sway;
            if(name.equals("reload_upper")) {
                float reach=Mth.sin(phase*Mth.PI);
                l.xRot+=reach*.17f*weight;
                r.zRot-=reach*.09f*weight;
            }
            if(name.equals("hold_upper") && b.getTarget()==null) {
                float inspect=Mth.clamp((Mth.sin(age*.036f+b.getId())-.85f)*7,0,1);
                r.zRot+=.28f*inspect;l.zRot+=.28f*inspect;
                r.xRot-=.18f*inspect;l.xRot-=.18f*inspect;
            }
            if(fromRight!=null && !name.contains("fire")) {
                float fade=Mth.clamp((age-since)/3,0,1);
                fromRight.blend(r,fade);fromLeft.blend(l,fade);
            }
            right=new Pose(r);left=new Pose(l);
        } finally {
            float mix=right==null?0:1-rest;
            if (right != null && (name.startsWith("aim") || name.contains("fire") || aim > 0 && !name.contains("reload"))) {
                float tracking = name.contains("fire") ? 1 : aim;
                followAim(r, m.head.xRot * tracking, m.head.yRot * tracking);
                followAim(l, m.head.xRot * tracking, m.head.yRot * tracking);
            }
            if (right != null && !name.contains("reload")) {
                float kick = b.recoilPose(age - b.tickCount) * BotMotion.profile(b.carryStyle()).kick();
                recoil(r, kick, aim, m.head.yRot);
                recoil(l, kick, aim, m.head.yRot);
            }
            fallbackR.blend(r,mix);fallbackL.blend(l,mix);
        }
    }
}
