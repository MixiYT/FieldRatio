package dev.fieldradio;

import com.atsuishio.superbwarfare.entity.vehicle.base.VehicleEntity;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.UUID;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ScreenEvent;
import net.neoforged.neoforge.network.PacketDistributor;

@EventBusSubscriber(modid = FieldRadio.ID, value = Dist.CLIENT)
final class XaeroOrders {
    private static final String MAP_CLASS = "xaero.map.gui.GuiMap";
    static final int PANEL = 0xff172726, BORDER = 0xff435e56, TEXT = 0xffe6f4ee;
    static final int ACCENT = 0xffb7e5a1, MUTED = 0xffaac5ba, AMBER = 0xffffce89;
    private static final int CELL = 22;
    private static final LinkedHashSet<UUID> selected = new LinkedHashSet<>();
    private static final java.util.Map<UUID,BlockPos> remoteBots=new java.util.LinkedHashMap<>();
    private static net.minecraft.nbt.CompoundTag reports=new net.minecraft.nbt.CompoundTag();
    static void remote(net.minecraft.nbt.CompoundTag data) {
        reports=data;
        remoteBots.clear();
        if(data==null)return;
        for(var key:data.getAllKeys())try {remoteBots.put(UUID.fromString(key),BlockPos.of(data.getCompound(key).getLong("pos")));}catch(IllegalArgumentException ignored){}
    }
    private static final List<BlockPos> route = new ArrayList<>();
    private static Screen activeMap;
    private static Reader reader;
    private static boolean expanded, unavailable;
    private static Mode mode = Mode.SELECT;
    private static Formation formation = Formation.LINE;
    private static boolean chooseFormation;
    private static int areaRadius = 12;
    private static int defensePlan, assaultMask=7;
    private static boolean drawing;
    private static final String[] DEFENSE={"Смешанная","Гарнизон","Полевые позиции","Усиленный резерв"};
    private static final String[] ASSAULT={"Прямой","Левый фланг","Правый фланг","Охват","Заход в тыл","Рисовать путь"};
    private static void trace(BlockPos point) {
        if(route.isEmpty() || route.getLast().distSqr(point)>=25)route.add(point);
        if(route.size()>BotOrders.MAX_POINTS) {
            int remove=1;
            double smallest=Double.MAX_VALUE;
            for(int i=1;i<route.size()-1;i++) {
                var a=route.get(i-1);var b=route.get(i);var c=route.get(i+1);
                double area=Math.abs((double)(b.getX()-a.getX())*(c.getZ()-a.getZ())-(double)(b.getZ()-a.getZ())*(c.getX()-a.getX()));
                if(area<smallest){smallest=area;remove=i;}
            }
            route.remove(remove);
        }
    }
    private static final Mode[] TASKS = {Mode.TRENCH, Mode.FORTIFY, Mode.DEFEND, Mode.ASSAULT, Mode.FLY, Mode.LAND, Mode.WEAPON_BACK, Mode.WEAPON_HANDS, Mode.WEAPON_AUTO};
    private static final int MAIN = Mode.TRENCH.ordinal();
    private static Drag drag;
    private static MapStrikePanel strike;
    private static VehicleEntity crewWeapon;

    private record Drag(int x, int y, boolean add) {}
    private record Unit(List<CombatBot> members, VehicleEntity vehicle, int x, int y) {
        boolean selected() { return members.stream().anyMatch(bot -> selected.contains(bot.getUUID())); }
    }

    private enum Mode {
        SELECT(null), MOVE(BotOrders.Action.MOVE), HOLD(BotOrders.Action.HOLD), PATROL(BotOrders.Action.PATROL),
        RETURN_FIRE(BotOrders.Action.RETURN_FIRE), ENGAGE(BotOrders.Action.ENGAGE), BOARD(BotOrders.Action.BOARD),
        DISEMBARK(BotOrders.Action.DISEMBARK), STRIKE(null), CREW(null), PRONE(BotOrders.Action.PRONE), STAND(BotOrders.Action.STAND),
        TRENCH(BotOrders.Action.TRENCH), FORTIFY(BotOrders.Action.FORTIFY),
        DEFEND(BotOrders.Action.DEFEND), ASSAULT(BotOrders.Action.ASSAULT), FLY(BotOrders.Action.FLY), LAND(BotOrders.Action.LAND),
        WEAPON_BACK(BotOrders.Action.WEAPON_BACK), WEAPON_HANDS(BotOrders.Action.WEAPON_HANDS), WEAPON_AUTO(BotOrders.Action.WEAPON_AUTO);
        final BotOrders.Action action;
        Mode(BotOrders.Action action) { this.action = action; }
        Component label() { return tr(name().toLowerCase(java.util.Locale.ROOT)); }
        MapIcons icon() { return MapIcons.valueOf(name()); }
    }

    static boolean isMap(Screen screen) { return screen != null && screen.getClass().getName().equals(MAP_CLASS); }
    static boolean openStrike(Screen screen, FieldRadio.OpenRadio link) {
        if (screen != activeMap || !isMap(screen) || mode != Mode.STRIKE) return false;
        strike = new MapStrikePanel(link);
        return true;
    }

    static boolean reply(FieldRadio.Reply reply) {
        return strike != null && Minecraft.getInstance().screen == activeMap && strike.reply(reply);
    }

    @SubscribeEvent
    static void render(ScreenEvent.Render.Post event) {
        Screen screen = event.getScreen();
        var client = Minecraft.getInstance();
        if (!isMap(screen) || client.player == null || client.level == null) return;
        Projection view = projection(screen);
        if (view == null) return;
        if (activeMap != screen) {
            activeMap = screen;
            expanded = false;
            chooseFormation = false;
            mode = Mode.SELECT;
            selected.clear();
            drawing=false;route.clear();
            drag = null;
            strike = null;
        }
        var g = event.getGuiGraphics();
        int mouseX = event.getMouseX(), mouseY = event.getMouseY();
        g.pose().pushPose();
        g.pose().translate(0, 0, 400);
        if (expanded && sameDimension(view)) {
            for(var entry:remoteBots.entrySet()) {

                int px=view.x(entry.getValue().getX()),py=view.y(entry.getValue().getZ());
                var report=reports.getCompound(entry.getKey().toString());
                if(selected.contains(entry.getKey())) {
                    int ax=px,ay=py;
                    for(long packed:report.getLongArray("path")) {
                        var point=BlockPos.of(packed);
                        int bx=view.x(point.getX()),by=view.y(point.getZ());
                        line(g,screen,ax,ay,bx,by,0xffe6c982);
                        ax=bx;ay=by;
                    }
                }
                if(!onScreen(screen,px,py))continue;
                if(Math.abs(mouseX-px)<6 && Math.abs(mouseY-py)<6)
                    g.drawCenteredString(client.font,report.getString("state"),px,py-26,TEXT);
                g.renderOutline(px-5,py-5,11,11,selected.contains(entry.getKey())?0xffffff66:0xff9fcaab);
            }
            if(drawing)trace(view.world(mouseX,mouseY));
            drawRoutes(g, screen, view);
            if (mode == Mode.BOARD) {
                for (var post : com.google.common.collect.Streams.stream(client.level.entitiesForRendering()).filter(PostEntity.class::isInstance).map(PostEntity.class::cast).filter(p -> !p.isVehicle()).toList()) {
                    int x = view.x(post.getX()), y = view.y(post.getZ());
                    if (!onScreen(screen, x, y)) continue;
                    g.fill(x - 9, y - 9, x + 10, y + 10, PANEL);
                    g.renderOutline(x - 9, y - 9, 19, 19, AMBER);
                    g.renderItem(post.getPickResult(), x - 8, y - 8);
                }
            }
            if (mode.action != null && mode.action.area() && !selected.isEmpty() && !chooseFormation
                    && mouseY < toolbarY(screen) - (mode==Mode.ASSAULT?110:68)) {
                var center = view.world(mouseX, mouseY);
                int color = mode == Mode.DEFEND ? ACCENT : 0xffff9966;
                int x = view.x(center.getX() + .5 + areaRadius), y = view.y(center.getZ() + .5);
                for (int i = 1; i <= 64; i++) {
                    double angle = i * Math.PI / 32;
                    int nx = view.x(center.getX() + .5 + Math.cos(angle) * areaRadius);
                    int ny = view.y(center.getZ() + .5 + Math.sin(angle) * areaRadius);
                    line(g, screen, x, y, nx, ny, color);
                    x = nx;
                    y = ny;
                }
                g.drawCenteredString(Minecraft.getInstance().font, mode.label(), mouseX, mouseY - 16, color);
            }
            if(condition!=0)g.drawString(client.font,condition==1?"Ctrl+Q · После 3 с без боя":"Ctrl+Q · Задержка 5 с",56,22,AMBER);
            if(filter!=0) event.getGuiGraphics().drawString(Minecraft.getInstance().font,filter==1?"Ctrl+F · Пехота":"Ctrl+F · Техника",56,10,ACCENT);
            for (Unit unit : units(view)) drawUnit(g, screen, unit, mouseX, mouseY);
            if (drag != null) {
                int left = Math.min(drag.x(), mouseX), top = Math.min(drag.y(), mouseY);
                int width = Math.abs(drag.x() - mouseX), height = Math.abs(drag.y() - mouseY);
                g.fill(left, top, left + width + 1, top + height + 1, 0x3846a99a);
                g.renderOutline(left, top, width + 1, height + 1, ACCENT);
            }
        }
        drawToolbar(g, screen, mouseX, mouseY);
        if (strike != null) {
            strike.render(g, screen, view, mouseX, mouseY);
        }
        g.pose().popPose();
    }

    private static void drawToolbar(GuiGraphics g, Screen screen, int mx, int my) {
        var font = Minecraft.getInstance().font;
        int left = left(screen), y = toolbarY(screen);
        int width = expanded ? (MAIN + 2) * CELL + 12 : 77;
        g.fill(left - 2, y - 22, left + width + 2, y + CELL + 5, 0x760a1311);
        g.fill(left, y - 21, left + width, y + CELL + 2, PANEL);
        g.renderOutline(left, y - 21, width, CELL + 23, BORDER);
        g.drawString(font, tr("toggle"), left + 7, y - 14, TEXT, false);
        if (expanded) {
            g.drawString(font, tr("selection", selected.size()), left + 55, y - 14, MUTED, false);
            g.fill(left + 5, y - 2, left + width - 5, y - 1, BORDER);
        }
        iconButton(g, left + 4, y, MapIcons.HQ, expanded, hit(mx, my, left + 4, y));
        if (!expanded) {
            g.drawString(font, tr("open"), left + 28, y + 6, MUTED, false);
            return;
        }
        Component hint = mode == Mode.CREW ? tr(selected.size() != 1 ? "crew_select"
                : crewWeapon == null ? "crew_weapon" : "crew_target") : tr("hint_short");
        for (Mode option : Mode.values()) {
            if (option.ordinal() >= MAIN) break;
            int x = left + 4 + (option.ordinal() + 1) * CELL;
            boolean hover = hit(mx, my, x, y);
            iconButton(g, x, y, option.icon(), option == mode, hover);
            if (hover) hint = option.label();
        }
        int fx = left + 4 + (MAIN + 1) * CELL;
        boolean hover = hit(mx, my, fx, y);
        iconButton(g, fx, y, MapIcons.valueOf(formation.name()), chooseFormation, hover);
        if (hover) hint = formationLabel(formation);
        if (chooseFormation) {
            for (Formation value : Formation.values()) {
                int x = formationX(screen, value);
                boolean over = hit(mx, my, x, y - 46);
                iconButton(g, x, y - 46, MapIcons.valueOf(value.name()), value == formation, over);
                if (over) hint = formationLabel(value);
            }
        }
        if (!chooseFormation) {
            int x = left + 4, row = y - 46;
            boolean area = mode.action != null && mode.action.area();
            g.fill(left, row - 2, left + (area ? TASKS.length + 5 : TASKS.length) * CELL + 8, row + CELL + 1, PANEL);
            for (var task : TASKS) {
                boolean over = hit(mx, my, x, row);
                iconButton(g, x, row, task.icon(), mode == task, over);
                if (over || mode == task && my < row) hint = task.label();
                x += CELL;
            }
            if (area) {
                iconButton(g, x, row, MapIcons.MINUS, false, hit(mx, my, x, row));
                iconButton(g, x + CELL * 4, row, MapIcons.PLUS, false, hit(mx, my, x + CELL * 4, row));
                String plan=mode==Mode.DEFEND?DEFENSE[defensePlan]:"Группы · "+Integer.bitCount(assaultMask)+"   |   Авторазделение";
                if(mode==Mode.ASSAULT)for(int i=0;i<6;i++) {
                    int bx=left+4+(i%3)*81,by=row-64+(i/3)*20;
                    boolean enabled=(assaultMask&(1<<i))!=0;
                    g.fill(bx,by,bx+80,by+19,enabled?0xff295643:PANEL);
                    g.renderOutline(bx,by,80,19,enabled?ACCENT:0xff546460);
                    g.drawCenteredString(font,ASSAULT[i],bx+40,by+5,enabled?ACCENT:TEXT);
                }
                g.fill(left+4,row-22,left+4+CELL*11,row-3,PANEL);
                g.renderOutline(left+4,row-22,CELL*11,19,ACCENT);
                g.drawCenteredString(font,"‹   "+plan+"   ›",left+4+CELL*11/2,row-16,ACCENT);
                if(mode==Mode.ASSAULT && (assaultMask&32)!=0)hint=Component.literal("Зажми ЛКМ и веди до цели · ПКМ отменяет");
                else if(mode==Mode.ASSAULT)hint=Component.literal("ЛКМ — включить · Shift — оставить одну · Авто — сброс");
                else if(my>=row-22 && my<row-3)hint=Component.literal("Левая половина — назад · правая — вперёд");
                g.drawCenteredString(font, "R " + areaRadius, x + CELL * 5 / 2, row + 6, ACCENT);
            }
        }
        g.drawCenteredString(font, hint, left + width / 2, y + CELL + 7, TEXT);
    }

    private static void drawRoutes(GuiGraphics g, Screen screen, Projection view) {
        BlockPos previous = null;
        for (int i = 0; i < route.size(); i++) {
            BlockPos point = route.get(i);
            int x = view.x(point.getX() + .5), y = view.y(point.getZ() + .5);
            if (previous != null) line(g, screen, view.x(previous.getX() + .5), view.y(previous.getZ() + .5), x, y, 0xff90bfa2);
            if (onScreen(screen, x, y)) {
                g.fill(x - 5, y - 5, x + 6, y + 6, PANEL);
                g.renderOutline(x - 5, y - 5, 11, 11, ACCENT);
                g.drawCenteredString(Minecraft.getInstance().font, Integer.toString(i + 1), x, y - 4, ACCENT);
            }
            previous = point;
        }
    }

    static void line(GuiGraphics g, Screen screen, int fromX, int fromY, int toX, int toY, int color) {
        int count = Math.min(800, Math.max(Math.abs(toX - fromX), Math.abs(toY - fromY)));
        if (count < 1) return;
        for (int i = 0; i <= count; i++) {
            int x = (int) Mth.lerp((double) i / count, fromX, toX);
            int y = (int) Mth.lerp((double) i / count, fromY, toY);
            if (onScreen(screen, x, y)) g.fill(x, y, x + 1, y + 1, color);
        }
    }

    private static void drawUnit(GuiGraphics g, Screen screen, Unit unit, int mx, int my) {
        if (!onScreen(screen, unit.x(), unit.y())) return;
        int x = unit.x(), y = unit.y();
        boolean current = unit.selected();
        g.fill(x - 9, y - 9, x + 10, y + 10, current ? 0xff294635 : 0xff152824);
        g.renderOutline(x - 9, y - 9, 19, 19, current ? ACCENT : unit.members().isEmpty() ? 0xffb59266 : 0xff689787);
        var client = Minecraft.getInstance();
        if (unit.vehicle() != null) {
            var id = BuiltInRegistries.ENTITY_TYPE.getKey(unit.vehicle().getType());
            var preview = ResourceLocation.fromNamespaceAndPath("superbwarfare",
                "textures/vehicle_icon/container/" + id.getPath() + ".png");
            if (client.getResourceManager().getResource(preview).isPresent()) {
                g.blit(preview, x - 8, y - 8, 17, 17, 0, 0, 16, 16, 16, 16);
            } else {
                MapIcons icon = switch (unit.vehicle().getVehicleType()) {
                    case AIRPLANE, AIRSHIP, DRONE -> MapIcons.PLANE;
                    case HELICOPTER -> MapIcons.HELI;
                    case TANK, APC, AA, ARTILLERY -> MapIcons.TANK;
                    default -> MapIcons.TRUCK;
                };
                icon.draw(g, x - 9, y - 9, 2, current ? ACCENT : unit.members().isEmpty() ? AMBER : TEXT);
            }
            if (unit.members().size() > 1) {
                g.drawString(client.font, Integer.toString(unit.members().size()), x + 5, y + 4, AMBER);
            }
        } else {
            var bot = unit.members().getFirst();
            if (client.getEntityRenderDispatcher().getRenderer(bot) instanceof BotRenderer renderer) {
                var texture = renderer.getTextureLocation(bot);
                g.blit(texture, x - 7, y - 7, 14, 14, 8, 8, 8, 8, 64, 64);
                g.blit(texture, x - 7, y - 7, 14, 14, 40, 8, 8, 8, 64, 64);
            }
        }
        if (!unit.members().isEmpty()) {
            var first = unit.members().getFirst();
            int color = first.getHealth() < first.getMaxHealth() * .5f ? 0xffff7766
                    : first.loadedRounds() <= 0 ? AMBER : ACCENT;
            g.fill(x - 9, y + 9, x + 10, y + 11, 0xff101c1b);
            g.fill(x - 9, y + 9, x - 9 + Math.round(19 * first.getHealth() / first.getMaxHealth()), y + 11, color);
            String icon = switch (first.role()) {
                case "commander" -> "★";
                case "medic" -> "+";
                case "engineer" -> "⚒";
                default -> "";
            };
            if (!icon.isEmpty()) g.drawString(client.font, icon, x - 12, y - 12, TEXT);
        }
        if (Math.abs(mx - x) <= 8 && Math.abs(my - y) <= 8) {
            Component label = unit.vehicle() == null ? unit.members().getFirst().getName() : unit.vehicle().getName();
            var stats = new ArrayList<Component>();
            stats.add(label);
            for (var bot : unit.members()) {
                stats.add(Component.literal(bot.unit().isEmpty() ? "" : bot.unit() + " • ")
                        .append(Component.translatable("fieldradio.soldier." + bot.role())));
                if (!bot.activity().isEmpty()) stats.add(Component.translatable("fieldradio.soldier." + bot.activity()));
                stats.add(Component.translatable("fieldradio.soldier.map_status", (int) Math.ceil(bot.getHealth()),
                        (int) bot.getMaxHealth(), Component.translatable("fieldradio.order." + bot.orderLabel())));
            }
            if (unit.vehicle() == null) {
                int ammo = unit.members().getFirst().loadedRounds();
                if (ammo >= 0) stats.add(Component.translatable("fieldradio.soldier.ammo", ammo));
            } else {
                var vehicle = unit.vehicle();
                stats.add(Component.translatable("fieldradio.soldier.vehicle_health",
                        (int) Math.ceil(vehicle.getHealth()), (int) vehicle.getMaxHealth()));
                for (var bot : unit.members()) {
                    int seat = vehicle.getSeatIndex(bot);
                    if (vehicle.hasWeapon(seat)) stats.add(Component.translatable("fieldradio.soldier.vehicle_ammo", seat + 1, vehicle.getAmmoCount(seat)));
                }
            }
            g.renderComponentTooltip(client.font, stats, mx, my);
            return;
        }
    }

    @SubscribeEvent
    static void click(ScreenEvent.MouseButtonPressed.Pre event) {
        Screen screen = event.getScreen();
        if (screen != activeMap || !isMap(screen)) return;
        int x = (int) event.getMouseX(), y = (int) event.getMouseY(), button = event.getButton();
        var view = projection(screen);
        if (view == null) return;
        if (strike != null && strike.click(screen, view, x, y, button)) {
            if (strike.closed()) strike = null;
            event.setCanceled(true);
            return;
        }
        if(button==1 && drawing){drawing=false;route.clear();event.setCanceled(true);return;}
        if (button != 0) return;
        int start = left(screen), top = toolbarY(screen);
        if (hit(x, y, start + 4, top) || !expanded && hit(x, y, start + 26, top)) {
            expanded = !expanded;
            if (!expanded) { strike = null; drag = null; chooseFormation = false; }
            event.setCanceled(true);
            return;
        }
        if (!expanded) return;
        if(!chooseFormation && mode==Mode.ASSAULT && y>=top-110 && y<top-70 && x>=start+4 && x<start+247) {
            int i=(y-top+110)/20*3+(x-start-4)/81;
            int bit=1<<i;
            assaultMask=Screen.hasShiftDown()?bit:assaultMask==bit?bit:assaultMask^bit;
            route.clear();drawing=false;event.setCanceled(true);return;
        }
        if(!chooseFormation && (mode==Mode.DEFEND || mode==Mode.ASSAULT) && y>=top-68 && y<top-49 && x>=start+4 && x<start+4+CELL*11) {
            int by=x<start+4+CELL*11/2?-1:1;
            if(mode==Mode.DEFEND)defensePlan=Math.floorMod(defensePlan+by,DEFENSE.length);
            else assaultMask=7;
            route.clear();drawing=false;event.setCanceled(true);return;
        }
        if (chooseFormation) for (Formation value : Formation.values()) {
            if (hit(x, y, formationX(screen, value), top - 46)) {
                formation = value;
                chooseFormation = false;
                event.setCanceled(true);
                return;
            }
        }
        if (!chooseFormation && y >= top - 46 && y < top - 46 + CELL && x >= start + 4
                && x < start + 4 + CELL * (mode.action != null && mode.action.area() ? TASKS.length + 5 : TASKS.length)) {
            int index = (x - start - 4) / CELL;
            if (index < TASKS.length) activate(TASKS[index]);
            else if (index <= TASKS.length + 4 && mode.action != null && mode.action.area()) {
                int step = Screen.hasControlDown() ? 128 : Screen.hasShiftDown() ? 32 : 8;
                areaRadius = Math.clamp(areaRadius + (index == TASKS.length ? -step : index == TASKS.length + 4 ? step : 0),
                        BotOrders.MIN_RADIUS, BotOrders.MAX_RADIUS);
            }
            event.setCanceled(true);
            return;
        }
        if (y >= top && y < top + CELL && x >= start + 4 + CELL && x < start + 4 + (MAIN + 2) * CELL) {
            int index = (x - start - 4) / CELL - 1;
            if (index == MAIN) chooseFormation = !chooseFormation;
            else activate(Mode.values()[index]);
            event.setCanceled(true);
            return;
        }
        if (!sameDimension(view)) return;
        if(Screen.hasControlDown() && Screen.hasShiftDown() && !selected.isEmpty()
                && (mode==Mode.MOVE || mode==Mode.PATROL)) {
            // The server knows which waypoints are still pending. Show its route report,
            // not a local draft that fills up even after a bot has moved past a waypoint.
            send(view.world(x,y), true);
            event.setCanceled(true);
            return;
        }
        if (Screen.hasControlDown()) {
            drag = new Drag(x, y, Screen.hasShiftDown());
            mode = Mode.SELECT;
            strike = null;
            event.setCanceled(true);
            return;
        }
        if (mode == Mode.SELECT) {
            var nearest = units(view).stream().filter(unit -> !unit.members().isEmpty()
                            && Math.abs(unit.x() - x) <= 11 && Math.abs(unit.y() - y) <= 11)
                    .min(Comparator.comparingDouble(unit -> Math.hypot(unit.x() - x, unit.y() - y)));
            if (nearest.isEmpty()) {
                var remote=remoteBots.entrySet().stream().filter(e -> Math.abs(view.x(e.getValue().getX())-x)<=9
                        && Math.abs(view.y(e.getValue().getZ())-y)<=9)
                        .min(Comparator.comparingDouble(e -> Math.hypot(view.x(e.getValue().getX())-x,view.y(e.getValue().getZ())-y)));
                if(remote.isEmpty())return;
                if(!Screen.hasShiftDown())selected.clear();
                if(Screen.hasShiftDown() && selected.contains(remote.get().getKey()))selected.remove(remote.get().getKey());
                else selected.add(remote.get().getKey());
                event.setCanceled(true);return;
            }
            if (!Screen.hasShiftDown()) selected.clear();
            var member = nearest.get().members().getFirst();
            if (Screen.hasAltDown() && !member.unit().isEmpty()) {
                for (var group : units(view)) for (var b : group.members())
                    if (member.sameUnit(b)) selected.add(b.getUUID());
            } else select(nearest.get(), Screen.hasShiftDown());
        } else if (mode == Mode.CREW) {
            if (selected.size() != 1) return;
            var client = Minecraft.getInstance();
            var bot = units(view).stream().flatMap(unit -> unit.members().stream())
                    .filter(member -> selected.contains(member.getUUID())).findFirst().orElse(null);
            if (bot == null) return;
            var weapon = units(view).stream().filter(unit -> unit.vehicle() != null && BotArtillery.supported(unit.vehicle())
                            && Math.abs(unit.x() - x) <= 11 && Math.abs(unit.y() - y) <= 11)
                    .min(Comparator.comparingDouble(unit -> Math.hypot(unit.x() - x, unit.y() - y)));
            if (weapon.isPresent()) {
                crewWeapon = weapon.get().vehicle();
            } else if (crewWeapon != null) {
                client.setScreen(new CrewScreen(screen, bot, crewWeapon, view.world(x, y)));
            }
        } else if (mode == Mode.STRIKE) {
            if (strike != null && strike.waiting()) return;
            PacketDistributor.sendToServer(new FieldRadio.MapRadio(view.world(x, y)));
        } else if (!selected.isEmpty()) {
            BlockPos point = view.world(x, y);
            if(mode==Mode.ASSAULT && (assaultMask&32)!=0) {
                route.clear();trace(point);drawing=true;event.setCanceled(true);return;
            }
            boolean append = mode == Mode.PATROL && Screen.hasShiftDown();
            route.clear();
            if (mode != Mode.MOVE && mode != Mode.PATROL) route.add(point);
            send(point, append);
        } else return;
        event.setCanceled(true);
    }

    @SubscribeEvent
    static void release(ScreenEvent.MouseButtonReleased.Pre event) {
        Screen screen = event.getScreen();
        if(drawing && screen==activeMap && event.getButton()==0) {
            drawing=false;event.setCanceled(true);
            var projection=projection(screen);
            if(projection!=null && sameDimension(projection) && !selected.isEmpty()) {
                var end=projection.world((int)event.getMouseX(),(int)event.getMouseY());
                trace(end);route.set(route.size()-1,end);send(end,false);
            }
            return;
        }
        if (drag == null || screen != activeMap || event.getButton() != 0) return;
        var start = drag;
        drag = null;
        var view = projection(screen);
        if (view != null && sameDimension(view)) {
            if (!start.add()) selected.clear();
            int x = (int) event.getMouseX(), y = (int) event.getMouseY();
            for (var unit : units(view)) {
                if (filter==1 && unit.vehicle()!=null || filter==2 && unit.vehicle()==null)continue;
                if (unit.x() >= Math.min(x, start.x()) - 4 && unit.x() <= Math.max(x, start.x()) + 4
                        && unit.y() >= Math.min(y, start.y()) - 4 && unit.y() <= Math.max(y, start.y()) + 4) select(unit, false);
            }
            for(var entry:remoteBots.entrySet()) {
                int px=view.x(entry.getValue().getX()),py=view.y(entry.getValue().getZ());
                boolean mounted=reports.getCompound(entry.getKey().toString()).getBoolean("mounted");
                if((filter==0 || mounted==(filter==2)) && px>=Math.min(x,start.x())-4 && px<=Math.max(x,start.x())+4
                        && py>=Math.min(y,start.y())-4 && py<=Math.max(y,start.y())+4 )selected.add(entry.getKey());
            }
        }
        event.setCanceled(true);
    }

    private static final java.util.Map<Integer,List<UUID>> groups=new java.util.HashMap<>();
    private static Object groupConnection;
    private static int filter, condition;

    @SubscribeEvent
    static void key(ScreenEvent.KeyPressed.Pre event) {
        if(activeMap==event.getScreen() && strike==null && expanded) {
            var client=Minecraft.getInstance();
            if(groupConnection!=client.getConnection()){groups.clear();filter=0;groupConnection=client.getConnection();}
            int n=event.getKeyCode()-org.lwjgl.glfw.GLFW.GLFW_KEY_0;
            if(n>=1 && n<=9 && (Screen.hasControlDown() || groups.containsKey(n))) {
                if(Screen.hasControlDown())groups.put(n,List.copyOf(selected));
                else {
                    selected.clear();
                    selected.addAll(groups.get(n));
                }
                client.player.displayClientMessage(Component.literal("Группа "+n+" · "+selected.size()),true);
                event.setCanceled(true);
                return;
            }
            if(event.getKeyCode()==org.lwjgl.glfw.GLFW.GLFW_KEY_Q && Screen.hasControlDown()) {
                condition=(condition+1)%3;
                event.setCanceled(true);
                return;
            }
            if(event.getKeyCode()==org.lwjgl.glfw.GLFW.GLFW_KEY_F && Screen.hasControlDown()) {
                filter=(filter+1)%3;
                event.setCanceled(true);
                return;
            }
        }
        if (event.getScreen() == activeMap && strike != null && event.getKeyCode() == org.lwjgl.glfw.GLFW.GLFW_KEY_ESCAPE) {
            strike = null;
            event.setCanceled(true);
        }
    }

    private static void select(Unit unit, boolean toggle) {
        if (toggle && unit.selected()) {
            unit.members().forEach(bot -> selected.remove(bot.getUUID()));
            return;
        }
        for (var bot : unit.members()) selected.add(bot.getUUID());
    }

    private static void activate(Mode value) {
        drawing=false;mode = value;
        crewWeapon = null;
        chooseFormation = false;
        route.clear();
        if (mode != Mode.STRIKE) strike = null;
        if (mode == Mode.RETURN_FIRE || mode == Mode.ENGAGE || mode == Mode.DISEMBARK || mode == Mode.PRONE || mode == Mode.STAND || mode == Mode.WEAPON_BACK || mode == Mode.WEAPON_HANDS || mode == Mode.WEAPON_AUTO) {
            var player = Minecraft.getInstance().player;
            if (player != null && !selected.isEmpty()) send(player.blockPosition(), false);
            mode = Mode.SELECT;
        }
    }

    private static void send(BlockPos point, boolean append) {
        for (var batch : BotOrders.batches(selected)) {
            sendOrder(new FieldRadio.BotOrder(mode.action.ordinal(), point, append, batch, formation.ordinal(), areaRadius));
        }
    }

    private static void sendOrder(FieldRadio.BotOrder order) {
        if(mode==Mode.DEFEND || mode==Mode.ASSAULT) {
            var path=mode==Mode.ASSAULT && (assaultMask&32)!=0 && route.size()>1?List.copyOf(route.subList(0,route.size()-1)):List.<BlockPos>of();
            PacketDistributor.sendToServer(new FieldRadio.AreaPlan(order,mode==Mode.DEFEND?defensePlan:64|assaultMask,path));
        } else if(mode.action==BotOrders.Action.MOVE && condition!=0)
            PacketDistributor.sendToServer(new FieldRadio.AreaPlan(order,condition,List.of()));
        else PacketDistributor.sendToServer(order);
    }

    private static List<Unit> units(Projection view) {
        var client = Minecraft.getInstance();
        if (client.player == null || client.level == null) return List.of();
        var player = client.player;
        var bots = com.google.common.collect.Streams.stream(client.level.entitiesForRendering()).filter(CombatBot.class::isInstance).map(CombatBot.class::cast).filter(bot -> bot.isAlive() && BotOrders.canCommand(bot, player)).toList();
        var grouped = new LinkedHashMap<net.minecraft.world.entity.Entity, List<CombatBot>>();
        for (var bot : bots) {
            var carrier = bot.getVehicle() instanceof VehicleEntity vehicle ? vehicle : bot;
            grouped.computeIfAbsent(carrier, ignored -> new ArrayList<>()).add(bot);
        }
        if (mode == Mode.BOARD || mode == Mode.CREW) {
            com.google.common.collect.Streams.stream(client.level.entitiesForRendering()).filter(VehicleEntity.class::isInstance).map(VehicleEntity.class::cast)
                    .filter(vehicle -> !vehicle.isWreck() && vehicle.getPassengers().isEmpty() && (mode == Mode.CREW ? BotArtillery.supported(vehicle) : vehicle.getMaxPassengers() > 0)).limit(96).forEach(vehicle -> grouped.putIfAbsent(vehicle, List.of()));
        }
        return grouped.entrySet().stream().map(entry -> {
            var entity = entry.getKey();
            return new Unit(entry.getValue(), entity instanceof VehicleEntity vehicle ? vehicle : null,
                    view.x(entity.getX()), view.y(entity.getZ()));
        }).toList();
    }

    static Component tr(String key, Object... args) { return Component.translatable("fieldradio.map." + key, args); }
    private static Component formationLabel(Formation f) { return tr("formation_" + f.name().toLowerCase(java.util.Locale.ROOT)); }
    private static int toolbarY(Screen screen) { return screen.height - 44; }
    private static int left(Screen screen) { return (screen.width - (expanded ? (MAIN + 2) * CELL + 12 : 77)) / 2; }
    private static int formationX(Screen screen, Formation form) { return left(screen) + 4 + (5 + form.ordinal()) * CELL; }
    private static boolean hit(int x, int y, int left, int top) { return x >= left && x < left + CELL && y >= top && y < top + CELL; }
    private static boolean onScreen(Screen screen, int x, int y) { return x >= 0 && x < screen.width && y >= 0 && y < screen.height; }
    private static boolean sameDimension(Projection view) {
        var level = Minecraft.getInstance().level;
        return level != null && level.dimension().equals(view.dimension());
    }

    static void iconButton(GuiGraphics g, int x, int y, MapIcons icon, boolean on, boolean hover) {
        g.fill(x, y, x + 20, y + 20, on ? 0xff35523a : hover ? 0xff304942 : 0xff213630);
        if (on || hover) g.renderOutline(x, y, 20, 20, on ? ACCENT : BORDER);
        icon.draw(g, x + 5, y + 5, 1, on ? ACCENT : TEXT);
    }

    record Projection(double centerX, double centerZ, double units, int width, int height, Object dimension) {
        int x(double world) { return (int) Math.round(width / 2.0 + (world - centerX) * units); }
        int y(double world) { return (int) Math.round(height / 2.0 + (world - centerZ) * units); }
        BlockPos world(int x, int y) {
            return new BlockPos(Mth.floor(centerX + (x - width / 2.0) / units), 0,
                    Mth.floor(centerZ + (y - height / 2.0) / units));
        }
    }

    private record Reader(Field cameraX, Field cameraZ, Field scale, Field dimension) {
        Reader(Class<?> type) throws ReflectiveOperationException {
            this(field(type, "cameraX"), field(type, "cameraZ"), field(type, "scale"), field(type, "mouseBlockDim"));
        }
        private static Field field(Class<?> type, String name) throws ReflectiveOperationException {
            var field = type.getDeclaredField(name);
            field.setAccessible(true);
            return field;
        }
    }

    private static Projection projection(Screen screen) {
        if (unavailable) return null;
        try {
            if (reader == null) reader = new Reader(screen.getClass());
            Object dimension = reader.dimension().get(screen);
            double units = reader.scale().getDouble(screen) / Minecraft.getInstance().getWindow().getGuiScale();
            if (dimension == null || !Double.isFinite(units) || units <= 0) return null;
            return new Projection(reader.cameraX().getDouble(screen), reader.cameraZ().getDouble(screen), units,
                    screen.width, screen.height, dimension);
        } catch (ReflectiveOperationException | RuntimeException error) {
            unavailable = true;
            com.mojang.logging.LogUtils.getLogger().warn("Field Radio could not initialize the Xaero World Map controls", error);
            return null;
        }
    }
}
