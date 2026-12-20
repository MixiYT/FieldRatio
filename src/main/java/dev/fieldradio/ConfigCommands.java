package dev.fieldradio;

import com.electronwill.nightconfig.core.UnmodifiableConfig;
import com.mojang.brigadier.arguments.BoolArgumentType;
import com.mojang.brigadier.arguments.DoubleArgumentType;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import java.util.Arrays;
import java.util.List;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.network.chat.Component;
import net.neoforged.neoforge.common.ModConfigSpec;

import static net.minecraft.commands.Commands.argument;
import static net.minecraft.commands.Commands.literal;

final class ConfigCommands {
    static LiteralArgumentBuilder<CommandSourceStack> tree() {
        var root = literal("config");
        addEntries(root, RadioConfig.SPEC.getValues());
        root.then(literal("explosions")
                .then(option("airBlocks", RadioConfig.BOMB_BLOCK_DAMAGE))
                .then(option("artilleryBlocks", RadioConfig.RADIO_BLOCK_DAMAGE))
                .then(option("airPower", RadioConfig.BOMB_POWER))
                .then(option("artilleryPower", RadioConfig.ARTILLERY_POWER))
                .then(option("bombRadius", RadioConfig.BOMB_RADIUS))
                .then(option("bombDamage", RadioConfig.BOMB_DAMAGE)));
        return root.then(option("cooldown", RadioConfig.COOLDOWN));
    }

    private static void addEntries(LiteralArgumentBuilder<CommandSourceStack> parent, UnmodifiableConfig section) {
        parent.executes(context -> {
            String keys = String.join(", ", section.valueMap().keySet());
            context.getSource().sendSuccess(() -> Component.translatable("fieldradio.config.options", keys), false);
            return section.size();
        });
        section.valueMap().forEach((key, entry) -> {
            if (entry instanceof UnmodifiableConfig child) {
                var group = literal(key);
                addEntries(group, child);
                parent.then(group);
            } else if (entry instanceof ModConfigSpec.ConfigValue<?> value) {
                parent.then(option(key, value));
            }
        });
    }

    private static LiteralArgumentBuilder<CommandSourceStack> option(String name, ModConfigSpec.ConfigValue<?> setting) {
        String path = String.join(".", setting.getPath());
        var node = literal(name).executes(context -> {
            String displayed = String.valueOf(setting.get());
            context.getSource().sendSuccess(() -> Component.translatable("fieldradio.config.value", path, displayed), false);
            return 1;
        });
        var spec = setting.getSpec();
        if (setting instanceof ModConfigSpec.BooleanValue value) {
            return node.then(argument("value", BoolArgumentType.bool())
                    .executes(context -> set(context, value, BoolArgumentType.getBool(context, "value"))));
        }
        if (setting instanceof ModConfigSpec.IntValue value) {
            ModConfigSpec.Range<Integer> range = spec.getRange();
            return node.then(argument("value", IntegerArgumentType.integer(range.getMin(), range.getMax()))
                    .executes(context -> set(context, value, IntegerArgumentType.getInteger(context, "value"))));
        }
        if (setting instanceof ModConfigSpec.DoubleValue value) {
            ModConfigSpec.Range<Double> range = spec.getRange();
            return node.then(argument("value", DoubleArgumentType.doubleArg(range.getMin(), range.getMax()))
                    .executes(context -> set(context, value, DoubleArgumentType.getDouble(context, "value"))));
        }
        if (setting == RadioConfig.PATROL_TEAM || setting == RadioConfig.PATROL_RIVAL) {
            var value = setting == RadioConfig.PATROL_TEAM ? RadioConfig.PATROL_TEAM : RadioConfig.PATROL_RIVAL;
            return node.then(argument("value", StringArgumentType.string())
                    .executes(context -> set(context, value, StringArgumentType.getString(context, "value"))));
        }
        if (spec.getDefault() instanceof List<?>) {
            @SuppressWarnings("unchecked")
            var value = (ModConfigSpec.ConfigValue<List<? extends String>>) setting;
            return node.then(argument("value", StringArgumentType.greedyString()).executes(context -> {
                String raw = StringArgumentType.getString(context, "value").trim();
                List<String> entries = raw.equals("[]") ? List.of() : Arrays.stream(raw.split(",", -1)).map(String::trim).toList();
                List<String> allowed = value == RadioConfig.FRONT_WEAPONS ? FrontSound.ids() : List.of("mortar", "rocket", "cannon", "grenade");
                if (!allowed.containsAll(entries)) {
                    context.getSource().sendFailure(Component.translatable("fieldradio.config.options", String.join(", ", allowed)));
                    return 0;
                }
                return set(context, value, entries);
            }));
        }
        return node;
    }

    private static <T> int set(CommandContext<CommandSourceStack> context, ModConfigSpec.ConfigValue<T> setting, T value) {
        setting.set(value);
        setting.save();
        context.getSource().sendSuccess(() -> Component.translatable("fieldradio.config.value",
                String.join(".", setting.getPath()), String.valueOf(value)), true);
        return 1;
    }
}
