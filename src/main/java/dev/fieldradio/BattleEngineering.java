package dev.fieldradio;

import net.minecraft.core.BlockPos;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

final class BattleEngineering {
    private int nextPost;
    boolean supply(CombatBot bot) {
        if(bot.orders().duty==BotOrders.Duty.RESERVE || RadioConfig.INFINITE_BUILDING.get() || bot.orders().supply==null
                || bot.getTarget()!=null || bot.defense.counterattacking(bot)
                || bot.getLastHurtByMob()!=null && bot.tickCount-bot.getLastHurtByMobTimestamp()<60)return false;
        boolean needBlocks=bot.pack.countItem(Blocks.COBBLESTONE.asItem())+bot.pack.countItem(Blocks.DIRT.asItem())<8;
        boolean needPost=gunner(bot) && !hasPost(bot);
        if(!needBlocks && !needPost)return false;
        var point=bot.orders().supply;
        if(!bot.level().hasChunkAt(point) || bot.distanceToSqr(Vec3.atCenterOf(point))>128*128)return false;
        if(!(bot.level().getBlockEntity(point) instanceof net.minecraft.world.level.block.entity.BarrelBlockEntity store))return false;
        boolean stocked=false;
        for(int i=0;i<store.getContainerSize();i++) {
            var stack=store.getItem(i);
            boolean wanted=needBlocks && (stack.is(Blocks.DIRT.asItem()) || stack.is(Blocks.COBBLESTONE.asItem()))
                    || needPost && postItem(stack);
            if(wanted && bot.pack.canAddItem(new ItemStack(stack.getItem()))) { stocked=true; break; }
        }
        if(!stocked)return false;
        if(bot.distanceToSqr(Vec3.atCenterOf(point))>16) {
            if(bot.tickCount%20==0)bot.getNavigation().moveTo(point.getX()+.5,point.getY(),point.getZ()+.5,1.15);
            return true;
        }
        var barrel=BotSupply.nearby(bot);
        if(barrel==null)return false;
        for(int i=0;i<barrel.getContainerSize();i++) {
            var stack=barrel.getItem(i);
            boolean takePost=needPost && postItem(stack);
            boolean takeBlock=needBlocks && (stack.is(Blocks.DIRT.asItem()) || stack.is(Blocks.COBBLESTONE.asItem()));
            if(!takeBlock && !takePost)continue;
            int amount=takePost?1:Math.min(16,stack.getCount());
            var taken=barrel.removeItem(i,amount);
            var remainder=bot.pack.addItem(taken);
            if(takePost && remainder.isEmpty())needPost=false;
            if(!remainder.isEmpty()) { if(stack.isEmpty())barrel.setItem(i,remainder); else { stack.grow(remainder.getCount()); barrel.setItem(i,stack); } }
        }
        barrel.setChanged();
        return false;
    }
    private static boolean hasPost(CombatBot bot) {
        for(int i=0;i<bot.pack.getContainerSize();i++)if(postItem(bot.pack.getItem(i)))return true;
        return false;
    }
    private BlockPos fortified;
    void tick(CombatBot bot) {
        if(bot.tickCount%40!=0 || !allowed(bot))return;
        var site=bot.defensePositions.settled(bot);
        if(site==null)return;
        var level=(net.minecraft.server.level.ServerLevel)bot.level();
        // Clear only the selected loophole. Existing walls, doors and roads are retained.
        if(site.window()!=null)for(int y=0;y<=1;y++) {
            var p=site.window().above(y);
            if(bot.orders().inside(p) && p.distToCenterSqr(bot.getEyePosition())<9
                    && window(level.getBlockState(p)) && !CitySupport.flag(level,p))level.destroyBlock(p,false,bot);
        }
        if(!site.indoor() && DefenseSurvey.naturalFloor(level,site.feet()) && !site.feet().equals(fortified)) {
            if(bot.orders().duty==BotOrders.Duty.FIELD && bot.level().getBlockState(site.feet().below()).is(Blocks.GRASS_BLOCK)) {
                SquadAI.trench(bot,site.facing());
                if(bot.level().getBlockState(site.feet().below()).isAir()) {
                    bot.defensePositions.lowerSite(bot);
                    fortified=site.feet().below();return;
                }
            }
            if(fortify(bot,site))fortified=site.feet();
        }
        if(bot.tickCount<nextPost || !gunner(bot)
                || !(site.indoor() || DefenseSurvey.naturalFloor(level,site.feet()))
                || !level.getEntitiesOfClass(PostEntity.class,new AABB(site.feet()).inflate(3,2,3)).isEmpty())return;
        var p=site.feet();
        if(CitySupport.flag(level,p))return;
        int slot=-1;
        for(int i=0;i<bot.pack.getContainerSize();i++)if(postItem(bot.pack.getItem(i))) { slot=i;break; }
        if(!RadioConfig.INFINITE_BUILDING.get() && slot<0)return;
        var post=FieldRadio.MOUNT.get().create(level);
        if(post==null)return;
        if(slot>=0)post.style(((net.minecraft.world.item.BlockItem)bot.pack.getItem(slot).getItem()).getBlock());
        if(slot>=0)post.restoreItem(bot.pack.getItem(slot));
        var point=Vec3.atBottomCenterOf(p).add(-site.facing().getStepX()*.15,0,-site.facing().getStepZ()*.15);
        post.moveTo(point,site.facing().toYRot(),0);
        if(!level.noCollision(post))return;
        if(level.addFreshEntity(post)) {
            if(site.window()!=null) {
                var sill=site.window().below();
                if(bot.orders().inside(sill) && level.getBlockState(sill).is(Blocks.BRICKS)
                        && level.getBlockState(site.window()).isAir() && !CitySupport.flag(level,sill))
                    level.setBlockAndUpdate(sill,Blocks.BRICK_SLAB.defaultBlockState());
            }
            if(!RadioConfig.INFINITE_BUILDING.get())bot.pack.removeItem(slot,1);
            nextPost=bot.tickCount+1200;
            if(bot.prone())bot.setProne(false);
            bot.setShiftKeyDown(false);
            bot.startRiding(post);
        }
    }
    static boolean gunner(CombatBot bot) {
        if(bot.orders().duty==BotOrders.Duty.RESERVE || BotOrders.specialist(bot) || bot.orders().center==null)return false;
        var peers=bot.level().getEntitiesOfClass(CombatBot.class,new AABB(bot.orders().center).inflate(bot.orders().radius+48),
                b -> b.isAlive() && b.getTeam()==bot.getTeam() && b.orders().personal()==BotOrders.Personal.GROUP
                        && b.orders().mission==bot.orders().mission && bot.orders().center.equals(b.orders().center));
        if(peers.size()<3)return false;
        int quota=Math.max(1,peers.size()/4);
        peers.removeIf(b -> b.orders().duty==BotOrders.Duty.RESERVE || BotOrders.specialist(b) || b.artillery!=null
                || b.isPassenger() && !(b.getVehicle() instanceof PostEntity));
        peers.sort(java.util.Comparator.<CombatBot>comparingInt(b -> b.carryStyle()==CombatBot.Style.SUPPORT?0:1)
                .thenComparingInt(CombatBot::getId));
        return peers.stream().limit(quota).anyMatch(b -> b==bot);
    }
    private static boolean fortify(CombatBot bot,DefenseSurvey.Site site) {
        boolean built=false;
        int[][] layout=switch(Math.floorMod(site.feet().hashCode(),3)) {
            case 0 -> new int[][]{{-2,0},{2,0}};
            case 1 -> new int[][]{{-2,0},{-2,1},{-1,1},{2,0}};
            default -> new int[][]{{-2,0},{-2,-1},{2,0},{2,-1},{-1,1},{1,1}};
        };
        for(var offset:layout) {
            var p=site.feet().relative(site.facing().getClockWise(),offset[0]).relative(site.facing(),offset[1]);
            if(!bot.orders().inside(p) || !DefenseSurvey.naturalFloor(bot.level(),p)
                    || !bot.level().getBlockState(p).isAir() || !bot.level().getEntities(bot,new AABB(p)).isEmpty()
                    || CitySupport.flag((net.minecraft.server.level.ServerLevel)bot.level(),p))continue;
            for(int i=0;i<bot.pack.getContainerSize();i++) {
                var stack=bot.pack.getItem(i);
                if(!RadioConfig.INFINITE_BUILDING.get() && !stack.is(Blocks.DIRT.asItem()) && !stack.is(Blocks.COBBLESTONE.asItem()))continue;
                var state=RadioConfig.INFINITE_BUILDING.get()?Blocks.COBBLESTONE.defaultBlockState():net.minecraft.world.level.block.Block.byItem(stack.getItem()).defaultBlockState();
                if(bot.level().setBlockAndUpdate(p,state)) {
                    if(!RadioConfig.INFINITE_BUILDING.get())bot.pack.removeItem(i,1);
                    built=true;
                }
                break;
            }
        }
        return built;
    }
    private static boolean postItem(ItemStack stack) {
        return stack.getItem() instanceof net.minecraft.world.item.BlockItem item && item.getBlock() instanceof GuardPost;
    }
    static boolean window(net.minecraft.world.level.block.state.BlockState state) {
        return state.is(net.minecraft.tags.BlockTags.IMPERMEABLE)
                || state.getBlock() instanceof net.minecraft.world.level.block.StainedGlassPaneBlock
                || state.is(Blocks.GLASS_PANE);
    }
    static boolean canSupply(CombatBot bot) {
        return RadioConfig.EARTHWORKS.get() && bot.orders().mission!=null && bot.orders().mission.area()
                && !bot.isPassenger() && bot.onGround()
                && bot.orders().personal()==BotOrders.Personal.GROUP
                && bot.level().getGameRules().getBoolean(net.minecraft.world.level.GameRules.RULE_MOBGRIEFING)
                && net.neoforged.neoforge.event.EventHooks.canEntityGrief(bot.level(),bot);
    }
    static boolean allowed(CombatBot bot) {
        return canSupply(bot) && bot.orders().inside(bot.blockPosition());
    }
}

