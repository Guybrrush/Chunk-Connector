package com.chunkconnector.platform;

import java.util.function.Supplier;

import com.chunkconnector.ModInfo;
import com.chunkconnector.debug.ChunkDebugTracker;
import com.chunkconnector.region.RegionActivator;

import net.minecraft.server.level.TicketType;
import net.minecraft.util.datafix.DataFixTypes;

// The shared singletons, and the one registry object the shared code needs a loader to create.
//
// The activator and the debug tracker used to be owned by the loader's event class, which meant
// shared code had to call into that class to reach them. Ownership lives here instead so the
// dependency runs the right way: common owns the state, and a loader module only drives it.
//
// The ticket type cannot be owned here. It is a registry object, and registering anything is a
// loader's job - NeoForge has DeferredRegister, Fabric registers straight into the vanilla
// registry. So the loader creates it and binds it, and the shared activator asks for it by the
// same `get()` call it always used.
public final class Services {

    // One activator serves every dimension, keeping its state split by level internally.
    private static final RegionActivator ACTIVATOR = new RegionActivator();

    private static final ChunkDebugTracker DEBUG = new ChunkDebugTracker();

    public static RegionActivator activator() {
        return ACTIVATOR;
    }

    public static ChunkDebugTracker debugTracker() {
        return DEBUG;
    }

    public static final class Bound<T> {
        private Supplier<T> supplier;
        private final String what;

        private Bound(String what) {
            this.what = what;
        }

        public void bind(Supplier<T> impl) {
            supplier = impl;
        }

        public T get() {
            if (supplier == null) {
                // A null ticket type would surface as chunks quietly never being held, which looks
                // exactly like the bug this mod exists to fix. Name the real cause instead.
                ModInfo.LOGGER.error("{} was never bound - this loader module did not register it",
                        what);
                return null;
            }
            return supplier.get();
        }
    }

    // NO REGION_TICKET SEAM ON THIS BRANCH. Before 1.21.5 TicketType.create is plain vanilla, so
    // there is nothing loader-specific to bind - see the note in RegionActivator, which now
    // declares the type itself.

    // The datafix type for the region store, which is a loader difference and not a choice.
    //
    // NeoForge patches vanilla so that SavedDataType's dataFixType may be null - its own comment
    // says "we do not have update logic compatible with DFU, several downstream patches from this
    // record are made to support a nullable type" - and adds three-argument constructors that pass
    // null. Vanilla has only the four-argument form, and DimensionDataStorage dereferences the
    // value when it loads an existing file. So on Forge and Fabric a null would work on a fresh
    // world and throw on the SECOND load, which is a fault that survives any short test.
    //
    // NeoForge therefore binds null deliberately. A loader that never binds at all is a different
    // state and still complains.
    public static final Bound<DataFixTypes> SAVED_DATA_FIX_TYPE =
            new Bound<>("Services.SAVED_DATA_FIX_TYPE");

    private Services() {
    }
}
