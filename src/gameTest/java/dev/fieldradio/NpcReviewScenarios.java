package dev.fieldradio;

import java.util.ArrayList;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.neoforge.event.entity.EntityJoinLevelEvent;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(FieldRadio.ID)
@PrefixGameTestTemplate(false)
public final class NpcReviewScenarios {
    private static CombatBot assaultRifle(GameTestHelper test, String teamName) {
        for (int x = 0; x <= 34; x++) for (int z = 0; z <= 34; z++) {
            test.setBlock(x, 0, z, Blocks.DIRT);
            test.setBlock(x, 1, z, Blocks.GRASS_BLOCK);
            for (int y = 2; y <= 7; y++) test.setBlock(x, y, z, Blocks.AIR);
        }
        var bot = test.spawn(FieldRadio.BOT.get(), new BlockPos(16, 2, 4));
        bot.assign(test.getLevel().getScoreboard().addPlayerTeam(teamName));
        bot.equip(BotCommands.gun(test.getLevel(), ResourceLocation.parse("superbwarfare:m_4")));
        bot.setOnGround(true);
        var end = test.absolutePos(new BlockPos(16, 2, 30));
        bot.orders().assign(BotOrders.Action.ASSAULT, end, end, 6);
        return bot;
    }

    @GameTest(template = "range", batch = "official_skin")
    public static void officialProfilePreservesModel(GameTestHelper test) {
        String hash = "292009a4925b58f02c77dadc3ecef07ea4c7472f64e0fdc32ce5522489362680";
        for (String model : new String[]{"slim", "classic"}) {
            var profile = new com.google.gson.JsonObject();
            var property = new com.google.gson.JsonObject();
            var properties = new com.google.gson.JsonArray();
            String texture = """
                    {"textures":{"SKIN":{"url":"http://textures.minecraft.net/texture/%s","metadata":{"model":"%s"}}}}
                    """.formatted(hash, model);
            property.addProperty("name", "textures");
            property.addProperty("value", java.util.Base64.getEncoder().encodeToString(texture.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
            properties.add(property);
            profile.add("properties", properties);
            var skin = SkinLookup.decodeProfile(profile).orElseThrow();
            test.assertTrue(skin.url().equals("https://textures.minecraft.net/texture/" + hash)
                    && skin.slim() == model.equals("slim"), "official texture and arm width");
        }
        test.succeed();
    }

    @GameTest(template = "range", batch = "tacz_handling")
    public static void rifleHandlingUsesPackStats(GameTestHelper test) {
        if (net.neoforged.fml.ModList.get().isLoaded("tacz")) {
            var m4 = TaczSupport.handling(BotCommands.gun(test.getLevel(), ResourceLocation.parse("tacz:m4a1")));
            var ak = TaczSupport.handling(BotCommands.gun(test.getLevel(), ResourceLocation.parse("tacz:ak47")));
            test.assertTrue(m4 != null && ak != null && m4.optimal() == 25 && ak.optimal() == 30
                    && m4.interval() < ak.interval() && m4.vertical() < ak.vertical()
                    && m4.horizontal() > ak.horizontal() && m4.aimTicks() < ak.aimTicks(),
                    "native M4 and AK handling: " + m4 + " / " + ak);
        }
        test.succeed();
    }

    @GameTest(template = "district", batch = "assault_window")
    public static void assaultUsesNeighbouringHouse(GameTestHelper test) {
        var bot = assaultRifle(test, "assault_window");
        for (int x = 20; x <= 24; x++) for (int z = 8; z <= 12; z++) {
            test.setBlock(x, 5, z, Blocks.STONE);
            if (z == 12) test.setBlock(x, 2, z, Blocks.STONE);
        }
        var contact = net.minecraft.world.phys.Vec3.atBottomCenterOf(bot.orders().center).add(0, 1.5, 0);
        test.assertTrue(bot.assault.advance(bot, contact), "select protected approach");
        var path = bot.getNavigation().getPath();
        test.assertTrue(path != null && path.canReach(), "house must be reachable");
        test.assertFalse(bot.orders().inside(path.getTarget()), "use a house outside the defended area");
        test.assertTrue(bot.level().getBlockState(path.getTarget().above(3)).is(Blocks.STONE),
                "chosen position must be directly under the house roof");
        test.assertTrue(SquadAI.firingSpot(bot, path.getTarget(), contact), "clear firing line from house");
        test.succeed();
    }

    @GameTest(template = "district", batch = "assault_conceal")
    public static void assaultApproachesBehindWall(GameTestHelper test) {
        var bot = assaultRifle(test, "assault_conceal");
        for (int x = 19; x <= 25; x++) for (int y = 2; y <= 5; y++) test.setBlock(x, y, 15, Blocks.STONE);
        test.assertTrue(bot.assault.advance(bot, null) && bot.assault.quiet(bot), "quiet approach before contact");
        var path = bot.getNavigation().getPath();
        test.assertTrue(path != null && path.canReach() && !BotVehicle.visible(bot,
                net.minecraft.world.phys.Vec3.atBottomCenterOf(path.getTarget()).add(0, 1.55, 0),
                net.minecraft.world.phys.Vec3.atBottomCenterOf(bot.orders().center).add(0, 1.5, 0)),
                "wall shields approach from objective");
        test.succeed();
    }

    @GameTest(template = "district", batch = "assault_trench")
    public static void assaultDigsOutsideObjective(GameTestHelper test) {
        var bot = assaultRifle(test, "assault_trench");
        bot.pack.setItem(0, new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.IRON_SHOVEL));
        var contact = net.minecraft.world.phys.Vec3.atBottomCenterOf(bot.orders().center).add(0, 1.5, 0);
        var floor = bot.blockPosition().below();
        boolean old = RadioConfig.EARTHWORKS.get();
        try {
            RadioConfig.EARTHWORKS.set(false);
            SquadAI.assaultTrench(bot, contact);
            test.assertTrue(bot.level().getBlockState(floor).is(Blocks.GRASS_BLOCK), "respect disabled earthworks");
            RadioConfig.EARTHWORKS.set(true);
            SquadAI.assaultTrench(bot, contact);
            test.assertTrue(bot.level().getBlockState(floor).isAir() && !bot.orders().inside(floor)
                    && SquadAI.firingSpot(bot, floor, contact), "rear trench retains firing slit");
            test.assertTrue(bot.orders().mission == BotOrders.Action.ASSAULT, "retain objective");
        } finally {
            RadioConfig.EARTHWORKS.set(old);
        }
        test.succeed();
    }

    @GameTest(template = "range", batch = "awareness")
    public static void wallKeepsLastSightingFixed(GameTestHelper test) {
        var observer = test.spawn(FieldRadio.BOT.get(), new BlockPos(2, 2, 2));
        var target = test.spawn(FieldRadio.BOT.get(), new BlockPos(6, 2, 2));
        observer.assign(test.getLevel().getScoreboard().addPlayerTeam("hidden_observer"));
        target.assign(test.getLevel().getScoreboard().addPlayerTeam("hidden_target"));
        test.assertTrue(observer.knownPosition(target) != null, "direct sight");
        observer.squad.observe(observer, target);
        var last = observer.squad.point(target);
        for (int z = 0; z < 7; z++)
            for (int y = 1; y <= 5; y++) test.setBlock(4, y, z, Blocks.STONE);
        target.setPos(target.getX(), target.getY(), target.getZ() + 2);
        observer.setTarget(target);
        test.assertTrue(last.equals(observer.knownPosition(target)), "wall prevents live coordinates");
        observer.tickCount += RadioConfig.MEMORY.get() * 20 + 1;
        test.assertTrue(observer.knownPosition(target) == null, "expired position cannot guide movement");
        test.succeed();
    }

    @GameTest(template = "range", batch = "awareness")
    public static void coverQueueCompletesTwoHundredRequests(GameTestHelper test) {
        var queue = new SquadAI.SearchBudget();
        var pending = new ArrayList<UUID>();
        for (int i = 0; i < 200; i++) pending.add(new UUID(0, i));
        int ticks = 0;
        while (!pending.isEmpty() && ticks < 40) {
            int before = pending.size();
            int tick = ++ticks;
            pending.removeIf(id -> queue.acquire(tick, false, id));
            test.assertTrue(before - pending.size() <= 6, "world search cap");
        }
        test.assertTrue(pending.isEmpty() && ticks == 34, "all requests served within 34 ticks");
        test.succeed();
    }

    @GameTest(template = "range", batch = "quiet_patrol", timeoutTicks = 160)
    public static void quietPatrolSheltersRifleAndDrawsWhenThreatened(GameTestHelper test) {
        var level = test.getLevel();
        var bot = test.spawn(FieldRadio.BOT.get(), new BlockPos(2, 2, 2));
        bot.assign(level.getScoreboard().addPlayerTeam("quiet_patrol"));
        bot.equip(BotCommands.gun(level, ResourceLocation.parse("superbwarfare:m_4")));
        bot.orders().apply(bot, BotOrders.Action.PATROL, test.absolutePos(new BlockPos(5, 2, 2)), false, null);
        bot.orders().apply(bot, BotOrders.Action.PATROL, test.absolutePos(new BlockPos(2, 2, 2)), true, null);
        test.runAfterDelay(85, () -> {
            test.assertTrue(bot.resting(), "quiet patrol holsters weapon " + BotService.describe(bot) + " enemy=" + bot.getTarget() + " hurt=" + bot.getLastHurtByMob() + " onGround=" + bot.onGround() + " passenger=" + bot.isPassenger());
            var hostile = test.spawn(FieldRadio.BOT.get(), new BlockPos(6, 2, 2));
            hostile.assign(level.getScoreboard().addPlayerTeam("quiet_patrol_enemy"));
            test.succeedWhen(() -> test.assertTrue(!bot.resting() && bot.getTarget() == hostile,
                    "visible enemy makes the patrolling bot draw its rifle"));
        });
    }

    @GameTest(template = "range", batch = "awareness")
    public static void passingHostileBulletSuppressesWithoutTargetLock(GameTestHelper test) {
        var level = test.getLevel();
        var bot = test.spawn(FieldRadio.BOT.get(), new BlockPos(4, 2, 4));
        var shooter = test.spawn(FieldRadio.BOT.get(), new BlockPos(2, 2, 4));
        bot.assign(level.getScoreboard().addPlayerTeam("suppressed_test"));
        shooter.assign(level.getScoreboard().addPlayerTeam("suppressing_test"));
        var bullet = (net.minecraft.world.entity.projectile.Projectile)
                net.minecraft.core.registries.BuiltInRegistries.ENTITY_TYPE
                        .get(ResourceLocation.parse("superbwarfare:projectile")).create(level);
        var eye = bot.getEyePosition();
        bullet.setOwner(shooter);
        bullet.xo = eye.x - 3;
        bullet.yo = eye.y;
        bullet.zo = eye.z + 1;
        bullet.setPos(eye.x + 3, eye.y, eye.z + 1);
        BotPerception.projectileTick(new net.neoforged.neoforge.event.tick.EntityTickEvent.Post(bullet));
        test.assertTrue(bot.perception.isSuppressed(bot) && bot.getTarget() == null,
                "near miss suppresses without creating visual contact");
        test.succeed();
    }

    @GameTest(template = "range", batch = "tacz_muzzle")
    public static void taczNpcUsesNativeTracer(GameTestHelper test) {
        if (net.neoforged.fml.ModList.get().isLoaded("tacz")) {
            TaczTestSupport.nativeTracer(test);
        }
        test.succeed();
    }

    @GameTest(template = "range", batch = "awareness")
    public static void spawnerOpenDataIncludesTeamsAndGuns(GameTestHelper test) {
        var level = test.getLevel();
        var team = level.getScoreboard().addPlayerTeam("spawner_ui_team");
        var pos = new BlockPos(2, 2, 2);
        test.setBlock(pos, FieldRadio.AUTO_SPAWNER.get());
        var entity = (AutoSpawnerEntity) level.getBlockEntity(test.absolutePos(pos));
        var buffer = new net.minecraft.network.RegistryFriendlyByteBuf(
                io.netty.buffer.Unpooled.buffer(), level.registryAccess(),
                net.neoforged.neoforge.network.connection.ConnectionType.NEOFORGE);
        buffer.writeBlockPos(entity.getBlockPos());
        buffer.writeNbt(SpawnerMenu.openData(entity, level));
        var clientMenu = new SpawnerMenu(0,
                test.makeMockPlayer(net.minecraft.world.level.GameType.CREATIVE).getInventory(), buffer);
        test.assertTrue(clientMenu.data.getList("teams", 8).stream()
                .anyMatch(t -> t.getAsString().equals(team.getName())), "client SpawnerMenu buffer contains teams");
        test.assertTrue(clientMenu.data.getList("guns", 8).stream()
                .anyMatch(g -> g.getAsString().equals("superbwarfare:m_4")), "client SpawnerMenu buffer contains guns");
        test.succeed();
    }

    @GameTest(template = "range", batch = "awareness")
    public static void botOrderSubcommandsParseDirectlyUnderOrders(GameTestHelper test) {
        var level = test.getLevel();
        var bot = test.spawn(FieldRadio.BOT.get(), new BlockPos(2, 2, 2));
        bot.assign(level.getScoreboard().addPlayerTeam("cmd_stealth"));
        try {
            level.getServer().getCommands().getDispatcher().execute(
                    "fieldradio bot orders " + bot.getStringUUID() + " stealth true",
                    level.getServer().createCommandSourceStack());
        } catch (com.mojang.brigadier.exceptions.CommandSyntaxException ex) {
            throw new AssertionError("stealth subcommand should parse directly under orders <bot>", ex);
        }
        test.assertTrue(bot.orders().stealth, "stealth order applied");
        test.succeed();
    }

    @GameTest(template = "range", batch = "awareness")
    public static void mountedGuardPostDoesNotHalveProjectileDamage(GameTestHelper test) {
        var level = test.getLevel();
        var bot = test.spawn(FieldRadio.BOT.get(), new BlockPos(2, 2, 2));
        bot.equip(BotCommands.gun(level, ResourceLocation.parse("superbwarfare:m_4")));
        var post = FieldRadio.MOUNT.get().create(level);
        post.moveTo(bot.getX(), bot.getY(), bot.getZ(), 0, 0);
        level.addFreshEntity(post);
        test.assertTrue(bot.startRiding(post), "bot mounts guard post");
        var bullet = (net.minecraft.world.entity.projectile.Projectile)
                net.minecraft.core.registries.BuiltInRegistries.ENTITY_TYPE
                        .get(ResourceLocation.parse("superbwarfare:projectile")).create(level);
        bullet.setOwner(bot);
        CombatBot.markGunProjectile(new EntityJoinLevelEvent(bullet, level));
        test.assertFalse(bullet.getPersistentData().contains("fieldradio_gun_damage"),
                "guard post fire must not receive infantry 0.5x damage tag");
        bot.stopRiding();
        post.discard();
        test.succeed();
    }

    @GameTest(template = "district", batch = "retreat_recovery", timeoutTicks = 600)
    public static void defenseRetreatRecoversWhenThreatsClear(GameTestHelper test) {
        var level = test.getLevel();
        for (int x = 0; x <= 34; x++) for (int z = 0; z <= 34; z++) {
            test.setBlock(x, 1, z, Blocks.STONE);
            for (int y = 2; y <= 6; y++) test.setBlock(x, y, z, Blocks.AIR);
        }
        // Cover wall behind the defense zone so retreating bots find a shielded fallback position while still able to walk around it.
        for (int x = 8; x <= 26; x++) for (int y = 2; y <= 5; y++) test.setBlock(x, y, 20, Blocks.STONE);
        var team = level.getScoreboard().addPlayerTeam("retreat_team");
        var enemyTeam = level.getScoreboard().addPlayerTeam("retreat_enemies");
        var center = test.absolutePos(new BlockPos(17, 2, 28));
        var defender = test.spawn(FieldRadio.BOT.get(), new BlockPos(17, 2, 28));
        defender.assign(team);
        defender.equip(BotCommands.gun(level, ResourceLocation.parse("superbwarfare:m_4")));
        defender.orders().assign(BotOrders.Action.DEFEND, center, center, 4);
        defender.setOnGround(true);
        var enemies = new ArrayList<CombatBot>();
        for (int i = 0; i < 4; i++) {
            var enemy = test.spawn(FieldRadio.BOT.get(), new BlockPos(15 + i, 2, 31));
            enemy.assign(enemyTeam);
            enemy.equip(BotCommands.gun(level, ResourceLocation.parse("superbwarfare:m_4")));
            enemy.setNoAi(true);
            enemies.add(enemy);
        }
        DefenseAI.plan(defender);
        test.assertTrue(defender.defense.tick(defender), "defender enters retreat when outnumbered");
        // The attackers remain nearby but disappear behind a solid wall.
        for (int x = 0; x <= 34; x++) for (int y = 2; y <= 5; y++) test.setBlock(x, y, 30, Blocks.STONE);
        for (var enemy : enemies) test.assertFalse(defender.hasLineOfSight(enemy), "wall hides attackers");
        boolean[] regrouped = {false};
        test.succeedWhen(() -> {
            if (defender.activity().equals("regrouping")) regrouped[0] = true;
            test.assertTrue(regrouped[0] && defender.activity().equals("counterattack"),
                    "defender reaches cover and returns after losing sight of the attackers");
        });
    }

    @GameTest(template = "range", batch = "awareness")
    public static void searchBudgetDoesNotLivelockEightTickCallers(GameTestHelper test) {
        var queue = new SquadAI.SearchBudget();
        var ids = new ArrayList<UUID>();
        for (int i = 0; i < 12; i++) ids.add(new UUID(1, i));
        var pending = new java.util.HashSet<>(ids);
        for (int tick = 0; tick < 40 && !pending.isEmpty(); tick++) {
            for (int i = 0; i < ids.size(); i++) {
                if (tick % 8 == i % 8 && pending.contains(ids.get(i))) {
                    if (queue.acquire(tick, false, ids.get(i))) pending.remove(ids.get(i));
                }
            }
        }
        test.assertTrue(pending.isEmpty(), "staggered 8-tick callers must not livelock");
        test.succeed();
    }
}

