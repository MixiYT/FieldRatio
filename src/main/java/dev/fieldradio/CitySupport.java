package dev.fieldradio;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.SimpleContainer;
import net.neoforged.fml.ModList;

final class CitySupport {
    private static Object invoke(Object target, String name, Class<?>[] types, Object... args) throws ReflectiveOperationException {
        var type = target instanceof Class<?> c ? c : target.getClass();
        var method = type.getDeclaredMethod(name, types);
        method.setAccessible(true);
        return method.invoke(target instanceof Class<?> ? null : target, args);
    }

    static boolean flag(ServerLevel level, BlockPos pos) {
        if (!ModList.get().isLoaded("baltic_city_flags")) return false;
        try {
            var type = Class.forName("ru.baltic.cityflags.FlagStructure");
            for (String method : new String[]{"findByPole", "findByWool"})
                if (invoke(type, method, new Class<?>[]{ServerLevel.class, BlockPos.class}, level, pos) != null) return true;
        } catch (ReflectiveOperationException | LinkageError error) {
            return true;
        }
        return false;
    }

    static void repair(CombatBot bot) {
        if (!bot.role().equals("engineer") || !ModList.get().isLoaded("baltic_city_stands")
                || !(bot.level() instanceof ServerLevel level) || bot.commander() == null) return;
        var player = level.getServer().getPlayerList().getPlayer(bot.commander());
        if (player == null || player.level() != level || !BotOrders.canCommand(bot, player)) return;
        for (var pos : BlockPos.betweenClosed(bot.blockPosition().offset(-3,-1,-3), bot.blockPosition().offset(3,1,3))) {
            var block = level.getBlockEntity(pos);
            if (block == null || !block.getClass().getName().equals("ru.baltic.citystands.StandBlockEntity")) continue;
            try {
                if (!(boolean)invoke(block, "isDamaged", new Class<?>[]{})
                        || !(boolean)invoke(block, "canManage", new Class<?>[]{Player.class}, player)) continue;
                if ((boolean)invoke(block, "repair", new Class<?>[]{Player.class, SimpleContainer.class}, player, bot.pack)) {
                    bot.activity("building");
                    return;
                }
            } catch (ReflectiveOperationException | LinkageError error) { return; }
        }
    }
}
