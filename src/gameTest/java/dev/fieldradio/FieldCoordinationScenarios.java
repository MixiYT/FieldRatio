package dev.fieldradio;

import java.util.HashSet;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(FieldRadio.ID)
@PrefixGameTestTemplate(false)
public final class FieldCoordinationScenarios {
    @GameTest(template = "range", batch = "field_coordination_move")
    public static void moveFreesWaypointsAndPreservesConditions(GameTestHelper test) {
        var b = test.spawn(FieldRadio.BOT.get(), new BlockPos(2, 2, 2));
        var origin = b.blockPosition();
        var o = b.orders();
        for (int i = 0; i < BotOrders.MAX_POINTS; i++) {
            test.assertTrue(o.apply(b, BotOrders.Action.MOVE, origin.east(i + 1), i > 0, null)
                    == BotOrders.Result.APPLIED, "every available MOVE slot should accept a waypoint");
            if (i == 1) o.condition(2);
        }
        test.assertTrue(o.apply(b, BotOrders.Action.MOVE, origin.east(16), true, null)
                == BotOrders.Result.DUPLICATE, "repeated tail point returns DUPLICATE");
        test.assertTrue(o.apply(b, BotOrders.Action.MOVE, origin.east(17), true, null)
                == BotOrders.Result.FULL, "the seventeenth pending waypoint returns FULL");
        var oldSave = o.save();
        oldSave.putInt("index", 1);
        var oldRestored = new BotOrders();
        oldRestored.load(oldSave);
        test.assertTrue(oldRestored.remaining().length == 15 && oldRestored.waiting(b),
                "legacy MOVE save discards the consumed point and preserves active delay");
        o.arrive();
        test.assertTrue(o.remaining().length == 15 && o.waiting(b),
                "arriving at the first point frees a slot, moving the next condition with its waypoint");
        test.assertTrue(o.apply(b, BotOrders.Action.MOVE, origin.east(17), true, null)
                == BotOrders.Result.APPLIED && o.remaining().length == 16,
                "append after consuming a point should succeed again");
        for (int i = 0; i < 16; i++) o.arrive();
        test.assertTrue(o.route() == BotOrders.Route.HOLD && o.destination().equals(origin.east(17)),
                "last waypoint becomes the hold location");
        test.assertTrue(o.apply(b, BotOrders.Action.MOVE, origin.east(18), true, null)
                == BotOrders.Result.APPLIED && o.remaining().length == 1
                && o.destination().equals(origin.east(18)), "completed route can accept a new single waypoint");
        test.succeed();
    }

    @GameTest(template = "range", batch = "field_coordination_patrol")
    public static void patrolKeepsItsEntireLoop(GameTestHelper test) {
        var origin = test.absolutePos(new BlockPos(2, 2, 2));
        var patrol = new BotOrders();
        patrol.apply(null, BotOrders.Action.PATROL, origin, false, null);
        patrol.apply(null, BotOrders.Action.PATROL, origin.east(), true, null);
        patrol.arrive();
        var restored = new BotOrders();
        restored.load(patrol.save());
        test.assertTrue(restored.destination().equals(origin.east()), "patrol restores its active point");
        restored.arrive();
        test.assertTrue(restored.destination().equals(origin), "patrol still cycles through its earlier point");
        test.succeed();
    }

    @GameTest(template = "range", batch = "field_coordination_follow")
    public static void followSlotsAreDistinctStableAndReused(GameTestHelper test) {
        var group = new BotOrders.FollowGroup();
        var origin = test.absolutePos(new BlockPos(2, 2, 2));
        var cells = new HashSet<BlockPos>();
        for (int i = 0; i < 32; i++) {
            var id = new UUID(0, i + 1);
            int slot = group.slot(id, 1);
            test.assertTrue(slot == group.slot(id, 2), "bot keeps the same slot");
            var cell = BotOrders.followCell(origin, slot);
            test.assertTrue(!cell.equals(origin) && cells.add(cell), "each follower has a distinct cell near the leader");
        }
        var staying = new UUID(0, 32);
        test.assertTrue(group.slot(staying, 70) == 31, "renewing a lease does not move the follower");
        test.assertTrue(group.slot(new UUID(1, 0), 120) == 0, "expired follower cells are reusable");
        test.assertTrue(group.slot(staying, 120) == 31, "an active follower is not shifted when others leave");
        test.succeed();
    }

    @GameTest(template = "range", batch = "field_coordination_aid")
    public static void trappedMedicYieldsPatientToAvailableMedic(GameTestHelper test) {
        var team = test.getLevel().getScoreboard().addPlayerTeam("coord_aid");
        var commander = test.spawn(FieldRadio.BOT.get(), new BlockPos(5, 2, 6));
        var trapped = test.spawn(FieldRadio.BOT.get(), new BlockPos(3, 2, 4));
        var available = test.spawn(FieldRadio.BOT.get(), new BlockPos(8, 2, 4));
        var patient = test.spawn(FieldRadio.BOT.get(), new BlockPos(5, 2, 4));
        for (var bot : List.of(commander, trapped, available, patient)) bot.assign(team);
        commander.profile("commander", "coord_aid");
        trapped.profile("medic", "coord_aid");
        available.profile("medic", "coord_aid");
        patient.profile("soldier", "coord_aid");
        trapped.pack.setItem(0, new ItemStack(Items.BREAD));
        available.pack.setItem(0, new ItemStack(Items.BREAD));
        patient.setHealth(1);
        patient.service.down = 500;
        for (int dx = -1; dx <= 1; dx++) for (int dz = -1; dz <= 1; dz++)
            if (dx != 0 || dz != 0) for (int y = 2; y <= 4; y++)
                test.setBlock(3 + dx, y, 4 + dz, Blocks.STONE);
        test.setBlock(3, 4, 4, Blocks.STONE);
        test.assertTrue(!trapped.hasLineOfSight(patient) && available.hasLineOfSight(patient),
                "the nearest medic is enclosed; the other can reach the casualty");
        commander.service.tick(commander);
        test.assertTrue(trapped.service.assist(trapped) && !available.service.assist(available),
                "initially the commander picks the nearer medic");
        trapped.tickCount = 10;
        trapped.service.assist(trapped);
        trapped.tickCount = 20;
        test.assertTrue(!trapped.service.assist(trapped), "three failed approaches release the assignment");
        commander.tickCount = 20;
        commander.service.tick(commander);
        test.assertTrue(available.service.assist(available) && patient.getHealth() > 1
                && available.service.assists == 1, "the next dispatch picks the available medic and restores health");
        test.succeed();
    }
}
