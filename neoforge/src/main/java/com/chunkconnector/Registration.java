package com.chunkconnector;

import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.TicketType;
import net.minecraft.world.entity.EquipmentSlotGroup;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.item.CreativeModeTabs;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.component.ItemAttributeModifiers;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.event.BuildCreativeModeTabContentsEvent;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredItem;
import net.neoforged.neoforge.registries.DeferredRegister;

import com.chunkconnector.item.ChunkLinkerItem;
import com.chunkconnector.item.NeoForgeChunkLinkerItem;
import com.chunkconnector.platform.Services;

public class Registration {
    public static final DeferredRegister.Items ITEMS = DeferredRegister.createItems(ModInfo.MODID);

    // TicketType became a REGISTRY OBJECT at 1.21.5, where it used to be something a mod made for
    // itself with `TicketType.create(name, comparator)`. It is now a record describing what a
    // ticket MEANS - how long it lasts, whether it survives a restart, and whether it contributes
    // to loading, to simulation, or to both - and it lives in a registry so the F3 chunk debug
    // screen can name it and so vanilla's ticket codec can write it down.
    //
    // The three arguments, each decided rather than copied:
    //
    //   NO_TIMEOUT, because RegionActivator decides when a region stands down, by measuring where
    //   players are. A timeout would expire tickets underneath that state machine, which would
    //   then believe it still held chunks it had quietly lost - and the symptom would be a region
    //   that reports ACTIVE while nothing in it runs.
    //
    //   No FLAG_PERSIST, because the activator re-derives every ticket from RegionStore on the
    //   first tick after load. Persisted tickets would be a SECOND copy of that truth, written by
    //   vanilla into its own save file, and the two would disagree the first time a world was
    //   opened with this mod absent and then put back. It also keeps the mod out of the ticket
    //   codec entirely: TicketStorage.packTickets only writes tickets whose type persists, so an
    //   unregistered or renamed type can never strand a save file.
    //
    //   FLAG_LOADING | FLAG_SIMULATION, which is NOT a claim that every region simulates. The
    //   flags declare what this type of ticket is ALLOWED to contribute to; the ticket's own level
    //   still decides what actually happens, and the inert phase works by holding a level that
    //   simulates nothing. See RegionActivator for why both phases share one type rather than
    //   splitting into a loading-only type and a loading-and-simulation one, which is the
    //   obvious-looking alternative.
    //
    // 1.21.10 REPLACED THE TicketUse ENUM WITH INT BIT FLAGS, and added two flags this type
    // deliberately does not set:
    //
    //   FLAG_KEEP_DIMENSION_ACTIVE would stop ServerLevel's `emptyTime` counter, which after 300
    //   empty ticks halts entity and block-entity ticking in a level holding no players. It is
    //   tempting, because a chunk loader that lets its own chunks go quiet sounds broken - but
    //   through 1.21.8 that gate read `!players.isEmpty() || hasForcedChunks()`, so region tickets
    //   never held a dimension awake there either. Setting it would make 1.21.10 behave
    //   differently from every branch below it, which is a feature decision rather than a port.
    //   Vanilla sets it on PLAYER_SIMULATION and FORCED only; /forceload is still the way to ask
    //   for that, and it still works alongside a region.
    //
    //   FLAG_CAN_EXPIRE_IF_UNLOADED only has meaning for a type with a timeout, and NO_TIMEOUT
    //   means this one is removed explicitly or not at all.
    private static final DeferredRegister<TicketType> TICKET_TYPES =
            DeferredRegister.create(Registries.TICKET_TYPE, ModInfo.MODID);

    public static final DeferredHolder<TicketType, TicketType> REGION_TICKET =
            TICKET_TYPES.register("region", () -> new TicketType(
                    TicketType.NO_TIMEOUT, TicketType.FLAG_LOADING | TicketType.FLAG_SIMULATION));

    // Four times the usual arm's length while the Connector is held.
    //
    // Marking out a region is a job done at the scale of chunks, not of blocks, and normal reach
    // is 4.5 - barely a quarter of a chunk. On flat ground that means walking onto nearly every
    // chunk you want to mark and finding a block close enough to click, which is most of the
    // effort of using the thing.
    //
    // 4x puts it at 18 blocks, and the number that matters is 16: standing on a chunk border, the
    // far edge of the next chunk over is exactly 16 away. At 3x (13.5) it was not quite reachable,
    // so marking a chunk still meant stepping into it. 18 clears a whole chunk's span with a
    // little to spare, which is the difference between pointing at a region and walking it.
    //
    // ADD_MULTIPLIED_TOTAL rather than a flat addition, so this is literally a quadrupling of
    // whatever the player's reach happens to be rather than a number that silently stops meaning
    // "four times" the moment anything else touches the attribute. The attribute is capped at 64,
    // so there is no danger of clamping here.
    //
    // This one modifier is enough for all three paths that matter, because each reads the same
    // attribute: the client's crosshair ray trace (GameRenderer.pick), the server's check on
    // right-click (ServerGamePacketListenerImpl) and its check on left-click
    // (ServerPlayerGameMode, which runs the break path that unlinking rides on). The attribute is
    // syncable, so the client agrees with the server about where the crosshair can land.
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

    // registerItem, NOT register, and the difference is not cosmetic.
    //
    // From 1.21.2 every Item carries its own registry id, set on the Properties before the item is
    // constructed. `registerItem` creates the Properties, calls `setId` on them with the name given
    // here, and hands them to this factory. The plain `register(name, supplier)` has no Properties
    // to stamp, so an item built with `new Item.Properties()` reaches registration without an id
    // and RegisterEvent throws `NullPointerException: Item id not set`, taking mod loading with it.
    //
    // So the factory must BUILD ON the properties it is handed rather than make its own. Writing
    // `props -> new ChunkLinkerItem(new Item.Properties()...)` compiles perfectly and fails exactly
    // the way the old code did.
    public static final DeferredItem<ChunkLinkerItem> CHUNK_LINKER = ITEMS.registerItem("chunk_linker",
            props -> new NeoForgeChunkLinkerItem(props.stacksTo(1).attributes(REACH)));

    public static void register(IEventBus modEventBus) {
        ITEMS.register(modEventBus);
        TICKET_TYPES.register(modEventBus);
        modEventBus.addListener(Registration::addCreative);
        // DeferredHolder is already a Supplier, so the shared code gets the holder itself rather
        // than a resolved value - it must not be resolved until the registry is frozen.
        Services.REGION_TICKET.bind(REGION_TICKET);
        // Deliberately null: NeoForge patches vanilla to accept it, and that is what the
        // three-argument SavedDataType constructors this branch used to call were passing.
        Services.SAVED_DATA_FIX_TYPE.bind(() -> null);
    }

    private static void addCreative(BuildCreativeModeTabContentsEvent event) {
        if (event.getTabKey() == CreativeModeTabs.TOOLS_AND_UTILITIES) {
            event.accept(CHUNK_LINKER.get());
        }
    }

    private Registration() {
    }
}
