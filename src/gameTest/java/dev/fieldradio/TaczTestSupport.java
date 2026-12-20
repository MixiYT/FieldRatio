package dev.fieldradio;

import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.event.entity.EntityJoinLevelEvent;

final class TaczTestSupport {
    static void coverPoint(GameTestHelper test) {
        var bot = test.spawn(FieldRadio.BOT.get(), new BlockPos(4,2,4));
        for (var offset : new Vec3[]{new Vec3(.8,0,0),new Vec3(-.8,0,0),new Vec3(0,.65,0)}) {
            var bullet = com.tacz.guns.entity.EntityKineticBullet.TYPE.create(test.getLevel());
            bullet.setOwner(bot);
            bot.coverOrigin = bot.getEyePosition().add(offset);
            TaczSupport.bulletSpawn(new net.neoforged.neoforge.event.entity.EntityJoinLevelEvent(bullet,test.getLevel()));
            test.assertTrue(bullet.position().distanceTo(bot.coverOrigin)<.0001, "native projectile uses selected muzzle");
        }
        bot.coverOrigin = null;
    }

    static void nativeTracer(GameTestHelper test) {
        var level = test.getLevel();
        var bot = test.spawn(FieldRadio.BOT.get(), new BlockPos(2, 2, 2));
        bot.equip(BotCommands.gun(level, ResourceLocation.parse("tacz:m4a1")));
        var bullet = com.tacz.guns.entity.EntityKineticBullet.TYPE.create(level);
        bullet.setId(400);
        bullet.setOwner(bot);
        CombatBot.markGunProjectile(new EntityJoinLevelEvent(bullet, level));
        test.assertTrue(bullet.isTracerAmmo(), "TaCZ tracer flag applied to selected NPC bullet");
    }
}
