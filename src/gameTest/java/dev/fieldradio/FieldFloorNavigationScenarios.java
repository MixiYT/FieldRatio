package dev.fieldradio;

import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** Pure waypoint checks: only friendly unarmed NPCs and blocks in a temporary game world. */
@GameTestHolder(FieldRadio.ID)
@PrefixGameTestTemplate(false)
public final class FieldFloorNavigationScenarios {
    private static final BlockPos LOWER = new BlockPos(15, 6, 8);
    private static final BlockPos UPPER = new BlockPos(16, 10, 10);
    private static final BlockPos CENTER = new BlockPos(12, 6, 8);
    private static final String MAP = "fieldmap_floor_markers";

    private static List<CombatBot> start(GameTestHelper t, boolean sealed) {
        t.assertBlockPresent(Blocks.LODESTONE, LOWER.below());
        t.assertBlockPresent(Blocks.LODESTONE, UPPER.below());
        t.assertBlockPresent(Blocks.AIR, new BlockPos(11,10,5));
        if(sealed)for(int x=11;x<=12;x++)for(int y=10;y<=12;y++)t.setBlock(x,y,5,Blocks.BRICKS);
        var scoreboard=t.getLevel().getScoreboard();
        String key=sealed?"floor_qa_closed":"floor_qa_open";
        var team=scoreboard.getPlayerTeam(key);
        if(team==null)team=scoreboard.addPlayerTeam(key);
        var bots=List.of(t.spawn(FieldRadio.BOT.get(),new BlockPos(1,2,3)),
            t.spawn(FieldRadio.BOT.get(),new BlockPos(1,2,5)));
        var center=t.absolutePos(CENTER);
        for(var bot:bots) {
            bot.assign(team);
            bot.orders().assign(BotOrders.Action.ASSAULT,center,center,10);
        }
        return bots;
    }

    private static boolean stoodNear(CombatBot bot, BlockPos marker) {
        return bot.onGround() && Math.abs(bot.getY()-marker.getY())<.6
            && Math.hypot(bot.getX()-marker.getX()-.5,bot.getZ()-marker.getZ()-.5)<2.1;
    }

    private static final class Evidence {
        final boolean[] lower={false,false}, upper={false,false};
        int levels,visited;
        boolean falseProgress;
        boolean bothBeforeCompletion, twoSeparateAssignments;
        void sample(GameTestHelper t, List<CombatBot> bots) {
            for(int i=0;i<bots.size();i++) {
                var bot=bots.get(i);
                lower[i] |= stoodNear(bot,t.absolutePos(LOWER));
                upper[i] |= stoodNear(bot,t.absolutePos(UPPER));
            }
            var first=ObjectiveLevels.inspect(bots.get(0));
            var second=ObjectiveLevels.inspect(bots.get(1));
            if(first!=null && second!=null && first.assigned()!=null && second.assigned()!=null) {
                twoSeparateAssignments |= first.assigned().getY()!=second.assigned().getY();
            }
            for(var s:new ObjectiveLevels.Snapshot[]{first,second}) {
                if(s!=null) {
                    levels=Math.max(levels,s.levels());
                    visited=Math.max(visited,s.visited());
                }
            }
            int physicallyObserved=(lower[0]||lower[1]?1:0)+(upper[0]||upper[1]?1:0);
            falseProgress |= visited>physicallyObserved;
            boolean finished=bots.stream().anyMatch(bot->bot.orders().mission==BotOrders.Action.DEFEND);
            falseProgress |= finished && physicallyObserved<2;
            bothBeforeCompletion |= finished && physicallyObserved==2;
        }
    }

    @GameTest(template=MAP,batch="floor_nav_open",timeoutTicks=690)
    public static void twoBotsVisitSeparateMarkersAboveGround(GameTestHelper t) {
        var bots=start(t,false);
        var evidence=new Evidence();
        t.onEachTick(()->evidence.sample(t,bots));
        t.succeedWhen(()->{
            t.assertTrue(evidence.levels==2,"objective did not find both marked floors: "+evidence.levels);
            t.assertTrue(!evidence.falseProgress,"marker credited before any player-shaped NPC physically reached that floor");
            t.assertTrue(evidence.lower[0] && evidence.upper[1] || evidence.lower[1] && evidence.upper[0],
                "different NPCs must physically visit the two markers, bots: "+bots.get(0).blockPosition()+" "+bots.get(1).blockPosition());
            t.assertTrue(evidence.twoSeparateAssignments,"two NPCs were never assigned distinct floors concurrently");
            t.assertTrue(evidence.visited==2,"both floors must be registered: "+evidence.visited);
            t.assertTrue(evidence.bothBeforeCompletion,"progression must finish only after both visits");
            bots.forEach(CombatBot::discard);
        });
    }

    @GameTest(template=MAP,batch="floor_nav_closed",timeoutTicks=720)
    public static void sealedUpperMarkerIsNotCredited(GameTestHelper t) {
        var bots=start(t,true);
        var evidence=new Evidence();
        t.onEachTick(()->evidence.sample(t,bots));
        t.runAfterDelay(650,()->t.succeedIf(()->{
            t.assertTrue(evidence.levels==2,"sealed marker should still be detected");
            t.assertTrue(evidence.lower[0] || evidence.lower[1],"lower floor was never reached");
            t.assertTrue(!evidence.upper[0] && !evidence.upper[1],"fixture did not seal the upper floor");
            t.assertTrue(evidence.visited==1 && !evidence.falseProgress,"sealed marker was incorrectly credited: "+evidence.visited);
            t.assertTrue(bots.stream().noneMatch(bot->bot.orders().mission==BotOrders.Action.DEFEND),
                "objective was marked complete with an inaccessible floor");
            bots.forEach(CombatBot::discard);
        }));
    }

    @GameTest(template=MAP,batch="floor_nav_inferred",timeoutTicks=850)
    public static void unmarkedBuildingStillRequiresUpperFloors(GameTestHelper t) {
        var bots=start(t,false);
        t.setBlock(LOWER.below(),Blocks.BIRCH_PLANKS);
        t.setBlock(UPPER.below(),Blocks.DARK_OAK_PLANKS);
        final int[] levels={0},visited={0};
        final boolean[] lower={false},upper={false},premature={false};
        t.onEachTick(()->{
            var anchor=t.absolutePos(BlockPos.ZERO);
            for(var bot:bots) {
                var cell=bot.blockPosition().subtract(anchor);
                lower[0] |= bot.onGround() && cell.getY()==LOWER.getY() && cell.getX()>=6 && cell.getZ()>=5;
                upper[0] |= bot.onGround() && cell.getY()==UPPER.getY() && cell.getX()>=11 && cell.getZ()>=5;
            }
            for(var bot:bots) {
                var s=ObjectiveLevels.inspect(bot);
                if(s!=null) {
                    levels[0]=Math.max(levels[0],s.levels());
                    visited[0]=Math.max(visited[0],s.visited());
                }
                premature[0] |= bot.orders().mission==BotOrders.Action.DEFEND && !(lower[0] && upper[0]);
            }
        });
        t.succeedWhen(()->{
            t.assertTrue(levels[0]>=2 && visited[0]>=2,"unmarked building did not earn at least two floor visits: "+
                visited[0]+"/"+levels[0]);
            t.assertTrue(lower[0] && upper[0] && !premature[0],"both actual upper rooms must be visited before completion");
            t.assertTrue(bots.stream().anyMatch(bot->bot.orders().mission==BotOrders.Action.DEFEND),
                "ordinary stairs should allow completion");
            bots.forEach(CombatBot::discard);
        });
    }
}
