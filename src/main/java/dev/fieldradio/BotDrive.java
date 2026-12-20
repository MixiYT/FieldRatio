package dev.fieldradio;

import com.atsuishio.superbwarfare.data.vehicle.subdata.VehicleType;
import com.atsuishio.superbwarfare.entity.vehicle.base.VehicleEntity;
import net.minecraft.core.BlockPos;
import net.minecraft.tags.FluidTags;
import net.minecraft.util.Mth;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.Vec3;

final class BotDrive {
    private static final int LEFT = 1, RIGHT = 2, FORWARD = 4, BACK = 8, BRAKE = 16;
    private double speedLimit = .65;
    private double previousHeading;
    private double yawRate;
    private static final int[] OFFSETS = {0, 25, -25, 45, -45, 70, -70, 95, -95, 125, -125, 160, -160, 180};
    private static final int TRAFFIC_WAIT = 20, MOVING_REPLAN_INTERVAL = 16, SHORE_RETRY = 80;
    private static final double TRAFFIC_STOPPED = .045;
    private VehicleEntity trafficAhead;
    private int trafficSince;
    private static final double TRAFFIC_MARGIN = .8;
    private Vec3 trafficEntry, trafficExit, trafficAxis;
    private int stuck, reverseTicks, turnSide;
    private int clock, retry, recovery, nextMovingPlan;
    private boolean trackingGoal;
    private int climbUntil, nextClimb;
    private double climbHeading;
    private VehicleEntity shoreVehicle;
    private Vec3 shore, shoreOrigin;
    private int shoreSearch, shoreStuck;
    private Vec3 progress, goal, routeStart;
    private java.util.List<Vec3> route=java.util.List.of();
    private int waypoint;
    private int lastAdvance;
    private int blockedUntil;
    private boolean backingToGoal;
    private Vec3 blockedAt;
    private Vec3 steeringPoint;
    private double desiredYaw, selectedYaw;
    private boolean forwardClear, rearClear;
    private int inputs;
    private String decision;
    private long planTime;
    private int plannedAt = -1;

    boolean plannedThisTick() { return plannedAt == clock; }
    boolean searchedShoreThisTick() { return shoreSearch == clock + SHORE_RETRY; }

    void step(VehicleEntity vehicle, Vec3 next) { step(vehicle,next,5.5); }

    void step(VehicleEntity vehicle, Vec3 next, double arrivalRadius) {
        step(vehicle, next, arrivalRadius, false);
    }

    void step(VehicleEntity vehicle, Vec3 next, double arrivalRadius, boolean movingGoal) {
        boolean trace = RadioDebug.vehicles() && (next != null || goal != null);
        decision = "steer";
        planTime = -1;
        steeringPoint = null;
        desiredYaw = selectedYaw = Double.NaN;
        forwardClear = rearClear = false;
        inputs = 0;
        control(vehicle, next, arrivalRadius, movingGoal, trace);
        if (trace && (clock % 5 == 0 || planTime >= 0 || next == null)
                && vehicle.getFirstPassenger() instanceof CombatBot driver) {
            RadioDebug.drive(vehicle, driver, decision, next, steeringPoint, waypoint, route.size(),
                    desiredYaw, selectedYaw, yawRate, speedLimit, forwardClear, rearClear, inputs,
                    stuck, reverseTicks, clock - lastAdvance, planTime);
        }
    }

    private void control(VehicleEntity vehicle, Vec3 next, double arrivalRadius, boolean movingGoal, boolean trace) {
        clock++;
        yawRate = clock > 1 ? Mth.wrapDegrees(vehicle.getYRot() - previousHeading) : 0;
        previousHeading = vehicle.getYRot();
        if(vehicle.getVehicleType()!=VehicleType.BOAT && vehicle.isInWater() && vehicle.getEnergy()>0
                && escapeWater(vehicle)) { decision = "water"; return; }
        if (!vehicle.isInWater() && shoreVehicle != null) clearShore();
        if (next != null && vehicle.getVehicleType() != VehicleType.BOAT && yieldForTraffic(vehicle)) {
            decision = "yield";
            halt(vehicle);
            return;
        }
        if (next == null || vehicle.position().subtract(next).horizontalDistance() < arrivalRadius && Math.abs(vehicle.getY()-next.y)<3
                || vehicle.getEnergy() <= 0) {
            decision = next == null ? "idle" : vehicle.getEnergy() <= 0 ? "empty" : "arrival";
            reset();
            halt(vehicle);
            return;
        }
        if (goal == null || trackingGoal != movingGoal || !movingGoal && goal.distanceToSqr(next) > .25) {
            blockedAt = null;
            backingToGoal = false;
            trackingGoal = movingGoal;
            progress=null;goal=next;route=java.util.List.of();waypoint=0;retry=0;recovery=0;reverseTicks=0;stuck=0;turnSide=0;climbUntil=0;nextClimb=0;
        }
        Vec3 objective = next;
        if (blockedAt != null && vehicle.position().distanceToSqr(blockedAt) >= 1) {
            blockedAt = null;
            recovery = reverseTicks = 0;
            route = java.util.List.of();
            waypoint = 0;
            retry = clock;
        }
        if (progress == null || progress.distanceToSqr(vehicle.position()) >= .16) {
            progress = vehicle.position();
            stuck = 0;
        } else if (vehicle.forwardInputDown() || vehicle.horizontalCollision || reverseTicks > 0) {
            stuck++;
        }
        // A collision reported by the chassis takes precedence over a clear terrain probe.
        boolean pinned = vehicle.horizontalCollision && stuck >= 12;
        boolean stalled = pinned || stuck >= 45;
        if (stalled && blockedAt == null && vehicle.getVehicleType() != VehicleType.BOAT) {
            blockedAt = vehicle.position();
            blockedUntil = clock;
        }
        boolean moved = movingGoal && goal.distanceToSqr(objective) > 16;
        if (clock >= retry && (!movingGoal || clock >= nextMovingPlan)
                && (waypoint >= route.size() || clock - lastAdvance >= 60 || moved)) {
            goal = objective;
            if (movingGoal) nextMovingPlan = clock + MOVING_REPLAN_INTERVAL;
            lastAdvance = clock;
            routeStart=vehicle.position();
            long started = trace ? System.nanoTime() : RadioDebug.start();
            plannedAt = clock;
            route = VehicleRoute.find(vehicle, next);
            if (started != 0) {
                planTime = System.nanoTime() - started;
                RadioDebug.path(planTime);
            }
            waypoint = 0;
            retry = clock + (blockedAt != null ? 200 : route.isEmpty() ? 40 : 12);
        }
        double remaining = next.subtract(vehicle.position()).horizontalDistance();
        // A through marker is a steering constraint. Reserve full braking for the destination.
        speedLimit = arrivalRadius == 0 ? Math.min(.65, .22 + remaining * .025)
                : approachSpeed(remaining - arrivalRadius + 5.5);
        double tolerance = Math.clamp(bodyWidth(vehicle) * .55, 2.25, 3.5);
        // Progress follows the chassis, independently of the point used to steer.
        while (waypoint < route.size() && passedWaypoint(vehicle.position(),
                waypoint == 0 ? routeStart : route.get(waypoint - 1), route.get(waypoint), tolerance)) {
            waypoint++;
            lastAdvance = clock;
        }
        // Rejoin a nearby later segment after a wide turn or a shortcut.
        for (int i = Math.min(waypoint + 6, route.size() - 1); i > waypoint; i--) {
            var offset = route.get(i).subtract(vehicle.position());
            if (Math.abs(offset.y) < 3 && offset.horizontalDistance() <= tolerance
                    && offset.horizontalDistance() < route.get(waypoint).subtract(vehicle.position()).horizontalDistance()) {
                waypoint = i + 1;
                lastAdvance = clock;
                break;
            }
        }
        double horizon = Math.clamp(bodyWidth(vehicle) + vehicle.getDeltaMovement().horizontalDistance() * 12, 6, 14);
        var direct = objective.subtract(vehicle.position());
        boolean directMove = movingGoal && remaining <= horizon && Math.abs(direct.y) < 3
                && clearWithTraffic(vehicle, Math.toDegrees(Math.atan2(-direct.x, direct.z)), remaining);
        if (!directMove && waypoint < route.size()) {
            int aim = waypoint;
            int last = waypoint;
            while (last + 1 < route.size()
                    && route.get(last + 1).subtract(vehicle.position()).horizontalDistance() <= horizon) last++;
            // Check the longest shortcut first. A clear straight road needs only one corridor check.
            for (int candidate = last; candidate > waypoint; candidate--) {
                var point = route.get(candidate);
                var delta = point.subtract(vehicle.position());
                double yaw = Math.toDegrees(Math.atan2(-delta.x, delta.z));
                if (Math.abs(delta.y) <= 4 && VehicleRoute.shortcutAllowed(vehicle, vehicle.position(), point,
                        route.subList(waypoint, candidate + 1))
                        && corridor(vehicle, vehicle.position(), yaw, delta.horizontalDistance())) {
                    aim = candidate;
                    break;
                }
            }
            next = route.get(aim);
            if (aim + 1 < route.size()) {
                Vec3 incoming = next.subtract(vehicle.position()).multiply(1, 0, 1).normalize();
                Vec3 outgoing = route.get(aim + 1).subtract(next).multiply(1, 0, 1).normalize();
                double bend = Math.acos(Math.clamp(incoming.dot(outgoing), -1, 1));
                double cornerSpeed = Math.max(.12, .65 * (1 - bend / Math.PI));
                speedLimit = Math.min(speedLimit, Math.sqrt(cornerSpeed * cornerSpeed
                        + .024 * Math.max(0, next.subtract(vehicle.position()).horizontalDistance() - 3)));
            }
        }
        var pass = passTraffic(vehicle, objective);
        if (pass != null) {
            next = pass;
            speedLimit = Math.min(speedLimit, .28);
            decision = "pass-traffic";
        }
        var forwardAxis = Vec3.directionFromRotation(0, vehicle.getYRot());
        if (pass == null && !directMove && waypoint < route.size() && vehicle.position().distanceToSqr(routeStart) > 16
                && next.subtract(vehicle.position()).dot(forwardAxis) < -1
                && objective.subtract(vehicle.position()).dot(forwardAxis) > 0 && clock >= retry && blockedAt == null) {
            // A missed local bend must not pull the driver back toward the old route.
            route = java.util.List.of();
            waypoint = 0;
            decision = "rejoin";
            halt(vehicle);
            return;
        }
        Vec3 delta = next.subtract(vehicle.position());
        double wanted = Math.toDegrees(Mth.atan2(-delta.x, delta.z));
        double heading = vehicle.getYRot();
        boolean boat = vehicle.getVehicleType() == VehicleType.BOAT;
        double speed = vehicle.getDeltaMovement().horizontalDistance();
        double lookAhead = Math.clamp(bodyWidth(vehicle) * .6 + speed * 7, 3, 10);
        boolean ahead = clearWithTraffic(vehicle, heading, lookAhead);
        boolean behind = clearWithTraffic(vehicle, heading + 180, Math.min(lookAhead, 4));
        steeringPoint = next;
        desiredYaw = wanted;
        forwardClear = ahead;
        rearClear = behind;
        if (blockedAt != null && !boat && (stalled || reverseTicks > 0)) {
            if (reverseTicks == 0 && clock >= blockedUntil) {
                recovery++;
                turnSide = recovery % 2 == 0 ? -1 : 1;
                reverseTicks = 14;
                blockedUntil = clock + Math.min(100, 25 * recovery);
                if (recovery == 1) retry = clock + 200;
                if (vehicle.getFirstPassenger() instanceof CombatBot driver) {
                    var obstacle = vehicle.position().add(Vec3.directionFromRotation(0, vehicle.getYRot()).scale(4));
                    driver.service.mark(BlockPos.containing(obstacle), vehicle.level().getGameTime());
                }
            }
            if (reverseTicks > 0) {
                // A long reverse corridor can be blocked even with room for a short retreat.
                // Keep the actual chassis orientation when checking the rear bumper.
                var backward = Vec3.directionFromRotation(0, vehicle.getYRot()).scale(-1);
                double clearance = 0;
                for (double distance = .25; distance <= .75; distance += .25) {
                    var back = vehicle.position().add(backward.scale(distance));
                    var ground = surface(vehicle, back, false, heading);
                    if (ground == null || Math.abs(ground.y - vehicle.getY()) > 1
                            || !bodyClear(vehicle, back, heading)) break;
                    clearance = distance;
                }
                reverseTicks--;
                boolean shortReverse = clearance > 0;
                decision = shortReverse || behind ? "unstick-back" : "unstick-turn";
                speedLimit = Math.min(speedLimit, shortReverse ? .18 * clearance : .14);
                drive(vehicle, turnSide * 38, shortReverse || behind, true);
                return;
            }
        }
        // A horizontal chassis envelope can intersect the next terrace before SBW tilts the vehicle.
        // Let the native wheel physics approach a supported rising road without rotating away from it.
        double goalHeading=Math.toDegrees(Math.atan2(vehicle.getX()-objective.x,objective.z-vehicle.getZ()));
        boolean trafficClear = clearsTraffic(vehicle, heading, lookAhead);
        boolean climbable=!boat && trafficClear && !ahead && !vehicle.horizontalCollision && forwardSlope(vehicle,heading) && supportAhead(vehicle,heading,3);
        if(climbable && clock>=nextClimb && Math.abs(Mth.wrapDegrees(goalHeading-heading))<75) {
            climbHeading=heading+Mth.clamp(Mth.wrapDegrees(goalHeading-heading),-12,12);
            climbUntil=clock+80;nextClimb=clock+120;
            reverseTicks=0;
        }
        if(!boat && trafficClear && !vehicle.horizontalCollision && clock<climbUntil && supportAhead(vehicle,heading,3) && stuck<90) {
            decision = "climb";
            selectedYaw = climbHeading;
            drive(vehicle,Mth.wrapDegrees(climbHeading-heading),false,true);
            return;
        }
        if (boat && reverseTicks == 0 && behind && (stuck >= 45 || !ahead && (vehicle.onGround() || vehicle.horizontalCollision))) {
            recovery++;
            turnSide=recovery%2==0?-1:1;
            if(vehicle.getFirstPassenger() instanceof CombatBot driver)
                driver.service.mark(BlockPos.containing(vehicle.position().add(Vec3.directionFromRotation(0,vehicle.getYRot()).scale(4))),vehicle.level().getGameTime());
            reverseTicks = 12+Math.min(4,recovery)*5;
            route=java.util.List.of();retry=clock+reverseTicks;
            stuck = 0;
        }
        if (reverseTicks > 0) {
            decision = "recovery";
            reverseTicks--;
            if (behind) {
                if (boat && !vehicle.isInFluidType()) pushBoatOffShore(vehicle, heading);
                drive(vehicle,turnSide*35,true,true);
                return;
            }
            reverseTicks = 0;
        }
        double route = steeringHeading(vehicle, wanted, lookAhead);
        selectedYaw = route;
        if (Double.isNaN(route)) {
            decision = "blocked";
            if (behind && !ahead) drive(vehicle, 0, true, true);
            else halt(vehicle);
            return;
        }
        double turn = Mth.wrapDegrees(route - heading);
        // Keep the selected gear through the noisy transition near 130 degrees.
        backingToGoal = behind && Math.abs(turn) > (backingToGoal ? 105 : 145);
        if (backingToGoal) {
            drive(vehicle, Mth.wrapDegrees(turn + 180), true, true);
        } else if (!ahead && behind && Math.abs(turn) > 22 && vehicle.getVehicleType() != VehicleType.TANK) {
            drive(vehicle, turn, true, true);
        } else if (!ahead) {
            float adjustment = (float) Mth.clamp(turn * 0.18, -2.5, 2.5);
            vehicle.setYRot(vehicle.getYRot() + adjustment);
            vehicle.setDeltaRot(vehicle.getDeltaRot() * 0.5f);
            drive(vehicle, 0, false, !boat && !vehicle.horizontalCollision && clearWithTraffic(vehicle, vehicle.getYRot(), 1));
        } else {
            drive(vehicle, turn, false, vehicle.getVehicleType() != VehicleType.TANK || Math.abs(turn) < 40);
        }
    }

    private void clearShore() {
        shoreVehicle = null;
        shore = shoreOrigin = null;
        shoreSearch = shoreStuck = 0;
    }

    private boolean escapeWater(VehicleEntity vehicle) {
        if (shoreVehicle != vehicle) {
            clearShore();
            shoreVehicle = vehicle;
        }
        if(vehicle.getDeltaMovement().horizontalDistance()<.025)shoreStuck++;
        else shoreStuck=0;
        // A missing shore is also a result. Retry sooner only if the chassis drifts away.
        if (shoreOrigin == null || clock >= shoreSearch || vehicle.position().subtract(shoreOrigin).horizontalDistanceSqr() >= 64) {
            shoreSearch = clock + SHORE_RETRY;
            shoreOrigin = vehicle.position();
            shore = findShore(vehicle);
        }
        if(shore==null)return false;
        double turn=Mth.wrapDegrees(Math.toDegrees(Math.atan2(vehicle.getX()-shore.x,shore.z-vehicle.getZ()))-vehicle.getYRot());
        boolean reverse=Math.abs(turn)>120 || shoreStuck>50 && (shoreStuck/25)%3==2;
        double steer=reverse?Mth.wrapDegrees(turn+180):turn;
        if(shoreStuck>25)steer+=((shoreStuck/30)%2==0?1:-1)*20;
        speedLimit=.65;
        drive(vehicle,steer,reverse,true);
        return true;
    }

    static Vec3 findShore(VehicleEntity vehicle) {
        var level=vehicle.level();
        Vec3 best=null;double score=Double.MAX_VALUE;
        for(int radius=3;radius<=24;radius+=3)for(int angle=0;angle<360;angle+=20) {
            var sample=vehicle.position().add(Math.cos(Math.toRadians(angle))*radius,0,Math.sin(Math.toRadians(angle))*radius);
            var column=BlockPos.containing(sample);
            if(!level.hasChunkAt(column) || !level.getWorldBorder().isWithinBounds(column))continue;
            int y=level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES,column.getX(),column.getZ());
            var floor=new BlockPos(column.getX(),y-1,column.getZ());
            if(!level.getFluidState(floor).isEmpty() || !level.getBlockState(floor).isSolidRender(level,floor)
                    || y>vehicle.getY()+4 || y<vehicle.getY()-4)continue;
            var point=new Vec3(sample.x,y,sample.z);
            double yaw=Math.toDegrees(Math.atan2(vehicle.getX()-point.x,point.z-vehicle.getZ()));
            if(!bodyClear(vehicle,point,yaw))continue;
            // Avoid deliberately traversing islands of solid walls while heading to shore.
            boolean wall=false;
            for(double fraction=.2;fraction<1;fraction+=.2) {
                var middle=vehicle.position().lerp(point,fraction);
                var p=BlockPos.containing(middle.x,Math.max(vehicle.getY()+2,point.y+2),middle.z);
                if(!level.hasChunkAt(p) || !level.getBlockState(p).getCollisionShape(level,p).isEmpty()) {wall=true;break;}
            }
            if(wall)continue;
            double cost=vehicle.position().distanceToSqr(point)+Math.max(0,y-vehicle.getY())*8;
            if(cost<score){score=cost;best=point;}
        }
        return best;
    }

    static boolean forwardSlope(VehicleEntity vehicle,double yaw) {
        var forward=Vec3.directionFromRotation(0,(float)yaw);
        Vec3 previous=vehicle.position();
        boolean rising=false;
        for(int i=1;i<=4;i++) {
            var sample=vehicle.position().add(forward.scale(i));
            var ground=surface(vehicle,new Vec3(sample.x,previous.y,sample.z),false,yaw);
            if(ground==null)return false;
            double change=ground.y-previous.y;
            if(change>Math.max(2,vehicle.maxUpStep()+.25) || change<-2)return false;
            if(change>.25)rising=true;
            previous=ground;
        }
        return rising;
    }

    static boolean passedWaypoint(Vec3 position,Vec3 previous,Vec3 point,double tolerance) {
        if(Math.abs(position.y-point.y)>4)return false;
        var offset=position.subtract(point).multiply(1,0,1);
        if(offset.lengthSqr()<=tolerance*tolerance)return true;
        if(previous==null)return false;
        var segment=point.subtract(previous).multiply(1,0,1);
        double length=segment.length();
        if(length<.01)return false;
        double along=offset.dot(segment)/length;
        double lateral=Math.abs(offset.x*segment.z-offset.z*segment.x)/length;
        return along>=0 && along<=tolerance*2 && lateral<=tolerance;
    }

    private boolean yieldForTraffic(VehicleEntity vehicle) {
        if (trafficAhead != null && (!trafficAhead.isAlive() || trafficAhead.isWreck()
                || trafficAhead.distanceToSqr(vehicle) > (trafficExit == null ? 144 : 324))) clearTraffic();
        if (trafficExit == null && clock % 5 == 0 && vehicle.getFirstPassenger() instanceof CombatBot self) {
            var forward = Vec3.directionFromRotation(0, vehicle.getYRot());
            var right = new Vec3(forward.z, 0, -forward.x);
            var origin = vehicle.position();
            var center = origin.add(forward.scale(4));
            VehicleEntity closest = null;
            double longitudinal = Double.POSITIVE_INFINITY;
            for (var v : vehicle.level().getEntitiesOfClass(VehicleEntity.class,
                    new net.minecraft.world.phys.AABB(center, center).inflate(4, 2, 4), v ->
                            v != vehicle && !v.isWreck() && v.getFirstPassenger() instanceof CombatBot driver
                            && self.isAlliedTo(driver))) {
                var offset = v.position().subtract(origin);
                double lead = offset.dot(forward);
                if (lead <= 0 || lead > 8 || lead >= longitudinal
                        || Math.abs(offset.dot(right)) > (bodyWidth(vehicle) + bodyWidth(v)) * .5 + .35) continue;
                closest = v;
                longitudinal = lead;
            }
            if (closest != null && closest != trafficAhead) {
                clearTraffic();
                trafficAhead = closest;
                trafficSince = clock;
            }
        }
        if (trafficAhead == null || trafficAhead.getDeltaMovement().horizontalDistance() < TRAFFIC_STOPPED
                || clock - trafficSince >= TRAFFIC_WAIT) return false;
        var forward = Vec3.directionFromRotation(0, vehicle.getYRot());
        boolean sameDirection = forward.dot(Vec3.directionFromRotation(0, trafficAhead.getYRot())) > .5;
        return (sameDirection || vehicle.getId() > trafficAhead.getId())
                && trafficAhead.position().subtract(vehicle.position()).dot(forward) > 0
                && !clearsTraffic(vehicle, vehicle.getYRot(), 8);
    }

    private void clearTraffic() {
        trafficAhead = null;
        trafficEntry = trafficExit = trafficAxis = null;
    }

    private Vec3 passTraffic(VehicleEntity vehicle, Vec3 objective) {
        if (trafficAhead == null) return null;
        var from = vehicle.position();
        if (trafficExit == null) {
            if (trafficAhead.getDeltaMovement().horizontalDistance() >= TRAFFIC_STOPPED) return null;
            var approach = objective.subtract(from).multiply(1, 0, 1);
            if (approach.horizontalDistanceSqr() < 1
                    || clearsTraffic(vehicle, Math.toDegrees(Math.atan2(-approach.x, approach.z)),
                            Math.min(12, approach.horizontalDistance()))) return null;
            var forward = Vec3.directionFromRotation(0, vehicle.getYRot());
            var right = new Vec3(forward.z, 0, -forward.x);
            var box = trafficAhead.getBoundingBox();
            double hx = (box.maxX - box.minX) * .5, hz = (box.maxZ - box.minZ) * .5;
            double nose = Math.max(bodyWidth(vehicle) * .5, vehicle.getCollisionOBBInfo() == null
                    ? vehicle.getBbWidth() * .5 : vehicle.getCollisionOBBInfo().getSize().z);
            double clearance = hx * Math.abs(right.x) + hz * Math.abs(right.z) + bodyWidth(vehicle) * .5 + TRAFFIC_MARGIN;
            double length = hx * Math.abs(forward.x) + hz * Math.abs(forward.z) + nose + TRAFFIC_MARGIN;
            var center = new Vec3(box.getCenter().x, from.y, box.getCenter().z);
            double distance = Double.POSITIVE_INFINITY;
            for (int side : new int[]{1, -1}) {
                var lane = center.add(right.scale(side * clearance));
                var entry = lane.subtract(forward.scale(length));
                var exit = lane.add(forward.scale(length));
                var into = entry.subtract(from);
                double squared = into.horizontalDistanceSqr();
                if (squared >= distance || !corridor(vehicle, from, Math.toDegrees(Math.atan2(-into.x, into.z)), Math.sqrt(squared))
                        || !corridor(vehicle, entry, vehicle.getYRot(), length * 2)) continue;
                trafficEntry = entry;
                trafficExit = exit;
                trafficAxis = forward;
                distance = squared;
            }
        }
        if (trafficExit == null) return null;
        if (from.subtract(trafficExit).dot(trafficAxis) >= -.65) {
            clearTraffic();
            route = java.util.List.of();
            waypoint = 0;
            retry = clock;
            return null;
        }
        if (trafficEntry != null && from.subtract(trafficEntry).horizontalDistanceSqr() <= 1.35 * 1.35)
            trafficEntry = null;
        return trafficEntry == null ? trafficExit : trafficEntry;
    }

    private boolean clearWithTraffic(VehicleEntity vehicle, double yaw, double distance) {
        return clearsTraffic(vehicle, yaw, distance) && clear(vehicle, yaw, distance);
    }

    private boolean clearsTraffic(VehicleEntity vehicle, double yaw, double distance) {
        if (trafficAhead == null) return true;
        var from = vehicle.position();
        var box = trafficAhead.getBoundingBox().inflate(bodyWidth(vehicle) * .5 + .20, 0, bodyWidth(vehicle) * .5 + .20);
        if (box.maxY <= from.y || box.minY >= vehicle.getBoundingBox().maxY) return true;
        var forward = Vec3.directionFromRotation(0, (float) yaw);
        // Trace a horizontal swept width without adding dynamic entity checks to each A* edge.
        var start = new Vec3(from.x, box.getCenter().y, from.z);
        if (box.contains(start)) return forward.dot(trafficAhead.position().subtract(from)) <= 0;
        return box.clip(start, start.add(forward.scale(distance))).isEmpty();
    }

    private double steeringHeading(VehicleEntity vehicle, double wanted, double distance) {
        for (int offset : OFFSETS) {
            int candidate = turnSide < 0 ? -offset : offset;
            if (clearWithTraffic(vehicle, wanted + candidate, distance)) {
                if (candidate == 0) turnSide = 0;
                else turnSide = Integer.signum(candidate);
                return wanted + candidate;
            }
        }
        return Double.NaN;
    }

    static double steeringCorrection(double turn, double yawRate, boolean reverse) {
        double correction = turn - yawRate * 7;
        return reverse ? -correction : correction;
    }

    static double approachSpeed(double distance) {
        double remaining = Math.max(0, distance - 5.5);
        // Reserve six ticks for engine response before spending the available braking distance.
        return Math.min(.65, Math.max(0, Math.sqrt(.108 * .108 + .036 * remaining) - .108));
    }

    private void halt(VehicleEntity vehicle) {
        inputs = vehicle.getVehicleType() == VehicleType.BOAT ? 0 : BRAKE;
        stop(vehicle);
    }

    static void stop(VehicleEntity vehicle) {
        vehicle.processInput((short) (vehicle.getVehicleType() == VehicleType.BOAT ? 0 : BRAKE));
    }

    private void drive(VehicleEntity vehicle, double turn, boolean reverse, boolean throttle) {
        int keys = 0;
        if (vehicle.getVehicleType() == VehicleType.TANK) {
            float adjustment = (float) Mth.clamp(turn * 0.22, -4.5, 4.5);
            vehicle.setYRot(vehicle.getYRot() + adjustment);
            vehicle.setDeltaRot(vehicle.getDeltaRot() * 0.55f);
        } else {
            double steering = steeringCorrection(turn, yawRate, reverse);
            keys = steering < -1.5 ? LEFT : steering > 1.5 ? RIGHT : 0;
        }
        double speed = vehicle.getDeltaMovement().horizontalDistance();
        double turningLimit = Math.max(.15, .65 * (1 - Math.max(0, Math.min(110, Math.abs(turn)) - 30) / 110));
        double limit = Math.min(speedLimit, reverse ? Math.min(.2, turningLimit) : turningLimit);
        double along = vehicle.getDeltaMovement().dot(Vec3.directionFromRotation(0, vehicle.getYRot()));
        boolean changingDirection = reverse ? along > .04 : along < -.04;
        if (speed > limit + .12 || changingDirection) {
            // Steering while using SBW's brake engages drift. Brake in a straight line first.
            keys = vehicle.getVehicleType() == VehicleType.BOAT ? (along > 0 ? BACK : FORWARD) : BRAKE;
        } else if (throttle && speed < limit && !changingDirection) {
            keys |= reverse ? BACK : FORWARD;
        }
        inputs = keys;
        vehicle.processInput((short) keys);
    }

    static boolean clear(VehicleEntity vehicle, double yaw, double distance) {
        return corridor(vehicle,vehicle.position(),yaw,distance);
    }

    static Vec3 surface(VehicleEntity vehicle,Vec3 point) {
        return surface(vehicle,point,true,vehicle.getYRot());
    }
    static Vec3 surface(VehicleEntity vehicle,Vec3 point,double yaw) {
        return surface(vehicle,point,true,yaw);
    }

    static double bodyWidth(VehicleEntity vehicle) {
        var info=vehicle.getCollisionOBBInfo();
        return info==null?vehicle.getBbWidth():info.getSize().x*2;
    }

    static boolean bodyClear(VehicleEntity vehicle,Vec3 point,double yaw) {
        var info=vehicle.getCollisionOBBInfo();
        if(info==null)return !vehicle.level().getBlockCollisions(vehicle,
                vehicle.getBoundingBox().move(point.subtract(vehicle.position())).deflate(.05)).iterator().hasNext();
        var rotation=new org.joml.Quaterniond().rotationY(-yaw*Math.PI/180);
        var offset=rotation.transform(new org.joml.Vector3d(info.getPosition().x,info.getPosition().y,info.getPosition().z));
        var size=info.getSize();
        var obb=new com.atsuishio.superbwarfare.tools.OBB(
                new org.joml.Vector3d(point.x+offset.x,point.y+offset.y+.05,point.z+offset.z),
                new org.joml.Vector3d(Math.max(.1,size.x-.04),Math.max(.1,size.y-.04),Math.max(.1,size.z-.04)),
                rotation,info.getPart());
        var bounds=com.atsuishio.superbwarfare.tools.OBB.getWorldAABB(obb);
        var blockingColumns=new java.util.HashSet<Long>();
        double lateralMin=Double.POSITIVE_INFINITY,lateralMax=Double.NEGATIVE_INFINITY;
        var right=Vec3.directionFromRotation(0,(float)yaw+90);
        for(var block:BlockPos.betweenClosed(BlockPos.containing(bounds.minX,bounds.minY,bounds.minZ),
                BlockPos.containing(bounds.maxX,bounds.maxY,bounds.maxZ))) {
            if(!vehicle.level().hasChunkAt(block))return false;
            var shape=vehicle.level().getBlockState(block).getCollisionShape(vehicle.level(),block);
            for(var box:shape.toAabbs()) {
                var worldBox=box.move(block);
                // SBW can lift the chassis over low steps before its center reaches them.
                if ((vehicle.level().getBlockState(block).is(net.minecraft.tags.BlockTags.LOGS)
                        || vehicle.level().getBlockState(block).is(net.minecraft.tags.BlockTags.LEAVES))
                        && com.atsuishio.superbwarfare.tools.OBB.isColliding(obb,worldBox)) return false;
                if (worldBox.maxY > point.y + 1.25 && !vehicle.level().getBlockState(block).is(net.minecraft.tags.BlockTags.DIRT)
                        && com.atsuishio.superbwarfare.tools.OBB.isColliding(obb,worldBox)
                        && !vehicle.level().getBlockState(block.below()).getCollisionShape(vehicle.level(), block.below()).isEmpty()) {
                    return false;
                }
                if(worldBox.maxY<=point.y+Math.max(vehicle.maxUpStep(),4)+.01) {
                    if(worldBox.maxY<=point.y+vehicle.maxUpStep()+.01)continue;
                    if(!com.atsuishio.superbwarfare.tools.OBB.isColliding(obb,worldBox))continue;
                    blockingColumns.add(BlockPos.asLong(block.getX(),0,block.getZ()));
                    double lateral=Vec3.atCenterOf(block).subtract(point).dot(right);
                    lateralMin=Math.min(lateralMin,lateral);lateralMax=Math.max(lateralMax,lateral);
                    continue;
                }
                if(com.atsuishio.superbwarfare.tools.OBB.isColliding(obb,worldBox))return false;
            }
        }
        return blockingColumns.isEmpty() || blockingColumns.size()<=2
                || lateralMax-lateralMin < bodyWidth(vehicle)*.55;
    }

    private static boolean supportAhead(VehicleEntity vehicle,double yaw,double distance) {
        var forward=Vec3.directionFromRotation(0,(float)yaw);
        Vec3 previous=vehicle.position();
        for(double step=1;step<=Math.max(3,distance);step++) {
            var point=vehicle.position().add(forward.scale(step));
            previous=surface(vehicle,new Vec3(point.x,previous.y,point.z),false,yaw);
            if(previous==null)return false;
        }
        return true;
    }

    private static Vec3 surface(VehicleEntity vehicle,Vec3 point,boolean checkBody,double yaw) {
        var level=vehicle.level();
        var column=BlockPos.containing(point);
        if(!level.hasChunkAt(column) || !level.getWorldBorder().isWithinBounds(column))return null;
        boolean boat=vehicle.getVehicleType()==VehicleType.BOAT;
        for(int dy=(int)Math.ceil(Math.max(4,vehicle.maxUpStep()));dy>=-5;dy--) {
            var floor=column.offset(0,dy-1,0);
            if(boat) {
                if(level.getFluidState(floor).is(FluidTags.WATER)) {
                    if(!level.getBlockState(floor.above()).getCollisionShape(level,floor.above()).isEmpty())continue;
                    var spot=new Vec3(point.x,floor.getY()+1,point.z);
                    if(checkBody && !bodyClear(vehicle,spot,yaw))continue;
                    return spot;
                }
                continue;
            }
            if(!level.getFluidState(floor).isEmpty())continue;
            var shape=level.getBlockState(floor).getCollisionShape(level,floor);
            if(shape.isEmpty())continue;
            double y=floor.getY()+shape.max(net.minecraft.core.Direction.Axis.Y);
            var feet=BlockPos.containing(point.x,y+.05,point.z);
            if(!level.getFluidState(feet).isEmpty())continue;
            var footShape=level.getBlockState(feet).getCollisionShape(level,feet);
            if(!footShape.isEmpty() && feet.getY()+footShape.max(net.minecraft.core.Direction.Axis.Y)>y+.06)continue;
            if(y-point.y>Math.max(4,vehicle.maxUpStep())+.25 || point.y-y>4)continue;
            if (y - point.y > 1.25 && !level.getBlockState(floor).is(net.minecraft.tags.BlockTags.DIRT)) continue;
            if(y-point.y>vehicle.maxUpStep()+.25) {
                int broad=0;
                for(var direction:net.minecraft.core.Direction.Plane.HORIZONTAL) {
                    var adjacent=floor.relative(direction);
                    if(!level.hasChunkAt(adjacent))continue;
                    if(!level.getBlockState(adjacent).getCollisionShape(level,adjacent).isEmpty())broad++;
                }
                if(broad>=3)continue;
            }
            if(checkBody && !bodyClear(vehicle,new Vec3(point.x,y,point.z),yaw))continue;
            return new Vec3(point.x,y,point.z);
        }
        return null;
    }

    static boolean corridor(VehicleEntity vehicle,Vec3 from,double yaw,double distance) {
        Vec3 forward=Vec3.directionFromRotation(0,(float)yaw);
        Vec3 side=new Vec3(forward.z,0,-forward.x).scale(bodyWidth(vehicle)*.4);
        Vec3 previous=from;
        for(double step=Math.min(1,distance);step<=distance+.01;step=Math.min(distance,step+1)) {
            var center=from.add(forward.scale(step));
            center=new Vec3(center.x,previous.y,center.z);
            Vec3 ground=surface(vehicle,center,true,yaw);
            if(ground==null)return false;
            int supported=0;
            for(int lane:new int[]{-1,1}) {
                var edge=surface(vehicle,center.add(side.scale(lane)),false,yaw);
                if(edge!=null && Math.abs(edge.y-ground.y)<=4)supported++;
            }
            if(supported==0)return false;
            previous=ground;
            if(step>=distance)break;
        }
        return true;
    }
    private static void pushBoatOffShore(VehicleEntity boat, double yaw) {
        Vec3 backwards = Vec3.directionFromRotation(0, (float) yaw).scale(-.12);
        if (boat.level().noCollision(boat, boat.getBoundingBox().move(backwards))) {
            var motion = boat.getDeltaMovement();
            boat.setDeltaMovement(backwards.x, motion.y, backwards.z);
        }
    }

    void reset() { blockedAt = null; clearTraffic(); speedLimit = .65; stuck = reverseTicks = turnSide = 0; route=java.util.List.of();goal=null;progress=null;retry=0;recovery=0;climbUntil=0;nextClimb=0; }
}
