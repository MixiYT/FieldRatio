package dev.fieldradio;

import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.item.context.UseOnContext;

final class BotSpawner extends Item {
    BotSpawner(Properties properties) { super(properties); }

    static InteractionResult copy(CombatBot bot, Player player, InteractionHand hand) {
        if (!player.hasPermissions(2) || !BotOrders.canCommand(bot, player)) return InteractionResult.FAIL;
        if (!bot.level().isClientSide) {
            var template = new CompoundTag();
            template.putString("team", bot.getTeam() == null ? "" : bot.getTeam().getName());
            template.putInt("training", bot.training());
            template.put("skin", bot.skinData().copy());
            for (var slot : net.minecraft.world.entity.EquipmentSlot.values()) {
                var item = bot.getItemBySlot(slot);
                if (!item.isEmpty()) template.put(slot.getName(), item.save(bot.registryAccess()));
            }
            player.getItemInHand(hand).set(DataComponents.CUSTOM_DATA, CustomData.of(template));
            player.displayClientMessage(Component.translatable("fieldradio.spawner.copied"), true);
        }
        return InteractionResult.sidedSuccess(bot.level().isClientSide);
    }

    @Override public InteractionResult useOn(UseOnContext context) {
        var player = context.getPlayer();
        if (player == null || !player.hasPermissions(2)) return InteractionResult.FAIL;
        if (!(context.getLevel() instanceof ServerLevel level)) return InteractionResult.SUCCESS;
        var template = context.getItemInHand().getOrDefault(DataComponents.CUSTOM_DATA, CustomData.EMPTY).copyTag();
        var team = level.getScoreboard().getPlayerTeam(template.getString("team"));
        if (team == null) {
            player.displayClientMessage(Component.translatable("fieldradio.spawner.configure"), true);
            return InteractionResult.FAIL;
        }
        var point = context.getClickedPos().relative(context.getClickedFace());
        var bot = FieldRadio.BOT.get().create(level);
        if (bot == null) return InteractionResult.FAIL;
        bot.moveTo(point.getX()+.5, point.getY(), point.getZ()+.5, player.getYRot(), 0);
        if (!level.noCollision(bot) || !level.getWorldBorder().isWithinBounds(point)) return InteractionResult.FAIL;
        bot.setPersistenceRequired();
        bot.getNavigation().setCanFloat(true);
        bot.setCommander(player.getUUID());
        bot.setTraining(template.getInt("training"));
        if (template.contains("skin")) bot.copySkin(template.getCompound("skin"));
        for (var slot : net.minecraft.world.entity.EquipmentSlot.values()) {
            if (template.contains(slot.getName())) {
                var item = ItemStack.parseOptional(level.registryAccess(), template.getCompound(slot.getName()));
                if (slot == net.minecraft.world.entity.EquipmentSlot.MAINHAND) bot.equip(item);
                else bot.setItemSlot(slot, item);
            }
        }
        if (!level.addFreshEntity(bot)) return InteractionResult.FAIL;
        bot.assign(team);
        return InteractionResult.CONSUME;
    }

    @Override public void appendHoverText(ItemStack stack, TooltipContext context,
            java.util.List<Component> tooltip, net.minecraft.world.item.TooltipFlag flag) {
        tooltip.add(Component.translatable("fieldradio.spawner.configure"));
    }
}
