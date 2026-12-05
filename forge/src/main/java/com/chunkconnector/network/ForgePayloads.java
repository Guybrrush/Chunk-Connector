package com.chunkconnector.network;

import java.util.function.Consumer;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.network.Channel;
import net.minecraftforge.network.ChannelBuilder;
import net.minecraftforge.network.NetworkProtocol;

import com.chunkconnector.ModInfo;
import com.chunkconnector.admin.AdminService;

// Every payload this mod sends, registered in one place - Forge's way of saying what Payloads says
// on NeoForge.
//
// THE PAYLOAD RECORDS THEMSELVES ARE UNCHANGED. CustomPacketPayload and StreamCodec are vanilla, so
// RegionSyncPayload and the rest live in common/ and are shared verbatim. Only registration
// differs, and registration was always per-loader.
//
// Forge has no PayloadRegistrar and no RegisterPayloadHandlersEvent. It has a channel, built once
// and eagerly, with protocol and direction stated in the builder rather than in the method name:
// clientbound() and serverbound() replace playToClient() and playToServer().
//
// THE CHAIN HAS TO END ON A FLOW. build() comes from ChannelBuildable, which PayloadFlow implements
// and PayloadProtocol does not, so the consumer forms - clientbound(flow -> ...) - hand back a
// protocol with nothing to build. Using the no-argument forms keeps a flow in hand all the way
// down. The built channel is held as Channel<CustomPacketPayload> because PayloadChannel itself is
// package-private; the public supertype is the only name for it from outside.
//
// THE CODEC ADAPTER is the one genuine friction. NetworkProtocol.PLAY is typed to
// RegistryFriendlyByteBuf, and add() wants a StreamCodec over exactly that buffer. The shared
// codecs are declared over FriendlyByteBuf, which NeoForge accepts because its registrar takes
// `StreamCodec<? super RegistryFriendlyByteBuf, T>`; Java generics are invariant, so Forge does
// not. Narrowing is sound - a RegistryFriendlyByteBuf IS a FriendlyByteBuf, so the shared encode
// and decode are handed exactly what they already expect - and doing it here keeps common/ from
// having to know which loader is stricter about its buffer types.
public final class ForgePayloads {

    public static Consumer<RegionSyncPayload> onRegionSync = payload -> {
    };
    public static Consumer<ChunkDebugPayload> onChunkDebug = payload -> {
    };
    public static Consumer<AdminDataPayload> onAdminData = payload -> {
    };

    private static <T extends CustomPacketPayload> StreamCodec<RegistryFriendlyByteBuf, T> narrow(
            StreamCodec<FriendlyByteBuf, T> codec) {
        return StreamCodec.of(codec::encode, codec::decode);
    }

    private static final Channel<CustomPacketPayload> CHANNEL = ChannelBuilder
            .named(ResourceLocation.fromNamespaceAndPath(ModInfo.MODID, "main"))
            .networkProtocolVersion(1)
            .payloadChannel()
            .protocol(NetworkProtocol.PLAY)
            .clientbound()
            .add(RegionSyncPayload.TYPE, narrow(RegionSyncPayload.STREAM_CODEC),
                    (payload, context) -> context.enqueueWork(() -> onRegionSync.accept(payload)))
            .add(ChunkDebugPayload.TYPE, narrow(ChunkDebugPayload.STREAM_CODEC),
                    (payload, context) -> context.enqueueWork(() -> onChunkDebug.accept(payload)))
            .add(AdminDataPayload.TYPE, narrow(AdminDataPayload.STREAM_CODEC),
                    (payload, context) -> context.enqueueWork(() -> onAdminData.accept(payload)))
            .serverbound()
            // The only payload travelling upward. Handled directly rather than through an injected
            // Consumer: AdminService is server-side code, which a client is free to load and never
            // call, so there is no dist boundary to keep here.
            .add(AdminActionPayload.TYPE, narrow(AdminActionPayload.STREAM_CODEC),
                    (payload, context) -> context.enqueueWork(() -> {
                        ServerPlayer player = context.getSender();
                        if (player != null) {
                            AdminService.handle(player, payload);
                        }
                    }))
            .build();

    public static Channel<CustomPacketPayload> channel() {
        return CHANNEL;
    }

    private ForgePayloads() {
    }
}
