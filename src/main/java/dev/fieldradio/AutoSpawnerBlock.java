package dev.fieldradio;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.EntityBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityTicker;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;

final class AutoSpawnerBlock extends Block implements EntityBlock {
    AutoSpawnerBlock() { super(Properties.of().strength(4).sound(net.minecraft.world.level.block.SoundType.METAL)); }
    @Override public BlockEntity newBlockEntity(BlockPos pos, BlockState state) { return new AutoSpawnerEntity(pos,state); }
    @Override public <T extends BlockEntity> BlockEntityTicker<T> getTicker(Level level, BlockState state, BlockEntityType<T> type) {
        return level.isClientSide || type != FieldRadio.SPAWNER_ENTITY.get() ? null
                : (world,pos,block,entity) -> ((AutoSpawnerEntity)entity).tick();
    }
    @Override protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos, Player player, BlockHitResult hit) {
        if (!player.hasPermissions(2)) return InteractionResult.FAIL;
        if (player instanceof net.minecraft.server.level.ServerPlayer server && level.getBlockEntity(pos) instanceof AutoSpawnerEntity entity) {
            server.openMenu(new net.minecraft.world.SimpleMenuProvider((id,inventory,p) ->
                    new SpawnerMenu(id,inventory,entity), net.minecraft.network.chat.Component.translatable("block.fieldradio.auto_spawner")),
                    buffer -> { buffer.writeBlockPos(pos); buffer.writeNbt(SpawnerMenu.openData(entity, level)); });
        }
        return InteractionResult.sidedSuccess(level.isClientSide);
    }
    @Override protected void onRemove(BlockState state, Level level, BlockPos pos, BlockState newState, boolean movedByPiston) {
        if (!state.is(newState.getBlock()) && level instanceof ServerLevel server
                && level.getBlockEntity(pos) instanceof AutoSpawnerEntity entity) {
            entity.releaseDeaths(server);
        }
        super.onRemove(state, level, pos, newState, movedByPiston);
    }
}
