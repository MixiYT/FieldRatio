package dev.fieldradio;

import java.util.HashSet;
import java.util.UUID;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.level.saveddata.SavedData;

final class SpawnerDeaths extends SavedData {
    static final Factory<SpawnerDeaths> FACTORY=new Factory<>(SpawnerDeaths::new,SpawnerDeaths::load,null);
    private final HashSet<UUID> dead=new HashSet<>();
    static SpawnerDeaths load(CompoundTag tag, HolderLookup.Provider lookup) {
        var data=new SpawnerDeaths();
        for(var id:tag.getList("dead",net.minecraft.nbt.Tag.TAG_INT_ARRAY)) data.dead.add(net.minecraft.nbt.NbtUtils.loadUUID(id));
        return data;
    }
    static SpawnerDeaths of(net.minecraft.server.MinecraftServer server) {
        return server.overworld().getDataStorage().computeIfAbsent(FACTORY, "fieldradio_spawner_deaths");
    }
    void add(UUID id) { dead.add(id); setDirty(); }
    boolean take(UUID id) { boolean result=dead.remove(id); if(result)setDirty(); return result; }
    @Override public CompoundTag save(CompoundTag tag,HolderLookup.Provider lookup) {
        var list=new net.minecraft.nbt.ListTag();
        for(var id:dead)list.add(net.minecraft.nbt.NbtUtils.createUUID(id));
        tag.put("dead",list); return tag;
    }
}
