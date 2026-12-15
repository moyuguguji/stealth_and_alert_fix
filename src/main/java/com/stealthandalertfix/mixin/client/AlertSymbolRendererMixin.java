package com.stealthandalertfix.mixin.client;

import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.Mob;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import net.rev.stealthandalert.attachment.AlertData;
import net.rev.stealthandalert.attachment.ModAttachments;
import net.rev.stealthandalert.client.renderer.AlertSymbolRenderer;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.Map;

/**
 * Fixes severe Mob & ClientLevel memory leak in AlertSymbolRenderer where cleanLastSeenTicks()
 * was unreachable whenever RENDER_QUEUE was empty and never evicted mobs from stale ClientLevels.
 */
@Mixin(AlertSymbolRenderer.class)
public abstract class AlertSymbolRendererMixin {
    @Shadow
    @Final
    private static Map<Mob, Integer> LAST_SEEN_TICKS;

    @Unique
    private static int stealthFix$cleanCounter = 0;

    @Inject(method = "onRenderLevelStage", at = @At("HEAD"))
    private static void alwaysCleanStaleMobs(RenderLevelStageEvent event, CallbackInfo ci) {
        if (event.getStage() != RenderLevelStageEvent.Stage.AFTER_ENTITIES) return;
        if (LAST_SEEN_TICKS.isEmpty()) return;
        if (++stealthFix$cleanCounter < 40) return;
        stealthFix$cleanCounter = 0;

        Minecraft mc = Minecraft.getInstance();
        LAST_SEEN_TICKS.keySet().removeIf(mob ->
                mob == null
                        || mob.isRemoved()
                        || mob.isDeadOrDying()
                        || mob.level() != mc.level
                        || mob.getData(ModAttachments.ALERT_DATA).state() == AlertData.IDLE
        );
    }
}
