package com.phonemod;

import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.fabricmc.loader.api.FabricLoader;

/** Runs on client and server. Server side only matters for same-server Simple Voice Chat calls. */
public class PhoneMod implements ModInitializer {
    @Override public void onInitialize() {
        PayloadTypeRegistry.serverboundPlay().register(SvcCallPayload.TYPE, SvcCallPayload.CODEC);
        // Only advertise the receiver when SVC is present: clients use ClientPlayNetworking.canSend() to detect "this server supports SVC calls".
        if (FabricLoader.getInstance().isModLoaded("voicechat")) {
            ServerPlayNetworking.registerGlobalReceiver(SvcCallPayload.TYPE,
                    (payload, ctx) -> ctx.server().execute(() -> PhoneVoicechatPlugin.handle(ctx.player().getUUID(), payload)));
            ServerPlayConnectionEvents.DISCONNECT.register((handler, server) ->
                    PhoneVoicechatPlugin.handle(handler.getPlayer().getUUID(), new SvcCallPayload(handler.getPlayer().getUUID(), false)));
        }
    }
}
