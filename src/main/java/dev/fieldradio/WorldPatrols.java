package dev.fieldradio;

import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.scores.PlayerTeam;
import net.neoforged.neoforge.event.tick.LevelTickEvent;

final class WorldPatrols {
    private static final String EXPIRES = "fieldradio_patrol_expires";

    static boolean isPatrol(CombatBot bot) { return bot.getPersistentData().contains(EXPIRES); }

    static boolean expired(CombatBot bot) {
        var tag = bot.getPersistentData();
        return tag.contains(EXPIRES) && tag.getLong(EXPIRES) <= bot.level().getGameTime();
    }

    static void tick(LevelTickEvent.Post event) {
        if (!(event.getLevel() instanceof ServerLevel level) || !RadioConfig.BOTS.get()
                || level.getGameTime() % 1200 != 0 || !level.dimension().equals(ServerLevel.OVERWORLD)) return;
        String faction = RadioConfig.PATROL_TEAM.get();
        if (faction.isBlank()) return;
        var team = level.getScoreboard().getPlayerTeam(faction);
        if (team == null) return;
        var rival = level.getScoreboard().getPlayerTeam(RadioConfig.PATROL_RIVAL.get());
        int groups = 0;
        for (var player : level.players()) {
            if (groups >= 4) break;
            if (player.isSpectator() || player.isCreative() || player.getTeam() == team
                    || player.getTeam() == null && !RadioConfig.BOTS_TARGET_UNASSIGNED.get()
                    || player.getTeam() != null && Alliances.of(level).has(team.getName(), player.getTeam().getName())) continue;
            if (!level.getEntitiesOfClass(CombatBot.class, player.getBoundingBox().inflate(112),
                    b -> b.getPersistentData().contains(EXPIRES)).isEmpty()) continue;
            BlockPos center = player.blockPosition();
            BlockPos start = null;
            for (int attempt = 0; attempt < 8 && start == null; attempt++) {
                double angle = level.random.nextDouble() * Math.TAU;
                start = surface(level, center.offset((int)(48 * Math.cos(angle)), 0, (int)(48 * Math.sin(angle))));
            }
            if (start == null) continue;
            int spawned = spawn(level, team, start, center);
            if (spawned > 0) groups++;
            if (spawned > 0 && rival != null && rival != team && !Alliances.of(level).has(team.getName(), rival.getName())) {
                BlockPos other = surface(level, start.offset(18, 0, 4));
                if (other != null && level.players().stream().noneMatch(p -> other.distToCenterSqr(p.position()) < 32 * 32))
                    spawn(level, rival, other, start);
            }
        }
    }

    private static BlockPos surface(ServerLevel level, BlockPos column) {
        if (!level.hasChunkAt(column) || !level.getWorldBorder().isWithinBounds(column)) return null;
        var position = level.getHeightmapPos(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, column);
        if (!level.getBlockState(position.below()).isSolidRender(level, position.below())
                || !level.getFluidState(position).isEmpty()) return null;
        return position;
    }

    private static int spawn(ServerLevel level, PlayerTeam team, BlockPos start, BlockPos toward) {
        int count = 0;
        String unit = "patrol-" + UUID.randomUUID().toString().substring(0, 8);
        var end = surface(level, start.offset(Integer.signum(toward.getX()-start.getX()) * 12, 0,
                Integer.signum(toward.getZ()-start.getZ()) * 12));
        if (end == null) return 0;
        for (int i = 0; i < 3; i++) {
            var position = surface(level, start.offset(i * 2, 0, 0));
            if (position == null || level.players().stream().anyMatch(p -> position.distToCenterSqr(p.position()) < 32*32)
                    || !level.getEntitiesOfClass(LivingEntity.class, new AABB(position).inflate(.5)).isEmpty()) continue;
            var bot = FieldRadio.BOT.get().create(level);
            var gun = BotCommands.gun(level, ResourceLocation.fromNamespaceAndPath("superbwarfare", "m_4"));
            if (bot == null || gun.isEmpty()) continue;
            bot.moveTo(position.getX()+.5, position.getY(), position.getZ()+.5, 0, 0);
            if (!level.noCollision(bot)) continue;
            bot.equip(gun);
            bot.setTraining(3);
            bot.profile(i == 0 ? "commander" : "soldier", unit);
            bot.orders().apply(bot, BotOrders.Action.PATROL, end, false, null);
            bot.orders().apply(bot, BotOrders.Action.PATROL, start, true, null);
            bot.getPersistentData().putLong(EXPIRES, level.getGameTime()+7200);
            if (level.addFreshEntity(bot)) { bot.assign(team); count++; }
        }
        return count;
    }
}

