package com.chunkconnector;

import java.util.function.Consumer;
import java.util.function.Supplier;

// The config VALUES the shared code reads, with no mention of how they are stored.
//
// Each loader has its own config system and they are not alike: NeoForge and Forge build a spec
// object, Fabric has no config system at all and leaves a mod to write its own file. So the shared
// code cannot hold the real values. It holds an accessor per value instead, and the loader module
// binds each one to whatever it actually reads from.
//
// The accessors keep get(), set() and save() on purpose. Those are exactly the three calls the
// commands and the region code already made against NeoForge's ModConfigSpec values, so moving the
// values behind this seam changed no call site - which is what made the move verifiable rather
// than a rewrite.
//
// An unbound value returns its documented default rather than throwing, because a config read
// happens deep inside the tick loop and an exception there would take the server down over a
// wiring mistake. It complains once so the mistake is still visible.
public final class Config {

    // Who may create and remove regions.
    //
    // Note the deliberately missing combination: "players may create, only operators may remove".
    // That state is unreachable on purpose - it leaves players able to make mistakes they cannot
    // undo, which fills the world with junk regions and turns every cleanup into an admin ticket.
    // Either players manage their own regions or the whole feature is operator-managed.
    public enum AccessMode {
        // Anyone may create, and anyone may remove anyone's.
        EVERYONE("anyone creates, anyone removes"),
        // Anyone may create; only the owner (or an operator) may remove. The sensible default.
        OWNER("anyone creates, only the owner or an operator removes"),
        // Operators only, for both. For curated servers that want regions around their own public
        // builds without players making their own.
        OPS_ONLY("operators only, for both");

        private final String summary;

        AccessMode(String summary) {
            this.summary = summary;
        }

        // Used for both the config file comment and what /ckc access prints, so the explanation a
        // server owner reads in the file is the one the command gives them.
        public String summary() {
            return summary;
        }
    }

    public static final class Value<T> {
        private final String name;
        private final T fallback;
        private Supplier<T> getter;
        private Consumer<T> setter;
        private Runnable saver;
        private boolean complained;

        private Value(String name, T fallback) {
            this.name = name;
            this.fallback = fallback;
        }

        public void bind(Supplier<T> getter, Consumer<T> setter, Runnable saver) {
            this.getter = getter;
            this.setter = setter;
            this.saver = saver;
        }

        public T get() {
            if (getter == null) {
                complain();
                return fallback;
            }
            return getter.get();
        }

        public void set(T value) {
            if (setter == null) {
                complain();
                return;
            }
            setter.accept(value);
        }

        public void save() {
            if (saver == null) {
                complain();
                return;
            }
            saver.run();
        }

        private void complain() {
            if (complained) {
                return;
            }
            complained = true;
            ModInfo.LOGGER.error("Config.{} was never bound - this loader module did not wire up "
                    + "its config, so the built-in default of {} is being used", name, fallback);
        }
    }

    // The defaults here must match the ones the loader modules declare. They are only reached when
    // a module failed to bind, but a value that silently disagreed with the config file would be
    // worse than the error above.
    public static final Value<AccessMode> ACCESS_MODE = new Value<>("ACCESS_MODE", AccessMode.OWNER);
    public static final Value<Boolean> REGIONS_ENABLED = new Value<>("REGIONS_ENABLED", true);
    public static final Value<Integer> MAX_REGION_SIZE = new Value<>("MAX_REGION_SIZE", 32);
    public static final Value<Integer> MAX_CHUNKS_PER_PLAYER = new Value<>("MAX_CHUNKS_PER_PLAYER", -1);
    public static final Value<Integer> PRELOAD_MARGIN = new Value<>("PRELOAD_MARGIN", 4);

    private Config() {
    }
}
