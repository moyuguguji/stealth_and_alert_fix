package com.stealthandalertfix.mixin;

import com.stealthandalertfix.perf.ChunkSafeAccess;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.phys.Vec3;
import net.rev.stealthandalert.config.EntityAlertConditionConfigLoader;
import net.rev.stealthandalert.config.EntityAlertConditionSettings;
import net.rev.stealthandalert.util.CommonUtils;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * 1. Fixes Math.asin NaN hazard (unclamped Y), overhead/underneath zero-vector horizontal dot bug,
 *    and 360-degree FOV floating-point dead zone in CommonUtils#isWithinFOV.
 * 2. Prevents CommonUtils#isLineClear from triggering synchronous chunk loads when rays cross unloaded chunks.
 */
@Mixin(CommonUtils.class)
public abstract class CommonUtilsMixin {
    @Inject(method = "isLineClear", at = @At("HEAD"), cancellable = true)
    private static void guardLineClearUnloadedChunks(Mob observer, Vec3 start, Vec3 end, CallbackInfoReturnable<Boolean> cir) {
        if (!ChunkSafeAccess.areLineChunksLoaded(observer.level(), start.x, start.z, end.x, end.z)) {
            cir.setReturnValue(false);
        }
    }
    @Inject(method = "isWithinFOV", at = @At("HEAD"), cancellable = true)
    private static void safeIsWithinFOV(Mob observer, Vec3 lookVec, Vec3 targetDir, CallbackInfoReturnable<Boolean> cir) {
        EntityAlertConditionSettings settings = EntityAlertConditionConfigLoader.get(observer.getType());
        double horizontalFov = settings.getHorizontalFov();

        boolean isVerticalLooking = (lookVec.x * lookVec.x + lookVec.z * lookVec.z) < 1.0E-8D;
        boolean isTargetVertical = (targetDir.x * targetDir.x + targetDir.z * targetDir.z) < 1.0E-8D;

        if (!isVerticalLooking && !isTargetVertical && horizontalFov < 359.9D) {
            Vec3 lookHorizontal = new Vec3(lookVec.x, 0.0D, lookVec.z).normalize();
            Vec3 targetHorizontal = new Vec3(targetDir.x, 0.0D, targetDir.z).normalize();
            double horizontalDot = lookHorizontal.dot(targetHorizontal);
            double horizontalThreshold = Math.cos(Math.toRadians(horizontalFov) / 2.0D) - 1.0E-6D;
            if (horizontalDot < horizontalThreshold) {
                cir.setReturnValue(false);
                return;
            }
        }

        double targetPitchDegrees = Math.toDegrees(Math.asin(Math.clamp(targetDir.y, -1.0D, 1.0D)));
        double observerPitchDegrees = Math.toDegrees(Math.asin(Math.clamp(lookVec.y, -1.0D, 1.0D)));
        double relativePitch = targetPitchDegrees - observerPitchDegrees;

        double maxUpPitch = settings.getMaxUpPitch();
        double maxDownPitch = settings.getMaxDownPitch();
        cir.setReturnValue(relativePitch >= -maxDownPitch && relativePitch <= maxUpPitch);
    }
}
