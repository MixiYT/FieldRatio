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
public final class VehicleControlScenarios {
    private static VehicleEntity vehicle(GameTestHelper test, String id) {
        var vehicle = (VehicleEntity) BuiltInRegistries.ENTITY_TYPE.get(ResourceLocation.parse("superbwarfare:" + id)).create(test.getLevel());
        var at = test.absoluteVec(new Vec3(12.5, 2, 8.5));
        vehicle.moveTo(at.x, at.y, at.z, 0, 0);
        vehicle.setEnergy(vehicle.getMaxEnergy());
        test.getLevel().addFreshEntity(vehicle);
        return vehicle;
    }

    private static void stopAtOrder(GameTestHelper test, String id, double initialSpeed, int distance) {
        for (int x = 0; x <= 30; x++) for (int z = 0; z <= 34; z++) {
            test.setBlock(x, 1, z, Blocks.STONE);
            for (int y = 2; y <= 8; y++) test.setBlock(x, y, z, Blocks.AIR);
        }
        var car = vehicle(test, id);
        var bot = test.spawn(FieldRadio.BOT.get(), new BlockPos(12, 2, 8));
        bot.assign(test.getLevel().getScoreboard().addPlayerTeam("arrival_" + id + distance));
        bot.startRiding(car);
        var goal = car.blockPosition().offset(0, 0, distance);
        bot.orders().apply(bot, BotOrders.Action.MOVE, goal, false, null);
        car.setDeltaMovement(0, 0, initialSpeed);
        final int[] settled = {0};
        test.onEachTick(() -> {
            boolean near = car.position().subtract(Vec3.atBottomCenterOf(goal)).horizontalDistance() < 7;
            boolean still = car.getDeltaMovement().horizontalDistance() < .06;
            settled[0] = near && still && bot.orders().route() == BotOrders.Route.HOLD ? settled[0] + 1 : 0;
            if (settled[0] >= 60) {
                bot.discard();
                car.discard();
                test.succeed();
            }
        });
    }

    @GameTest(template = "range", batch = "large_orders")
    public static void headquartersSendsAllSelectedCrews(GameTestHelper test) {
        var ids = new java.util.LinkedHashSet<java.util.UUID>();
        for (int i = 0; i < BotOrders.IDS_PER_PACKET + 32; i++) ids.add(new java.util.UUID(1, i));
        var received = new java.util.ArrayList<java.util.UUID>();
        for (var batch : BotOrders.batches(ids)) {
            var buffer = io.netty.buffer.Unpooled.buffer();
            try {
                var order = new FieldRadio.BotOrder(BotOrders.Action.ASSAULT.ordinal(), BlockPos.ZERO, false, batch, 0, 20);
                FieldRadio.BotOrder.CODEC.encode(buffer, order);
                test.assertTrue(buffer.readableBytes() < 32768, "order fits serverbound packet");
                received.addAll(FieldRadio.BotOrder.CODEC.decode(buffer).bots());
            } finally {
                buffer.release();
            }
        }
        test.assertTrue(received.equals(java.util.List.copyOf(ids)), "preserve all crews and selection order");
        test.succeed();
    }

    @GameTest(template = "district", batch = "assault_street", timeoutTicks = 600)
    public static void assaultPickupFollowsStreetPastBuilding(GameTestHelper test) {
        for (int x = 0; x < 36; x++) for (int z = 0; z < 36; z++) {
            boolean street = (x >= 9 && x <= 15) || (z >= 23 && z <= 29);
            test.setBlock(x, 1, z, street ? Blocks.GRAY_CONCRETE_POWDER : Blocks.GRASS_BLOCK);
            for (int y = 2; y <= 8; y++) {
                boolean building = x >= 17 && x <= 30 && z >= 10 && z <= 19 && y <= 5;
                test.setBlock(x, y, z, building ? Blocks.STONE_BRICKS : Blocks.AIR);
            }
        }
        var car = vehicle(test, "sodayo_pick_up");
        var bot = test.spawn(FieldRadio.BOT.get(), new BlockPos(12, 2, 8));
        bot.assign(test.getLevel().getScoreboard().addPlayerTeam("street_attack"));
        bot.startRiding(car);
        var end = test.absolutePos(new BlockPos(29, 2, 26));
        bot.orders().assign(BotOrders.Action.ASSAULT, end, end, 6);
        test.onEachTick(() -> {
            test.assertFalse(car.horizontalCollision, "pickup collided with building");
            var pos = test.relativePos(car.blockPosition());
            test.assertTrue(pos.getX() <= 16 || pos.getZ() >= 22, "follow the street around the corner");
            if (!bot.isPassenger()) {
                test.assertTrue(car.position().subtract(Vec3.atBottomCenterOf(end)).horizontalDistance() < 7,
                        "assault dismounts near objective");
                bot.discard();
                car.discard();
                test.succeed();
            }
        });
    }

    @GameTest(template = "district", batch = "pinned_pickup")
    public static void pickupUsesShortReverseWhenLongCorridorBlocked(GameTestHelper test) {
        for (int x = 0; x < 35; x++) for (int z = 0; z < 35; z++) {
            test.setBlock(x, 1, z, Blocks.STONE);
            for (int y = 2; y <= 8; y++) test.setBlock(x, y, z, Blocks.AIR);
        }
        var car = vehicle(test, "sodayo_pick_up");
        for (int x = 7; x <= 17; x++) for (int y = 2; y <= 7; y++) test.setBlock(x, y, 4, Blocks.OAK_LOG);
        test.assertTrue(BotDrive.clear(car, 0, 3) && !BotDrive.clear(car, 180, 3), "clear front, restricted rear");
        var drive = new BotDrive();
        var goal = car.position().add(0, 0, 20);
        boolean reversed = false;
        int plans = 0;
        for (int tick = 0; tick < 180; tick++) {
            // Replay the stationary SBW collision reported by pickup #10.
            car.horizontalCollision = true;
            drive.step(car, goal);
            reversed |= car.backInputDown();
            if (drive.plannedThisTick()) plans++;
        }
        test.assertTrue(reversed, "use the available rear clearance");
        test.assertTrue(plans == 1, "stationary collision must not trigger repeated route searches");
        car.discard();
        test.succeed();
    }

    @GameTest(template = "range", batch = "debug_recording")
    public static void recordServerDiagnostics(GameTestHelper test) {
        var server = test.getLevel().getServer();
        var source = server.createCommandSourceStack();
        var commands = server.getCommands();
        commands.performPrefixedCommand(source, "fieldradio debug start");
        var file = RadioDebug.recording();
        test.assertTrue(file != null && RadioDebug.vehicles(), "recording enables driver diagnostics");
        commands.performPrefixedCommand(source, "fieldradio debug status");
        commands.performPrefixedCommand(source, "fieldradio debug start");
        test.assertTrue(file.equals(RadioDebug.recording()), "repeated start preserves the current file");
        test.runAfterDelay(25, () -> {
            commands.performPrefixedCommand(source, "fieldradio debug stop");
            test.assertTrue(RadioDebug.recording() == null, "stop closes recording");
            try {
                String log = java.nio.file.Files.readString(file);
                test.assertTrue(log.contains("[FR-START]") && log.contains("[FR-TPS]")
                        && log.contains("[FR-TICK]") && log.contains("[FR-STOP]"), "saved server diagnostics");
            } catch (java.io.IOException error) {
                test.fail(error.toString());
                return;
            }
            test.succeed();
        });
    }

    @GameTest(template = "range", batch = "diagnostics")
    public static void diagnosticsReportLagAndDriverInputs(GameTestHelper test) {
        test.assertTrue(RadioDebug.rate(20, 1_000_000_000L) == 20
                && RadioDebug.rate(20, 1_600_000_000L) == 12.5, "TPS tracks elapsed wall time");
        test.assertTrue(RadioDebug.controls(4 | 1).equals("WA") && RadioDebug.controls(8 | 2).equals("SD")
                && RadioDebug.controls(16).equals("brake") && RadioDebug.controls(0).equals("coast"),
                "driver logs distinguish reverse steering, braking and coasting");
        test.succeed();
    }

    @GameTest(template = "district", batch = "pickup_side_goal", timeoutTicks = 500)
    public static void pickupTurnsOntoRoadFromSide(GameTestHelper test) {
        for (int x = 0; x <= 34; x++) for (int z = 0; z <= 34; z++) {
            test.setBlock(x, 1, z, z >= 14 && z <= 20 ? Blocks.GRAY_CONCRETE_POWDER : Blocks.GRASS_BLOCK);
            for (int y = 2; y <= 8; y++) test.setBlock(x, y, z, Blocks.AIR);
        }
        var car = vehicle(test, "sodayo_pick_up");
        car.setYRot(45);
        var bot = test.spawn(FieldRadio.BOT.get(), new BlockPos(12, 2, 8));
        bot.assign(test.getLevel().getScoreboard().addPlayerTeam("pickup_side"));
        bot.startRiding(car);
        var end = test.absolutePos(new BlockPos(30, 2, 17));
        bot.orders().apply(bot, BotOrders.Action.MOVE, end, false, null);
        test.succeedWhen(() -> {
            test.assertTrue(bot.orders().route() == BotOrders.Route.HOLD
                    && car.position().subtract(Vec3.atBottomCenterOf(end)).horizontalDistance() < 7
                    && car.getDeltaMovement().horizontalDistance() < .06, "turn toward road and finish single move");
            car.discard();
            bot.discard();
        });
    }

    @GameTest(template = "district", batch = "rolling_move", timeoutTicks = 400)
    public static void movingPickupPassesFirstMarker(GameTestHelper test) {
        rollingRoute(test, false);
    }

    @GameTest(template = "district", batch = "rolling_assault", timeoutTicks = 400)
    public static void assaultPickupPassesFirstMarker(GameTestHelper test) {
        rollingRoute(test, true);
    }

    private static void rollingRoute(GameTestHelper test, boolean assault) {
        for (int x = 0; x <= 34; x++) for (int z = 0; z <= 34; z++) {
            test.setBlock(x, 1, z, Blocks.GRAY_CONCRETE_POWDER);
            for (int y = 2; y <= 8; y++) test.setBlock(x, y, z, Blocks.AIR);
        }
        var car = vehicle(test, "sodayo_pick_up");
        var bot = test.spawn(FieldRadio.BOT.get(), new BlockPos(12, 2, 8));
        bot.assign(test.getLevel().getScoreboard().addPlayerTeam(assault ? "rolling_attack" : "rolling_move"));
        bot.startRiding(car);
        var first = car.blockPosition().offset(2, 0, 1);
        var end = car.blockPosition().offset(0, 0, 21);
        bot.orders().apply(bot, BotOrders.Action.MOVE, first, false, null);
        bot.orders().apply(bot, BotOrders.Action.MOVE, end, true, null);
        if (assault) {
            bot.orders().mission = BotOrders.Action.ASSAULT;
            bot.orders().center = end;
            bot.orders().radius = 6;
        }
        car.setDeltaMovement(0, 0, .45);
        test.runAfterDelay(2, () -> test.assertTrue(end.equals(bot.orders().destination()),
                "driver passes a nearby intermediate marker without stopping to turn back"));
        test.succeedWhen(() -> {
            test.assertTrue(car.position().subtract(Vec3.atBottomCenterOf(end)).horizontalDistance() < 7
                    && car.getDeltaMovement().horizontalDistance() < .06, "pickup stops at final objective");
            test.assertTrue(assault ? !bot.isPassenger() : bot.orders().route() == BotOrders.Route.HOLD,
                    "complete move or dismount for assault");
            car.discard();
            bot.discard();
        });
    }

    @GameTest(template = "district", batch = "straight_road", timeoutTicks = 400)
    public static void lavHoldsStraightCourseWithoutRepeatedBraking(GameTestHelper test) {
        for (int x=0;x<=30;x++) for(int z=0;z<=34;z++) {
            test.setBlock(x,1,z,Blocks.STONE);
            for(int y=2;y<=8;y++)test.setBlock(x,y,z,Blocks.AIR);
        }
        var car=vehicle(test,"lav_25");
        car.setYRot(6);
        var bot=test.spawn(FieldRadio.BOT.get(),new BlockPos(12,2,8));
        bot.assign(test.getLevel().getScoreboard().addPlayerTeam("straight_driver"));
        bot.startRiding(car);
        double lane=car.getX();
        var goal=car.blockPosition().offset(0,0,24);
        bot.orders().apply(bot,BotOrders.Action.MOVE,goal,false,null);
        final int[] brakes={0}, settled={0};
        test.onEachTick(() -> {
            double remaining=car.position().subtract(Vec3.atBottomCenterOf(goal)).horizontalDistance();
            test.assertTrue(Math.abs(car.getX()-lane)<1.5,"stay within the straight lane");
            if(remaining>12 && car.getDeltaMovement().horizontalDistance()>.15 && car.upInputDown()) brakes[0]++;
            test.assertTrue(brakes[0]<6,"small steering corrections do not repeatedly engage the brake");
            settled[0]=bot.orders().route()==BotOrders.Route.HOLD && car.getDeltaMovement().horizontalDistance()<.06?settled[0]+1:0;
            if(settled[0]>=40) {bot.discard();car.discard();test.succeed();}
        });
    }

    @GameTest(template = "district", batch = "road_points", timeoutTicks = 900)
    public static void pickupFollowsRoadThroughCorner(GameTestHelper test) {
        for(int x=0;x<=34;x++) for(int z=0;z<=34;z++) {
            boolean road=(x>=9 && x<=15 && z<=27) || (z>=23 && z<=29 && x>=9);
            test.setBlock(x,1,z,road?Blocks.GRAY_CONCRETE_POWDER:Blocks.GRASS_BLOCK);
            for(int y=2;y<=9;y++)test.setBlock(x,y,z,Blocks.AIR);
        }
        var car=vehicle(test,"sodayo_pick_up");
        var bot=test.spawn(FieldRadio.BOT.get(),new BlockPos(12,2,8));
        bot.assign(test.getLevel().getScoreboard().addPlayerTeam("road_corner_driver"));
        bot.startRiding(car);
        var corner=test.absolutePos(new BlockPos(12,2,26));
        var end=test.absolutePos(new BlockPos(28,2,26));
        bot.orders().apply(bot,BotOrders.Action.MOVE,corner,false,null);
        bot.orders().apply(bot,BotOrders.Action.MOVE,end,true,null);
        final boolean[] visited={false};
        test.onEachTick(() -> {
            if(car.position().subtract(Vec3.atBottomCenterOf(corner)).horizontalDistance()<3.5) visited[0]=true;
            if(bot.orders().route()==BotOrders.Route.HOLD) {
                test.assertTrue(visited[0],"visit the intermediate road corner");
                test.assertTrue(car.position().subtract(Vec3.atBottomCenterOf(end)).horizontalDistance()<7,"finish near final point");
                car.discard();bot.discard();test.succeed();
            }
        });
    }

    @GameTest(template = "district", batch = "road_surface")
    public static void routeKeepsRoadAndRejectsBirchTrunk(GameTestHelper test) {
        for(int x=0;x<=30;x++)for(int z=0;z<=30;z++) {
            test.setBlock(x,1,z,z>=11 && z<=17?Blocks.GRAY_CONCRETE_POWDER:Blocks.GRASS_BLOCK);
            for(int y=2;y<=8;y++)test.setBlock(x,y,z,Blocks.AIR);
        }
        var car=vehicle(test,"sodayo_pick_up");
        var from=car.position();
        var end=from.add(16,0,0);
        var road=java.util.List.of(from.add(0,0,3),from.add(16,0,3),end);
        test.assertFalse(VehicleRoute.shortcutAllowed(car,from,end,road),"do not cut a cheaper road route across grass");
        for(int y=2;y<=6;y++)test.setBlock(12,y,12,Blocks.BIRCH_LOG);
        test.assertFalse(BotDrive.clear(car,0,6),"tree trunk blocks the chassis");
        car.discard();
        test.succeed();
    }

    @GameTest(template = "district", batch = "arrival_short", timeoutTicks = 400)
    public static void truckStopsAfterShortMove(GameTestHelper test) { stopAtOrder(test, "truck", 0, 10); }

    @GameTest(template = "district", batch = "arrival_fast", timeoutTicks = 500)
    public static void lavBrakesBeforeDestination(GameTestHelper test) { stopAtOrder(test, "lav_25", .7, 24); }

    @GameTest(template = "district", batch = "arrival_tank", timeoutTicks = 500)
    public static void tankSettlesAtDestination(GameTestHelper test) { stopAtOrder(test, "t_90a", .4, 18); }

    @GameTest(template = "district", batch = "open_passenger", timeoutTicks = 260)
    public static void openPickupPassengerUsesRifle(GameTestHelper test) {
        passengerFires(test, "sodayo_pick_up", "superbwarfare:m_4");
    }

    @GameTest(template = "district", batch = "open_helicopter", timeoutTicks = 260)
    public static void openHelicopterPassengerUsesRifle(GameTestHelper test) {
        passengerFires(test, "ah_6", net.neoforged.fml.ModList.get().isLoaded("tacz") ? "tacz:m4a1" : "superbwarfare:m_4");
    }

    @GameTest(template = "district", batch = "open_boat", timeoutTicks = 260)
    public static void openBoatPassengerUsesRifle(GameTestHelper test) {
        passengerFires(test, "speedboat", "superbwarfare:m_4");
    }

    private static void passengerFires(GameTestHelper test, String id, String gun) {
        var truck = vehicle(test, id);
        truck.setNoGravity(true);
        var level = test.getLevel();
        var team = level.getScoreboard().addPlayerTeam("open_" + id);
        var driver = test.spawn(FieldRadio.BOT.get(), new BlockPos(12, 2, 8));
        driver.assign(team);
        driver.startRiding(truck);
        var passenger = test.spawn(FieldRadio.BOT.get(), new BlockPos(12, 2, 8));
        passenger.assign(team);
        passenger.equip(BotCommands.gun(level, ResourceLocation.parse(gun)));
        passenger.startRiding(truck);
        boolean open = false;
        for (int seat = 1; seat < truck.getMaxPassengers(); seat++) {
            truck.changeSeat(passenger, seat);
            if (BotSeats.canFirePersonalWeapon(passenger, truck)
                    && BotSeats.canAimAt(passenger, truck, test.absoluteVec(new Vec3(24, 3.5, 8)))) { open = true; break; }
        }
        test.assertTrue(open && !BotSeats.canFirePersonalWeapon(driver, truck), "open passenger seat and driver restriction");
        var enemy = test.spawn(FieldRadio.BOT.get(), new BlockPos(24, 2, 8));
        enemy.assign(level.getScoreboard().addPlayerTeam("enemy_" + id));
        enemy.setNoAi(true);
        enemy.setInvulnerable(true);
        int rounds = passenger.loadedRounds();
        test.succeedWhen(() -> {
            test.assertTrue(passenger.getVehicle() == truck && passenger.loadedRounds() < rounds,
                    "passenger fires personal rifle without dismounting");
            passenger.discard();
            driver.discard();
            enemy.discard();
            truck.discard();
        });
    }
}

