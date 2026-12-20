package dev.fieldradio;

import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(FieldRadio.ID)
@PrefixGameTestTemplate(false)
public final class DefenseObjectiveScenarios {
    private static final BlockPos MARKER = new BlockPos(10,2,6), POST = new BlockPos(4,2,6);

    private static CombatBot setup(GameTestHelper t,String team) {
        for(int x=2;x<=12;x++)for(int z=3;z<=9;z++){
            t.setBlock(x,1,z,Blocks.SMOOTH_STONE);
            for(int y=2;y<=4;y++) t.setBlock(x,y,z,Blocks.AIR);
        }
        var guard=t.spawn(FieldRadio.BOT.get(), POST);
        guard.assign(t.getLevel().getScoreboard().addPlayerTeam(team));
        guard.orders().assign(BotOrders.Action.DEFEND,t.absolutePos(MARKER),t.absolutePos(POST),8);
        guard.orders().duty=BotOrders.Duty.RESERVE;
        return guard;
    }

    private static void blockMarkerUntil(GameTestHelper t,String team,int delay) {
        var prop=t.spawn(EntityType.ARMOR_STAND, MARKER);
        var board=t.getLevel().getScoreboard();
        board.addPlayerToTeam(prop.getScoreboardName(),board.addPlayerTeam(team));
        t.runAfterDelay(delay,prop::discard);
    }

    @GameTest(template="range",batch="defense_marker",timeoutTicks=280)
    public static void clearedMarkerGetsOneVisitThenNpcReturns(GameTestHelper t) {
        var guard=setup(t,"marker_visit");
        var marker=t.absolutePos(MARKER);
        var post=t.absolutePos(POST);
        blockMarkerUntil(t,"marker_occupied",40);
        final boolean[] visited={false};
        t.onEachTick(()->{
            if(t.getTick()<40) t.assertTrue(!guard.activity().equals("objective_check"),"occupied marker is not visited");
            if(guard.blockPosition().equals(marker)) visited[0]=true;
        });
        t.succeedWhen(()->{
            t.assertTrue(guard.orders().mission==BotOrders.Action.DEFEND && guard.orders().route()==BotOrders.Route.HOLD
                && post.equals(guard.orders().destination()),"marker visit did not rewrite the order");
            t.assertTrue(visited[0] && guard.position().distanceToSqr(Vec3.atBottomCenterOf(post))<4.2
                && guard.activity().equals("return_post"),"expected marker visit then return to assigned post: "
                    + guard.blockPosition()+" status="+guard.activity());
            guard.discard();
        });
    }

    @GameTest(template="range",batch="defense_marker",timeoutTicks=160)
    public static void emptyMarkerAloneDoesNotPullNpcFromPost(GameTestHelper t) {
        var guard=setup(t,"marker_idle");
        var post=t.absolutePos(POST);
        t.runAfterDelay(85,()->{
            t.assertTrue(!guard.activity().equals("objective_check") && !guard.activity().equals("return_post")
                    && guard.position().distanceToSqr(Vec3.atBottomCenterOf(post))<4.2,
                    "an empty marker without recent occupation should not pull the NPC");
            guard.discard();
            t.succeed();
        });
    }
}
