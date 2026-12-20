package dev.fieldradio;

import java.util.List;
import net.neoforged.neoforge.common.ModConfigSpec;

final class RadioConfig {
    static final ModConfigSpec.BooleanValue DEBUG_TPS, DEBUG_VEHICLES;
    static final ModConfigSpec.DoubleValue RETREAT_RATIO;
    static final ModConfigSpec.IntValue TRAINING, DETECTION, MEMORY, COVER_RADIUS;
    static final ModConfigSpec.BooleanValue RELOAD_SOUNDS, LEARNING, INFINITE_INFANTRY_AMMO, BOT_TRACERS, BOT_CHUNKS;
    static final ModConfigSpec.IntValue BOT_CHUNK_RADIUS;
    static final ModConfigSpec.BooleanValue VOICES, WOUNDS;
    static final ModConfigSpec.IntValue HEAVY_RELOAD;
    static final ModConfigSpec.DoubleValue TURRET_SPEED;
    static final ModConfigSpec.BooleanValue INFINITE_BUILDING;
    static final ModConfigSpec.BooleanValue MONSTERS, SHARE, LOOT;
    static final ModConfigSpec.IntValue BOMB_RADIUS, BOMB_DAMAGE, DEFENSE_RADIUS, RADIO_RANGE;
    static final ModConfigSpec.BooleanValue EARTHWORKS, AUTO_SUPPORT, SQUADS;
    static final ModConfigSpec.ConfigValue<String> PATROL_TEAM, PATROL_RIVAL;
    static final int MAX_COOLDOWN_SECONDS = 600;
    static final ModConfigSpec SPEC;
    static final ModConfigSpec.BooleanValue GUNFIRE, AMBIENT_DAMAGE,
            RADIO, OPERATORS_ONLY, RADIO_BLOCK_DAMAGE, BOMB_BLOCK_DAMAGE, ARTILLERY, AIRSTRIKE, NUCLEAR, NUCLEAR_OPS,
            BOTS, BOTS_TARGET_UNASSIGNED, BOTS_TARGET_CREATIVE, BOTS_INFINITE_VEHICLE_AMMO;
    static final ModConfigSpec.IntValue MIN_SHELL_SECONDS, MAX_SHELL_SECONDS, MIN_SHOT_SECONDS,
            MAX_SHOT_SECONDS, HEARING_RANGE, SMOKE_SECONDS, RANGE, COOLDOWN, ARTILLERY_ROUNDS, ARTILLERY_INTERVAL, AIR_ROUNDS,
            FORMATION, WAVES, NUCLEAR_RADIUS, PLANE_HEALTH, BOMBER_HEALTH, AIR_APPROACH, ARTILLERY_APPROACH,
            SHELLS_PER_EVENT, BURSTS_PER_EVENT, MIN_BURST_SHOTS, MAX_BURST_SHOTS, DROP_HEIGHT_BONUS;
    static final ModConfigSpec.DoubleValue GUN_VOLUME, IMPACT_VOLUME, SMOKE_DENSITY, BOMB_POWER, ARTILLERY_POWER;
    static final ModConfigSpec.ConfigValue<List<? extends String>> FRONT_WEAPONS, FRONT_SHELLS;

    static {
        var b = new ModConfigSpec.Builder();
        b.push("ambience");
        GUNFIRE = b.define("gunfire", true);
        AMBIENT_DAMAGE = b.comment("Let background mortar shells deal damage to entities. They never break terrain.")
                .define("entityDamage", false);
        MIN_SHELL_SECONDS = b.defineInRange("shellMinSeconds", 5, 1, 600);
        MAX_SHELL_SECONDS = b.defineInRange("shellMaxSeconds", 10, 1, 600);
        MIN_SHOT_SECONDS = b.defineInRange("gunfireMinSeconds", 3, 1, 600);
        MAX_SHOT_SECONDS = b.defineInRange("gunfireMaxSeconds", 6, 1, 600);
        SHELLS_PER_EVENT = b.comment("Shells in a background salvo. Set to 0 for gunfire-only zones.")
                .defineInRange("shellsPerSalvo", 3, 0, 12);
        BURSTS_PER_EVENT = b.comment("Separate weapon bursts placed across the zone each cycle.")
                .defineInRange("burstsPerCycle", 2, 0, 8);
        MIN_BURST_SHOTS = b.defineInRange("shotsPerBurstMin", 4, 1, 16);
        MAX_BURST_SHOTS = b.defineInRange("shotsPerBurstMax", 7, 1, 16);
        var guns = FrontSound.ids();
        FRONT_WEAPONS = b.comment("SBW sound sets used in background bursts. An empty list disables gunfire.")
                .defineListAllowEmpty("gunfireWeapons", guns, guns::contains);
        var shells = List.of("mortar", "rocket", "cannon", "grenade");
        FRONT_SHELLS = b.comment("SBW projectile types in background salvos. An empty list disables background shells.")
                .defineListAllowEmpty("shellTypes", shells, shells::contains);
        HEARING_RANGE = b.defineInRange("activationRange", 112, 16, 256);
        GUN_VOLUME = b.defineInRange("gunfireVolume", 0.65, 0, 2);
        IMPACT_VOLUME = b.defineInRange("backgroundImpactVolume", 0.85, 0, 2);
        b.pop().push("smoke");
        SMOKE_SECONDS = b.defineInRange("impactSeconds", 12, 0, 25);
        SMOKE_DENSITY = b.defineInRange("density", 1.0, 0, 2);
        b.pop().push("radio");
        BOMB_RADIUS = b.defineInRange("bombRadius", 6, 1, 22);
        BOMB_DAMAGE = b.defineInRange("bombDamage", 45, 1, 650);
        RADIO = b.define("enabled", true);
        ARTILLERY = b.define("artillery", true);
        AIRSTRIKE = b.define("airstrike", true);
        OPERATORS_ONLY = b.define("operatorsOnly", false);
        RADIO_BLOCK_DAMAGE = b.comment("Allow artillery to break terrain. Requires SBW explosion destruction.")
                .define("blockDamage", false);
        BOMB_BLOCK_DAMAGE = b.comment("Allow air strikes, including the strategic strike, to break terrain. Requires SBW explosion destruction.")
                .define("bombBlockDamage", false);
        BOMB_POWER = b.comment("Terrain destruction strength multiplier for bombs. Entity damage is unchanged.")
                .defineInRange("bombBlockPower", 1.0, 0, 3);
        ARTILLERY_POWER = b.comment("Terrain destruction strength multiplier for artillery.")
                .defineInRange("artilleryBlockPower", 1.0, 0, 3);
        RANGE = b.defineInRange("targetingRange", 96, 16, 192);
        COOLDOWN = b.comment("Seconds between support requests by the same player. 0 disables the cooldown.")
                .defineInRange("cooldownSeconds", 1, 0, MAX_COOLDOWN_SECONDS);
        ARTILLERY_INTERVAL = b.defineInRange("artilleryIntervalSeconds", 6, 1, 60);
        ARTILLERY_ROUNDS = b.defineInRange("artilleryRounds", 5, 1, 12);
        AIR_ROUNDS = b.comment("Bombs per aircraft in the cascade and wave presets.").defineInRange("airstrikeBombs", 3, 1, 5);
        FORMATION = b.defineInRange("aircraftPerGroup", 3, 2, 5);
        WAVES = b.defineInRange("waveCount", 2, 1, 4);
        PLANE_HEALTH = b.defineInRange("aircraftHealth", 65, 15, 300);
        BOMBER_HEALTH = b.defineInRange("heavyAircraftHealth", 120, 25, 500);
        AIR_APPROACH = b.comment("Preferred starting distance for aircraft. Limited by contiguous loaded terrain.")
                .defineInRange("aircraftApproachBlocks", 144, 96, 240);
        DROP_HEIGHT_BONUS = b.comment("Additional clearance above the terrain of the flight path during a strike.")
                .defineInRange("aircraftDropHeightBonus", 13, 0, 60);
        ARTILLERY_APPROACH = b.comment("Preferred horizontal launch distance for artillery called by the radio.")
                .defineInRange("artilleryApproachBlocks", 80, 24, 160);
        b.pop().push("strategic");
        NUCLEAR = b.define("enabled", true);
        NUCLEAR_OPS = b.define("operatorsOnly", true);
        NUCLEAR_RADIUS = b.defineInRange("blastRadiusBlocks", 32, 16, 48);
        b.pop().push("bots");
        RETREAT_RATIO = b.defineInRange("defenseRetreatRatio", 2.5, 1.5, 10);
        DETECTION = b.defineInRange("detectionRange", 192, 32, 512); MEMORY = b.defineInRange("memorySeconds", 30, 2, 120); COVER_RADIUS = b.defineInRange("coverSearchRadius", 20, 6, 40);
        TRAINING = b.defineInRange("training", 3, 1, 5);
        VOICES = b.define("radioVoices",true);
        WOUNDS = b.define("criticalWounds",true);
        HEAVY_RELOAD = b.defineInRange("heavyReloadSeconds",8,1,120);
        TURRET_SPEED = b.defineInRange("turretDegreesPerTick",1.5,0.1,12.0);
        INFINITE_BUILDING = b.define("infiniteBuildingResources",false);
        BOT_CHUNKS = b.define("chunkLoading",true);
        BOT_CHUNK_RADIUS = b.defineInRange("chunkRadius",2,1,8);
        BOT_TRACERS = b.define("tracers", true);
        INFINITE_INFANTRY_AMMO = b.comment("Refill infantry firearms without consuming supplies. Reloading still takes time.")
                .define("infiniteInfantryAmmo", true);
        LEARNING = b.comment("Allow individual soldiers to learn firing tempo from hostile hits.").define("learning", true);
        RELOAD_SOUNDS = b.define("reloadSounds", true);
        MONSTERS = b.define("monsters", true);
        SHARE = b.define("shareSupplies", true);
        LOOT = b.define("lootEnemies", true);
        SQUADS = b.define("squadAI", true);
        PATROL_TEAM = b.comment("Scoreboard team for roaming patrols. Empty disables spawning.").define("patrolTeam", "");
        PATROL_RIVAL = b.comment("Optional rival scoreboard team.").define("patrolRival", "");
        RADIO_RANGE = b.defineInRange("radioRange", 96, 0, 256);
        DEFENSE_RADIUS = b.defineInRange("defenseRadius", 8, 0, 24);
        EARTHWORKS = b.define("earthworks", false);
        AUTO_SUPPORT = b.define("autoArtillery", false);
        BOTS = b.define("enabled", true);
        BOTS_INFINITE_VEHICLE_AMMO = b.comment("Bots can shoot vehicle weapons without consuming vehicle ammunition.")
                .define("infiniteVehicleAmmo", false);
        BOTS_TARGET_UNASSIGNED = b.comment("Allow bots to target players who have not joined a team.")
                .define("targetUnassignedPlayers", true);
        BOTS_TARGET_CREATIVE = b.comment("Allow bots to aim and shoot at creative players. Creative players retain immunity.")
                .define("targetCreativePlayers", true);
        b.pop().push("debug");
        DEBUG_TPS = b.comment("Log server timing and NPC costs every 20 ticks and on slow ticks (logs/latest.log).")
                .define("tps", false);
        DEBUG_VEHICLES = b.comment("Log NPC driving decisions and coordinates every 5 ticks and on replanning (logs/latest.log).")
                .define("vehicles", false);
        SPEC = b.pop().build();
    }

    private RadioConfig() {}
}
