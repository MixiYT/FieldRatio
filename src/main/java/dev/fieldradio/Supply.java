package dev.fieldradio;

import net.minecraft.world.Container;
import net.minecraft.world.item.Item;

final class Supply {
    static int count(Container inventory, Item item) {
        int total = 0;
        for (int i = 0; i < inventory.getContainerSize(); i++) {
            var stack = inventory.getItem(i);
            if (stack.is(item)) total += stack.getCount();
        }
        return total;
    }

    static boolean consume(Container inventory, Item item, int cost) {
        if (count(inventory, item) < cost) return false;
        for (int i = 0; i < inventory.getContainerSize() && cost > 0; i++) {
            var stack = inventory.getItem(i);
            if (stack.is(item)) {
                int used = Math.min(cost, stack.getCount());
                inventory.removeItem(i, used);
                cost -= used;
            }
        }
        inventory.setChanged();
        return true;
    }

    private Supply() {}
}
