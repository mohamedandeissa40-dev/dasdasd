package com.phonemod;

import com.mojang.blaze3d.platform.InputConstants;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
import net.minecraft.client.KeyMapping;

public class PhoneClient implements ClientModInitializer {
    private static KeyMapping open, mute, answer;

    @Override public void onInitializeClient() {
        Phone.load();
        open = KeyMappingHelper.registerKeyMapping(new KeyMapping("key.phonemod.open", InputConstants.Type.KEYBOARD, InputConstants.KEY_P, KeyMapping.Category.MISC));
        mute = KeyMappingHelper.registerKeyMapping(new KeyMapping("key.phonemod.mute", InputConstants.Type.KEYBOARD, InputConstants.KEY_M, KeyMapping.Category.MISC));
        answer = KeyMappingHelper.registerKeyMapping(new KeyMapping("key.phonemod.answer", InputConstants.Type.KEYBOARD, InputConstants.KEY_H, KeyMapping.Category.MISC));
        Hud.register();
        ClientTickEvents.END_CLIENT_TICK.register(mc -> {
            Phone.tick(mc);
            if (mc.level == null) return;
            while (open.consumeClick()) if (mc.gui.screen() == null) mc.gui.setScreen(new PhoneScreen());
            while (mute.consumeClick()) if (mc.gui.screen() == null) Calls.toggleMute();
            while (answer.consumeClick()) if (mc.gui.screen() == null) {
                if (Calls.ringing()) Calls.accept(); else if (Capture.video != null) Capture.stopVideo(); else if (Calls.cur != null) Calls.hangUp();
            }
        });
    }
}
