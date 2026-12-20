package dev.fieldradio;

import net.minecraft.util.Mth;

record BotSkill(float error, int reaction, float turn, int pause) {
    private static final BotSkill[] LEVELS = {
            new BotSkill(3.8f, 26, 5, 24), new BotSkill(1.9f, 15, 8, 12),
            new BotSkill(1, 8, 12, 5), new BotSkill(.46f, 4, 16, 2), new BotSkill(0, 0, 22, 0)
    };

    static BotSkill of(int level) { return LEVELS[Math.clamp(level, 1, 5) - 1]; }
    static BotSkill current() { return of(RadioConfig.TRAINING.get()); }

    float approach(float from, float to) {
        float delta = Mth.wrapDegrees(to - from);
        return from + Mth.clamp(delta * .42f, -turn, turn);
    }

    static int length(CombatBot.Style style, boolean alternate) {
        return switch (style) {
            case RIFLE -> alternate ? 4 : 3;
            case SUPPORT -> alternate ? 12 : 9;
            case SMG -> alternate ? 7 : 5;
            default -> style.burst;
        };
    }

    static String reloadSound(CombatBot.Style style, String id) {
        return switch (id) {
            case "m_4", "ak_47", "ak_12", "hk_416", "mp_5", "m_60", "m_2_hb", "svd",
                    "vector", "qbz_95", "qbz_191", "aa_12", "glock_17", "awm" -> id + "_reload_empty";
            default -> switch (style) {
                case SUPPORT -> "m_60_reload_empty";
                case SHOTGUN -> "aa_12_reload_empty";
                case PISTOL -> "glock_17_reload_empty";
                case SNIPER -> "awm_reload_empty";
                case SMG -> "mp_5_reload_empty";
                case LAUNCHER -> "rpg_reload_empty";
                default -> "m_4_reload_empty";
            };
        };
    }
}
