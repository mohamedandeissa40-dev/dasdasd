package com.phonemod;

import java.util.UUID;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

/** Client -> server: "put me in a private Simple Voice Chat call with peer" (join=true) or leave (join=false). */
public record SvcCallPayload(UUID peer, boolean join) implements CustomPacketPayload {
    public static final Type<SvcCallPayload> TYPE = new Type<>(Identifier.fromNamespaceAndPath("phonemod", "svc_call"));
    public static final StreamCodec<RegistryFriendlyByteBuf, SvcCallPayload> CODEC = StreamCodec.of(
            (buf, p) -> { buf.writeUUID(p.peer()); buf.writeBoolean(p.join()); },
            buf -> new SvcCallPayload(buf.readUUID(), buf.readBoolean()));

    @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
}
