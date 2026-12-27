package com.xslrdv.xdrumcrossbow.mixin;

import com.xslrdv.xdrumcrossbow.item.DrumCrossbowItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.enchantment.Enchantment;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(Enchantment.class)
public abstract class EnchantmentMixin {

    @Shadow
    public abstract net.minecraft.network.chat.Component description();

    @Inject(method = "isPrimaryItem", at = @At("HEAD"), cancellable = true)
    private void allowInfinityPrimary(ItemStack stack, CallbackInfoReturnable<Boolean> cir) {
        if (stack.getItem() instanceof DrumCrossbowItem) {
            // Check the enchantment translation key (for the vanilla Infinity enchantment, it is "enchantment.minecraft.infinity")
            if (this.description().getContents() instanceof net.minecraft.network.chat.contents.TranslatableContents tc
                    && "enchantment.minecraft.infinity".equals(tc.getKey())) {
                cir.setReturnValue(true);
            }
        }
    }
}
