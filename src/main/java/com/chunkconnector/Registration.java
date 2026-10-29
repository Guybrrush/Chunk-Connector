package com.chunkconnector;

import net.minecraft.world.item.CreativeModeTabs;
import net.minecraft.world.item.Item;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.event.BuildCreativeModeTabContentsEvent;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredRegister;

import com.chunkconnector.item.ChunkLinkerItem;

public class Registration {
    public static final DeferredRegister.Items ITEMS = DeferredRegister.createItems(ChunkConnector.MODID);

    public static final DeferredHolder<Item, Item> CHUNK_LINKER = ITEMS.register("chunk_linker",
            () -> new ChunkLinkerItem(new Item.Properties().stacksTo(1)));

    public static void register(IEventBus modEventBus) {
        ITEMS.register(modEventBus);
        modEventBus.addListener(Registration::addCreative);
    }

    private static void addCreative(BuildCreativeModeTabContentsEvent event) {
        if (event.getTabKey() == CreativeModeTabs.TOOLS_AND_UTILITIES) {
            event.accept(CHUNK_LINKER.get());
        }
    }

    private Registration() {
    }
}
