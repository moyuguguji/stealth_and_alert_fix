package com.stealthandalertfix.mixin;

import com.stealthandalertfix.client.ClientFixHelper;
import net.neoforged.fml.event.config.ModConfigEvent;
import net.neoforged.fml.loading.FMLEnvironment;
import net.rev.stealthandalert.config.ClientConfigs;
import net.rev.stealthandalert.config.CommonConfigs;
import net.rev.stealthandalert.config.ConfigChangeHandler;
import net.rev.stealthandalert.util.StealthUtils;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * 1. Guards ClientMarkManager.clear() behind FMLEnvironment.dist.isClient() so ConfigChangeHandler
 *    cannot crash dedicated servers.
 * 2. Refreshes StealthUtils.VISIBILITY_THRESHOLD on CommonConfigs load/reload.
 */
@Mixin(ConfigChangeHandler.class)
public abstract class ConfigChangeHandlerMixin {
    @Shadow
    private static boolean wasMarkEnabled;

    @Inject(method = "onConfigLoad", at = @At("HEAD"), cancellable = true)
    private static void safeOnConfigLoad(ModConfigEvent.Loading event, CallbackInfo ci) {
        if (event.getConfig().getSpec() == CommonConfigs.SPEC) {
            StealthUtils.VISIBILITY_THRESHOLD = CommonConfigs.DETECTION.visibilityThreshold.get();
        } else if (FMLEnvironment.dist.isClient() && event.getConfig().getSpec() == ClientConfigs.SPEC) {
            wasMarkEnabled = ClientConfigs.SPYGLASS_MARK.enable.get();
        }
        ci.cancel();
    }

    @Inject(method = "onConfigReload", at = @At("HEAD"), cancellable = true)
    private static void safeOnConfigReload(ModConfigEvent.Reloading event, CallbackInfo ci) {
        if (event.getConfig().getSpec() == CommonConfigs.SPEC) {
            StealthUtils.VISIBILITY_THRESHOLD = CommonConfigs.DETECTION.visibilityThreshold.get();
        } else if (FMLEnvironment.dist.isClient() && event.getConfig().getSpec() == ClientConfigs.SPEC) {
            boolean isNowEnabled = ClientConfigs.SPYGLASS_MARK.enable.get();
            if (wasMarkEnabled && !isNowEnabled) {
                ClientFixHelper.clearMarksIfDisabled();
            }
            wasMarkEnabled = isNowEnabled;
        }
        ci.cancel();
    }
}
