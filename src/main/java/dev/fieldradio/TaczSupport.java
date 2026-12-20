package dev.fieldradio;

import com.tacz.guns.api.TimelessAPI;
import com.tacz.guns.api.GunProperties;
import com.tacz.guns.resource.modifier.AttachmentCacheProperty;
import com.tacz.guns.util.AttachmentDataUtils;
import com.tacz.guns.api.entity.IGunOperator;
import com.tacz.guns.api.entity.ShootResult;
import com.tacz.guns.api.item.IGun;
import com.tacz.guns.api.item.builder.GunItemBuilder;
import com.tacz.guns.api.item.gun.FireMode;
import java.util.Locale;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;

final class TaczSupport {
    static void bulletSpawn(net.neoforged.neoforge.event.entity.EntityJoinLevelEvent event) {
        if (event.getLevel().isClientSide || !(event.getEntity() instanceof com.tacz.guns.entity.EntityKineticBullet bullet)
                || !(bullet.getOwner() instanceof CombatBot bot) || bot.coverOrigin == null) return;
        bullet.setPos(bot.coverOrigin);
    }
    static int reloadTicks(ItemStack stack,int fallback) {
        var gun=IGun.getIGunOrNull(stack);
        if(gun==null)return fallback;
        return TimelessAPI.getCommonGunIndex(gun.getGunId(stack))
                .map(i->i.getGunData().getReloadData()).map(d->d.getCooldown())
                .map(t->Math.round(t.getEmptyTime()*20)).filter(n->n>0)
                .map(n->Math.clamp(n,10,240)).orElse(fallback);
    }

    private static java.lang.reflect.Field nativeTracer;
    private static boolean tracerUnavailable;

    static void enableNativeTracer(net.minecraft.world.entity.projectile.Projectile projectile) {
        if (!(projectile instanceof com.tacz.guns.entity.EntityKineticBullet bullet) || tracerUnavailable) return;
        try {
            if (nativeTracer == null) {
                nativeTracer = com.tacz.guns.entity.EntityKineticBullet.class.getDeclaredField("isTracerAmmo");
                nativeTracer.setAccessible(true);
            }
            nativeTracer.setBoolean(bullet, true);
        } catch (ReflectiveOperationException | RuntimeException failure) {
            tracerUnavailable = true;
            com.mojang.logging.LogUtils.getLogger().warn("TaCZ native tracer flag is unavailable", failure);
        }
    }

    static boolean suppressed(ItemStack stack) {
        var gun=IGun.getIGunOrNull(stack);
        if(gun==null)return false;
        var type=com.tacz.guns.api.item.attachment.AttachmentType.MUZZLE;
        var id=gun.getAttachmentId(stack,type);
        if (id == null) return false;
        return com.tacz.guns.api.TimelessAPI.getCommonAttachmentIndex(id)
                .map(attachment -> attachment.getData().getModifier().get(
                        com.tacz.guns.resource.modifier.custom.SilenceModifier.ID))
                .filter(com.tacz.guns.resource.modifier.custom.SilenceModifier.SilenceJsonProperty.class::isInstance)
                .map(com.tacz.guns.resource.modifier.custom.SilenceModifier.SilenceJsonProperty.class::cast)
                .filter(prop -> prop.getValue() != null && Boolean.TRUE.equals(prop.getValue().right()))
                .isPresent();
    }
    static boolean ammunition(ItemStack stack) {
        return com.tacz.guns.api.item.IAmmo.getIAmmoOrNull(stack) != null;
    }
    static void addGuns(java.util.Set<String> guns) {
        for (var entry : TimelessAPI.getAllCommonGunIndex()) guns.add(entry.getKey().toString());
    }
    private static boolean usesChamber(com.tacz.guns.resource.pojo.data.gun.GunData data) {
        return data.getBolt() != com.tacz.guns.resource.pojo.data.gun.Bolt.OPEN_BOLT;
    }

    private static boolean hasChamberRound(IGun gun, ItemStack stack) {
        return gun.hasBulletInBarrel(stack) && TimelessAPI.getCommonGunIndex(gun.getGunId(stack))
                .map(index -> usesChamber(index.getGunData())).orElse(true);
    }

    static ItemStack create(ServerLevel level, ResourceLocation id) {
        return TimelessAPI.getCommonGunIndex(id).map(index -> {
            var data = index.getGunData();
            var modes = data.getFireModeSet();
            var mode = modes.contains(FireMode.AUTO) ? FireMode.AUTO : modes.stream().findFirst().orElse(FireMode.SEMI);
            var stack = GunItemBuilder.create().setId(id).setAmmoCount(data.getAmmoAmount()).setFireMode(mode)
                    .setAmmoInBarrel(usesChamber(data)).build(level.registryAccess());
            var gun = IGun.getIGunOrNull(stack);
            if (gun != null && gun.useInventoryAmmo(stack)) gun.setDummyAmmoAmount(stack, 120);
            return stack;
        }).orElse(ItemStack.EMPTY);
    }

    static boolean supports(ItemStack stack) {
        return IGun.getIGunOrNull(stack) != null;
    }

    static boolean semiAutomatic(ItemStack stack) {
        var gun = IGun.getIGunOrNull(stack);
        return gun != null && gun.getFireMode(stack) == FireMode.SEMI;
    }

    static CombatBot.Style style(ItemStack stack) {
        var gun = IGun.getIGunOrNull(stack);
        if (gun == null) return CombatBot.Style.RIFLE;
        String type = TimelessAPI.getCommonGunIndex(gun.getGunId(stack))
                .map(index -> index.getType().toLowerCase(Locale.ROOT)).orElse("");
        return switch (type) {
            case "sniper", "dmr" -> CombatBot.Style.SNIPER;
            case "mg", "lmg", "machine_gun", "minigun", "heavy_machine_gun" -> CombatBot.Style.SUPPORT;
            case "shotgun" -> CombatBot.Style.SHOTGUN;
            case "smg" -> CombatBot.Style.SMG;
            case "pistol", "handgun" -> CombatBot.Style.PISTOL;
            case "launcher", "rpg" -> CombatBot.Style.LAUNCHER;
            default -> CombatBot.Style.RIFLE;
        };
    }

    static int preferredDistance(ItemStack stack, int fallback) {
        var gun = IGun.getIGunOrNull(stack);
        if (gun == null) return fallback;
        return TimelessAPI.getCommonGunIndex(gun.getGunId(stack))
                .map(index -> index.getGunData().getBulletData().getExtraDamage())
                .map(extra -> extra.getDamageAdjust()).filter(list -> !list.isEmpty())
                .map(list -> list.getFirst().getDistance()).filter(range -> range > 0 && range < 512)
                .map(range -> Math.clamp(Math.round(range), 5, 96)).orElse(fallback);
    }

    static CombatBot.Handling handling(ItemStack stack) {
        var gun = IGun.getIGunOrNull(stack);
        if (gun == null) return null;
        var index = TimelessAPI.getCommonGunIndex(gun.getGunId(stack)).orElse(null);
        if (index == null) return null;
        var data = index.getGunData();
        var cache = new AttachmentCacheProperty();
        cache.eval(stack, data);
        var recoil = cache.getCache(GunProperties.RECOIL);
        double pitch = recoil.left().eval(recoil.left().getDefaultValue());
        double yaw = recoil.right().eval(recoil.right().getDefaultValue());
        float range = cache.getCache(GunProperties.EFFECTIVE_RANGE);
        var type = style(stack);
        int optimal = Float.isFinite(range) && range > 0 && range < 512 ? Math.clamp(Math.round(range), 5, 96) : type.distance;
        int rpm = Math.max(1, cache.getCache(GunProperties.ROUNDS_PER_MINUTE));
        float ads = cache.getCache(GunProperties.ADS_TIME);
        float weight = cache.getCache(GunProperties.WEIGHT);
        return new CombatBot.Handling(optimal, Math.max(type.range, Math.round(optimal * 1.6f)),
                Math.clamp(Math.round(data.getDrawTime() * 20), 1, 200),
                Math.clamp(Math.round(ads * 20), 0, 100), Math.round(data.getSprintTime() * 20),
                Math.max(1, 1200f / rpm), (float)Math.abs(pitch), (float)Math.abs(yaw),
                data.getCrawlRecoilMultiplier(), weight);
    }

    static void aim(CombatBot bot, boolean aiming) {
        var operator = IGunOperator.fromLivingEntity(bot);
        if (operator.getSynIsAiming() != aiming) operator.aim(aiming);
    }

    static void draw(CombatBot bot) {
        var operator = IGunOperator.fromLivingEntity(bot);
        operator.initialData();
        operator.draw(bot::getMainHandItem);
    }

    static int loadedRounds(ItemStack stack) {
        var gun = IGun.getIGunOrNull(stack);
        return gun == null ? -1 : gun.useInventoryAmmo(stack) ? gun.getDummyAmmoAmount(stack)
                : gun.getCurrentAmmoCount(stack) + (hasChamberRound(gun, stack) ? 1 : 0);
    }

    static boolean empty(ItemStack stack) {
        var gun = IGun.getIGunOrNull(stack);
        return gun != null && (gun.useInventoryAmmo(stack) ? gun.getDummyAmmoAmount(stack) <= 0
                : gun.getCurrentAmmoCount(stack) <= 0 && !hasChamberRound(gun, stack));
    }

    static void refill(ItemStack stack) {
        var gun = IGun.getIGunOrNull(stack);
        if (gun == null) return;
        if (gun.useInventoryAmmo(stack)) { gun.setDummyAmmoAmount(stack, 120); return; }
        TimelessAPI.getCommonGunIndex(gun.getGunId(stack)).ifPresent(index -> {
            gun.setCurrentAmmoCount(stack, AttachmentDataUtils.getAmmoCountWithAttachment(stack, index.getGunData()));
            gun.setBulletInBarrel(stack, usesChamber(index.getGunData()));
        });
    }

    static boolean reloadFrom(ItemStack weapon, net.minecraft.world.Container supplies) {
        var gun = IGun.getIGunOrNull(weapon);
        if (gun == null) return false;
        int capacity = TimelessAPI.getCommonGunIndex(gun.getGunId(weapon))
                .map(index -> AttachmentDataUtils.getAmmoCountWithAttachment(weapon, index.getGunData())).orElse(0);
        boolean inventory = gun.useInventoryAmmo(weapon);
        if (inventory) capacity = 120;
        int loaded = inventory ? gun.getDummyAmmoAmount(weapon) : gun.getCurrentAmmoCount(weapon);
        int before = loaded;
        for (int i = 0; i < supplies.getContainerSize() && loaded < capacity; i++) {
            var stack = supplies.getItem(i);
            var ammo = com.tacz.guns.api.item.IAmmo.getIAmmoOrNull(stack);
            if (ammo == null || !ammo.isAmmoOfGun(weapon, stack)) continue;
            loaded += supplies.removeItem(i, capacity - loaded).getCount();
        }
        if (loaded <= before) return false;
        if (inventory) gun.setDummyAmmoAmount(weapon, loaded);
        else gun.setCurrentAmmoCount(weapon, loaded);
        return true;
    }

    static boolean shoot(CombatBot bot, float pitch, float yaw) {
        var operator = IGunOperator.fromLivingEntity(bot);
        var result = operator.shoot(() -> pitch, () -> yaw);
        if (result == ShootResult.NEED_BOLT) operator.bolt();
        if (result == ShootResult.NOT_DRAW) operator.draw(bot::getMainHandItem);
        return result == ShootResult.SUCCESS;
    }

    private TaczSupport() {}
}
