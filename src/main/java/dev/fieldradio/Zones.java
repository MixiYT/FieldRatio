package dev.fieldradio;

import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.saveddata.SavedData;

final class Zones extends SavedData {
    private static final Factory<Zones> FACTORY = new Factory<>(Zones::new, Zones::load, null);
    private boolean enabled;
    private int intensity = 1;

    static Zones of(ServerLevel level) {
        return level.getServer().overworld().getDataStorage().computeIfAbsent(FACTORY, FieldRadio.ID + "_zones");
    }

    boolean enabled() { return enabled; }
    int intensity() { return intensity; }
    void setEnabled(boolean enabled) { this.enabled = enabled; setDirty(); }
    void setIntensity(int intensity) { this.intensity = intensity; setDirty(); }

    static Zones load(CompoundTag root, HolderLookup.Provider registries) {
        var settings = new Zones();
        if (root.contains("enabled")) {
            settings.enabled = root.getBoolean("enabled");
            settings.intensity = Math.clamp(root.getInt("intensity"), 1, 10);
        } else {
            for (Tag tag : root.getList("zones", Tag.TAG_COMPOUND)) {
                CompoundTag zone = (CompoundTag) tag;
                if (zone.getBoolean("enabled")) {
                    settings.enabled = true;
                    settings.intensity = Math.clamp(Math.max(settings.intensity, zone.getInt("intensity")), 1, 10);
                }
            }
        }
        return settings;
    }

    @Override public CompoundTag save(CompoundTag root, HolderLookup.Provider registries) {
        root.putBoolean("enabled", enabled);
        root.putInt("intensity", intensity);
        return root;
    }
}
