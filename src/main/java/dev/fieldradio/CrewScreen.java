package dev.fieldradio;

import com.atsuishio.superbwarfare.entity.vehicle.MortarEntity;
import com.atsuishio.superbwarfare.entity.vehicle.base.VehicleEntity;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.CycleButton;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.neoforge.network.PacketDistributor;

import java.util.List;
import java.util.stream.IntStream;

final class CrewScreen extends Screen {
    private final Screen map;
    private final int bot, weapon;
    private final BlockPos target;
    private final List<ResourceLocation> ammunition;
    private final Component weaponName;
    private CycleButton<ResourceLocation> ammo;
    private CycleButton<Integer> radius, rounds;

    CrewScreen(Screen map, CombatBot bot, VehicleEntity weapon, BlockPos target) {
        super(XaeroOrders.tr("crew"));
        this.map = map;
        this.bot = bot.getId();
        this.weapon = weapon.getId();
        this.target = target;
        weaponName = weapon.getName();
        var ids = weapon instanceof MortarEntity ? List.of("mortar_shell", "mortar_shell_smoke", "mortar_shell_wp")
                : List.of("medium_rocket_he", "medium_rocket_ap", "medium_rocket_cm");
        ammunition = ids.stream().map(id -> ResourceLocation.fromNamespaceAndPath("superbwarfare", id)).toList();
    }

    @Override protected void init() {
        int x = width / 2 - 115, y = height / 2 - 32;
        ammo = addRenderableWidget(CycleButton.<ResourceLocation>builder(id ->
                new net.minecraft.world.item.ItemStack(BuiltInRegistries.ITEM.get(id)).getHoverName())
                .withValues(ammunition).displayOnlyValue().create(x, y, 230, 20, XaeroOrders.tr("crew_ammo")));
        radius = addRenderableWidget(CycleButton.<Integer>builder(value -> Component.literal(value.toString()))
                .withValues(IntStream.rangeClosed(0, 32).boxed().toList()).withInitialValue(4)
                .create(x, y + 24, 113, 20, XaeroOrders.tr("crew_radius")));
        rounds = addRenderableWidget(CycleButton.<Integer>builder(value -> Component.literal(value.toString()))
                .withValues(IntStream.rangeClosed(1, 12).boxed().toList())
                .create(x + 117, y + 24, 113, 20, XaeroOrders.tr("crew_rounds")));
        addRenderableWidget(Button.builder(XaeroOrders.tr("crew_fire"), button -> send(rounds.getValue()))
                .bounds(x, y + 53, 74, 20).build());
        addRenderableWidget(Button.builder(XaeroOrders.tr("crew_stop"), button -> send(0))
                .bounds(x + 78, y + 53, 74, 20).build());
        addRenderableWidget(Button.builder(Component.translatable("gui.back"), button -> onClose())
                .bounds(x + 156, y + 53, 74, 20).build());
    }

    private void send(int count) {
        PacketDistributor.sendToServer(new FieldRadio.CrewOrder(bot, weapon, target, ammo.getValue(), radius.getValue(), count));
        onClose();
    }

    @Override public void render(GuiGraphics graphics, int mouseX, int mouseY, float delta) {
        int x = width / 2 - 123, y = height / 2 - 69;
        graphics.fill(0, 0, width, height, 0xc0101717);
        graphics.fill(x, y, x + 246, y + 119, 0xff142421);
        graphics.renderOutline(x, y, 246, 119, 0xff435e56);
        super.render(graphics, mouseX, mouseY, delta);
        graphics.drawCenteredString(font, weaponName, width / 2, y + 9, 0xffe6f4ee);
        graphics.drawCenteredString(font, "X " + target.getX() + "   Z " + target.getZ(), width / 2, y + 22, 0xffb7e5a1);
    }

    @Override public void onClose() { minecraft.setScreen(map); }
    @Override public boolean isPauseScreen() { return false; }
}
