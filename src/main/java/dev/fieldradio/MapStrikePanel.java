package dev.fieldradio;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.network.PacketDistributor;

import static dev.fieldradio.XaeroOrders.*;

final class MapStrikePanel {
    private static final int WIDTH = 184, HEADER = 36, ROW = 13, HEIGHT = 211;
    private final FieldRadio.OpenRadio link;
    private final long opened = System.nanoTime();
    private StrikePlan.Preset preset;
    private StrikePlan.Plan plan;
    private int heading, spread = 100;
    private long sent;
    private boolean closed;
    private FieldRadio.Reply reply;

    MapStrikePanel(FieldRadio.OpenRadio link) {
        this.link = link;
        heading = link.heading();
        for (var option : StrikePlan.Preset.values()) {
            if (allowed(option)) {
                preset = option;
                rebuild();
                break;
            }
        }
    }

    boolean waiting() {
        return sent != 0 && (reply == null || reply.status() == Operations.LOADING);
    }

    boolean closed() { return closed; }

    boolean reply(FieldRadio.Reply event) {
        if (event.token() != link.token()) return false;
        reply = event;
        return true;
    }

    private void rebuild() {
        if (preset != null) plan = StrikePlan.create(preset, link.target(), heading, link.settings(), spread);
    }

    void render(GuiGraphics g, Screen screen, Projection view, int mx, int my) {
        if (waiting() && elapsed(sent) > 40) reply = new FieldRadio.Reply(link.token(), Operations.EXPIRED, 0);
        drawPlan(g, screen, view);
        int x = screen.width - WIDTH - 7, y = top(screen);
        var font = Minecraft.getInstance().font;
        g.fill(x + 2, y + 3, x + WIDTH + 4, y + HEIGHT + 4, 0x7b0b1311);
        g.fill(x, y, x + WIDTH, y + HEIGHT, PANEL);
        g.renderOutline(x, y, WIDTH, HEIGHT, BORDER);
        MapIcons.STRIKE.draw(g, x + 8, y + 7, 1, AMBER);
        g.drawString(font, tr("strike_title"), x + 22, y + 7, TEXT, false);
        iconButton(g, x + WIDTH - 24, y + 3, MapIcons.CLOSE, false, contains(mx, my, x + WIDTH - 24, y + 3, 20, 20));
        g.drawString(font, Component.literal("X " + link.target().getX() + "   Z " + link.target().getZ()),
                x + 8, y + 23, MUTED, false);
        if (preset != null) g.drawString(font, tr("strike_cost", stock(), preset.cost), x + 112, y + 23, AMBER, false);
        g.hLine(x + 7, x + WIDTH - 8, y + HEADER - 2, BORDER);
        for (var option : StrikePlan.Preset.values()) {
            int row = y + HEADER + option.ordinal() * ROW;
            boolean active = option == preset;
            boolean hover = contains(mx, my, x + 6, row, WIDTH - 12, ROW);
            if (active || hover) g.fill(x + 6, row, x + WIDTH - 6, row + ROW - 1, active ? 0xff304739 : 0xff243b33);
            var icon = option.air() ? MapIcons.PLANE : MapIcons.TANK;
            icon.draw(g, x + 10, row + 2, 1, active ? ACCENT : MUTED);
            g.drawString(font, Component.translatable("fieldradio.preset." + option.key), x + 25, row + 2,
                    allowed(option) ? active ? ACCENT : TEXT : 0xff738e82, false);
        }
        int row = y + 157;
        control(g, x + 7, row, "-", mx, my);
        control(g, x + 76, row, "+", mx, my);
        control(g, x + 100, row, "-", mx, my);
        control(g, x + 162, row, "+", mx, my);
        Component width = Component.literal(spread + "%");
        g.drawCenteredString(font, width, x + 50, row + 4, TEXT);
        g.drawCenteredString(font, Component.literal(heading + "°"), x + 139, row + 4, TEXT);
        g.drawString(font, font.plainSubstrByWidth(status().getString(), WIDTH - 16), x + 8, y + 176,
                reply != null && reply.status() == Operations.ACCEPTED ? ACCENT : MUTED, false);
        boolean submit = canSubmit();
        g.fill(x + 7, y + 188, x + WIDTH - 7, y + 204, submit ? 0xff34593e : 0xff25352f);
        g.renderOutline(x + 7, y + 188, WIDTH - 14, 16, submit ? ACCENT : BORDER);
        g.drawCenteredString(font, tr("strike_confirm"), x + WIDTH / 2, y + 192, submit ? TEXT : MUTED);
    }

    private void drawPlan(GuiGraphics g, Screen screen, Projection view) {
        if (plan == null) return;
        for (var pass : plan.passes()) {
            path(g, screen, view, pass.center(), link.settings().airApproach(), 35, 0xff99dbdf);
            for (var bomb : pass.bombs()) {
                if (preset == StrikePlan.Preset.SINGLE || preset == StrikePlan.Preset.NUCLEAR) {
                    float radius = StrikePlan.blastRadius(preset == StrikePlan.Preset.SINGLE ? 22 : link.nuclearRadius(), spread);
                    radiusRing(g, screen, view, bomb.target(), radius);
                }
                marker(g, view, bomb.target(), AMBER);
            }
        }
        for (var round : plan.artillery()) {
            path(g, screen, view, round.target(), link.settings().artilleryApproach(), 0, AMBER);
            marker(g, view, round.target(), AMBER);
        }
        int x = view.x(link.target().getX() + .5), y = view.y(link.target().getZ() + .5);
        if (x >= 0 && x < screen.width && y >= 0 && y < screen.height) {
            g.renderOutline(x - 6, y - 6, 13, 13, ACCENT);
            g.fill(x - 1, y - 1, x + 2, y + 2, ACCENT);
        }
    }

    private static void radiusRing(GuiGraphics g, Screen screen, Projection view, net.minecraft.core.BlockPos point, float radius) {
        for (int i = 0; i < 32; i++) {
            if ((i & 1) != 0) continue;
            double a = i * Math.PI / 16, b = (i + 1) * Math.PI / 16;
            double x = point.getX() + .5, z = point.getZ() + .5;
            line(g, screen, view.x(x + radius * Math.cos(a)), view.y(z + radius * Math.sin(a)),
                    view.x(x + radius * Math.cos(b)), view.y(z + radius * Math.sin(b)), 0xffc69455);
        }
    }

    private void path(GuiGraphics g, Screen screen, Projection view, net.minecraft.core.BlockPos point,
                      int approach, int overshoot, int color) {
        Vec3 center = Vec3.atCenterOf(point), bearing = plan.bearing();
        Vec3 from = center.subtract(bearing.scale(approach)), to = center.add(bearing.scale(overshoot));
        line(g, screen, view.x(from.x), view.y(from.z), view.x(to.x), view.y(to.z), color);
    }

    private static void marker(GuiGraphics g, Projection view, net.minecraft.core.BlockPos target, int color) {
        int x = view.x(target.getX() + .5), y = view.y(target.getZ() + .5);
        if (x >= 0 && x < view.width() && y >= 0 && y < view.height()) g.fill(x - 2, y - 2, x + 3, y + 3, color);
    }

    boolean click(Screen screen, Projection view, int mx, int my, int button) {
        int x = screen.width - WIDTH - 7, y = top(screen);
        if (!contains(mx, my, x, y, WIDTH, HEIGHT)) {
            var client = Minecraft.getInstance();
            if (button != 1 || sent != 0 || client.level == null || !client.level.dimension().equals(view.dimension())) return false;
            var source = view.world(mx, my);
            var bearing = Vec3.atCenterOf(link.target()).subtract(Vec3.atCenterOf(source));
            if (bearing.horizontalDistanceSqr() > 4) {
                heading = StrikePlan.heading(bearing);
                rebuild();
            }
            return true;
        }
        if (button != 0) return true;
        if (contains(mx, my, x + WIDTH - 24, y + 3, 20, 20)) { closed = true; return true; }
        if (sent != 0) return true;
        if (my >= y + HEADER && my < y + HEADER + StrikePlan.Preset.values().length * ROW) {
            var option = StrikePlan.Preset.values()[(my - y - HEADER) / ROW];
            if (allowed(option)) preset = option;
        } else if (contains(mx, my, x + 7, y + 157, 15, 15)) spread = Math.max(50, spread - 25);
        else if (contains(mx, my, x + 76, y + 157, 15, 15)) spread = Math.min(250, spread + 25);
        else if (contains(mx, my, x + 100, y + 157, 15, 15)) heading = Math.floorMod(heading - 15, 360);
        else if (contains(mx, my, x + 162, y + 157, 15, 15)) heading = Math.floorMod(heading + 15, 360);
        else if (contains(mx, my, x + 7, y + 188, WIDTH - 14, 16) && canSubmit()) {
            sent = System.nanoTime();
            PacketDistributor.sendToServer(new FieldRadio.Request(link.token(), preset.ordinal(), heading, link.target(), spread));
        }
        rebuild();
        return true;
    }

    private boolean canSubmit() {
        return sent == 0 && preset != null && stock() >= preset.cost
                && elapsed(opened) >= link.cooldown() && elapsed(opened) < Operations.LINK_SECONDS;
    }
    private boolean allowed(StrikePlan.Preset option) { return (link.allowedModes() & option.mask()) != 0; }
    private int stock() {
        if (preset == null) return 0;
        if (preset == StrikePlan.Preset.NUCLEAR) return link.nuclearDocuments();
        return preset.air() ? link.airDocuments() : link.artilleryDocuments();
    }
    private Component status() {
        if (reply != null) return switch (reply.status()) {
            case Operations.ACCEPTED -> tr("strike_accepted", reply.seconds());
            case Operations.LOADING -> tr("strike_loading");
            case Operations.NO_DOCUMENTS -> tr("strike_documents");
            case Operations.UNLOADED -> tr("strike_area_failed");
            case Operations.BUSY -> tr("strike_busy");
            case Operations.COOLDOWN -> tr("strike_cooldown", reply.seconds());
            default -> tr("strike_retry");
        };
        if (sent != 0) return tr("strike_loading");
        if (preset != null && stock() < preset.cost) return tr("strike_documents");
        if (elapsed(opened) >= Operations.LINK_SECONDS) return tr("strike_retry");
        if (elapsed(opened) < link.cooldown()) return tr("strike_cooldown", link.cooldown() - elapsed(opened));
        return tr("strike_hint");
    }
    private static int elapsed(long time) { return (int) ((System.nanoTime() - time) / 1_000_000_000L); }
    private static int top(Screen screen) { return Math.max(3, (screen.height - HEIGHT) / 2); }
    private static boolean contains(int x, int y, int left, int top, int width, int height) {
        return x >= left && x < left + width && y >= top && y < top + height;
    }
    private static void control(GuiGraphics g, int x, int y, String glyph, int mx, int my) {
        g.fill(x, y, x + 15, y + 15, contains(mx, my, x, y, 15, 15) ? 0xff345143 : 0xff243b34);
        g.drawCenteredString(Minecraft.getInstance().font, glyph, x + 7, y + 3, TEXT);
    }
}
