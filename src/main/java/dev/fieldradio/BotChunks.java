package dev.fieldradio;

import java.util.*;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.neoforged.neoforge.common.world.chunk.TicketController;
import net.neoforged.neoforge.event.tick.LevelTickEvent;

final class BotChunks {
    private static final UUID OWNER=UUID.nameUUIDFromBytes("fieldradio-bot-chunks".getBytes(java.nio.charset.StandardCharsets.UTF_8));
    private static final Map<ServerLevel,Set<Long>> active=new WeakHashMap<>();
    private static final Map<ServerLevel,Integer> age=new WeakHashMap<>();
    static final TicketController CONTROLLER=new TicketController(FieldRadio.id("bot_chunks"),(level,helper) -> {
        var set=helper.getEntityTickets().get(OWNER);
        active.put(level,set==null?new HashSet<>():new HashSet<>(set.ticking()));
        age.put(level,0);
    });
    static void tick(LevelTickEvent.Post event) {
        if(!(event.getLevel() instanceof ServerLevel level))return;
        int ticks=age.merge(level,1,Integer::sum);
        if(ticks%20!=0)return;
        Set<Long> wanted=new HashSet<>();
        if(ticks%40==0)for(var player:level.players()) {
            var data=new net.minecraft.nbt.CompoundTag();
            for(var entity:level.getAllEntities())if(entity instanceof CombatBot bot && bot.isAlive() && BotOrders.canCommand(bot,player))
            {
                var info=new net.minecraft.nbt.CompoundTag();
                info.putLong("pos",bot.blockPosition().asLong());
                info.putLongArray("path",bot.orders().remaining());
                info.putBoolean("mounted",bot.isPassenger());
                info.putString("state",bot.unit()+" "+bot.service.rank()+" \u00b7 "+bot.orders().route()+" \u00b7 HP "+(int)bot.getHealth()
                        +" \u00b7 "+bot.loadedRounds()+(bot.service.down>0?" \u00b7 SOS":""));
                data.put(bot.getUUID().toString(),info);
            }
            net.neoforged.neoforge.network.PacketDistributor.sendToPlayer(player,new FieldRadio.RemoteBots(data));
        }
        if(RadioConfig.BOT_CHUNKS.get())for(var entity:level.getAllEntities()) {
            if (!(entity instanceof CombatBot bot) || !bot.isAlive() || WorldPatrols.isPatrol(bot)) continue;
            var center=bot.chunkPosition();
            int radius=RadioConfig.BOT_CHUNK_RADIUS.get();
            for(int x=-radius;x<=radius;x++)for(int z=-radius;z<=radius;z++)
                wanted.add(ChunkPos.asLong(center.x+x,center.z+z));
        }
        var previous=active.computeIfAbsent(level,l -> new HashSet<>());
        for(long key:wanted)if(!previous.contains(key)) {
            var pos=new ChunkPos(key);
            CONTROLLER.forceChunk(level,OWNER,pos.x,pos.z,true,true);
            previous.add(key);
        }
        if(ticks<100)return;
        for(var iterator=previous.iterator();iterator.hasNext();) {
            long key=iterator.next();
            if(wanted.contains(key))continue;
            var pos=new ChunkPos(key);
            CONTROLLER.forceChunk(level,OWNER,pos.x,pos.z,false,true);
            iterator.remove();
        }
    }
}
