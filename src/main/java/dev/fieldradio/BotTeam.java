package dev.fieldradio;

import java.util.Comparator;
import java.util.List;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.NeutralMob;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.event.entity.living.LivingDropsEvent;
import net.neoforged.neoforge.event.tick.EntityTickEvent;

final class BotTeam {
    static final List<String> ROLES = List.of("soldier", "medic", "engineer", "commander");

    static boolean monster(LivingEntity e) {
        return e instanceof Enemy && !(e instanceof NeutralMob) && !(e instanceof CombatBot);
    }

    static void monsterTick(EntityTickEvent.Post event) {
        if (!(event.getEntity() instanceof Mob mob) || mob.level().isClientSide || !monster(mob)
                || mob.tickCount % 20 != 0 || !mob.isAlive() || mob.isNoAi() || mob.getTarget() != null
                || !RadioConfig.BOTS.get() || !RadioConfig.MONSTERS.get()) return;
        approach(mob);
    }

    static void approach(Mob mob) {
        var bots = mob.level().getEntitiesOfClass(CombatBot.class, mob.getBoundingBox().inflate(16),
                b -> b.isAlive() && CombatBot.hostile(b, mob) && mob.canAttack(b) && mob.hasLineOfSight(b));
        bots.stream().min(Comparator.comparingDouble(b -> mob.distanceToSqr(b))).ifPresent(mob::setTarget);
    }

    static boolean regroup(CombatBot bot) {
        if (bot.role().equals("commander") || bot.orders().personal() != BotOrders.Personal.GROUP
                || bot.orders().route() != BotOrders.Route.FREE || !RadioConfig.SQUADS.get()) return false;
        if (bot.tickCount % 20 != 0) return !bot.getNavigation().isDone();
        if (bot.role().equals("medic") && bot.nextAid <= bot.tickCount && bot.pack.getItems().stream().anyMatch(s -> food(bot, s) || bandage(s))) {
            var patient = bot.level().getEntitiesOfClass(CombatBot.class, bot.getBoundingBox().inflate(12),
                    b -> b != bot && b.isAlive() && bot.isAlliedTo(b) && b.getHealth() < b.getMaxHealth()
                            && !b.isPassenger() && b.nextAid <= b.tickCount && bot.hasLineOfSight(b))
                    .stream().min(Comparator.comparingDouble(b -> b.getHealth() / b.getMaxHealth())).orElse(null);
            if (patient != null && bot.distanceToSqr(patient) > 16 && bot.getNavigation().moveTo(patient, 1.15)) {
                bot.activity("healing");
                return true;
            }
        }
        if (bot.unit().isEmpty()) return false;
        var leader = bot.level().getEntitiesOfClass(CombatBot.class, bot.getBoundingBox().inflate(36),
                b -> b.isAlive() && bot.sameUnit(b) && b.role().equals("commander") && SquadAI.linked(bot, b))
                .stream().min(Comparator.comparingDouble(b -> bot.distanceToSqr(b))).orElse(null);
        return leader != null && bot.distanceToSqr(leader) > 36 && bot.getNavigation().moveTo(leader, 1.12);
    }

    private static boolean food(CombatBot bot, ItemStack stack) {
        var info = stack.getFoodProperties(bot);
        return info != null && info.nutrition() > 0;
    }

    static boolean bandage(ItemStack stack) {
        var id = BuiltInRegistries.ITEM.getKey(stack.getItem()).toString();
        return id.equals("minerp:bandage") || id.equals("minerp:big_medkit");
    }

    private static boolean ammo(ItemStack stack) {
        var id = BuiltInRegistries.ITEM.getKey(stack.getItem());
        return id.getNamespace().equals("superbwarfare") && (id.getPath().contains("ammo")
                || id.getPath().startsWith("mortar_shell") || id.getPath().startsWith("medium_rocket"))
                || net.neoforged.fml.ModList.get().isLoaded("tacz") && TaczSupport.ammunition(stack);
    }

    static boolean treat(CombatBot medic, CombatBot patient) {
        if (!medic.role().equals("medic") || !medic.isAlliedTo(patient) || !patient.isAlive()
                || medic.tickCount < medic.nextAid || patient.tickCount < patient.nextAid
                || patient.getHealth() >= patient.getMaxHealth() || medic.distanceToSqr(patient) > 16
                || !medic.hasLineOfSight(patient)) return false;
        for (int i = 0; i < CombatBot.PACK_SIZE; i++) {
            var stack = medic.pack.getItem(i);
            if (bandage(stack)) {
                boolean kit = BuiltInRegistries.ITEM.getKey(stack.getItem()).getPath().equals("big_medkit");
                medic.pack.removeItem(i, 1);
                patient.heal(32);
                if (kit)
                    patient.addEffect(new net.minecraft.world.effect.MobEffectInstance(net.minecraft.world.effect.MobEffects.REGENERATION, 100, 3));
                medic.nextAid = medic.tickCount + 80;
                patient.nextAid = patient.tickCount + 80;
                medic.service.assists++;
            medic.service.call(medic,"aid");
            medic.activity("healing");
                patient.activity("treated");
                return true;
            }
            if (!food(medic, stack)) continue;
            var info = stack.getFoodProperties(medic);
            medic.pack.removeItem(i, 1);
            patient.heal(info.nutrition() + 2);
            info.usingConvertsTo().ifPresent(s -> medic.spawnAtLocation(s.copy()));
            medic.nextAid = medic.tickCount + 80;
            patient.nextAid = patient.tickCount + 80;
            medic.service.assists++;
            medic.service.call(medic,"aid");
            medic.activity("healing");
            patient.activity("treated");
            return true;
        }
        return false;
    }

    static boolean share(CombatBot donor, CombatBot recipient) {
        if (!donor.isAlliedTo(recipient) || donor == recipient || donor.distanceToSqr(recipient) > 16
                || !donor.hasLineOfSight(recipient)) return false;
        for (int i = 0; i < CombatBot.PACK_SIZE; i++) {
            var stack = donor.pack.getItem(i);
            if (stack.getCount() < 2) continue;
            boolean ration = food(donor, stack);
            if (!ration && !ammo(stack) && !bandage(stack)) continue;
            boolean stocked = false;
            for (var item : recipient.pack.getItems()) {
                if (ration ? food(recipient, item) : ItemStack.isSameItemSameComponents(item, stack)) {
                    stocked = true;
                    break;
                }
            }
            if (stocked) continue;
            int count = Math.min(8, stack.getCount() / 2);
            int moved = count - recipient.pack.addItem(stack.copyWithCount(count)).getCount();
            if (moved <= 0) continue;
            donor.pack.removeItem(i, moved);
            donor.activity("sharing");
            return true;
        }
        return false;
    }

    static void tick(CombatBot bot) {
        if (bot.artillery != null) return;
        if (bot.tickCount % 100 == 0) CitySupport.repair(bot);
        var order = bot.orders().mission;
        if (order != null && order.work()) {
            SquadAI.dig(bot);
            return;
        }
        if (bot.pack.isEmpty()) return;
        var nearby = bot.level().getEntitiesOfClass(CombatBot.class, bot.getBoundingBox().inflate(4),
                b -> b != bot && b.isAlive() && bot.isAlliedTo(b));
        nearby.sort(Comparator.comparingDouble(b -> b.getHealth() / b.getMaxHealth()));
        for (var other : nearby) if (treat(bot, other)) return;
        if (RadioConfig.SHARE.get() && bot.tickCount % 60 == 0)
            for (var other : nearby) if (share(bot, other)) return;
    }

    static void loot(LivingDropsEvent event) {
        var victim = event.getEntity();
        if (victim.level().isClientSide || !(victim instanceof CombatBot || monster(victim))
                || !RadioConfig.BOTS.get() || !RadioConfig.LOOT.get() || event.getDrops().isEmpty()) return;
        var team = victim.getTeam();
        var bots = victim.level().getEntitiesOfClass(CombatBot.class, victim.getBoundingBox().inflate(5),
                b -> b.isAlive() && b.getTeam() != null && !b.isPassenger() && b.distanceToSqr(victim) <= 25
                        && !b.isAlliedTo(victim) && (team != null || monster(victim) && RadioConfig.MONSTERS.get())
                        && b.hasLineOfSight(victim));
        bots.sort(Comparator.comparingDouble(b -> b.distanceToSqr(victim)));
        var drops = event.getDrops().iterator();
        while (drops.hasNext()) {
            var drop = drops.next();
            var stack = drop.getItem();
            for (var b : bots) {
                if (!food(b, stack) && !bandage(stack) && !ammo(stack) && !stack.is(net.minecraft.tags.ItemTags.SHOVELS)
                        && !CombatBot.supportsWeapon(stack)) break;
                var left = b.pack.addItem(stack.copy());
                if (left.getCount() == stack.getCount()) continue;
                b.activity("looting");
                if (left.isEmpty()) drops.remove();
                else drop.setItem(left);
                break;
            }
        }
    }
}
