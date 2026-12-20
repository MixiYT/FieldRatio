package dev.fieldradio;

import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import java.util.TreeSet;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.arguments.TeamArgument;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.saveddata.SavedData;

import static net.minecraft.commands.Commands.argument;
import static net.minecraft.commands.Commands.literal;

final class Alliances extends SavedData {
    private static final Factory<Alliances> FACTORY = new Factory<>(Alliances::new, Alliances::load, null);
    private final TreeSet<String> links = new TreeSet<>();

    static Alliances of(ServerLevel level) {
        return level.getServer().overworld().getDataStorage().computeIfAbsent(FACTORY, FieldRadio.ID + "_alliances");
    }

    private static String key(String a, String b) {
        return a.compareTo(b) < 0 ? a + " ↔ " + b : b + " ↔ " + a;
    }

    boolean has(String a, String b) { return links.contains(key(a, b)); }

    static Alliances load(CompoundTag root, HolderLookup.Provider registries) {
        var data = new Alliances();
        for (var entry : root.getList("pairs", Tag.TAG_STRING)) data.links.add(entry.getAsString());
        return data;
    }

    @Override public CompoundTag save(CompoundTag root, HolderLookup.Provider registries) {
        var pairs = new ListTag();
        for (String link : links) pairs.add(net.minecraft.nbt.StringTag.valueOf(link));
        root.put("pairs", pairs);
        return root;
    }

    static LiteralArgumentBuilder<CommandSourceStack> tree() {
        var root = literal("alliance").then(literal("list").executes(ctx -> {
            var links = of(ctx.getSource().getLevel()).links;
            ctx.getSource().sendSuccess(() -> Component.literal(links.isEmpty() ? "Нет союзов" : String.join(", ", links)), false);
            return links.size();
        }));
        for (boolean add : new boolean[]{true, false}) {
            root.then(literal(add ? "add" : "remove").then(argument("first", TeamArgument.team())
                    .then(argument("second", TeamArgument.team()).executes(ctx -> {
                        String a = TeamArgument.getTeam(ctx, "first").getName();
                        String b = TeamArgument.getTeam(ctx, "second").getName();
                        var data = of(ctx.getSource().getLevel());
                        if (a.equals(b) || data.has(a, b) == add) {
                            ctx.getSource().sendFailure(Component.literal(a.equals(b) ? "Выберите разные команды"
                                    : add ? "Союз уже заключён" : "Союза нет"));
                            return 0;
                        }
                        String pair = key(a, b);
                        if (add) data.links.add(pair);
                        else data.links.remove(pair);
                        data.setDirty();
                        ctx.getSource().sendSuccess(() -> Component.literal((add ? "Союз заключён " : "Союз расторгнут ") + pair), true);
                        return 1;
                    }))));
        }
        return root;
    }
}
