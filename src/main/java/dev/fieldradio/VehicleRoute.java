package dev.fieldradio;

import java.util.*;
import com.atsuishio.superbwarfare.entity.vehicle.base.VehicleEntity;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;

final class VehicleRoute {
    private record Node(BlockPos pos,double cost,double score,Node previous) {}
    static List<Vec3> find(VehicleEntity vehicle,Vec3 goal) {
        Vec3 destination = goal;
        double initialDistance = goal.subtract(vehicle.position()).horizontalDistance();
        goal = localGoal(vehicle, goal);
        var start=BlockPos.containing(vehicle.position());
        var queue=new PriorityQueue<Node>(Comparator.comparingDouble(Node::score));
        var best=new HashMap<BlockPos,Double>();
        var first=new Node(start,0,heuristic(start,goal),null);
        queue.add(first); best.put(start,0.0);
        Node closest=first;
        Node roadExit = null;
        double roadScore = Double.MAX_VALUE;
        for(int visited=0;!queue.isEmpty() && visited<768;visited++) {
            var node=queue.poll();
            if(node.cost>best.getOrDefault(node.pos,Double.MAX_VALUE))continue;
            if(heuristic(node.pos,goal)<heuristic(closest.pos,goal))closest=node;
            // A distant order may be diagonally across a city. Follow a useful road
            // beyond the local search window instead of aiming through the block.
            if (initialDistance > 48 && node.cost >= 18 && node.cost < 58) {
                double advance = initialDistance - heuristic(node.pos, destination);
                double score = node.cost - 2.8 * advance;
                if (advance >= 15 && score < roadScore && surfaceCost(vehicle, Vec3.atBottomCenterOf(node.pos)) == 1) {
                    roadExit = node;
                    roadScore = score;
                }
            }
            if(heuristic(node.pos,goal)<1.5) {closest=node;break;}
            for(int dx=-1;dx<=1;dx++)for(int dz=-1;dz<=1;dz++) {
                if(dx==0 && dz==0)continue;
                // All terrain weights are at least one. Still check the exact surface height
                // before discarding an edge so separate road levels remain reachable.
                double distance = Math.hypot(dx * 2, dz * 2);
                double yaw=Math.toDegrees(Math.atan2(-dx,dz));
                Vec3 from=Vec3.atBottomCenterOf(node.pos);
                var end=BotDrive.surface(vehicle,from.add(dx*2,0,dz*2),yaw);
                if(end==null)continue;
                var p=BlockPos.containing(end);
                if(p.distSqr(start)>48*48 || node.cost + distance >= best.getOrDefault(p,Double.MAX_VALUE))continue;
                double cost=node.cost+distance*surfaceCost(vehicle,end)+Math.abs(end.y-from.y)*2;
                if(vehicle.getFirstPassenger() instanceof CombatBot driver)cost+=driver.service.penalty(p,vehicle.level().getGameTime());
                if(node.previous!=null && (node.pos.getX()-node.previous.pos.getX()!=dx*2
                        || node.pos.getZ()-node.previous.pos.getZ()!=dz*2))cost+=.65;
                if(cost>=best.getOrDefault(p,Double.MAX_VALUE))continue;
                if (!BotDrive.corridor(vehicle,from,yaw,distance)) continue;
                best.put(p,cost);
                queue.add(new Node(p,cost,cost+heuristic(p,goal),node));
            }
        }
        if (roadExit != null && surfaceCost(vehicle, Vec3.atBottomCenterOf(closest.pos)) > 1
                && roadScore < closest.cost - 2.8 * (initialDistance - heuristic(closest.pos, destination)) + 24) {
            closest = roadExit;
        }
        var result=new ArrayList<Vec3>();
        if(closest==first)return result;
        for(var node=closest;node.previous!=null;node=node.previous)result.add(Vec3.atBottomCenterOf(node.pos));
        Collections.reverse(result);return result;
    }
    static double surfaceCost(VehicleEntity vehicle,Vec3 point) {
        var floor=BlockPos.containing(point.add(0,-.05,0));
        var state=vehicle.level().getBlockState(floor);
        if(state.isAir()) state=vehicle.level().getBlockState(floor.below());
        var name=net.minecraft.core.registries.BuiltInRegistries.BLOCK.getKey(state.getBlock()).getPath();
        if(name.equals("gravel") || name.equals("dirt_path") || name.equals("coarse_dirt")
                || name.endsWith("concrete") || name.endsWith("concrete_powder")
                || name.contains("asphalt") || name.contains("tarmac") || name.equals("stone") || name.equals("cobblestone")
                || name.equals("stone_bricks") || name.equals("smooth_stone"))return 1;
        return name.equals("dirt")?1.25:1.9;
    }
    private static Vec3 localGoal(VehicleEntity vehicle, Vec3 goal) {
        Vec3 delta = goal.subtract(vehicle.position()).multiply(1,0,1);
        if (delta.length() <= 40) return goal;
        Vec3 projected = vehicle.position().add(delta.normalize().scale(38));
        Vec3 best = projected;
        double score = Double.MAX_VALUE;
        for (int x=-10;x<=10;x+=2) for(int z=-10;z<=10;z+=2) {
            Vec3 sample = projected.add(x,0,z);
            var column = BlockPos.containing(sample);
            if (!vehicle.level().hasChunkAt(column)) continue;
            double yaw = Math.toDegrees(Math.atan2(vehicle.getX()-sample.x, sample.z-vehicle.getZ()));
            var ground = BotDrive.surface(vehicle,sample,yaw);
            if (ground == null || ground.distanceToSqr(vehicle.position()) > 46*46) continue;
            double cost = ground.distanceToSqr(projected) + (surfaceCost(vehicle,ground)<=1?0:180);
            if (cost < score) {score=cost;best=ground;}
        }
        return best;
    }

    static boolean shortcutAllowed(VehicleEntity vehicle, Vec3 from, Vec3 to, List<Vec3> route) {
        if (route.isEmpty()) return false;
        // Never extend a partial local route straight into terrain that has not been searched.
        if (to.distanceToSqr(route.getLast()) > 9) return false;
        double planned=0;
        Vec3 previous=from;
        for(var point:route) {
            planned += point.subtract(previous).horizontalDistance()*surfaceCost(vehicle,point);
            previous=point;
        }
        double length=to.subtract(from).horizontalDistance();
        int steps=Math.max(1,(int)Math.ceil(length/2));
        double direct=0;
        for(int i=1;i<=steps;i++) {
            Vec3 point=from.lerp(to,i/(double)steps);
            if(!vehicle.level().hasChunkAt(BlockPos.containing(point)))return false;
            direct+=length/steps*surfaceCost(vehicle,point);
        }
        return direct <= planned*1.05;
    }

    private static double heuristic(BlockPos p,Vec3 goal) {return Math.hypot(p.getX()+.5-goal.x,p.getZ()+.5-goal.z);}
}
