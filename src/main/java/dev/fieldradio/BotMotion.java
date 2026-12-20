package dev.fieldradio;

import net.minecraft.util.Mth;

final class BotMotion {
    private BotMotion() {}

    static void syncArmorArms(net.minecraft.client.model.HumanoidModel<?> source, net.minecraft.client.model.HumanoidModel<?> armor) {
        armor.rightArm.xScale = source.rightArm.xScale;
        armor.leftArm.xScale = source.leftArm.xScale;
    }

    static org.joml.Vector3f coverOffset(int side, float headRelativeYaw) {
        float angle = headRelativeYaw * Mth.DEG_TO_RAD;
        return side == 2 ? new org.joml.Vector3f(0, -10.4f, 0)
                : new org.joml.Vector3f(side * 12.8f * Mth.cos(angle), 0, -side * 12.8f * Mth.sin(angle));
    }

    record Reach(org.joml.Quaternionf shoulder, org.joml.Quaternionf forearm, org.joml.Vector3f hand) {}

    static Reach reach(org.joml.Vector3f root, org.joml.Vector3f goal, float outward) {
        var axis = new org.joml.Vector3f(goal).sub(root);
        float distance = Mth.clamp(axis.length(), 2.1f, 9.95f);
        if (axis.lengthSquared() < .0001f) axis.set(0, 0, -1);
        axis.normalize();
        var pole = new org.joml.Vector3f(outward * .6f, 1, .35f);
        pole.fma(-pole.dot(axis), axis);
        if (pole.lengthSquared() < .0001f) pole.set(0, 0, 1).cross(axis);
        float along = (distance * distance - 20) / (2 * distance);
        var joint = new org.joml.Vector3f(axis).mul(along).fma(
                (float)Math.sqrt(Math.max(0, 16 - along * along)), pole.normalize());
        var end = new org.joml.Vector3f(axis).mul(distance);
        var upper = new org.joml.Quaternionf().rotationTo(new org.joml.Vector3f(0,1,0), joint);
        var lower = new org.joml.Quaternionf().rotationTo(new org.joml.Vector3f(0,1,0), new org.joml.Vector3f(end).sub(joint));
        return new Reach(upper, new org.joml.Quaternionf(upper).conjugate().mul(lower), end.add(root));
    }

    static org.joml.Vector3f neck(float yaw, float pitch, float prone) {
        float turn = Mth.clamp(Mth.wrapDegrees(yaw), -65, 65) * Mth.DEG_TO_RAD;
        float tilt = Mth.clamp(pitch, -65, 65) * Mth.DEG_TO_RAD;
        float angle = prone * Mth.HALF_PI;
        return new org.joml.Quaternionf().rotationX(-angle).rotateY(turn)
                .rotateX(tilt * (1 - .5f * prone) + .12f * prone)
                .getEulerAnglesZYX(new org.joml.Vector3f());
    }

    static float pulse(float t) {
        return phase(t, 0, .16f) - phase(t, .16f, .8f) - .07f * (phase(t, .65f, .83f) - phase(t, .83f, 1));
    }

    record Reload(float tilt, float reach, float settle) {}

    static Reload reload(float t) {
        return new Reload(phase(t, 0, .22f) - phase(t, .8f, 1),
                phase(t, .14f, .4f) - phase(t, .43f, .7f),
                phase(t, .65f, .76f) - phase(t, .76f, .91f));
    }

    record Pose(float ready, float running, float offset, float inward, float bend,
                float support, float sway, float kick) {}

    private static final Pose RIFLE = new Pose(-.86f, -1.32f, -.07f, .74f, .92f, .68f, .76f, .35f);
    private static final Pose SNIPER = new Pose(-.78f, -1.39f, -.12f, .68f, .84f, .48f, .55f, .49f);
    private static final Pose SUPPORT = new Pose(-.99f, -1.25f, -.16f, .69f, 1.05f, .56f, .48f, .28f);
    private static final Pose SHOTGUN = new Pose(-.90f, -1.34f, -.11f, .72f, .98f, .61f, .84f, .52f);
    private static final Pose SMG = new Pose(-1.03f, -1.43f, .02f, .86f, 1.19f, .84f, .95f, .22f);
    private static final Pose PISTOL = new Pose(-.65f, -1.14f, 0, .98f, .85f, 1f, 1f, .31f);
    private static final Pose LAUNCHER = new Pose(-1.28f, -1.47f, -.09f, .62f, .66f, .55f, .38f, .42f);

    // Third-person crouch keys adapted to a two-link leg. Both segments are six pixels long.
    record Sneak(float angle,float bend,float drop) {}
    static Sneak sneak(float step,float speed,boolean right) {
        float phase=(step/(2*Mth.PI))%1;
        if(phase<0)phase++;
        float[] keys=right?RIGHT_LOW:LEFT_LOW;
        float frame=phase*4;
        int i=Math.min(3,(int)frame);
        float moving=Mth.clamp(speed*2.7f,0,1);
        float degrees=Mth.lerp((1-Mth.cos((frame-i)*Mth.PI))*.5f,keys[i],keys[i+1]);
        float angle=Mth.lerp(moving,right?39.3f:-5.74f,degrees)*Mth.DEG_TO_RAD;
        float lift=Math.max(0,Mth.sin(phase*2*Mth.PI)*(right?1:-1))*moving;
        float drop=3.65f+.22f*moving*Mth.cos(phase*4*Mth.PI);
        float bend=(float)Math.acos(Mth.clamp((12-drop-lift*1.35f)/(12*Mth.cos(angle)),0,1));
        return new Sneak(angle,bend,drop);
    }
    private static final float[] RIGHT_LOW={34.29f,26.76f,-8.84f,9,34.29f};
    private static final float[] LEFT_LOW={-.75f,9,34.23f,26.92f,-.75f};

    enum Action { MAGAZINE, SLIDE, BOLT, PUMP, BELT, TUBE, ROTARY, LEVER }
    record Handling(Action action,float mass,float lift,float reach) {}

    static Handling handling(String gun,CombatBot.Style style) {
        return switch(gun) {
            case "glock_17","glock_18","mp_443","m_1911","taser" -> new Handling(Action.SLIDE,.6f,.06f,.28f);
            case "awm","m_98b","mosin_nagant","k_98","hunting_rifle","ntw_20","sentinel" ->
                    new Handling(Action.BOLT,gun.equals("ntw_20")?1.9f:1.35f,.08f,.18f);
            case "marlin" -> new Handling(Action.LEVER,1.08f,.08f,.19f);
            case "m_870","homemade_shotgun","m_79" -> new Handling(Action.PUMP,1.1f,.12f,.25f);
            case "m_60","m_2_hb","devotion" -> new Handling(Action.BELT,1.55f,.13f,.29f);
            case "javelin","igla_9k38","rpg","ql_1031" -> new Handling(Action.TUBE,1.6f,.18f,.31f);
            case "minigun" -> new Handling(Action.ROTARY,1.8f,.2f,.21f);
            case "mp_5","vector" -> new Handling(Action.MAGAZINE,.74f,.06f,.18f);
            case "ak_47","ak_12","rpk" -> new Handling(Action.MAGAZINE,1.14f,.12f,.27f);
            case "qbz_95","qbz_191" -> new Handling(Action.MAGAZINE,.97f,.08f,.32f);
            case "mk_14","svd","sks" -> new Handling(Action.MAGAZINE,1.24f,.1f,.22f);
            case "aa_12" -> new Handling(Action.MAGAZINE,1.3f,.14f,.28f);
            default -> new Handling(Action.MAGAZINE,weaponWeight(gun,style),.075f,.2f);
        };
    }

    static String upperClip(float reload,float fire,float aim,float walk,float run,float crouch,boolean melee) {
        if(reload>=0)return "reload_upper";
        if(fire>=0)return aim>.5f?"aim_fire_upper":"normal_fire_upper";
        if(melee)return "melee_upper";
        if(aim>.5f)return "aim_upper";
        if(walk<.08f)return "hold_upper";
        if(crouch>.4f)return "crouch_walk_upper";
        return run>.5f?"run_upper":"walk_upper";
    }

    static float weaponWeight(String gun,CombatBot.Style style) {
        return switch(gun) {
            case "glock_17","m1911" -> .52f;
            case "deagle" -> .85f;
            case "mp5","vector" -> .72f;
            case "m4a1","hk416d" -> .92f;
            case "ak47","akm" -> 1.12f;
            case "m700","ai_awp" -> 1.32f;
            case "m249","minigun","barrett_m82a1" -> 1.65f;
            default -> switch(style) {
                case PISTOL -> .6f;
                case SMG -> .8f;
                case SNIPER,SUPPORT,LAUNCHER -> 1.4f;
                default -> 1;
            };
        };
    }

    static Pose profile(CombatBot.Style style) {
        return switch (style) {
            case RIFLE -> RIFLE;
            case SNIPER -> SNIPER;
            case SUPPORT -> SUPPORT;
            case SHOTGUN -> SHOTGUN;
            case SMG -> SMG;
            case PISTOL -> PISTOL;
            case LAUNCHER -> LAUNCHER;
        };
    }

    static org.joml.Vector3f grip(float side, float bend) {
        return new org.joml.Vector3f(-side, 6, -2).rotateX(-bend).add(0, 4, 0).rotateX(.6f * bend);
    }

    static float phase(float t, float start, float end) {
        float x = Mth.clamp((t - start) / (end - start), 0, 1);
        return x * x * (3 - 2 * x);
    }

    static float attachment(float t, boolean pistol) {
        return pistol ? phase(t, .28f, .62f) : phase(t, .32f, .68f);
    }

    static float carryArm(float t, boolean pistol, float ready, float swing) {
        float reach = Mth.lerp(phase(t, 0, .43f), ready, pistol ? .06f : -2.72f);
        return Mth.lerp(phase(t, .68f, 1), reach, swing);
    }

    static float stride(float step, float run) {
        // Contact, compression, passing, toe-off and recovery, sampled cyclically.
        float t = step * 4 / Mth.PI;
        int i = Mth.floor(t);
        float u = t - i;
        return Mth.lerp(run, sample(WALK, i, u), sample(RUN, i, u));
    }

    private static final float[] WALK = {.48f, .32f, -.06f, -.45f, -.55f, -.31f, .01f, .28f};
    private static final float[] RUN = {.88f, .66f, -.18f, -.84f, -.96f, -.52f, .08f, .52f};

    private static float sample(float[] keys, int i, float t) {
        return Mth.catmullrom(t, keys[(i - 1) & 7], keys[i & 7], keys[(i + 1) & 7], keys[(i + 2) & 7]);
    }
}
