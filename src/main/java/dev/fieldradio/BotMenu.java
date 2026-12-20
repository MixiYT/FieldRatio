package dev.fieldradio;

import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.DataSlot;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;

final class BotMenu extends AbstractContainerMenu {
    private static final EquipmentSlot[] EQUIPMENT = {EquipmentSlot.MAINHAND, EquipmentSlot.HEAD, EquipmentSlot.CHEST,
            EquipmentSlot.LEGS, EquipmentSlot.FEET};
    static final int PRONE = 4;
    private static final int FEED = BotOrders.Personal.values().length;
    private final CombatBot bot;
    private final DataSlot health = DataSlot.standalone(), maxHealth = DataSlot.standalone(), order = DataSlot.standalone();

    static BotMenu client(int id, Inventory inventory, RegistryFriendlyByteBuf buffer) {
        var entity = inventory.player.level().getEntity(buffer.readVarInt());
        return new BotMenu(id, inventory, entity instanceof CombatBot bot ? bot : null, false);
    }

    BotMenu(int id, Inventory inventory, CombatBot bot) {
        this(id, inventory, bot, true);
    }

    private BotMenu(int id, Inventory inventory, CombatBot bot, boolean server) {
        super(FieldRadio.BOT_MENU.get(), id);
        this.bot = bot;
        var equipment = server ? new Equipment(bot) : new SimpleContainer(EQUIPMENT.length);
        for (int i = 0; i < EQUIPMENT.length; i++) {
            var type = EQUIPMENT[i];
            addSlot(new Slot(equipment, i, 19 + 27 * i, 46) {
                @Override public int getMaxStackSize() { return 1; }
                @Override public boolean mayPlace(ItemStack stack) {
                    if (type == EquipmentSlot.MAINHAND) return CombatBot.supportsWeapon(stack);
                    return bot != null && stack.canEquip(type, bot);
                }
            });
        }
        for (int row = 0; row < 3; row++) {
            for (int column = 0; column < 9; column++) {
                addSlot(new Slot(inventory, column + row * 9 + 9, 8 + column * 18, 145 + row * 18));
            }
        }
        for (int column = 0; column < 9; column++) addSlot(new Slot(inventory, column, 8 + column * 18, 203));
        var pack = server ? bot.pack : new SimpleContainer(CombatBot.PACK_SIZE);
        for (int i = 0; i < CombatBot.PACK_SIZE; i++)
            addSlot(new Slot(pack, i, 180 + i % 3 * 18, 38 + i / 3 * 18));
        addDataSlot(health);
        addDataSlot(maxHealth);
        addDataSlot(order);
        if (server) updateStats();
    }

    @Override public void broadcastChanges() {
        if (bot != null && !bot.level().isClientSide) updateStats();
        super.broadcastChanges();
    }

    private void updateStats() {
        health.set(Math.round(bot.getHealth() * 10));
        maxHealth.set(Math.round(bot.getMaxHealth() * 10));
        order.set(bot.orders().personal().ordinal());
    }

    int health() { return health.get(); }
    CombatBot bot() { return bot; }
    int maxHealth() { return maxHealth.get(); }
    boolean prone() { return bot != null && bot.prone(); }

    int order() { return order.get(); }

    @Override public boolean stillValid(Player player) {
        return player.level().isClientSide || bot != null && bot.isAlive() && player.level() == bot.level()
                && !player.isSpectator() && bot.distanceToSqr(player) <= 64 && BotOrders.canCommand(bot, player);
    }

    @Override public boolean clickMenuButton(Player player, int action) {
        if (bot == null || !stillValid(player) || bot.level().isClientSide) return false;
        if (action == PRONE) { boolean desired = !bot.prone(); bot.commandProne(desired); return bot.prone() == desired; }
        if (action == FEED) {
            if (bot.getHealth() >= bot.getMaxHealth()) return false;
            boolean fed = feed(getCarried()) || feed(player.getMainHandItem()) || feed(player.getOffhandItem());
            for (int i = 0; !fed && i < Inventory.INVENTORY_SIZE; i++) fed = feed(player.getInventory().getItem(i));
            return fed;
        }
        if (action < 0 || action >= FEED) return false;
        bot.orders().setPersonal(bot, BotOrders.Personal.values()[action], player.getUUID());
        return true;
    }

    private boolean feed(ItemStack stack) {
        var food = stack.getFoodProperties(bot);
        if (food == null || food.nutrition() <= 0) return false;
        bot.heal(food.nutrition());
        var remainder = food.usingConvertsTo().orElse(ItemStack.EMPTY);
        stack.shrink(1);
        if (!remainder.isEmpty()) bot.spawnAtLocation(remainder.copy());
        return true;
    }

    @Override public ItemStack quickMoveStack(Player player, int index) {
        var slot = slots.get(index);
        if (!slot.hasItem()) return ItemStack.EMPTY;
        var stack = slot.getItem();
        var original = stack.copy();
        int start = EQUIPMENT.length + Inventory.INVENTORY_SIZE;
        if (index < EQUIPMENT.length || index >= start) {
            if (!moveItemStackTo(stack, EQUIPMENT.length, start, true)) return ItemStack.EMPTY;
        } else if (!moveItemStackTo(stack, 0, EQUIPMENT.length, false)
                && !moveItemStackTo(stack, start, slots.size(), false)) {
            return ItemStack.EMPTY;
        }
        if (stack.isEmpty()) slot.setByPlayer(ItemStack.EMPTY);
        else slot.setChanged();
        slot.onTake(player, stack);
        return original;
    }

    private static final class Equipment extends SimpleContainer {
        private final CombatBot bot;

        Equipment(CombatBot bot) {
            super(EQUIPMENT.length);
            this.bot = bot;
        }

        @Override public ItemStack getItem(int slot) { return bot.getItemBySlot(EQUIPMENT[slot]); }

        @Override public void setItem(int slot, ItemStack stack) {
            var type = EQUIPMENT[slot];
            if (type == EquipmentSlot.MAINHAND) bot.equip(stack);
            else {
                bot.setItemSlot(type, stack);
                bot.setDropChance(type, 1);
            }
            setChanged();
        }

        @Override public ItemStack removeItem(int slot, int count) {
            if (count <= 0) return ItemStack.EMPTY;
            var stack = getItem(slot);
            if (stack.getCount() <= count) return removeItemNoUpdate(slot);
            return stack.split(count);
        }

        @Override public ItemStack removeItemNoUpdate(int slot) {
            var stack = getItem(slot);
            setItem(slot, ItemStack.EMPTY);
            return stack;
        }

        @Override public boolean isEmpty() {
            for (int i = 0; i < EQUIPMENT.length; i++) if (!getItem(i).isEmpty()) return false;
            return true;
        }
    }
}
