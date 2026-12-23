package com.chunkconnector;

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
import net.minecraftforge.event.BuildCreativeModeTabContentsEvent;
import net.minecraftforge.registries.DeferredRegister;
import net.minecraftforge.registries.RegistryObject;

import com.chunkconnector.item.ChunkLinkerItem;
import com.chunkconnector.item.ForgeChunkLinkerItem;
import com.chunkconnector.platform.Services;

public class ForgeRegistration {

    public static final DeferredRegister<Item> ITEMS =
            DeferredRegister.create(Registries.ITEM, ModInfo.MODID);

    public static final DeferredRegister<TicketType> TICKET_TYPES =
            DeferredRegister.create(Registries.TICKET_TYPE, ModInfo.MODID);

    public static final RegistryObject<TicketType> REGION_TICKET =
            TICKET_TYPES.register("region", () -> new TicketType(
                    TicketType.NO_TIMEOUT, TicketType.FLAG_LOADING | TicketType.FLAG_SIMULATION));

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

    // setId has to be said out loud here. From MC 1.21.5 an Item.Properties carries its own
    // registry key, and NeoForge's DeferredRegister.Items.registerItem fills it in from the name it
    // was given. Forge's DeferredRegister takes a plain Supplier and never sees the properties, so
    // the key is built and set by hand. Forgetting it is not a compile error - it fails at
    // registration, complaining the item has no id.
    public static final RegistryObject<ChunkLinkerItem> CHUNK_LINKER = ITEMS.register("chunk_linker",
            () -> new ForgeChunkLinkerItem(
                    new Item.Properties().stacksTo(1).attributes(REACH).setId(CHUNK_LINKER_KEY)));

    public static void register() {
        Services.REGION_TICKET.bind(REGION_TICKET::get);

        // NOT null, which is what NeoForge binds and what this branch used to pass.
        //
        // NeoForge patches SavedDataType's dataFixType nullable - their own note says they have no
        // update logic compatible with DFU. Forge's copy is plain vanilla: no @Nullable, no
        // three-argument constructor. Passing null there still COMPILES, and still works on a fresh
        // world, because DimensionDataStorage only dereferences it inside `if (Files.exists(path))`.
        // It throws the SECOND time the world is loaded, which is a fault no short test catches.
        //
        // SAVED_DATA_RANDOM_SEQUENCES is chosen because it has no fixes registered against it -
        // checked, not assumed: it, SAVED_DATA_FORCED_CHUNKS and SAVED_DATA_MAP_DATA have zero
        // mentions in DataFixers, where SAVED_DATA_SCOREBOARD has five. So DFU is handed a real
        // type and finds nothing to apply to our NBT, which is the behaviour null was standing in
        // for in the first place.
        Services.SAVED_DATA_FIX_TYPE.bind(() -> DataFixTypes.SAVED_DATA_RANDOM_SEQUENCES);
    }

    public static void addCreative(BuildCreativeModeTabContentsEvent event) {
        if (event.getTabKey() == CreativeModeTabs.TOOLS_AND_UTILITIES) {
            event.accept(CHUNK_LINKER.get());
        }
    }

    private ForgeRegistration() {
    }
}
