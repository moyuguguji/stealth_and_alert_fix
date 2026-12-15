package com.stealthandalertfix.mixin;

import com.stealthandalertfix.client.ClientFixHelper;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResultHolder;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.neoforged.fml.loading.FMLEnvironment;
import net.rev.stealthandalert.item.custom.DebugWandItem;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Fixes dedicated server crash and LAN host config hijacking in DebugWandItem#use
 * by toggling ClientConfigs only on the client side.
 */
@Mixin(DebugWandItem.class)
public abstract class DebugWandItemMixin {
    @Inject(method = "use", at = @At("HEAD"), cancellable = true)
    private void fixClientConfigAccess(Level level, Player player, InteractionHand usedHand, CallbackInfoReturnable<InteractionResultHolder<ItemStack>> cir) {
        ItemStack stack = player.getItemInHand(usedHand);
        if (level.isClientSide() && FMLEnvironment.dist.isClient()) {
            ClientFixHelper.toggleDebugMode(player);
        }
        cir.setReturnValue(InteractionResultHolder.sidedSuccess(stack, level.isClientSide()));
    }
}
