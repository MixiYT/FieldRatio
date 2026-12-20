package dev.fieldradio;

import net.minecraft.client.Minecraft;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.InputEvent;
import net.neoforged.neoforge.network.PacketDistributor;

@EventBusSubscriber(modid = FieldRadio.ID, value = Dist.CLIENT)
final class PostInput {
    private static int sentTick = Integer.MIN_VALUE;
    private static void send() {
        var client = Minecraft.getInstance();
        if (!active() || client.screen != null || client.player.tickCount == sentTick) return;
        sentTick = client.player.tickCount;
        PacketDistributor.sendToServer(new FieldRadio.PostFire());
    }

    @SubscribeEvent(priority = net.neoforged.bus.api.EventPriority.HIGHEST)
    static void mouse(InputEvent.MouseButton.Pre event) {
        var client = Minecraft.getInstance();
        if (active() && client.screen == null && event.getAction() == org.lwjgl.glfw.GLFW.GLFW_PRESS
                && client.options.keyAttack.matchesMouse(event.getButton())) send();
    }
    private static boolean active() {
        var player = Minecraft.getInstance().player;
        return player != null && player.getVehicle() instanceof PostEntity;
    }

    @SubscribeEvent static void click(InputEvent.InteractionKeyMappingTriggered event) {
        if (active() && event.isAttack()) {
            send();
            event.setSwingHand(false);
            event.setCanceled(true);
        }
    }

    @SubscribeEvent static void tick(ClientTickEvent.Post event) {
        var client = Minecraft.getInstance();
        if (!active()) { sentTick = Integer.MIN_VALUE; return; }
        boolean held = client.options.keyAttack.isDown() || client.isWindowActive()
                && client.options.keyAttack.matchesMouse(0)
                && org.lwjgl.glfw.GLFW.glfwGetMouseButton(client.getWindow().getWindow(), 0) == org.lwjgl.glfw.GLFW.GLFW_PRESS;
        if (held && (sentTick == Integer.MIN_VALUE || client.player.tickCount - sentTick >= 2)) send();
    }
}
