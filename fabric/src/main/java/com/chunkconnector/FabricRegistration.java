package com.chunkconnector;

import net.fabricmc.fabric.api.itemgroup.v1.ItemGroupEvents;

import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.TicketType;
import net.minecraft.util.datafix.DataFixTypes;
import net.minecraft.world.entity.EquipmentSlotGroup;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.item.CreativeModeTabs;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.component.ItemAttributeModifiers;

import com.chunkconnector.item.ChunkLinkerItem;
import com.chunkconnector.platform.Services;

/**
 * Fabric registers straight into the vanilla registries - no DeferredRegister, no registry event.
 *
 * <p>That is the whole difference. Fabric's loader calls {@code onInitialize} while the built-in
 * registries are still unfrozen, so {@link Registry#register} is simply called, in order, from
 * {@link #register()}. There is nothing deferred to go wrong and nothing to bind a bus to.
 *
 * <p>{@code setId} still has to be said out loud, same as on Forge: from MC 1.21.5 an
 * {@code Item.Properties} carries its own registry key, and only NeoForge's registerItem helper
 * fills it in for you. Plain vanilla registration never sees the properties.
 *
 * <p>There is no {@code ForgeChunkLinkerItem} equivalent here. The wand's behaviour is
 * {@code ChunkLinkerItem.useOnChunk}, a static method shared by every loader; the Forge family
 * needs a subclass only because it reaches that method through {@code onItemUseFirst}, which is a
 * Forge extension to {@code Item}. Fabric reaches it from UseBlockCallback instead, so the plain
 * common class is registered unchanged.
 */
public final class FabricRegistration {

    private static final ItemAttributeModifiers REACH = ItemAttributeModifiers.builder()
            .add(Attributes.BLOCK_INTERACTION_RANGE,
                    new AttributeModifier(
                            ResourceLocation.fromNamespaceAndPath(ModInfo.MODID, "chunk_linker_reach"),
                            3.0, AttributeModifier.Operation.ADD_MULTIPLIED_TOTAL),
                    // MAINHAND only. BLOCK_INTERACTION_RANGE is a player attribute, not a
                    // per-item one, so a modifier granted from either hand raises the reach
                    // the player gets with whatever the OTHER hand holds: with the linker in
                    // the off hand, a pickaxe or a stack of blocks in the main hand reached 18
                    // blocks too, which is a plain exploit. The outline curtain and the
                    // crosshair readout still treat the item as active in either hand, since
                    // each checks the hands itself instead of reading this attribute.
                    EquipmentSlotGroup.MAINHAND)
            .build();

    private static final ResourceKey<Item> CHUNK_LINKER_KEY = ResourceKey.create(Registries.ITEM,
            ResourceLocation.fromNamespaceAndPath(ModInfo.MODID, "chunk_linker"));

    private static final ResourceKey<TicketType> REGION_TICKET_KEY =
            ResourceKey.create(Registries.TICKET_TYPE,
                    ResourceLocation.fromNamespaceAndPath(ModInfo.MODID, "region"));

    public static final ChunkLinkerItem CHUNK_LINKER = new ChunkLinkerItem(
            new Item.Properties().stacksTo(1).attributes(REACH).setId(CHUNK_LINKER_KEY));

    public static final TicketType REGION_TICKET = new TicketType(
            TicketType.NO_TIMEOUT, TicketType.FLAG_LOADING | TicketType.FLAG_SIMULATION);

    public static void register() {
        Registry.register(BuiltInRegistries.ITEM, CHUNK_LINKER_KEY, CHUNK_LINKER);
        Registry.register(BuiltInRegistries.TICKET_TYPE, REGION_TICKET_KEY, REGION_TICKET);

        Services.REGION_TICKET.bind(() -> REGION_TICKET);

        // NOT null, unlike the NeoForge module. NeoForge patches SavedDataType to accept a null
        // dataFixType; vanilla's copy, which is what Fabric sees, does not. Passing null compiles
        // and works on a fresh world and throws the SECOND time the world is loaded, because
        // DimensionDataStorage only dereferences the type when the file already exists.
        // SAVED_DATA_RANDOM_SEQUENCES is chosen because DataFixers registers no fixes against it,
        // so DFU gets a real type and nothing to apply with it.
        Services.SAVED_DATA_FIX_TYPE.bind(() -> DataFixTypes.SAVED_DATA_RANDOM_SEQUENCES);

        ItemGroupEvents.modifyEntriesEvent(CreativeModeTabs.TOOLS_AND_UTILITIES)
                .register(entries -> entries.accept(CHUNK_LINKER));
    }

    private FabricRegistration() {
    }
}
