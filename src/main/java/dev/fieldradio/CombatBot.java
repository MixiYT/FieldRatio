package dev.fieldradio;

import net.minecraft.core.BlockPos;

import com.atsuishio.superbwarfare.data.gun.GunData;
import com.atsuishio.superbwarfare.data.gun.GunProp;
import com.atsuishio.superbwarfare.item.gun.GunItem;
import java.util.Comparator;
import java.util.UUID;
import com.atsuishio.superbwarfare.entity.vehicle.base.VehicleEntity;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.network.syncher.EntityDataSerializers;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.SimpleMenuProvider;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.PathfinderMob;
import net.minecraft.world.entity.ai.attributes.AttributeSupplier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.ai.goal.FloatGoal;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.ResolvableProfile;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.scores.PlayerTeam;
import net.neoforged.fml.ModList;
import net.neoforged.neoforge.event.entity.living.LivingIncomingDamageEvent;

final class CombatBot extends PathfinderMob {
    private static final EntityDataAccessor<String> UNIT = SynchedEntityData.defineId(CombatBot.class, EntityDataSerializers.STRING);
    private static final EntityDataAccessor<String> ROLE = SynchedEntityData.defineId(CombatBot.class, EntityDataSerializers.STRING);
    private static final EntityDataAccessor<String> ACTIVITY = SynchedEntityData.defineId(CombatBot.class, EntityDataSerializers.STRING);
    private int activityUntil;
    int nextAid, nextWork;
    String unit() { return entityData.get(UNIT); }
    String role() { return entityData.get(ROLE); }
    String activity() { return entityData.get(ACTIVITY); }
    void activity(String value) { entityData.set(ACTIVITY, value); activityUntil = tickCount + 55; }
    void profile(String role, String unit) {
        if (!BotTeam.ROLES.contains(role) || !unit.matches("[\\p{L}\\p{N} _-]{0,16}")) return;
        entityData.set(UNIT, unit.strip());
        entityData.set(ROLE, role);
    }

    boolean sameUnit(CombatBot other) {
        return getTeam() != null && getTeam() == other.getTeam() && unit().equals(other.unit());
    }
    private static final EntityDataAccessor<CompoundTag> SKIN =
            SynchedEntityData.defineId(CombatBot.class, EntityDataSerializers.COMPOUND_TAG);
    private static final EntityDataAccessor<Integer> RELOAD_DURATION =
            SynchedEntityData.defineId(CombatBot.class, EntityDataSerializers.INT);
    private static final EntityDataAccessor<java.util.Optional<UUID>> COMMANDER =
            SynchedEntityData.defineId(CombatBot.class, EntityDataSerializers.OPTIONAL_UUID);
    private static final EntityDataAccessor<String> ORDER_LABEL =
            SynchedEntityData.defineId(CombatBot.class, EntityDataSerializers.STRING);
    private static final EntityDataAccessor<Boolean> PRONE =
            SynchedEntityData.defineId(CombatBot.class, EntityDataSerializers.BOOLEAN);
    private static final net.minecraft.world.entity.ai.attributes.AttributeModifier CRAWL_SPEED =
            new net.minecraft.world.entity.ai.attributes.AttributeModifier(FieldRadio.id("crawl_speed"), -.62,
                    net.minecraft.world.entity.ai.attributes.AttributeModifier.Operation.ADD_MULTIPLIED_TOTAL);
    private int commandedStance;
    private int weaponCarry;

    void weaponCarry(int mode) { weaponCarry = mode; peacefulTicks = 0; updateRestPose(); }
    private int meleeAt;
    private java.util.UUID launcherLock;
    private int launcherLockSince, minigunSpin;
    private int training;
    void setTraining(int value) { training = Math.clamp(value, 1, 5); }
    int training() { return training == 0 ? RadioConfig.TRAINING.get() : training; }
    BotSkill skill() { return BotSkill.of(training()); }
    private long dropUntil, nextDrop;
    private LivingEntity sharedContact;
    private int sharedUntil;
    private long standUntil, underFireUntil;
    final ShotMemory hearing=new ShotMemory();
    final BotPerception perception = new BotPerception();

    void duckUnderFire() { if (commandedStance == 0 && !prone()) crouch(true); }
    final SquadAI squad = new SquadAI();
    final BotRecovery recovery = new BotRecovery();
    private final DangerAI dangerAI = new DangerAI();
    final DefensePositions defensePositions = new DefensePositions();
    private final BattleEngineering engineering = new BattleEngineering();
    private final BotLearning learning = new BotLearning();
    private int learningChoice;
    final DefenseAI defense = new DefenseAI();
    final AssaultAI assault = new AssaultAI();
    private static final EntityDataAccessor<Integer> COVER_SIDE =
            SynchedEntityData.defineId(CombatBot.class, EntityDataSerializers.INT);
    int coverSide() { return entityData.get(COVER_SIDE); }
    Vec3 coverOrigin;
    static final int PACK_SIZE = 18;
    final net.minecraft.world.SimpleContainer pack = new net.minecraft.world.SimpleContainer(PACK_SIZE);
    private int switchAfter;
    private static final EntityDataAccessor<Boolean> BLIND =
            SynchedEntityData.defineId(CombatBot.class, EntityDataSerializers.BOOLEAN);
    boolean blindPose() { return entityData.get(BLIND); }
    private float low, previousLow;
    private int crouchUntil;
    private static final net.minecraft.world.entity.ai.attributes.AttributeModifier SNEAK_SPEED =
            new net.minecraft.world.entity.ai.attributes.AttributeModifier(FieldRadio.id("sneak_speed"), -.42,
                    net.minecraft.world.entity.ai.attributes.AttributeModifier.Operation.ADD_MULTIPLIED_TOTAL);

    float lowPose(float delta) {
        float t = Mth.lerp(delta, previousLow, low);
        return t * t * (3 - 2 * t);
    }

    private void crouch(boolean wanted) {
        if (prone()) return;
        var standing = net.minecraft.world.entity.Pose.STANDING;
        var down = net.minecraft.world.entity.Pose.CROUCHING;
        if (!wanted && getPose() == down && !isPassenger() && !isInWater()
                && !level().noCollision(this, getDefaultDimensions(standing).makeBoundingBox(position()).deflate(.001))) return;
        if (wanted == (getPose() == down) && wanted == isShiftKeyDown()) return;
        setShiftKeyDown(wanted);
        if (wanted || getPose() == down) setPose(wanted ? down : standing);
        var speed = getAttribute(Attributes.MOVEMENT_SPEED);
        speed.removeModifier(SNEAK_SPEED.id());
        if (wanted) speed.addTransientModifier(SNEAK_SPEED);
    }

    private float proneBlend, previousProneBlend;
    private static final EntityDataAccessor<Boolean> RELAXED =
            SynchedEntityData.defineId(CombatBot.class, EntityDataSerializers.BOOLEAN);
    private static final EntityDataAccessor<Integer> CARRY_STYLE =
            SynchedEntityData.defineId(CombatBot.class, EntityDataSerializers.INT);
    private static final Style[] STYLES = Style.values();
    private float restBlend, previousRestBlend, motionBlend, previousMotionBlend;
    private int peacefulTicks;
    private static final byte FIRE_ANIMATION = 90;
    private static final int RECOIL_TICKS = 5;

    enum Style {
        RIFLE(15, 42, 3, 5, 14), SHOTGUN(6, 18, 1, 16, 8),
        SNIPER(32, 58, 1, 29, 13), SUPPORT(23, 50, 7, 4, 25),
        SMG(9, 28, 5, 4, 12), PISTOL(10, 25, 2, 8, 10), LAUNCHER(22, 43, 1, 40, 20);
        final int distance, range, burst, interval, recovery;
        Style(int distance, int range, int burst, int interval, int recovery) {
            this.distance = distance;
            this.range = range;
            this.burst = burst;
            this.interval = interval;
            this.recovery = recovery;
        }
    }

    record Handling(int optimal, int range, int drawTicks, int aimTicks, int sprintTicks,
                    float interval, float vertical, float horizontal, float proneFactor, float weight) {}
    private Handling handling;
    private float cadence;
    int weaponRange() { return handling == null ? carryStyle().range : handling.range(); }

    private ItemStack activeGun = ItemStack.EMPTY;
    private Style style = Style.RIFLE;
    private int burstShots, nextShot, reloadDone, burstLength;
    private LivingEntity tracking;
    private int reactionUntil;

    BotArtillery artillery;
    int lastSupplyWarning = -200;
    final BotService service = new BotService();
    private boolean lossReported;
    private int recoilTicks, reloadAnimationTicks, cycleTicks;
    private float aimPose, previousAimPose;
    private final BotOrders orders = new BotOrders();
    private final FootWaypoint footWaypoint = new FootWaypoint();
    private final ObjectiveLevels objectiveLevels = new ObjectiveLevels();
    private final DefenseObjective defenseObjective = new DefenseObjective();
    private final BotDrive driving = new BotDrive();

    CombatBot(EntityType<? extends PathfinderMob> type, Level level) {
        super(type, level);
        if(getNavigation() instanceof net.minecraft.world.entity.ai.navigation.GroundPathNavigation ground)ground.setCanOpenDoors(true);
        lookControl = new net.minecraft.world.entity.ai.control.LookControl(this) {
            @Override protected boolean resetXRotOnTick() { return false; }
        };
    }

    static AttributeSupplier.Builder attributes() {
        return Mob.createMobAttributes().add(Attributes.MAX_HEALTH, 24)
                .add(Attributes.MOVEMENT_SPEED, 0.30).add(Attributes.FOLLOW_RANGE, 60)
                .add(Attributes.ATTACK_DAMAGE, 2);
    }

    @Override protected void registerGoals() {
        goalSelector.addGoal(0,new FloatGoal(this));
        goalSelector.addGoal(1,new net.minecraft.world.entity.ai.goal.OpenDoorGoal(this,true) {
            @Override public void stop() {
                var self=CombatBot.this;
                if(!self.level().getEntitiesOfClass(CombatBot.class,new net.minecraft.world.phys.AABB(doorPos).inflate(3),
                        b -> b!=self && b.isAlive() && self.isAlliedTo(b) && !b.getNavigation().isDone()
                        && b.position().subtract(net.minecraft.world.phys.Vec3.atCenterOf(doorPos))
                        .dot(self.position().subtract(net.minecraft.world.phys.Vec3.atCenterOf(doorPos)))<0).isEmpty())return;
                super.stop();
            }
        });
    }

    @Override protected void defineSynchedData(SynchedEntityData.Builder builder) {
        super.defineSynchedData(builder);
        builder.define(SKIN, new CompoundTag());
        builder.define(RELOAD_DURATION, 0);
        builder.define(COMMANDER, java.util.Optional.empty());
        builder.define(ORDER_LABEL, "free");
        builder.define(UNIT, "");
        builder.define(ROLE, "soldier");
        builder.define(ACTIVITY, "");
        builder.define(PRONE, false);
        builder.define(RELAXED, false);
        builder.define(CARRY_STYLE, Style.RIFLE.ordinal());
        builder.define(BLIND, false);
        builder.define(COVER_SIDE, 0);
    }

    @Override public void tick() {
        super.tick();
        if (prone()) setBoundingBox(makeBoundingBox());
        if (!level().isClientSide) {
            updateRestPose();
            if (tickCount % 1200 == 0 && !skinData().isEmpty() && !skinData().contains("url")) resolveSkin();
        }
        if (level().isClientSide) {
            previousRestBlend = restBlend;
            restBlend = Mth.approach(restBlend, resting() ? 1f : 0f, resting() ? .045f : .18f);
            previousMotionBlend = motionBlend;
            float speed = (float) Math.sqrt((getX() - xo) * (getX() - xo) + (getZ() - zo) * (getZ() - zo));
            motionBlend = Mth.lerp(.22f, motionBlend, Mth.clamp(speed * 4f, 0, 1));

            previousLow = low;
            low = Mth.approach(low, isCrouching() && !isPassenger() && !prone() ? 1f : 0f, .18f);
            previousProneBlend = proneBlend;
            proneBlend = Mth.approach(proneBlend, prone() ? 1f : 0f, .09f);
            previousAimPose = aimPose;
            aimPose = Mth.approach(aimPose, isAggressive() ? 1f : 0f, 0.3f);
            if (recoilTicks > 0) recoilTicks--;
            if (cycleTicks>0)cycleTicks--;
            reloadAnimationTicks = entityData.get(RELOAD_DURATION) > 0 ? reloadAnimationTicks + 1 : 0;
        }
    }

    @Override public void handleEntityEvent(byte event) {
        if (event == FIRE_ANIMATION) {recoilTicks = RECOIL_TICKS;cycleTicks=15;}
        else super.handleEntityEvent(event);
    }

    boolean resting() { return entityData.get(RELAXED); }
    Style carryStyle() { return STYLES[entityData.get(CARRY_STYLE)]; }
    boolean sidearm() { return carryStyle() == Style.PISTOL; }

    float restPose(float delta) {
        float blend = Mth.lerp(delta, previousRestBlend, restBlend);
        return blend * blend * (3 - 2 * blend);
    }

    float motionPose(float delta) { return Mth.lerp(delta, previousMotionBlend, motionBlend); }

    void updateRestPose() {
        var weapon = getMainHandItem();
        Style carry = weapon.getItem() instanceof GunItem ? sbwStyle(weapon)
                : ModList.get().isLoaded("tacz") && TaczSupport.supports(weapon) ? TaczSupport.style(weapon) : Style.RIFLE;
        entityData.set(CARRY_STYLE, carry.ordinal());
        boolean defensive = orders.returnFire();
        boolean quietRoute = switch (orders.route()) {
            case FREE, MOVE, PATROL, HOLD -> true;
            default -> false;
        };
        boolean combatMission = orders.mission == BotOrders.Action.DEFEND || orders.mission == BotOrders.Action.ASSAULT;
        boolean travel = orders.route() == BotOrders.Route.MOVE && orders.mission == null;
        boolean idle = RadioConfig.BOTS.get() && !activity().equals("post") && !isPassenger() && onGround() && !isInWater() && !isOnFire()
                && !prone() && !weapon.isEmpty() && !isAggressive() && getTarget() == null && artillery == null
                && reloadDone == 0 && !hearing.active(this) && !activity().equals("falling_back")
                && !combatMission && (travel || weaponCarry >= 0 && (weaponCarry > 0 || defensive || quietRoute))
                && getLastHurtByMob() == null && level().getGameTime() >= underFireUntil;
        if (getLastHurtByMob() != null && tickCount - getLastHurtByMobTimestamp() >= 200) setLastHurtByMob(null);
        if (!idle) peacefulTicks = 0;
        else peacefulTicks++;
        if (!defensive && peacefulTicks >= 60 && tickCount % 10 == 0) {
            boolean danger = !level().getEntitiesOfClass(LivingEntity.class, getBoundingBox().inflate(48),
                    enemy -> hostile(this, enemy) && hasLineOfSight(enemy)).isEmpty()
                    || !level().getEntitiesOfClass(net.minecraft.world.entity.projectile.Projectile.class,
                        getBoundingBox().inflate(8), projectile -> projectile.getDeltaMovement().lengthSqr() > .04
                            && projectile.getOwner() instanceof LivingEntity shooter && hostile(this, shooter)).isEmpty();
            if (danger) peacefulTicks = 0;
        }
        entityData.set(RELAXED, idle && peacefulTicks >= (travel || weaponCarry > 0 ? 1 : 60));
    }

    float aimPose(float partialTick) { return Mth.lerp(partialTick, previousAimPose, aimPose); }

    float cyclePose(float delta) {
        float t=Mth.clamp((11-cycleTicks+delta)/11,0,1);
        return Mth.sin(t*Mth.PI);
    }

    float firePhase(float partialTick) {
        return recoilTicks<=0 ? -1 : (RECOIL_TICKS-recoilTicks+partialTick)/RECOIL_TICKS;
    }

    float recoilPose(float partialTick) {
        return BotMotion.pulse(Mth.clamp((RECOIL_TICKS - recoilTicks + partialTick) / RECOIL_TICKS, 0, 1));
    }

    float reloadPose(float partialTick) {
        int duration = entityData.get(RELOAD_DURATION);
        return duration == 0 ? -1 : Mth.clamp((reloadAnimationTicks + partialTick) / duration, 0, 1);
    }

    CompoundTag skinData() { return entityData.get(SKIN); }
    void copySkin(CompoundTag skin) { entityData.set(SKIN, skin.copy()); resolveSkin(); }
    BotOrders orders() { return orders; }
    BotDrive driving() { return driving; }
    UUID commander() { return entityData.get(COMMANDER).orElse(null); }
    void setCommander(UUID id) { entityData.set(COMMANDER, java.util.Optional.ofNullable(id)); }

    void releaseVehicle() {
        if (getVehicle() instanceof PostEntity) stopRiding();
        if (getVehicle() instanceof VehicleEntity vehicle) {
            BotVehicle.clearInput(this, vehicle);
            if (!BotVehicle.safeToDismount(vehicle)) return;
            stopRiding();
        }
    }

    void setSkinName(String name) {
        var skin = new CompoundTag();
        skin.putString("name", name);
        entityData.set(SKIN, skin);
        resolveSkin();
    }

    private void resolveSkin() {
        var name = skinData().getString("name");
        if (name.isEmpty() || skinData().getString("url").startsWith("https://textures.minecraft.net/texture/") || !(level() instanceof ServerLevel level)) return;
        var server = level.getServer();
        var online = server.getPlayerList().getPlayerByName(name);
        if (online != null && online.getGameProfile().getProperties().containsKey("textures")) {
            storeSkin(new ResolvableProfile(online.getGameProfile()));
        }
        SkinLookup.fetch(name).thenAcceptAsync(lookup -> {
            if (!isRemoved() && skinData().getString("name").equals(name)) {
                lookup.ifPresent(value -> {
                    var skin = skinData().copy();
                    skin.putString("url", value.url());
                    skin.putBoolean("slim", value.slim());
                    entityData.set(SKIN, skin);
                });
            }
        }, server);
    }

    private void storeSkin(ResolvableProfile profile) {
        ResolvableProfile.CODEC.encodeStart(NbtOps.INSTANCE, profile).result().ifPresent(encoded -> {
            var skin = skinData().copy();
            skin.put("profile", encoded);
            entityData.set(SKIN, skin);
        });
    }

    @Override public void addAdditionalSaveData(CompoundTag tag) {
        super.addAdditionalSaveData(tag);
        if (!skinData().isEmpty()) tag.put("fieldradio_skin", skinData().copy());
        if (commander() != null) tag.putUUID("fieldradio_commander", commander());
        tag.put("fieldradio_orders", orders.save());
        tag.putString("fieldradio_unit", unit());
        tag.putString("fieldradio_role", role());
        var bag = new CompoundTag();
        net.minecraft.world.ContainerHelper.saveAllItems(bag, pack.getItems(), registryAccess());
        tag.put("fieldradio_pack", bag);
        tag.putBoolean("fieldradio_prone", prone());
        tag.putInt("fieldradio_stance", commandedStance);
        tag.putInt("fieldradio_weapon_carry", weaponCarry);
        if (training != 0) tag.putInt("fieldradio_training", training);
        service.save(tag);
        tag.put("fieldradio_learning", learning.save());
    }

    @Override public void readAdditionalSaveData(CompoundTag tag) {
        super.readAdditionalSaveData(tag);
        training = tag.contains("fieldradio_training") ? Math.clamp(tag.getInt("fieldradio_training"), 1, 5) : 0;
        service.load(tag);
        learning.load(tag.getCompound("fieldradio_learning"));
        setCommander(tag.hasUUID("fieldradio_commander") ? tag.getUUID("fieldradio_commander") : null);
        orders.load(tag.getCompound("fieldradio_orders"));
        profile(tag.getString("fieldradio_role"), tag.getString("fieldradio_unit"));
        pack.clearContent();
        net.minecraft.world.ContainerHelper.loadAllItems(tag.getCompound("fieldradio_pack"), pack.getItems(), registryAccess());
        commandedStance = Math.clamp(tag.getInt("fieldradio_stance"), -1, 1);
        weaponCarry = Math.clamp(tag.getInt("fieldradio_weapon_carry"), -1, 1);
        var crawlSpeed = getAttribute(Attributes.MOVEMENT_SPEED);
        if (crawlSpeed != null) crawlSpeed.removeModifier(CRAWL_SPEED.id());
        if (tag.getBoolean("fieldradio_prone")) {
            entityData.set(PRONE, true);
            setPose(net.minecraft.world.entity.Pose.SWIMMING);
            if (crawlSpeed != null) crawlSpeed.addTransientModifier(CRAWL_SPEED);
        } else {
            entityData.set(PRONE, false);
        }
        if (tag.contains("fieldradio_skin", Tag.TAG_COMPOUND)) {
            entityData.set(SKIN, tag.getCompound("fieldradio_skin").copy());
            resolveSkin();
        }
    }

    @Override protected void dropCustomDeathLoot(ServerLevel level, net.minecraft.world.damagesource.DamageSource source, boolean recentlyHit) {
        super.dropCustomDeathLoot(level, source, recentlyHit);
        for (int i = 0; i < PACK_SIZE; i++) {
            var stack = pack.removeItemNoUpdate(i);
            if (!stack.isEmpty() && !net.minecraft.world.item.enchantment.EnchantmentHelper.has(stack,
                    net.minecraft.world.item.enchantment.EnchantmentEffectComponents.PREVENT_EQUIPMENT_DROP)) spawnAtLocation(stack);
        }
    }

    boolean chooseWeapon(double distance) {
        var current = getMainHandItem();
        boolean armed = supportsWeapon(current);
        boolean empty = !armed || (current.getItem() instanceof GunItem ? needsSbwAmmo(current) : TaczSupport.empty(current));
        if (!empty && tickCount < switchAfter) return false;
        int preferred = handling == null ? style.distance : handling.optimal();
        double best = empty ? Double.MAX_VALUE : Math.abs(preferred - distance) - 5;
        int selected = -1;
        for (int i = 0; i < PACK_SIZE; i++) {
            var spare = pack.getItem(i);
            if (!supportsWeapon(spare) || spare.getCount() != 1) continue;
            boolean sbw = spare.getItem() instanceof GunItem;
            if (sbw ? needsSbwAmmo(spare) : TaczSupport.empty(spare)) continue;
            var profile = sbw ? sbwStyle(spare) : TaczSupport.style(spare);
            int optimal = sbw ? profile.distance : TaczSupport.preferredDistance(spare, profile.distance);
            double score = Math.abs(optimal - distance);
            if (score < best) { best = score; selected = i; }
        }
        if (selected < 0) return false;
        var spare = pack.removeItemNoUpdate(selected);
        pack.setItem(selected, current);
        equip(spare);
        setDropChance(EquipmentSlot.MAINHAND, 1);
        switchAfter = tickCount + 80;
        return true;
    }

    void equip(ItemStack gun) {
        setItemSlot(EquipmentSlot.MAINHAND, gun);
        setDropChance(EquipmentSlot.MAINHAND, 0);
        setPersistenceRequired();
        getNavigation().setCanFloat(true);
    }

    static boolean supportsWeapon(ItemStack stack) {
        return stack.getItem() instanceof GunItem || ModList.get().isLoaded("tacz") && TaczSupport.supports(stack);
    }

    @Override protected InteractionResult mobInteract(Player player, InteractionHand hand) {
        if (player.getItemInHand(hand).getItem() instanceof BotSpawner) return BotSpawner.copy(this, player, hand);
        if (hand != InteractionHand.MAIN_HAND || player.isSpectator() || !BotOrders.canCommand(this, player)) {
            return super.mobInteract(player, hand);
        }
        if (player instanceof net.minecraft.server.level.ServerPlayer serverPlayer) {
            if (service.down>0 && player.isShiftKeyDown() && player.getMainHandItem().isEmpty()) {
                service.carrier=player.getUUID().equals(service.carrier)?null:player.getUUID();
                serverPlayer.displayClientMessage(net.minecraft.network.chat.Component.literal(service.carrier==null?"Отпустили бойца":"Перетаскивание"),true);
                return InteractionResult.SUCCESS;
            }
            serverPlayer.openMenu(new SimpleMenuProvider((id, inventory, owner) -> new BotMenu(id, inventory, this),
                    getName()), buffer -> buffer.writeVarInt(getId()));
        }
        return InteractionResult.sidedSuccess(level().isClientSide);
    }

    @Override public boolean startRiding(Entity mount, boolean force) {
        if (!level().isClientSide && mount instanceof VehicleEntity vehicle) {
            if (BotSeats.freeSeat(vehicle, false, 0) < 0) return false;
            BotSeats.protect(vehicle, level().getGameTime() + 40);
        }
        return super.startRiding(mount, force);
    }

    void assign(PlayerTeam team) {
        level().getScoreboard().addPlayerToTeam(getScoreboardName(), team);
    }

    @Override public Component getName() {
        var team = getTeam();
        return hasCustomName() || team == null ? super.getName()
                : Component.translatable("entity.fieldradio.combat_bot.team", team.getDisplayName());
    }

    @Override public boolean isAlliedTo(net.minecraft.world.entity.Entity other) {
        return super.isAlliedTo(other) || level() instanceof ServerLevel server
                && getTeam() != null && other.getTeam() != null
                && Alliances.of(server).has(getTeam().getName(), other.getTeam().getName());
    }

    static boolean hostile(CombatBot bot, LivingEntity target) {
        return target.isAlive() && enemyFaction(bot,target);
    }

    static boolean enemyFaction(CombatBot bot, LivingEntity target) {
        if (target == bot || (target.getTeam() == null && target.getUUID().equals(bot.commander()))
                || target.isSpectator()
                || bot.getTeam() == null || bot.isAlliedTo(target)) {
            return false;
        }
        if (target instanceof Player player) {
            return (!player.isCreative() || RadioConfig.BOTS_TARGET_CREATIVE.get())
                    && (target.getTeam() != null || RadioConfig.BOTS_TARGET_UNASSIGNED.get());
        }
        return target.getTeam() != null || RadioConfig.MONSTERS.get() && BotTeam.monster(target);
    }

    boolean prone() { return entityData.get(PRONE); }

    float pronePose(float delta) {
        float blend = Mth.lerp(delta, previousProneBlend, proneBlend);
        return blend * blend * (3 - 2 * blend);
    }

    void commandProne(boolean value) {
        commandedStance = value ? 1 : -1;
        standUntil = level().getGameTime() + 200;
        setProne(value);
    }

    void updateCombatStance(LivingEntity target) {
        long now = level().getGameTime();
        if (getLastHurtByMob() != null && tickCount - getLastHurtByMobTimestamp() < 80) underFireUntil = Math.max(underFireUntil, now + 12);
        if (tickCount % 10 == 0) {
            var bullets = level().getEntitiesOfClass(net.minecraft.world.entity.projectile.Projectile.class,
                    getBoundingBox().inflate(3), shot -> shot.getDeltaMovement().lengthSqr() > .04
                            && shot.getOwner() instanceof LivingEntity shooter && hostile(this, shooter));
            if (!bullets.isEmpty()) underFireUntil = now + 80;
        }
        if (commandedStance == -1 && now >= standUntil) commandedStance = 0;
        Vec3 contact = knownPosition(target);
        boolean visible = target != null && seesContact(target);
        boolean sniping = style == Style.SNIPER && visible && distanceToSqr(contact) > 18 * 18;
        boolean sheltered = false;
        if (contact != null && commandedStance == 0 && onGround()) {
            var start = position().add(0, .85, 0);
            var toward = contact.subtract(position()).multiply(1,0,1);
            var end = start.add(toward.normalize().scale(1.65));
            sheltered = toward.lengthSqr() > 1 && !BotVehicle.visible(this, start, end)
                    && BotVehicle.visible(this, start.add(0, .7, 0), end.add(0, .7, 0));
            if (!sheltered && toward.lengthSqr() > 4) {
                var point = contact;
                sheltered = !BotVehicle.visible(this, position().add(0,.55,0), point)
                        && BotVehicle.visible(this, position().add(0,1.27,0), point);
            }
            if (sheltered) crouchUntil = tickCount + 12;
        }
        boolean lowCover = target != null && (sheltered || tickCount < crouchUntil);
        boolean moving = !getNavigation().isDone() || getDeltaMovement().horizontalDistanceSqr() > .0025;
        boolean danger = now < underFireUntil || perception.isSuppressed(this);
        boolean clearLow = visible && (danger || sniping || prone())
                && BotVehicle.visible(this, position().add(0,.44,0), BotVehicle.aimPoint(target))
                && !BotVehicle.visible(this, target.getEyePosition(), position().add(0,.3,0));
        if (danger && now >= nextDrop && commandedStance == 0) {
            nextDrop = now + 120;
            dropUntil = now + 20;
        }
        if (moving || lowCover || !clearLow) dropUntil = now;
        boolean needHeight = contact != null && commandedStance == 0 && !isPassenger()
                && !BotVehicle.visible(this, position().add(0, 1.27, 0), contact)
                && BotVehicle.visible(this, position().add(0, getDefaultDimensions(net.minecraft.world.entity.Pose.STANDING).eyeHeight(), 0), contact);
        boolean advancing = orders.route() == BotOrders.Route.MOVE && !assault.quiet(this)
                || defense.counterattacking(this);
        boolean desired = commandedStance == 1 || commandedStance == 0 && !advancing && !lowCover && !moving && !needHeight
                && clearLow && (sniping || danger && now < dropUntil);
        if (desired != prone()) setProne(desired);
        crouch(commandedStance == 0 && !advancing && !needHeight && onGround() && !isPassenger() && !isInWater()
                && (lowCover || orders.stealth || assault.quiet(this) || danger || target != null && (reloadDone > tickCount
                        || sharedContact == target && tickCount < sharedUntil)));
    }

    boolean setProne(boolean value) {
        var standing = net.minecraft.world.entity.Pose.STANDING;
        if (value && (isPassenger() || isInWater() || !onGround())) return false;
        if (!value && !level().noCollision(this, getDefaultDimensions(standing).makeBoundingBox(position()).deflate(.001))) return false;
        if (value) crouch(false);
        getAttribute(Attributes.MOVEMENT_SPEED).removeModifier(SNEAK_SPEED.id());
        setShiftKeyDown(false);
        entityData.set(PRONE, value);
        setPose(value ? net.minecraft.world.entity.Pose.SWIMMING : standing);
        setBoundingBox(makeBoundingBox());
        var speed = getAttribute(Attributes.MOVEMENT_SPEED);
        if (speed != null) {
            speed.removeModifier(CRAWL_SPEED.id());
            if (value) speed.addTransientModifier(CRAWL_SPEED);
        }
        return true;
    }

    @Override protected net.minecraft.world.phys.AABB makeBoundingBox() {
        if (!prone()) return super.makeBoundingBox();
        double yaw = Math.toRadians(yBodyRot);
        double dx = -Math.sin(yaw), dz = Math.cos(yaw);
        double centerX = getX(), centerZ = getZ();
        double halfX = Math.abs(dx) * 1.06 + Math.abs(dz) * .40;
        double halfZ = Math.abs(dz) * 1.06 + Math.abs(dx) * .40;
        return new net.minecraft.world.phys.AABB(centerX - halfX, getY(), centerZ - halfZ,
                centerX + halfX, getY() + .6, centerZ + halfZ);
    }

    @Override protected net.minecraft.world.entity.EntityDimensions getDefaultDimensions(net.minecraft.world.entity.Pose pose) {
        if (pose == net.minecraft.world.entity.Pose.SWIMMING) {
            return net.minecraft.world.entity.EntityDimensions.scalable(.6f, .60f).withEyeHeight(.44f);
        }
        if (pose == net.minecraft.world.entity.Pose.CROUCHING)
            return net.minecraft.world.entity.EntityDimensions.scalable(.6f, 1.5f).withEyeHeight(1.27f);
        return super.getDefaultDimensions(pose);
    }

    @Override protected void customServerAiStep() {
        long started = RadioDebug.start();
        try {
            if (started != 0) RadioDebug.beginAi(started);
            updateAi();
        } finally {
            if (started != 0) RadioDebug.ai(started, getId());
        }
    }

    private void updateAi() {
        super.customServerAiStep();
        if (WorldPatrols.expired(this)) { discard(); return; }
        if (tickCount >= activityUntil && !activity().isEmpty()) entityData.set(ACTIVITY, "");
        entityData.set(BLIND, false);
        entityData.set(COVER_SIDE, 0);
        coverOrigin = null;
        if (prone() && (isPassenger() || isInWater())) setProne(false);
        entityData.set(ORDER_LABEL, orders.label());
        if(service.down==0)BotSupply.tick(this);
        if (isPassenger() || isInWater() || !onGround() || !RadioConfig.BOTS.get() || getTeam() == null) crouch(false);
        else if (getTarget() == null && tickCount >= crouchUntil) crouch((orders.stealth || assault.quiet(this)) && commandedStance == 0);
        if (!RadioConfig.BOTS.get() || getTeam() == null) {
            if (getVehicle() instanceof PostEntity) stopRiding();
            getNavigation().stop();
            setTarget(null);
            setAggressive(false);
            entityData.set(RELOAD_DURATION, 0);
            if (getVehicle() instanceof VehicleEntity vehicle) BotVehicle.clearInput(this, vehicle);
            return;
        }
        if (service.incapacitated(this)) return;
        service.waiting=orders.waiting(this);
        if(service.waiting) {
            activity("waiting");
            getNavigation().stop();
        }
        service.tick(this);
        if (service.assist(this) || recovery.tick(this)) return;
        if (tickCount % 20 == 0 && !isPassenger()) BotTeam.tick(this);
        if (artillery != null && getVehicle() == null) {
            artillery.tick(this);
            return;
        }
        RadioDebug.phase("orders");
        boolean followingLeader = orders.followLeader(this);
        if (getVehicle() instanceof VehicleEntity vehicle) {
            BotVehicle.step(this, vehicle, findTarget());
            if (getVehicle() == vehicle && BotSeats.canFirePersonalWeapon(this, vehicle))
                weaponCombat(true, true);
            return;
        }
        if (orders.board(this)) return;
        if (GuardPost.operate(this)) {
            reloadDone = burstShots = 0;
            entityData.set(RELOAD_DURATION, 0);
            return;
        }
        RadioDebug.phase("defense");
        boolean reinforcing = defense.tick(this);
        if (perception.evade(this)) return;
        if (!followingLeader && !reinforcing && BattleEngineering.canSupply(this) && engineering.supply(this)) return;
        RadioDebug.phase("positions");
        boolean objectiveVisit = defenseObjective.tick(this, !followingLeader && !reinforcing);
        boolean positioning = objectiveVisit || !followingLeader && !reinforcing && defensePositions.tick(this);
        RadioDebug.phase("engineering");
        if(!reinforcing)engineering.tick(this);
        RadioDebug.phase("danger");
        if (!reinforcing && dangerAI.tick(this, getTarget() == null ? findTarget() : getTarget())) return;
        if (perception.takeCover(this)) return;
        RadioDebug.phase("movement");
        boolean followingOrder = service.waiting || followingLeader || reinforcing || positioning || followOrder();
        RadioDebug.phase("combat");
        if (!pack.isEmpty() && tickCount % 10 == 0) {
            var contact = getTarget() == null ? findTarget() : getTarget();
            Vec3 position = knownPosition(contact);
            if (position != null) chooseWeapon((float)Math.sqrt(distanceToSqr(position)));
        }
        if (!followingOrder && reloadDone > tickCount && squad.continueReloadCover(this)) return;
        weaponCombat(followingOrder, reinforcing);
    }

    private void weaponCombat(boolean followingOrder, boolean reinforcing) {
        ItemStack gun = getMainHandItem();
        boolean sbw = gun.getItem() instanceof GunItem;
        boolean tacz = !sbw && ModList.get().isLoaded("tacz") && TaczSupport.supports(gun);
        boolean minigun = sbw && gun.getItem() instanceof com.atsuishio.superbwarfare.item.gun.machinegun.MinigunItem;
        if (minigun) {
            minigunSpin = Mth.clamp(minigunSpin + (getTarget() != null ? 1 : -2), 0, 30);
            var motor = GunData.from(gun);
            motor.data().putInt("CustomRPM", minigunSpin * 40);
            motor.save();
        } else minigunSpin = 0;
        if (!sbw && !tacz) {
            handling = null;
            activeGun = ItemStack.EMPTY;
            var spotted = findTarget();
            Vec3 known = knownPosition(spotted);
            orders.updateArea(known != null && orders.inside(BlockPos.containing(known)));
            updateCombatStance(spotted);
            boolean engage = known != null && !isPassenger() && orders.canEngage(this, spotted)
                    && (orders.mission != BotOrders.Action.DEFEND || orders.inside(BlockPos.containing(known)));
            if (engage) {
                getLookControl().setLookAt(known.x, known.y, known.z, 45, 40);
                double reach = (getBbWidth() + spotted.getBbWidth()) * .5 + 1.2;
                if (distanceToSqr(spotted) <= reach * reach && hasLineOfSight(spotted)) {
                    getNavigation().stop();
                    if (tickCount >= meleeAt) {
                        swing(net.minecraft.world.InteractionHand.MAIN_HAND);
                        doHurtTarget(spotted);
                        meleeAt = tickCount + 20;
                    }
                } else if (tickCount % 8 == 0 && (!followingOrder
                        || orders.mission == BotOrders.Action.ASSAULT)) {
                    getNavigation().moveTo(known.x, known.y, known.z, 1.15);
                }
            } else if (!followingOrder && !BotTeam.regroup(this)) getNavigation().stop();
            setAggressive(engage);
            entityData.set(RELOAD_DURATION, 0);
            return;
        }
        if (gun != activeGun) {
            activeGun = gun;
            style = sbw ? sbwStyle(gun) : TaczSupport.style(gun);
            handling = tacz ? TaczSupport.handling(gun) : null;
            cadence = 0;
            nextShot = tickCount + (handling == null ? 12 : handling.drawTicks());
            reloadDone = burstShots = 0;
            entityData.set(RELOAD_DURATION, 0);
            if (tacz) TaczSupport.draw(this);
        }
        if (sbw) GunData.from(gun).tick(this, true);
        if (reloadDone != 0 && tickCount >= reloadDone) {
            if (!BotSupply.reloadFrom(pack, gun)) {
                if (service.supply(this) != null) BotSupply.reload(this, gun);
                else if (RadioConfig.INFINITE_INFANTRY_AMMO.get()) {
                    if (sbw) refillSbw(gun);
                    else TaczSupport.refill(gun);
                }
            }
            reloadDone = 0;
            entityData.set(RELOAD_DURATION, 0);
        }
        LivingEntity target = findTarget();
        Vec3 known = knownPosition(target);
        orders.updateArea(known != null && orders.inside(BlockPos.containing(known)));
        boolean tactics = RadioConfig.SQUADS.get() && !isPassenger();
        boolean visible = target != null && seesContact(target);
        boolean pursuing = false;
        if (visible) hearing.clear();
        if (tactics && visible) squad.observe(this, target);
        if (tactics && target == null && (style == Style.SUPPORT || style == Style.RIFLE || style == Style.SMG))
            target = squad.remembered(this);
        var skill = skill();
        boolean aiming = tacz && visible && known != null && distanceToSqr(known) > 8 * 8
                && !isSprinting() && reloadDone == 0;
        if (tacz) TaczSupport.aim(this, aiming);
        if (tracking != target) {
            tracking = target;
            burstShots = 0;
            reactionUntil = tickCount + skill.reaction();
            if (handling != null) {
                if (aiming) reactionUntil += handling.aimTicks();
                if (isSprinting()) reactionUntil += handling.sprintTicks();
            }
        }
        if (!isPassenger()) updateCombatStance(target);
        if (target != null) {
            visible = seesContact(target);
            if (visible && tactics && !squad.hasMemory(this, target)) squad.observe(this, target);
        }
        if (target == null) {
            if(tactics && !followingOrder && hearing.investigate(this))return;
            if (tactics && orders.mission == null && tickCount % 80 == 0) SquadAI.dig(this);
            pursuing = squad.pursue(this, false);
            if (!followingOrder && !pursuing && !BotTeam.regroup(this)) getNavigation().stop();
            setAggressive(false);
            return;
        }

        boolean guided = sbw && guidedLauncher(gun);
        Vec3 aim = knownPosition(target);
        if (aim == null) return;
        if (getVehicle() instanceof VehicleEntity vehicle && !BotSeats.canAimAt(this, vehicle, aim)) {
            setAggressive(false);
            return;
        }
        boolean suppress = tactics && !visible && squad.remembered(this) == target
                && (style == Style.SUPPORT || style == Style.RIFLE || style == Style.SMG);


        if (visible && !BotVehicle.visible(this, getEyePosition(), aim)) aim = target.getEyePosition();
        Vec3 raised = !guided && (sbw || tacz) && tactics && !prone() && !isPassenger() && squad.hasMemory(this,target)
                ? SquadAI.raisedMuzzle(this,aim) : null;
        boolean keepCorner = raised != null && !reinforcing && (!followingOrder || orders.route() == BotOrders.Route.HOLD)
                && squad.fresh(this) && raised.distanceToSqr(aim) <= weaponRange() * weaponRange()
                && clearLane(raised, aim, target);
        if (keepCorner) {
            getNavigation().stop();
            pursuing = true;
        } else {
            pursuing = squad.pursue(this, visible);
            if (!visible && squad.searchContact(this, followingOrder)) pursuing = true;
        }
        if (raised != null) {
            var offset = raised.subtract(getEyePosition());
            var forward = aim.subtract(getEyePosition()).multiply(1,0,1).normalize();
            entityData.set(COVER_SIDE, offset.y > .3 ? 2 : offset.dot(new Vec3(forward.z,0,-forward.x)) > 0 ? 1 : -1);
        }
        boolean blind = raised != null || suppress && !prone() && !isPassenger() && style != Style.SUPPORT;
        entityData.set(BLIND, blind);
        Vec3 muzzle = raised == null ? getEyePosition() : raised;
        Vec3 aimDelta = aim.subtract(muzzle);
        double distance = aimDelta.length();
        // Keep a clear lock stable instead of starting another random reposition every eight ticks.
        if (guided && visible && !reinforcing && !followingOrder && clearLane(muzzle,aim,target)) {
            getNavigation().stop();
        } else if (!reinforcing && !pursuing && tickCount % 8 == 0 && !(tactics && squad.move(this, aim, followingOrder))
                && !followingOrder && !suppress && visible) moveForShot(target, distance, visible);
        float desiredYaw = (float) Math.toDegrees(Mth.atan2(-aimDelta.x, aimDelta.z));
        float desiredPitch = (float) -Math.toDegrees(Mth.atan2(aimDelta.y, aimDelta.horizontalDistance()));
        boolean aligned = turnTo(desiredYaw, desiredPitch);
        setAggressive(visible || suppress || raised != null);
        if (visible && target.isAlive() && distance < 2.2 && reloadDone != 0 && tickCount >= meleeAt) {
            swing(net.minecraft.world.InteractionHand.MAIN_HAND);
            doHurtTarget(target);
            meleeAt = tickCount + 20;
        }
        if (guided && (!visible || !aligned)) launcherLock = null;
        if (guided && visible && aligned) {
            var id = target.getVehicle() instanceof VehicleEntity vehicle ? vehicle.getUUID() : target.getUUID();
            if (!id.equals(launcherLock)) { launcherLock = id; launcherLockSince = tickCount; }
        }
        if (!aligned || tickCount < reactionUntil || distance > (guided ? RadioConfig.DETECTION.get() : weaponRange()) || !(visible || suppress || raised != null) || tickCount < nextShot || reloadDone != 0
                || minigun && minigunSpin < 20 || guided && (launcherLock == null || tickCount - launcherLockSince < 30)
                || !clearLane(muzzle, aim, target)) return;
        float error = (style == Style.SNIPER ? .42f : style == Style.SUPPORT ? 5.2f : style == Style.PISTOL || style == Style.SHOTGUN ? 2f : 4.0f)
                * (float) Math.min(1, distance / 20) + burstShots * 0.35f;
        boolean semi = sbw ? GunData.from(gun).fireMode.get() == com.atsuishio.superbwarfare.data.gun.FireMode.SEMI
                : TaczSupport.semiAutomatic(gun);
        if (semi && style != Style.SNIPER) error *= .55f;
        // TaCZ applies stance/ADS spread and projectile properties inside operator.shoot.
        // Only add the shooter's tracking error and uncompensated recoil here.
        if (handling != null) error = (.4f + .16f * handling.weight()) * (float)Math.min(1, distance / 20);
        error *= skill.error();
        if (suppress || raised != null) error += blind ? 19 : 12;
        float yaw = desiredYaw + (random.nextFloat() - random.nextFloat()) * error;
        float pitch = desiredPitch + (random.nextFloat() - random.nextFloat()) * error * .7f;

        if (handling != null && burstShots > 0) {
            float drift = burstShots * skill.error() * (prone() ? handling.proneFactor() : 1);
            pitch -= handling.vertical() * drift;
            yaw += (random.nextFloat() * 2 - 1) * handling.horizontal() * drift;
        }

        if (sbw ? needsSbwAmmo(gun) : TaczSupport.empty(gun)) {
            if (chooseWeapon(distance)) return;
            int duration = style == Style.SUPPORT ? 66 : 40;
            if(sbw) {
                int nativeTicks=GunData.from(gun).get(GunProp.EMPTY_RELOAD_TIME);
                if(nativeTicks>0)duration=Math.clamp(nativeTicks,10,240);
            }
            if(tacz)duration=TaczSupport.reloadTicks(gun,duration);
            reloadDone = tickCount + duration;
            squad.reloadCover(this);
            entityData.set(RELOAD_DURATION, duration);
            if (RadioConfig.RELOAD_SOUNDS.get()) {
                String key = net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(gun.getItem()).getPath();
                SbwEffects.sound((ServerLevel)level(), getEyePosition(), BotSkill.reloadSound(style, key), .75, 22);
            }
            burstShots = 0;
            return;
        }
        if (RadioConfig.LEARNING.get()) learningChoice = learning.choose(distance, tickCount, random);
        coverOrigin = raised;
        if (sbw ? shootSbw(gun, yaw, pitch, guided ? null : raised) : TaczSupport.shoot(this, pitch, yaw)) {
            level().broadcastEntityEvent(this, FIRE_ANIMATION);
            if (burstShots == 0) burstLength = BotSkill.length(style, random.nextBoolean());
            boolean endBurst = ++burstShots >= burstLength;
            int pause = style.interval + style.recovery + skill.pause() + random.nextInt(5);
            if (orders.mission == BotOrders.Action.ASSAULT && orders.route() == BotOrders.Route.MOVE && !semi)
                pause = Math.max(style.interval, pause * 2 / 3);
            if (RadioConfig.LEARNING.get() && !semi) pause = Math.max(style.interval, BotLearning.pause(pause, learningChoice));
            int interval = 2;
            if (handling != null) {
                cadence += handling.interval();
                interval = (int)cadence;
                cadence -= interval;
                pause = Math.max(interval, pause - style.interval + interval);
            }
            nextShot = tickCount + (endBurst ? pause : interval);
            if (endBurst) burstShots = 0;
        } else {
            nextShot = tickCount + 1;
        }
    }

    int loadedRounds() {
        var stack = getMainHandItem();
        if (stack.getItem() instanceof GunItem) {
            var data = GunData.from(stack);
            return data.useBackpackAmmo() ? data.virtualAmmo.get() : data.ammo.get();
        }
        return ModList.get().isLoaded("tacz") ? TaczSupport.loadedRounds(stack) : -1;
    }

    String orderLabel() { return entityData.get(ORDER_LABEL); }

    @Override public void die(net.minecraft.world.damagesource.DamageSource source) {
        if (artillery != null) artillery.finish(this, null);
        if (!lossReported) {
            lossReported = true;
            BotSupply.notify(this, "lost");
        }
        super.die(source);
    }

    private BotPerception.Observation report;
    private Vec3 reportedAim;
    private LivingEntity reportedContact;


    LivingEntity findTarget() {
        double range = RadioConfig.DETECTION.get();
        LivingEntity target = getTarget();
        Vec3 lastPosition = knownPosition(target);
        if (target != null && (!hostile(this, target) || !orders.canEngage(this, target)
                || !launcherTargetAllowed(getMainHandItem(), target)
                || target.getVehicle() instanceof VehicleEntity v && (v.isWreck() || v.getPassengers().stream().anyMatch(this::isAlliedTo))
                || lastPosition == null || distanceToSqr(lastPosition) > range * range)) target = null;
        boolean scan = tickCount == 0 || isPassenger() && tickCount % 10 == 0
                || tickCount % 20 == Math.floorMod(getId(), 20);
        var attacker = getLastHurtByMob();
        if (attacker == null || tickCount - getLastHurtByMobTimestamp() >= 40 || !eligibleTarget(attacker, range)
                || !(seesContact(attacker) || !isPassenger() && (prone() || isCrouching())
                && visibleFrom(position().add(0, getDefaultDimensions(net.minecraft.world.entity.Pose.STANDING).eyeHeight(), 0), attacker))) {
            attacker = null;
        }
        // Keep immediate response, but don't let an NPC interrupt a visible player between scans.
        if (attacker != null && (attacker instanceof Player
                || !scan && !(target instanceof Player && eligibleTarget(target, range) && seesContact(target)))) {
            return rememberRecentAttacker(attacker);
        }
        if (scan) {
            var candidates = level().getEntitiesOfClass(LivingEntity.class, getBoundingBox().inflate(range),
                    candidate -> eligibleTarget(candidate, range) && seesContact(candidate));
            LivingEntity observed = candidates.stream().min(contactOrder()).orElse(null);
            if (observed != null && target != null && contactTier(target) == contactTier(observed)
                    && targetScore(target) <= targetScore(observed) * 1.2
                    && eligibleTarget(target, range) && seesContact(target)) observed = target;
            if (attacker != null && !(observed instanceof Player)) return rememberRecentAttacker(attacker);
            if (observed != null) {
                if (loadedRounds() <= 0 && activity().isEmpty()) activity("scouting");
                reportedContact = observed;
                report = BotPerception.Observation.at(this, BotPerception.Sense.SIGHT, observed.blockPosition(), 140, 1);
                reportedAim = observed.getEyePosition();
                if (RadioConfig.SQUADS.get() && !isPassenger()) shareContact(observed);
                setTarget(observed);
                return observed;
            }
            var reports = level().getEntitiesOfClass(CombatBot.class, getBoundingBox().inflate(Math.max(32, RadioConfig.RADIO_RANGE.get())),
                            ally -> ally != this && isAlliedTo(ally) && ally.isAlive()
                                    && SquadAI.linked(this, ally));
            LivingEntity relayed=reports.stream().filter(ally -> ally.report != null && ally.report.current(this))
                    .map(ally -> ally.reportedContact).filter(contact -> eligibleTarget(contact, range) && seesContact(contact))
                    .min(contactOrder()).orElse(null);
            if(relayed==null && target==null && RadioConfig.SQUADS.get() && !orders.returnFire()) {
                reports.stream().filter(this::sameUnit).flatMap(ally ->
                                java.util.stream.Stream.of(ally.report, ally.hearing.heard()))
                        .filter(observation -> observation != null && observation.current(this)
                                && observation.position().distSqr(blockPosition()) <= range * range)
                        .max(Comparator.comparingDouble(BotPerception.Observation::confidence)
                                .thenComparingLong(BotPerception.Observation::observedAt))
                        .ifPresent(observation -> hearing.remember(this, observation));
            }
            if (relayed != null) target = relayed;
        }
        setTarget(target);
        return target;
    }

    private LivingEntity rememberRecentAttacker(LivingEntity attacker) {
        setTarget(attacker);
        if (attacker != reportedContact || report == null || !report.current(this)) {
            reportedContact = attacker;
            report = BotPerception.Observation.at(this, BotPerception.Sense.SIGHT, attacker.blockPosition(), 140, 1);
            reportedAim = attacker.getEyePosition();
            if (RadioConfig.SQUADS.get() && !isPassenger()) shareContact(attacker);
        }
        return attacker;
    }

    private static int contactTier(LivingEntity target) {
        return target instanceof Player ? 0 : 1;
    }

    private Comparator<LivingEntity> contactOrder() {
        return Comparator.comparingInt(CombatBot::contactTier).thenComparingDouble(this::targetScore);
    }

    void shareContact(LivingEntity contact) {
        for (var peer : level().getEntitiesOfClass(CombatBot.class, getBoundingBox().inflate(16),
                b -> b != this && b.isAlive() && !b.isPassenger() && sameUnit(b) && SquadAI.linked(this,b))) {
            if (!peer.eligibleTarget(contact, RadioConfig.DETECTION.get())
                    || !peer.visibleFrom(peer.position().add(0,1.27,0), contact) && !peer.seesContact(contact)) continue;
            var current = peer.getTarget();
            if (current != null && current != contact && contactTier(current) <= contactTier(contact)
                    && peer.eligibleTarget(current, RadioConfig.DETECTION.get()) && peer.seesContact(current)) continue;
            peer.sharedPoint = BotVehicle.aimPoint(contact);
            peer.sharedContact = contact;
            peer.sharedUntil = peer.tickCount + 32;
            peer.setTarget(contact);
        }
    }

    private boolean eligibleTarget(LivingEntity target, double range) {
        return target != null && hostile(this, target) && orders.canEngage(this, target)
                && launcherTargetAllowed(getMainHandItem(), target)
                && (!(getVehicle() instanceof VehicleEntity vehicle) || !BotSeats.canFirePersonalWeapon(this, vehicle)
                    || BotSeats.canAimAt(this, vehicle, BotVehicle.aimPoint(target)))
                && distanceToSqr(target) <= range * range
                && !(target.getVehicle() instanceof VehicleEntity vehicle && (vehicle.isWreck()
                    || vehicle.getPassengers().stream().anyMatch(this::isAlliedTo)));
    }

    static boolean guidedLauncher(ItemStack stack) {
        return stack.getItem() instanceof com.atsuishio.superbwarfare.item.gun.launcher.JavelinItem
                || stack.getItem() instanceof com.atsuishio.superbwarfare.item.gun.launcher.IglaItem;
    }

    static boolean launcherTargetAllowed(ItemStack stack, LivingEntity target) {
        if (!guidedLauncher(stack)) return true;
        if (!(target.getVehicle() instanceof VehicleEntity vehicle) || vehicle.isWreck()) return false;
        return !(stack.getItem() instanceof com.atsuishio.superbwarfare.item.gun.launcher.IglaItem)
                || BotVehicle.aircraft(vehicle);
    }

    private double targetScore(LivingEntity target) {
        double score = distanceToSqr(target);
        if (getVehicle() instanceof VehicleEntity own && BotVehicle.aircraft(own)) {
            if (target.getVehicle() instanceof VehicleEntity enemy && BotVehicle.aircraft(enemy)) return score * .01;
            return score * 4;
        }
        if (orders.mission == BotOrders.Action.ASSAULT && !isPassenger() && RadioConfig.SQUADS.get()) {
            if (target == sharedContact && tickCount < sharedUntil) score *= .65;
            if (orders.inside(target.blockPosition())) score *= .8;
        } else if (orders.mission != null && orders.mission.area() && orders.inside(target.blockPosition())) score *= .1;
        if (getVehicle() instanceof VehicleEntity carrier && target.getVehicle() instanceof VehicleEntity enemy) {
            if (carrier.getVehicleType() == com.atsuishio.superbwarfare.data.vehicle.subdata.VehicleType.AA
                    && BotVehicle.aircraft(enemy)) return score * .15;
            return score * .55;
        }
        return score;
    }

    private boolean seesContact(LivingEntity target) {
        if (getVehicle() instanceof VehicleEntity carrier && carrier.getGunData(this) != null) {
            return BotVehicle.visible(this, carrier.getShootPos(this, 1), BotVehicle.aimPoint(target));
        }
        return visibleFrom(getEyePosition(), target);
    }

    Vec3 knownPosition(LivingEntity target) {
        if (target == null) return null;
        if (seesContact(target)) return BotVehicle.aimPoint(target);
        if (squad.hasMemory(this, target)) return squad.point(target);
        if (target == sharedContact && tickCount < sharedUntil) return sharedPoint;
        return target == reportedContact && report != null && report.current(this) ? reportedAim : null;
    }

    private Vec3 sharedPoint;

    private boolean visibleFrom(Vec3 origin, LivingEntity target) {
        return BotVehicle.visible(this, origin, BotVehicle.aimPoint(target))
                || BotVehicle.visible(this, origin, target.getEyePosition());
    }

    BlockPos objectiveLevelAssignment() { return objectiveLevels.assignment(); }

    private boolean followOrder() {
        var destination = orders.destination();
        if (destination == null || orders.route() == BotOrders.Route.FREE) return false;
        if (squad.defending(this)) return true;
        boolean work = orders.mission != null && orders.mission.work();
        Vec3 contact = orders.mission == BotOrders.Action.ASSAULT ? knownPosition(getTarget()) : null;
        if (orders.mission == BotOrders.Action.ASSAULT && assault.advance(this, contact)) return true;
        if (contact != null && orders.route() == BotOrders.Route.HOLD && orders.inside(BlockPos.containing(contact))) {
            if (tickCount % 8 == 0) {
                if (distanceToSqr(contact) > weaponRange() * weaponRange())
                    getNavigation().moveTo(contact.x, contact.y, contact.z, 1.15);
                else getNavigation().stop();
            }
            return true;
        }
        if (objectiveLevels.step(this, destination)) return true;
        if (FootWaypoint.reached(this, destination, work)) {
            footWaypoint.reset();
            orders.arrive();
            getNavigation().stop();
        } else if (tickCount % 8 == 0) {
            footWaypoint.approach(this, destination, work);
        }
        return true;
    }

    @Override public void stopRiding() {
        if (getVehicle() instanceof VehicleEntity vehicle) BotVehicle.clearInput(this, vehicle);
        super.stopRiding();
    }

    private void moveForShot(LivingEntity target, double distance, boolean visible) {
        int preferred = orders.combatDistance > 0 ? Math.min(weaponRange() - 2, orders.combatDistance)
                : handling == null ? style.distance : handling.optimal();
        if (!visible) return;
        if (distance > preferred + 4) {
            double speed = style == Style.SHOTGUN || style == Style.SMG ? 1.24 : 1.05;
            getNavigation().moveTo(target, speed);
        } else if (distance < preferred * 0.62 && preferred >= 12) {
            Vec3 away = position().subtract(target.position()).multiply(1, 0, 1).normalize();
            getNavigation().moveTo(getX() + away.x * 6, getY(), getZ() + away.z * 6, 1.12);
        } else {
            getNavigation().stop();
        }
    }

    boolean clearLane(Vec3 origin, Vec3 aim, LivingEntity target) {
        return level().getEntitiesOfClass(LivingEntity.class, new AABB(origin, aim).inflate(1.0),
                        other -> other != this && other != target && other.isAlive() && !hostile(this, other)
                                && (!(getVehicle() instanceof VehicleEntity vehicle) || other.getVehicle() != vehicle
                                || BotSeats.canFirePersonalWeapon(this, vehicle)))
                .stream().noneMatch(other -> other.getBoundingBox().inflate(0.20).clip(origin, aim).isPresent());
    }

    private static Style sbwStyle(ItemStack gun) {
        return switch (GunData.from(gun).get(GunProp.GUN_TYPE)) {
            case SHOTGUN -> Style.SHOTGUN;
            case SNIPER -> Style.SNIPER;
            case MACHINE_GUN -> Style.SUPPORT;
            case SMG -> Style.SMG;
            case HANDGUN -> Style.PISTOL;
            case DIRECT_LAUNCHER, CURVED_LAUNCHER -> Style.LAUNCHER;
            default -> Style.RIFLE;
        };
    }

    private static boolean needsSbwAmmo(ItemStack gun) {
        var data = GunData.from(gun);
        return data.useBackpackAmmo() ? data.virtualAmmo.get() <= 0
                : data.get(GunProp.MAGAZINE) > 0 && data.ammo.get() <= 0;
    }

    static void refillSbw(ItemStack gun) {
        var data = GunData.from(gun);
        if (data.useBackpackAmmo()) data.virtualAmmo.set(120);
        else data.ammo.set(data.get(GunProp.MAGAZINE));
        data.save();
    }

    boolean turnTo(float yaw, float pitch) {
        var skill = skill();
        setYRot(skill.approach(getYRot(), yaw));
        setYHeadRot(skill.approach(getYHeadRot(), yaw));
        setYBodyRot(skill.approach(yBodyRot, yaw));
        setXRot(skill.approach(getXRot(), pitch));
        var focus = getEyePosition().add(Vec3.directionFromRotation(getXRot(), getYHeadRot()).scale(8));
        getLookControl().setLookAt(focus.x, focus.y, focus.z, 40, 90);
        return Math.abs(Mth.wrapDegrees(yaw - getYHeadRot())) < 5 && Math.abs(pitch - getXRot()) < 5;
    }

    private boolean shootSbw(ItemStack gun, float yaw, float pitch, Vec3 raised) {
        var data = GunData.from(gun);
        if (!data.canShoot(this)) return false;
        if (raised != null) {
            data.shoot(new com.atsuishio.superbwarfare.data.gun.ShootParameters(this,this,(ServerLevel)level(),
                    raised,Vec3.directionFromRotation(pitch,yaw),data,4,false,null,null));
            return true;
        }
        float oldYaw = getYRot(), oldHead = getYHeadRot(), oldPitch = getXRot();
        try {
            setYRot(yaw);
            setYHeadRot(yaw);
            setXRot(pitch);
            if (guidedLauncher(gun)) {
                if (launcherLock == null || getTarget() == null || !launcherTargetAllowed(gun, getTarget())) return false;
                data.shoot(new com.atsuishio.superbwarfare.data.gun.ShootParameters(this,this,(ServerLevel)level(),
                        getEyePosition(),Vec3.directionFromRotation(pitch,yaw),data,0,true,launcherLock,BotVehicle.aimPoint(getTarget())));
                launcherLock = null;
            } else data.shoot(this, (style == Style.SNIPER ? .12 : style == Style.PISTOL || style == Style.SHOTGUN ? .6 : 1.6) * skill().error(), false, null);
        } finally {
            setYRot(oldYaw);
            setYHeadRot(oldHead);
            setXRot(oldPitch);
        }
        return true;
    }

    static void guardFriendlyDamage(LivingIncomingDamageEvent event) {
        if (!(event.getSource().getEntity() instanceof CombatBot bot)) return;
        var victim = event.getEntity();
        if (!hostile(bot, victim) || victim instanceof Player player && player.isCreative()) {
            event.setCanceled(true);
        } else if (event.getSource().getDirectEntity() instanceof net.minecraft.world.entity.projectile.Projectile projectile
                && projectile.getPersistentData().contains("fieldradio_gun_damage")) {
            event.setAmount(event.getAmount() * projectile.getPersistentData().getFloat("fieldradio_gun_damage"));
            if (RadioConfig.LEARNING.get() && event.getAmount() > 0
                    && projectile.getPersistentData().contains("fieldradio_learning_arm")
                    && !projectile.getPersistentData().getBoolean("fieldradio_learning_hit")) {
                bot.learning.hit(projectile.getPersistentData().getInt("fieldradio_learning_arm"));
                projectile.getPersistentData().putBoolean("fieldradio_learning_hit", true);
            }
        }
    }

    static void markGunProjectile(net.neoforged.neoforge.event.entity.EntityJoinLevelEvent event) {
        if (event.getLevel().isClientSide || event.loadedFromDisk()
                || !(event.getEntity() instanceof net.minecraft.world.entity.projectile.Projectile projectile)
                || !(projectile.getOwner() instanceof CombatBot bot)) return;
        if (bot.artillery != null || bot.getVehicle() instanceof PostEntity
                || bot.getVehicle() instanceof VehicleEntity vehicle && !BotSeats.canFirePersonalWeapon(bot, vehicle)) return;
        var namespace = net.minecraft.core.registries.BuiltInRegistries.ENTITY_TYPE.getKey(projectile.getType()).getNamespace();
        if (!namespace.equals("tacz") && !namespace.equals("superbwarfare")) return;
        var weapon = bot.getMainHandItem();
        if (!(weapon.getItem() instanceof GunItem) && !(net.neoforged.fml.ModList.get().isLoaded("tacz") && TaczSupport.supports(weapon))) return;
        projectile.getPersistentData().putFloat("fieldradio_gun_damage", bot.carryStyle() == Style.SNIPER ? 1f : .5f);
        if (namespace.equals("tacz") && RadioConfig.BOT_TRACERS.get() && Math.floorMod(projectile.getId(), 4) == 0)
            TaczSupport.enableNativeTracer(projectile);
        if (RadioConfig.LEARNING.get()) {
            projectile.getPersistentData().putInt("fieldradio_learning_arm", bot.learningChoice);
            bot.learning.shot(bot.learningChoice);
        }
    }

    @Override public void remove(RemovalReason reason) {
        if (reason.shouldDestroy() && artillery != null && !level().isClientSide) artillery.finish(this, null);
        if (reason.shouldDestroy() && level() instanceof ServerLevel server
                && getPersistentData().getBoolean("fieldradio_auto_spawn"))
            SpawnerDeaths.of(server.getServer()).add(getUUID());
        if (reason.shouldDestroy() && level() instanceof ServerLevel level) {
            var team = getTeam();
            if (team != null) level.getScoreboard().removePlayerFromTeam(getScoreboardName(), team);
        }
        super.remove(reason);
    }
}

