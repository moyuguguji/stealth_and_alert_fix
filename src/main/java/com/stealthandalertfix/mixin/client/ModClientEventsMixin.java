package com.stealthandalertfix.mixin.client;

import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.InputEvent;
import net.neoforged.neoforge.client.event.RenderNameTagEvent;
import net.rev.stealthandalert.attachment.ModAttachments;
import net.rev.stealthandalert.client.key.ModKeyMappings;
import net.rev.stealthandalert.datagen.LangKeys;
import net.rev.stealthandalert.event.ModClientEvents;
import net.rev.stealthandalert.network.C2SCrawlPacket;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.Locale;

/**
 * 1. Fixes crawl keybind to work via KeyMapping#consumeClick() (supports mouse buttons and modifiers).
 * 2. Always resets bossbarShown in ClientTickEvent.Pre even when a screen is open.
 * 3. Formats float debug awareness with "%.1f" before passing to Component.translatable (Minecraft only supports %s).
 */
@Mixin(ModClientEvents.class)
public abstract class ModClientEventsMixin {
    @Inject(method = "onKeyInput", at = @At("HEAD"), cancellable = true)
    private static void disableRawKeyboardOnlyCrawl(InputEvent.Key event, CallbackInfo ci) {
        ci.cancel();
    }

    @Inject(method = "onClientTick", at = @At("HEAD"))
    private static void handleCrawlKeyAndResetBossBar(ClientTickEvent.Pre event, CallbackInfo ci) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.screen != null) {
            ModClientEvents.bossbarShown = false;
            return;
        }
        if (mc.player != null && mc.player.connection != null) {
            while (ModKeyMappings.CRAWL_KEY.consumeClick()) {
                if (!mc.player.getData(ModAttachments.ASSASSINATION_DATA.get()).isAssassinating()) {
                    boolean crawling = mc.player.getData(ModAttachments.CRAWL_DATA).isCrawling();
                    mc.player.connection.send(new C2SCrawlPacket(!crawling));
                }
            }
        }
    }

    @Redirect(
            method = "onRenderNameTag",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/network/chat/Component;translatable(Ljava/lang/String;[Ljava/lang/Object;)Lnet/minecraft/network/chat/MutableComponent;"
            )
    )
    private static MutableComponent formatDebugTranslatableArgs(String key, Object[] args) {
        if (LangKeys.DEBUG_TARGET_ALERT_LEVEL.equals(key) && args.length == 1 && args[0] instanceof Float f) {
            return Component.translatable(key, String.format(Locale.ROOT, "%.1f", f));
        }
        return Component.translatable(key, args);
    }
}
