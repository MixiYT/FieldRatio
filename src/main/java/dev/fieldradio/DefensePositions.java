package dev.fieldradio;

import java.util.*;
import com.atsuishio.superbwarfare.entity.vehicle.base.VehicleEntity;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

final class DefensePositions {
    private record Lease(UUID owner,long until,BlockPos facade) {}
    private static final Map<net.minecraft.world.level.Level,Map<BlockPos,Lease>> leases=new WeakHashMap<>();
    private net.minecraft.world.entity.Entity emplacement;
    private DefenseSurvey.Site site;
    private DefenseSurvey survey;
    private BlockPos center,slot;
    private int radius,searchAt,failedMoves;
    private BotOrders.Action mission;
    private BotOrders.Duty duty;
    private final Set<BlockPos> rejected=new HashSet<>();
    private Vec3 progress;
    static boolean active(CombatBot bot) {
        var o=bot.orders();
        return (o.mission==BotOrders.Action.DEFEND || o.mission==BotOrders.Action.ASSAULT && o.route()==BotOrders.Route.HOLD)
                && o.personal()==BotOrders.Personal.GROUP && o.center!=null && !bot.isPassenger()
                && !bot.defense.counterattacking(bot) && !bot.recovery.active();
    }
    DefenseSurvey.Site settled(CombatBot bot) {
        return active(bot) && site!=null && bot.distanceToSqr(Vec3.atBottomCenterOf(site.feet()))<.8
                && Math.abs(bot.getY()-site.feet().getY())<.6 ? site:null;
    }
    void lowerSite(CombatBot bot) {
        var old=site;
        release(bot);
        site=new DefenseSurvey.Site(old.feet().below(),old.facing(),null,false,old.elevation()-1);
        reserve(bot,site.feet());
    }
    boolean tick(CombatBot bot) {
        if(!active(bot) || bot.orders().duty==BotOrders.Duty.RESERVE) {release(bot);return false;}
        var order=bot.orders();
        if(duty!=order.duty || !Objects.equals(center,order.center) || !Objects.equals(slot,order.destination()) || radius!=order.radius || mission!=order.mission) {
            release(bot);duty=order.duty;center=order.center;slot=order.destination();radius=order.radius;mission=order.mission;
            survey=DefenseSurvey.nearby(bot);rejected.clear();searchAt=0;
        }
        if(survey==null || survey.complete() && site==null && emplacement==null && bot.tickCount>=searchAt) {
            var updated=DefenseSurvey.nearby(bot);
            if(updated!=survey)rejected.clear();
            survey=updated;
        }
        survey.advance(bot.level());
        if(!survey.complete() && site==null) {
            // Wait for reconnaissance instead of treating a navigation stop as a construction site.
            if(!order.inside(bot.blockPosition()))return false;
            bot.getNavigation().stop();return true;
        }
        if(site!=null && (!DefenseSurvey.standable(bot.level(),site.feet()) || !order.inside(site.feet())))release(bot);
        if(site==null && emplacement==null && bot.tickCount>=searchAt) {
            searchAt=bot.tickCount+100;
            choose(bot);
        }
        if(emplacement!=null) {
            if(!emplacement.isAlive() || emplacement.level()!=bot.level()
                    || !order.inside(emplacement.blockPosition()) || !usable(bot,emplacement)) {
                emplacement=null;failedMoves=0;progress=null;return true;
            }
            double reach=emplacement instanceof VehicleEntity v?BotOrders.boardingDistance(v):9;
            if(bot.distanceToSqr(emplacement)<=reach && bot.hasLineOfSight(emplacement)) {
                if(bot.prone())bot.setProne(false);
                if(emplacement instanceof VehicleEntity vehicle) {
                    BotSeats.protect(vehicle,bot.level().getGameTime()+40);
                    int seat=BotSeats.freeSeat(vehicle,true,0);
                    if(seat>=0 && vehicle.hasWeapon(seat) && bot.startRiding(vehicle)) {
                        if(vehicle.getSeatIndex(bot)!=seat)vehicle.changeSeat(bot,seat);
                        failedMoves=0;progress=null;return true;
                    }
                } else if(bot.startRiding(emplacement)) { failedMoves=0;progress=null;return true; }
            }
            if(bot.tickCount%10==0) {
                if(progress!=null && bot.position().distanceToSqr(progress)<.02)failedMoves++; else failedMoves=0;
                progress=bot.position();
                if(failedMoves>=18) { emplacement=null;failedMoves=0;progress=null;return false; }
            }
            if(bot.tickCount%8==0)bot.getNavigation().moveTo(emplacement,1.15);
            return true;
        }
        if(site==null)return false;
        reserve(bot,site.feet());
        if(settled(bot)!=null) {
            bot.getNavigation().stop();failedMoves=0;
            if(bot.getTarget()==null)bot.getLookControl().setLookAt(bot.getX()+site.facing().getStepX()*8,bot.getEyeY(),bot.getZ()+site.facing().getStepZ()*8);
        } else {
            var destination=Vec3.atBottomCenterOf(site.feet());
            boolean close=bot.distanceToSqr(destination)<3 && Math.abs(destination.y-bot.getY())<.5;
            if(close)bot.getMoveControl().setWantedPosition(destination.x,destination.y,destination.z,.8);
            if(bot.tickCount%10==0) {
                if(!close && (bot.getNavigation().isDone() || !site.feet().equals(bot.getNavigation().getTargetPos())))
                    bot.getNavigation().moveTo(destination.x,destination.y,destination.z,1.15);
                if(progress!=null && bot.position().distanceToSqr(progress)<.02)failedMoves++; else failedMoves=0;
                progress=bot.position();
                if(failedMoves==4 || failedMoves==9) {
                    bot.getNavigation().stop();
                    var retryPath=bot.getNavigation().createPath(site.feet(),0);
                    if(retryPath!=null && retryPath.canReach())bot.getNavigation().moveTo(retryPath,1.05);
                }
                if(failedMoves>=18) {rejected.add(site.feet());release(bot);searchAt=0;}
            }
        }
        return true;
    }
    private void choose(CombatBot bot) {
        var occupied=new ArrayList<BlockPos>();
        var reservations=leases.computeIfAbsent(bot.level(),l -> new HashMap<>());
        reservations.values().removeIf(l -> l.until<bot.level().getGameTime()
                || !(((net.minecraft.server.level.ServerLevel)bot.level()).getEntity(l.owner) instanceof CombatBot live)
                || !live.isAlive() || live.orders().mission==null || !live.orders().mission.area());
        for(var lease:reservations.values())if(lease.facade()!=null)occupied.add(lease.facade());
        record Ranked(DefenseSurvey.Site site, double score) {}
        var candidates=survey.sites.stream().filter(s -> (duty!=BotOrders.Duty.FIELD || !s.indoor() && DefenseSurvey.naturalFloor(bot.level(),s.feet())) && bot.orders().inside(s.feet()) && !rejected.contains(s.feet())
                && available(bot,s.feet()) && DefenseSurvey.standable(bot.level(),s.feet()))
                .map(s -> new Ranked(s, score(bot, s, occupied)))
                .sorted(Comparator.comparingDouble(Ranked::score)).limit(40).map(Ranked::site).toList();
        // Reachability is tested before claiming a window, including upper floors.
        for(var candidate:candidates) {
            var path=bot.getNavigation().createPath(candidate.feet(),0);
            if(path!=null && path.canReach()) {
                site=candidate;reserve(bot,site.feet());progress=null;failedMoves=0;return;
            }
            rejected.add(candidate.feet());
        }
        // Existing equipment remains usable, but cannot steal priority from reachable buildings.
        if(duty!=BotOrders.Duty.FIELD && bot.carryStyle()!=CombatBot.Style.SNIPER)emplacement=bot.level().getEntitiesOfClass(net.minecraft.world.entity.Entity.class,
                bot.getBoundingBox().inflate(40,20,40),e -> bot.orders().inside(e.blockPosition()) && usable(bot,e) && (!(e instanceof PostEntity) || BattleEngineering.gunner(bot))).stream()
                .sorted(Comparator.comparingDouble(bot::distanceToSqr)).filter(e -> {
                    var path=bot.getNavigation().createPath(e.blockPosition(),1);return path!=null && path.canReach();
                }).findFirst().orElse(null);
    }
    private double score(CombatBot bot,DefenseSurvey.Site s,List<BlockPos> occupied) {
        double score=(s.indoor()?-10000:0)+(DefenseSurvey.naturalFloor(bot.level(),s.feet())?0:20)-Math.max(0,s.elevation())*(bot.carryStyle()==CombatBot.Style.SNIPER?14:5)
                +bot.position().distanceToSqr(Vec3.atBottomCenterOf(s.feet()))*.12;
        // Avoid pulling a garrison into peripheral houses just outside the main neighbourhood.
        if (center!=null && radius>0) {
            double distance=Math.hypot(s.feet().getX()-center.getX(),s.feet().getZ()-center.getZ());
            score+=180*Math.pow(distance/radius,4);
        }
        if(s.window()!=null)score-=50;
        if(s.indoor())for(var other:occupied) {
            double separation=Math.hypot(s.feet().getX()-other.getX(),s.feet().getZ()-other.getZ());
            if(survey.building(s.feet())!=null && survey.building(s.feet()).equals(survey.building(other)))score+=1200;
            if(separation<12)score+=150*(1-separation/12);
        }
        var target=bot.getTarget();
        if(target!=null) {
            var toward=target.position().subtract(Vec3.atBottomCenterOf(s.feet())).normalize();
            score-=(toward.x*s.facing().getStepX()+toward.z*s.facing().getStepZ())*100;
        }
        return score;
    }
    private static boolean available(CombatBot bot,BlockPos p) {
        var map=leases.computeIfAbsent(bot.level(),l -> new HashMap<>());

        return map.entrySet().stream().noneMatch(e -> !e.getValue().owner.equals(bot.getUUID())
                && Math.abs(e.getKey().getY()-p.getY())<2 && e.getKey().distSqr(p)<16)
                && bot.level().getEntitiesOfClass(PostEntity.class,new AABB(p).inflate(1.5),PostEntity::isVehicle).isEmpty()
                && bot.level().getEntitiesOfClass(CombatBot.class,new AABB(p).inflate(.8,0,.8),b -> b!=bot && b.isAlive()).isEmpty();
    }
    private void reserve(CombatBot bot,BlockPos p) {
        leases.computeIfAbsent(bot.level(),l -> new HashMap<>()).put(p,new Lease(bot.getUUID(),bot.level().getGameTime()+200,site.indoor()?site.feet():null));
    }
    private void release(CombatBot bot) {
        if(site!=null)leases.computeIfAbsent(bot.level(),l -> new HashMap<>()).computeIfPresent(site.feet(),
                (p,l) -> l.owner.equals(bot.getUUID())?null:l);
        site=null;emplacement=null;progress=null;failedMoves=0;
    }
    @Override public String toString() {
        return "DefensePositions[complete="+(survey!=null && survey.complete())+", sites="+(survey==null?0:survey.sites.size())
                +", selected="+site+", rejected="+rejected.size()+", emplacement="+emplacement+"]";
    }
    static boolean usable(CombatBot bot,net.minecraft.world.entity.Entity entity) {
        if(entity instanceof PostEntity post)return !post.isVehicle();
        if(!(entity instanceof VehicleEntity vehicle) || vehicle.isWreck() || BotVehicle.aircraft(vehicle)
                || vehicle.getPassengers().stream().anyMatch(p -> !bot.isAlliedTo(p)))return false;
        if(vehicle.getTeam()!=null && bot.getTeam()!=vehicle.getTeam() && !bot.isAlliedTo(vehicle))return false;
        int seat=BotSeats.freeSeat(vehicle,true,0);
        return seat>=0 && vehicle.hasWeapon(seat);
    }
}
