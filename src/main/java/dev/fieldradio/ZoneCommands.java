package dev.fieldradio;

import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.context.CommandContext;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.network.chat.Component;
import net.neoforged.neoforge.event.RegisterCommandsEvent;

import static net.minecraft.commands.Commands.argument;
import static net.minecraft.commands.Commands.literal;

final class ZoneCommands {
    static void register(RegisterCommandsEvent event) {
        event.getDispatcher().register(literal("fieldradio").requires(source -> source.hasPermission(2))
                .then(literal("zone")
                        .then(literal("on").executes(context -> toggle(context, true)))
                        .then(literal("off").executes(context -> toggle(context, false)))
                        .then(literal("intensity").then(argument("strength", IntegerArgumentType.integer(1, 10))
                                .executes(ZoneCommands::intensity))))
                .then(literal("debug")
                        .then(literal("start").executes(c -> RadioDebug.record(c.getSource())))
                        .then(literal("stop").executes(c -> RadioDebug.finish(c.getSource())))
                        .then(literal("status").executes(c -> RadioDebug.status(c.getSource()))))
                .then(BotCommands.tree())
                .then(Alliances.tree())
                .then(ConfigCommands.tree()));
    }

    private static int toggle(CommandContext<CommandSourceStack> context, boolean enabled) {
        Zones.of(context.getSource().getLevel()).setEnabled(enabled);
        context.getSource().sendSuccess(() -> Component.translatable(enabled ? "fieldradio.front.on" : "fieldradio.front.off"), true);
        return 1;
    }

    private static int intensity(CommandContext<CommandSourceStack> context) {
        int value = IntegerArgumentType.getInteger(context, "strength");
        Zones.of(context.getSource().getLevel()).setIntensity(value);
        context.getSource().sendSuccess(() -> Component.translatable("fieldradio.front.intensity", value), true);
        return 1;
    }

    private ZoneCommands() {}
}
