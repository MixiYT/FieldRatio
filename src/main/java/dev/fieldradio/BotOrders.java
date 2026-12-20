package dev.fieldradio;

import com.atsuishio.superbwarfare.entity.vehicle.base.VehicleEntity;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.LongTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

final class BotOrders {
    // Leave room for the formation and route in a 32 KiB serverbound payload.
    static final int IDS_PER_PACKET = 1900;
    static final int MAX_POINTS = 16, RANGE = 256;

    static List<List<UUID>> batches(java.util.Collection<UUID> selection) {
        return com.google.common.collect.Lists.partition(List.copyOf(selection), IDS_PER_PACKET);
    }
    enum Action { MOVE, HOLD, PATROL, RETURN_FIRE, ENGAGE, BOARD, DISEMBARK, PRONE, STAND,
        TRENCH, FORTIFY, DEFEND, ASSAULT, FLY, LAND, WEAPON_BACK, WEAPON_HANDS, WEAPON_AUTO;
        boolean area() { return this == DEFEND || this == ASSAULT; }
        boolean work() { return this == TRENCH || this == FORTIFY; }
    }
    static final int MIN_RADIUS = 4, MAX_RADIUS = 512;
    enum Duty { HOUSE, FIELD, RESERVE }
    Duty duty=Duty.HOUSE;
    static Duty duty(int tactic,int i,int count) {
        if(tactic==1)return Duty.HOUSE;
        if(tactic==2)return Duty.FIELD;
        if(tactic==3 && i>=Math.max(1,count/2))return Duty.RESERVE;
        return switch(i%4) {case 1 -> Duty.FIELD;case 3 -> Duty.RESERVE;default -> Duty.HOUSE;};
    }
    Action mission;
    BlockPos center;
    net.minecraft.core.Direction workFacing;
    int radius;
    private int clearTicks;

    boolean inside(BlockPos p) {
        return center != null && Math.hypot(p.getX() - center.getX(), p.getZ() - center.getZ()) <= radius;
    }

    void assign(Action task, BlockPos origin, BlockPos slot, int size) {
        clear(task == Action.ASSAULT ? Route.MOVE : Route.HOLD, slot);
        mission = task;
        center = origin;
        radius = Math.clamp(size, MIN_RADIUS, MAX_RADIUS);
    }

    void updateArea(boolean contested) {
        if (mission != Action.ASSAULT || route != Route.HOLD) return;
        clearTicks = contested ? 0 : clearTicks + 1;
        if (clearTicks >= 60) mission = Action.DEFEND;
    }
    enum Stance { FREE, RETURN_FIRE }
    enum Route { FREE, MOVE, HOLD, PATROL, BOARD, DROP_OFF }
    enum Result { APPLIED, DUPLICATE, FULL, SKIPPED }
    enum Personal { GROUP, FOLLOW, STAY }
    private final List<BlockPos> points = new ArrayList<>();
    private Route route = Route.FREE;
    private Stance stance = Stance.FREE;
    private int index;
    private final int[] conditions=new int[MAX_POINTS];
    private int pause;
    void condition(int value) {
        if(!points.isEmpty() && route==Route.MOVE)conditions[points.size()-1]=Math.clamp(value,0,2);
    }
    boolean waiting(CombatBot b) {
        if(route!=Route.MOVE || index>=points.size() || conditions[index]==0)return false;
        if(conditions[index]==1 && (b.getTarget()!=null || b.getLastHurtByMob()!=null && b.tickCount-b.getLastHurtByMobTimestamp()<60)) {
            pause=0;
            return true;
        }
        if(++pause<(conditions[index]==1?60:100))return true;
        conditions[index]=0;
        pause=0;
        return false;
    }
    private UUID vehicle, leader;
    BlockPos supply;
    int combatDistance;
    boolean stealth, escort;
    enum Air { AUTO, FLY, LAND, PARKED }
    Air air = Air.AUTO;
    boolean avoidPost;
    private Personal personal = Personal.GROUP;
    private static final int FOLLOW_SLOT_CAP = 256;
    private static final int[] FOLLOW_FLOOR_OFFSETS = {0, -1, 1};
    private static final java.util.Map<net.minecraft.world.entity.player.Player, FollowGroup> FOLLOW_GROUPS =
            new java.util.WeakHashMap<>();
    private BlockPos followAnchor, followGoal;
    private long retryFollowSlot;

    static final class FollowGroup {
        private record Lease(int slot, long until) {}
        private final java.util.Map<UUID, Lease> leases = new java.util.HashMap<>();
        private final java.util.BitSet used = new java.util.BitSet(FOLLOW_SLOT_CAP);
        private long nextCleanup;

        int slot(UUID bot, long now) {
            if (now >= nextCleanup) {
                nextCleanup = now + 40;
                leases.values().removeIf(lease -> {
                    if (lease.until() > now) return false;
                    used.clear(lease.slot());
                    return true;
                });
            }
            Lease existing = leases.get(bot);
            if (existing != null) {
                leases.put(bot, new Lease(existing.slot(), now + 80));
                return existing.slot();
            }
            int slot = used.nextClearBit(0);
            if (slot >= FOLLOW_SLOT_CAP) return -1;
            used.set(slot);
            leases.put(bot, new Lease(slot, now + 80));
            return slot;
        }
    }

    /** Two-block spacing on square rings; rotation of the player's look does not move the slots. */
    static BlockPos followCell(BlockPos anchor, int slot) {
        int ring = 1;
        while (slot >= 8 * ring) slot -= 8 * ring++;
        int side = 2 * ring;
        int offset = slot % side;
        return switch (slot / side) {
            case 0 -> anchor.offset(2 * (-ring + offset), 0, -2 * ring);
            case 1 -> anchor.offset(2 * ring, 0, 2 * (-ring + offset));
            case 2 -> anchor.offset(2 * (ring - offset), 0, 2 * ring);
            default -> anchor.offset(-2 * ring, 0, 2 * (ring - offset));
        };
    }

    static boolean canCommand(CombatBot bot, net.minecraft.world.entity.player.Player player) {
        return player.hasPermissions(2) || player.getUUID().equals(bot.commander())
                || player.getTeam() != null && player.getTeam() == bot.getTeam();
    }

    static void issue(ServerPlayer player, FieldRadio.BotOrder order) {
        issue(player,order,0,List.of());
    }

    static void issue(ServerPlayer player,FieldRadio.BotOrder order,int tactic,List<BlockPos> path) {
        boolean multi=order.action()==Action.ASSAULT.ordinal() && tactic>=65 && tactic<=127;
        if(tactic<0 || tactic>5 && !multi || path.size()>=MAX_POINTS || path.stream().anyMatch(p -> !player.serverLevel().getWorldBorder().isWithinBounds(p)))return;
        if (order.action() < 0 || order.action() >= Action.values().length) return;
        var action = Action.values()[order.action()];
        var level = player.serverLevel();
        if(order.bots().isEmpty() || order.bots().size()>IDS_PER_PACKET || order.bots().stream().noneMatch(id ->
                level.getEntity(id) instanceof CombatBot bot && bot.isAlive() && canCommand(bot,player)))return;
        if (action.area() && (order.radius() < MIN_RADIUS || order.radius() > MAX_RADIUS)) return;
        if (action.work() && (!RadioConfig.EARTHWORKS.get() || !level.getGameRules().getBoolean(net.minecraft.world.level.GameRules.RULE_MOBGRIEFING))) {
            player.displayClientMessage(Component.translatable("fieldradio.map.work_disabled"), true);
            return;
        }
        BlockPos at = order.point().atY(level.getMinBuildHeight());

        if (!level.getWorldBorder().isWithinBounds(at)) return;
        level.getChunk(at);
        at = at.atY(level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, at.getX(), at.getZ()));
        VehicleEntity transport = null;
        PostEntity post = null;
        if (action == Action.BOARD) {
            Vec3 center = Vec3.atCenterOf(at);
            post = level.getEntitiesOfClass(PostEntity.class, new AABB(at).inflate(2, 5, 2),
                    p -> !p.isVehicle() && p.isAlive()).stream()
                    .min(java.util.Comparator.comparingDouble(p -> p.distanceToSqr(center))).orElse(null);
            transport = level.getEntitiesOfClass(VehicleEntity.class,
                            new AABB(center.x - 7, level.getMinBuildHeight(), center.z - 7,
                                    center.x + 7, level.getMaxBuildHeight() + 128, center.z + 7),
                            v -> v.isAlive() && !v.isWreck() && !v.getPersistentData().contains("fieldradio_flight")
                                    && v.getPassengers().stream().allMatch(e -> e == player || e instanceof CombatBot bot && canCommand(bot, player))
                                    && (v.getLastDriver() == null || v.getLastDriver() == player
                                    || v.getLastDriver() instanceof CombatBot bot && canCommand(bot, player)
                                    || player.getTeam() != null && player.getTeam() == v.getLastDriver().getTeam()))
                    .stream().min(java.util.Comparator.comparingDouble(v -> v.position().subtract(center).horizontalDistanceSqr())).orElse(null);
            if (post != null && transport != null && transport.distanceToSqr(center) < post.distanceToSqr(center)) post = null;
            if (transport == null && post == null) {
                player.displayClientMessage(Component.translatable("fieldradio.map.no_vehicle"), true);
                return;
            }
        }
        List<CombatBot> units = new ArrayList<>();
        for (var id : new java.util.LinkedHashSet<>(order.bots())) {
            if (level.getEntity(id) instanceof CombatBot bot && bot.isAlive() && bot.orders().personal == Personal.GROUP

                    && canCommand(bot, player)) {
                units.add(bot);
            }
        }
        int accepted = 0, duplicate = 0, full = 0;
        if (action.area() || action.work()) units.removeIf(bot -> bot.artillery!=null || bot.isPassenger()
                && !(action==Action.ASSAULT && bot.getVehicle() instanceof VehicleEntity));
        if(action==Action.ASSAULT)units.removeIf(b -> b.getVehicle() instanceof VehicleEntity vehicle
                && (!(vehicle.getFirstPassenger() instanceof CombatBot driver) || driver.artillery!=null
                || driver.orders().personal()!=Personal.GROUP || !canCommand(driver,player)));
        var included = new java.util.HashSet<>(units);
        var carriers = new java.util.HashSet<UUID>();
        if(action==Action.ASSAULT)for(var unit:List.copyOf(units)) {
            if(unit.getVehicle() instanceof VehicleEntity vehicle && carriers.add(vehicle.getUUID()) && vehicle.getFirstPassenger() instanceof CombatBot driver
                    && canCommand(driver,player) && driver.orders().personal()==Personal.GROUP) {
                for(var rider:vehicle.getPassengers())if(rider instanceof CombatBot member && member.isAlive()
                        && member.artillery==null && member.orders().personal()==Personal.GROUP
                        && canCommand(member,player) && included.add(member))units.add(member);
            }
        }
        var duties=new ArrayList<Duty>();
        if(action==Action.DEFEND) {
            for(int i=0;i<units.size();i++)duties.add(duty(tactic,i,units.size()));
            duties.sort(java.util.Comparator.naturalOrder());
            units.sort(java.util.Comparator.comparingInt(b -> specialist(b)?0:1));
        }
        boolean arrange = action == Action.MOVE || action == Action.HOLD || action == Action.PATROL;
        var formations = Formation.values();
        var formation = formations[Math.clamp(order.formation(), 0, formations.length - 1)];
        Vec3 center = units.stream().map(CombatBot::position).reduce(Vec3.ZERO, Vec3::add)
                .scale(1.0 / Math.max(1, units.size()));
        Vec3 bearing = Vec3.atCenterOf(at).subtract(center).multiply(1, 0, 1).normalize();
        if (bearing.lengthSqr() == 0) bearing = new Vec3(0, 0, 1);
        double spacing = units.stream().filter(bot -> bot.getVehicle() instanceof VehicleEntity)
                .mapToDouble(bot -> bot.getVehicle().getBbWidth() + 4).max().orElse(2.5);
        var slots = new java.util.LinkedHashMap<java.util.UUID, Integer>();
        if (arrange && RadioConfig.SQUADS.get() && formation != Formation.LINE && formation != Formation.RING)
            units.sort(java.util.Comparator.comparingInt(b -> b.carryStyle().distance));
        if (arrange || action==Action.ASSAULT) for (var unit : units) {
            var carrier = unit.getVehicle() instanceof VehicleEntity ? unit.getVehicle() : unit;
            if (!slots.containsKey(carrier.getUUID())) slots.put(carrier.getUUID(), slots.size());
        }
        for (int memberIndex = 0; memberIndex < units.size(); memberIndex++) {
            var bot = units.get(memberIndex);
            BlockPos point = at;
            if (action == Action.FLY || action == Action.LAND) {
                if (!(bot.getVehicle() instanceof VehicleEntity vehicle) || !BotVehicle.aircraft(vehicle)
                        || vehicle.getFirstPassenger() != bot) continue;
                bot.orders().apply(bot, action, point, false, null);
                accepted++;
                continue;
            }
            if (post != null) {
                if (bot.isPassenger() || bot.artillery != null) continue;
                bot.orders().clear(Route.BOARD, post.blockPosition());
                bot.orders().vehicle = post.getUUID();
                accepted++;
                break;
            }
            if (action.work() || action.area()) {
                int index=action==Action.ASSAULT?slots.get(bot.isPassenger()?bot.getVehicle().getUUID():bot.getUUID()):memberIndex;
                if (action.work()) {
                    point = Formation.LINE.slot(at, bearing, index, units.size(), 3);
                } else {
                    double angle = index * 2.399963;
                    double r = (order.radius() - 1) * Math.sqrt(index/(double)(action==Action.ASSAULT?slots.size():units.size()));
                    if(action==Action.DEFEND && duties.get(memberIndex)==Duty.RESERVE)r=Math.min(r,8);
                    point = at.offset((int)Math.round(Math.cos(angle)*r), 0, (int)Math.round(Math.sin(angle)*r));
                }
                if (!level.getWorldBorder().isWithinBounds(point)) continue;
                level.getChunk(point);
                point = point.atY(level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, point.getX(), point.getZ()));
                if (!level.getFluidState(point.below()).isEmpty() || point.getY() <= level.getMinBuildHeight()) continue;
                bot.orders().assign(action, at, point, order.radius());
                if(action==Action.DEFEND)bot.orders().duty=duties.get(memberIndex);
                if(action==Action.ASSAULT) {
                    int mask=multi?tactic&63:1<<tactic;
                    int group=groupPlan(mask,index);
                    var route=approach(group,index/Integer.bitCount(mask),at,bearing,order.radius(),path);
                    if(route.stream().allMatch(p -> level.getWorldBorder().isWithinBounds(p))) {
                        var o=bot.orders();
                        for(var p:route) {
                            level.getChunk(p);
                            o.points.add(o.points.size()-1,p.atY(level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES,p.getX(),p.getZ())));
                        }
                    }
                    bot.orders().duty=duty(0,memberIndex,units.size());
                }
                if (action.work()) bot.orders().workFacing = net.minecraft.core.Direction.getNearest(bearing.x, 0, bearing.z);
                bot.getNavigation().stop();
                accepted++;
                continue;
            }
            if (arrange) {
                var carrier = bot.getVehicle() instanceof VehicleEntity ? bot.getVehicle() : bot;
                point = formation.slot(at, bearing, slots.get(carrier.getUUID()), slots.size(), spacing);
                if (!level.getWorldBorder().isWithinBounds(point)) continue;
                level.getChunk(point);
                point = point.atY(level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, point.getX(), point.getZ()));
            }
            Result result = bot.orders().apply(bot, action, point, order.append(), transport);
            switch (result) {
                case APPLIED -> {
                    if (action == Action.MOVE) bot.orders().condition(tactic);
                    accepted++;
                }
                case DUPLICATE -> duplicate++;
                case FULL -> full++;
                case SKIPPED -> { }
            }
        }
        player.displayClientMessage(duplicate != 0 || full != 0
                ? Component.translatable("fieldradio.map.route_result", accepted, duplicate, full)
                : Component.translatable("fieldradio.map.ordered", accepted), true);
    }

    Result apply(CombatBot bot, Action action, BlockPos at, boolean append, VehicleEntity transport) {
        switch (action) {
            case FLY, LAND -> {
                clear(Route.MOVE, at);
                personal = Personal.GROUP;
                escort = false;
                air = action == Action.FLY ? Air.FLY : Air.LAND;
            }
            case PRONE -> bot.commandProne(true);
            case STAND -> bot.commandProne(false);
            case WEAPON_BACK -> bot.weaponCarry(1);
            case WEAPON_HANDS -> bot.weaponCarry(-1);
            case WEAPON_AUTO -> bot.weaponCarry(0);
            case RETURN_FIRE -> { stance = Stance.RETURN_FIRE; bot.setTarget(null); }
            case ENGAGE -> stance = Stance.FREE;
            case DISEMBARK -> { bot.releaseVehicle(); clear(Route.HOLD, bot.blockPosition()); avoidPost = true; }
            case MOVE -> {
                if (!append || route != Route.MOVE && route != Route.HOLD || mission != null || points.isEmpty()) {
                    clear(Route.MOVE, at);
                } else {
                    if (points.getLast().equals(at)) return Result.DUPLICATE;
                    if (route == Route.HOLD) {
                        points.clear();
                        java.util.Arrays.fill(conditions, 0);
                        index = pause = 0;
                        route = Route.MOVE;
                    }
                    if (points.size() >= MAX_POINTS) return Result.FULL;
                    points.add(at);
                }
            }
            case HOLD -> clear(Route.HOLD, at);
            case PATROL -> {
                if (!append || route != Route.PATROL || points.isEmpty()) clear(Route.PATROL, at);
                else {
                    if (points.getLast().equals(at)) return Result.DUPLICATE;
                    if (points.size() >= MAX_POINTS) return Result.FULL;
                    points.add(at);
                }
            }
            case BOARD -> {
                if (transport == null) return Result.SKIPPED;
                if (bot.artillery != null) bot.artillery.finish(bot, null);
                if (bot.getVehicle() == transport) {
                    clear(Route.HOLD, bot.blockPosition());
                    return Result.APPLIED;
                }
                if (bot.isPassenger()) {
                    bot.releaseVehicle();
                    if (bot.isPassenger()) return Result.SKIPPED;
                }
                BotSeats.protect(transport, bot.level().getGameTime() + 100);
                clear(Route.BOARD, transport.blockPosition());
                vehicle = transport.getUUID();
                if (bot.distanceToSqr(transport) <= boardingDistance(transport)) board(bot);
            }
            default -> { return Result.SKIPPED; } // Area and work orders are assigned separately.
        }
        return Result.APPLIED;
    }

    static boolean specialist(CombatBot bot) {
        var id=net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(bot.getMainHandItem().getItem()).getPath();
        return bot.carryStyle()==CombatBot.Style.SNIPER || bot.carryStyle()==CombatBot.Style.LAUNCHER
                || id.contains("javelin") || id.contains("igla") || id.startsWith("rpg");
    }
    static int groupPlan(int mask,int index) {
        int n=Integer.bitCount(mask);
        if(n==0)return 0;
        int offset=index%n;
        for(int i=0;i<6;i++)if((mask&(1<<i))!=0 && offset--==0)return i;
        return 0;
    }
    static List<BlockPos> approach(int tactic,int index,BlockPos center,Vec3 bearing,int radius,List<BlockPos> path) {
        if(tactic==5)return path;
        if(tactic==0)return List.of();
        int side=tactic==1?-1:tactic==2?1:index%2==0?1:-1;
        double span=Math.clamp(radius,10,64);
        var offset=new Vec3(-bearing.z,0,bearing.x).scale(span*side);
        var base=Vec3.atBottomCenterOf(center);
        var edge=BlockPos.containing(base.add(offset));
        return tactic==4?List.of(edge,BlockPos.containing(base.add(bearing.scale(span)))):List.of(edge);
    }
    private void clear(Route mode, BlockPos at) {
        duty=Duty.HOUSE;
        air = Air.AUTO;
        avoidPost = false;
        mission = null;
        center = null;
        workFacing = null;
        clearTicks = 0;
        java.util.Arrays.fill(conditions,0);
        pause=0;
        points.clear();
        points.add(at);
        route = mode;
        index = 0;
        vehicle = null;
    }

    String label() {
        if (mission != null) return mission.name().toLowerCase(java.util.Locale.ROOT);
        return (escort ? "ESCORT" : personal == Personal.GROUP ? route.name() : personal.name()).toLowerCase(java.util.Locale.ROOT);
    }

    Personal personal() { return personal; }

    void setPersonal(CombatBot bot, Personal order, UUID player) {
        escort = false;
        personal = order;
        leader = order == Personal.FOLLOW ? player : null;
        resetFollowPath();
        clear(order == Personal.STAY ? Route.HOLD : Route.FREE, bot.blockPosition());
        bot.getNavigation().stop();
        if (order == Personal.STAY) bot.releaseVehicle();
    }

    boolean followLeader(CombatBot bot) {
        if (personal != Personal.FOLLOW) return false;
        var level = (net.minecraft.server.level.ServerLevel) bot.level();
        followLeader(bot, level.getPlayerByUUID(leader));
        return true;
    }

    void followLeader(CombatBot bot, net.minecraft.world.entity.player.Player player) {
        if (player == null || !player.isAlive() || !canCommand(bot, player)) {
            bot.getNavigation().stop();
            resetFollowPath();
            return;
        }
        VehicleEntity ride = player.getVehicle() instanceof VehicleEntity target && !target.isWreck() ? target : null;
        if (bot.getVehicle() != null) {
            resetFollowPath();
            if (escort && player.getVehicle() != bot.getVehicle()) return;
            if (bot.getVehicle() != ride) bot.releaseVehicle();
            return;
        }
        if (ride != null && bot.distanceToSqr(ride) <= boardingDistance(ride)) {
            resetFollowPath();
            BotSeats.protect(ride, bot.level().getGameTime() + 40);
            BotSeats.boardFollower(bot, ride);
            bot.getNavigation().stop();
        } else if (bot.distanceToSqr(player) > RANGE * RANGE) {
            bot.getNavigation().stop();
            resetFollowPath();
        } else if (Math.floorMod(bot.tickCount + bot.getId(), 8) == 0) {
            if (ride == null) followOnFoot(bot, player);
            else {
                resetFollowPath();
                bot.getNavigation().moveTo(ride, 1.18);
            }
        }
    }

    private void resetFollowPath() {
        followAnchor = followGoal = null;
        retryFollowSlot = 0;
    }

    private void followOnFoot(CombatBot bot, net.minecraft.world.entity.player.Player player) {
        long now = bot.level().getGameTime();
        int slot = FOLLOW_GROUPS.computeIfAbsent(player, ignored -> new FollowGroup()).slot(bot.getUUID(), now);
        BlockPos at = player.blockPosition();
        boolean moved = followAnchor == null || followAnchor.getY() != at.getY() || followAnchor.distSqr(at) >= 4;
        if (moved) {
            followAnchor = at;
            followGoal = null;
            retryFollowSlot = 0;
        }
        if (slot >= 0 && now >= retryFollowSlot) {
            BlockPos cell = followCell(followAnchor, slot);
            BlockPos goal = followFloor(bot, cell);
            if (goal != null) {
                if (bot.distanceToSqr(Vec3.atBottomCenterOf(goal)) <= 1.5) {
                    if (!bot.getNavigation().isDone()) bot.getNavigation().stop();
                    followGoal = goal;
                    return;
                }
                if (goal.equals(followGoal) && !bot.getNavigation().isDone()) {
                    var path = bot.getNavigation().getPath();
                    if (path != null && goal.equals(path.getTarget())) return;
                }
                var path = bot.getNavigation().createPath(goal, 0);
                if (path != null && path.canReach() && bot.getNavigation().moveTo(path, 1.18)) {
                    followGoal = goal;
                    return;
                }
            }
            followGoal = null;
            retryFollowSlot = now + 32;
        }
        // A wall, slope or tight hallway may make a particular cell unusable.
        if (bot.distanceToSqr(player) < 9) bot.getNavigation().stop();
        else bot.getNavigation().moveTo(player, 1.18);
    }

    static BlockPos followFloor(CombatBot bot, BlockPos cell) {
        var level = bot.level();
        for (int dy : FOLLOW_FLOOR_OFFSETS) {
            BlockPos foot = cell.above(dy);
            if (!level.hasChunkAt(foot) || !level.getWorldBorder().isWithinBounds(foot)
                    || !level.getBlockState(foot.below()).isFaceSturdy(level, foot.below(), net.minecraft.core.Direction.UP)
                    || !level.getFluidState(foot).isEmpty()) continue;
            var center = Vec3.atBottomCenterOf(foot);
            if (level.noCollision(bot, bot.getBoundingBox().move(center.subtract(bot.position())))) return foot;
        }
        return null;
    }

    void dropOff(BlockPos position) { clear(Route.DROP_OFF, position); }
    void finishDropOff(BlockPos position) { clear(Route.HOLD, position); }
    Vec3 escortDestination(CombatBot bot) {
        if (!escort || personal != Personal.FOLLOW || !(bot.level() instanceof net.minecraft.server.level.ServerLevel level)) return null;
        var player = level.getPlayerByUUID(leader);
        if (player == null || !player.isAlive() || !canCommand(bot, player)
                || bot.distanceToSqr(player) > RANGE * RANGE) return null;
        var carrier = player.getVehicle();
        if (carrier == null || carrier == bot.getVehicle()) return null;
        return carrier.position().subtract(carrier.getViewVector(1).multiply(1, 0, 1).normalize().scale(10));
    }

    long[] remaining() {
        if(points.isEmpty() || route==Route.FREE || route==Route.HOLD)return new long[0];
        return points.subList(index,points.size()).stream().mapToLong(BlockPos::asLong).toArray();
    }
    boolean finalMoveLeg() { return route != Route.MOVE || index + 1 >= points.size(); }

    BlockPos destination() { return points.isEmpty() ? null : points.get(index); }
    Route route() { return route; }
    boolean returnFire() { return stance == Stance.RETURN_FIRE; }
    boolean canEngage(CombatBot bot, net.minecraft.world.entity.LivingEntity target) {
        if (stance == Stance.FREE || bot.getLastHurtByMob() == target
                && bot.tickCount - bot.getLastHurtByMobTimestamp() < 200) return true;
        if (bot.getVehicle() instanceof VehicleEntity vehicle && bot.level().getGameTime() - vehicle.getLastDamageStamp() < 200) {
            return vehicle.getLastAttacker() == target || target.getVehicle() != null && target.getVehicle() == vehicle.getLastAttacker();
        }
        return false;
    }

    void arrive() {
        pause=0;
        if (route == Route.DROP_OFF) return;
        if (route == Route.PATROL) index = (index + 1) % points.size();
        if (route == Route.MOVE) {
            if (points.size() > 1) discardMovePrefix(1);
            else {
                conditions[0] = 0;
                route = Route.HOLD;
            }
        }
    }

    private void discardMovePrefix(int count) {
        if (count == 0) return;
        points.subList(0, count).clear();
        System.arraycopy(conditions, count, conditions, 0, conditions.length - count);
        java.util.Arrays.fill(conditions, conditions.length - count, conditions.length, 0);
        index = 0;
    }

    boolean board(CombatBot bot) {
        if (route != Route.BOARD) return false;
        if (bot.isPassenger()) {
            if (bot.getVehicle().getUUID().equals(vehicle)) {
                clear(Route.HOLD, bot.blockPosition());
                return false;
            }
            bot.releaseVehicle();
            if (bot.isPassenger()) return true;
        }
        var level = (net.minecraft.server.level.ServerLevel) bot.level();
        if (level.getEntity(vehicle) instanceof PostEntity post) {
            if (post.isVehicle()) {
                clear(Route.HOLD, bot.blockPosition());
                avoidPost = true;
            } else if (bot.distanceToSqr(post) <= 9 && bot.hasLineOfSight(post)) {
                clear(Route.HOLD, post.blockPosition());
                bot.getNavigation().stop();
                bot.startRiding(post);
            } else if (bot.tickCount % 8 == 0) bot.getNavigation().moveTo(post, 1.15);
            return true;
        }
        if (!(level.getEntity(vehicle) instanceof VehicleEntity target) || target.isWreck()
                || target.getPassengers().stream().anyMatch(passenger ->
                        passenger != bot && !bot.isAlliedTo(passenger) && !passenger.getUUID().equals(bot.commander()))) {
            clear(Route.HOLD, bot.blockPosition());
            return true;
        }
        if (bot.distanceToSqr(target) > boardingDistance(target)) {
            if (bot.tickCount % 8 == 0) bot.getNavigation().moveTo(target, 1.15);
        } else {
            BotSeats.protect(target, level.getGameTime() + 60);
            if (BotSeats.freeSeat(target, false, 0) >= 0 && bot.startRiding(target)) {
                clear(Route.HOLD, bot.blockPosition());
            } else {
                clear(Route.HOLD, bot.blockPosition());
                bot.getNavigation().stop();
            }
        }
        return true;
    }

    static double boardingDistance(VehicleEntity target) {
        return Math.pow(Math.max(3, target.getBbWidth() * 0.6), 2);
    }

    CompoundTag save() {
        var tag = new CompoundTag();
        tag.putString("route", route.name());
        tag.putString("air", air.name());
        if (mission != null) {
            tag.putString("mission", mission.name());
            tag.putString("duty",duty.name());
            tag.putLong("center", center.asLong());
            tag.putInt("radius", radius);
            if (workFacing != null) tag.putInt("workFacing", workFacing.get2DDataValue());
        }
        if (supply != null) tag.putLong("supply", supply.asLong());
        tag.putInt("distance", combatDistance);
        tag.putBoolean("stealth", stealth);
        tag.putBoolean("avoidPost", avoidPost);
        tag.putBoolean("escort", escort);
        tag.putString("stance", stance.name());
        tag.putString("personal", personal.name());
        if (leader != null) tag.putUUID("leader", leader);
        var list = new ListTag();
        for (var point : points) list.add(LongTag.valueOf(point.asLong()));
        tag.put("points", list);
        tag.putIntArray("conditions",conditions);
        tag.putInt("index", index);
        if (vehicle != null) tag.putUUID("vehicle", vehicle);
        return tag;
    }

    void load(CompoundTag tag) {
        try { air = Air.valueOf(tag.getString("air")); }
        catch (IllegalArgumentException error) { air = Air.AUTO; }
        java.util.Arrays.fill(conditions,0);
        pause=0;
        resetFollowPath();
        points.clear();
        route = Route.FREE;
        index = 0;
        try {duty=Duty.valueOf(tag.getString("duty"));}catch(IllegalArgumentException ex){duty=Duty.HOUSE;}
        workFacing = null;
        mission = null;
        center = null;
        clearTicks = 0;
        supply = tag.contains("supply") ? BlockPos.of(tag.getLong("supply")) : null;
        combatDistance = Math.clamp(tag.getInt("distance"), 0, 56);
        stealth = tag.getBoolean("stealth");
        avoidPost = tag.getBoolean("avoidPost");
        escort = tag.getBoolean("escort");
        for (Tag encoded : tag.getList("points", Tag.TAG_LONG)) {
            if (points.size() >= MAX_POINTS) break;
            points.add(BlockPos.of(((LongTag) encoded).getAsLong()));
        }
        int[] saved=tag.getIntArray("conditions");
        for(int i=0;i<Math.min(saved.length,points.size());i++)conditions[i]=Math.clamp(saved[i],0,2);
        if (!points.isEmpty()) {
            try { route = Route.valueOf(tag.getString("route")); }
            catch (IllegalArgumentException ignored) { route = Route.FREE; }
            index = Math.clamp(tag.getInt("index"), 0, points.size() - 1);
            // Old saves retained completed MOVE legs (including the HOLD after arrival).
            if (route == Route.MOVE || route == Route.HOLD) discardMovePrefix(index);
            for (var task : Action.values()) {
                if ((task.area() || task.work()) && task.name().equals(tag.getString("mission")) && tag.contains("center")) {
                    mission = task;
                    center = BlockPos.of(tag.getLong("center"));
                    radius = Math.clamp(tag.getInt("radius"), MIN_RADIUS, MAX_RADIUS);
                    if (task.work() && tag.contains("workFacing"))
                        workFacing = net.minecraft.core.Direction.from2DDataValue(tag.getInt("workFacing"));
                }
            }
        }
        stance = Stance.RETURN_FIRE.name().equals(tag.getString("stance")) ? Stance.RETURN_FIRE : Stance.FREE;
        vehicle = tag.hasUUID("vehicle") ? tag.getUUID("vehicle") : null;
        if (route == Route.BOARD && vehicle == null) route = points.isEmpty() ? Route.FREE : Route.HOLD;
        leader = tag.hasUUID("leader") ? tag.getUUID("leader") : null;
        personal = Personal.STAY.name().equals(tag.getString("personal")) ? Personal.STAY
                : leader != null && Personal.FOLLOW.name().equals(tag.getString("personal")) ? Personal.FOLLOW : Personal.GROUP;
    }
}
