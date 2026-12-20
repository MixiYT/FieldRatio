package dev.fieldradio;

import com.mojang.authlib.GameProfile;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(FieldRadio.ID)
@PrefixGameTestTemplate(false)
public final class PlayerPreferenceScenarios {
    @GameTest(template = "range", batch = "field_player_preference")
    public static void playerFirstOnlyWhenVisibleAndEligible(GameTestHelper test) {
        var level = test.getLevel();
        var scoreboard = level.getScoreboard();
        var local = scoreboard.addPlayerTeam("player_pref_local");
        var other = scoreboard.addPlayerTeam("player_pref_other");
        for (int x = 2; x <= 8; x++) for (int z = 2; z <= 4; z++)
            for (int y = 2; y <= 4; y++) test.setBlock(x, y, z, Blocks.AIR);
        var bot = test.spawn(FieldRadio.BOT.get(), new BlockPos(2, 2, 2));
        var nearby = test.spawn(FieldRadio.BOT.get(), new BlockPos(2, 2, 4));
        bot.assign(local);
        nearby.assign(other);
        var player = new FakePlayer(level, new GameProfile(UUID.randomUUID(), "FRPriorityTest"));
        Vec3 at = Vec3.atBottomCenterOf(test.absolutePos(new BlockPos(8, 2, 2)));
        player.moveTo(at.x, at.y, at.z);
        level.addNewPlayer(player);
        scoreboard.addPlayerToTeam(player.getScoreboardName(), other);
        try {
            bot.tickCount = 0;
            test.assertTrue(bot.distanceToSqr(nearby) < bot.distanceToSqr(player)
                    && bot.hasLineOfSight(nearby) && bot.hasLineOfSight(player),
                    "both contacts are visible and the other NPC is nearer");
            bot.setTarget(nearby);
            test.assertTrue(bot.findTarget() == player, "visible eligible player outranks the nearer current NPC");
            bot.setLastHurtByMob(nearby);
            test.assertTrue(bot.findTarget() == player, "recent NPC contact cannot displace a visible player on a scan");
            bot.tickCount = (Math.floorMod(bot.getId(), 20) + 1) % 20;
            if (bot.tickCount == 0) bot.tickCount = 1;
            test.assertTrue(bot.findTarget() == player, "recent NPC contact cannot displace a visible player between scans");
            bot.tickCount = 0;
            for (int y = 2; y <= 4; y++) test.setBlock(5, y, 2, Blocks.STONE);
            test.assertFalse(bot.hasLineOfSight(player), "the wall hides the player");
            test.assertTrue(bot.findTarget() == nearby, "when the player is hidden, fall back to the visible NPC");
            for (int y = 2; y <= 4; y++) test.setBlock(5, y, 2, Blocks.AIR);
            scoreboard.addPlayerToTeam(player.getScoreboardName(), local);
            test.assertTrue(!CombatBot.hostile(bot, player) && bot.findTarget() == nearby,
                    "an allied visible player never overrides an eligible NPC");
            scoreboard.addPlayerToTeam(player.getScoreboardName(), other);
            bot.orders().apply(bot, BotOrders.Action.RETURN_FIRE, bot.blockPosition(), false, null);
            test.assertTrue(bot.findTarget() == nearby, "existing response-only order still controls eligibility");
        } finally {
            var team = scoreboard.getPlayersTeam(player.getScoreboardName());
            if (team != null) scoreboard.removePlayerFromTeam(player.getScoreboardName(), team);
            level.removePlayerImmediately(player, Entity.RemovalReason.DISCARDED);
        }
        test.succeed();
    }
}
