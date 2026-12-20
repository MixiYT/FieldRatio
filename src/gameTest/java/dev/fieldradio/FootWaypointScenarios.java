package dev.fieldradio;

import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(FieldRadio.ID)
@PrefixGameTestTemplate(false)
public final class FootWaypointScenarios {
    private static void passage(GameTestHelper t) {
        for(int x=3;x<=11;x++)for(int z=5;z<=7;z++)for(int y=1;y<=4;y++) {
            boolean wall=y==1 || y==4 || z!=6 || x==3 || x==11 || x==6;
            t.setBlock(x,y,z,wall ? Blocks.STONE : Blocks.AIR);
        }
    }

    @GameTest(template="range",batch="foot_waypoint")
    public static void wallIsNotWaypointArrival(GameTestHelper t) {
        passage(t);
        var bot=t.spawn(FieldRadio.BOT.get(),new BlockPos(5,2,6));
        var dst=t.absolutePos(new BlockPos(7,2,6));
        bot.setPos(Vec3.atBottomCenterOf(t.absolutePos(new BlockPos(5,2,6))));
        t.assertTrue(!FootWaypoint.reached(bot,dst,false),"wall separates two cells in the arrival radius");
        t.setBlock(6,2,6,Blocks.AIR);
        t.setBlock(6,3,6,Blocks.AIR);
        t.assertTrue(FootWaypoint.reached(bot,dst,false),"same distance on an open floor is valid");
        t.assertTrue(!FootWaypoint.reached(bot,dst,true),"an exact work cell still requires the correct block");
        t.assertTrue(!FootWaypoint.reached(bot,bot.blockPosition().above(2),false),"not on another floor");
        t.succeed();
    }

    @GameTest(template="range",batch="foot_waypoint",timeoutTicks=280)
    public static void guardReturnsToReopenedPost(GameTestHelper t) {
        passage(t);
        var bot=t.spawn(FieldRadio.BOT.get(),new BlockPos(5,2,6));
        bot.assign(t.getLevel().getScoreboard().addPlayerTeam("waypoint_guard"));
        var dst=t.absolutePos(new BlockPos(10,2,6));
        bot.orders().apply(bot,BotOrders.Action.HOLD,dst,false,null);
        t.runAfterDelay(60,()->{
            t.assertTrue(bot.distanceToSqr(Vec3.atBottomCenterOf(dst))>4,"guard has not crossed solid stone");
            t.setBlock(6,2,6,Blocks.AIR);
            t.setBlock(6,3,6,Blocks.AIR);
        });
        t.succeedWhen(()->{
            t.assertTrue(dst.equals(bot.orders().destination()),"preserves assigned post");
            t.assertTrue(FootWaypoint.reached(bot,dst,false),"walked back to post after the passage reopened");
        });
    }
}
