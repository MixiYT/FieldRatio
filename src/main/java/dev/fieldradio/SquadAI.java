package dev.fieldradio;

import java.util.Comparator;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

final class SquadAI {
    private BlockPos shelter, anchor;
    private net.minecraft.world.level.pathfinder.Path shelterPath;
    private int reconsider, fallbackUntil;
    private Vec3 rally;
    private int advanceUntil;
    private Vec3 advance;
    private LivingEntity objective;
    private Vec3 behind;
    private Vec3 pursuit;
    private int pursuitUntil, nextPursuit;

    boolean pursue(CombatBot bot, boolean visible) {
        if (visible || !RadioConfig.SQUADS.get() || !pursuitAllowed(bot)) {
            pursuit = null;
            return false;
        }
        if (bot.tickCount >= nextPursuit && known != null && bot.tickCount < seenUntil
                && CombatBot.hostile(bot, known)) {
            nextPursuit = bot.tickCount + 240;
            var peers = bot.level().getEntitiesOfClass(CombatBot.class, bot.getBoundingBox().inflate(20),
                    b -> b.isAlive() && bot.sameUnit(b) && linked(bot, b) && pursuitAllowed(b)
                            && b.loadedRounds() >= 4 && b.getHealth() >= b.getMaxHealth() * .6);
            peers.sort(Comparator.comparingInt(CombatBot::getId));
            if (peers.size() >= 3 && peers.getFirst() == bot) {
                double enemy = peers.stream()
                        .map(b -> b.squad.known != null && b.tickCount < b.squad.seenUntil
                                && b.squad.known.isAlive() && CombatBot.hostile(bot, b.squad.known) ? b.squad.known : null)
                        .filter(java.util.Objects::nonNull).distinct()
                        .mapToDouble(SquadAI::enemyStrength).sum() + 8;
                if (peers.stream().mapToDouble(SquadAI::strength).sum() >= enemy * 1.3) {
                    for (int i = 0; i < peers.size() / 2; i++) {
                        var member = peers.get(i);
                        var goal = lastGround;
                        var path = member.getNavigation().createPath(goal, 1);
                        if (path == null || !path.canReach()) { continue; }
                        member.squad.pursuit = Vec3.atBottomCenterOf(goal);
                        member.squad.pursuitUntil = member.tickCount + 160;
                        member.squad.nextPursuit = member.tickCount + 240;
                    }
                }
            }
        }
        if (pursuit == null || bot.tickCount >= pursuitUntil || bot.distanceToSqr(pursuit) < 3) {
            pursuit = null;
            return false;
        }
        bot.activity("scouting");
        if (bot.tickCount % 8 == 0) bot.getNavigation().moveTo(pursuit.x, pursuit.y, pursuit.z, 1.12);
        return true;
    }

    private static boolean pursuitAllowed(CombatBot bot) {
        return !bot.isPassenger() && bot.artillery == null && !bot.orders().returnFire()
                && bot.orders().personal() == BotOrders.Personal.GROUP
                && bot.orders().route() == BotOrders.Route.FREE;
    }

    static double strength(CombatBot bot) {
        int gear = switch (bot.carryStyle()) {
            case SUPPORT -> 5;
            case RIFLE, SNIPER, LAUNCHER -> 4;
            case SHOTGUN, SMG -> 3;
            case PISTOL -> 1;
        };
        return (bot.loadedRounds() <= 0 ? 0 : gear) + bot.getArmorValue() * .15
                + 4 * bot.getHealth() / bot.getMaxHealth();
    }

    static double enemyStrength(net.minecraft.world.entity.LivingEntity entity) {
        if(entity instanceof CombatBot bot)return strength(bot);
        double weapon=entity.getMainHandItem().isEmpty()?1:4;
        if(entity instanceof net.minecraft.world.entity.player.Player player) {
            var stack=player.getMainHandItem();
            if(stack.getItem() instanceof com.atsuishio.superbwarfare.item.gun.GunItem)
                weapon=6;
            else if(net.neoforged.fml.ModList.get().isLoaded("tacz") && TaczSupport.supports(stack))weapon=6;
        }
        return weapon+entity.getArmorValue()*.15+4*entity.getHealth()/Math.max(1,entity.getMaxHealth());
    }

    boolean defending(CombatBot bot) {
        return shelter != null && bot.getTarget() != null && bot.orders().route() == BotOrders.Route.HOLD
                && bot.orders().personal() == BotOrders.Personal.GROUP
                && java.util.Objects.equals(anchor, bot.orders().destination()) && RadioConfig.SQUADS.get()
                && bot.tickCount <= reconsider && (bot.orders().mission == null
                ? shelter.closerThan(anchor, RadioConfig.DEFENSE_RADIUS.get() + .1) : bot.orders().inside(shelter));
    }

    private void coordinate(CombatBot bot, Vec3 point, java.util.List<CombatBot> peers) {
        if (bot.orders().returnFire() || bot.getTarget() == null || !bot.hasLineOfSight(bot.getTarget())) return;
        var group = new java.util.ArrayList<>(peers);
        group.removeIf(b -> b.orders().returnFire() || b.getTarget() != bot.getTarget()
                || !b.hasLineOfSight(bot.getTarget()) || !linked(bot, b));
        if (group.size() < 2) return;
        group.sort(java.util.Comparator.comparingInt(b -> b.carryStyle().distance));
        var forward = point.subtract(bot.position()).multiply(1, 0, 1).normalize();
        for (int i = 0; i < group.size(); i++) {
            var b = group.get(i);
            int range = b.orders().combatDistance > 0 ? b.orders().combatDistance : b.carryStyle().distance;
            var slot = Formation.LINE.slot(BlockPos.containing(point.subtract(forward.scale(range))),
                    forward, i, group.size(), 2.5);
            if (!bot.level().hasChunkAt(slot) || !bot.level().getWorldBorder().isWithinBounds(slot)) continue;
            b.squad.advance = Vec3.atBottomCenterOf(slot.atY(b.getBlockY()));
            b.squad.advanceUntil = b.tickCount + 48;
            b.squad.objective = bot.getTarget();
        }
    }
    private LivingEntity known;
    private BotPerception.Observation lastSighting;
    private Vec3 lastPoint;
    private BlockPos lastGround;
    private int seenUntil;
    private int searchUntil;
    boolean fresh(CombatBot bot) { return bot.tickCount < seenUntil + 28; }

    boolean hasMemory(CombatBot bot, LivingEntity target) {
        return known == target && bot.tickCount < searchUntil;
    }

    boolean searchContact(CombatBot bot, boolean ordered) {
        if (known == null || lastGround == null || bot.tickCount >= searchUntil
                || !CombatBot.hostile(bot, known) || bot.orders().returnFire()
                || bot.orders().personal() != BotOrders.Personal.GROUP || ordered
                || bot.orders().route() != BotOrders.Route.FREE) return false;
        if (bot.distanceToSqr(Vec3.atCenterOf(lastGround)) < 9) {
            searchUntil = 0;
            seenUntil = 0;
            bot.hearing.remember(bot, lastSighting);
            bot.getNavigation().stop();
            return false;
        }
        var peers = bot.level().getEntitiesOfClass(CombatBot.class, bot.getBoundingBox().inflate(24),
                b -> b.isAlive() && bot.sameUnit(b) && linked(bot,b) && b.loadedRounds() > 0
                        && b.orders().route() == BotOrders.Route.FREE);
        peers.sort(Comparator.comparingInt(CombatBot::getId));
        if (peers.isEmpty()) return false;
        int index = peers.indexOf(bot);
        if (index < 0) return false;
        if (peers.size() > 1 && index % 2 != (bot.level().getGameTime() / 80) % 2) {
            bot.getNavigation().stop();
            bot.activity("covering");
            return true;
        }
        bot.activity("scouting");
        if (bot.tickCount % 20 == 0) bot.getNavigation().moveTo(lastGround.getX()+.5, lastGround.getY(), lastGround.getZ()+.5, 1.05);
        return true;
    }

    static boolean linked(CombatBot a, CombatBot b) {
        double d = a.distanceToSqr(b);
        int range = RadioConfig.RADIO_RANGE.get();
        return d <= range * range && !a.orders().stealth && !b.orders().stealth
                || d <= 32 * 32 && a.hasLineOfSight(b);
    }

    void observe(CombatBot bot, LivingEntity target) {
        known = target;
        lastPoint = target.getEyePosition();
        lastGround = BlockPos.containing(target.getX(), target.getBoundingBox().minY, target.getZ());
        lastSighting = BotPerception.Observation.at(bot, BotPerception.Sense.SIGHT, lastGround,
                RadioConfig.MEMORY.get() * 20 + 128, 1);
        seenUntil = bot.tickCount + 32;
        searchUntil = bot.tickCount + RadioConfig.MEMORY.get() * 20;
        if (bot.tickCount % 40 == 0 && !bot.orders().returnFire()) Operations.requestSupport(bot, target);
    }

    LivingEntity remembered(CombatBot bot) {
        if (known == null || bot.tickCount >= seenUntil || !CombatBot.hostile(bot, known)
                || !bot.orders().canEngage(bot, known) || bot.orders().returnFire()) return null;
        return known;
    }

    Vec3 point(LivingEntity target) { return target == known ? lastPoint : null; }

    static Vec3 raisedMuzzle(CombatBot bot, Vec3 aim) {
        var eye = bot.getEyePosition();
        if (BotVehicle.visible(bot,eye,aim)) return null;
        var direction = aim.subtract(eye).multiply(1,0,1).normalize();
        var side = new Vec3(direction.z,0,-direction.x);
        for (var offset : new Vec3[]{side.scale(.8),side.scale(-.8),new Vec3(0,.65,0)}) {
            var muzzle = eye.add(offset);
            if (BotVehicle.visible(bot,eye,muzzle) && BotVehicle.visible(bot,muzzle,aim)) return muzzle;
        }
        return null;
    }

    static boolean firingSpot(CombatBot bot, BlockPos p, Vec3 point) {
        var level = bot.level();
        if (!level.hasChunkAt(p) || !level.getWorldBorder().isWithinBounds(p)
                || !level.getBlockState(p.below()).isSolidRender(level, p.below())
                || !level.getFluidState(p).isEmpty()
                || !level.noCollision(bot, new AABB(p.getX()+.2, p.getY(), p.getZ()+.2,
                        p.getX()+.8, p.getY()+1.85, p.getZ()+.8))) return false;
        var base = Vec3.atBottomCenterOf(p);
        return BotVehicle.visible(bot, base.add(0, 1.55, 0), point)
                && (!BotVehicle.visible(bot, base.add(0, .45, 0), point) || DefenseSurvey.roof(level, p));
    }

    private static final java.util.Map<net.minecraft.world.level.Level,SearchBudget> budgets=new java.util.WeakHashMap<>();
    static final class SearchBudget {
        private final java.util.LinkedHashMap<java.util.UUID, Long> waiting = new java.util.LinkedHashMap<>();
        long tick=-1, pruneTick=-1;

        boolean acquire(long now, boolean priority, java.util.UUID id) {
            if (now != tick) { tick = now; used = urgent = 0; }
            if (pruneTick != now) {
                pruneTick = now;
                waiting.values().removeIf(last -> now - last > 16);
            }
            boolean queued = waiting.containsKey(id);
            boolean granted = queued ? acquire(now, priority) : acquireNew(now, priority);
            if (granted) {
                waiting.remove(id);
                return true;
            }
            waiting.put(id, now);
            return false;
        }

        private boolean acquireNew(long now, boolean priority) {
            if (now != tick) { tick = now; used = urgent = 0; }
            int cap = waiting.isEmpty() ? 6 : 4;
            if (used < cap) { used++; return true; }
            if (priority && urgent < 3) { urgent++; return true; }
            return false;
        }

        int used,urgent;
        boolean acquire(long now,boolean priority) {
            if(now!=tick){tick=now;used=urgent=0;}
            if(used<6){used++;return true;}
            if(priority && urgent<3){urgent++;return true;}
            return false;
        }
    }

    private record CoverCandidate(BlockPos position, double score) {}

    private net.minecraft.world.level.pathfinder.Path search(CombatBot bot, Vec3 point, BlockPos center, int radius, boolean reload) {
        var candidates = new java.util.ArrayList<CoverCandidate>();
        var sampled = new java.util.HashSet<BlockPos>();
        int reach = RadioConfig.COVER_RADIUS.get();
        for (int i = 0; i < 144; i++) {
            var p = i == 0 ? bot.blockPosition() : bot.blockPosition().offset(
                    bot.getRandom().nextInt(reach*2+1)-reach, bot.getRandom().nextInt(7)-3, bot.getRandom().nextInt(reach*2+1)-reach);
            if (!p.closerThan(center, radius + .1) || !sampled.add(p)) continue;
            if (reload) {
                var level = bot.level();
                if (!level.hasChunkAt(p) || !level.getWorldBorder().isWithinBounds(p)
                        || !level.getBlockState(p.below()).isSolidRender(level, p.below())
                        || !level.getFluidState(p).isEmpty()
                        || !level.noCollision(bot, new AABB(p.getX() + .2, p.getY(), p.getZ() + .2,
                                p.getX() + .8, p.getY() + 1.85, p.getZ() + .8))
                        || BotVehicle.visible(bot, Vec3.atBottomCenterOf(p).add(0, .65, 0), point)) continue;
            } else if (!firingSpot(bot, p, point)) continue;
            int protectedSamples = 0;
            for (double offset : new double[]{-.3, 0, .3})
                if (!BotVehicle.visible(bot, Vec3.atBottomCenterOf(p).add(offset,.65,0), point)) protectedSamples++;
            long crowd = bot.level().getEntitiesOfClass(CombatBot.class, new AABB(p).inflate(1.5),
                    ally -> ally != bot && bot.isAlliedTo(ally)).size();
            double score = p.distToCenterSqr(bot.position()) * .3
                    + (bot.level().canSeeSky(p.above()) ? 18 : 0) - protectedSamples * 8 + crowd * 30 + bot.service.penalty(p, bot.level().getGameTime());
            candidates.add(new CoverCandidate(p, score));
        }
        candidates.sort(Comparator.comparingDouble(CoverCandidate::score));
        for (int i = 0; i < Math.min(candidates.size(), 4); i++) {
            var path = bot.getNavigation().createPath(candidates.get(i).position(), 0);
            if (path != null && path.canReach()) return path;
        }
        return null;
    }

    private BlockPos reloadShelter;
    private double reloadDistance;
    private int reloadProgress, reloadRetry;
    private boolean seekingReloadCover;

    void reloadCover(CombatBot bot) {
        seekingReloadCover = RadioConfig.SQUADS.get() && bot.orders().route() == BotOrders.Route.FREE
                && bot.orders().personal() == BotOrders.Personal.GROUP;
        reloadShelter = null;
        reloadRetry = bot.tickCount;
        continueReloadCover(bot);
    }

    boolean continueReloadCover(CombatBot bot) {
        if (!seekingReloadCover || bot.orders().route() != BotOrders.Route.FREE || bot.isPassenger()) return false;
        Vec3 point = bot.knownPosition(bot.getTarget());
        if (reloadShelter != null) {
            double distance = reloadShelter.distToCenterSqr(bot.position());
            boolean sheltered = point == null || !BotVehicle.visible(bot, bot.position().add(0, .65, 0), point);
            if (distance < 3 && sheltered) {
                bot.getNavigation().stop();
                bot.duckUnderFire();
                return true;
            }
            if (distance + .3 < reloadDistance) {
                reloadDistance = distance;
                reloadProgress = bot.tickCount;
            }
            if (distance >= 3 && !bot.getNavigation().isDone() && bot.tickCount - reloadProgress < 14) return true;
            reloadShelter = null;
        }
        if (point == null || bot.tickCount < reloadRetry) return false;
        if (!budget(bot).acquire(bot.level().getGameTime(), true, bot.getUUID())) return false;
        reloadRetry = bot.tickCount + 12;
        var path = search(bot, point, bot.blockPosition(), 8, true);
        if (path == null || !bot.getNavigation().moveTo(path, 1.12)) return false;
        reloadShelter = path.getTarget();
        reloadDistance = reloadShelter.distToCenterSqr(bot.position());
        reloadProgress = bot.tickCount;
        return true;
    }

    static SearchBudget budget(CombatBot bot) {
        return budgets.computeIfAbsent(bot.level(), level -> new SearchBudget());
    }

    boolean move(CombatBot bot, Vec3 point, boolean ordered) {
        var orders = bot.orders();
        if (orders.mission != null && orders.mission != BotOrders.Action.DEFEND) return false;
        if (orders.personal() != BotOrders.Personal.GROUP) return false;
        boolean hold = orders.route() == BotOrders.Route.HOLD && orders.destination() != null;
        if (ordered && !hold) return false;
        if (!hold && bot.tickCount < fallbackUntil) {
            bot.getNavigation().moveTo(rally.x, rally.y, rally.z, 1.18);
            return true;
        }
        if (bot.tickCount >= reconsider || !java.util.Objects.equals(anchor, orders.destination())) {
            if (!budget(bot).acquire(bot.level().getGameTime(),
                    bot.getLastHurtByMob() != null && bot.tickCount - bot.getLastHurtByMobTimestamp() < 40, bot.getUUID())) {
                reconsider=bot.tickCount+1;
                return false;
            }
            reconsider = bot.tickCount + 48;
            anchor = orders.destination();
            var peers = bot.level().getEntitiesOfClass(CombatBot.class, bot.getBoundingBox().inflate(16),
                    b -> b.isAlive() && !b.isPassenger() && bot.sameUnit(b) && linked(bot, b)
                            && b.orders().personal() == BotOrders.Personal.GROUP && b.orders().route() == BotOrders.Route.FREE);
            if (!hold && peers.size() >= 2 && peers.stream().filter(b -> b.getHealth() < b.getMaxHealth() * .4).count() * 2 >= peers.size()) {
                var dest = bot.position().add(bot.position().subtract(point).multiply(1,0,1).normalize().scale(9));
                for (var b : peers) {
                    b.squad.rally = dest;
                    b.squad.fallbackUntil = b.tickCount + 80;
                }
                return true;
            }
            if (!hold && bot.tickCount >= advanceUntil) coordinate(bot, point, peers);
            behind = null;
            if (!hold && (bot.getHealth() < bot.getMaxHealth() * .6 || bot.carryStyle() == CombatBot.Style.PISTOL
                    || bot.carryStyle() == CombatBot.Style.SMG || bot.loadedRounds() <= 0)) {
                var strong = peers.stream().filter(b -> b != bot && b.distanceToSqr(point) < bot.distanceToSqr(point)
                        && strength(b) > strength(bot) + 1 && bot.hasLineOfSight(b))
                        .max(Comparator.comparingDouble(SquadAI::strength)).orElse(null);
                if (strong != null) {
                    var away = strong.position().subtract(point).multiply(1, 0, 1).normalize();
                    double side = bot.getId() % 2 == 0 ? 1.6 : -1.6;
                    behind = strong.position().add(away.scale(3)).add(-away.z * side, 0, away.x * side);
                }
            }
            shelterPath = orders.mission == BotOrders.Action.DEFEND
                    ? search(bot, point, orders.center, orders.radius, false)
                    : search(bot, point, hold ? anchor : bot.blockPosition(), hold ? RadioConfig.DEFENSE_RADIUS.get() : 9, false);
            if (!hold && peers.size() >= 2 && bot.distanceToSqr(point) > 24 * 24
                    && bot.carryStyle().distance < 20) shelterPath = null;
            shelter = shelterPath == null ? null : shelterPath.getTarget();
        }
        if (shelter == null && !hold && behind != null) {
            if (bot.distanceToSqr(behind) <= 2) bot.getNavigation().stop();
            else return bot.getNavigation().moveTo(behind.x, behind.y, behind.z, 1.1);
            return true;
        }
        if (shelter == null && !hold && bot.tickCount < advanceUntil && bot.getTarget() == objective
                && !orders.returnFire() && objective != null && bot.hasLineOfSight(objective)) {
            if (bot.distanceToSqr(advance) < 3) bot.getNavigation().stop();
            else return bot.getNavigation().moveTo(advance.x, advance.y, advance.z, 1.12);
            return true;
        }
        if (shelter == null) return false;
        if (shelter.distToCenterSqr(bot.position()) > 1) {
            if (bot.getNavigation().getPath() != shelterPath && shelterPath != null && !shelterPath.isDone())
                bot.getNavigation().moveTo(shelterPath, 1.12);
        } else bot.getNavigation().stop();
        return true;
    }

    static void dig(CombatBot bot) {
        dig(bot, false);
    }

    static void dig(CombatBot bot, boolean automatic) {
        if (!RadioConfig.EARTHWORKS.get() || !automatic && bot.orders().route() != BotOrders.Route.HOLD
                || bot.orders().personal() != BotOrders.Personal.GROUP || !bot.onGround()
                || bot.orders().destination() == null || !(automatic ? bot.orders().inside(bot.blockPosition()) : bot.blockPosition().equals(bot.orders().destination()))
                || !(bot.level() instanceof ServerLevel level) || !level.getGameRules().getBoolean(GameRules.RULE_MOBGRIEFING)
                || !net.neoforged.neoforge.event.EventHooks.canEntityGrief(level, bot)) return;
        var p = bot.blockPosition();
        var front = bot.orders().workFacing == null ? bot.getDirection() : bot.orders().workFacing;
        if (bot.orders().mission == BotOrders.Action.FORTIFY || automatic &&
                (RadioConfig.INFINITE_BUILDING.get() || bot.pack.countItem(Blocks.DIRT.asItem()) + bot.pack.countItem(Blocks.COBBLESTONE.asItem()) > 0)) {
            boolean built = false;
            for (int i : new int[]{0, -1, 1}) {
                var at = p.relative(front).relative(front.getClockWise(), i);
                if (!level.hasChunkAt(at) || !level.getWorldBorder().isWithinBounds(at)
                        || CitySupport.flag(level,at) || automatic && !bot.orders().inside(at)
                        || !level.getBlockState(at).isAir() || !level.getBlockState(at.below()).isSolidRender(level, at.below())
                        || !level.getEntities(bot, new AABB(at)).isEmpty()) continue;
                for (int slot = 0; slot < CombatBot.PACK_SIZE; slot++) {
                    var stack = bot.pack.getItem(slot);
                    if(RadioConfig.INFINITE_BUILDING.get()) {
                        if(level.setBlockAndUpdate(at,Blocks.COBBLESTONE.defaultBlockState()))built=true;
                        break;
                    }
                    if (!stack.is(Blocks.DIRT.asItem()) && !stack.is(Blocks.COBBLESTONE.asItem())) continue;
                    var block = net.minecraft.world.level.block.Block.byItem(stack.getItem());
                    if (level.setBlockAndUpdate(at, block.defaultBlockState())) {
                        bot.pack.removeItem(slot, 1);
                        built = true;
                    }
                    break;
                }
            }
            if (built) {
                bot.activity("building");
                if (!automatic) bot.orders().assign(BotOrders.Action.DEFEND, p, p, BotOrders.MIN_RADIUS);
            }
            return;
        }
        trench(bot,front);
    }
    static void assaultTrench(CombatBot bot, Vec3 contact) {
        if (!RadioConfig.EARTHWORKS.get() || !(bot.level() instanceof ServerLevel level)
                || !level.getGameRules().getBoolean(GameRules.RULE_MOBGRIEFING)
                || !net.neoforged.neoforge.event.EventHooks.canEntityGrief(level, bot)) return;
        var axis = contact.subtract(bot.position());
        var front = net.minecraft.core.Direction.getNearest(axis.x, 0, axis.z);
        trench(bot, front, true);
    }

    static void trench(CombatBot bot,net.minecraft.core.Direction front) {
        trench(bot, front, false);
    }

    private static void trench(CombatBot bot, net.minecraft.core.Direction front, boolean assault) {
        if(!(bot.level() instanceof ServerLevel level))return;
        var p=bot.blockPosition();
        int tool = -1;
        for (int i = 0; i < CombatBot.PACK_SIZE; i++) {
            if (bot.pack.getItem(i).is(net.minecraft.tags.ItemTags.SHOVELS)) { tool = i; break; }
        }
        if (tool < 0 && !RadioConfig.INFINITE_BUILDING.get()) return;
        for (int i : new int[]{0, -1, 1}) {
            var floor = p.relative(front.getClockWise(), i).below();
            var wall = floor.relative(front).above();
            if (assault) {
                if (bot.orders().inside(floor) || bot.orders().inside(wall)) continue;
            } else if (bot.orders().mission!=null && bot.orders().mission.area()
                    && (!bot.orders().inside(floor) || !bot.orders().inside(wall))) continue;
            if (!level.hasChunkAt(floor) || !level.getWorldBorder().isWithinBounds(floor)
                    || CitySupport.flag(level, floor) || CitySupport.flag(level, wall)
                    || !level.hasChunkAt(wall) || !level.getWorldBorder().isWithinBounds(wall)
                    || !level.getBlockState(floor).is(Blocks.GRASS_BLOCK) || !level.getBlockState(floor.below()).is(Blocks.DIRT)
                    || !level.getBlockState(wall).isAir() || !level.getBlockState(wall.below()).is(Blocks.GRASS_BLOCK)
                    || !level.getBlockState(floor.above()).isAir() || !level.canSeeSky(wall)
                    || !level.getEntities(bot, new AABB(wall)).isEmpty()) continue;
            if (level.setBlockAndUpdate(floor, Blocks.AIR.defaultBlockState())) {
                bot.activity("building");
                // Keep the central firing slit one block above the trench floor.
                if (!assault || i != 0) level.setBlockAndUpdate(wall, Blocks.DIRT.defaultBlockState());
                if (bot.orders().mission == BotOrders.Action.TRENCH)
                    bot.orders().assign(BotOrders.Action.DEFEND, p, p, BotOrders.MIN_RADIUS);
                if(tool<0)continue;
                var shovel = bot.pack.getItem(tool);
                shovel.hurtAndBreak(1, level, null, item -> {});
                if (shovel.isEmpty()) break;
            }
        }
    }
}
