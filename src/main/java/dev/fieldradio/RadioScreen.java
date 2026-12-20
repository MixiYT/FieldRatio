package dev.fieldradio;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.material.MapColor;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.network.PacketDistributor;

final class RadioScreen extends Screen {
    private static final int PANEL_WIDTH = 304, PANEL_HEIGHT = 228, MAP = 136, SAMPLE = 34;
    private static final int GREEN = 0xffb5e3b2, LIGHT = 0xffedf5e6, MUTED = 0xff9caea2, BORDER = 0xff3a5249;
    private static final int AIR = 0xff9fe2ff, ART = 0xffffce7b;
    private static final double SCALE = 1.06;
    private final FieldRadio.OpenRadio link;
    private final Screen parent;
    private final List<Button> choices = new ArrayList<>();
    private final int[][] terrain = new int[SAMPLE][SAMPLE];
    private int left, top, mapX, mapY, age, heading, sentAt;
    private int spread = 100;
    private boolean sent, terrainSampled, journeyMap;
    private BlockPos target;
    private StrikePlan.Preset preset;
    private StrikePlan.Plan plan;
    private FieldRadio.Reply reply;
    private Button transmit, close, turnLeft, turnRight;

    static void open(FieldRadio.OpenRadio link) {
        var client = Minecraft.getInstance();
        if (XaeroOrders.openStrike(client.screen, link)) return;
        client.setScreen(new RadioScreen(link, XaeroOrders.isMap(client.screen) ? client.screen : null));
    }

    static void reply(FieldRadio.Reply message) {
        if (XaeroOrders.reply(message)) return;
        if (Minecraft.getInstance().screen instanceof RadioScreen radio && message.token() == radio.link.token()) {
            radio.reply = message;
            radio.refresh();
        }
    }

    private RadioScreen(FieldRadio.OpenRadio link, Screen parent) {
        super(text("title"));
        this.link = link;
        this.parent = parent;
        this.target = link.target();
        this.heading = link.heading();
        for (var option : StrikePlan.Preset.values()) {
            if (available(option)) { select(option); break; }
        }
    }

    @Override protected void init() {
        left = (width - PANEL_WIDTH) / 2;
        top = (height - PANEL_HEIGHT) / 2;
        mapX = left + 156;
        mapY = top + 39;
        choices.clear();
        for (var option : StrikePlan.Preset.values()) {
            int y = top + 38 + option.ordinal() * 17;
            choices.add(addRenderableWidget(Button.builder(label(option), b -> { select(option); refresh(); })
                    .bounds(left + 10, y, 137, 16).build()));
        }
        turnLeft = addRenderableWidget(Button.builder(Component.literal("← 15°"), b -> turn(-15))
                .bounds(mapX, mapY + MAP + 3, 43, 17).build());
        turnRight = addRenderableWidget(Button.builder(Component.literal("15° →"), b -> turn(15))
                .bounds(mapX + MAP - 43, mapY + MAP + 3, 43, 17).build());
        transmit = addRenderableWidget(Button.builder(text("confirm"), b -> transmit())
                .bounds(left + 10, top + 201, 140, 18).build());
        close = addRenderableWidget(Button.builder(text("cancel"), b -> onClose())
                .bounds(left + 228, top + 201, 66, 18).build());
        if (!terrainSampled) sampleTerrain();
        refresh();
    }

    private boolean available(StrikePlan.Preset option) { return (link.allowedModes() & option.mask()) != 0; }

    private Component label(StrikePlan.Preset option) {
        return Component.translatable("fieldradio.preset." + option.key);
    }

    private void select(StrikePlan.Preset option) {
        preset = option;
        plan = StrikePlan.create(preset, target, heading, link.settings(), spread);
    }

    private void turn(int by) {
        heading = Math.floorMod(heading + by, 360);
        if (preset != null) select(preset);
    }

    private int documents() {
        if (preset == null) return 0;
        if (preset == StrikePlan.Preset.NUCLEAR) return link.nuclearDocuments();
        return preset.air() ? link.airDocuments() : link.artilleryDocuments();
    }

    private void transmit() {
        sent = true;
        sentAt = age;
        PacketDistributor.sendToServer(new FieldRadio.Request(link.token(), preset.ordinal(), heading, target, spread));
        refresh();
    }

    private int cooldown() { return Math.max(0, link.cooldown() - age / 20); }
    private boolean editing() { return !sent && age < Operations.LINK_SECONDS * 20; }

    private void refresh() {
        if (transmit == null) return;
        for (var option : StrikePlan.Preset.values()) {
            Button button = choices.get(option.ordinal());
            button.active = editing() && available(option);
            button.setMessage(option == preset ? Component.literal("▸ ").append(label(option)) : label(option));
        }
        turnLeft.active = turnRight.active = editing();
        transmit.active = editing() && preset != null && cooldown() == 0 && documents() >= preset.cost;
        close.setMessage(text(editing() ? "cancel" : "close"));
    }

    @Override public void tick() {
        age++;
        if (sent && (reply == null || reply.status() == Operations.LOADING)
                && age - sentAt >= (reply != null && reply.status() == Operations.LOADING ? 700 : 100)) {
            reply = new FieldRadio.Reply(link.token(), Operations.EXPIRED, 0);
        }
        refresh();
    }

    @Override public boolean isPauseScreen() { return false; }

    @Override public boolean mouseScrolled(double x, double y, double horizontal, double vertical) {
        if (editing() && x >= mapX && y >= mapY && x < mapX + MAP && y < mapY + MAP && vertical != 0) {
            spread = Math.clamp(spread + (vertical > 0 ? 25 : -25), 50, 250);
            if (preset != null) select(preset);
            return true;
        }
        return super.mouseScrolled(x, y, horizontal, vertical);
    }

    @Override public void onClose() { Minecraft.getInstance().setScreen(parent); }

    @Override public boolean mouseClicked(double x, double y, int button) {
        return (button == 0 || button == 1) && pointFromMap(x, y, button) || super.mouseClicked(x, y, button);
    }

    @Override public boolean mouseDragged(double x, double y, int button, double dx, double dy) {
        return (button == 0 || button == 1) && pointFromMap(x, y, button) || super.mouseDragged(x, y, button, dx, dy);
    }

    private boolean pointFromMap(double x, double y, int button) {
        if (!editing() || x < mapX || y < mapY || x >= mapX + MAP || y >= mapY + MAP) return false;
        int wx = link.target().getX() + (int) Math.round((x - mapX - MAP / 2.0) / SCALE);
        int wz = link.target().getZ() + (int) Math.round((y - mapY - MAP / 2.0) / SCALE);
        if (button == 0) {
            var world = Minecraft.getInstance().level;
            BlockPos point = new BlockPos(wx, target.getY(), wz);
            if (world == null || !world.hasChunkAt(point)) return true;
            int height = world.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, wx, wz) - 1;
            target = point.atY(height);
        } else {
            Vec3 incoming = new Vec3(target.getX() - wx, 0, target.getZ() - wz);
            if (incoming.lengthSqr() > 25) heading = StrikePlan.heading(incoming);
        }
        if (preset != null) select(preset);
        return true;
    }

    private void sampleTerrain() {
        var world = Minecraft.getInstance().level;
        if (world == null) return;
        terrainSampled = true;
        int cell = MAP / SAMPLE;
        for (int ix = 0; ix < SAMPLE; ix++) {
            for (int iz = 0; iz < SAMPLE; iz++) {
                int x = link.target().getX() + (int) Math.round((ix * cell + cell / 2.0 - MAP / 2.0) / SCALE);
                int z = link.target().getZ() + (int) Math.round((iz * cell + cell / 2.0 - MAP / 2.0) / SCALE);
                var column = new BlockPos(x, 0, z);
                if (!world.hasChunkAt(column)) {
                    terrain[ix][iz] = ((ix + iz) & 1) == 0 ? 0xff243430 : 0xff1d2b28;
                    continue;
                }
                int y = world.getHeight(Heightmap.Types.MOTION_BLOCKING, x, z) - 1;
                var top = column.atY(y);
                var color = world.getBlockState(top).getMapColor(world, top);
                int rgb = color.calculateRGBColor(y > link.target().getY() + 4 ? MapColor.Brightness.HIGH : MapColor.Brightness.NORMAL);
                int red = ((rgb >> 16) & 255) * 55 / 100 + 10;
                int green = ((rgb >> 8) & 255) * 55 / 100 + 18;
                int blue = (rgb & 255) * 55 / 100 + 14;
                terrain[ix][iz] = 0xff000000 | red << 16 | green << 8 | blue;
            }
        }
        MapBackdrop.request(world.dimension(), link.target(), (int) Math.ceil(MAP / (2 * SCALE)), SAMPLE, tile -> {
            if (Minecraft.getInstance().screen != this) return;
            for (int x = 0; x < SAMPLE; x++) {
                for (int z = 0; z < SAMPLE; z++) {
                    if (tile[x][z] != 0) terrain[x][z] = tile[x][z];
                }
            }
            journeyMap = true;
        });
    }

    // Screen renders this layer after the world blur and before its widgets.
    @Override protected void renderMenuBackground(GuiGraphics g) {
        g.fill(0, 0, width, height, 0xa6081012);
        g.fill(left + 3, top + 5, left + PANEL_WIDTH + 4, top + PANEL_HEIGHT + 5, 0x90000000);
        g.fillGradient(left, top, left + PANEL_WIDTH, top + PANEL_HEIGHT, 0xff1a2825, 0xff101916);
        g.renderOutline(left, top, PANEL_WIDTH, PANEL_HEIGHT, BORDER);
        g.fill(left, top, left + PANEL_WIDTH, top + 2, 0xff78ad83);
        g.renderItem(new ItemStack(FieldRadio.RADIO.get()), left + 12, top + 10);
        g.drawString(font, title, left + 34, top + 9, LIGHT);
        g.drawString(font, text("target", target.getX(), target.getY(), target.getZ()), left + 34, top + 22, MUTED, false);
        if (preset != null) {
            var info = preset.air() ? text("flight_count", plan.passes().size(),
                    plan.passes().stream().mapToInt(pass -> pass.bombs().size()).sum())
                    : text("rounds", plan.artillery().size());
            g.drawString(font, info, left + 158, top + 9, preset.air() ? AIR : ART, false);
            g.drawString(font, text("documents", documents(), preset.cost), left + 158, top + 22, MUTED, false);
        }
        renderMap(g);
        g.drawCenteredString(font, heading + "°", mapX + MAP / 2, mapY + MAP + 8, LIGHT);
        g.enableScissor(left + 154, top + 198, left + 226, top + 225);
        int y = top + 199;
        for (FormattedCharSequence line : font.split(status(), 72)) {
            g.drawString(font, line, left + 154, y, statusColor(), false);
            y += 9;
        }
        g.disableScissor();
    }

    private void renderMap(GuiGraphics g) {
        g.fill(mapX, mapY, mapX + MAP, mapY + MAP, 0xff243430);
        int cell = MAP / SAMPLE;
        if (terrainSampled) {
            for (int x = 0; x < SAMPLE; x++) for (int z = 0; z < SAMPLE; z++) {
                int px = mapX + x * cell, pz = mapY + z * cell;
                g.fill(px, pz, px + cell, pz + cell, terrain[x][z]);
            }
        }
        g.enableScissor(mapX + 1, mapY + 1, mapX + MAP - 1, mapY + MAP - 1);
        for (int grid = -48; grid <= 48; grid += 16) {
            g.vLine(px(grid), mapY, mapY + MAP - 1, 0x3fbaebcd);
            g.hLine(mapX, mapX + MAP - 1, pz(grid), 0x3fbaebcd);
        }
        if (plan != null) {
            Vec3 dir = plan.bearing();
            for (var pass : plan.passes()) {
                double x = pass.center().getX() - link.target().getX(), z = pass.center().getZ() - link.target().getZ();
                double startX = x - dir.x * link.settings().airApproach(), startZ = z - dir.z * link.settings().airApproach();
                line(g, px(startX), pz(startZ), px(x + dir.x * 31), pz(z + dir.z * 31), AIR, true);
                arrow(g, x - dir.x * 20, z - dir.z * 20, dir, AIR);
                for (var bomb : pass.bombs()) impact(g, bomb.target(), AIR);
            }
            for (var round : plan.artillery()) {
                double x = round.target().getX() - link.target().getX(), z = round.target().getZ() - link.target().getZ();
                double distance = link.settings().artilleryApproach();
                line(g, px(x - dir.x * distance), pz(z - dir.z * distance), px(x), pz(z), ART, false);
                impact(g, round.target(), ART);
            }
            if (preset == StrikePlan.Preset.NUCLEAR) {
                g.renderOutline(px(target.getX() - link.target().getX() - 12),
                        pz(target.getZ() - link.target().getZ() - 12), 26, 26, 0xfff0a578);
            }
        }
        g.drawCenteredString(font, "N", mapX + MAP / 2, mapY + 4, LIGHT);
        g.fill(mapX + MAP - 36, mapY + MAP - 14, mapX + MAP - 3, mapY + MAP - 3, 0xe5162721);
        g.drawCenteredString(font, spread + "%", mapX + MAP - 19, mapY + MAP - 12, LIGHT);
        if (journeyMap) g.drawString(font, "JourneyMap", mapX + 4, mapY + MAP - 12, LIGHT);
        g.renderOutline(px(target.getX() - link.target().getX()) - 4, pz(target.getZ() - link.target().getZ()) - 4, 9, 9, GREEN);
        g.disableScissor();
        g.renderOutline(mapX, mapY, MAP, MAP, BORDER);
    }

    private void arrow(GuiGraphics g, double x, double z, Vec3 dir, int color) {
        line(g, px(x - dir.x * 6 + dir.z * 4), pz(z - dir.z * 6 - dir.x * 4), px(x), pz(z), color, false);
        line(g, px(x - dir.x * 6 - dir.z * 4), pz(z - dir.z * 6 + dir.x * 4), px(x), pz(z), color, false);
    }

    private void impact(GuiGraphics g, BlockPos target, int color) {
        int x = px(target.getX() - link.target().getX()), z = pz(target.getZ() - link.target().getZ());
        g.fill(x - 1, z - 1, x + 2, z + 2, color);
    }

    private int px(double world) { return mapX + MAP / 2 + (int) Math.round(world * SCALE); }
    private int pz(double world) { return mapY + MAP / 2 + (int) Math.round(world * SCALE); }

    private static void line(GuiGraphics g, int x0, int y0, int x1, int y1, int color, boolean dashed) {
        int steps = Math.max(Math.abs(x1 - x0), Math.abs(y1 - y0));
        for (int i = 0; i <= steps; i++) {
            if (dashed && (i / 4) % 2 == 1) continue;
            int x = steps == 0 ? x0 : x0 + (x1 - x0) * i / steps;
            int y = steps == 0 ? y0 : y0 + (y1 - y0) * i / steps;
            g.fill(x, y, x + 1, y + 1, color);
        }
    }

    private Component status() {
        if (reply != null) return switch (reply.status()) {
            case Operations.ACCEPTED -> text("ok_short", reply.seconds());
            case Operations.COOLDOWN -> text("wait_short", reply.seconds());
            case Operations.UNAVAILABLE -> text("disabled");
            case Operations.BUSY -> text("busy_short");
            case Operations.NO_DOCUMENTS -> text("need_papers");
            case Operations.UNLOADED -> text("unloaded");
            case Operations.LOADING -> text("sending");
            default -> text("expired_short");
        };
        if (sent) return text("sending");
        if (!editing()) return text("expired_short");
        if (cooldown() > 0) return text("wait_short", cooldown());
        if (preset != null && documents() < preset.cost) return text("need_papers");
        return text("map_hint");
    }

    private int statusColor() { return reply == null ? MUTED : reply.status() == Operations.ACCEPTED ? GREEN : 0xffffb38c; }

    private static Component text(String key, Object... args) {
        return Component.translatable("fieldradio.screen." + key, args);
    }
}
