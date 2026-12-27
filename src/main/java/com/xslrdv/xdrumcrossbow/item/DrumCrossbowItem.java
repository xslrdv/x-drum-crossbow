package com.xslrdv.xdrumcrossbow.item;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;

import com.xslrdv.xdrumcrossbow.entity.DrumArrowEntity;
import com.xslrdv.xdrumcrossbow.registry.ModComponents;
import com.xslrdv.xdrumcrossbow.registry.ModEntities;

import net.minecraft.ChatFormatting;
import net.minecraft.core.Holder;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.arrow.AbstractArrow;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.ItemUseAnimation;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.item.component.CustomModelData;
import net.minecraft.world.item.component.TooltipDisplay;
import net.minecraft.world.item.component.UseEffects;
import net.minecraft.world.item.enchantment.Enchantment;
import net.minecraft.world.item.enchantment.EnchantmentHelper;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import com.xslrdv.xdrumcrossbow.XDrumCrossbow;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;

public class DrumCrossbowItem extends Item {
    public static final int BASE_MAX_AMMO = 15;
    public static final int EXTENDED_MAX_AMMO = 30;
    
    public static final int BASE_FIRE_DELAY = 8;
    public static final int RAPID_FIRE_DELAY = 6;

    public static final int EMPTY_CLICK_DELAY = 1;
    public static final int RELOAD_TICKS = 30;

    public static final float ARROW_SPEED = 3.15f; // Vanilla speed crossbow (3.15f)
    public static final float AIM_SPEED_MULTIPLIER = 0.7f;

    public static final double HIP_SIDE = 0.15; // to the right of the center (or to the left for a left-handed person)
    public static final double HIP_DOWN = 0.18; // below eye level
    public static final double HIP_FORWARD = 0.4; // forward from the face

    public static final double AIM_SIDE = 0; // 0.0 = right in the center of the screen
    public static final double AIM_DOWN = 0.18; // just below the sight
    public static final double AIM_FORWARD = 0.4; // forward from the face

    private static final Map<UUID, Long> LAST_SHOT = new HashMap<>();
    private static final Map<UUID, Long> RELOAD_FINISH = new HashMap<>();
    private static final Map<UUID, Integer> CURRENT_RELOAD_DURATION = new HashMap<>();

    public DrumCrossbowItem(Properties props) {
        super(props
            .stacksTo(1)
            .durability(1024)
            .enchantable(1)
            .component(DataComponents.USE_EFFECTS, new UseEffects(false, true, AIM_SPEED_MULTIPLIER)));
    }

    public static final ResourceKey<Enchantment> EXTENDED_DRUM = ResourceKey.create(
        Registries.ENCHANTMENT,
        Identifier.fromNamespaceAndPath(XDrumCrossbow.MODID, "extended_drum")
    );

    public static final ResourceKey<Enchantment> RAPID_FIRE = ResourceKey.create(
        Registries.ENCHANTMENT,
        Identifier.fromNamespaceAndPath(XDrumCrossbow.MODID, "rapid_fire")
    );

    @Override
    public InteractionResult use(Level level, Player player, InteractionHand hand) {
        if (hand != InteractionHand.MAIN_HAND) return InteractionResult.PASS;
        ItemStack stack = player.getItemInHand(hand);
        if (player.getCooldowns().isOnCooldown(stack)) {
            return InteractionResult.FAIL;
        }
        player.startUsingItem(hand);
        return InteractionResult.CONSUME;
    }

    @Override
    public int getUseDuration(ItemStack stack, LivingEntity entity) {
        return 72000;
    }

    @Override
    public ItemUseAnimation getUseAnimation(ItemStack stack) {
        return ItemUseAnimation.NONE;
    }

    @Override
    public boolean shouldCauseReequipAnimation(ItemStack oldStack, ItemStack newStack, boolean slotChanged) {
        return slotChanged || !oldStack.is(newStack.getItem());
    }

    @Override
    public boolean canContinueUsing(ItemStack oldStack, ItemStack newStack) {
        return oldStack.is(newStack.getItem());
    }

    @Override
    public boolean supportsEnchantment(ItemStack stack, Holder<Enchantment> enchantment) {
        if (enchantment.is(Enchantments.INFINITY)) {
            return true;
        }
        return super.supportsEnchantment(stack, enchantment);
    }

    public static boolean isAiming(Player player) {
        return player.isUsingItem() && player.getUseItem().getItem() instanceof DrumCrossbowItem;
    }

    public static int getAmmo(ItemStack stack) {
        return stack.getOrDefault(ModComponents.AMMO.get(), 0);
    }

    public static void setAmmo(Level level, ItemStack stack, int ammo) {
        int max = getMaxAmmo(level, stack);
        ammo = Math.clamp(ammo, 0, max);
        stack.set(ModComponents.AMMO.get(), ammo);
        stack.set(DataComponents.CUSTOM_MODEL_DATA,
            new CustomModelData(List.of(), List.of(ammo > 0), List.of(), List.of()));
    }

    public static boolean hasInfinity(Level level, ItemStack stack) {
        var enchantmentLookup = level.registryAccess().lookupOrThrow(Registries.ENCHANTMENT);
        var infinityHolder = enchantmentLookup.getOrThrow(Enchantments.INFINITY);
        return stack.getEnchantmentLevel(infinityHolder) > 0;
    }

    public static void tryShoot(Player player) {
        ItemStack stack = player.getMainHandItem();
        if (!(stack.getItem() instanceof DrumCrossbowItem)) return;
        if (player.getCooldowns().isOnCooldown(stack)) return;

        Level level = player.level();
        long now = level.getGameTime();
        Long last = LAST_SHOT.get(player.getUUID());
        int fireDelay = getFireDelay(level, stack);
        if (last != null && now - last < fireDelay) return;

        int ammo = getAmmo(stack);
        if (ammo <= 0) {
            if (player.getAbilities().instabuild || hasArrows(player)) {
                startReload(player);
                return;
            }

            if (last == null || now - last >= EMPTY_CLICK_DELAY) {
                LAST_SHOT.put(player.getUUID(), now);
                level.playSound(null, player.blockPosition(), SoundEvents.DISPENSER_FAIL,
                    SoundSource.PLAYERS, 1f, 1f);
            }
            return;
        }
        LAST_SHOT.put(player.getUUID(), now);

        int projectileCount = 1;
        if (level instanceof ServerLevel serverLevel) {
            projectileCount = EnchantmentHelper.processProjectileCount(serverLevel, stack, player, 1);
        }

        boolean infinite = hasInfinity(level, stack);
        boolean aiming = isAiming(player);
        float inaccuracy = aiming ? 0.0f : 0.2f;

        for (int i = 0; i < projectileCount; i++) {
            DrumArrowEntity arrow = new DrumArrowEntity(ModEntities.DRUM_ARROW.get(), level, player, new ItemStack(Items.ARROW), stack);
            float angleOffset = (projectileCount > 1) ? ((i == 1) ? -10f : (i == 2) ? 10f : 0f) : 0f;

            setSpawnOffset(player, arrow, aiming);

            // Calculate the look vector based on the player's angles (including the Multishot angle)
            Vec3 shootDir = Vec3.directionFromRotation(player.getXRot(), player.getYRot() + angleOffset);

            // We call shoot() directly: this sets the speed and spread, WITHOUT adding the player's running speed.
            arrow.shoot(shootDir.x, shootDir.y, shootDir.z, ARROW_SPEED, inaccuracy);

            if (i > 0 || player.getAbilities().instabuild || infinite) {
                arrow.pickup = AbstractArrow.Pickup.CREATIVE_ONLY;
            }
            level.addFreshEntity(arrow);
        }

        level.playSound(null, player.blockPosition(), SoundEvents.CROSSBOW_SHOOT,
            SoundSource.PLAYERS, 1f, 1f);

        int newAmmo = ammo - 1;
        setAmmo(level, stack, newAmmo);
        stack.hurtAndBreak(1, player, EquipmentSlot.MAINHAND);
    }

    public static boolean hasArrows(Player player) {
        Inventory inv = player.getInventory();
        for (int i = 0; i < inv.getContainerSize(); i++) {
            if (inv.getItem(i).is(Items.ARROW)) return true;
        }
        return false;
    }

    public static int getReloadTicks(Level level, LivingEntity entity, ItemStack stack) {
        float baseSeconds = RELOAD_TICKS / 20.0f;
        float modifiedSeconds = EnchantmentHelper.modifyCrossbowChargingTime(stack, entity, baseSeconds);
        int ticks = Math.round(modifiedSeconds * 20.0f);

        if (ticks >= RELOAD_TICKS) {
            var enchantmentLookup = level.registryAccess().lookupOrThrow(Registries.ENCHANTMENT);
            var quickChargeHolder = enchantmentLookup.getOrThrow(Enchantments.QUICK_CHARGE);
            int qcLevel = stack.getEnchantmentLevel(quickChargeHolder);
            ticks = RELOAD_TICKS - (qcLevel * 5);
        }

        return Math.max(5, ticks);
    }

    public static void startReload(Player player) {
        ItemStack stack = player.getMainHandItem();
        if (!(stack.getItem() instanceof DrumCrossbowItem)) return;
        if (player.getCooldowns().isOnCooldown(stack)) return;

        int current = getAmmo(stack);
        if (current >= getMaxAmmo(player.level(), stack)) return;

        if (!player.getAbilities().instabuild && !hasArrows(player)) {
            player.level().playSound(null, player.blockPosition(),
                SoundEvents.DISPENSER_FAIL, SoundSource.PLAYERS, 1f, 1.2f);
            return;
        }

        int reloadTicks = getReloadTicks(player.level(), player, stack);

        player.stopUsingItem();
        player.getCooldowns().addCooldown(stack, reloadTicks);
        RELOAD_FINISH.put(player.getUUID(), player.level().getGameTime() + reloadTicks);
        CURRENT_RELOAD_DURATION.put(player.getUUID(), reloadTicks);

        player.level().playSound(null, player.blockPosition(),
            SoundEvents.CROSSBOW_LOADING_START.value(), SoundSource.PLAYERS, 1f, 1f);
    }

    public static void tickReload(Player player) {
        Long finish = RELOAD_FINISH.get(player.getUUID());
        if (finish == null) return;

        long now = player.level().getGameTime();
        int duration = CURRENT_RELOAD_DURATION.getOrDefault(player.getUUID(), RELOAD_TICKS);

        if (now == finish - (duration / 2)) {
            player.level().playSound(null, player.blockPosition(),
                SoundEvents.CROSSBOW_LOADING_MIDDLE.value(), SoundSource.PLAYERS, 1f, 1f);
        }

        if (now >= finish) {
            RELOAD_FINISH.remove(player.getUUID());
            CURRENT_RELOAD_DURATION.remove(player.getUUID());
            finishReload(player);
        }
    }

    private static void finishReload(Player player) {
        ItemStack stack = player.getMainHandItem();
        if (!(stack.getItem() instanceof DrumCrossbowItem)) return;

        int current = getAmmo(stack);
        int need = getMaxAmmo(player.level(), stack) - current;
        if (need <= 0) return;

        int taken = 0;
        if (player.getAbilities().instabuild || hasInfinity(player.level(), stack)) {
            if (player.getAbilities().instabuild || hasArrows(player)) {
                taken = need;
            }
        } else {
            Inventory inv = player.getInventory();
            for (int i = 0; i < inv.getContainerSize() && taken < need; i++) {
                ItemStack s = inv.getItem(i);
                if (s.is(Items.ARROW)) {
                    int t = Math.min(s.getCount(), need - taken);
                    s.shrink(t);
                    taken += t;
                }
            }
        }

        if (taken > 0) {
            setAmmo(player.level(), stack, current + taken);
            player.level().playSound(null, player.blockPosition(),
                SoundEvents.CROSSBOW_LOADING_END.value(), SoundSource.PLAYERS, 1f, 1f);
        }
    }

    public static void onPlayerLogout(UUID uuid) {
        LAST_SHOT.remove(uuid);
        RELOAD_FINISH.remove(uuid);
        CURRENT_RELOAD_DURATION.remove(uuid);
    }

    @Override
    public void appendHoverText(ItemStack stack, Item.TooltipContext context, TooltipDisplay tooltipDisplay, Consumer<Component> tooltipAdder, TooltipFlag flag) {
        int ammo = getAmmo(stack);

        tooltipAdder.accept(Component.translatable("tooltip.xdrumcrossbow.ammo", ammo)
            .withStyle(ChatFormatting.WHITE));
        tooltipAdder.accept(Component.translatable("tooltip.xdrumcrossbow.ammo_type")
            .withStyle(ChatFormatting.WHITE));
        tooltipAdder.accept(Component.translatable("tooltip.xdrumcrossbow.range")
            .withStyle(ChatFormatting.WHITE));
    }

    private static void setSpawnOffset(Player player, DrumArrowEntity arrow, boolean aiming) {
        Vec3 eye = player.getEyePosition(1.0F);
        Vec3 look = player.getViewVector(1.0F).normalize();

        Vec3 worldUp = new Vec3(0, 1, 0);
        Vec3 right = look.cross(worldUp);
        if (right.lengthSqr() < 1.0E-6) {
            double yawRad = Math.toRadians(player.getYRot());
            right = new Vec3(-Math.cos(yawRad), 0, -Math.sin(yawRad));
        } else {
            right = right.normalize();
        }
        Vec3 up = right.cross(look).normalize();

        double handSign = player.getMainArm() == HumanoidArm.LEFT ? -1.0 : 1.0;

        double sideOffset = aiming ? AIM_SIDE : HIP_SIDE;
        double downOffset = aiming ? AIM_DOWN : HIP_DOWN;
        double forwardOffset = aiming ? AIM_FORWARD : HIP_FORWARD;

        Vec3 spawn = eye
            .add(right.scale(sideOffset * handSign))
            .add(up.scale(-downOffset))
            .add(look.scale(forwardOffset));

        arrow.setPos(spawn.x, spawn.y, spawn.z);
    }

    public static int getMaxAmmo(Level level, ItemStack stack) {
        if (level == null) return BASE_MAX_AMMO;
        var enchantmentLookup = level.registryAccess().lookupOrThrow(Registries.ENCHANTMENT);
        var holder = enchantmentLookup.get(EXTENDED_DRUM).orElse(null);
        if (holder != null && stack.getEnchantmentLevel(holder) > 0) {
            return EXTENDED_MAX_AMMO;
        }
        return BASE_MAX_AMMO;
    }

    public static int getFireDelay(Level level, ItemStack stack) {
        if (level == null) return BASE_FIRE_DELAY;
        var enchantmentLookup = level.registryAccess().lookupOrThrow(Registries.ENCHANTMENT);
        var holder = enchantmentLookup.get(RAPID_FIRE).orElse(null);
        if (holder != null && stack.getEnchantmentLevel(holder) > 0) {
            return RAPID_FIRE_DELAY;
        }
        return BASE_FIRE_DELAY;
    }
}
