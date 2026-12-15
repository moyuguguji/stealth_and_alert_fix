package com.stealthandalertfix.mixin;

import net.minecraft.world.entity.Mob;
import net.rev.stealthandalert.ai.StealthLookAroundGoal;
import net.rev.stealthandalert.attachment.AlertData;
import net.rev.stealthandalert.attachment.InvestigateLkpData;
import net.rev.stealthandalert.attachment.ModAttachments;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Prevents StealthLookAroundGoal from interrupting navigation while the mob is actively walking
 * to its next LKP search waypoint (isSearchingAround == true && isMoving == true).
 */
@Mixin(StealthLookAroundGoal.class)
public abstract class StealthLookAroundGoalMixin {
    @Shadow
    @Final
    private Mob mob;

    @Inject(method = "canUse", at = @At("HEAD"), cancellable = true)
    private void preventInterruptingLkpMovement(CallbackInfoReturnable<Boolean> cir) {
        AlertData data = mob.getData(ModAttachments.ALERT_DATA);
        if (data.state() > AlertData.IDLE) {
            InvestigateLkpData invest = mob.getData(ModAttachments.INVESTIGATE_LKP_DATA);
            if (!invest.isSearchingAround() || invest.isMoving()) {
                cir.setReturnValue(false);
            }
        }
    }

    @Inject(method = "canContinueToUse", at = @At("HEAD"), cancellable = true)
    private void preventContinueDuringLkpMovement(CallbackInfoReturnable<Boolean> cir) {
        AlertData data = mob.getData(ModAttachments.ALERT_DATA);
        if (data.state() > AlertData.IDLE) {
            InvestigateLkpData invest = mob.getData(ModAttachments.INVESTIGATE_LKP_DATA);
            if (!invest.isSearchingAround() || invest.isMoving()) {
                cir.setReturnValue(false);
            }
        }
    }
}
