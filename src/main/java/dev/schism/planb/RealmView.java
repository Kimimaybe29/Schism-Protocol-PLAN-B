package dev.schism.planb;

import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.ItemStack;

/** Neutral snapshot decoded on the render side; no classloader-owned type crosses. */
record RealmView(String name, int entity, float health, int food, int slot, ItemStack[] items) {
    static RealmView parse(String payload) {
        if (payload.isEmpty()) return null;
        String[] parts = payload.split(";", -1);
        if (parts.length != 41) throw new IllegalStateException("bad view message");
        ItemStack[] items = new ItemStack[36];
        for (int i = 0; i < items.length; ++i) {
            var field = parts[i + 5];
            if (field.isEmpty()) items[i] = ItemStack.EMPTY;
            else {
                var at = field.indexOf(',');
                var item = BuiltInRegistries.ITEM.getValue(Identifier.parse(field.substring(0, at)));
                items[i] = new ItemStack(item, Integer.parseInt(field.substring(at + 1)));
            }
        }
        return new RealmView(parts[0], Integer.parseInt(parts[1]), Float.parseFloat(parts[2]),
                Integer.parseInt(parts[3]), Integer.parseInt(parts[4]), items);
    }
}
