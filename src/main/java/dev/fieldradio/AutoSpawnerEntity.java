package dev.fieldradio;

import java.util.ArrayList;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;

final class AutoSpawnerEntity extends BlockEntity {
    String team = "", gun = "superbwarfare:m_4", skin = "";
    int training = 3, amount = 1, interval = 20, limit = 10;
    boolean enabled;
    private long next;
    private final ArrayList<UUID> soldiers = new ArrayList<>();
    private UUID owner;

    AutoSpawnerEntity(BlockPos pos, BlockState state) { super(FieldRadio.SPAWNER_ENTITY.get(),pos,state); }

    CompoundTag settings() {
        var tag = new CompoundTag();
        tag.putString("team",team); tag.putString("gun",gun); tag.putString("skin",skin);
        tag.putInt("training",training); tag.putInt("amount",amount); tag.putInt("interval",interval);
        tag.putInt("limit",limit); tag.putBoolean("enabled",enabled);
        tag.putInt("alive", soldiers.size());
        return tag;
    }

    boolean configure(CompoundTag tag, UUID player) {
        if (!(level instanceof ServerLevel server)) return false;
        String t = tag.getString("team"), g = tag.getString("gun"), s = tag.getString("skin");
        var id = net.minecraft.resources.ResourceLocation.tryParse(g);
        if (t.length()>64 || s.length()>16 || !s.isEmpty() && !s.matches("[A-Za-z0-9_]{1,16}")
                || id == null || server.getScoreboard().getPlayerTeam(t) == null || BotCommands.gun(server,id).isEmpty()) return false;
        team=t; gun=g; skin=s;
        training=Math.clamp(tag.getInt("training"),1,5);
        amount=Math.clamp(tag.getInt("amount"),1,100);
        interval=Math.clamp(tag.getInt("interval"),1,86400);
        limit=Math.clamp(tag.getInt("limit"),1,10000);
        enabled=tag.getBoolean("enabled"); owner=player;
        next=server.getGameTime()+20L*interval;
        setChanged(); return true;
    }

    void prune(ServerLevel server) {
        var deaths = SpawnerDeaths.of(server.getServer());
        if (soldiers.removeIf(id -> {
            var entity = server.getServer().getAllLevels().iterator().hasNext() ? findSoldier(server, id) : null;
            return deaths.take(id) || entity != null && !entity.isAlive();
        })) setChanged();
    }

    private static net.minecraft.world.entity.Entity findSoldier(ServerLevel origin, UUID id) {
        var direct = origin.getEntity(id);
        if (direct != null) return direct;
        for (var level : origin.getServer().getAllLevels()) {
            if (level == origin) continue;
            var found = level.getEntity(id);
            if (found != null) return found;
        }
        return null;
    }

    void releaseDeaths(ServerLevel server) {
        var deaths = SpawnerDeaths.of(server.getServer());
        for (var id : soldiers) deaths.take(id);
    }

    void tick() {
        if (!(level instanceof ServerLevel server)) return;
        if (server.getGameTime() % 20 == 0) prune(server);
        if (!enabled || server.getGameTime()<next) return;
        next=server.getGameTime()+20L*interval;
        // Unloaded soldiers still occupy a slot. Their death is recorded separately.
        prune(server);
        var assigned=server.getScoreboard().getPlayerTeam(team);
        var weaponId=net.minecraft.resources.ResourceLocation.tryParse(gun);
        if (assigned == null || weaponId == null) { setChanged(); return; }
        int count=Math.min(amount,limit-soldiers.size());
        for(int i=0;i<count;i++) {
            boolean placed=false;
            for(int attempt=0;attempt<24;attempt++) {
                int dx=server.random.nextInt(9)-4, dz=server.random.nextInt(9)-4;
                var at=worldPosition.offset(dx,0,dz);
                if (!server.hasChunkAt(at)) continue;
                for(int dy : new int[]{1,0,-1,2}) {
                    var p=at.offset(0,dy,0);
                    if(!server.getWorldBorder().isWithinBounds(p) || !server.getBlockState(p.below()).isSolidRender(server,p.below())
                            || !server.getFluidState(p).isEmpty()) continue;
                    var bot=FieldRadio.BOT.get().create(server);
                    if(bot==null) continue;
                    bot.moveTo(p.getX()+.5,p.getY(),p.getZ()+.5,server.random.nextFloat()*360,0);
                    if(!server.noCollision(bot)) continue;
                    var weapon=BotCommands.gun(server,weaponId);
                    if(weapon.isEmpty()) continue;
                    bot.equip(weapon); bot.setTraining(training);
                    bot.setCommander(owner);
                    if(!skin.isEmpty()) bot.setSkinName(skin);
                    bot.getPersistentData().putBoolean("fieldradio_auto_spawn",true);
                    if(server.addFreshEntity(bot)) { bot.assign(assigned); soldiers.add(bot.getUUID()); placed=true; break; }
                }
                if(placed) break;
            }
            if(!placed) break;
        }
        setChanged();
    }

    @Override protected void saveAdditional(CompoundTag tag, HolderLookup.Provider lookup) {
        super.saveAdditional(tag,lookup); tag.merge(settings());
        tag.putLong("next",next);
        if(owner!=null) tag.putUUID("owner",owner);
        var list=new net.minecraft.nbt.ListTag();
        for(var id:soldiers) list.add(net.minecraft.nbt.NbtUtils.createUUID(id));
        tag.put("soldiers",list);
    }
    @Override protected void loadAdditional(CompoundTag tag, HolderLookup.Provider lookup) {
        super.loadAdditional(tag,lookup);
        team=tag.getString("team"); gun=tag.getString("gun"); skin=tag.getString("skin");
        training=Math.clamp(tag.getInt("training"),1,5); amount=Math.clamp(tag.getInt("amount"),1,100);
        interval=Math.clamp(tag.getInt("interval"),1,86400); limit=Math.clamp(tag.getInt("limit"),1,10000);
        enabled=tag.getBoolean("enabled"); next=tag.getLong("next");
        owner=tag.hasUUID("owner")?tag.getUUID("owner"):null;
        soldiers.clear();
        for(var id:tag.getList("soldiers",net.minecraft.nbt.Tag.TAG_INT_ARRAY)) soldiers.add(net.minecraft.nbt.NbtUtils.loadUUID(id));
    }
}
