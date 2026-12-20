package dev.fieldradio;

import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

/** Shared, budgeted terrain survey. No block or entity is changed during reconnaissance. */
final class DefenseSurvey {
    record Site(BlockPos feet, Direction facing, BlockPos window, boolean indoor, int elevation) {}
    private record Cell(int x,int y,int z) {}
    private static final Map<Level,Map<Cell,DefenseSurvey>> surveys=new WeakHashMap<>();
    private static final int RADIUS=48, WIDTH=RADIUS*2+1;
    final List<Site> sites=new ArrayList<>();
    private final BlockPos center;
    private final long created;
    private final int ground;
    private final Set<Long> covered=new HashSet<>();
    private final Map<Long,Long> buildings=new HashMap<>();
    private static long key(int x,int z) { return net.minecraft.world.level.ChunkPos.asLong(x,z); }
    Long building(BlockPos p) { return buildings.get(key(p.getX(),p.getZ())); }
    private void groupBuildings() {
        var queue=new ArrayDeque<Long>();
        for(long cell:covered) {
            if(buildings.containsKey(cell))continue;
            buildings.put(cell,cell);queue.add(cell);
            while(!queue.isEmpty()) {
                long next=queue.removeFirst();
                int x=(int)next,z=(int)(next>>32);
                for(var d:Direction.Plane.HORIZONTAL) {
                    long adj=key(x+d.getStepX(),z+d.getStepZ());
                    if(covered.contains(adj) && buildings.putIfAbsent(adj,cell)==null)queue.addLast(adj);
                }
            }
        }
        covered.clear();
    }
    private int column;
    private long advancedAt=Long.MIN_VALUE;
    private DefenseSurvey(BlockPos center,long time,int ground) { this.center=center;created=time;this.ground=ground; }
    static DefenseSurvey nearby(CombatBot bot) {
        var level=bot.level();
        var key=new Cell(Math.floorDiv(bot.getBlockX(),32),Math.floorDiv(bot.getBlockY(),8),Math.floorDiv(bot.getBlockZ(),32));
        var cache=surveys.computeIfAbsent(level,l -> new HashMap<>());
        cache.values().removeIf(s -> level.getGameTime()-s.created>240);
        return cache.computeIfAbsent(key,k -> new DefenseSurvey(new BlockPos(k.x*32+16,k.y*8,k.z*32+16),level.getGameTime(),bot.getBlockY()));
    }
    static void invalidate(Level level) { surveys.remove(level); }
    boolean complete() { return column>=WIDTH*WIDTH; }
    void advance(Level level) {
        long now=level.getGameTime();
        if(complete() || advancedAt==now)return;
        advancedAt=now;
        for(int budget=0;budget<128 && !complete();budget++,column++) {
            int x=center.getX()+column%WIDTH-RADIUS,z=center.getZ()+column/WIDTH-RADIUS;
            var base=new BlockPos(x,center.getY(),z);
            if(!level.hasChunkAt(base) || !level.getWorldBorder().isWithinBounds(base))continue;
            for(int y=Math.max(level.getMinBuildHeight()+1,center.getY()-8);y<=Math.min(level.getMaxBuildHeight()-3,center.getY()+32);y++) {
                var feet=new BlockPos(x,y,z);
                if(!standable(level,feet))continue;
                boolean indoor=roof(level,feet);
                if(indoor)covered.add(key(x,z));
                Direction windowFacing=null;BlockPos glass=null;
                if(indoor)for(var d:Direction.Plane.HORIZONTAL) {
                    var at=feet.above().relative(d);
                    if(!level.hasChunkAt(at) || !level.hasChunkAt(feet.relative(d,3)))continue;
                    boolean glazed=BattleEngineering.window(level.getBlockState(at));
                    var sill=feet.relative(d);
                    boolean opening=level.getBlockState(sill).isSolidRender(level,sill)
                            && level.getBlockState(at).getCollisionShape(level,at).isEmpty() && clearSector(level,feet,d);
                    if((glazed || opening) && !roof(level,feet.relative(d,3))) {
                        windowFacing=d;glass=glazed?at:null;break;
                    }
                }
                if(windowFacing!=null) {
                    sites.add(new Site(feet,windowFacing,glass,true,y-ground));
                    continue;
                }
                if(indoor)continue; // Closed rooms are not firing positions.
                Direction cover=null;
                for(var d:Direction.Plane.HORIZONTAL) {
                    var wall=feet.relative(d);
                    if(!level.hasChunkAt(wall))continue;
                    if(level.getBlockState(wall).isSolidRender(level,wall)
                            && level.getBlockState(wall.above()).getCollisionShape(level,wall.above()).isEmpty()
                            && clearSector(level,feet,d)) {cover=d;break;}
                }
                // Existing outdoor cover or a raised, exposed building edge; never a bare road.
                boolean elevated=y>=ground+4 && !naturalFloor(level,feet);
                if(cover!=null || elevated || x%5==0 && z%5==0 && level.getBlockState(feet.below()).is(Blocks.GRASS_BLOCK)) {
                    var facing=cover==null?Direction.NORTH:cover;
                    if(clearSector(level,feet,facing))sites.add(new Site(feet,facing,null,false,y-ground));
                }
            }
        }
        if(complete())groupBuildings();
    }
    static boolean standable(Level level,BlockPos p) {
        var below=p.below();
        return level.hasChunkAt(p) && level.getFluidState(p).isEmpty()
                && !level.getBlockState(below).is(BlockTags.LEAVES) && !level.getBlockState(below).is(BlockTags.LOGS)
                && level.getBlockState(below).isSolidRender(level,below)
                && level.getBlockState(p).getCollisionShape(level,p).isEmpty()
                && level.getBlockState(p.above()).getCollisionShape(level,p.above()).isEmpty();
    }
    static boolean roof(Level level,BlockPos p) {
        if(!level.hasChunkAt(p))return false;
        for(int y=2;y<=18;y++) {
            var at=p.above(y);var state=level.getBlockState(at);
            if(state.isSolidRender(level,at) && !state.is(BlockTags.LEAVES) && !state.is(BlockTags.LOGS))return true;
        }
        return false;
    }
    static boolean naturalFloor(Level level,BlockPos p) {
        var state=level.getBlockState(p.below());
        return state.is(BlockTags.DIRT) || state.is(BlockTags.SAND) || state.is(Blocks.STONE);
    }
    private static boolean clearSector(Level level,BlockPos p,Direction d) {
        if(!level.hasChunkAt(p.relative(d,10)))return false;
        var start=Vec3.atBottomCenterOf(p).add(0,1.55,0);
        var end=start.add(d.getStepX()*10,0,d.getStepZ()*10);
        return level.clip(new ClipContext(start,end,ClipContext.Block.COLLIDER,ClipContext.Fluid.NONE,net.minecraft.world.phys.shapes.CollisionContext.empty())).getType()==HitResult.Type.MISS;
    }
}
