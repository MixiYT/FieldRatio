package dev.fieldradio;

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

@GameTestHolder(FieldRadio.ID)
@PrefixGameTestTemplate(false)
public final class VehicleNavigationReviewScenarios {
    private static VehicleEntity pickup(GameTestHelper test, Vec3 relative) {
        var car = (VehicleEntity) BuiltInRegistries.ENTITY_TYPE
                .get(ResourceLocation.parse("superbwarfare:sodayo_pick_up")).create(test.getLevel());
        var at = test.absoluteVec(relative);
        car.moveTo(at.x, at.y, at.z, 0, 0);
        car.setEnergy(car.getMaxEnergy());
        test.getLevel().addFreshEntity(car);
        return car;
    }

    private static void road(GameTestHelper test) {
        for (int x = 0; x < 36; x++) for (int z = 0; z < 40; z++) {
            test.setBlock(x, 1, z, Blocks.STONE);
            for (int y = 2; y <= 6; y++) test.setBlock(x, y, z, Blocks.AIR);
        }
    }

    @GameTest(template = "district", batch = "field_review_traffic", timeoutTicks = 400)
    public static void stationaryAllyDoesNotHoldRoadIndefinitely(GameTestHelper test) {
        road(test);
        var mover = pickup(test, new Vec3(15.5, 2, 8.5));
        var stopped = pickup(test, new Vec3(15.5, 2, 15.5));
        var driven = test.spawn(FieldRadio.BOT.get(), new BlockPos(15, 2, 8));
        var parked = test.spawn(FieldRadio.BOT.get(), new BlockPos(15, 2, 15));
        var team = test.getLevel().getScoreboard().addPlayerTeam("traffic_review");
        driven.assign(team);
        parked.assign(team);
        driven.setNoAi(true);
        parked.setNoAi(true);
        test.assertTrue(driven.startRiding(mover) && parked.startRiding(stopped), "both drivers seated");
        var goal = test.absoluteVec(new Vec3(15.5, 2, 31.5));
        var drive = driven.driving();
        test.onEachTick(() -> {
            BotDrive.stop(stopped);
            drive.step(mover, goal);
        });
        test.succeedWhen(() -> {
            test.assertTrue(mover.position().subtract(stopped.position()).dot(
                    Vec3.directionFromRotation(0, stopped.getYRot())) > 3, "driver advances past the stationary ally");
            driven.discard();
            parked.discard();
            mover.discard();
            stopped.discard();
        });
    }

    @GameTest(template = "district", batch = "field_review_escort_absent", timeoutTicks = 100)
    public static void orphanedEscortDoesNotReturnToStart(GameTestHelper test) {
        road(test);
        var car = pickup(test, new Vec3(16.5, 2, 25.5));
        var bot = test.spawn(FieldRadio.BOT.get(), new BlockPos(16, 2, 3));
        bot.setNoAi(true);
        bot.orders().setPersonal(bot, BotOrders.Personal.FOLLOW, java.util.UUID.randomUUID());
        bot.orders().escort = true;
        test.assertTrue(bot.startRiding(car), "escort driver seated");
        var original = car.position();
        test.onEachTick(() -> BotVehicle.step(bot, car, null));
        test.runAfterDelay(55, () -> {
            test.assertTrue(car.position().subtract(original).horizontalDistance() < 1,
                    "no movement toward the old FREE waypoint");
            test.assertFalse(car.forwardInputDown(), "no throttle without a leader");
            bot.discard();
            car.discard();
            test.succeed();
        });
    }

    @GameTest(template = "district", batch = "field_review_moving_plan", timeoutTicks = 100)
    public static void movingGoalUsesBoundedReplans(GameTestHelper test) {
        road(test);
        var car = pickup(test, new Vec3(12.5, 2, 6.5));
        var drive = new BotDrive();
        int[] tick = {0}, last = {-100}, plans = {0};
        test.onEachTick(() -> {
            int age = ++tick[0];
            var moving = test.absoluteVec(new Vec3(8.5 + age * .60, 2, 28.5));
            drive.step(car, moving, 5.5, true);
            if (drive.plannedThisTick()) {
                test.assertTrue(age - last[0] >= 16, "moving goal does not cause rapid replans");
                last[0] = age;
                plans[0]++;
            }
            if (age == 43) {
                test.assertTrue(plans[0] >= 2 && plans[0] <= 3,
                        "moving destination gets new routes, within the planner budget");
                car.discard();
                test.succeed();
            }
        });
    }

    @GameTest(template = "district", batch = "field_review_shore_miss", timeoutTicks = 130)
    public static void shoreMissIsCached(GameTestHelper test) {
        // An elevated water basin gives no lower terrain within shore search's altitude range.
        for (int x = 11; x <= 21; x++) for (int z = 11; z <= 21; z++) {
            test.setBlock(x, 13, z, Blocks.STONE);
            for (int y = 14; y <= 17; y++) test.setBlock(x, y, z, Blocks.WATER);
        }
        var center = new Vec3(16.5, 15.2, 16.5);
        var at = test.absoluteVec(center);
        var car = pickup(test, center);
        var drive = new BotDrive();
        test.assertTrue(BotDrive.findShore(car) == null, "stationary basin must not have a reachable shore");
        int[] wet = {0}, scans = {0};
        test.onEachTick(() -> {
            // Hold the starting pose so sinking or drifting cannot move to another search region.
            car.setPos(at);
            car.setDeltaMovement(Vec3.ZERO);
            if (!car.isInWater()) return;
            wet[0]++;
            drive.step(car, null);
            if (drive.searchedShoreThisTick()) scans[0]++;
            if (wet[0] == 100) {
                test.assertTrue(scans[0] == 2, "planned at the first wet tick and one retry 80 ticks later");
                car.discard();
                test.succeed();
            }
        });
    }
}
