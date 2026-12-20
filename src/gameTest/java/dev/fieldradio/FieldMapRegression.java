package dev.fieldradio;

import java.util.ArrayList;
import java.util.List;
import com.atsuishio.superbwarfare.entity.vehicle.base.VehicleEntity;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** Three bounded, authored test maps. Loads no player saves, requires no connected player. */
@GameTestHolder(FieldRadio.ID)
@PrefixGameTestTemplate(false)
public final class FieldMapRegression {
    private static CombatBot spawn(GameTestHelper t, int x, int y, int z) {
        var b=t.spawn(FieldRadio.BOT.get(), new BlockPos(x,y,z));
        var scoreboard=t.getLevel().getScoreboard();
        var team=scoreboard.getPlayerTeam("map_qa_friends");
        if(team==null) team=scoreboard.addPlayerTeam("map_qa_friends");
        b.assign(team);
        return b;
    }

    // GameTestHelper.relativePos in 1.21.1 applies a 180 degree turn for an unrotated
    // structure. These fixtures request Rotation.NONE, so subtract the structure anchor.
    private static BlockPos local(GameTestHelper t, BlockPos world) {
        return world.subtract(t.absolutePos(BlockPos.ZERO));
    }

    /** Tests actual entry into FOLLOW, not a direct PathNavigation#moveTo test. */
    @GameTest(template="fieldmap_open_plaza",batch="fieldmap_plaza",timeoutTicks=320)
    public static void plazaFollowersJoinMovingPlayer(GameTestHelper t) {
        var player=new net.neoforged.neoforge.common.util.FakePlayer(t.getLevel(),
            new com.mojang.authlib.GameProfile(java.util.UUID.randomUUID(),"FieldMapQA"));
        t.assertBlockPresent(Blocks.GRASS_BLOCK,new BlockPos(15,1,8));
        var a=t.absoluteVec(new Vec3(15.5,2,8.5));
        var b=t.absoluteVec(new Vec3(23.5,2,8.5));
        player.moveTo(a.x,a.y,a.z,0,0);
        t.getLevel().addNewPlayer(player);
        List<CombatBot> group=new ArrayList<>();
        for(int i=0;i<6;i++) {
            var bot=spawn(t,2,2,3+i*2);
            t.getLevel().getScoreboard().addPlayerToTeam(player.getScoreboardName(), t.getLevel().getScoreboard().getPlayerTeam("map_qa_friends"));
            bot.setCommander(player.getUUID());
            bot.orders().setPersonal(bot,BotOrders.Personal.FOLLOW,player.getUUID());
            group.add(bot);
        }
        // There is no client applying movement to this vanilla mock ServerPlayer.
        t.runAfterDelay(50,()->player.moveTo(b.x,b.y,b.z,0,0));
        t.succeedWhen(()->{
            t.assertTrue(t.getTick()>50,"leader has not moved yet");
            for(var bot:group) {
                t.assertTrue(bot.orders().personal()==BotOrders.Personal.FOLLOW,"lost FOLLOW");
                t.assertTrue(bot.isAlive() && bot.distanceToSqr(player)<=49,
                    "follower still outside arrival area: "+bot.blockPosition());
            }
            group.forEach(CombatBot::discard);
            t.getLevel().removePlayerImmediately(player,net.minecraft.world.entity.Entity.RemovalReason.DISCARDED);
        });
    }

    /** One NPC is displaced from its HOLD post; a continuous wall forces a real detour. */
    @GameTest(template="fieldmap_gatehouse",batch="fieldmap_gate",timeoutTicks=360)
    public static void displacedNpcReturnsToPostThroughGap(GameTestHelper t) {
        t.assertBlockPresent(Blocks.SMOOTH_STONE,new BlockPos(21,1,3));
        t.assertBlockPresent(Blocks.BRICKS,new BlockPos(12,2,6));
        t.assertBlockNotPresent(Blocks.BRICKS,new BlockPos(12,2,8));
        var bot=spawn(t,21,2,3);
        var post=t.absolutePos(new BlockPos(21,2,3));
        bot.orders().apply(bot,BotOrders.Action.HOLD,post,false,null);
        var displaced=t.absoluteVec(new Vec3(3.5,2,3.5));
        t.runAfterDelay(8,()->bot.moveTo(displaced.x,displaced.y,displaced.z,0,0));
        final boolean[] passed={false};
        t.onEachTick(()->{
            var at=local(t,bot.blockPosition());
            if(Math.abs(at.getX()-12)<=1 && at.getZ()>=7 && at.getZ()<=10)passed[0]=true;
        });
        t.succeedWhen(()->{
            t.assertTrue(t.getTick()>8 && passed[0],"did not pass the opening: "+local(t,bot.blockPosition()));
            t.assertTrue(bot.isAlive() && bot.position().distanceToSqr(Vec3.atBottomCenterOf(post))<=4.2,
                "did not return to post: "+local(t,bot.blockPosition()));
            t.assertTrue(bot.orders().route()==BotOrders.Route.HOLD && post.equals(bot.orders().destination()),"post forgotten");
            bot.discard();
        });
    }

    /** Physical civilian pickup must cross the gravel bridge, not merely plan a path. */
    @GameTest(template="fieldmap_canal_road",batch="fieldmap_canal",timeoutTicks=650)
    public static void pickupCrossesCanalOnRoad(GameTestHelper t) {
        var entity=BuiltInRegistries.ENTITY_TYPE.get(ResourceLocation.parse("superbwarfare:sodayo_pick_up")).create(t.getLevel());
        t.assertTrue(entity instanceof VehicleEntity,"SBW civilian pickup unavailable");
        var car=(VehicleEntity)entity;
        t.assertBlockPresent(Blocks.GRAVEL,new BlockPos(16,2,10));
        t.assertBlockPresent(Blocks.WATER,new BlockPos(16,2,3));
        var start=t.absoluteVec(new Vec3(4.5,3,10.5));
        car.moveTo(start.x,start.y,start.z,-90,0);
        car.setEnergy(car.getMaxEnergy());
        t.getLevel().addFreshEntity(car);
        var bot=spawn(t,4,3,10);
        t.assertTrue(bot.startRiding(car),"cannot seat driver");
        var end=t.absolutePos(new BlockPos(32,3,10));
        bot.orders().apply(bot,BotOrders.Action.MOVE,end,false,null);
        final boolean[] crossed={false},wet={false};
        t.onEachTick(()->{
            var pos=local(t,car.blockPosition());
            if(pos.getX()>=13 && pos.getX()<=22) {
                if(t.getLevel().getBlockState(t.absolutePos(new BlockPos(pos.getX(),2,pos.getZ()))).is(Blocks.GRAVEL))crossed[0]=true;
                if(car.isInWater())wet[0]=true;
            }
        });
        t.succeedWhen(()->{
            t.assertTrue(crossed[0] && !wet[0],"pickup did not stay on the bridge: "+local(t,car.blockPosition()));
            t.assertTrue(bot.getVehicle()==car && bot.orders().route()==BotOrders.Route.HOLD
                && local(t,car.blockPosition()).getX()>=26 && car.getDeltaMovement().horizontalDistance()<.08,
                "driver did not stop on far bank: "+local(t,car.blockPosition())+" "+bot.orders().route());
            bot.discard();
            car.discard();
        });
    }
}