package dev.fieldradio;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Inventory;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RegisterMenuScreensEvent;

@EventBusSubscriber(modid = FieldRadio.ID, value = Dist.CLIENT, bus = EventBusSubscriber.Bus.MOD)
final class BotScreen extends AbstractContainerScreen<BotMenu> {
    private static final int PANEL = 0xff172726, BORDER = 0xff435e56, TEXT = 0xffe6f4ee, GREEN = 0xffb7e5a1;
    private static final String[] GEAR = {"weapon", "head", "chest", "legs", "feet"};
    private final Button[] orders = new Button[3];
    private Button feed, stance;
    private net.minecraft.client.gui.components.EditBox unit;
    private int role;

    BotScreen(BotMenu menu, Inventory inventory, Component title) {
        super(menu, inventory, title);
        imageHeight = 227;
        imageWidth = 268;
        titleLabelY = 8;
        inventoryLabelY = 133;
    }

    @SubscribeEvent
    static void register(RegisterMenuScreensEvent event) {
        event.register(FieldRadio.BOT_MENU.get(), BotScreen::new);
    }

    @Override protected void init() {
        super.init();
        orders[0] = button("group", 8, 70, 51, 0);
        orders[1] = button("follow", 62, 70, 52, 1);
        orders[2] = button("stay", 117, 70, 51, 2);
        feed = button("feed", 93, 91, 75, 3);
        stance = button("prone", 8, 111, 160, BotMenu.PRONE);
        feed.setTooltip(Tooltip.create(tr("feed_hint")));
        if (menu.bot() != null) {
            role = Math.max(0, BotTeam.ROLES.indexOf(menu.bot().role()));
            unit = addRenderableWidget(new net.minecraft.client.gui.components.EditBox(font,
                    leftPos + 181, topPos + 160, 79, 16, tr("unit")));
            unit.setMaxLength(16);
            unit.setFilter(s -> s.matches("[\\p{L}\\p{N} _-]{0,16}"));
            unit.setValue(menu.bot().unit());
            addRenderableWidget(Button.builder(tr(BotTeam.ROLES.get(role)), button -> {
                role = (role + 1) % BotTeam.ROLES.size();
                button.setMessage(tr(BotTeam.ROLES.get(role)));
            }).bounds(leftPos + 180, topPos + 180, 81, 18).build());
            addRenderableWidget(Button.builder(tr("save"), button -> {
                net.neoforged.neoforge.network.PacketDistributor.sendToServer(
                        new FieldRadio.Profile(menu.containerId, BotTeam.ROLES.get(role), unit.getValue()));
                unit.setFocused(false);
            }).bounds(leftPos + 180, topPos + 201, 81, 18).build());
        }
    }

    @Override public boolean keyPressed(int key, int scan, int mods) {
        if (unit != null && unit.isFocused() && key != 256) {
            unit.keyPressed(key, scan, mods);
            return true;
        }
        return super.keyPressed(key, scan, mods);
    }

    private Button button(String key, int x, int y, int width, int command) {
        return addRenderableWidget(Button.builder(tr(key), button -> {
            if (minecraft.gameMode != null) minecraft.gameMode.handleInventoryButtonClick(menu.containerId, command);
        }).bounds(leftPos + x, topPos + y, width, 18).build());
    }

    @Override public void render(GuiGraphics graphics, int mouseX, int mouseY, float delta) {
        for (int i = 0; i < orders.length; i++) orders[i].active = menu.order() != i;
        stance.setMessage(tr(menu.prone() ? "stand" : "prone"));
        feed.active = menu.health() < menu.maxHealth();
        super.render(graphics, mouseX, mouseY, delta);
        renderTooltip(graphics, mouseX, mouseY);
        if (hoveredSlot != null && hoveredSlot.index < GEAR.length && !hoveredSlot.hasItem()) {
            graphics.renderTooltip(font, tr(GEAR[hoveredSlot.index]), mouseX, mouseY);
        }
    }

    @Override protected void renderBg(GuiGraphics graphics, float delta, int mouseX, int mouseY) {
        graphics.fill(leftPos, topPos, leftPos + imageWidth, topPos + imageHeight, PANEL);
        graphics.renderOutline(leftPos, topPos, imageWidth, imageHeight, BORDER);
        graphics.fill(leftPos + 173, topPos + 8, leftPos + 174, topPos + 219, BORDER);
        graphics.fill(leftPos + 8, topPos + 22, leftPos + 168, topPos + 27, 0xff283a35);
        int healthWidth = menu.maxHealth() == 0 ? 0 : 160 * menu.health() / menu.maxHealth();
        graphics.fill(leftPos + 8, topPos + 22, leftPos + 8 + healthWidth, topPos + 27, GREEN);
        for (var slot : menu.slots) {
            graphics.fill(leftPos + slot.x - 1, topPos + slot.y - 1, leftPos + slot.x + 17, topPos + slot.y + 17, 0xff0f1b18);
            graphics.renderOutline(leftPos + slot.x - 1, topPos + slot.y - 1, 18, 18, BORDER);
        }
    }

    @Override protected void renderLabels(GuiGraphics graphics, int mouseX, int mouseY) {
        graphics.drawString(font, font.plainSubstrByWidth(title.getString(), 160), titleLabelX, titleLabelY, TEXT, false);
        graphics.drawString(font, tr("pack"), 180, 22, GREEN, false);
        graphics.drawString(font, tr("unit"), 180, 149, GREEN, false);
        graphics.drawString(font, tr("gear"), 8, 33, TEXT, false);
        graphics.drawString(font, tr("health", (menu.health() + 9) / 10, (menu.maxHealth() + 9) / 10), 8, 96, GREEN, false);
        graphics.drawString(font, playerInventoryTitle, inventoryLabelX, inventoryLabelY, TEXT, false);
    }

    private static Component tr(String key, Object... args) {
        return Component.translatable("fieldradio.soldier." + key, args);
    }
}
