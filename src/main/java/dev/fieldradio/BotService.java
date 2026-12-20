package dev.fieldradio;

import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.LivingEntity;
import net.neoforged.neoforge.event.entity.living.*;
import net.neoforged.neoforge.event.tick.PlayerTickEvent;

final class BotService {
    private static final Set<ServerPlayer> observers=Collections.newSetFromMap(new WeakHashMap<>());
    private final Deque<String> journal=new ArrayDeque<>();
    private final Map<BlockPos,Long> danger=new LinkedHashMap<>();
    int kills, assists, wounds, down;
    UUID carrier;
    boolean waiting;
    private BlockPos ladder;
    private int retry;

    boolean navigate(CombatBot b, net.minecraft.world.phys.Vec3 goal) {
        if(b.isPassenger() || b.prone())return false;
        var level=b.level();
        var here=b.blockPosition();
        if(b.horizontalCollision && b.onGround()) {
            var direction=net.minecraft.core.Direction.getNearest(goal.x-b.getX(),0,goal.z-b.getZ());
            var barrier=here.relative(direction);
            var state=level.getBlockState(barrier);
            if((state.is(net.minecraft.tags.BlockTags.FENCES) || state.is(net.minecraft.tags.BlockTags.WALLS))
                    && level.noCollision(b,b.getBoundingBox().expandTowards(0,1.8,0))
                    && level.getBlockState(barrier.above()).isAir() && level.getBlockState(barrier.above(2)).isAir()
                    && level.getBlockState(barrier.relative(direction).below()).isSolidRender(level,barrier.relative(direction).below())) {
                b.setDeltaMovement(direction.getStepX()*.22,.64,direction.getStepZ()*.22);
                b.hasImpulse=true;
                return true;
            }
        }
        if(goal.y-b.getY()<1.6 || goal.distanceToSqr(b.position())>24*24)return false;
        if(b.onClimbable()) {
            b.setDeltaMovement(0,.23,0);
            b.getMoveControl().setWantedPosition(b.getX(),goal.y,b.getZ(),1);
            return true;
        }
        if(ladder!=null && !level.getBlockState(ladder).is(net.minecraft.tags.BlockTags.CLIMBABLE))ladder=null;
        if(b.tickCount>=retry) {
            retry=b.tickCount+60;
            ladder=null;
            var direct=b.getNavigation().createPath(BlockPos.containing(goal),0);
            if(direct!=null && direct.canReach())return false;
            for(var p:BlockPos.betweenClosed(here.offset(-7,-1,-7),here.offset(7,1,7))) {
                if(!level.hasChunkAt(p) || !level.getBlockState(p).is(net.minecraft.tags.BlockTags.CLIMBABLE)
                        || !level.getBlockState(p.above()).is(net.minecraft.tags.BlockTags.CLIMBABLE))continue;
                var path=b.getNavigation().createPath(p,0);
                if(path!=null && path.canReach()){ladder=p.immutable();break;}
            }
        }
        if(ladder==null)return false;
        return b.getNavigation().moveTo(ladder.getX()+.5,ladder.getY(),ladder.getZ()+.5,1.1);
    }
    private String previous="";
    private int nextReport, nextCall;
    private UUID patient;
    private final Map<UUID, Integer> failedPatients = new LinkedHashMap<>();
    private int assignedUntil, stalledApproaches;
    private net.minecraft.world.phys.Vec3 medicPosition;
    private BlockPos depot;
    private long depotTime;

    boolean assist(CombatBot b) {
        if(patient==null)return false;
        if(b.isPassenger() || b.orders().personal()!=BotOrders.Personal.GROUP
                || b.orders().route()!=BotOrders.Route.FREE || !RadioConfig.SQUADS.get()
                || !b.role().equals("medic") || BotRecovery.supplies(b)<0) {
            clearPatient();
            return false;
        }
        if (!(((net.minecraft.server.level.ServerLevel)b.level()).getEntity(patient) instanceof CombatBot injured)
                || !injured.isAlive() || !b.sameUnit(injured) || injured.service.down<=0) {
            clearPatient();
            return false;
        }
        if(BotTeam.treat(b,injured)) {
            clearPatient();
            b.getNavigation().stop();
            return true;
        }
        if (b.tickCount >= assignedUntil) return deferPatient(b);
        if (b.distanceToSqr(injured) <= 16 && b.hasLineOfSight(injured)) {
            // In aid range but on cooldown: wait in place rather than mark the patient unreachable.
            stalledApproaches = 0;
            medicPosition = b.position();
            if (!b.getNavigation().isDone()) b.getNavigation().stop();
        } else if (b.tickCount % 10 == 0) {
            boolean moving = medicPosition == null || b.position().distanceToSqr(medicPosition) >= .09;
            medicPosition = b.position();
            if (b.getNavigation().moveTo(injured, 1.22) && moving) stalledApproaches = 0;
            else if (++stalledApproaches >= 3) return deferPatient(b);
        }
        b.activity("healing");
        return true;
    }

    private void clearPatient() {
        patient = null;
        medicPosition = null;
        stalledApproaches = 0;
    }

    private boolean deferPatient(CombatBot medic) {
        failedPatients.values().removeIf(until -> until <= medic.tickCount);
        if (failedPatients.size() >= 8) failedPatients.remove(failedPatients.keySet().iterator().next());
        failedPatients.put(patient, medic.tickCount + 120);
        clearPatient();
        medic.getNavigation().stop();
        return false;
    }

    private boolean canAttend(CombatBot medic, CombatBot casualty) {
        return medic.tickCount >= failedPatients.getOrDefault(casualty.getUUID(), 0);
    }

    private void coordinate(CombatBot leader) {
        var peers=members(leader);
        peers.removeIf(m -> !SquadAI.linked(leader,m));
        if(depot!=null)for(var m:peers)if(m.orders().supply==null) {
            m.service.depot=depot;
            m.service.depotTime=depotTime;
        }
        var wounded=leader.level().getEntitiesOfClass(CombatBot.class,leader.getBoundingBox().inflate(64),
                m -> m.isAlive() && m.service.down>0 && leader.sameUnit(m) && SquadAI.linked(leader,m));
        wounded.sort(Comparator.comparingInt(m -> m.service.down));
        for(var casualty:wounded) {
            if(peers.stream().anyMatch(m -> casualty.getUUID().equals(m.service.patient)))continue;
            peers.stream().filter(m -> m.role().equals("medic") && m.service.patient==null && !m.isPassenger()
                    && m.orders().personal()==BotOrders.Personal.GROUP && m.orders().route()==BotOrders.Route.FREE
                    && m.service.canAttend(m, casualty) && BotRecovery.supplies(m)>=0)
                    .min(Comparator.comparingDouble(m -> m.distanceToSqr(casualty))).ifPresent(m -> {
                m.service.patient=casualty.getUUID();
                m.service.assignedUntil=m.tickCount+160;
                m.service.stalledApproaches = 0;
                m.service.medicPosition = m.position();
                log(leader,"Медик направлен к "+casualty.blockPosition().toShortString());
                leader.activity("signal");
            });
        }
    }

    void forgetDepot() { depot=null;depotTime=0; }

    BlockPos supply(CombatBot b) {
        if(b.orders().supply!=null)return b.orders().supply;
        return b.level().getGameTime()<depotTime?depot:null;
    }
    private static final String[] VOICES={"david","zira","mark"};
    private static final Map<net.minecraft.world.level.Level,Map<Long,Long>> traffic=new WeakHashMap<>();

    void call(CombatBot b,String cue) {
        if(!RadioConfig.VOICES.get() || b.tickCount<nextCall || b.level().isClientSide)return;
        long now=b.level().getGameTime();
        var cells=traffic.computeIfAbsent(b.level(),l -> new HashMap<>());
        cells.values().removeIf(until -> until<=now);
        long cell=net.minecraft.world.level.ChunkPos.asLong(b.getBlockX()>>5,b.getBlockZ()>>5);
        if(cells.containsKey(cell))return;
        cells.put(cell,now+45);
        nextCall=b.tickCount+120;
        String voice=VOICES[Math.floorMod(b.getUUID().hashCode(),VOICES.length)];
        b.playSound(net.minecraft.sounds.SoundEvent.createVariableRangeEvent(FieldRadio.id(cue+voice)),.85f,1);
    }

    static int watch(ServerPlayer player,boolean on) {
        if(on) observers.add(player); else observers.remove(player);
        player.displayClientMessage(Component.literal(on?"ИИ · Наведи прицел на бойца":"Наблюдение выключено"),true);
        return 1;
    }

    static CombatBot aimed(ServerPlayer p) {
        var eye=p.getEyePosition();
        var end=eye.add(p.getLookAngle().scale(96));
        var hit=net.minecraft.world.entity.projectile.ProjectileUtil.getEntityHitResult(p,eye,end,
                new net.minecraft.world.phys.AABB(eye,end).inflate(1),e -> e instanceof CombatBot && e.isAlive(),96*96);
        return hit==null?null:(CombatBot)hit.getEntity();
    }

    static void display(PlayerTickEvent.Post event) {
        if(!(event.getEntity() instanceof ServerPlayer p) || p.tickCount%8!=0 || !observers.contains(p))return;
        if(!p.hasPermissions(2)){ observers.remove(p);return; }
        var b=aimed(p);
        p.displayClientMessage(Component.literal(b==null?"ИИ · Наведи прицел на бойца":describe(b)),true);
    }

    static String describe(CombatBot b) {
        var dest=b.orders().destination();
        var target=b.getTarget();
        String reason=!RadioConfig.BOTS.get() || b.isNoAi()?"ИИ выключен":b.service.down>0?"Ранен "+(b.service.down+19)/20+"с":
                b.getTeam()==null?"Нет команды":b.isPassenger()?"В транспорте":target!=null?
                (b.hasLineOfSight(target)?"Вижу ":"Нет обзора ")+target.getName().getString():
                !b.getNavigation().isDone()?"В пути":dest!=null && dest.distToCenterSqr(b.position())>16?"Нет активного пути":"На месте";
        return b.unit()+" "+b.role()+" · "+b.orders().route()+" "+b.activity()+" · "+reason+
                (dest==null?"":" → "+dest.toShortString())+" · HP "+(int)b.getHealth()+" · "+b.loadedRounds();
    }

    static int history(ServerPlayer p) {
        var b=aimed(p);
        if(b==null){p.sendSystemMessage(Component.literal("Наведи прицел на бойца"));return 0;}
        var s=b.service;
        p.sendSystemMessage(Component.literal(describe(b)+" · "+s.rank()+" · Победы "+s.kills+" · Лечение "+s.assists+" · Ранения "+s.wounds+" · Опасные места "+s.danger.size()));
        for(String line:s.journal)p.sendSystemMessage(Component.literal(line));
        return 1;
    }

    String rank() {
        int xp=kills*3+assists*2;
        return xp>=45?"Сержант":xp>=18?"Младший сержант":xp>=6?"Ефрейтор":"Рядовой";
    }

    void log(CombatBot b,String text) {
        if(journal.size()>=8)journal.removeFirst();
        journal.addLast(b.level().getGameTime()+" · "+text);
    }

    void mark(BlockPos p,long now) {
        danger.entrySet().removeIf(e -> e.getValue()<=now || e.getKey().distSqr(p)<16);
        if(danger.size()>=12)danger.remove(danger.keySet().iterator().next());
        danger.put(p.immutable(),now+2400);
    }

    int penalty(BlockPos p,long now) {
        for(var e:danger.entrySet())if(e.getValue()>now && e.getKey().distSqr(p)<36)return 36;
        return 0;
    }

    static void wound(LivingDamageEvent.Pre event) {
        if(!(event.getEntity() instanceof CombatBot b) || !RadioConfig.WOUNDS.get() || !RadioConfig.BOTS.get()
                || b.getTeam()==null || b.isPassenger() || b.service.down>0 || b.getHealth()<4
                || !(event.getSource().getEntity() instanceof LivingEntity) || event.getNewDamage()<b.getHealth()
                || event.getNewDamage()>=b.getHealth()+b.getMaxHealth() || event.getSource().is(net.minecraft.tags.DamageTypeTags.BYPASSES_INVULNERABILITY))return;
        event.setNewDamage(b.getHealth()-1);
        b.service.down=600;
        b.service.wounds++;
        b.service.call(b,"medic");
        b.service.log(b,"Тяжёлое ранение");
        b.setTarget(null);
        b.getNavigation().stop();
    }

    boolean incapacitated(CombatBot b) {
        if(down<=0)return false;
        if(b.getHealth()>=4 || !RadioConfig.WOUNDS.get()) {
            down=0;carrier=null;
            b.setProne(false);
            log(b,"Возвращение в строй");
            return false;
        }
        b.setTarget(null);
        b.setAggressive(false);
        b.getNavigation().stop();
        if(!b.prone())b.setProne(true);
        b.activity("wounded");
        if(carrier!=null) {
            var p=b.level().getPlayerByUUID(carrier);
            if(p==null || !p.isAlive() || p.isSpectator() || p.distanceToSqr(b)>16 || !BotOrders.canCommand(b,p))carrier=null;
            else if(p.distanceToSqr(b)>2) {
                var step=p.position().subtract(b.position()).normalize().scale(.19);
                b.move(net.minecraft.world.entity.MoverType.SELF,step);
            }
        }
        if(--down==0)b.hurt(b.damageSources().genericKill(),Float.MAX_VALUE);
        return true;
    }

    static void damage(LivingDamageEvent.Post event) {
        if(!(event.getEntity() instanceof CombatBot b) || event.getNewDamage()<=0)return;
        long now=b.level().getGameTime();
        b.service.mark(b.blockPosition(),now);
        if(!RadioConfig.SQUADS.get() || b.tickCount<b.service.nextReport)return;
        b.service.nextReport=b.tickCount+40;
        for(var peer:members(b))if(SquadAI.linked(b,peer))peer.service.mark(b.blockPosition(),now);
    }

    static List<CombatBot> members(CombatBot b) {
        return b.level().getEntitiesOfClass(CombatBot.class,b.getBoundingBox().inflate(64),
                m -> m!=b && m.isAlive() && m.service.down==0 && b.sameUnit(m));
    }

    static void death(LivingDeathEvent event) {
        if(event.getSource().getEntity() instanceof CombatBot killer && CombatBot.enemyFaction(killer,event.getEntity())) {
            killer.service.kills++;
            killer.service.log(killer,"Победа · "+event.getEntity().getName().getString());
        }
        if(!(event.getEntity() instanceof CombatBot b) || !b.role().equals("commander") || b.unit().isEmpty()
                || !RadioConfig.SQUADS.get() || !RadioConfig.BOTS.get())return;
        var peers=members(b);
        if(peers.stream().anyMatch(m -> m.role().equals("commander")))return;
        peers.stream().filter(m -> m.role().equals("soldier")).max(Comparator.comparingInt((CombatBot m) ->
                m.training()*10+m.service.kills+m.service.assists).thenComparingDouble(m -> m.getHealth())).ifPresent(m -> {
            m.profile("commander",m.unit());
            m.service.call(m,"lead");
            for(var ally:peers)ally.service.log(ally,"Смена командира · "+m.getName().getString());
        });
    }

    void tick(CombatBot b) {
        if(b.tickCount%20!=0)return;
        if(b.orders().supply!=null) {
            depot=b.orders().supply;
            depotTime=b.level().getGameTime()+1200;
        } else if(b.level().getGameTime()>=depotTime)depot=null;
        danger.values().removeIf(expiry -> expiry<=b.level().getGameTime());
        String current=b.orders().route()+" "+b.activity()+" "+b.orders().mission;
        if(!current.equals(previous)){
            if(!previous.startsWith("MOVE") && b.orders().route()==BotOrders.Route.MOVE)call(b,"move");
            previous=current;log(b,current);
        }
        if(!RadioConfig.SQUADS.get() || !b.role().equals("commander") || b.unit().isEmpty())return;
        coordinate(b);
        var target=b.getTarget();
        if(target==null || !b.hasLineOfSight(target))return;
        call(b,"contact");
        for(var m:members(b)) {
            if(m.orders().personal()!=BotOrders.Personal.GROUP || m.orders().returnFire() || !SquadAI.linked(b,m)
                    || !m.orders().canEngage(m,target) || !CombatBot.hostile(m,target)
                    || !CombatBot.launcherTargetAllowed(m.getMainHandItem(),target) || m.getTarget()!=null)continue;
            if(m.hasLineOfSight(target)) {
                m.squad.observe(m,target);
                m.setTarget(target);
            } else m.hearing.remember(m,target.blockPosition(),m.tickCount+140);
        }
    }

    void save(CompoundTag root) {
        var tag=new CompoundTag();
        tag.putInt("Kills",kills);tag.putInt("Aid",assists);tag.putInt("Wounds",wounds);tag.putInt("Down",down);
        danger.forEach((p,time)->tag.putLong("P"+p.asLong(),time));
        if(depot!=null){tag.putLong("Depot",depot.asLong());tag.putLong("DepotTime",depotTime);}
        root.put("FieldService",tag);
    }

    void load(CompoundTag root) {
        var tag=root.getCompound("FieldService");
        kills=tag.getInt("Kills");assists=tag.getInt("Aid");wounds=tag.getInt("Wounds");down=tag.getInt("Down");
        depot=tag.contains("Depot")?BlockPos.of(tag.getLong("Depot")):null;
        depotTime=tag.getLong("DepotTime");
        danger.clear();
        for(String key:tag.getAllKeys())if(key.startsWith("P") && danger.size()<12) {
            try {danger.put(BlockPos.of(Long.parseLong(key.substring(1))),tag.getLong(key));}
            catch(NumberFormatException ignored){}
        }
    }
}
