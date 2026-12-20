package dev.fieldradio;

import com.atsuishio.superbwarfare.entity.projectile.FastThrowableProjectile;
import com.atsuishio.superbwarfare.data.gun.GunData;
import com.atsuishio.superbwarfare.entity.projectile.MissileProjectile;
import com.atsuishio.superbwarfare.entity.vehicle.base.VehicleEntity;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.GameType;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(FieldRadio.ID)
@PrefixGameTestTemplate(false)
public final class GameScenarios {
    @GameTest(template="range",batch="noise")
    public static void soundIsNotVision(GameTestHelper test) {
        var b=test.spawn(FieldRadio.BOT.get(),new BlockPos(2,2,2));
        var p=test.spawn(FieldRadio.BOT.get(),new BlockPos(6,2,2));
        b.assign(test.getLevel().getScoreboard().addPlayerTeam("ear_blue"));
        p.assign(test.getLevel().getScoreboard().addPlayerTeam("ear_red"));
        for(int y=1;y<=4;y++)test.setBlock(4,y,2,Blocks.STONE);
        ShotMemory.report(p,p.blockPosition(),2);
        test.assertTrue(b.hearing.sound==null,"outside sound range");
        ShotMemory.report(p,p.blockPosition(),10);
        test.assertTrue(b.hearing.sound!=null && b.getTarget()==null,"sound provides no target lock");
        b.orders().apply(b,BotOrders.Action.HOLD,b.blockPosition(),false,null);
        test.assertTrue(!b.hearing.investigate(b),"hold overrides noise");
        var budget=new SquadAI.SearchBudget();
        for(int i=0;i<6;i++)test.assertTrue(budget.acquire(1,false),"regular search");
        test.assertTrue(!budget.acquire(1,false) && budget.acquire(1,true) && budget.acquire(2,false),"reserve and reset");
        test.succeed();
    }

    @GameTest(template="range",batch="async_crew")
    public static void synchronousBotAndMount(GameTestHelper test) {
        var b=test.spawn(FieldRadio.BOT.get(),new BlockPos(2,2,2));
        var v=(VehicleEntity)BuiltInRegistries.ENTITY_TYPE.get(ResourceLocation.parse("superbwarfare:lav_25")).create(test.getLevel());
        test.assertTrue(BotSeats.needsServerThread(b) && !BotSeats.needsServerThread(v),"only bot initially protected");
        test.assertTrue(b.startRiding(v) && BotSeats.needsServerThread(v),"mount must tick on main thread");
        if(net.neoforged.fml.ModList.get().isLoaded("async")) {
            try {
                var policy=Class.forName("com.axalotl.async.common.ParallelProcessor").getMethod("shouldTickSynchronously",net.minecraft.world.entity.Entity.class);
                test.assertTrue(Boolean.TRUE.equals(policy.invoke(null,b)) && Boolean.TRUE.equals(policy.invoke(null,v)),"Async policy for crew and carrier");
            } catch(ReflectiveOperationException ex) { throw new AssertionError(ex); }
        }
        b.stopRiding();
        test.succeed();
    }

    @GameTest(template="range",batch="service_rescue")
    public static void commanderDispatchesMedic(GameTestHelper test) {
        var level=test.getLevel();
        var team=level.getScoreboard().addPlayerTeam("service_rescue");
        var officer=test.spawn(FieldRadio.BOT.get(),new BlockPos(2,2,2));
        var medic=test.spawn(FieldRadio.BOT.get(),new BlockPos(4,2,2));
        var patient=test.spawn(FieldRadio.BOT.get(),new BlockPos(5,2,2));
        for(var b:java.util.List.of(officer,medic,patient))b.assign(team);
        officer.profile("commander","med");
        medic.profile("medic","med");
        patient.profile("soldier","med");
        patient.setHealth(1);
        patient.service.down=500;
        medic.pack.setItem(0,new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.BREAD));
        officer.service.tick(officer);
        test.assertTrue(medic.service.assist(medic) && patient.getHealth()>1 && medic.service.assists==1,"commander dispatches free medic");
        test.succeed();
    }

    @GameTest(template="range",batch="conditional_route")
    public static void waitAtNextWaypoint(GameTestHelper test) {
        var b=test.spawn(FieldRadio.BOT.get(),new BlockPos(2,2,2));
        var o=b.orders();
        var end=b.blockPosition().east(8);
        o.apply(b,BotOrders.Action.MOVE,b.blockPosition().east(3),false,null);
        o.apply(b,BotOrders.Action.MOVE,end,true,null);
        o.condition(2);
        test.assertTrue(!o.waiting(b),"first leg starts without delay");
        o.arrive();
        var copy=new BotOrders();
        copy.load(o.save());
        for(int i=1;i<100;i++)test.assertTrue(copy.waiting(b),"must not depart early");
        test.assertTrue(!copy.waiting(b) && end.equals(copy.destination()),"release second leg after five seconds");
        copy.apply(b,BotOrders.Action.MOVE,end.west(),false,null);
        test.assertTrue(!copy.waiting(b),"replacement order clears conditions");
        test.succeed();
    }

    @GameTest(template="range",batch="service")
    public static void fieldSuccession(GameTestHelper test) {
        var level=test.getLevel();
        var team=level.getScoreboard().addPlayerTeam("service_team");
        var leader=test.spawn(FieldRadio.BOT.get(),new BlockPos(2,2,2));
        var veteran=test.spawn(FieldRadio.BOT.get(),new BlockPos(4,2,2));
        var medic=test.spawn(FieldRadio.BOT.get(),new BlockPos(5,2,2));
        var other=test.spawn(FieldRadio.BOT.get(),new BlockPos(6,2,2));
        for(var b:java.util.List.of(leader,veteran,medic,other))b.assign(team);
        leader.profile("commander","A");
        veteran.profile("soldier","A");
        medic.profile("medic","A");
        other.profile("soldier","B");
        other.setTraining(5);
        var point=veteran.blockPosition().north(6);
        veteran.orders().apply(veteran,BotOrders.Action.MOVE,point,false,null);
        leader.hurt(level.damageSources().generic(),100);
        test.assertTrue(veteran.role().equals("commander") && other.role().equals("soldier") && medic.role().equals("medic"),"local succession preserves specialists");
        test.assertTrue(point.equals(veteran.orders().destination()),"succession preserves player orders");
        test.succeed();
    }

    @GameTest(template="range",batch="wound")
    public static void fieldTreatment(GameTestHelper test) {
        var level=test.getLevel();
        var team=level.getScoreboard().addPlayerTeam("service_aid");
        var b=test.spawn(FieldRadio.BOT.get(),new BlockPos(3,2,3));
        var medic=test.spawn(FieldRadio.BOT.get(),new BlockPos(4,2,3));
        var enemy=test.spawnWithNoFreeWill(EntityType.ZOMBIE,new BlockPos(6,2,3));
        b.assign(team);medic.assign(team);medic.profile("medic","A");
        medic.pack.setItem(0,new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.BREAD));
        b.hurt(level.damageSources().mobAttack(enemy),b.getHealth()+1);
        test.assertTrue(b.isAlive() && b.service.down==600 && b.getHealth()==1,"survive critical hit");
        test.assertTrue(BotTeam.treat(medic,b) && !b.service.incapacitated(b) && b.service.down==0,"aid restores duty");
        var tag=new net.minecraft.nbt.CompoundTag();
        b.addAdditionalSaveData(tag);
        var restored=new BotService();
        restored.load(tag);
        long now=level.getGameTime();
        test.assertTrue(restored.wounds==1 && restored.penalty(b.blockPosition(),now)>0 && restored.penalty(b.blockPosition(),now+2400)==0,"persist and expire danger");
        test.succeed();
    }

    @GameTest(template = "range", batch = "air_orders")
    public static void pilotReplacesFlightAndLandingOrders(GameTestHelper test) {
        var bot = test.spawn(FieldRadio.BOT.get(), new BlockPos(4,2,4));
        var a = bot.blockPosition().east(20);
        var b = bot.blockPosition().west(20);
        bot.orders().apply(bot,BotOrders.Action.FLY,a,false,null);
        test.assertTrue(bot.orders().air == BotOrders.Air.FLY && bot.orders().destination().equals(a), "first flight");
        bot.orders().apply(bot,BotOrders.Action.LAND,b,false,null);
        test.assertTrue(bot.orders().air == BotOrders.Air.LAND && bot.orders().destination().equals(b), "landing replaces route");
        var saved = new BotOrders();
        saved.load(bot.orders().save());
        test.assertTrue(saved.air == BotOrders.Air.LAND && saved.destination().equals(b), "landing survives reload");
        bot.orders().air = BotOrders.Air.PARKED;
        bot.orders().apply(bot,BotOrders.Action.FLY,a,false,null);
        test.assertTrue(bot.orders().air == BotOrders.Air.FLY, "new flight releases parked aircraft");
        test.succeed();
    }

    @GameTest(template = "range", batch = "tacz_muzzle")
    public static void taczSpawnUsesCoverPoint(GameTestHelper test) {
        if (net.neoforged.fml.ModList.get().isLoaded("tacz")) TaczTestSupport.coverPoint(test);
        test.succeed();
    }

    @GameTest(template = "range", batch = "regroup_return")
    public static void regroupRequiresReadyForce(GameTestHelper test) {
        test.assertTrue(DefenseAI.readyToReturn(30,20,3,4), "ready majority and superior force");
        test.assertFalse(DefenseAI.readyToReturn(30,20,2,4), "unready troops cannot return");
        test.assertFalse(DefenseAI.readyToReturn(20,30,4,4), "weaker group waits");
        test.succeed();
    }

    @GameTest(template = "range", batch = "defense_pressure")
    public static void defenseRespondsToPressure(GameTestHelper test) {
        test.assertTrue(DefenseAI.mode(18,30,3)==1, "concentrated attack requests reinforcement");
        test.assertTrue(DefenseAI.mode(80,20,8)==2, "overwhelming attack triggers fallback");
        test.assertTrue(DefenseAI.mode(6,30,1)==0, "single weak contact does not pull garrison");
        var bot = test.spawn(FieldRadio.BOT.get(), new BlockPos(4,2,4));
        bot.orders().assign(BotOrders.Action.DEFEND, bot.blockPosition(), bot.blockPosition(), 18);
        bot.orders().apply(bot, BotOrders.Action.MOVE, bot.blockPosition().east(3), false, null);
        test.assertFalse(bot.defense.tick(bot), "new movement order overrides defensive coordination");
        test.succeed();
    }

    @GameTest(template = "range", batch = "awareness")
    public static void contactMemoryExpiresWithoutTrackingHiddenMovement(GameTestHelper test) {
        var bot = test.spawn(FieldRadio.BOT.get(), new BlockPos(2,2,2));
        var enemy = test.spawnWithNoFreeWill(EntityType.ZOMBIE, new BlockPos(6,2,2));
        bot.assign(test.getLevel().getScoreboard().addPlayerTeam("memory_guard"));
        bot.squad.observe(bot, enemy);
        var seen = bot.squad.point(enemy);
        enemy.setPos(enemy.getX()+10, enemy.getY(), enemy.getZ());
        bot.tickCount += 100;
        test.assertTrue(bot.squad.hasMemory(bot, enemy) && bot.squad.point(enemy).equals(seen),
                "memory preserves old coordinates beyond brief suppression");
        bot.tickCount += RadioConfig.MEMORY.get()*20;
        test.assertFalse(bot.squad.hasMemory(bot, enemy), "memory expires");
        test.assertTrue(RadioConfig.DETECTION.get() >= 192, "expanded default detection");
        test.succeed();
    }

    @GameTest(template = "range", batch = "recovery")
    public static void recoveryRequiresCoverAndConsumesFood(GameTestHelper test) {
        var level = test.getLevel();
        var bot = test.spawn(FieldRadio.BOT.get(), new BlockPos(2, 2, 3));
        var ally = test.spawn(FieldRadio.BOT.get(), new BlockPos(3, 2, 3));
        var enemy = test.spawnWithNoFreeWill(EntityType.ZOMBIE, new BlockPos(7, 2, 3));
        var team = level.getScoreboard().addPlayerTeam("recovery_guard");
        bot.assign(team);
        ally.assign(team);
        bot.pack.setItem(0, new ItemStack(net.minecraft.world.item.Items.BREAD, 2));
        bot.setHealth(8);
        test.assertFalse(BotRecovery.covered(bot, enemy), "unarmed ally cannot cover");
        ally.equip(BotCommands.gun(level, ResourceLocation.parse("superbwarfare:m_4")));
        test.assertTrue(BotRecovery.covered(bot, enemy), "armed ally sees enemy");
        test.assertTrue(BotRecovery.heal(bot) && bot.getHealth() == 13 && bot.pack.getItem(0).getCount() == 1,
                "one ration restores health");
        ally.orders().apply(ally, BotOrders.Action.RETURN_FIRE, ally.blockPosition(), false, null);
        test.assertFalse(BotRecovery.covered(bot, enemy), "passive ally does not count as cover");
        test.succeed();
    }

    @GameTest(template = "range", batch = "pursuit")
    public static void pursuitRespectsOrdersAndStrength(GameTestHelper test) {
        var level = test.getLevel();
        for (int x = 1; x <= 8; x++) for (int z = 1; z <= 6; z++) test.setBlock(x, 1, z, Blocks.STONE);
        var team = level.getScoreboard().addPlayerTeam("pursue_team");
        var enemy = test.spawnWithNoFreeWill(EntityType.ZOMBIE, new BlockPos(7, 2, 4));
        var bots = new java.util.ArrayList<CombatBot>();
        for (int i = 0; i < 4; i++) {
            var bot = test.spawn(FieldRadio.BOT.get(), new BlockPos(2, 2, i + 2));
            bot.assign(team);
            bot.equip(BotCommands.gun(level, ResourceLocation.parse("superbwarfare:m_4")));
            bot.squad.observe(bot, enemy);
            bot.setOnGround(true);
            bots.add(bot);
        }
        test.assertTrue(bots.getFirst().squad.pursue(bots.getFirst(), false), "strong squad assigns pursuit");
        test.assertTrue(bots.get(1).squad.pursue(bots.get(1), false), "second pursuer");
        test.assertFalse(bots.get(2).squad.pursue(bots.get(2), false), "remaining squad covers");
        bots.getFirst().orders().apply(bots.getFirst(), BotOrders.Action.RETURN_FIRE, bots.getFirst().blockPosition(), false, null);
        test.assertFalse(bots.getFirst().squad.pursue(bots.getFirst(), false), "return fire cancels pursuit");
        bots.get(1).orders().apply(bots.get(1), BotOrders.Action.HOLD, bots.get(1).blockPosition(), false, null);
        test.assertFalse(bots.get(1).squad.pursue(bots.get(1), false), "hold cancels pursuit");
        test.succeed();
    }

    @GameTest(template = "range", batch = "low_target", timeoutTicks = 160)
    public static void soldierTracksCrawlingRetreat(GameTestHelper test) {
        var level = test.getLevel();
        var shooter = test.spawn(FieldRadio.BOT.get(), new BlockPos(2, 2, 2));
        var target = test.spawn(FieldRadio.BOT.get(), new BlockPos(6, 2, 2));
        shooter.assign(level.getScoreboard().addPlayerTeam("low_shooter"));
        target.assign(level.getScoreboard().addPlayerTeam("low_enemy"));
        shooter.equip(BotCommands.gun(level, ResourceLocation.parse("superbwarfare:m_4")));
        shooter.orders().apply(shooter, BotOrders.Action.HOLD, shooter.blockPosition(), false, null);
        target.setNoAi(true);
        target.setOnGround(true);
        target.commandProne(true);
        target.setHealth(target.getMaxHealth());
        int rounds = shooter.loadedRounds();
        test.onEachTick(() -> {
            if (target.isAlive()) target.setPos(target.getX() + .018, target.getY(), target.getZ());
        });
        test.succeedWhen(() -> test.assertTrue(shooter.loadedRounds() < rounds
                && target.getHealth() < target.getMaxHealth(), "shots hit prone retreating target"));
    }

    @GameTest(template = "range", batch = "post_entity")
    public static void postPlacementAndOrders(GameTestHelper test) {
        var level = test.getLevel();
        var p = new BlockPos(4, 2, 4);
        var at = test.absolutePos(p);
        var player = test.makeMockPlayer(GameType.SURVIVAL);
        var item = FieldRadio.POST_STYLES.getFirst().get();
        test.setBlock(p.below(), Blocks.STONE);
        test.setBlock(p, item.getBlock());
        item.getBlock().setPlacedBy(level, at, level.getBlockState(at), player, new ItemStack(item));
        var posts = level.getEntitiesOfClass(PostEntity.class, new AABB(at));
        test.assertTrue(posts.size() == 1 && level.isEmptyBlock(at), "placing creates one entity");
        var post = posts.getFirst();
        var bot = test.spawn(FieldRadio.BOT.get(), p.north());
        bot.assign(level.getScoreboard().addPlayerTeam("map_post"));
        var order = bot.orders().save();
        order.putString("route", "BOARD");
        order.putUUID("vehicle", post.getUUID());
        var points = new net.minecraft.nbt.ListTag();
        points.add(net.minecraft.nbt.LongTag.valueOf(at.asLong()));
        order.put("points", points);
        bot.orders().load(order);
        test.assertTrue(bot.orders().board(bot) && bot.getVehicle() == post, "board assigned post");
        bot.orders().apply(bot, BotOrders.Action.DISEMBARK, at, false, null);
        test.assertTrue(!post.isVehicle() && !GuardPost.operate(bot), "disembark persists");
        test.succeed();
    }

    @GameTest(template = "range", batch = "post_styles")
    public static void regionalPostVariants(GameTestHelper test) {
        var level = test.getLevel();
        var pos = new BlockPos(4, 2, 4);
        var seen = new java.util.HashSet<net.minecraft.world.level.block.Block>();
        test.setBlock(pos.below(), Blocks.STONE);
        for (var item : FieldRadio.POST_STYLES) {
            var post = item.get().getBlock();
            test.assertTrue(post instanceof GuardPost && seen.add(post) && post.asItem() == item.get(),
                    "distinct post and correct item");
            test.setBlock(pos, post);
            var absolute = test.absolutePos(pos);
            var state = level.getBlockState(absolute);
            var drops = net.minecraft.world.level.block.Block.getDrops(state, level, absolute, null);
            test.assertTrue(drops.size() == 1 && drops.getFirst().is(item.get()), "variant retained in loot");
            var mounted = GuardPost.convert(level, absolute);
            test.assertTrue(mounted != null && level.isEmptyBlock(absolute) && mounted.model() == post, "migrate block once");
            var snapshot = new net.minecraft.nbt.CompoundTag();
            mounted.saveWithoutId(snapshot);
            mounted.discard();
            var restored = FieldRadio.MOUNT.get().create(level);
            restored.load(snapshot);
            test.assertTrue(restored.model() == post && restored.getPickResult().is(item.get()), "entity style restored");
            for (var direction : net.minecraft.core.Direction.Plane.HORIZONTAL) {
                var rotated = state.setValue(net.minecraft.world.level.block.state.properties.BlockStateProperties.HORIZONTAL_FACING, direction);
                test.assertTrue(rotated.is(post), "orientation retains variant");
            }
        }
        test.assertTrue(seen.size() == 7 && !seen.contains(FieldRadio.POST.get()), "five standard and two heavy variants");
        test.succeed();
    }

    @GameTest(template = "range", batch = "post_player")
    public static void playerControlsOnlyOccupiedPost(GameTestHelper test) {
        var level = test.getLevel();
        var p = new BlockPos(4, 2, 4);
        test.setBlock(p.below(), Blocks.STONE);
        test.setBlock(p, FieldRadio.POST.get());
        var player = test.makeMockPlayer(GameType.SURVIVAL);
        player.moveTo(Vec3.atBottomCenterOf(test.absolutePos(p.north())), 0, 0);
        var target = test.spawnWithNoFreeWill(EntityType.IRON_GOLEM, p.south(3));
        GuardPost.trigger(player);
        test.assertTrue(target.getHealth() == target.getMaxHealth(), "unoccupied post ignores input");
        var mounted = GuardPost.convert(level, test.absolutePos(p));
        mounted.interact(player, net.minecraft.world.InteractionHand.MAIN_HAND);
        test.assertTrue(player.getVehicle() == mounted && mounted.getFirstPassenger() == player, "claim post");
        player.setShiftKeyDown(true);
        GuardPost.trigger(player);
        test.assertTrue(target.getHealth() == target.getMaxHealth(), "sneak disables control");
        player.setShiftKeyDown(false);
        GuardPost.trigger(player);
        GuardPost.trigger(player);
        var rounds = level.getEntitiesOfClass(com.atsuishio.superbwarfare.entity.projectile.ProjectileEntity.class,
                mounted.getBoundingBox().inflate(2), b -> b.getOwner() == player);
        test.assertTrue(rounds.size() == 1 && mounted.shots == 1, "one native SBW projectile per accepted click");
        test.assertTrue(target.getHealth() == target.getMaxHealth(), "no direct damage before flight");
        test.startSequence().thenWaitUntil(() -> test.assertTrue(target.getHealth() < target.getMaxHealth(),
                "occupied post projectile reaches target")).thenExecute(() -> {
            player.setShiftKeyDown(true);
            mounted.tick();
            test.assertTrue(!player.isPassenger() && !mounted.isVehicle(), "sneak releases seat");
        }).thenSucceed();
    }

    @GameTest(template = "range", batch = "skill")
    public static void skillAndAnimation(GameTestHelper test) {
        for (int i = 1; i < 5; i++) {
            var a = BotSkill.of(i);
            var b = BotSkill.of(i + 1);
            test.assertTrue(a.error() > b.error() && a.reaction() > b.reaction(), "progressive training");
            test.assertTrue(a.approach(179, -179) > 179 && a.approach(0, 130) <= a.turn(), "short turn and cap");
        }
        test.assertTrue(BotMotion.pulse(0) == 0 && BotMotion.pulse(.16f) > .95 && BotMotion.pulse(1) == 0, "kick settles");
        test.assertTrue(BotMotion.reload(0).tilt() == 0 && BotMotion.reload(.4f).reach() > .95
                && BotMotion.reload(.76f).settle() > .95 && BotMotion.reload(1).tilt() == 0, "reload phases");
        test.assertTrue(BotSkill.length(CombatBot.Style.RIFLE, false) == 3 && BotSkill.length(CombatBot.Style.RIFLE, true) == 4,
                "rifle burst variation");
        test.succeed();
    }

    @GameTest(template = "range", batch = "post", timeoutTicks = 120)
    public static void postExclusiveAndBotUse(GameTestHelper test) {
        var level = test.getLevel();
        var p = new BlockPos(4, 2, 4);
        for (int z = -2; z <= 4; z++) for (int x = -1; x <= 1; x++)
            test.setBlock(p.offset(x, -1, z), Blocks.STONE);
        test.setBlock(p, FieldRadio.POST.get());
        var bot = test.spawn(FieldRadio.BOT.get(), p.north());
        bot.assign(level.getScoreboard().addPlayerTeam("post_guards"));
        bot.orders().apply(bot, BotOrders.Action.HOLD, bot.blockPosition(), false, null);
        var player = test.makeMockPlayer(GameType.SURVIVAL);
        player.moveTo(bot.getX(),bot.getY(),bot.getZ());
        var post = GuardPost.convert(level, test.absolutePos(p));
        post.interact(player, net.minecraft.world.InteractionHand.MAIN_HAND);
        test.assertTrue(player.getVehicle() == post, "player takes post");
        test.assertFalse(bot.startRiding(post), "second user rejected");
        player.setShiftKeyDown(true);
        var target = test.spawnWithNoFreeWill(EntityType.PIG, p.south(3));
        level.getScoreboard().addPlayerToTeam(target.getScoreboardName(), level.getScoreboard().addPlayerTeam("post_enemy"));
        test.succeedWhen(() -> test.assertTrue(bot.getVehicle() == post && bot.activity().equals("post") && target.getHealth() < target.getMaxHealth(),
                "guard operates vacated post: " + bot.activity() + " at " + bot.position()
                        + " target " + bot.getTarget() + " visible " + bot.hasLineOfSight(target)
                        + " post " + test.absolutePos(p) + " enemy " + target.position()));
    }

    @GameTest(template = "range", batch = "rifle_burst", timeoutTicks = 160)
    public static void rifleFiresSuccessiveRounds(GameTestHelper test) {
        var level = test.getLevel();
        var bot = test.spawn(FieldRadio.BOT.get(), new BlockPos(2, 2, 2));
        bot.assign(level.getScoreboard().addPlayerTeam("burst_guard"));
        bot.equip(BotCommands.gun(level, ResourceLocation.parse("superbwarfare:m_4")));
        bot.orders().apply(bot, BotOrders.Action.HOLD, bot.blockPosition(), false, null);
        var target = test.spawnWithNoFreeWill(EntityType.IRON_GOLEM, new BlockPos(7, 2, 2));
        level.getScoreboard().addPlayerToTeam(target.getScoreboardName(), level.getScoreboard().addPlayerTeam("burst_enemy"));
        int start = bot.loadedRounds();
        test.startSequence().thenWaitUntil(() -> test.assertTrue(bot.loadedRounds() < start, "first round"))
                .thenExecuteAfter(9, () -> {
                    int used = start - bot.loadedRounds();
                    test.assertTrue(used >= 3 && used <= 4, "expected 3-4 rounds before pause, got " + used);
                }).thenSucceed();
    }

    @GameTest(template = "range", batch = "team_roles")
    public static void teamRolesAndSharing(GameTestHelper test) {
        var level = test.getLevel();
        var team = level.getScoreboard().addPlayerTeam("roles");
        var medic = test.spawn(FieldRadio.BOT.get(), new BlockPos(3, 2, 4));
        var ally = test.spawn(FieldRadio.BOT.get(), new BlockPos(5, 2, 4));
        medic.assign(team);
        ally.assign(team);
        medic.profile("medic", "Маяк 2");
        ally.profile("commander", "Маяк 2");
        var tag = new net.minecraft.nbt.CompoundTag();
        medic.addAdditionalSaveData(tag);
        medic.profile("soldier", "");
        medic.readAdditionalSaveData(tag);
        test.assertTrue(medic.sameUnit(ally) && medic.role().equals("medic"), "named squad and role survive reload");
        ally.setHealth(6);
        medic.pack.setItem(0, new ItemStack(net.minecraft.world.item.Items.BREAD, 5));
        test.assertTrue(BotTeam.treat(medic, ally) && ally.getHealth() == 13 && !BotTeam.treat(medic, ally), "one treatment and cooldown");
        test.assertTrue(BotTeam.share(medic, ally) && medic.pack.getItem(0).getCount() == 2
                && ally.pack.getItem(0).getCount() == 2 && !BotTeam.share(medic, ally), "share surplus without duplication");
        var zombie = test.spawnWithNoFreeWill(EntityType.ZOMBIE, new BlockPos(6, 2, 4));
        test.assertTrue(CombatBot.hostile(ally, zombie) && ally.findTarget() == zombie, "teamless monster target");
        BotTeam.approach(zombie);
        test.assertTrue(zombie.getTarget() == ally, "monster targets closest soldier");
        var pig = test.spawnWithNoFreeWill(EntityType.PIG, new BlockPos(5, 2, 5));
        test.assertFalse(CombatBot.hostile(ally, pig), "passive mob ignored");
        test.succeed();
    }

    @GameTest(template = "range", batch = "enemy_loot")
    public static void lootFromFallenEnemy(GameTestHelper test) {
        var level = test.getLevel();
        var a = test.spawn(FieldRadio.BOT.get(), new BlockPos(3, 2, 4));
        var b = test.spawn(FieldRadio.BOT.get(), new BlockPos(5, 2, 4));
        a.assign(level.getScoreboard().addPlayerTeam("loot_red"));
        b.assign(level.getScoreboard().addPlayerTeam("loot_blue"));
        b.pack.setItem(0, new ItemStack(net.minecraft.world.item.Items.BREAD, 3));
        b.pack.setItem(1, new ItemStack(net.minecraft.world.item.Items.DIAMOND));
        b.setHealth(3);
        b.hurt(level.damageSources().mobAttack(a), 100);
        test.assertTrue(b.isDeadOrDying(), "enemy actually died before checking drops");
        test.assertTrue(a.pack.countItem(net.minecraft.world.item.Items.BREAD) == 3
                && a.pack.countItem(net.minecraft.world.item.Items.DIAMOND) == 0, "collect enemy rations only");
        var friend = test.spawn(FieldRadio.BOT.get(), new BlockPos(4, 2, 4));
        friend.assign(level.getScoreboard().getPlayerTeam("loot_red"));
        friend.pack.setItem(0, new ItemStack(net.minecraft.world.item.Items.APPLE));
        friend.hurt(level.damageSources().generic(), 100);
        test.assertTrue(friend.isDeadOrDying() && a.pack.countItem(net.minecraft.world.item.Items.APPLE) == 0
                && !level.getEntitiesOfClass(net.minecraft.world.entity.item.ItemEntity.class,
                        a.getBoundingBox().inflate(5), item -> item.getItem().is(net.minecraft.world.item.Items.APPLE)).isEmpty(),
                "allied drops stay on ground");
        test.succeed();
    }

    @GameTest(template = "range", batch = "engineer")
    public static void engineerRetainsArea(GameTestHelper test) {
        var pos = new BlockPos(4, 3, 4);
        var bot = test.spawn(FieldRadio.BOT.get(), pos);
        bot.profile("engineer", "A");
        bot.setOnGround(true);
        test.setBlock(pos.relative(bot.getDirection()).below(), Blocks.STONE);
        bot.orders().assign(BotOrders.Action.DEFEND, bot.blockPosition(), bot.blockPosition(), 18);
        bot.pack.setItem(0, new ItemStack(Blocks.COBBLESTONE));
        boolean old = RadioConfig.EARTHWORKS.get();
        try {
            RadioConfig.EARTHWORKS.set(true);
            BotTeam.tick(bot);
            test.assertTrue(bot.pack.countItem(Blocks.COBBLESTONE.asItem())==1 && bot.orders().mission == BotOrders.Action.DEFEND
                    && bot.orders().radius == 18, "unarmed engineer preserves defense area");
        } finally { RadioConfig.EARTHWORKS.set(old); }
        test.succeed();
    }

    @GameTest(template = "range", batch = "area_orders")
    public static void areaOrdersPersistAndComplete(GameTestHelper test) {
        var center = new BlockPos(4, 2, 4);
        var bot = test.spawn(FieldRadio.BOT.get(), center);
        var raw = new FieldRadio.BotOrder(BotOrders.Action.ASSAULT.ordinal(), center, false,
                java.util.List.of(bot.getUUID()), 0, 17);
        var buffer = io.netty.buffer.Unpooled.buffer();
        try {
            FieldRadio.BotOrder.CODEC.encode(buffer, raw);
            test.assertValueEqual(FieldRadio.BotOrder.CODEC.decode(buffer), raw, "map packet round trip");
        } finally { buffer.release(); }
        bot.orders().assign(BotOrders.Action.ASSAULT, center, center.east(3), raw.radius());
        var saved = new BotOrders();
        saved.load(bot.orders().save());
        test.assertTrue(saved.inside(center.west(17)) && !saved.inside(center.west(18)), "radius around common center");
        saved.arrive();
        for (int i = 0; i < 59; i++) saved.updateArea(false);
        saved.updateArea(true);
        test.assertTrue(saved.mission == BotOrders.Action.ASSAULT, "contested zone");
        for (int i = 0; i < 60; i++) saved.updateArea(false);
        test.assertTrue(saved.mission == BotOrders.Action.DEFEND, "defend after capture");
        saved.apply(bot, BotOrders.Action.MOVE, center, false, null);
        test.assertTrue(saved.mission == null && !saved.inside(center), "ordinary order cancels area");
        test.succeed();
    }

    @GameTest(template = "range", batch = "fortify")
    public static void fortifyUsesPack(GameTestHelper test) {
        var p = new BlockPos(4, 3, 4);
        var bot = test.spawn(FieldRadio.BOT.get(), p);
        bot.setOnGround(true);
        var wall = p.relative(bot.getDirection());
        test.setBlock(wall.below(), Blocks.STONE);
        bot.orders().assign(BotOrders.Action.FORTIFY, bot.blockPosition(), bot.blockPosition(), 12);
        bot.orders().workFacing = bot.getDirection();
        bot.orders().load(bot.orders().save());
        bot.setYRot(bot.getYRot() + 180);
        boolean old = RadioConfig.EARTHWORKS.get();
        try {
            RadioConfig.EARTHWORKS.set(true);
            SquadAI.dig(bot);
            test.assertBlockPresent(Blocks.AIR, wall);
            bot.pack.setItem(0, new ItemStack(Blocks.COBBLESTONE));
            SquadAI.dig(bot);
            test.assertBlockPresent(Blocks.COBBLESTONE, wall);
            test.assertTrue(bot.pack.isEmpty() && bot.orders().mission == BotOrders.Action.DEFEND, "one block consumed");
        } finally { RadioConfig.EARTHWORKS.set(old); }
        test.succeed();
    }

    @GameTest(template = "range", batch = "pack_ammo")
    public static void crewsLoadFromPersonalInventory(GameTestHelper test) {
        var bot = test.spawn(FieldRadio.BOT.get(), new BlockPos(4, 2, 4));
        for (String type : new String[]{"mortar", "type_63"}) {
            var vehicle = (VehicleEntity) BuiltInRegistries.ENTITY_TYPE.get(ResourceLocation.parse("superbwarfare:" + type)).create(test.getLevel());
            var ammo = BuiltInRegistries.ITEM.get(ResourceLocation.parse(type.equals("mortar")
                    ? "superbwarfare:mortar_shell_smoke" : "superbwarfare:medium_rocket_he"));
            bot.pack.setItem(4, new ItemStack(ammo));
            int slot = BotArtillery.findAmmo(bot, vehicle, ammo);
            test.assertTrue(slot >= 0 && vehicle.getItem(slot).is(ammo) && bot.pack.getItem(4).isEmpty(),
                    "crew transfers one round from pack to " + type);
        }
        test.succeed();
    }

    @GameTest(template = "range", batch = "pack")
    public static void backpackTransfersPersistsAndFeeds(GameTestHelper test) {
        var level = test.getLevel();
        var bot = test.spawn(FieldRadio.BOT.get(), new BlockPos(4, 2, 4));
        var player = test.makeMockPlayer(GameType.SURVIVAL);
        bot.setCommander(player.getUUID());
        player.moveTo(bot.getX(), bot.getY(), bot.getZ());
        var menu = new BotMenu(0, player.getInventory(), bot);
        var inventory = player.getInventory();
        inventory.setItem(9, new ItemStack(net.minecraft.world.item.Items.BREAD, 3));
        menu.quickMoveStack(player, 5);
        test.assertTrue(inventory.getItem(9).isEmpty() && bot.pack.getItem(0).getCount() == 3, "food transfer");
        bot.setHealth(10);
        BotSupply.tick(bot);
        test.assertTrue(bot.getHealth() == 15 && bot.pack.getItem(0).getCount() == 2, "one ration consumed");
        bot.pack.setItem(17, new ItemStack(FieldRadio.ARTILLERY_ORDER.get(), 2));
        var gun = BotCommands.gun(level, ResourceLocation.parse("superbwarfare:m_4"));
        bot.pack.setItem(8, gun);
        test.assertTrue(bot.chooseWeapon(15) && bot.getMainHandItem() == gun && bot.pack.getItem(8).isEmpty(), "draw from pack");
        var tag = new net.minecraft.nbt.CompoundTag();
        bot.addAdditionalSaveData(tag);
        var copy = test.spawn(FieldRadio.BOT.get(), new BlockPos(6, 2, 4));
        copy.readAdditionalSaveData(tag);
        test.assertTrue(copy.pack.getItem(17).is(FieldRadio.ARTILLERY_ORDER.get())
                && copy.pack.getItem(0).getCount() == 2 && copy.pack.getItem(8).isEmpty(), "slot preservation");
        menu.quickMoveStack(player, 41);
        test.assertTrue(bot.pack.getItem(0).isEmpty() && inventory.countItem(net.minecraft.world.item.Items.BREAD) == 2,
                "take back remaining food");
        test.succeed();
    }

    @GameTest(template = "range", batch = "squads")
    public static void squadContactAndWindow(GameTestHelper test) {
        var level = test.getLevel();
        var board = level.getScoreboard();
        var p = new BlockPos(3, 2, 4);
        var a = test.spawn(FieldRadio.BOT.get(), p);
        var b = test.spawn(FieldRadio.BOT.get(), p.east(4));
        a.assign(board.addPlayerTeam("squad_a"));
        b.assign(board.addPlayerTeam("squad_b"));
        test.setBlock(p.below(), Blocks.STONE);
        test.setBlock(p.east(), Blocks.STONE);
        test.assertTrue(SquadAI.firingSpot(a, test.absolutePos(p), b.getEyePosition()), "opening above a sill");
        test.setBlock(p.east().above(), Blocks.STONE);
        test.assertFalse(SquadAI.firingSpot(a, test.absolutePos(p), b.getEyePosition()), "solid wall is not a window");
        test.assertTrue(SquadAI.linked(a, b), "radio through wall");
        a.orders().stealth = true;
        test.assertFalse(SquadAI.linked(a, b), "silent mode requires sight");
        test.setBlock(p.east().above(), Blocks.AIR);
        test.assertTrue(SquadAI.linked(a, b), "visible contact");
        a.squad.observe(a, b);
        var point = b.getEyePosition();
        b.setPos(b.getX(), b.getY(), b.getZ() + 1);
        test.assertTrue(a.squad.remembered(a) == b && a.squad.point(b).equals(point), "memory does not track movement");
        a.tickCount += 33;
        test.assertTrue(a.squad.remembered(a) == null, "contact expires");
        var ids = BotCommands.availableGuns();
        test.assertTrue(ids.contains("superbwarfare:m_4") && (ids.contains("tacz:m4a1") == net.neoforged.fml.ModList.get().isLoaded("tacz")) && ids.size() > 8, "registered items and packs");
        test.succeed();
    }

    @GameTest(template = "range", batch = "earthworks")
    public static void guardEarthworks(GameTestHelper test) {
        var p = new BlockPos(4, 3, 4);
        var a = test.spawn(FieldRadio.BOT.get(), p);
        a.setOnGround(true);
        var wall = p.relative(a.getDirection());
        test.setBlock(p.below(), Blocks.GRASS_BLOCK);
        test.setBlock(p.below(2), Blocks.DIRT);
        test.setBlock(wall.below(), Blocks.GRASS_BLOCK);
        a.orders().apply(a, BotOrders.Action.HOLD, a.blockPosition(), false, null);
        boolean old = RadioConfig.EARTHWORKS.get();
        try {
            RadioConfig.EARTHWORKS.set(false);
            SquadAI.dig(a);
            test.assertBlockPresent(Blocks.GRASS_BLOCK, p.below());
            RadioConfig.EARTHWORKS.set(true);
            SquadAI.dig(a);
            test.assertBlockPresent(Blocks.GRASS_BLOCK, p.below());
            a.pack.setItem(0, new ItemStack(net.minecraft.world.item.Items.IRON_SHOVEL));
            SquadAI.dig(a);
            test.assertBlockPresent(Blocks.AIR, p.below());
            test.assertBlockPresent(Blocks.DIRT, wall);
        } finally { RadioConfig.EARTHWORKS.set(old); }
        test.succeed();
    }

    @GameTest(template = "range", batch = "alliance")
    public static void alliedTeamsAndProneBounds(GameTestHelper test) {
        var level = test.getLevel();
        var board = level.getScoreboard();
        var a = test.spawn(FieldRadio.BOT.get(), new BlockPos(4, 2, 4));
        var b = test.spawn(FieldRadio.BOT.get(), new BlockPos(4, 2, 7));
        a.assign(board.addPlayerTeam("ally_red"));
        b.assign(board.addPlayerTeam("ally_blue"));
        var server = level.getServer();
        var source = server.createCommandSourceStack();
        test.assertTrue(CombatBot.hostile(a, b), "different teams start hostile");
        server.getCommands().performPrefixedCommand(source, "fieldradio alliance add ally_red ally_blue");
        test.assertTrue(!CombatBot.hostile(a, b) && !CombatBot.hostile(b, a), "mutual alliance");
        var saved = Alliances.of(level).save(new net.minecraft.nbt.CompoundTag(), level.registryAccess());
        test.assertTrue(Alliances.load(saved, level.registryAccess()).has("ally_blue", "ally_red"), "saved alliance");
        server.getCommands().performPrefixedCommand(source, "fieldradio alliance remove ally_blue ally_red");
        test.assertTrue(CombatBot.hostile(a, b), "dissolved alliance");
        a.setOnGround(true);
        for (int yaw : new int[]{0, 45, 90, 180, 270}) {
            a.yBodyRot = yaw;
            a.setProne(true);
            var axis = Vec3.directionFromRotation(0, yaw);
            var center = a.position().add(0, .3, 0);
            var bounds = a.getBoundingBox();
            test.assertTrue(bounds.contains(center.add(axis)) && bounds.contains(center.subtract(axis))
                    && bounds.getCenter().distanceTo(center) < .001, "head and feet centered at " + yaw);
        }
        test.succeed();
    }

    @GameTest(template = "range", batch = "defensive_pose")
    public static void defensiveGuardWaitsForAttack(GameTestHelper test) {
        var level = test.getLevel();
        var board = level.getScoreboard();
        var bot = test.spawn(FieldRadio.BOT.get(), new BlockPos(4, 2, 4));
        var enemy = test.spawnWithNoFreeWill(EntityType.ZOMBIE, new BlockPos(4, 2, 6));
        bot.assign(board.addPlayerTeam("pose_guard"));
        board.addPlayerToTeam(enemy.getScoreboardName(), board.addPlayerTeam("pose_enemy"));
        bot.equip(BotCommands.gun(level, ResourceLocation.parse("superbwarfare:m_4")));
        bot.setOnGround(true);
        bot.orders().apply(bot, BotOrders.Action.HOLD, bot.blockPosition(), false, null);
        bot.orders().apply(bot, BotOrders.Action.RETURN_FIRE, bot.blockPosition(), false, null);
        test.assertTrue(bot.hasLineOfSight(enemy) && CombatBot.hostile(bot, enemy), "visible opposing team");
        for (int i = 0; i < 65; i++) bot.updateRestPose();
        test.assertTrue(bot.resting() && bot.findTarget() == null, "guard keeps weapon stored");
        bot.hurt(level.damageSources().mobAttack(enemy), 2);
        bot.updateRestPose();
        test.assertTrue(!bot.resting() && bot.orders().canEngage(bot, enemy), "damage breaks rest immediately");
        test.succeed();
    }

    @GameTest(template = "range", batch = "motion")
    public static void soldierAnimationCycle(GameTestHelper test) {
        test.assertTrue(BotMotion.grip(1, 0).equals(-1, 10, -2), "straight arm matches vanilla grip");
        var profiles = new java.util.HashSet<BotMotion.Pose>();
        for (var style : CombatBot.Style.values()) {
            var pose = BotMotion.profile(style);
            test.assertTrue(profiles.add(pose) && pose.running() != pose.ready(), "distinct poses for " + style);
            test.assertTrue(BotMotion.grip(1, pose.bend()).length() < BotMotion.grip(1, 0).length(),
                    "elbow draws wrist closer to shoulder");
        }
        for (boolean pistol : new boolean[]{true, false}) {
            test.assertTrue(BotMotion.attachment(0, pistol) == 0 && BotMotion.attachment(.68f, pistol) == 1,
                    "transfer finishes before arm drops");
            for (float swing : new float[]{-.6f, .6f}) {
                test.assertTrue(Math.abs(BotMotion.carryArm(1, pistol, -1.5f, swing) - swing) < .001f,
                        "free hand swings independently of stored item");
            }
        }
        for (int i = 0; i < 100; i++) {
            float t = i * .063f;
            test.assertTrue(Math.abs(BotMotion.stride(t, 1) - BotMotion.stride(t + 6.283185f, 1)) < .001f,
                    "running cycle loops without a snap");
        }
        test.succeed();
    }

    @GameTest(template = "range", batch = "weapon_rest")
    public static void soldierCarriesWeaponOnlyWhenSafeAndWithoutOrders(GameTestHelper test) {
        var bot = test.spawn(FieldRadio.BOT.get(), new BlockPos(4, 2, 4));
        bot.equip(BotCommands.gun(test.getLevel(), ResourceLocation.parse("superbwarfare:m_4")));
        bot.setOnGround(true);
        var original = bot.getMainHandItem().copy();
        for (int i = 0; i < 70; i++) bot.updateRestPose();
        test.assertTrue(bot.resting(), "idle armed soldier adopts shoulder carry");
        bot.orders().apply(bot, BotOrders.Action.HOLD, bot.blockPosition(), false, null);
        bot.updateRestPose();
        test.assertTrue(bot.resting(), "peaceful standing guard keeps weapon stored");
        bot.orders().apply(bot, BotOrders.Action.WEAPON_HANDS, bot.blockPosition(), false, null);
        test.assertFalse(bot.resting(), "hands order draws weapon");
        bot.orders().apply(bot, BotOrders.Action.WEAPON_BACK, bot.blockPosition(), false, null);
        test.assertTrue(bot.resting(), "back order stores weapon");
        bot.orders().assign(BotOrders.Action.DEFEND, bot.blockPosition(), bot.blockPosition(), 16);
        bot.updateRestPose();
        test.assertFalse(bot.resting(), "defense keeps rifle ready");
        bot.orders().assign(BotOrders.Action.ASSAULT, bot.blockPosition(), bot.blockPosition(), 16);
        bot.updateRestPose();
        test.assertFalse(bot.resting(), "assault keeps rifle ready");
        bot.orders().apply(bot, BotOrders.Action.WEAPON_HANDS, bot.blockPosition(), false, null);
        bot.orders().apply(bot, BotOrders.Action.MOVE, bot.blockPosition().east(4), false, null);
        bot.updateRestPose();
        test.assertTrue(bot.resting(), "move order stores rifle");
        test.assertTrue(ItemStack.isSameItemSameComponents(original, bot.getMainHandItem()), "posing preserves gun and ammunition");
        test.succeed();
    }

    @GameTest(template = "range", batch = "low_stance")
    public static void soldierCrouchesAtCoverAndRespectsStand(GameTestHelper test) {
        var bot = test.spawn(FieldRadio.BOT.get(), new BlockPos(4, 2, 4));
        var target = test.spawnWithNoFreeWill(EntityType.ZOMBIE, new BlockPos(4, 2, 8));
        bot.setOnGround(true);
        var speed = net.minecraft.world.entity.ai.attributes.Attributes.MOVEMENT_SPEED;
        double normal = bot.getAttributeValue(speed);
        bot.orders().stealth = true;
        bot.updateCombatStance(null);
        test.assertTrue(bot.isCrouching(), "stealth movement");
        bot.orders().stealth = false;
        test.setBlock(new BlockPos(4, 2, 5), Blocks.STONE);
        test.setBlock(new BlockPos(4, 3, 5), Blocks.STONE);
        bot.updateCombatStance(target);
        test.assertFalse(bot.isCrouching(), "tall wall keeps overhead reach");
        test.setBlock(new BlockPos(4, 3, 5), Blocks.AIR);
        bot.updateCombatStance(target);
        test.assertTrue(bot.isCrouching() && bot.getBbHeight() == 1.5f && bot.getEyeHeight() < 1.4
                && bot.getAttributeValue(speed) < normal, "lower stance at wall");
        bot.commandProne(false);
        bot.updateCombatStance(target);
        test.assertTrue(!bot.isCrouching() && bot.getBbHeight() > 1.5f
                && bot.getAttributeValue(speed) == normal, "stand overrides cover");
        test.succeed();
    }

    @GameTest(template = "range", batch = "corner_response", timeoutTicks = 120)
    public static void soldierKeepsCorner(GameTestHelper test) {
        for (int x = 2; x <= 6; x++) for (int z = 1; z <= 8; z++) test.setBlock(x,1,z,Blocks.STONE);
        var level = test.getLevel();
        var bot = test.spawn(FieldRadio.BOT.get(), new BlockPos(4,2,2));
        var target = test.spawnWithNoFreeWill(EntityType.ZOMBIE, new BlockPos(4,2,8));
        bot.assign(level.getScoreboard().addPlayerTeam("corner_lower"));
        bot.equip(BotCommands.gun(level, ResourceLocation.parse("superbwarfare:m_4")));
        bot.setTarget(target);
        bot.squad.observe(bot, target);
        test.setBlock(4,2,3,Blocks.STONE);
        test.setBlock(4,3,3,Blocks.STONE);
        var start = bot.position();
        bot.getNavigation().moveTo(target, 1);
        int rounds = bot.loadedRounds();
        test.succeedWhen(() -> test.assertTrue(bot.coverSide() != 0 && bot.loadedRounds() < rounds
                && bot.position().distanceTo(start) < .45 && bot.getNavigation().isDone(), "stay at corner"));
    }

    @GameTest(template = "range", batch = "ridge_response", timeoutTicks = 140)
    public static void defenderStandsToSeeOverSlope(GameTestHelper test) {
        var level = test.getLevel();
        test.setBlock(4,1,2,Blocks.AIR);
        test.setBlock(4,0,2,Blocks.STONE);
        for (int z = 3; z <= 4; z++) for (int y = 1; y <= 2; y++)
            test.setBlock(4,y,z,Blocks.DIRT);
        var bot = test.spawn(FieldRadio.BOT.get(), new BlockPos(4,1,2));
        var enemy = test.spawn(FieldRadio.BOT.get(), new BlockPos(4,3,4));
        bot.assign(level.getScoreboard().addPlayerTeam("ridge_lower"));
        enemy.assign(level.getScoreboard().addPlayerTeam("ridge_upper"));
        enemy.setNoAi(true);
        enemy.setInvulnerable(true);
        bot.equip(BotCommands.gun(level, ResourceLocation.parse("superbwarfare:m_4")));
        bot.orders().apply(bot, BotOrders.Action.HOLD, bot.blockPosition(), false, null);
        bot.setOnGround(true);
        var foot = bot.position();
        test.assertFalse(BotVehicle.visible(bot, foot.add(0,1.27,0), enemy.getEyePosition()), "crouch below ridge");
        test.assertFalse(BotVehicle.visible(bot, bot.getEyePosition(), BotVehicle.aimPoint(enemy)), "ridge hides center");
        var hit = level.clip(new net.minecraft.world.level.ClipContext(bot.getEyePosition(), enemy.getEyePosition(),
                net.minecraft.world.level.ClipContext.Block.COLLIDER, net.minecraft.world.level.ClipContext.Fluid.NONE, bot));
        test.assertTrue(bot.hasLineOfSight(enemy), "upper body visible standing " + bot.getEyePosition()
                + " to " + enemy.getEyePosition() + " edge " + hit.getLocation());
        bot.setProne(true);
        bot.setLastHurtByMob(enemy);
        test.assertTrue(bot.findTarget() == enemy, "respond to attacker");
        bot.updateCombatStance(enemy);
        test.assertTrue(!bot.prone() && !bot.isCrouching(), "stand above ridge");
        int rounds = bot.loadedRounds();
        test.succeedWhen(() -> test.assertTrue(bot.loadedRounds() < rounds, "return fire uphill"));
    }

    @GameTest(template = "range", batch = "pair_cover")
    public static void pairSharesContactAndRisesBehindTerrain(GameTestHelper test) {
        var team = test.getLevel().getScoreboard().addPlayerTeam("pair_cover");
        var a = test.spawn(FieldRadio.BOT.get(), new BlockPos(2,2,2));
        var b = test.spawn(FieldRadio.BOT.get(), new BlockPos(4,2,2));
        var enemy = test.spawnWithNoFreeWill(EntityType.ZOMBIE, new BlockPos(4,2,8));
        for (var bot : java.util.List.of(a,b)) {
            bot.assign(team);
            bot.setOnGround(true);
            bot.setLastHurtByMob(enemy);
            bot.updateCombatStance(enemy);
            test.assertFalse(bot.prone(), "open ground does not protect a prone soldier");
        }
        for (int x = 1; x <= 5; x++) test.setBlock(new BlockPos(x,2,3), Blocks.DIRT);
        enemy.setInvulnerable(true);
        a.setTarget(enemy);
        a.shareContact(enemy);
        test.assertTrue(b.findTarget() == enemy, "peer retains contact during rise");
        for (var bot : java.util.List.of(a,b)) {
            bot.updateCombatStance(enemy);
            test.assertTrue(bot.isCrouching() && !bot.prone() && bot.hasLineOfSight(enemy),
                    "both rise to crouch with a view over the ridge");
            bot.equip(BotCommands.gun(test.getLevel(), ResourceLocation.parse("superbwarfare:m_4")));
            bot.orders().apply(bot, BotOrders.Action.HOLD, bot.blockPosition(), false, null);
        }
        int first = a.loadedRounds(), second = b.loadedRounds();
        test.succeedWhen(() -> test.assertTrue(a.loadedRounds() < first && b.loadedRounds() < second,
                "both soldiers fire over terrain"));
    }

    @GameTest(template = "range", batch = "auto_stance")
    public static void incomingFireMakesSoldierProneAndStandOrderOverridesIt(GameTestHelper test) {
        var bot = test.spawn(FieldRadio.BOT.get(), new BlockPos(4, 2, 4));
        var enemy = test.spawnWithNoFreeWill(EntityType.ZOMBIE, new BlockPos(4, 2, 7));
        bot.setOnGround(true);
        bot.setLastHurtByMob(enemy);
        bot.updateCombatStance(enemy);
        test.assertFalse(bot.prone(), "soldier does not lie down without protection");
        bot.orders().apply(bot, BotOrders.Action.STAND, bot.blockPosition(), false, null);
        bot.updateCombatStance(enemy);
        test.assertFalse(bot.prone(), "stand order temporarily overrides automatic stance");
        bot.orders().apply(bot, BotOrders.Action.PRONE, bot.blockPosition(), false, null);
        test.assertTrue(bot.prone(), "squad prone order applies");
        test.succeed();
    }

    @GameTest(template = "range", batch = "bot_stance")
    public static void proneChangesCollisionAndBlocksStandingUnderCover(GameTestHelper test) {
        var at = new BlockPos(4, 2, 4);
        var bot = test.spawn(FieldRadio.BOT.get(), at);
        bot.setOnGround(true);
        var player = test.makeMockPlayer(GameType.SURVIVAL);
        player.moveTo(bot.position());
        bot.setCommander(player.getUUID());
        var menu = new BotMenu(0, player.getInventory(), bot);
        test.assertTrue(menu.clickMenuButton(player, BotMenu.PRONE), "owner can order a soldier prone");
        test.assertTrue(bot.getBbHeight() < 1 && bot.getAttributeValue(net.minecraft.world.entity.ai.attributes.Attributes.MOVEMENT_SPEED) < .2,
                "prone soldier has low collision and crawl speed");
        test.setBlock(at.above(), Blocks.STONE);
        test.assertFalse(menu.clickMenuButton(player, BotMenu.PRONE), "low cover blocks standing");
        test.setBlock(at.above(), Blocks.AIR);
        test.assertTrue(menu.clickMenuButton(player, BotMenu.PRONE) && bot.getBbHeight() > 1.5, "standing restores collision");
        test.succeed();
    }

    @GameTest(template = "range", batch = "air_contacts")
    public static void botCrewsAcquireOpposingAircraftAboveInfantryScanHeight(GameTestHelper test) {
        var level = test.getLevel();
        var red = level.getScoreboard().addPlayerTeam("air_contact_red");
        var blue = level.getScoreboard().addPlayerTeam("air_contact_blue");
        var defender = test.spawn(FieldRadio.BOT.get(), new BlockPos(4, 2, 4));
        var pilot = test.spawn(FieldRadio.BOT.get(), new BlockPos(4, 2, 5));
        defender.assign(red);
        pilot.assign(blue);
        var type = BuiltInRegistries.ENTITY_TYPE.get(ResourceLocation.parse("superbwarfare:ah_6"));
        var lower = (VehicleEntity) type.create(level);
        var upper = (VehicleEntity) type.create(level);
        lower.moveTo(test.absoluteVec(new Vec3(4.5, 25, 4.5)));
        upper.moveTo(test.absoluteVec(new Vec3(4.5, 69, 9.5)));
        level.addFreshEntity(lower);
        level.addFreshEntity(upper);
        test.assertTrue(defender.startRiding(lower) && pilot.startRiding(upper), "both pilots have seats");
        defender.setPos(lower.position());
        pilot.setPos(upper.position());
        defender.tickCount = pilot.tickCount = 10;
        test.assertTrue(defender.findTarget() == pilot && pilot.findTarget() == defender,
                "opposing pilots acquire each other beyond the infantry vertical scan");
        lower.discard();
        upper.discard();
        test.succeed();
    }

    @GameTest(template = "range", batch = "artillery_crews", timeoutTicks = 180)
    public static void mortarCrewFiresLoadedShell(GameTestHelper test) {
        crewFires(test, "mortar", "mortar_shell_smoke", "Main");
    }

    @GameTest(template = "range", batch = "artillery_crews", timeoutTicks = 180)
    public static void type63CrewFiresLoadedRocket(GameTestHelper test) {
        crewFires(test, "type_63", "medium_rocket_he", "HE");
    }

    private static void crewFires(GameTestHelper test, String type, String ammo, String weapon) {
        var level = test.getLevel();
        var gun = (VehicleEntity) BuiltInRegistries.ENTITY_TYPE.get(ResourceLocation.parse("superbwarfare:" + type)).create(level);
        var position = test.absoluteVec(new Vec3(4.5, 2, 4.5));
        gun.moveTo(position, 0, 0);
        gun.setNoGravity(true);
        level.addFreshEntity(gun);
        var stack = new ItemStack(BuiltInRegistries.ITEM.get(ResourceLocation.parse("superbwarfare:" + ammo)));
        var bot = test.spawn(FieldRadio.BOT.get(), new BlockPos(2, 2, 2));
        boolean mortar = gun instanceof com.atsuishio.superbwarfare.entity.vehicle.MortarEntity;
        bot.pack.setItem(0, stack);
        test.assertValueEqual(BotArtillery.findAmmo(bot, gun, stack.getItem()), 0, "crew loads one round from its pack");
        if (mortar) test.assertTrue(gun.getEntityData().get(com.atsuishio.superbwarfare.entity.vehicle.MortarEntity.FIRE_TIME) == 0,
                "loading must wait for the operator to initiate the shot");
        var data = gun.getGunData(weapon);
        var point = position.add(24, 0, 30);
        var launch = BotArtillery.solution(gun, gun.getEyePosition(), point, gun.getProjectileVelocity(data),
                gun.getProjectileGravity(data), !mortar);
        test.assertTrue(launch != null, "native weapon has a trajectory to the test point");
        boolean[] fired = {false};
        test.succeedWhen(() -> {
            if (!fired[0]) fired[0] = BotArtillery.fire(bot, null, gun, 0, launch, point);
            test.assertTrue(fired[0] && gun.getItem(0).isEmpty(), "after aiming the weapon fires and consumes its selected ammunition");
            if (mortar) {
                var shells = level.getEntitiesOfClass(com.atsuishio.superbwarfare.entity.projectile.MortarShellEntity.class,
                        gun.getBoundingBox().inflate(12));
                test.assertTrue(shells.size() == 1 && shells.getFirst().getOwner() == bot,
                        "one mortar shell belongs to the crew member who fired it");
            }
            gun.discard();
        });
    }

    @GameTest(template = "range", batch = "soldier_supply")
    public static void assignedBarrelConsumesFoodAndKeepsOrders(GameTestHelper test) {
        var bot = test.spawn(FieldRadio.BOT.get(), new BlockPos(4, 2, 4));
        var at = new BlockPos(5, 2, 4);
        test.setBlock(at, Blocks.BARREL);
        var pos = test.absolutePos(at);
        var barrel = (net.minecraft.world.level.block.entity.BarrelBlockEntity) test.getLevel().getBlockEntity(pos);
        barrel.setItem(0, new ItemStack(net.minecraft.world.item.Items.BREAD, 2));
        bot.orders().supply = pos;
        bot.orders().stealth = true;
        bot.orders().combatDistance = 18;
        bot.setHealth(12);
        bot.tickCount = 100;
        BotSupply.tick(bot);
        test.assertValueEqual(bot.getHealth(), 17f, "food heals the soldier");
        test.assertValueEqual(barrel.getItem(0).getCount(), 1, "one ration was consumed");
        var restored = new BotOrders();
        restored.load(bot.orders().save());
        test.assertTrue(restored.stealth && restored.combatDistance == 18 && pos.equals(restored.supply), "orders survive save and load");
        test.succeed();
    }

    @GameTest(template = "range", batch = "map_orders")
    public static void formationsAndStrikeScaleUseDistinctWorldPositions(GameTestHelper test) {
        BlockPos center = test.absolutePos(new BlockPos(4, 2, 4));
        Vec3 forward = new Vec3(0, 0, 1);
        for (var formation : Formation.values()) {
            var slots = new java.util.HashSet<BlockPos>();
            for (int i = 0; i < 12; i++) slots.add(formation.slot(center, forward, i, 12, 3));
            test.assertValueEqual(slots.size(), 12, "Formation slots: " + formation);
        }
        var settings = new StrikePlan.Settings(7, 3, 2, 3, 144, 80);
        var normal = StrikePlan.create(StrikePlan.Preset.TRIPLE, center, 90, settings, 100);
        var wider = StrikePlan.create(StrikePlan.Preset.TRIPLE, center, 90, settings, 250);
        var first = normal.passes().getFirst().bombs().getFirst().target();
        var spread = wider.passes().getFirst().bombs().getFirst().target();
        test.assertTrue(Math.abs(spread.getX() - center.getX()) > Math.abs(first.getX() - center.getX()), "wider bomb run");
        test.assertTrue(StrikePlan.blastRadius(22, 250) > StrikePlan.blastRadius(22, 100), "wider single bomb blast");
        test.succeed();
    }

    @GameTest(template = "range", batch = "crew_seats")
    public static void seatsCannotOverfillAndTheBotDriverCanYield(GameTestHelper test) {
        var level = test.getLevel();
        var vehicle = (VehicleEntity) BuiltInRegistries.ENTITY_TYPE.get(ResourceLocation.parse("superbwarfare:t_90a")).create(level);
        var origin = test.absolutePos(new BlockPos(4, 2, 4));
        vehicle.moveTo(Vec3.atBottomCenterOf(origin));
        level.addFreshEntity(vehicle);
        var driver = test.spawn(FieldRadio.BOT.get(), new BlockPos(4, 2, 4));
        test.assertTrue(driver.startRiding(vehicle) && vehicle.getFirstPassenger() == driver, "bot takes driver seat");
        var player = test.makeMockPlayer(GameType.SURVIVAL);
        player.moveTo(vehicle.position());
        vehicle.interact(player, net.minecraft.world.InteractionHand.MAIN_HAND);
        test.assertTrue(player.getVehicle() == vehicle && vehicle.getFirstPassenger() == player, "player takes the wheel");
        test.assertTrue(driver.getVehicle() == vehicle && vehicle.getSeatIndex(driver) == 1, "bot remains on the gunner seat");
        for (int i = 2; i < vehicle.getMaxPassengers(); i++) {
            var crew = test.spawn(FieldRadio.BOT.get(), new BlockPos(4, 2, 4));
            test.assertTrue(crew.startRiding(vehicle), "another real seat is free");
        }
        var overflow = test.spawn(FieldRadio.BOT.get(), new BlockPos(4, 2, 4));
        test.assertFalse(overflow.startRiding(vehicle, true), "even a forced mount must respect real capacity");
        test.assertTrue(overflow.getVehicle() == null && vehicle.getPassengers().size() == vehicle.getMaxPassengers(), "no phantom passenger");
        vehicle.discard();
        test.succeed();
    }

    @GameTest(template = "range", batch = "crew_seats")
    public static void launchersAcceptAirborneBotAircraftOutsideNativeHeightLimits(GameTestHelper test) {
        var level = test.getLevel();
        for (String id : java.util.List.of("ah_6", "a_10a")) {
            var aircraft = (VehicleEntity) BuiltInRegistries.ENTITY_TYPE.get(ResourceLocation.parse("superbwarfare:" + id)).create(level);
            Vec3 position = test.absoluteVec(new Vec3(4.5, 88, 4.5));
            aircraft.moveTo(position.x, position.y, position.z, 0, 0);
            level.addFreshEntity(aircraft);
            var pilot = test.spawn(FieldRadio.BOT.get(), new BlockPos(4, 2, 4));
            test.assertFalse(LauncherTargets.withinHeight(aircraft, 0, 64), "native Javelin height limit on an empty aircraft");
            test.assertTrue(pilot.startRiding(aircraft), "bot pilot has a real seat");
            test.assertTrue(LauncherTargets.withinHeight(aircraft, 0, 64), "Javelin can lock an airborne bot aircraft");
            aircraft.setPos(position.x, level.getHeight(net.minecraft.world.level.levelgen.Heightmap.Types.MOTION_BLOCKING,
                    aircraft.getBlockX(), aircraft.getBlockZ()) + 8, position.z);
            test.assertTrue(LauncherTargets.withinHeight(aircraft, 16, Double.MAX_VALUE), "aircraft may pass Igla's low-altitude limit");
            aircraft.discard();
        }
        test.succeed();
    }

    @GameTest(template = "range", batch = "soldier_menu")
    public static void personalMenuTransfersEquipmentAndFoodAndSavesOrders(GameTestHelper test) {
        var level = test.getLevel();
        var bot = test.spawn(FieldRadio.BOT.get(), new BlockPos(4, 2, 4));
        var player = test.makeMockPlayer(GameType.SURVIVAL);
        player.moveTo(bot.getX(), bot.getY(), bot.getZ());
        var menu = new BotMenu(0, player.getInventory(), bot);
        test.assertFalse(menu.stillValid(player), "only allies can use the menu");
        bot.setCommander(player.getUUID());
        var items = player.getInventory();
        var rifle = BotCommands.gun(level, ResourceLocation.parse("superbwarfare:m_4"));
        items.setItem(9, rifle.copy());
        items.setItem(10, new ItemStack(net.minecraft.world.item.Items.IRON_CHESTPLATE));
        items.setItem(11, new ItemStack(net.minecraft.world.item.Items.BREAD, 2));
        int armorSlot = 2;
        menu.quickMoveStack(player, 5);
        menu.quickMoveStack(player, 6);
        test.assertTrue(ItemStack.isSameItem(bot.getMainHandItem(), rifle) && items.getItem(9).isEmpty(), "rifle is transferred");
        test.assertTrue(menu.getSlot(armorSlot).getItem().is(net.minecraft.world.item.Items.IRON_CHESTPLATE), "chest armor equipped");
        bot.setHealth(12);
        test.assertTrue(menu.clickMenuButton(player, 3), "food heals the bot");
        test.assertValueEqual(bot.getHealth(), 17f, "bread healing");
        test.assertValueEqual(items.getItem(11).getCount(), 1, "eating consumes one food item");
        test.assertTrue(menu.clickMenuButton(player, 1), "follow order issued");
        var saved = new BotOrders();
        saved.load(bot.orders().save());
        test.assertValueEqual(saved.personal(), BotOrders.Personal.FOLLOW, "follow survives entity saves");
        test.assertTrue(menu.clickMenuButton(player, 2), "stay order issued");
        test.assertTrue(menu.clickMenuButton(player, 0), "returns control to the map");
        test.assertValueEqual(bot.orders().personal(), BotOrders.Personal.GROUP, "group mode");
        test.succeed();
    }

    @GameTest(template = "range", batch = "crew_seats")
    public static void followerTakesAnArmedSeatAndExitsWithPlayer(GameTestHelper test) {
        var level = test.getLevel();
        var tank = (VehicleEntity) BuiltInRegistries.ENTITY_TYPE.get(ResourceLocation.parse("superbwarfare:t_90a")).create(level);
        tank.moveTo(test.absoluteVec(new Vec3(4.5, 2, 4.5)));
        level.addFreshEntity(tank);
        var player = test.makeMockPlayer(GameType.SURVIVAL);
        player.moveTo(tank.position());
        test.assertTrue(player.startRiding(tank), "player boards first");
        var bot = test.spawn(FieldRadio.BOT.get(), new BlockPos(4, 2, 4));
        bot.setCommander(player.getUUID());
        bot.orders().setPersonal(bot, BotOrders.Personal.FOLLOW, player.getUUID());
        bot.orders().followLeader(bot, player);
        test.assertTrue(bot.getVehicle() == tank && tank.hasWeapon(tank.getSeatIndex(bot)), "bot chooses a weapon station");
        player.stopRiding();
        bot.orders().followLeader(bot, player);
        test.assertTrue(bot.getVehicle() == null, "bot follows leader out of the vehicle");
        tank.discard();
        test.succeed();
    }

    @GameTest(template = "range", batch = "shore_controls")
    public static void truckRejectsWaterAndBoatBacksAwayFromShore(GameTestHelper test) {
        var level = test.getLevel();
        for (int x = 1; x <= 10; x++) {
            for (int z = 1; z <= 9; z++) {
                test.setBlock(x, 0, z, Blocks.STONE);
                test.setBlock(x, 1, z, z < 5 ? Blocks.WATER : Blocks.STONE);
                for (int y = 2; y <= 8; y++) test.setBlock(x, y, z, Blocks.AIR);
            }
        }
        var boat = (VehicleEntity) BuiltInRegistries.ENTITY_TYPE.get(ResourceLocation.parse("superbwarfare:tiny_speedboat")).create(level);
        var truck = (VehicleEntity) BuiltInRegistries.ENTITY_TYPE.get(ResourceLocation.parse("superbwarfare:truck")).create(level);
        boat.moveTo(test.absoluteVec(new Vec3(5.5, 2, 5.2)), 0, 0);
        truck.moveTo(test.absoluteVec(new Vec3(5.5, 2, 5.2)), 180, 0);
        boat.setOnGround(true);
        boat.setEnergy(boat.getMaxEnergy());
        truck.setEnergy(truck.getMaxEnergy());
        test.assertFalse(BotDrive.clear(truck, 180, 3), "land vehicle detects water ahead");
        test.assertTrue(BotDrive.clear(boat, 180, 3), "boat sees water astern");
        new BotDrive().step(truck, test.absoluteVec(new Vec3(5.5, 2, -3.5)));
        test.assertFalse(truck.forwardInputDown(), "truck does not drive directly into water yaw="+truck.getYRot()+" clear="+BotDrive.clear(truck,180,3)+" surface="+BotDrive.surface(truck,truck.position().add(0,0,-3))+" position="+truck.position());
        new BotDrive().step(boat, test.absoluteVec(new Vec3(5.5, 2, 14.5)));
        test.assertTrue(boat.backInputDown() && !boat.forwardInputDown(), "beached boat uses native reverse input");
        boat.discard();
        truck.discard();
        test.succeed();
    }

    @GameTest(template = "range", timeoutTicks = 4000, batch = "remote_strike")
    public static void remoteStrikeTemporarilyLoadsItsTargetAndApproach(GameTestHelper test) {
        var level = test.getLevel();
        BlockPos target = test.absolutePos(new BlockPos(4, 2, 4)).offset(624, 0, 256);
        var settings = new StrikePlan.Settings(1, 2, 1, 1, 96, 32);
        var plan = StrikePlan.create(StrikePlan.Preset.MORTARS, target, 90, settings, 200);
        test.assertTrue(Operations.validMapPoint(level, target), "remote map point inside border");
        var footprint = StrikeChunks.footprint(plan, settings);
        test.assertTrue(footprint.size() >= 3, "the route holds more than the destination chunk");
        var lease = new StrikeChunks(level, footprint);
        test.succeedWhen(() -> {
            test.assertTrue(lease.ready(), "chunks must reach entity-ticking state without a nearby player");
            test.assertTrue(SbwEffects.canTarget(level, target), "remote strike has terrain to target");
            lease.release();
        });
    }

    @GameTest(template = "range", batch = "position_strength")
    public static void defenderAccountsForWeaponRangeAndCover(GameTestHelper test) {
        var level = test.getLevel();
        var bot = test.spawn(FieldRadio.BOT.get(), new BlockPos(4,2,2));
        bot.equip(BotCommands.gun(level, ResourceLocation.parse("superbwarfare:m_4")));
        var focus = bot.position().add(0,0,4);
        double open = DefenseAI.defensivePower(bot, focus);
        test.assertTrue(open > 0, "armed defender contributes at range");
        level.setBlockAndUpdate(bot.blockPosition().south(), Blocks.STONE.defaultBlockState());
        double covered = DefenseAI.defensivePower(bot, focus);
        test.assertTrue(covered >= open * 1.49, "low obstacle improves defensive position " + open + " / " + covered + " at " + bot.position());
        test.assertTrue(DefenseAI.defensivePower(bot, bot.position().add(0,0,200)) == 0, "out of weapon range");
        test.succeed();
    }
    @GameTest(template = "range", batch = "gun_damage")
    public static void projectileDamageKeepsItsFiringWeaponScale(GameTestHelper test) {
        var level = test.getLevel();
        var bot = test.spawn(FieldRadio.BOT.get(), new BlockPos(2,2,2));
        var target = test.spawnWithNoFreeWill(EntityType.PIG, new BlockPos(5,2,2));
        bot.assign(level.getScoreboard().addPlayerTeam("damage_red"));
        level.getScoreboard().addPlayerToTeam(target.getScoreboardName(), level.getScoreboard().addPlayerTeam("damage_blue"));
        var projectile = new net.minecraft.world.entity.projectile.Arrow(level, bot, net.minecraft.world.item.ItemStack.EMPTY, null);
        projectile.getPersistentData().putFloat("fieldradio_gun_damage", .5f);
        float health = target.getHealth();
        target.hurt(level.damageSources().arrow(projectile, bot), 8);
        test.assertTrue(Math.abs(target.getHealth() - (health - 4)) < .01, "regular shot deals half");
        target.invulnerableTime = 0;
        target.setHealth(target.getMaxHealth());
        projectile.getPersistentData().putFloat("fieldradio_gun_damage", 1f);
        health = target.getHealth();
        target.hurt(level.damageSources().arrow(projectile, bot), 8);
        test.assertTrue(Math.abs(target.getHealth() - (health - 8)) < .01, "sniper deals full damage");
        test.succeed();
    }
    @GameTest(template = "district", timeoutTicks = 180, batch = "crew_fire")
    public static void botFiresTheMountedSbwWeapon(GameTestHelper test) {
        testCrewFire(test, false);
    }

    @GameTest(template = "district", timeoutTicks = 180, batch = "crew_virtual_fire")
    public static void virtualVehicleAmmoLetsAnEmptyTankFireWithoutAddingRounds(GameTestHelper test) {
        testCrewFire(test, true);
    }

    private static void testCrewFire(GameTestHelper test, boolean unlimited) {
        var level = test.getLevel();
        // Keep the full 19-block line clear of structures left by neighbouring batches.
        for(int z=0;z<=28;z++)for(int x=0;x<=8;x++) {
            test.setBlock(x,1,z,Blocks.STONE);
            for(int y=2;y<=7;y++)test.setBlock(x,y,z,Blocks.AIR);
        }
        var allies = level.getScoreboard().addPlayerTeam("fieldtest_gunner");
        var enemies = level.getScoreboard().addPlayerTeam("fieldtest_gunner_target");
        var origin = test.absolutePos(new BlockPos(4, 2, 1));
        int height = origin.getY();
        var tank = (VehicleEntity) BuiltInRegistries.ENTITY_TYPE.get(ResourceLocation.parse("superbwarfare:t_90a")).create(level);
        test.assertTrue(tank != null, "SBW tank present");
        tank.moveTo(origin.getX() + .5, height + .1, origin.getZ() + .5, 0, 0);
        tank.setEnergy(tank.getMaxEnergy());
        test.assertTrue(level.addFreshEntity(tank), "tank can be placed");
        var bot = test.spawn(FieldRadio.BOT.get(), new BlockPos(4, 2, 1));
        bot.moveTo(tank.getX(), tank.getY(), tank.getZ());
        bot.assign(allies);
        bot.orders().apply(bot, BotOrders.Action.BOARD, origin, false, tank);
        var gun = tank.getGunData(bot);
        test.assertTrue(gun != null, "driver has a weapon");
        gun.ammo.set(unlimited ? 0 : 1);
        gun.virtualAmmo.set(0);
        gun.save();
        var target = test.spawnWithNoFreeWill(EntityType.COW, new BlockPos(4, 2, 8));
        Vec3 muzzle = tank.getShootPos(bot, 1);
        Vec3 line = tank.getShootVec(bot, 1).normalize();
        Vec3 targetAt = muzzle.add(line.scale(19));
        target.moveTo(targetAt.x, targetAt.y - target.getEyeHeight(), targetAt.z);
        target.setNoGravity(true);
        level.getScoreboard().addPlayerToTeam(target.getScoreboardName(), enemies);
        if (unlimited) {
            var source = level.getServer().createCommandSourceStack();
            var commands = level.getServer().getCommands();
            commands.performPrefixedCommand(source, "fieldradio config bots infiniteVehicleAmmo false");
            test.runAfterDelay(36, () -> {
                test.assertTrue(target.isAlive() && target.getHealth() == target.getMaxHealth(), "an empty tank cannot fire in finite mode");
                commands.performPrefixedCommand(source, "fieldradio config bots infiniteVehicleAmmo true");
                test.assertTrue(RadioConfig.BOTS_INFINITE_VEHICLE_AMMO.get(), "command enables virtual ammo at runtime");
            });
            test.succeedWhen(() -> {
                test.assertTrue(RadioConfig.BOTS_INFINITE_VEHICLE_AMMO.get(), "the mode has been enabled");
                test.assertTrue(!target.isAlive() || target.getHealth() < target.getMaxHealth()
                        || !level.getEntitiesOfClass(FastThrowableProjectile.class, tank.getBoundingBox().inflate(40),
                                shell -> shell.getOwner() == bot).isEmpty(), "the empty cannon fires a real shell");
                test.assertTrue(!BotVehicle.ready(tank, "Cannon"), "firing starts the shared tank reload "+BotService.describe(bot)+" alive="+target.isAlive()+" ammo="+tank.getGunData(bot).ammo.get());
                test.assertValueEqual(tank.getGunData(bot).ammo.get(), 0, "no free rounds are left in the magazine");
                test.assertValueEqual(tank.getGunData(bot).virtualAmmo.get(), 0, "no free rounds are left in reserve");
                commands.performPrefixedCommand(source, "fieldradio config bots infiniteVehicleAmmo false");
                tank.discard();
            });
        } else {
            test.succeedWhen(() -> {
                test.assertTrue(!BotVehicle.ready(tank, "Cannon"), "firing starts the shared tank reload "+BotService.describe(bot)+" alive="+target.isAlive()+" ammo="+tank.getGunData(bot).ammo.get());
                test.assertTrue(tank.getGunData(bot).ammo.get() == 0, "engaging the enemy must consume native vehicle ammunition");
                tank.discard();
            });
        }
    }

    @GameTest(template = "range", timeoutTicks = 150, batch = "bot_orders")
    public static void ordersPersistAndBotCanBoardSbwVehicleWithAiOff(GameTestHelper test) {
        var level = test.getLevel();
        var source = level.getServer().createCommandSourceStack();
        var team = level.getScoreboard().addPlayerTeam("fieldtest_crew");
        var bot = test.spawn(FieldRadio.BOT.get(), new BlockPos(4, 2, 4));
        bot.assign(team);
        bot.equip(BotCommands.gun(level, ResourceLocation.parse("superbwarfare:m_4")));
        var at = test.absolutePos(new BlockPos(4, 2, 5));
        var type = BuiltInRegistries.ENTITY_TYPE.get(ResourceLocation.parse("superbwarfare:t_90a"));
        var tank = (VehicleEntity) type.create(level);
        test.assertTrue(tank != null, "SBW tank present");
        Vec3 position = Vec3.atBottomCenterOf(at);
        tank.moveTo(position.x, position.y, position.z, 0, 0);
        test.assertTrue(level.addFreshEntity(tank), "tank can be placed");
        try {
            level.getServer().getCommands().performPrefixedCommand(source, "fieldradio bot off");
            test.assertFalse(RadioConfig.BOTS.get(), "AI off for placement");
            bot.orders().apply(bot, BotOrders.Action.BOARD, at, false, tank);
            test.assertTrue(bot.getVehicle() == tank && tank.getFirstPassenger() == bot, "bot can take the driver seat during setup");
            bot.orders().apply(bot, BotOrders.Action.PATROL, at.offset(0, 0, 20), false, null);
            bot.orders().apply(bot, BotOrders.Action.PATROL, at.offset(0, 0, 30), true, null);
            bot.orders().apply(bot, BotOrders.Action.RETURN_FIRE, at, false, null);
            var persisted = new BotOrders();
            persisted.load(bot.orders().save());
            test.assertValueEqual(persisted.destination(), at.offset(0, 0, 20), "first patrol point");
            persisted.arrive();
            test.assertValueEqual(persisted.destination(), at.offset(0, 0, 30), "appended patrol point");
            persisted.arrive();
            test.assertValueEqual(persisted.destination(), at.offset(0, 0, 20), "patrol loops");
            level.getServer().getCommands().performPrefixedCommand(source, "fieldradio bot on");
            test.assertTrue(RadioConfig.BOTS.get(), "AI re-enabled");
            bot.orders().apply(bot, BotOrders.Action.DISEMBARK, at, false, null);
            test.assertTrue(bot.getVehicle() == null, "bot can disembark from a tank");
        } finally {
            RadioConfig.BOTS.set(true);
            RadioConfig.BOTS.save();
            tank.discard();
        }
        test.succeed();
    }

    @GameTest(template = "range", batch = "bot_orders")
    public static void texturesOnlyAcceptKnownSkinCdnPaths(GameTestHelper test) {
        test.assertTrue(SkinLookup.trustedTexture(java.net.URI.create(
                "https://textures.minecraft.net/texture/1234567890abcdef1234567890abcdef")), "Mojang skin CDN");
        test.assertTrue(SkinLookup.trustedTexture(java.net.URI.create(
                "http://ely.by/storage/skins/69c6740d2993e5d6f6a7fc92420efc29.png")), "Ely skin CDN");
        test.assertFalse(SkinLookup.trustedTexture(java.net.URI.create(
                "https://textures.minecraft.net@localhost/texture/1234567890abcdef1234567890abcdef")), "untrusted host");
        test.succeed();
    }

    @GameTest(template = "range", timeoutTicks = 160, batch = "bot_orders")
    public static void mountedBotDrivesFueledSbwTankTowardItsOrder(GameTestHelper test) {
        var level = test.getLevel();
        var team = level.getScoreboard().addPlayerTeam("fieldtest_driver");
        var origin = test.absolutePos(new BlockPos(4, 2, 4));
        int height = level.getHeight(net.minecraft.world.level.levelgen.Heightmap.Types.MOTION_BLOCKING,
                origin.getX(), origin.getZ());
        var at = origin.atY(height);
        var type = BuiltInRegistries.ENTITY_TYPE.get(ResourceLocation.parse("superbwarfare:t_90a"));
        var tank = (VehicleEntity) type.create(level);
        test.assertTrue(tank != null, "SBW tank present");
        tank.moveTo(at.getX() + 0.5, at.getY() + 0.1, at.getZ() + 0.5, 0, 0);
        tank.setEnergy(tank.getMaxEnergy());
        test.assertTrue(level.addFreshEntity(tank), "tank can be placed");
        var bot = test.spawn(FieldRadio.BOT.get(), new BlockPos(4, 2, 4));
        bot.moveTo(tank.getX(), tank.getY(), tank.getZ());
        bot.assign(team);
        bot.orders().apply(bot, BotOrders.Action.BOARD, at, false, tank);
        test.assertTrue(bot.getVehicle() == tank, "driver is aboard");
        double start = tank.getZ();
        bot.orders().apply(bot, BotOrders.Action.MOVE, at.offset(10, 0, 6), false, null);
        double startX = tank.getX();
        test.succeedWhen(() -> {
            test.assertTrue(tank.getX() - startX > 2 && tank.getZ() - start > 0.2
                    && tank.getYRot() < -20, "tank must turn and move toward an off-axis order");
            tank.discard();
        });
    }

    @GameTest(template = "range", timeoutTicks = 180, batch = "bot_helicopter")
    public static void mountedBotPilotsSbwHelicopter(GameTestHelper test) {
        assertAirCrewFollowsOrder(test, "superbwarfare:ah_6", 0.065f);
    }

    @GameTest(template = "range", timeoutTicks = 180, batch = "bot_airplane")
    public static void mountedBotPilotsSbwAirplane(GameTestHelper test) {
        assertAirCrewFollowsOrder(test, "superbwarfare:a_10a", 0.78f);
    }

    private static void assertAirCrewFollowsOrder(GameTestHelper test, String id, float power) {
        var level = test.getLevel();
        var team = level.getScoreboard().addPlayerTeam("fieldtest_pilot");
        var origin = test.absolutePos(new BlockPos(4, 2, 4));
        int height = level.getHeight(net.minecraft.world.level.levelgen.Heightmap.Types.MOTION_BLOCKING,
                origin.getX(), origin.getZ());
        var at = origin.atY(height + 25);
        var type = BuiltInRegistries.ENTITY_TYPE.get(ResourceLocation.parse(id));
        var aircraft = (VehicleEntity) type.create(level);
        test.assertTrue(aircraft != null, "SBW aircraft present for " + id);
        aircraft.moveTo(at.getX() + 0.5, at.getY(), at.getZ() + 0.5, 0, 0);
        aircraft.setEnergy(aircraft.getMaxEnergy());
        aircraft.setEngineStart(true);
        aircraft.setEngineStartOver(true);
        aircraft.setPower(power);
        aircraft.setDeltaMovement(0, 0, 0.45);
        test.assertTrue(level.addFreshEntity(aircraft), "aircraft can be placed");
        var bot = test.spawn(FieldRadio.BOT.get(), new BlockPos(4, 2, 4));
        bot.moveTo(aircraft.getX(), aircraft.getY(), aircraft.getZ());
        bot.assign(team);
        bot.orders().apply(bot, BotOrders.Action.BOARD, at, false, aircraft);
        test.assertTrue(bot.getVehicle() == aircraft, "pilot is aboard");
        double start = aircraft.getZ();
        bot.orders().apply(bot, BotOrders.Action.MOVE, at.offset(0, 0, 22).atY(height), false, null);
        test.runAfterDelay(12, () -> {
            test.assertTrue(aircraft.getMouseMoveSpeedX() != 0 || aircraft.getMouseMoveSpeedY() != 0
                    || aircraft.forwardInputDown() || aircraft.downInputDown(), "pilot must feed steering inputs to SBW");
            test.assertTrue(aircraft.getZ() - start > 2.0 && aircraft.getY() > height + 10, "aircraft must follow route in the air");
            test.assertTrue(bot.getVehicle() == aircraft, "pilot must stay aboard");
            bot.discard();
            aircraft.discard();
            level.getScoreboard().removePlayerTeam(team);
            test.succeed();
        });
    }

    @GameTest(template = "range", batch = "config")
    public static void cooldownCommandSetsAndDisablesRequestDelay(GameTestHelper test) {
        var server = test.getLevel().getServer();
        var source = server.createCommandSourceStack();
        test.assertValueEqual(RadioConfig.COOLDOWN.getDefault(), 1, "fresh config defaults to one second");
        int original = RadioConfig.COOLDOWN.get();
        try {
            server.getCommands().performPrefixedCommand(source, "fieldradio config cooldown 1");
            test.assertValueEqual(RadioConfig.COOLDOWN.get(), 1, "one-second request cooldown");
            test.assertValueEqual(Operations.secondsRemaining(100, 119, RadioConfig.COOLDOWN.get()), 1, "one tick remaining");
            test.assertValueEqual(Operations.secondsRemaining(100, 120, RadioConfig.COOLDOWN.get()), 0, "expired at 20 ticks");
            server.getCommands().performPrefixedCommand(source, "fieldradio config cooldown 0");
            test.assertValueEqual(RadioConfig.COOLDOWN.get(), 0, "cooldown disabled");
            test.assertValueEqual(Operations.secondsRemaining(100, 100, RadioConfig.COOLDOWN.get()), 0,
                    "the last request stops blocking immediately");
            server.getCommands().performPrefixedCommand(source, "fieldradio config cooldown -1");
            test.assertValueEqual(RadioConfig.COOLDOWN.get(), 0, "invalid values leave the setting intact");
        } finally {
            RadioConfig.COOLDOWN.set(original);
            RadioConfig.COOLDOWN.save();
        }
        test.succeed();
    }

    @GameTest(template = "range", timeoutTicks = 100, batch = "player_targeting")
    public static void botAcquiresUnassignedPlayerAndRespectsTheirTeam(GameTestHelper test) {
        var level = test.getLevel();
        var scoreboard = level.getScoreboard();
        var team = scoreboard.addPlayerTeam("fieldtest_player_targets");
        var bot = test.spawn(FieldRadio.BOT.get(), new BlockPos(2, 2, 2));
        bot.assign(team);
        bot.equip(BotCommands.gun(level, ResourceLocation.parse("superbwarfare:m_4")));
        var profile = new com.mojang.authlib.GameProfile(java.util.UUID.randomUUID(), "FRTestPlayer");
        var player = new net.neoforged.neoforge.common.util.FakePlayer(level, profile);
        Vec3 at = Vec3.atBottomCenterOf(test.absolutePos(new BlockPos(7, 2, 2)));
        player.moveTo(at.x, at.y, at.z);
        level.addNewPlayer(player);
        test.assertTrue(level.getEntity(player.getUUID()) == player, "test player must be visible to AI in the world");
        test.assertTrue(CombatBot.hostile(bot, player), "an unassigned player should be targetable");
        test.assertTrue(CombatBot.hostile(bot, test.makeMockPlayer(GameType.CREATIVE)), "creative target practice is enabled");
        test.assertFalse(CombatBot.hostile(bot, test.makeMockPlayer(GameType.SPECTATOR)), "spectators must be ignored");
        test.startSequence()
                .thenWaitUntil(() -> test.assertTrue(bot.getTarget() == player, "AI must actually acquire the nearby player"))
                .thenExecute(() -> scoreboard.addPlayerToTeam(player.getScoreboardName(), team))
                .thenWaitUntil(() -> test.assertTrue(bot.getTarget() != player, "AI must drop a player who joins its team"))
                .thenExecute(() -> {
                    scoreboard.removePlayerFromTeam(player.getScoreboardName(), team);
                    level.removePlayerImmediately(player, Entity.RemovalReason.DISCARDED);
                })
                .thenSucceed();
    }

    @GameTest(template = "range", timeoutTicks = 120, batch = "bot_skin")
    public static void spawnCommandStoresSkinAndBotSignalsReload(GameTestHelper test) {
        var level = test.getLevel();
        for(int x=0;x<=8;x++)for(int z=0;z<=8;z++)test.setBlock(x,1,z,Blocks.STONE);
        var scoreboard = level.getScoreboard();
        scoreboard.addPlayerTeam("fieldtest_skin");
        var targetTeam = scoreboard.addPlayerTeam("fieldtest_skin_target");
        var spawn = new BlockPos(2, 2, 2);
        var worldPos = test.absolutePos(spawn);
        var source = level.getServer().createCommandSourceStack().withLevel(level).withPosition(Vec3.atBottomCenterOf(worldPos));
        level.getServer().getCommands().performPrefixedCommand(source, "fieldradio bot spawn fieldtest_skin superbwarfare:m_4 Notch");
        var bots = level.getEntitiesOfClass(CombatBot.class, new AABB(worldPos).inflate(1.0));
        test.assertValueEqual(bots.size(), 1, "one bot from the real spawn command");
        var bot = bots.getFirst();
        test.assertValueEqual(bot.skinData().getString("name"), "Notch", "requested skin name");
        var save = new net.minecraft.nbt.CompoundTag();
        bot.addAdditionalSaveData(save);
        test.assertValueEqual(save.getCompound("fieldradio_skin").getString("name"), "Notch", "saved skin name");
        var target = test.spawnWithNoFreeWill(EntityType.PIG, new BlockPos(7, 2, 2));
        scoreboard.addPlayerToTeam(target.getScoreboardName(), targetTeam);
        target.setInvulnerable(true);
        bot.setTarget(target);
        var gun = GunData.from(bot.getMainHandItem());
        gun.ammo.set(0);
        gun.save();
        test.startSequence()
                .thenWaitUntil(() -> test.assertTrue(bot.reloadPose(0) >= 0, "an empty magazine must trigger the reload pose"))
                .thenWaitUntil(() -> test.assertTrue(bot.reloadPose(0) < 0 && gun.ammo.get() > 0,
                        "the bot reloads its magazine and leaves its reload pose"))
                .thenSucceed();
    }

    @GameTest(template = "range", timeoutTicks = 80)
    public static void backgroundMortarIsCosmetic(GameTestHelper test) {
        BlockPos at = new BlockPos(4, 2, 4);
        test.setBlock(at, Blocks.GLASS);
        var victim = test.spawnWithNoFreeWill(EntityType.PIG, at.offset(1, 0, 0));
        float health = victim.getHealth();
        BlockPos origin = test.absolutePos(at);
        test.assertTrue(SbwEffects.drop(test.getLevel(), origin, Vec3.ZERO, SbwEffects.Payload.MORTAR,
                null, null, true, false), "The background mortar must spawn as an SBW projectile");
        var shells = test.getLevel().getEntitiesOfClass(FastThrowableProjectile.class,
                new AABB(origin).inflate(2, 40, 2));
        test.assertValueEqual(shells.size(), 1, "spawned mortar shells");
        var shell = shells.getFirst();
        test.assertValueEqual(BuiltInRegistries.ENTITY_TYPE.getKey(shell.getType()),
                ResourceLocation.parse("superbwarfare:mortar_shell"), "mortar entity type");
        test.succeedWhen(() -> {
            test.assertTrue(shell.isRemoved(), "Mortar must disappear on impact");
            test.assertTrue(shell.getPersistentData().getCompound("fieldradio_shell").getBoolean("impact"),
                    "A real SBW impact should drive the effects");
            test.assertBlockPresent(Blocks.GLASS, at);
            test.assertValueEqual(victim.getHealth(), health, "ambient impact damage");
        });
    }

    @GameTest(template = "range", timeoutTicks = 200)
    public static void aircraftMovesAndDropsSbwBomb(GameTestHelper test) {
        BlockPos at = new BlockPos(4, 2, 4);
        test.setBlock(at, Blocks.STONE);
        BlockPos center = test.absolutePos(at);
        Vec3 bearing = new Vec3(1, 0, 0);
        Entity plane = SbwEffects.flyover(test.getLevel(), center, bearing, false, null);
        test.assertTrue(plane != null, "A-10A must spawn");
        test.assertValueEqual(BuiltInRegistries.ENTITY_TYPE.getKey(plane.getType()),
                ResourceLocation.parse("superbwarfare:a_10a"), "aircraft entity type");
        test.assertTrue(((StrikeAircraft) plane).fieldradio$isStrikeAircraft(), "scripted aircraft is marked for smoke suppression");
        double start = plane.getX();
        test.runAfterDelay(StrikePlan.AIR_LEAD + 2, () -> {
            test.assertTrue(plane.getX() >= start + 9, "A-10A should cross the target zone under server control");
            test.assertTrue(SbwEffects.drop(test.getLevel(), center, bearing, SbwEffects.Payload.BOMB,
                    plane.position().add(0, -2, 0), null, false, false), "The plane must release a bomb");
            var bombs = test.getLevel().getEntitiesOfClass(FastThrowableProjectile.class,
                    new AABB(center).inflate(55, 60, 55),
                    shell -> BuiltInRegistries.ENTITY_TYPE.getKey(shell.getType()).equals(ResourceLocation.parse("superbwarfare:mk_82")));
            test.assertValueEqual(bombs.size(), 1, "spawned Mk 82s");
            var bomb = bombs.getFirst();
            test.assertTrue(bomb.getExplosionRadius() == RadioConfig.BOMB_RADIUS.get()
                    && bomb.getExplosionDamage() == RadioConfig.BOMB_DAMAGE.get(), "radio bomb balance");
            test.runAfterDelay(32, () -> {
                test.assertTrue(bomb.getPersistentData().getCompound("fieldradio_shell").getBoolean("impact"),
                        "Mk 82 must hit the target area (position " + bomb.position() + ", age " + bomb.tickCount + ")");
                test.assertBlockPresent(Blocks.STONE, at);
            });
        });
        test.runAfterDelay(StrikePlan.AIR_LEAD + 64, () -> test.succeedIf(() ->
                test.assertTrue(plane.isRemoved(), "Temporary aircraft must leave the world")));
    }

    @GameTest(template = "range")
    public static void strikePatternsAndZoneCommands(GameTestHelper test) {
        var level = test.getLevel();
        BlockPos center = test.absolutePos(new BlockPos(4, 2, 4));
        var commands = level.getServer().getCommands();
        var source = level.getServer().createCommandSourceStack().withLevel(level).withPosition(Vec3.atCenterOf(center));
        var zones = Zones.of(level);
        commands.performPrefixedCommand(source, "fieldradio zone on");
        test.assertTrue(zones.enabled(), "front starts for all players");
        commands.performPrefixedCommand(source, "fieldradio zone intensity 10");
        test.assertValueEqual(zones.intensity(), 10, "maximum intensity");
        commands.performPrefixedCommand(source, "fieldradio zone intensity 11");
        test.assertValueEqual(zones.intensity(), 10, "out-of-range intensity is rejected");
        var persisted = Zones.load(zones.save(new net.minecraft.nbt.CompoundTag(), level.registryAccess()), level.registryAccess());
        test.assertTrue(persisted.enabled() && persisted.intensity() == 10, "front settings persist");
        commands.performPrefixedCommand(source, "fieldradio zone off");
        test.assertFalse(zones.enabled(), "front stops");
        commands.performPrefixedCommand(source, "fieldradio zone intensity 1");
        var settings = new StrikePlan.Settings(12, 3, 2, 3, 144, 80);
        var shells = StrikePlan.create(StrikePlan.Preset.MIXED, center, 90, settings);
        test.assertValueEqual(shells.artillery().size(), 12, "artillery rounds");
        test.assertTrue(shells.artillery().stream().anyMatch(round -> round.payload() == SbwEffects.Payload.ROCKET),
                "Mixed artillery must include rockets");
        var bombs = StrikePlan.create(StrikePlan.Preset.TRIPLE, center, 90, settings).passes().getFirst().bombs();
        test.assertValueEqual(bombs.stream().map(StrikePlan.Round::target).toList(),
                java.util.List.of(center.offset(-6, 0, 0), center, center.offset(6, 0, 0)), "eastbound bombs");
        var north = StrikePlan.create(StrikePlan.Preset.TRIPLE, center, 0, settings).passes().getFirst().bombs();
        test.assertValueEqual(north.getFirst().target(), center.offset(0, 0, 6), "rotated northbound approach");
        var waves = StrikePlan.create(StrikePlan.Preset.WAVES, center, 0, settings);
        test.assertValueEqual(waves.passes().size(), 6, "aircraft in two waves");
        test.assertValueEqual(waves.passes().get(3).release(), StrikePlan.WAVE_GAP, "second wave delay");
        var inventory = new SimpleContainer(new ItemStack(FieldRadio.AIR_ORDER.get(), 2),
                new ItemStack(FieldRadio.AIR_ORDER.get(), 1), new ItemStack(FieldRadio.ARTILLERY_ORDER.get()));
        test.assertFalse(Supply.consume(inventory, FieldRadio.AIR_ORDER.get(), 4), "insufficient stock must not be used");
        test.assertValueEqual(Supply.count(inventory, FieldRadio.AIR_ORDER.get()), 3, "stock after rejection");
        test.assertTrue(Supply.consume(inventory, FieldRadio.AIR_ORDER.get(), 3), "valid request spends orders");
        test.assertValueEqual(Supply.count(inventory, FieldRadio.ARTILLERY_ORDER.get()), 1, "other order type");
        test.succeed();
    }

    @GameTest(template = "range", timeoutTicks = 80)
    public static void rocketBurstUsesSbwAndKeepsTerrain(GameTestHelper test) {
        BlockPos at = new BlockPos(4, 2, 4);
        test.setBlock(at, Blocks.GLASS);
        BlockPos center = test.absolutePos(at);
        test.assertTrue(SbwEffects.drop(test.getLevel(), center, Vec3.ZERO, SbwEffects.Payload.ROCKET,
                null, null, false, false), "The artillery burst must launch an SBW rocket");
        var rockets = test.getLevel().getEntitiesOfClass(FastThrowableProjectile.class,
                new AABB(center).inflate(2, 32, 2));
        test.assertValueEqual(rockets.size(), 1, "spawned rockets");
        var rocket = rockets.getFirst();
        test.assertValueEqual(BuiltInRegistries.ENTITY_TYPE.getKey(rocket.getType()),
                ResourceLocation.parse("superbwarfare:small_rocket"), "rocket entity type");
        test.succeedWhen(() -> {
            test.assertTrue(rocket.getPersistentData().getCompound("fieldradio_shell").getBoolean("impact"),
                    "The SBW rocket must reach the ground");
            test.assertBlockPresent(Blocks.GLASS, at);
        });
    }

    @GameTest(template = "range", timeoutTicks = 150, batch = "air_defence")
    public static void sbwMissileInterceptsBomber(GameTestHelper test) {
        var level = test.getLevel();
        BlockPos at = test.absolutePos(new BlockPos(4, 2, 4));
        Vec3 bearing = new Vec3(1, 0, 0);
        // A GameTest normally ticks only the fixture chunks. Keep the launch lane ticking like nearby players do.
        var forced = new java.util.ArrayList<ChunkPos>();
        for (int step = -80; step <= 16; step += 16) {
            var chunk = new ChunkPos(at.offset(step, 0, 0));
            if (level.setChunkForced(chunk.x, chunk.z, true)) forced.add(chunk);
        }
        var plane = (VehicleEntity) SbwEffects.flyover(level, at, bearing, true, null);
        test.assertTrue(plane != null, "Heavy bomber must spawn");
        test.assertValueEqual(BuiltInRegistries.ENTITY_TYPE.getKey(plane.getType()),
                ResourceLocation.parse("superbwarfare:ac_130h"), "heavy aircraft");
        var operator = test.spawnWithNoFreeWill(EntityType.PIG, new BlockPos(4, 2, 6));
        float fullHealth = plane.getHealth();
        var launched = new java.util.concurrent.atomic.AtomicReference<MissileProjectile>();
        for (int i = 0; i < 3; i++) {
            test.runAfterDelay(StrikePlan.AIR_LEAD - 21 + i * 6L, () -> {
                if (!SbwEffects.canRelease(plane)) return;
                var missileType = BuiltInRegistries.ENTITY_TYPE.get(ResourceLocation.parse("superbwarfare:fim_92_missile"));
                var missile = (MissileProjectile) missileType.create(level);
                test.assertTrue(missile != null, "SBW FIM-92 must be present");
                Vec3 from = plane.getBoundingBox().getCenter().subtract(11, 0, 0);
                missile.moveTo(from.x, from.y, from.z, -90, 0);
                missile.setDeltaMovement(3, 0, 0);
                missile.setTargetUUID(plane.getStringUUID());
                missile.setOwner(operator);
                missile.setDamage(260);
                missile.setExplosionDamage(90);
                missile.setExplosionRadius(6);
                missile.setExplosionDestroy(false);
                launched.set(missile);
                level.addFreshEntity(missile);
            });
        }
        test.runAfterDelay(StrikePlan.AIR_LEAD - 1, () -> {
            for (var chunk : forced) level.setChunkForced(chunk.x, chunk.z, false);
            var missile = launched.get();
            test.assertTrue(plane.getHealth() < fullHealth, "The FIM-92 must damage the bomber ("
                    + (missile == null ? "awaiting launch" : "rocket age " + missile.tickCount + ", distance "
                    + missile.distanceTo(plane) + ", removed " + missile.isRemoved()) + ")");
            test.assertFalse(SbwEffects.canRelease(plane), "A downed bomber must be unable to release its payload, remaining health "
                    + plane.getHealth());
            test.succeed();
        });
    }

    @GameTest(template = "range", timeoutTicks = 130, batch = "teams")
    public static void teamBotUsesSbwGunAgainstEnemy(GameTestHelper test) {
        teamBotUsesGun(test, "superbwarfare:m_4");
    }

    // TaCZ's draw and cycling timings use wall-clock time, while GameTestServer executes ticks as fast as it can.
    @GameTest(template = "range", timeoutTicks = 4000, batch = "tacz")
    public static void teamBotUsesTaczGunAgainstEnemy(GameTestHelper test) {
        if (net.neoforged.fml.ModList.get().isLoaded("tacz")) teamBotUsesGun(test, "tacz:m4a1");
        else test.succeed();
    }

    private static void teamBotUsesGun(GameTestHelper test, String id) {
        var level = test.getLevel();
        var scoreboard = level.getScoreboard();
        var red = scoreboard.getPlayerTeam("fieldtest_red");
        if (red == null) red = scoreboard.addPlayerTeam("fieldtest_red");
        var blue = scoreboard.getPlayerTeam("fieldtest_blue");
        if (blue == null) blue = scoreboard.addPlayerTeam("fieldtest_blue");
        var bot = test.spawn(FieldRadio.BOT.get(), new BlockPos(2, 2, 2));
        var friend = test.spawnWithNoFreeWill(EntityType.PIG, new BlockPos(2, 2, 7));
        var target = test.spawnWithNoFreeWill(EntityType.PIG, new BlockPos(7, 2, 2));
        bot.assign(red);
        scoreboard.addPlayerToTeam(friend.getScoreboardName(), red);
        scoreboard.addPlayerToTeam(target.getScoreboardName(), blue);
        bot.equip(BotCommands.gun(level, ResourceLocation.parse(id)));
        test.assertFalse(bot.getMainHandItem().isEmpty(), "Bot must hold the real gun from " + id);
        float friendHealth = friend.getHealth();
        float targetHealth = target.getHealth();
        test.succeedWhen(() -> {
            test.assertTrue(target.getHealth() < targetHealth, "Enemy team should take real gun damage");
            test.assertValueEqual(friend.getHealth(), friendHealth, "friendly fighter's health");
        });
    }

    @GameTest(template = "range", batch = "teams")
    public static void taczEquipmentPreservesGunType(GameTestHelper test) {
        if (net.neoforged.fml.ModList.get().isLoaded("tacz")) {
            var rifle = BotCommands.gun(test.getLevel(), ResourceLocation.parse("tacz:m4a1"));
            var shotgun = BotCommands.gun(test.getLevel(), ResourceLocation.parse("tacz:m1014"));
            test.assertTrue(!rifle.isEmpty() && !shotgun.isEmpty(), "TaCZ gunpack entries must create usable items");
            test.assertValueEqual(TaczSupport.style(rifle), CombatBot.Style.RIFLE, "TaCZ rifle behaviour");
            test.assertValueEqual(TaczSupport.style(shotgun), CombatBot.Style.SHOTGUN, "TaCZ shotgun behaviour");
        }
        test.succeed();
    }

    @GameTest(template = "range", timeoutTicks = 90, batch = "terrain")
    public static void bombBreaksBlocksWhenAuthorized(GameTestHelper test) {
        BlockPos at = new BlockPos(4, 2, 4);
        // The GameTest structure has a barrier roof. Leave a clear column for the drop.
        for (int y = 1; y < 27; y++) {
            if (test.getBlockState(at.above(y)).is(Blocks.BARRIER)) test.setBlock(at.above(y), Blocks.AIR);
        }
        test.setBlock(at, Blocks.GLASS);
        BlockPos center = test.absolutePos(at);
        test.assertTrue(SbwEffects.drop(test.getLevel(), center, Vec3.ZERO, SbwEffects.Payload.BOMB,
                Vec3.atCenterOf(center).add(0, 27, 0), null, false, true), "Bomb must spawn");
        test.succeedWhen(() -> test.assertBlockNotPresent(Blocks.GLASS, at));
    }

    @GameTest(template = "range", timeoutTicks = 80, batch = "front")
    public static void mixedFrontUsesRealCosmeticSbwRounds(GameTestHelper test) {
        var names = java.util.List.of("mortar", "rocket", "cannon", "grenade");
        var types = java.util.List.of("mortar_shell", "small_rocket", "cannon_shell", "gun_grenade");
        var level = test.getLevel();
        var rounds = new java.util.ArrayList<FastThrowableProjectile>();
        for (int i = 0; i < names.size(); i++) {
            BlockPos at = new BlockPos(1 + i * 2, 2, 4);
            test.setBlock(at, Blocks.GLASS);
            var origin = test.absolutePos(at);
            var payload = SbwEffects.backgroundPayload(names.get(i));
            test.assertTrue(SbwEffects.drop(level, origin, Vec3.ZERO, payload, null, null, true, false), "Spawn " + names.get(i));
            var entityId = ResourceLocation.fromNamespaceAndPath("superbwarfare", types.get(i));
            var shells = level.getEntitiesOfClass(FastThrowableProjectile.class, new AABB(origin).inflate(1, 38, 1),
                    shell -> BuiltInRegistries.ENTITY_TYPE.getKey(shell.getType()).equals(entityId));
            test.assertValueEqual(shells.size(), 1, "SBW projectile " + entityId);
            rounds.add(shells.getFirst());
        }
        test.succeedWhen(() -> {
            for (int i = 0; i < rounds.size(); i++) {
                var data = rounds.get(i).getPersistentData().getCompound("fieldradio_shell");
                test.assertTrue(data.getBoolean("impact"), types.get(i) + " must drive impact effects");
                test.assertBlockPresent(Blocks.GLASS, new BlockPos(1 + i * 2, 2, 4));
            }
        });
    }
    @GameTest(template = "range", batch = "assault_melee", timeoutTicks = 120)
    public static void unarmedAssaulterAttacksAndDoesNotCrouchOnApproach(GameTestHelper test) {
        var level = test.getLevel();
        for (int x = 1; x <= 8; x++) for (int z = 1; z <= 8; z++) test.setBlock(x,1,z,Blocks.STONE);
        var bot = test.spawn(FieldRadio.BOT.get(), new BlockPos(4,2,2));
        var target = test.spawnWithNoFreeWill(EntityType.ZOMBIE, new BlockPos(4,2,7));
        bot.assign(level.getScoreboard().addPlayerTeam("melee_assault"));
        bot.orders().assign(BotOrders.Action.ASSAULT, target.blockPosition(), target.blockPosition(), 8);
        bot.setTarget(target);
        bot.setOnGround(true);
        bot.setLastHurtByMob(target);
        bot.updateCombatStance(target);
        test.assertTrue(!bot.isCrouching() && !bot.prone(), "assault advance keeps moving stance under fire");
        float health = target.getHealth();
        test.succeedWhen(() -> test.assertTrue(target.getHealth() < health, "unarmed soldier reaches and hits enemy"));
    }
    @GameTest(template = "range", batch = "danger_strength")
    public static void retreatRequiresMajorDisadvantage(GameTestHelper test) {
        test.assertFalse(DangerAI.overwhelmed(20, 40), "twofold opposition does not force retreat");
        test.assertTrue(DangerAI.overwhelmed(20, 50), "overwhelming opposition triggers retreat");
        test.succeed();
    }
    @GameTest(template = "range", batch = "learning")
    public static void soldierLearnsAndPersistsFiringTempo(GameTestHelper test) {
        var model = new BotLearning();
        for (int i = 0; i < 80; i++) { model.shot(1); model.hit(1); model.shot(0); }
        var restored = new BotLearning();
        restored.load(model.save());
        var random = net.minecraft.util.RandomSource.create(123);
        int selected = 0;
        for (int i = 0; i < 100; i++) if (restored.choose(8, i * 81, random) == 1) selected++;
        test.assertTrue(selected > 70, "successful tempo is preferred after reload");
        test.assertTrue(restored.choose(30, 100000, random) >= 2, "distance uses independent learning");
        test.succeed();
    }
    @GameTest(template = "range", batch = "spawn_training")
    public static void spawnTrainingIsIndependentAndSaved(GameTestHelper test) {
        var level = test.getLevel();
        var server = level.getServer();
        level.getScoreboard().addPlayerTeam("training_test");
        var pos = test.absolutePos(new BlockPos(4,2,4));
        var source = server.createCommandSourceStack().withLevel(level)
                .withPosition(net.minecraft.world.phys.Vec3.atBottomCenterOf(pos));
        server.getCommands().performPrefixedCommand(source, "fieldradio bot spawn training_test superbwarfare:m_4 training 4");
        var bots = level.getEntitiesOfClass(CombatBot.class, new net.minecraft.world.phys.AABB(pos).inflate(3));
        test.assertTrue(bots.size() == 1, "command creates soldier");
        var bot = bots.getFirst();
        test.assertTrue(bot.training() == 4 && bot.skill().equals(BotSkill.of(4)), "training controls skill");
        var saved = new net.minecraft.nbt.CompoundTag();
        bot.addAdditionalSaveData(saved);
        var restored = FieldRadio.BOT.get().create(level);
        restored.readAdditionalSaveData(saved);
        test.assertTrue(restored.training() == 4, "training persists");
        server.getCommands().performPrefixedCommand(source, "fieldradio bot spawn training_test superbwarfare:m_4 training 6");
        test.assertTrue(level.getEntitiesOfClass(CombatBot.class, new net.minecraft.world.phys.AABB(pos).inflate(3)).size() == 1, "invalid level rejected");
        test.succeed();
    }
    @GameTest(template = "range", batch = "guided_bot", timeoutTicks = 220)
    public static void soldierLocksEnemyAircraftWithIgla(GameTestHelper test) { testGuidedWeapon(test, false); }
    @GameTest(template = "range", batch = "guided_bot_javelin", timeoutTicks = 220)
    public static void soldierLocksEnemyVehicleWithJavelin(GameTestHelper test) { testGuidedWeapon(test, true); }
    private static void testGuidedWeapon(GameTestHelper test, boolean javelin) {
        var level = test.getLevel();
        for (int x=1; x<=8; x++) for (int z=1; z<=8; z++) { test.setBlock(x,1,z,Blocks.STONE); for (int y=4; y<=8; y++) test.setBlock(x,y,z,Blocks.AIR); }
        var bot = test.spawn(FieldRadio.BOT.get(), new BlockPos(2,2,2));
        var pilot = test.spawn(FieldRadio.BOT.get(), new BlockPos(6,2,6));
        bot.assign(level.getScoreboard().addPlayerTeam("igla_friendly"));
        pilot.assign(level.getScoreboard().addPlayerTeam("igla_enemy"));
        var plane = (VehicleEntity) net.minecraft.core.registries.BuiltInRegistries.ENTITY_TYPE
                .get(ResourceLocation.parse("superbwarfare:ah_6")).create(level);
        test.assertTrue(plane != null, "helicopter exists");
        plane.moveTo(pilot.getX(), pilot.getY()+4, pilot.getZ(), 0, 0);
        level.addFreshEntity(plane);
        pilot.startRiding(plane, true);
        pilot.setNoAi(true);
        plane.setNoGravity(true);
        var gun = BotCommands.gun(level, ResourceLocation.parse(javelin ? "superbwarfare:javelin" : "superbwarfare:igla_9k38"));
        test.assertTrue(!gun.isEmpty() && CombatBot.launcherTargetAllowed(gun, pilot), "igla accepts aircraft");
        bot.equip(gun);
        bot.setTarget(pilot);
        var found = new java.util.concurrent.atomic.AtomicBoolean();
        test.onEachTick(() -> {
            if (!level.getEntitiesOfClass(com.atsuishio.superbwarfare.entity.projectile.MissileProjectile.class,
                    bot.getBoundingBox().inflate(100), missile -> javelin
                            ? missile instanceof com.atsuishio.superbwarfare.entity.projectile.JavelinMissileEntity
                            : missile instanceof com.atsuishio.superbwarfare.entity.projectile.IglaMissileEntity).isEmpty()) found.set(true);
        });
        test.succeedWhen(() -> test.assertTrue(found.get(), "bot launches guided missile "+BotService.describe(bot)+" pilot="+pilot.isPassenger()+" distance="+bot.distanceTo(pilot)));
    }
    @GameTest(template = "range", timeoutTicks = 4000, batch = "sbw_minigun")
    public static void soldierFiresSbwMinigun(GameTestHelper test) {
        teamBotUsesGun(test, "superbwarfare:minigun");
    }

    @GameTest(template = "range", timeoutTicks = 4000, batch = "tacz_minigun")
    public static void soldierFiresTaczMinigun(GameTestHelper test) {
        if (net.neoforged.fml.ModList.get().isLoaded("tacz")) teamBotUsesGun(test, "tacz:minigun");
        else test.succeed();
    }
    @GameTest(template = "range", batch = "uncapped_spawn")
    public static void commandCreatesMoreThanThirtyTwoSoldiers(GameTestHelper test) {
        var level = test.getLevel();
        var team = level.getScoreboard().addPlayerTeam("uncapped");
        for (int i = 0; i < 32; i++) {
            var bot = test.spawn(FieldRadio.BOT.get(), new BlockPos(2,2,2));
            bot.assign(team);
            bot.setNoAi(true);
        }
        var point = test.absolutePos(new BlockPos(6,2,6));
        var source = level.getServer().createCommandSourceStack().withLevel(level)
                .withPosition(Vec3.atBottomCenterOf(point));
        level.getServer().getCommands().performPrefixedCommand(source,
                "fieldradio bot spawn uncapped superbwarfare:m_4");
        var bots = level.getEntitiesOfClass(CombatBot.class, new AABB(point).inflate(20));
        test.assertTrue(bots.size() >= 33, "thirty-third soldier spawns");
        test.succeed();
    }
    @GameTest(template = "range", batch = "auto_spawner", timeoutTicks = 130)
    public static void automaticSpawnerHonorsPerBlockLimitAndRefillsLosses(GameTestHelper test) {
        var level=test.getLevel();
        for(int x=0;x<=8;x++)for(int z=0;z<=8;z++)test.setBlock(x,1,z,Blocks.STONE);
        var team=level.getScoreboard().addPlayerTeam("spawner_auto");
        var pos=new BlockPos(4,2,4);
        test.setBlock(pos,FieldRadio.AUTO_SPAWNER.get());
        var entity=(AutoSpawnerEntity)level.getBlockEntity(test.absolutePos(pos));
        var screenMenu = new SpawnerMenu(0, test.makeMockPlayer(GameType.CREATIVE).getInventory(), entity);
        test.assertTrue(screenMenu.data.getList("teams", 8).stream().anyMatch(value -> value.getAsString().equals(team.getName()))
                && screenMenu.data.getList("guns", 8).stream().anyMatch(value -> value.getAsString().equals("superbwarfare:m_4")),
                "spawner menu supplies server team and weapon completion choices");
        var tag=entity.settings();
        tag.putString("team",team.getName());tag.putInt("training",4);
        tag.putInt("amount",2);tag.putInt("limit",3);tag.putInt("interval",1);tag.putBoolean("enabled",true);
        test.assertTrue(entity.configure(tag,java.util.UUID.randomUUID()),"settings accepted");
        java.util.function.Supplier<java.util.List<CombatBot>> soldiers=() -> level.getEntitiesOfClass(CombatBot.class,
                new AABB(test.absolutePos(pos)).inflate(9),b -> b.getTeam()==team && b.isAlive());
        test.runAfterDelay(19,() -> test.assertTrue(soldiers.get().isEmpty(),"timer waits"));
        test.runAfterDelay(25,() -> test.assertTrue(soldiers.get().size()==2,"first batch"));
        test.runAfterDelay(45,() -> {
            var bots=soldiers.get();
            test.assertTrue(bots.size()==3,"limit caps second batch");
            for(var bot:bots) {
                test.assertTrue(bot.training()==4,"training applied");
                bot.setNoAi(true);
            }
            var saved=entity.saveWithoutMetadata(level.registryAccess());
            var restored=new AutoSpawnerEntity(entity.getBlockPos(),entity.getBlockState());
            restored.loadWithComponents(saved,level.registryAccess());
            test.assertTrue(restored.settings().getInt("alive")==3 && restored.settings().getInt("limit")==3,"limit survives save");
            bots.getFirst().discard();
        });
        test.runAfterDelay(75,() -> {
            test.assertTrue(soldiers.get().size()==3,"loss replaced without exceeding limit");
            tag.putBoolean("enabled",false);
            entity.configure(tag,java.util.UUID.randomUUID());
            soldiers.get().getFirst().discard();
        });
        test.runAfterDelay(110,() -> {
            test.assertTrue(soldiers.get().size()==2,"disabled spawner stays idle");
            test.succeed();
        });
    }
    @GameTest(template = "range", batch = "counter_player")
    public static void defendersCounterattackPlayerAndLeaveReserve(GameTestHelper test) {
        var level=test.getLevel();
        for(int x=0;x<=8;x++)for(int z=0;z<=8;z++)test.setBlock(x,1,z,Blocks.STONE);
        var team=level.getScoreboard().addPlayerTeam("counter_defenders");
        var enemyTeam=level.getScoreboard().addPlayerTeam("counter_player");
        var player=test.makeMockPlayer(GameType.SURVIVAL);
        var point=test.absolutePos(new BlockPos(6,2,6));
        player.moveTo(Vec3.atBottomCenterOf(point));
        level.getScoreboard().addPlayerToTeam(player.getScoreboardName(),enemyTeam);
        var bots=new java.util.ArrayList<CombatBot>();
        for(int i=0;i<6;i++) {
            var bot=test.spawn(FieldRadio.BOT.get(),new BlockPos(1+i,2,2));
            bot.assign(team);
            bot.equip(BotCommands.gun(level,ResourceLocation.parse("superbwarfare:m_4")));
            bot.orders().assign(BotOrders.Action.DEFEND,test.absolutePos(new BlockPos(4,2,3)),bot.blockPosition(),8);
            bot.setOnGround(true);
            bots.add(bot);
        }
        bots.getFirst().hurt(level.damageSources().playerAttack(player),8);
        DefenseAI.plan(bots.getFirst());
        long counter=bots.stream().filter(b -> b.defense.counterattacking(b)).count();
        test.assertTrue(counter>=3 && counter<=4,"large counterattack leaves reserve against player");

        test.succeed();
    }
    @GameTest(template = "range", batch = "defense_positions", timeoutTicks = 80)
    public static void defenderOccupiesAvailableStationaryGun(GameTestHelper test) {
        var level=test.getLevel();
        for(int x=0;x<=8;x++)for(int z=0;z<=8;z++)test.setBlock(x,1,z,Blocks.STONE);
        var bot=test.spawn(FieldRadio.BOT.get(),new BlockPos(4,2,4));
        bot.assign(level.getScoreboard().addPlayerTeam("positions_defenders"));
        bot.orders().assign(BotOrders.Action.DEFEND,bot.blockPosition(),bot.blockPosition(),8);
        var post=FieldRadio.MOUNT.get().create(level);
        post.moveTo(bot.getX()+1,bot.getY(),bot.getZ(),0,0);
        level.addFreshEntity(post);
        var positions=new DefensePositions();
        test.onEachTick(() -> positions.tick(bot));
        test.succeedWhen(() -> {
            test.assertTrue(bot.getVehicle()==post,"defender takes vacant gun");
            test.assertTrue(bot.orders().mission==BotOrders.Action.DEFEND,"defense order retained");
        });
    }
    @GameTest(template = "range", batch = "vehicle_detour")
    public static void truckRouteFindsPassAroundWall(GameTestHelper test) {
        var level=test.getLevel();
        for(int x=0;x<=28;x++)for(int z=0;z<=24;z++) {
            test.setBlock(x,1,z,Blocks.STONE);
            for(int y=2;y<=7;y++)test.setBlock(x,y,z,Blocks.AIR);
        }
        for(int z=2;z<=16;z++)for(int y=2;y<=5;y++)test.setBlock(12,y,z,Blocks.STONE);
        var truck=(VehicleEntity)BuiltInRegistries.ENTITY_TYPE.get(ResourceLocation.parse("superbwarfare:truck")).create(level);
        truck.moveTo(test.absoluteVec(new Vec3(6.5,2,10.5)),0,0);
        var goal=test.absoluteVec(new Vec3(21.5,2,10.5));
        test.assertFalse(BotDrive.clear(truck,-90,12),"wall blocks direct route");
        var route=VehicleRoute.find(truck,goal);
        test.assertTrue(!route.isEmpty() && route.getLast().subtract(goal).horizontalDistance()<4,"route reaches far side");
        test.assertTrue(route.stream().anyMatch(p -> p.z>test.absolutePos(new BlockPos(0,0,17)).getZ()
                || p.z<test.absolutePos(new BlockPos(0,0,1)).getZ()),"route goes around wall");
        test.succeed();
    }
    @GameTest(template = "range", batch = "helicopter_turn")
    public static void helicopterBrakesBeforeTurningAndAcceptsNewFlightOrder(GameTestHelper test) {
        var level=test.getLevel();
        var vehicle=(VehicleEntity)BuiltInRegistries.ENTITY_TYPE.get(ResourceLocation.parse("superbwarfare:ah_6")).create(level);
        var at=test.absoluteVec(new Vec3(4.5,30,4.5));
        vehicle.moveTo(at.x,at.y,at.z,0,0);
        vehicle.setDeltaMovement(0,0,.4);
        vehicle.setRoll(20);
        BotVehicle.flyHelicopter(vehicle,at.add(30,0,0),at.y);
        test.assertTrue(vehicle.getHoverMode(),"large turn uses stabilized hover");
        test.assertTrue(vehicle.getMouseMoveSpeedX()<0,"right-side point causes correct yaw correction");
        test.assertTrue(vehicle.leftInputDown(),"positive bank is countered");
        test.assertTrue(vehicle.getMouseMoveSpeedY()<0,"forward speed is braked during large turn");
        vehicle.setRoll(-20);
        BotVehicle.flyHelicopter(vehicle,at.add(-30,0,0),at.y);
        test.assertTrue(vehicle.getMouseMoveSpeedX()>0 && vehicle.rightInputDown(),"new point reverses turn and counters bank");
        vehicle.setRoll(0);
        vehicle.setDeltaMovement(0,0,0);
        BotVehicle.flyHelicopter(vehicle,at.add(0,0,30),at.y);
        test.assertTrue(!vehicle.getHoverMode() && vehicle.getMouseMoveSpeedY()>0,"aligned flight accelerates forward");
        BotVehicle.flyHelicopter(vehicle,at.add(0,0,2),at.y);
        test.assertTrue(vehicle.getHoverMode(),"arrival uses hover instead of circling");
        test.succeed();
    }
    @GameTest(template = "range", batch = "lav_movement", timeoutTicks = 180)
    public static void lav25MovesToOrderedPoint(GameTestHelper test) {
        var level=test.getLevel();
        for(int x=0;x<=18;x++)for(int z=0;z<=24;z++) {
            test.setBlock(x,1,z,Blocks.STONE);
            for(int y=2;y<=9;y++)test.setBlock(x,y,z,Blocks.AIR);
        }
        var vehicle=(VehicleEntity)BuiltInRegistries.ENTITY_TYPE.get(ResourceLocation.parse("superbwarfare:lav_25")).create(level);
        var at=test.absoluteVec(new Vec3(8.5,2.1,7.5));
        vehicle.moveTo(at.x,at.y,at.z,0,0);
        vehicle.setEnergy(vehicle.getMaxEnergy());
        level.addFreshEntity(vehicle);
        int half=(int)Math.ceil(vehicle.getBbWidth()*.5)+1;
        for(int z=2;z<=24;z++)for(int y=2;y<=6;y++) {test.setBlock(8-half,y,z,Blocks.STONE);test.setBlock(8+half,y,z,Blocks.STONE);}
        test.assertTrue(BotDrive.clear(vehicle,0,4),"LAV fits corridor without duplicate width margins");
        var bot=test.spawn(FieldRadio.BOT.get(),new BlockPos(8,2,7));
        bot.assign(level.getScoreboard().addPlayerTeam("lav_driver"));
        bot.startRiding(vehicle);
        bot.orders().apply(bot,BotOrders.Action.MOVE,test.absolutePos(new BlockPos(8,2,20)),false,null);
        test.succeedWhen(() -> test.assertTrue(vehicle.getZ()-at.z>3,"LAV drives toward destination"));
    }
    @GameTest(template = "range", batch = "lav_diagonal")
    public static void diagonalLavUsesOrientedHullForClearance(GameTestHelper test) {
        var level=test.getLevel();
        for(int x=0;x<=16;x++)for(int z=0;z<=16;z++) {
            test.setBlock(x,1,z,Blocks.STONE);
            for(int y=2;y<=7;y++)test.setBlock(x,y,z,Blocks.AIR);
        }
        var vehicle=(VehicleEntity)BuiltInRegistries.ENTITY_TYPE.get(ResourceLocation.parse("superbwarfare:lav_25")).create(level);
        var at=test.absoluteVec(new Vec3(8.5,2,8.5));
        vehicle.moveTo(at.x,at.y,at.z,45,0);
        vehicle.updateOBB();
        vehicle.refreshBoundingBoxFromOBBs();
        test.assertTrue(BotDrive.bodyClear(vehicle,at,45),"clear diagonal hull");
        var bounds=vehicle.getBoundingBox();
        boolean checked=false;
        for(var p:BlockPos.betweenClosed(BlockPos.containing(bounds.minX,at.y+2,bounds.minZ),
                BlockPos.containing(bounds.maxX,at.y+2,bounds.maxZ))) {
            var block=p.immutable();
            level.setBlockAndUpdate(block,Blocks.STONE.defaultBlockState());
            boolean oldBlocked=level.getBlockCollisions(vehicle,bounds.deflate(.05)).iterator().hasNext();
            boolean hullClear=BotDrive.bodyClear(vehicle,at,45);
            level.setBlockAndUpdate(block,Blocks.AIR.defaultBlockState());
            if(oldBlocked && hullClear) {checked=true;break;}
        }
        test.assertTrue(checked,"empty AABB corner no longer blocks diagonal LAV");
        var center=BlockPos.containing(at.add(0,2,0));
        level.setBlockAndUpdate(center,Blocks.STONE.defaultBlockState());
        test.assertTrue(BotDrive.bodyClear(vehicle,at,45),"single terrain column allows a movement attempt");
        for(int x=-4;x<=4;x++)for(int z=-4;z<=4;z++)level.setBlockAndUpdate(center.offset(x,0,z),Blocks.STONE.defaultBlockState());
        test.assertFalse(BotDrive.bodyClear(vehicle,at,45),"wide wall remains blocked");
        test.succeed();
    }
    @GameTest(template = "range", batch = "lav_step", timeoutTicks = 220)
    public static void lavApproachesAndClimbsOneBlockRise(GameTestHelper test) {
        var level=test.getLevel();
        for(int x=0;x<=18;x++)for(int z=0;z<=26;z++) {
            test.setBlock(x,1,z,Blocks.STONE);
            for(int y=2;y<=9;y++)test.setBlock(x,y,z,Blocks.AIR);
            if(z>=12)test.setBlock(x,2,z,Blocks.STONE);
        }
        var vehicle=(VehicleEntity)BuiltInRegistries.ENTITY_TYPE.get(ResourceLocation.parse("superbwarfare:lav_25")).create(level);
        var at=test.absoluteVec(new Vec3(8.5,2.1,7.5));
        vehicle.moveTo(at.x,at.y,at.z,0,0);
        vehicle.setEnergy(vehicle.getMaxEnergy());
        level.addFreshEntity(vehicle);
        var bot=test.spawn(FieldRadio.BOT.get(),new BlockPos(8,2,7));
        bot.assign(level.getScoreboard().addPlayerTeam("lav_step"));
        bot.startRiding(vehicle);
        bot.orders().apply(bot,BotOrders.Action.MOVE,test.absolutePos(new BlockPos(8,3,23)),false,null);
        test.succeedWhen(() -> test.assertTrue(vehicle.getZ()>test.absolutePos(new BlockPos(8,3,15)).getZ()
                && vehicle.getY()>at.y+.6,"LAV passes and climbs rise"));
    }
    @GameTest(template = "range", batch = "lav_rough_controls")
    public static void lavAttemptsDrivingOverSparseThreeBlockTerrain(GameTestHelper test) {
        var level=test.getLevel();
        for(int x=0;x<=18;x++)for(int z=0;z<=24;z++) {
            test.setBlock(x,1,z,Blocks.STONE);
            for(int y=2;y<=9;y++)test.setBlock(x,y,z,Blocks.AIR);
        }
        for(int y=2;y<=4;y++)test.setBlock(8,y,12,Blocks.DIRT);
        var vehicle=(VehicleEntity)BuiltInRegistries.ENTITY_TYPE.get(ResourceLocation.parse("superbwarfare:lav_25")).create(level);
        var at=test.absoluteVec(new Vec3(8.5,2.1,7.5));
        vehicle.moveTo(at.x,at.y,at.z,0,0);
        vehicle.setEnergy(vehicle.getMaxEnergy());
        var driving=new BotDrive();
        driving.step(vehicle,test.absoluteVec(new Vec3(8.5,2,22.5)));
        test.assertTrue(vehicle.forwardInputDown() || vehicle.backInputDown(),"isolated column does not cancel throttle");
        test.succeed();
    }
    @GameTest(template = "range", batch = "vehicle_corridor")
    public static void vehicleMayPassWaypointWithLateralOffset(GameTestHelper test) {
        var previous=new Vec3(0,0,0);
        var point=new Vec3(0,0,10);
        test.assertTrue(BotDrive.passedWaypoint(new Vec3(4,0,13),previous,point,5),
                "vehicle passed point with permitted lateral offset");
        test.assertFalse(BotDrive.passedWaypoint(new Vec3(9,0,13),previous,point,5),
                "large deviation remains outside corridor");
        test.assertFalse(BotDrive.passedWaypoint(new Vec3(0,7,10),previous,point,5),
                "different elevation is not arrival");
        test.succeed();
    }
    @GameTest(template = "range", batch = "lav_terraced_hill", timeoutTicks = 240)
    public static void lavAdvancesUpSuccessiveTerraces(GameTestHelper test) {
        var level=test.getLevel();
        for(int x=0;x<=18;x++)for(int z=0;z<=28;z++) {
            int top=1+Math.min(4,Math.max(0,(z-9)/2));
            for(int y=1;y<=12;y++)test.setBlock(x,y,z,y<=top?Blocks.STONE:Blocks.AIR);
        }
        var vehicle=(VehicleEntity)BuiltInRegistries.ENTITY_TYPE.get(ResourceLocation.parse("superbwarfare:lav_25")).create(level);
        var at=test.absoluteVec(new Vec3(8.5,2.1,8.5));
        vehicle.moveTo(at.x,at.y,at.z,0,0);
        vehicle.setEnergy(vehicle.getMaxEnergy());
        level.addFreshEntity(vehicle);
        test.assertTrue(BotDrive.forwardSlope(vehicle,0),"successive one block rises detected");
        var bot=test.spawn(FieldRadio.BOT.get(),new BlockPos(8,2,8));
        bot.assign(level.getScoreboard().addPlayerTeam("lav_terraced"));
        bot.startRiding(vehicle);
        bot.orders().apply(bot,BotOrders.Action.MOVE,test.absolutePos(new BlockPos(8,6,25)),false,null);
        test.runAfterDelay(3,() -> test.assertTrue(vehicle.forwardInputDown(),"driver attempts climb"));
        test.succeedWhen(() -> test.assertTrue(vehicle.getZ()>test.absolutePos(new BlockPos(8,6,19)).getZ()
                && vehicle.getY()>at.y+2,"LAV climbs terraced hill"));
    }
    @GameTest(template = "range", batch = "lav_water_escape", timeoutTicks = 300)
    public static void amphibiousLavSearchesForAndExitsWater(GameTestHelper test) {
        var level=test.getLevel();
        for(int x=0;x<=20;x++)for(int z=0;z<=24;z++) {
            test.setBlock(x,0,z,Blocks.STONE);
            for(int y=1;y<=10;y++)test.setBlock(x,y,z,y<=3?(z<12?Blocks.WATER:Blocks.STONE):Blocks.AIR);
        }
        var vehicle=(VehicleEntity)BuiltInRegistries.ENTITY_TYPE.get(ResourceLocation.parse("superbwarfare:lav_25")).create(level);
        var at=test.absoluteVec(new Vec3(10.5,2.4,6.5));
        vehicle.moveTo(at.x,at.y,at.z,0,0);
        vehicle.setEnergy(vehicle.getMaxEnergy());
        level.addFreshEntity(vehicle);
        var bot=test.spawn(FieldRadio.BOT.get(),new BlockPos(10,4,6));
        bot.setNoAi(true);bot.startRiding(vehicle);
        var shore=BotDrive.findShore(vehicle);
        test.assertTrue(shore!=null && shore.z>=test.absolutePos(new BlockPos(0,0,12)).getZ(),"dry shore selected");
        var driving=new BotDrive();
        test.onEachTick(() -> driving.step(vehicle,null));
        test.succeedWhen(() -> test.assertTrue(vehicle.getZ()>test.absolutePos(new BlockPos(0,0,13)).getZ()
                && !vehicle.isInWater(),"LAV drives out onto shore"));
    }
    @GameTest(template = "range", batch = "queued_move")
    public static void moveQueueAdvancesAndSurvivesReload(GameTestHelper test) {
        var bot=test.spawn(FieldRadio.BOT.get(),new BlockPos(4,2,4));
        var a=new BlockPos(2,2,2);var b=new BlockPos(6,2,2);var c=new BlockPos(6,2,6);
        bot.orders().apply(bot,BotOrders.Action.MOVE,a,false,null);
        bot.orders().apply(bot,BotOrders.Action.MOVE,b,true,null);
        bot.orders().apply(bot,BotOrders.Action.MOVE,c,true,null);
        test.assertTrue(bot.orders().destination().equals(a),"first point remains active");
        bot.orders().arrive();
        test.assertTrue(bot.orders().destination().equals(b) && bot.orders().route()==BotOrders.Route.MOVE,"advances to next");
        var restored=new BotOrders();
        restored.load(bot.orders().save());
        test.assertTrue(restored.destination().equals(b),"queue restored at active point");
        restored.arrive();
        test.assertTrue(restored.destination().equals(c),"third point preserved");
        restored.arrive();
        test.assertTrue(restored.route()==BotOrders.Route.HOLD,"stops after last point");
        bot.orders().arrive();bot.orders().arrive();
        bot.orders().apply(bot,BotOrders.Action.MOVE,a,true,null);
        test.assertTrue(bot.orders().destination().equals(a) && bot.orders().route()==BotOrders.Route.MOVE,"append after arrival starts next leg");
        bot.orders().apply(bot,BotOrders.Action.MOVE,b,false,null);
        test.assertTrue(bot.orders().destination().equals(b),"normal move replaces queue");
        test.succeed();
    }
    @GameTest(template = "range", batch = "remote_command", timeoutTicks = 120)
    public static void spectatorCommandsDistantBotAndBotChunksTick(GameTestHelper test) {
        var level=test.getLevel();
        var bot=test.spawn(FieldRadio.BOT.get(),new BlockPos(4,2,4));
        bot.setNoAi(true);
        var player=new net.minecraft.server.level.ServerPlayer(level.getServer(),level,
                new com.mojang.authlib.GameProfile(java.util.UUID.randomUUID(),"RemoteObserver"),
                net.minecraft.server.level.ClientInformation.createDefault()) {
            @Override public boolean isSpectator(){return true;}
            @Override public void displayClientMessage(net.minecraft.network.chat.Component message,boolean overlay){}
        };
        bot.setCommander(player.getUUID());
        bot.assign(level.getScoreboard().addPlayerTeam("remote_command"));
        player.setPos(bot.getX()+1000,bot.getY()+20,bot.getZ()+1000);
        var goal=bot.blockPosition().offset(600,0,0);
        BotOrders.issue(player,new FieldRadio.BotOrder(BotOrders.Action.MOVE.ordinal(),goal,false,
                java.util.List.of(bot.getUUID()),Formation.LINE.ordinal(),8));
        test.assertTrue(bot.orders().route()==BotOrders.Route.MOVE
                && bot.orders().destination().getX()==goal.getX(),"spectator gives remote order without range cap");
        test.succeedWhen(() -> test.assertTrue(level.getChunkSource().isPositionTicking(bot.chunkPosition().toLong()),
                "bot chunk continues ticking"));
    }
    @GameTest(template = "range", batch = "move_under_fire")
    public static void directMoveKeepsStandingUnderFire(GameTestHelper test) {
        var bot=test.spawn(FieldRadio.BOT.get(),new BlockPos(4,2,4));
        var target=test.spawnWithNoFreeWill(EntityType.ZOMBIE,new BlockPos(4,2,7));
        bot.setOnGround(true);
        bot.setLastHurtByMob(target);
        bot.orders().apply(bot,BotOrders.Action.MOVE,bot.blockPosition().offset(20,0,0),false,null);
        bot.updateCombatStance(target);
        test.assertTrue(!bot.isCrouching() && !bot.prone(),"point move ignores automatic danger crouch");
        bot.commandProne(true);
        bot.updateCombatStance(target);
        test.assertTrue(bot.prone(),"explicit prone order remains respected");
        test.succeed();
    }

    @GameTest(template="range",batch="engineering")
    public static void largeAreaAndInfiniteConstruction(GameTestHelper test) {
        var bot=test.spawn(FieldRadio.BOT.get(),new BlockPos(4,3,4));
        bot.setNoAi(true);bot.setOnGround(true);
        var p=bot.blockPosition();
        bot.orders().assign(BotOrders.Action.DEFEND,p,p,512);
        test.assertTrue(bot.orders().inside(p.offset(500,0,0)) && !bot.orders().inside(p.offset(513,0,0)),"large defense radius respected");
        var restored=new BotOrders();restored.load(bot.orders().save());
        test.assertTrue(restored.radius==512,"large radius survives save");
        var wall=new BlockPos(4,3,4).relative(bot.getDirection());
        test.setBlock(wall.below(),Blocks.STONE);
        boolean earth=RadioConfig.EARTHWORKS.get(),infinite=RadioConfig.INFINITE_BUILDING.get();
        try {
            RadioConfig.EARTHWORKS.set(true);RadioConfig.INFINITE_BUILDING.set(false);
            SquadAI.dig(bot,true);
            test.assertBlockPresent(Blocks.AIR,wall);
            RadioConfig.INFINITE_BUILDING.set(true);
            SquadAI.dig(bot,true);
            test.assertBlockPresent(Blocks.COBBLESTONE,wall);
            test.assertTrue(bot.pack.isEmpty(),"infinite building needs no inventory");
        } finally { RadioConfig.EARTHWORKS.set(earth);RadioConfig.INFINITE_BUILDING.set(infinite); }
        test.succeed();
    }
    @GameTest(template="range",batch="engineering")
    public static void engineeringTakesSuppliesWithoutLosingFood(GameTestHelper test) {
        var bot=test.spawn(FieldRadio.BOT.get(),new BlockPos(4,2,4));
        bot.setNoAi(true);bot.pack.setItem(0,new ItemStack(net.minecraft.world.item.Items.BREAD,3));
        test.setBlock(new BlockPos(6,2,4),Blocks.BARREL);
        var p=test.absolutePos(new BlockPos(6,2,4));bot.orders().supply=p;
        var barrel=(net.minecraft.world.level.block.entity.BarrelBlockEntity)test.getLevel().getBlockEntity(p);
        barrel.setItem(0,new ItemStack(Blocks.COBBLESTONE,20));
        boolean infinite=RadioConfig.INFINITE_BUILDING.get();
        try {
            RadioConfig.INFINITE_BUILDING.set(false);
            new BattleEngineering().supply(bot);
            test.assertTrue(bot.pack.countItem(Blocks.COBBLESTONE.asItem())==16 && barrel.getItem(0).getCount()==4,"materials transferred from bound barrel");
            test.assertTrue(bot.pack.countItem(net.minecraft.world.item.Items.BREAD)==3,"personal supplies retained");
        } finally {RadioConfig.INFINITE_BUILDING.set(infinite);}
        test.succeed();
    }

    @GameTest(template="range",batch="road_choice")
    public static void truckPrefersGravelAndStopsNearMapPoint(GameTestHelper test) {
        var level=test.getLevel();
        for(int x=0;x<=30;x++)for(int z=0;z<=25;z++) {
            test.setBlock(x,0,z,Blocks.STONE);
            test.setBlock(x,1,z,z>=13 && z<=19?Blocks.GRAVEL:Blocks.GRASS_BLOCK);
            for(int y=2;y<=7;y++)test.setBlock(x,y,z,Blocks.AIR);
        }
        var truck=(VehicleEntity)BuiltInRegistries.ENTITY_TYPE.get(ResourceLocation.parse("superbwarfare:truck")).create(level);
        var at=test.absoluteVec(new Vec3(4.5,2,9.5));
        truck.moveTo(at.x,at.y,at.z,-90,0);
        truck.setEnergy(truck.getMaxEnergy());level.addFreshEntity(truck);
        var route=VehicleRoute.find(truck,at.add(22,0,0));
        test.assertTrue(route.stream().filter(p -> p.z>=at.z+4).count()>=4,"route follows nearby gravel despite direct grass shortcut");
        var bot=test.spawn(FieldRadio.BOT.get(),new BlockPos(4,2,9));
        bot.startRiding(truck);
        bot.orders().apply(bot,BotOrders.Action.MOVE,truck.blockPosition().offset(5,6,0),false,null);
        BotVehicle.step(bot,truck,null);
        test.assertTrue(!truck.forwardInputDown() && bot.orders().route()==BotOrders.Route.HOLD,"map height does not cause circling at arrival");
        test.succeed();
    }

    private static void defenseHouse(GameTestHelper test) {
        DefenseSurvey.invalidate(test.getLevel());
        // Asphalt road next to a real two-storey shell, with an entrance and walkable stairs.
        for(int x=0;x<=28;x++)for(int z=0;z<=24;z++) {
            test.setBlock(x,1,z,Blocks.STONE);
            test.setBlock(x,2,z,x<8?Blocks.GRAVEL:Blocks.GRASS_BLOCK);
            for(int y=3;y<=15;y++)test.setBlock(x,y,z,Blocks.AIR);
        }
        for(int x=10;x<=22;x++)for(int z=4;z<=16;z++)for(int y=2;y<=12;y++) {
            if(y==2 || y==7 || y==12 || x==10 || x==22 || z==4 || z==16)test.setBlock(x,y,z,Blocks.BRICKS);
        }
        for(int x:new int[]{13,19})for(int y:new int[]{4,5,9,10})test.setBlock(x,y,4,Blocks.GLASS);
        test.setBlock(16,3,4,Blocks.AIR);test.setBlock(16,4,4,Blocks.AIR);
        for(int step=0;step<5;step++) {
            int z=7+step,y=3+step;
            test.setBlock(17,y,z,Blocks.STONE);
            test.setBlock(17,y+3,z,Blocks.AIR);test.setBlock(17,y+1,z,Blocks.AIR);test.setBlock(17,y+2,z,Blocks.AIR);
        }
    }
    @GameTest(template="range",batch="building_garrison",timeoutTicks=700)
    public static void defenderSurveysAndOccupiesHouseBeforeDeployingGun(GameTestHelper test) {
        defenseHouse(test);
        var level=test.getLevel();
        var team=level.getScoreboard().addPlayerTeam("survey_house");
        var bot=test.spawn(FieldRadio.BOT.get(),new BlockPos(4,3,5));
        bot.assign(team);
        var center=test.absolutePos(new BlockPos(15,3,10));
        bot.orders().assign(BotOrders.Action.DEFEND,center,bot.blockPosition(),14);
        bot.equip(BotCommands.gun(level,ResourceLocation.parse("superbwarfare:m_4")));
        var item=FieldRadio.POST_STYLES.getFirst().get();
        bot.pack.setItem(0,new ItemStack(item));
        for(int i=0;i<3;i++) {
            var peer=test.spawn(FieldRadio.BOT.get(),new BlockPos(3,3,12+i*3));
            peer.setNoAi(true);peer.assign(team);
            peer.orders().assign(BotOrders.Action.DEFEND,center,peer.blockPosition(),14);
        }
        boolean earth=RadioConfig.EARTHWORKS.get(),infinite=RadioConfig.INFINITE_BUILDING.get();
        RadioConfig.EARTHWORKS.set(true);RadioConfig.INFINITE_BUILDING.set(false);
        test.onEachTick(() -> {
            for(int x=0;x<8;x++)for(int z=0;z<=24;z++) {
                test.assertBlockPresent(Blocks.GRAVEL,new BlockPos(x,2,z));
                test.assertBlockPresent(Blocks.AIR,new BlockPos(x,3,z));
            }
            var posts=level.getEntitiesOfClass(PostEntity.class,new net.minecraft.world.phys.AABB(center).inflate(14));
            for(var post:posts) {
                var local=post.blockPosition().subtract(test.absolutePos(BlockPos.ZERO));
                test.assertTrue(local.getX()>10 && local.getX()<22 && local.getZ()>4 && local.getZ()<16,"guns stay inside the house, not on road");
            }
            if(bot.getVehicle() instanceof PostEntity post) {
                RadioConfig.EARTHWORKS.set(earth);RadioConfig.INFINITE_BUILDING.set(infinite);
                test.assertTrue(post.model()==item.getBlock() && bot.pack.countItem(item)==0,"selected gun deployed and consumed");
                test.assertBlockPresent(Blocks.BRICK_SLAB,post.blockPosition().subtract(test.absolutePos(BlockPos.ZERO)).north());
                test.assertTrue(posts.size()==1,"only one gun for four soldiers");
                test.succeed();
            }
        });
        test.runAfterDelay(650,() -> {
            RadioConfig.EARTHWORKS.set(earth);RadioConfig.INFINITE_BUILDING.set(infinite);
            test.assertTrue(false,"garrison failed: pos="+bot.blockPosition().subtract(test.absolutePos(BlockPos.ZERO))+" plan="+bot.defensePositions+" path="+(bot.getNavigation().getPath()==null?null:bot.getNavigation().getPath().getTarget())+" gunner="+BattleEngineering.gunner(bot)+" postItem="+bot.pack.countItem(item)+" riding="+bot.getVehicle());
        });
    }
    @GameTest(template="range",batch="building_sites",timeoutTicks=500)
    public static void surveyAllocatesSeparateWindowsAndUpperFloors(GameTestHelper test) {
        defenseHouse(test);
        var level=test.getLevel();
        var center=test.absolutePos(new BlockPos(15,3,10));
        var a=test.spawn(FieldRadio.BOT.get(),new BlockPos(4,3,6));
        var b=test.spawn(FieldRadio.BOT.get(),new BlockPos(5,3,6));
        a.setNoAi(true);b.setNoAi(true);a.setOnGround(true);b.setOnGround(true);
        a.orders().assign(BotOrders.Action.DEFEND,center,a.blockPosition(),14);
        b.orders().assign(BotOrders.Action.DEFEND,center,b.blockPosition(),14);
        test.onEachTick(() -> {a.setOnGround(true);b.setOnGround(true);a.defensePositions.tick(a);b.defensePositions.tick(b);});
        test.succeedWhen(() -> {
            var pa=a.getNavigation().getPath();var pb=b.getNavigation().getPath();
            test.assertTrue(pa!=null && pb!=null,"both soldiers assigned reachable windows: a="+a.defensePositions+" b="+b.defensePositions);
            var x=pa.getTarget();var y=pb.getTarget();
            test.assertTrue(x.getY()==test.absolutePos(new BlockPos(0,8,0)).getY(),"upper floor preferred and reachable through stairs");
            test.assertTrue(!x.equals(y),"two soldiers do not reserve same firing position");
            test.assertTrue(DefenseSurvey.roof(level,x) && DefenseSurvey.roof(level,y),"positions inside building");
        });
    }
    @GameTest(template="district",batch="building_sites_distribution",timeoutTicks=300)
    public static void defendersSpreadAcrossHouses(GameTestHelper test) {
        DefenseSurvey.invalidate(test.getLevel());
        for(int x=0;x<=31;x++)for(int z=0;z<=28;z++) {
            test.setBlock(x,1,z,Blocks.STONE);
            for(int y=2;y<=9;y++)test.setBlock(x,y,z,Blocks.AIR);
        }
        for(int base:new int[]{2,19}) {
            for(int x=base;x<=base+10;x++)for(int z=8;z<=17;z++)for(int y=2;y<=6;y++)
                if(x==base || x==base+10 || z==8 || z==17 || y==6)test.setBlock(x,y,z,Blocks.BRICKS);
            for(int x:new int[]{base+2,base+8})test.setBlock(x,3,8,Blocks.GLASS);
            for(int y=2;y<=3;y++)test.setBlock(base+5,y,8,Blocks.AIR);
        }
        var center=test.absolutePos(new BlockPos(15,2,12));
        var bots=new java.util.ArrayList<CombatBot>();
        for(int x:new int[]{5,6}) {
            var bot=test.spawn(FieldRadio.BOT.get(),new BlockPos(x,2,4));
            bot.setNoAi(true);bot.orders().assign(BotOrders.Action.DEFEND,center,bot.blockPosition(),24);
            bots.add(bot);
        }
        test.onEachTick(() -> {for(var bot:bots){bot.setOnGround(true);bot.defensePositions.tick(bot);}});
        test.succeedWhen(() -> {
            var a=bots.getFirst().getNavigation().getTargetPos();
            var b=bots.getLast().getNavigation().getTargetPos();
            test.assertTrue(a!=null && b!=null && (a.getX()<center.getX())!=(b.getX()<center.getX())
                    && DefenseSurvey.roof(test.getLevel(),a) && DefenseSurvey.roof(test.getLevel(),b),"both houses assigned despite closer empty window "+a+" "+b+" "+bots.getFirst().defensePositions+" "+bots.getLast().defensePositions);
        });
    }
    @GameTest(template="range",batch="building_sites_six",timeoutTicks=450)
    public static void sixDefendersUseSixDifferentHouses(GameTestHelper test) {
        DefenseSurvey.invalidate(test.getLevel());
        for(int x=0;x<32;x++)for(int z=0;z<32;z++) {
            test.setBlock(x,1,z,Blocks.STONE);
            for(int y=2;y<=7;y++)test.setBlock(x,y,z,Blocks.AIR);
        }
        // Neighbouring batches leave hostile entities in ticking chunks.
        for(int i=0;i<32;i++)for(int y=2;y<=13;y++) {
            test.setBlock(i,y,0,Blocks.STONE);test.setBlock(i,y,31,Blocks.STONE);
            test.setBlock(0,y,i,Blocks.STONE);test.setBlock(31,y,i,Blocks.STONE);
        }
        for(int x:new int[]{1,12,23})for(int z:new int[]{2,21}) {
            int front=z==2?z+7:z;
            for(int i=0;i<8;i++)for(int j=0;j<8;j++)for(int y=2;y<=6;y++)
                if(i==0 || i==7 || j==0 || j==7 || y==6)test.setBlock(x+i,y,z+j,Blocks.BRICKS);
            for(int i:new int[]{1,6})test.setBlock(x+i,3,front,Blocks.GLASS);
            for(int y=2;y<=3;y++)test.setBlock(x+3,y,front,Blocks.AIR);
        }
        var center=test.absolutePos(new BlockPos(15,2,15));
        var bots=new java.util.ArrayList<CombatBot>();
        var team=test.getLevel().getScoreboard().addPlayerTeam("six_houses");
        for(int i=0;i<6;i++) {
            var bot=test.spawn(FieldRadio.BOT.get(),new BlockPos(3+i,2,14));
            bot.assign(team);
            bot.orders().assign(BotOrders.Action.DEFEND,center,bot.blockPosition(),26);
            bots.add(bot);
        }
        test.succeedWhen(() -> {
            var buildings=new java.util.HashSet<Integer>();
            for(var bot:bots) {
                var site=bot.defensePositions.settled(bot);
                test.assertTrue(site!=null && site.indoor(),"soldier reaches window "+bot.defensePositions+" position="+bot.position()+" nav="+bot.getNavigation().getTargetPos()+" activity="+bot.activity()+" target="+bot.getTarget());
                var p=site.feet().subtract(test.absolutePos(BlockPos.ZERO));
                buildings.add(p.getX()/11+(p.getZ()>15?3:0));
            }
            test.assertTrue(buildings.size()==6,"six separate houses occupied, got "+buildings);
        });
    }

    @GameTest(template="range",batch="tactical_orders")
    public static void plansPreserveRolesAndRoutes(GameTestHelper test) {
        var center=new BlockPos(0,65,20);
        var bearing=new Vec3(0,0,1);
        var path=java.util.List.of(new BlockPos(-5,65,4),new BlockPos(-10,65,17));
        test.assertTrue(BotOrders.approach(5,0,center,bearing,20,path).equals(path),"drawn route preserved");
        test.assertTrue(BotOrders.approach(1,0,center,bearing,20,path).getFirst().getX()>0
                && BotOrders.approach(2,0,center,bearing,20,path).getFirst().getX()<0,"southbound left is east, right is west");
        var left=BotOrders.approach(3,0,center,bearing,20,path).getFirst();
        var right=BotOrders.approach(3,1,center,bearing,20,path).getFirst();
        test.assertTrue(left.getX()*right.getX()<0,"two groups receive opposite map offsets");
        var roles=new java.util.HashSet<BotOrders.Duty>();
        for(int i=0;i<8;i++) {
            var o=new BotOrders();o.assign(BotOrders.Action.DEFEND,center,center,40);
            o.duty=BotOrders.duty(0,i,8);
            var copy=new BotOrders();copy.load(o.save());roles.add(copy.duty);
        }
        test.assertTrue(roles.size()==3,"mixed defense saves all three roles");
        var level=test.getLevel();
        var player=new net.minecraft.server.level.ServerPlayer(level.getServer(),level,
                new com.mojang.authlib.GameProfile(java.util.UUID.randomUUID(),"PlanObserver"),
                net.minecraft.server.level.ClientInformation.createDefault()) {
            @Override public void displayClientMessage(net.minecraft.network.chat.Component message,boolean overlay){}
        };
        var bot=test.spawn(FieldRadio.BOT.get(),new BlockPos(2,2,2));
        bot.setCommander(player.getUUID());bot.setNoAi(true);
        var end=test.absolutePos(new BlockPos(12,2,15));
        var drawn=java.util.List.of(test.absolutePos(new BlockPos(4,2,5)),test.absolutePos(new BlockPos(9,2,9)));
        for(var pos:java.util.List.of(end,drawn.getFirst(),drawn.getLast()))level.setBlockAndUpdate(pos.below(),Blocks.STONE.defaultBlockState());
        var packet=new FieldRadio.AreaPlan(new FieldRadio.BotOrder(BotOrders.Action.ASSAULT.ordinal(),end,false,
                java.util.List.of(bot.getUUID()),Formation.LINE.ordinal(),12),5,drawn);
        var buf=io.netty.buffer.Unpooled.buffer();
        FieldRadio.AreaPlan.CODEC.encode(buf,packet);
        var decoded=FieldRadio.AreaPlan.CODEC.decode(buf);buf.release();
        BotOrders.issue(player,decoded.order(),decoded.tactic(),decoded.path());
        var restored=new BotOrders();restored.load(bot.orders().save());
        for(var point:drawn) {
            test.assertTrue(restored.destination()!=null && restored.destination().getX()==point.getX()
                    && restored.destination().getZ()==point.getZ(),"drawn route follows packet order");
            restored.arrive();
        }
        test.assertTrue(restored.mission==BotOrders.Action.ASSAULT && restored.destination().getX()==end.getX(),"final point retains assault mission");
        test.succeed();
    }
    @GameTest(template="range",batch="defense_specialists")
    public static void specialistsGetHomesBeforeRegularInfantry(GameTestHelper test) {
        var level=test.getLevel();
        var player=new net.minecraft.server.level.ServerPlayer(level.getServer(),level,
                new com.mojang.authlib.GameProfile(java.util.UUID.randomUUID(),"DefenseRoster"),
                net.minecraft.server.level.ClientInformation.createDefault()) {
            @Override public void displayClientMessage(net.minecraft.network.chat.Component m,boolean o){}
        };
        var bots=new java.util.ArrayList<CombatBot>();
        for(int i=0;i<8;i++) {
            var bot=test.spawn(FieldRadio.BOT.get(),new BlockPos(4+i,2,4));
            bot.setNoAi(true);bot.setCommander(player.getUUID());
            if(i>=6)bot.equip(BotCommands.gun(level,ResourceLocation.parse(i==6?"superbwarfare:javelin":"superbwarfare:igla_9k38")));
            bots.add(bot);
        }
        for(int x=0;x<24;x++)for(int z=0;z<24;z++)test.setBlock(x,1,z,Blocks.STONE);
        var order=new FieldRadio.BotOrder(BotOrders.Action.DEFEND.ordinal(),test.absolutePos(new BlockPos(12,2,12)),
                false,bots.stream().map(CombatBot::getUUID).toList(),0,8);
        BotOrders.issue(player,order);
        test.assertTrue(bots.stream().allMatch(b->b.orders().mission==BotOrders.Action.DEFEND),"all orders accepted");
        test.assertTrue(bots.get(6).orders().duty==BotOrders.Duty.HOUSE && bots.get(7).orders().duty==BotOrders.Duty.HOUSE,
                "specialists selected last get priority");
        test.assertTrue(bots.subList(0,6).stream().filter(b->b.orders().duty==BotOrders.Duty.HOUSE).count()==2,
                "infantry fills remaining slots");
        test.succeed();
    }
    @GameTest(template="range",batch="heavy_reload",timeoutTicks=200)
    public static void heavyReloadIsSharedAcrossCrewButNotWeapons(GameTestHelper test) {
        var level=test.getLevel();
        var vehicles=new java.util.ArrayList<VehicleEntity>();
        for(String id:java.util.List.of("fh_77bw","t_90a","plz_05","m_1a_2","ztz_99a","yx_100","mk_42")) {
            var v=(VehicleEntity)BuiltInRegistries.ENTITY_TYPE.get(ResourceLocation.parse("superbwarfare:"+id)).create(level);
            var station=id.equals("fh_77bw") || id.equals("plz_05") || id.equals("mk_42")?"Main":"Cannon";
            var gun=v.getGunData(station);
            test.assertTrue(BotVehicle.heavy(v,station,gun),"heavy station "+id);
            BotVehicle.recordShot(v,station,gun,0);
            test.assertTrue(!BotVehicle.ready(v,station),"second shot blocked "+id);
            if(id.equals("fh_77bw"))test.assertTrue(BotVehicle.ready(v,"MachineGun"),"separate weapon unaffected");
            vehicles.add(v);
        }
        var lav=(VehicleEntity)BuiltInRegistries.ENTITY_TYPE.get(ResourceLocation.parse("superbwarfare:lav_25")).create(level);
        test.assertTrue(!BotVehicle.heavy(lav,"Cannon",lav.getGunData("Cannon")),"light autocannon unaffected");
        var archer=vehicles.getFirst();
        test.runAfterDelay(159,() -> test.assertTrue(!BotVehicle.ready(archer,"Main"),"Archer still reloading before eight seconds"));
        test.runAfterDelay(160,() -> {
            test.assertTrue(BotVehicle.ready(archer,"Main"),"Archer ready at eight seconds");
            test.succeed();
        });
    }

    @GameTest(template="range",batch="turret_speed")
    public static void turretTurnsAcrossYawBoundary(GameTestHelper test) {
        var current=Vec3.directionFromRotation(0,179);
        var goal=Vec3.directionFromRotation(0,-176);
        var next=BotVehicle.slew(current,goal,1.5f);
        test.assertTrue(next.dot(current)>Math.cos(Math.toRadians(1.51)) && next.dot(goal)>current.dot(goal),"short turn across yaw wrap");
        for(int i=0;i<5;i++)next=BotVehicle.slew(next,goal,1.5f);
        test.assertTrue(next.distanceTo(goal)<.001,"settles without overshoot");
        test.succeed();
    }
    @GameTest(template="range",batch="heavy_station")
    public static void heavyStationDamagesVehicleAndSurvivesFirstHit(GameTestHelper test) {
        var level=test.getLevel();
        var post=FieldRadio.MOUNT.get().create(level);
        post.style(FieldRadio.POST_STYLES.getLast().get().getBlock());
        var at=test.absoluteVec(new Vec3(4.5,2,4.5));
        post.moveTo(at,0,0);level.addFreshEntity(post);
        var bot=test.spawn(FieldRadio.BOT.get(),new BlockPos(4,2,3));
        bot.setNoAi(true);bot.startRiding(post);
        GuardPost.fire(post,bot,new Vec3(0,0,1));
        var shot=level.getEntitiesOfClass(com.atsuishio.superbwarfare.entity.projectile.ProjectileEntity.class,
                post.getBoundingBox().inflate(2),s -> s.getOwner()==bot).getFirst();
        var vehicle=(VehicleEntity)BuiltInRegistries.ENTITY_TYPE.get(ResourceLocation.parse("superbwarfare:lav_25")).create(level);
        vehicle.moveTo(at.add(0,0,10),0,0);level.addFreshEntity(vehicle);
        vehicle.setHealth(vehicle.getMaxHealth());
        float before=vehicle.getHealth();
        shot.performDamage(vehicle,shot.getDamage(),false);
        test.assertTrue(vehicle.getHealth()<before,"heavy SBW hit reduces vehicle health "+before+" -> "+vehicle.getHealth()+" source="+vehicle.getLastDamageSource());
        var attacker=test.spawn(FieldRadio.BOT.get(),new BlockPos(7,2,3));
        attacker.setNoAi(true);
        for(int i=0;i<4;i++) {
            var hit=new com.atsuishio.superbwarfare.entity.projectile.ProjectileEntity(level);
            hit.setOwner(attacker);hit.setDamage(80);hit.setBypassArmorRate(.5f);
            hit.performDamage(post,80,false);
            if(i<3)test.assertTrue(post.isAlive(),"one projectile counted only once");
        }
        test.assertTrue(!post.isAlive() && !bot.isPassenger(),"repeated SBW hits destroy post and release rider");
        test.succeed();
    }
    @GameTest(template="range",batch="assault_transport")
    public static void assaultDeliveryAndMultipleRoutes(GameTestHelper test) {
        var level=test.getLevel();
        var truck=(VehicleEntity)BuiltInRegistries.ENTITY_TYPE.get(ResourceLocation.parse("superbwarfare:truck")).create(level);
        var at=test.absoluteVec(new Vec3(8.5,2,8.5));
        truck.moveTo(at,0,0);level.addFreshEntity(truck);truck.setOnGround(true);
        var driver=test.spawn(FieldRadio.BOT.get(),new BlockPos(7,2,8));
        var rider=test.spawn(FieldRadio.BOT.get(),new BlockPos(9,2,8));
        var player=new net.minecraft.server.level.ServerPlayer(level.getServer(),level,
                new com.mojang.authlib.GameProfile(java.util.UUID.randomUUID(),"PlanTransport"),
                net.minecraft.server.level.ClientInformation.createDefault()) {
            @Override public void displayClientMessage(net.minecraft.network.chat.Component m,boolean o){}
        };
        for(var bot:java.util.List.of(driver,rider)) {
            bot.setNoAi(true);bot.setCommander(player.getUUID());test.assertTrue(bot.startRiding(truck),"truck seats occupied");
        }
        var goal=truck.blockPosition().south(12);
        level.setBlockAndUpdate(goal.below(),Blocks.STONE.defaultBlockState());
        BotOrders.issue(player,new FieldRadio.BotOrder(BotOrders.Action.ASSAULT.ordinal(),goal,false,
                java.util.List.of(driver.getUUID()),0,10),64|6,java.util.List.of());
        test.assertTrue(driver.orders().mission==BotOrders.Action.ASSAULT && driver.orders().destination().equals(rider.orders().destination()),"crew shares assault route");
        test.assertTrue(BotOrders.groupPlan(6,0)==1 && BotOrders.groupPlan(6,1)==2 && BotOrders.groupPlan(6,2)==1,"alternate selected groups");
        driver.orders().arrive();
        truck.moveTo(Vec3.atBottomCenterOf(driver.orders().destination()),0,0);truck.setOnGround(true);
        BotVehicle.step(driver,truck,null);
        test.assertTrue(!rider.isPassenger() && rider.orders().mission==BotOrders.Action.ASSAULT,"passenger continues on foot");
        test.succeed();
    }
    @GameTest(template="range",batch="gunner_quota")
    public static void onlyPartOfSquadBecomesGunners(GameTestHelper test) {
        var team=test.getLevel().getScoreboard().addPlayerTeam("limited_gunners");
        var center=test.absolutePos(new BlockPos(4,2,4));
        var bots=new java.util.ArrayList<CombatBot>();
        for(int i=0;i<8;i++) {
            var bot=test.spawn(FieldRadio.BOT.get(),new BlockPos(2+i,2,4));
            bot.setNoAi(true);bot.assign(team);
            bot.orders().assign(BotOrders.Action.DEFEND,center,bot.blockPosition(),32);bots.add(bot);
        }
        test.assertTrue(bots.stream().filter(BattleEngineering::gunner).count()==2,"two gunners, six mobile soldiers");
        test.succeed();
    }
}
