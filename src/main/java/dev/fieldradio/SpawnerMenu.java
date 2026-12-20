package dev.fieldradio;

import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.item.ItemStack;

final class SpawnerMenu extends AbstractContainerMenu {
    final BlockPos pos;
    final CompoundTag data;
    private final AutoSpawnerEntity entity;
    SpawnerMenu(int id, Inventory inventory, AutoSpawnerEntity entity) {
        super(FieldRadio.SPAWNER_MENU.get(),id);
        this.entity=entity; pos=entity.getBlockPos(); data=openData(entity, inventory.player.level());
    }
    static CompoundTag openData(AutoSpawnerEntity entity, net.minecraft.world.level.Level level) {
        var data = entity.settings();
        var guns = new net.minecraft.nbt.ListTag();
        for (String gun : BotCommands.availableGuns()) guns.add(net.minecraft.nbt.StringTag.valueOf(gun));
        data.put("guns", guns);
        var teams = new net.minecraft.nbt.ListTag();
        for (String team : level.getScoreboard().getTeamNames())
            teams.add(net.minecraft.nbt.StringTag.valueOf(team));
        data.put("teams", teams);
        return data;
    }
    SpawnerMenu(int id, Inventory inventory, RegistryFriendlyByteBuf buffer) {
        super(FieldRadio.SPAWNER_MENU.get(),id);
        entity=null; pos=buffer.readBlockPos(); var tag=buffer.readNbt(); data=tag==null?new CompoundTag():tag;
    }
    void apply(Player player,CompoundTag tag) {
        if(tag != null && stillValid(player) && entity!=null && entity.configure(tag,player.getUUID()))
            player.closeContainer();
        else player.displayClientMessage(net.minecraft.network.chat.Component.translatable("fieldradio.spawner.invalid"),false);
    }
    @Override public boolean stillValid(Player player) {
        return player.hasPermissions(2) && player.distanceToSqr(pos.getX()+.5,pos.getY()+.5,pos.getZ()+.5)<=64
                && player.level().getBlockState(pos).is(FieldRadio.AUTO_SPAWNER.get());
    }
    @Override public ItemStack quickMoveStack(Player player,int index) { return ItemStack.EMPTY; }
}
