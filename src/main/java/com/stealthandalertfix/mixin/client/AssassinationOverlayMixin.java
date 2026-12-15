package com.stealthandalertfix.mixin.client;

import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.chat.Component;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.rev.stealthandalert.attachment.ModAttachments;
import net.rev.stealthandalert.client.gui.overlay.AssassinationOverlay;
import net.rev.stealthandalert.client.key.ModKeyMappings;
import net.rev.stealthandalert.config.CommonConfigs;
import net.rev.stealthandalert.datagen.LangKeys;
import net.rev.stealthandalert.util.AssassinationHandler;
import net.rev.stealthandalert.util.ModTags;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.Optional;

/**
 * Optimizes AssassinationOverlay#render:
 * - Fast-exits immediately if neither hand holds a CAN_ASSASSINATE weapon.
 * - Caches AssassinationHandler.canAssassinate(...) entity & LOS raycast result per game tick (20Hz)
 *   instead of executing on every render frame (144-240Hz), cutting HUD render-thread CPU by ~90%.
 * - Caches the formatted prompt Component & width until the keybind display changes.
 */
@Mixin(AssassinationOverlay.class)
public abstract class AssassinationOverlayMixin {
    @Unique
    private static int stealthFix$lastTick = Integer.MIN_VALUE;
    @Unique
    private static Object stealthFix$lastLevel = null;
    @Unique
    private static int stealthFix$cachedTargetId = -1;
    @Unique
    private static String stealthFix$cachedKeyString = "";
    @Unique
    private static String stealthFix$cachedLang = "";
    @Unique
    private static Component stealthFix$cachedText = Component.empty();
    @Unique
    private static int stealthFix$cachedTextWidth = 0;

    @Inject(method = "render", at = @At("HEAD"), cancellable = true)
    private static void cachedAssassinationOverlayRender(GuiGraphics graphics, DeltaTracker deltaTracker, CallbackInfo ci) {
        ci.cancel();
        if (!CommonConfigs.ASSASSINATION.enable.get()) return;
        Minecraft mc = Minecraft.getInstance();
        if (mc.options.hideGui || mc.level == null) return;
        LocalPlayer player = mc.player;
        if (player == null || player.isSpectator()) return;

        // Fast-exit before any entity/raycast work when not holding an assassination weapon
        ItemStack mainHand = player.getItemInHand(InteractionHand.MAIN_HAND);
        ItemStack offHand = player.getItemInHand(InteractionHand.OFF_HAND);
        if (!mainHand.is(ModTags.Items.CAN_ASSASSINATE) && !offHand.is(ModTags.Items.CAN_ASSASSINATE)) {
            stealthFix$cachedTargetId = -1;
            return;
        }

        int currentTick = player.tickCount;
        if (currentTick != stealthFix$lastTick || stealthFix$lastLevel != mc.level) {
            stealthFix$lastTick = currentTick;
            stealthFix$lastLevel = mc.level;
            stealthFix$cachedTargetId = AssassinationHandler.canAssassinate(
                    player,
                    Optional.of(player.getUUID()),
                    player.getData(ModAttachments.ASSASSINATION_DATA).isAssassinating()
            );
        }

        if (stealthFix$cachedTargetId < 0) return;

        Font font = mc.font;
        Component key = ModKeyMappings.ASSASSINATE_KEY.getTranslatedKeyMessage();
        String keyStr = key.getString();
        String lang = mc.getLanguageManager().getSelected();
        if (!keyStr.equals(stealthFix$cachedKeyString) || !lang.equals(stealthFix$cachedLang)) {
            stealthFix$cachedKeyString = keyStr;
            stealthFix$cachedLang = lang;
            stealthFix$cachedText = Component.translatable(LangKeys.GUI_ASSASSINATE, key);
            stealthFix$cachedTextWidth = font.width(stealthFix$cachedText);
        }

        graphics.drawString(
                font,
                stealthFix$cachedText,
                (graphics.guiWidth() - stealthFix$cachedTextWidth) / 2,
                graphics.guiHeight() / 2 + 19,
                0xFFFFFF,
                true
        );
    }
}
