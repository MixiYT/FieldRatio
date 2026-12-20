package dev.fieldradio;

import com.atsuishio.superbwarfare.item.gun.GunItem;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.arguments.EntityArgument;
import net.minecraft.commands.arguments.ResourceLocationArgument;
import net.minecraft.commands.arguments.TeamArgument;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.AABB;
import net.neoforged.fml.ModList;

import static net.minecraft.commands.Commands.argument;
import static net.minecraft.commands.Commands.literal;

final class BotCommands {
    static LiteralArgumentBuilder<CommandSourceStack> tree() {
        return literal("bot")
                .then(literal("observe").requires(s -> s.hasPermission(2))
                        .then(literal("on").executes(c -> BotService.watch(c.getSource().getPlayerOrException(),true)))
                        .then(literal("off").executes(c -> BotService.watch(c.getSource().getPlayerOrException(),false)))
                        .then(literal("history").executes(c -> BotService.history(c.getSource().getPlayerOrException()))))
                .then(literal("on").executes(context -> setAi(context, true)))
                .then(literal("off").executes(context -> setAi(context, false)))
                .then(literal("spawn").then(argument("team", TeamArgument.team()).then(
                        argument("gun", ResourceLocationArgument.id()).suggests(BotCommands::examples)
                                .executes(context -> spawn(context, "", RadioConfig.TRAINING.get()))
                                .then(literal("training").then(argument("level", IntegerArgumentType.integer(1, 5))
                                        .executes(context -> spawn(context, "", IntegerArgumentType.getInteger(context, "level")))
                                        .then(argument("skin", StringArgumentType.word()).executes(context ->
                                                spawn(context, StringArgumentType.getString(context, "skin"), IntegerArgumentType.getInteger(context, "level"))))))
                                .then(argument("skin", StringArgumentType.word()).suggests((context, builder) ->
                                        net.minecraft.commands.SharedSuggestionProvider.suggest(
                                                context.getSource().getServer().getPlayerNames(), builder))
                                        .executes(context -> spawn(context, StringArgumentType.getString(context, "skin"), RadioConfig.TRAINING.get()))
                                        .then(literal("training").then(argument("level", IntegerArgumentType.integer(1, 5))
                                                .executes(context -> spawn(context, StringArgumentType.getString(context, "skin"), IntegerArgumentType.getInteger(context, "level")))))))))
                .then(BotSupply.command())
                .then(literal("equip").then(argument("bot", EntityArgument.entity()).then(
                        argument("gun", ResourceLocationArgument.id()).suggests(BotCommands::examples).executes(BotCommands::equip))));
    }

    private static int setAi(CommandContext<CommandSourceStack> context, boolean enabled) {
        RadioConfig.BOTS.set(enabled);
        RadioConfig.BOTS.save();
        context.getSource().sendSuccess(() -> Component.translatable(enabled ? "fieldradio.bot.ai_on" : "fieldradio.bot.ai_off"), true);
        return 1;
    }

    private static java.util.concurrent.CompletableFuture<com.mojang.brigadier.suggestion.Suggestions> examples(
            CommandContext<CommandSourceStack> context, com.mojang.brigadier.suggestion.SuggestionsBuilder builder) {
        var guns = availableGuns();
        return net.minecraft.commands.SharedSuggestionProvider.suggest(guns, builder);
    }

    private static int spawn(CommandContext<CommandSourceStack> context, String skin, int training) throws CommandSyntaxException {
        if (!skin.isEmpty() && !skin.matches("[A-Za-z0-9_]{1,16}")) return fail(context, "invalid_skin");
        var source = context.getSource();
        var level = source.getLevel();
        var at = source.getPosition();
        var team = TeamArgument.getTeam(context, "team");
        var gun = gun(level, ResourceLocationArgument.getId(context, "gun"));
        if (gun.isEmpty()) return fail(context, "invalid_gun");
        CombatBot bot = FieldRadio.BOT.get().create(level);
        if (bot == null) return fail(context, "position");
        bot.setTraining(training);
        bot.moveTo(at.x, at.y, at.z, source.getRotation().y, 0);
        if (!level.noCollision(bot) || !level.addFreshEntity(bot)) return fail(context, "position");
        bot.equip(gun);
        bot.assign(team);
        if (source.getEntity() instanceof net.minecraft.server.level.ServerPlayer player) bot.setCommander(player.getUUID());
        if (!skin.isEmpty()) bot.setSkinName(skin);
        source.sendSuccess(() -> Component.translatable("fieldradio.bot.spawned", team.getDisplayName(), gun.getHoverName()), true);
        return 1;
    }

    private static int equip(CommandContext<CommandSourceStack> context) throws CommandSyntaxException {
        if (!(EntityArgument.getEntity(context, "bot") instanceof CombatBot bot)) return fail(context, "invalid_bot");
        ItemStack gun = gun(context.getSource().getLevel(), ResourceLocationArgument.getId(context, "gun"));
        if (gun.isEmpty()) return fail(context, "invalid_gun");
        bot.equip(gun);
        context.getSource().sendSuccess(() -> Component.translatable("fieldradio.bot.equipped", gun.getHoverName()), true);
        return 1;
    }

    static java.util.Set<String> availableGuns() {
        var guns = new java.util.TreeSet<String>();
        for (var item : BuiltInRegistries.ITEM) {
            if (item instanceof GunItem) guns.add(BuiltInRegistries.ITEM.getKey(item).toString());
        }
        if (ModList.get().isLoaded("tacz")) TaczSupport.addGuns(guns);
        return guns;
    }

    static ItemStack gun(ServerLevel level, ResourceLocation id) {
        var item = BuiltInRegistries.ITEM.get(id);
        if (item instanceof GunItem) {
            ItemStack stack = new ItemStack(item);
            CombatBot.refillSbw(stack);
            return stack;
        }
        return ModList.get().isLoaded("tacz") ? TaczSupport.create(level, id) : ItemStack.EMPTY;
    }

    private static int fail(CommandContext<CommandSourceStack> ctx, String result) {
        ctx.getSource().sendFailure(Component.translatable("fieldradio.bot." + result));
        return 0;
    }

    private BotCommands() {}
}
