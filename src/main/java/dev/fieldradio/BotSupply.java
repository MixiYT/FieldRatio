package dev.fieldradio;

import com.atsuishio.superbwarfare.data.gun.GunData;
import com.atsuishio.superbwarfare.data.gun.GunProp;
import com.atsuishio.superbwarfare.item.gun.GunItem;
import com.atsuishio.superbwarfare.entity.vehicle.base.VehicleEntity;
import com.mojang.brigadier.arguments.BoolArgumentType;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.arguments.EntityArgument;
import net.minecraft.commands.arguments.coordinates.BlockPosArgument;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.entity.BarrelBlockEntity;
import net.neoforged.neoforge.items.wrapper.InvWrapper;

import static net.minecraft.commands.Commands.argument;
import static net.minecraft.commands.Commands.literal;

final class BotSupply {
    static LiteralArgumentBuilder<CommandSourceStack> command() {
        return literal("orders").then(argument("bot", EntityArgument.entity())
            .then(literal("weapon")
                .then(literal("back").executes(c -> carry(c, 1)))
                .then(literal("hands").executes(c -> carry(c, -1)))
                .then(literal("auto").executes(c -> carry(c, 0))))
            .then(literal("supply").then(argument("barrel", BlockPosArgument.blockPos()).executes(c -> {
                if (!(EntityArgument.getEntity(c, "bot") instanceof CombatBot bot) || bot.level() != c.getSource().getLevel()) return 0;
                BlockPos pos = BlockPosArgument.getLoadedBlockPos(c, "barrel");
                if (!bot.level().hasChunkAt(pos) || !(bot.level().getBlockEntity(pos) instanceof BarrelBlockEntity)) return 0;
                bot.orders().supply = pos.immutable();
                return 1;
            }))).then(literal("clearSupply").executes(c -> {
                if (!(EntityArgument.getEntity(c, "bot") instanceof CombatBot bot)) return 0;
                bot.orders().supply = null;
                bot.service.forgetDepot();
                return 1;
            })).then(literal("stealth").then(argument("enabled", BoolArgumentType.bool()).executes(c -> {
                if (!(EntityArgument.getEntity(c, "bot") instanceof CombatBot bot)) return 0;
                bot.orders().stealth = BoolArgumentType.getBool(c, "enabled");
                return 1;
            }))).then(literal("distance").then(argument("blocks", IntegerArgumentType.integer(0, 56)).executes(c -> {
                if (!(EntityArgument.getEntity(c, "bot") instanceof CombatBot bot)) return 0;
                bot.orders().combatDistance = IntegerArgumentType.getInteger(c, "blocks");
                return 1;
            }))).then(literal("escort").executes(c -> {
                if (!(EntityArgument.getEntity(c, "bot") instanceof CombatBot bot) || bot.level() != c.getSource().getLevel()
                        || !(bot.getVehicle() instanceof VehicleEntity vehicle) || vehicle.getFirstPassenger() != bot) return 0;
                var player = c.getSource().getPlayerOrException();
                bot.orders().setPersonal(bot, BotOrders.Personal.FOLLOW, player.getUUID());
                bot.orders().escort = true;
                return 1;
            })).then(literal("dropOff").then(argument("point", BlockPosArgument.blockPos()).executes(c -> {
                if (!(EntityArgument.getEntity(c, "bot") instanceof CombatBot bot) || bot.level() != c.getSource().getLevel()
                        || !(bot.getVehicle() instanceof VehicleEntity vehicle) || vehicle.getFirstPassenger() != bot) return 0;
                BlockPos pos = BlockPosArgument.getLoadedBlockPos(c, "point");
                if (!bot.level().hasChunkAt(pos)) return 0;
                bot.orders().setPersonal(bot, BotOrders.Personal.GROUP, bot.commander());
                bot.orders().dropOff(pos);
                return 1;
            }))));
    }

    private static int carry(com.mojang.brigadier.context.CommandContext<CommandSourceStack> context, int mode) throws com.mojang.brigadier.exceptions.CommandSyntaxException {
        if (!(EntityArgument.getEntity(context, "bot") instanceof CombatBot bot)) return 0;
        bot.weaponCarry(mode);
        return 1;
    }

    static BarrelBlockEntity nearby(CombatBot bot) {
        BlockPos at = bot.service.supply(bot);
        if (at == null || at.distToCenterSqr(bot.position()) > 64 || !bot.level().hasChunkAt(at)) return null;
        return bot.level().getBlockEntity(at) instanceof BarrelBlockEntity barrel ? barrel : null;
    }

    static void tick(CombatBot bot) {
        if (bot.tickCount % 100 != 0) return;
        if (bot.getHealth() < bot.getMaxHealth() && !bot.recovery.active()
                && (bot.getLastHurtByMob() == null || bot.tickCount - bot.getLastHurtByMobTimestamp() > 100)) {
            for (var source : new net.minecraft.world.Container[]{bot.pack, nearby(bot)}) {
                if (source == null) continue;
                boolean ate = false;
                for (int i = 0; i < source.getContainerSize(); i++) {
                    var food = source.getItem(i).getFoodProperties(bot);
                    if (food == null || food.nutrition() <= 0) continue;
                    source.removeItem(i, 1);
                    bot.heal(food.nutrition());
                    food.usingConvertsTo().ifPresent(stack -> bot.spawnAtLocation(stack.copy()));
                    ate = true;
                    break;
                }
                if (ate) break;
            }
        }
        if (bot.getVehicle() instanceof VehicleEntity vehicle && vehicle.getFirstPassenger() == bot
                && vehicle.getHealth() < vehicle.getMaxHealth() * .25f && bot.tickCount % 600 == 0) notify(bot, "damaged");
    }

    static boolean reloadFrom(net.minecraft.world.Container barrel, ItemStack weapon) {
        if (barrel != null && !barrel.isEmpty()) {
            if (weapon.getItem() instanceof GunItem) {
                var gun = GunData.from(weapon);
                var inventory = new InvWrapper(barrel);
                boolean backpack = gun.useBackpackAmmo();
                if (backpack) {
                    int stored = gun.virtualAmmo.get();
                    gun.virtualAmmo.set(0);
                    try {
                        int added = Math.min(120 - stored, gun.countBackupAmmo(inventory));
                        if (added <= 0) return false;
                        gun.consumeBackupAmmo(inventory, added);
                        stored += added;
                        return true;
                    } finally {
                        gun.virtualAmmo.set(stored);
                        gun.save();
                    }
                }
                int added = Math.min(gun.get(GunProp.MAGAZINE) - gun.ammo.get(), gun.countBackupAmmo(inventory));
                if (added > 0) {
                    gun.consumeBackupAmmo(inventory, added);
                    gun.ammo.add(added);
                    gun.bolt.needed.set(false);
                    gun.save();
                    return true;
                }
            } else if (net.neoforged.fml.ModList.get().isLoaded("tacz") && TaczSupport.reloadFrom(weapon, barrel)) return true;
        }
        return false;
    }

    static void reload(CombatBot bot, ItemStack weapon) {
        if (reloadFrom(nearby(bot), weapon)) return;
        if (bot.tickCount - bot.lastSupplyWarning >= 200) {
            bot.lastSupplyWarning = bot.tickCount;
            notify(bot, "no_ammo");
        }
    }

    static void notify(CombatBot bot, String event) {
        if (!(bot.level() instanceof ServerLevel level)) return;
        for (var player : level.players()) {
            if (player.getUUID().equals(bot.commander()) || player.getTeam() != null && player.getTeam() == bot.getTeam()) {
                player.sendSystemMessage(Component.translatable("fieldradio.notice." + event, bot.getName()));
            }
        }
    }

    private BotSupply() {}
}

