package com.stealthandalertfix.mixin.client;

import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.Items;
import net.rev.stealthandalert.client.gui.overlay.MarkOverlay;
import net.rev.stealthandalert.client.key.ModKeyMappings;
import net.rev.stealthandalert.client.renderer.ClientMarkManager;
import net.rev.stealthandalert.config.ClientConfigs;
import net.rev.stealthandalert.datagen.LangKeys;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Caches ClientMarkManager.canSeeAny(player) long-range raycast per game tick (20Hz)
 * instead of every render frame (144-240Hz), and caches translated prompt Components & width.
 */
@Mixin(MarkOverlay.class)
public abstract class MarkOverlayMixin {
    @Unique
    private static int stealthFix$lastTick = Integer.MIN_VALUE;
    @Unique
    private static Object stealthFix$lastLevel = null;
    @Unique
    private static int stealthFix$cachedResult = -1;
    @Unique
    private static String stealthFix$cachedKeyString = "";
    @Unique
    private static String stealthFix$cachedLang = "";
    @Unique
    private static Component stealthFix$cachedMarkText = Component.empty();
    @Unique
    private static Component stealthFix$cachedUnmarkText = Component.empty();
    @Unique
    private static int stealthFix$cachedMaxWidth = 0;

    @Inject(method = "render", at = @At("HEAD"), cancellable = true)
    private static void cachedMarkOverlayRender(GuiGraphics graphics, DeltaTracker deltaTracker, CallbackInfo ci) {
        ci.cancel();
        if (!ClientConfigs.SPYGLASS_MARK.enable.get()) return;
        Minecraft mc = Minecraft.getInstance();
        if (mc.options.hideGui) return;
        LocalPlayer player = mc.player;
        if (player == null || player.isSpectator() || !player.isUsingItem() || !player.getUseItem().is(Items.SPYGLASS)) {
            stealthFix$cachedResult = -1;
            return;
        }

        int currentTick = player.tickCount;
        if (currentTick != stealthFix$lastTick || stealthFix$lastLevel != mc.level) {
            stealthFix$lastTick = currentTick;
            stealthFix$lastLevel = mc.level;
            stealthFix$cachedResult = ClientMarkManager.canSeeAny(player);
        }

        if (stealthFix$cachedResult == -1) return;

        Font font = mc.font;
        Component key = ModKeyMappings.MARK_KEY.getTranslatedKeyMessage();
        String keyStr = key.getString();
        String lang = mc.getLanguageManager().getSelected();
        if (!keyStr.equals(stealthFix$cachedKeyString) || !lang.equals(stealthFix$cachedLang)) {
            stealthFix$cachedKeyString = keyStr;
            stealthFix$cachedLang = lang;
            stealthFix$cachedMarkText = Component.translatable(LangKeys.GUI_MARK, key);
            stealthFix$cachedUnmarkText = Component.translatable(LangKeys.GUI_UNMARK, key);
            stealthFix$cachedMaxWidth = Math.max(font.width(stealthFix$cachedMarkText), font.width(stealthFix$cachedUnmarkText));
        }

        Component text = stealthFix$cachedResult == 0 ? stealthFix$cachedMarkText : stealthFix$cachedUnmarkText;
        graphics.drawString(
                font,
                text,
                (graphics.guiWidth() - stealthFix$cachedMaxWidth) / 2 - stealthFix$cachedMaxWidth,
                graphics.guiHeight() / 2 - font.lineHeight / 2,
                0xFFFFFF,
                true
        );
    }
}
