package com.stealthandalertfix.mixin.client;

import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.rev.stealthandalert.config.ClientConfigs;
import net.rev.stealthandalert.screen.custom.EditHudsScreen;
import org.spongepowered.asm.mixin.Mixin;

/**
 * Ensures HUD position/scale changes are persisted to disk even if the user closes EditHudsScreen
 * via ESC while dragging.
 */
@Mixin(EditHudsScreen.class)
public abstract class EditHudsScreenMixin extends Screen {
    protected EditHudsScreenMixin(Component title) {
        super(title);
    }

    @Override
    public void onClose() {
        ClientConfigs.VISIBILITY_INDICATOR.x.save();
        ClientConfigs.VISIBILITY_INDICATOR.y.save();
        ClientConfigs.VISIBILITY_INDICATOR.scale.save();
        ClientConfigs.SOUND_WAVE_INDICATOR.x.save();
        ClientConfigs.SOUND_WAVE_INDICATOR.y.save();
        ClientConfigs.SOUND_WAVE_INDICATOR.scale.save();
        super.onClose();
    }
}
