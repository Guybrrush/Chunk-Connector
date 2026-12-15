# How it works

The README says what the mod does. This says how, and why the awkward parts are the shape they
are. The code carries the detail; this is the map to it.

## The thing being fixed

Minecraft has more than one "loaded" state. A chunk can hold its blocks and block entities while
ticking none of them, and the levels are set per chunk, independently. So a machine's halves can
genuinely be in different states at the same moment — one running, one frozen — and the running
half carries on against a counterpart that never moves. Nothing re-syncs afterwards.

This is a property of chunk loading, not of any one mod. It shows up wherever a build spans a
border and relies on its parts keeping step.

## Ticket levels

Everything rests on two chunk ticket distances. `DistanceManager` computes a ticket's level as
`ChunkLevel.byStatus(FullChunkStatus.FULL) - distance`, and the constants are FULL=33,
BLOCK_TICKING=32, ENTITY_TICKING=31:

| distance | level | state |
| --- | --- | --- |
| 0 | 33 | `FULL` — loaded, ticks **nothing** |
| 2 | 31 | `ENTITY_TICKING` — block entities and entities both tick |

That first state is the valuable one. Vanilla already has a first-class "loaded but completely
inert" chunk — in fact it is the very state that causes the bug when a machine straddles it — so
rather than inventing tick suppression, which would mean mixing into tick loops where performance
mods live, the mod borrows it deliberately.

A region is held at distance 0 until every chunk is present, then promoted to distance 2 in one
tick. Release works the same way in reverse.

**Getting the distance wrong is the trap.** A distance-0 ticket alone loads the chunks and leaves
them inert forever — reproducing exactly the bug the mod exists to prevent, while looking like it
was working.

## Why the promotion is atomic

Three vanilla facts, all of which have to hold:

1. **Ticket changes only queue.** Removing the inert tickets and adding the ticking ones in the
   same tick nets out to one level change per chunk; the intermediate is never observed.
2. **`runAllUpdates` resolves the whole queue in one synchronous pass** — `tickingTicketsTracker`
   first, then `ticketTracker.runDistanceUpdates(Integer.MAX_VALUE)`, an unbounded budget — and
   `ServerChunkCache.tick` runs it before it ticks anything.
3. **The level is the only gate.** Block entity tickers are registered when a chunk reaches FULL,
   during warming, so by promotion time every member is registered and waiting on
   `ServerLevel.shouldTickBlocksAt`, a synchronous read of the tracker from (2). No per-chunk
   future stands between a member and its first tick.

So the two `applyTickets` calls must stay in the same tick, and moving the work to
`ServerTickEvent.Pre` is not equivalent — `Post` guarantees no level has ticked between the
queueing and the apply.

What "all at once" does **not** mean: within a tick, scheduled block ticks run before the chunk
source updates levels and block entities run after, so on the promotion tick block entities and
entities begin and scheduled block ticks begin one tick later. Random ticks and spawning wait on a
per-chunk future and may also be a tick behind. All three offsets apply to every member equally,
so nothing inside a region is ever out of step with anything else inside it.

## The ticking border

Ticket levels **propagate**. `ChunkTracker` spreads a level to all eight neighbours at level+1 and
outward — it is how one `PLAYER` ticket becomes a whole simulation-distance disc. So a member at
level 31 unavoidably leaves:

| | level | state |
| --- | --- | --- |
| member | 31 | entity ticking |
| one chunk out | 32 | `BLOCK_TICKING` — block entities there **do** tick |
| two chunks out | 33 | loaded, inert |

There is no opting out: propagation takes the minimum of what reaches a chunk, so no ticket can
push a neighbour's level back up. The consequence players meet is that **unlinking a chunk that
still borders the region does not stop it ticking**, which reads exactly like the mod ignoring the
edit — so `RegionEditor` says so when it happens.

Dropping to distance 1 would buy a clean inert border at the cost of members never entity ticking.
Scheduled block ticks would survive that, but every Create contraption in motion is an entity, so
moving machines would freeze. A border that ticks is the cheaper compromise.

## Per-dimension state

`RegionStore` is per-level `SavedData` and `RegionActivator.tick` runs once per level per tick, so
activator state is split by dimension. A flat map keyed by region id cannot tell "this region was
deleted" from "this region belongs to a level I am not looking at", and the housekeeping pass would
drop every other dimension's state every tick — leaving regions loaded forever and ticking never.

## The one real gap

A region can never be dormant underneath a player; `anyPlayerNear` measures zero for someone
standing in it. The exposed state is **warming**, and there are three ways to be inside a region
while it warms:

- **Logging in or teleporting in.** The player's own ticket is already there when the region first
  evaluates, and tickets take the minimum, so members near them tick while the far ones are inert.
- **Editing it.** `RegionEditor` calls `forget()` first, releasing the tickets, so every extension
  of a live region re-warms it with the player inside. This costs exactly one tick, and is the
  price of treating an edit as an atomic restart.

Walking in cannot do it — that is what `PRELOAD_MARGIN` buys. A region wakes
`simulationDistance + margin` chunks out and finishes warming long before a player's own tickets
reach a member. `preloadMarginChunks` is therefore not a performance knob; shrink it and the ragged
start returns.

In testing, the login path did not produce a measurable stagger — on login the player's own chunks
are loading at the same time as the region's, so neither end gets a usable head start. The window
would widen with a slower disk or a larger region.

## Known interaction: invisible Create contraptions

A Mechanical Piston contraption is sometimes invisible — fully functional, fully colliding, just
not drawn. F3+A has no effect. Relogging beside it restores it, as does leaving and re-entering
render distance.

**It reproduces with Create alone**, with this mod uninstalled and no chunk loader of any kind, at
render distance 5 and simulation distance 5. So nothing here causes it and nothing here can fix it.

**The trigger is the contraption leaving render distance while moving, and being looked at again**
— which matches [Create #10660](https://github.com/Creators-of-Create/Create/issues/10660):

> The train renders correctly if it is already inside my render distance at the moment I join the
> server. The problem only occurs when the train enters my render distance while I am already
> connected and playing.

Which is why relogging beside the machine fixes it and relogging away from it does not.

The movement needed can be tiny — a few blocks of flight — and that is not evidence against the
above. Render distance is a radius, and what matters is the machine crossing it, not how far the
player travels. Park yourself so the machine sits near the edge of view and a couple of steps is
enough to take it out and back.

Note also that what the player *sees* and what the server *processes* part company here: the
client stops drawing a chunk on its own render radius while the chunk carries on ticking. The
contraption keeps moving through the whole window.

What else has held: the piston was in motion every time, vertically, and is configured to place
only when its anchor is destroyed, so it is permanently a contraption entity and never becomes
world blocks. Raising simulation distance from 5 to 12 did not visibly change how often it
happened, though that was a handful of attempts rather than a measured rate.

**It still happens with `/flywheel backend off`**, so this is not Flywheel instancing or its
culling — it reproduces on the vanilla entity render path too. That is the same result the upstream
reporter got from the same test, which is the best evidence so far that these are one fault rather
than two with matching symptoms.

Testing stack: Create 6.0.10, Flywheel 1.0.6, Minecraft 1.21.1, NeoForge 21.1.248.

## Where things live

Paths below are inside `common/src/main/java/com/chunkconnector/` unless noted; see the
multiloader layout section for what lives in a loader module instead.

| | |
| --- | --- |
| `region/RegionActivator` | the state machine and the ticket work — the heart of it |
| `region/RegionStore` | per-dimension persistence; regions structurally cannot span dimensions |
| `region/RegionEditor` | every rule about who may edit what, in one place |
| `debug/ChunkDebugTracker` | reads chunk state from the chunk map, independently of what the mod believes |
| `admin/AdminService` | server half of the panel; re-checks permission on every action |
| `client/` | highlight, readout, chunk map, admin screen |

## The multiloader layout

This branch builds one jar per mod loader from one source tree. The directories are:

| | |
| --- | --- |
| `common/` | everything that is not loader-specific — no build file, no jar, no toolchain of its own |
| `neoforge/` | the NeoForge entry point, event wiring, registration, config, payload registration, renderer |
| `forge/`, `fabric/` | the same for those loaders, where the version has them |

A loader module does not *depend* on `common`; it adds `../common/src/main/java` as an extra source
directory and compiles those files itself. That is not a style preference. Forge builds with
ForgeGradle, Fabric with Loom and NeoForge with ModDevGradle, and each remaps Minecraft its own
way, so a `common` jar for the others to depend on would have to be remapped three different ways.
Shared *source* has nothing to remap.

The price is that `common` cannot be compiled on its own. A mistake in it surfaces as a failure in
whichever loader module compiles first, not in `common`.

### The four seams

`common` needs exactly four things from a loader, and each one was shaped so that moving behind it
changed no call site — which is what let the split be verified rather than merely reviewed.

| | |
| --- | --- |
| `ModInfo` | the mod id and the logger, so shared code never reaches into a loader class |
| `Config` | an accessor per value keeping `get()`, `set()` and `save()`; the loader binds each to its own config system |
| `Services` | owns the activator and the debug tracker, and holds the region `TicketType` the loader registers |
| `Net` | `toPlayer` and `toServer`, bound separately |

**`Net` is split by dist on purpose.** On NeoForge the upward send lives on
`ClientPacketDistributor`, a client-only class. One implementation covering both directions would
name it, and naming it is enough to kill a dedicated server. So the downward half binds from the
common entry point and the upward half from the client one. An unbound upward sender on a server is
correct, not a mistake.

An unbound config value returns its documented default and complains once, rather than throwing —
a config read happens inside the tick loop and an exception there would take the server down over a
wiring mistake. The defaults in `Config` must therefore agree with the ones each loader declares;
two of the five were wrong when first written and were caught by reading the loader's own
`defineInRange` calls rather than by trusting the guess.

### Loader-free is not something an import scan can tell you

`common/` was declared loader-free because it contained no `net.neoforged` import. That was wrong,
and compiling it against the other two loaders' Minecraft is what proved it wrong. Three
dependencies on NeoForge were hiding in code that names no loader class at all:

| | |
| --- | --- |
| widened access | `ChunkMap.getVisibleChunkIfPresent` is public on NeoForge, protected in vanilla |
| an added overload | `SavedDataType`'s three-argument form is NeoForge's, not vanilla's |
| an extension method | `Item.onItemUseFirst` is Forge-family only; vanilla `Item` has nothing like it |

Each is a call to something that looks like plain Minecraft and happens to be reachable only on the
loader the code was written against. No amount of grepping finds them.

**So the first step on any new loader module is to compile `common/` against that loader's Minecraft
with no loader sources present at all.** It needs no ported code, it runs in one task, and it
catches the entire class of fault that inspection cannot.

The `SavedDataType` one deserves singling out. NeoForge adds constructors that pass `null` for the
datafix type, and its own patch comment explains why that is safe there: *"we do not have update
logic compatible with DFU, several downstream patches from this record are made to support a
nullable type."* Vanilla has only the four-argument form, and `DimensionDataStorage` dereferences
the value - but **only when a save file already exists**. A `null` on Forge or Fabric would
therefore work perfectly on a fresh world and throw on the second load. That is a fault no short
test catches; it arrives as a player's bug report. The datafix type is a seam
(`Services.SAVED_DATA_FIX_TYPE`) for that reason, with NeoForge binding `null` deliberately - and a
binding of `null` is distinguishable from never having bound at all, so the seam still complains
about a module that forgot.

Access widening is a per-module build input, not something the shared code can express: Forge takes
`META-INF/accesstransformer.cfg` declared on the Minecraft *dependency* (ForgeGradle 7 puts the
container there, not on the `minecraft` extension), and Fabric takes an access widener named in
`fabric.mod.json`. Vanilla also has no `javax.annotation`, which both Forge and NeoForge put on the
classpath and Fabric does not, so the Fabric module declares JSR-305 `compileOnly`.

### The wrapper has to satisfy all three toolchains

Each toolchain sets its own minimum Gradle, and the branch's wrapper has to clear the highest of
them. On this branch:

| | |
| --- | --- |
| ModDevGradle 2.0.143 (NeoForge) | the version the branch already used |
| ForgeGradle 7 | refuses below Gradle 9.3.0 |
| Fabric Loom 1.19.7 | refuses below Gradle 9.8.0 |

So the wrapper moved from 9.2.1 to 9.8.0. Two things about that are worth knowing before repeating
it on another rung.

The `wrapper` task cannot perform the bump once the Forge module exists. Gradle configures every
project before running any task, so configuring `forge` fails on the old Gradle and the wrapper
task never gets the chance to run. Edit `distributionUrl` directly, or add the module afterwards.

A wrapper bump is a change to the whole build, not to the module that forced it, so the NeoForge
jar has to be re-proved rather than assumed. It was: byte-for-byte identical across the bump, all
56 entries. That check is cheap and worth repeating each time the wrapper moves, because a
toolchain change that silently alters the one jar already play-tested is the kind of fault that
gets attributed to a code change three rungs later.

### Which loaders exist at which versions

Measured from Forge's `promotions_slim.json`, Fabric's meta API and NeoForge's Maven metadata:

| Minecraft | NeoForge | Forge | Fabric |
| --- | --- | --- | --- |
| 1.18 – 1.20.1 | absent — NeoForge begins at 1.20.2 | yes (majors 38–47) | yes |
| 1.20.2 – 26.3 | yes | yes (majors 48–66) | yes |

Forge's major version tracks the Minecraft version one-for-one (51 is 1.21, 58 is 1.21.8, 66 is
26.3), and Forge's own branch list independently matches the version groupings this repo already
derived. Fabric's loader is version-independent; its per-version dependency is fabric-api, so a
Fabric floor is a statement about fabric-api, not about the loader.

Toolchains, read out of Forge's own MDK: ForgeGradle 6 on the 1.18 branches, ForgeGradle 7 from
1.20 up. Architectury Loom and `moddev.legacyforge` both stop at Forge 1.20.1, which is why the
shared-source arrangement above is the one that works at every rung rather than only the old ones.

### Forge is not a NeoForge dialect

The two forked in 2023 and the API shapes have drifted much further than the shared ancestry
suggests. Measured against Forge 60.1.18 for MC 1.21.10, by reading the actual class list and
sources rather than assuming:

**Events are per-event buses, not an annotation scan.** Forge runs EventBus 7, where every event
is a record carrying its own bus as a static field:

    record Post(BooleanSupplier haveTimeSupplier, MinecraftServer server)
            implements RecordEvent, ServerTickEvent {
        public static final EventBus<Post> BUS = EventBus.create(Post.class);
    }

So a listener is `TickEvent.ServerTickEvent.Post.BUS.addListener(e -> ...)`, registered
imperatively from the mod constructor. NeoForge's `@EventBusSubscriber` class scan has no
equivalent here. The annotations that do exist sit elsewhere than on NeoForge: `@Mod` is
`net.minecraftforge.fml.common.Mod`, `EventBusSubscriber` is NESTED inside it
(`Mod$EventBusSubscriber`), and `@SubscribeEvent` is
`net.minecraftforge.eventbus.api.listener.SubscribeEvent` - an eventbus artifact class, not a
Forge one. This is also why the MDK sets `eventbus.api.strictRuntimeChecks` and applies the
`eventbus-validator` annotation processor.

**There is no level-render event.** Forge 1.21.10's entire `client/event` package contains no
`RenderLevelStageEvent`, no stage enum, and nothing with "Stage" or "Pipeline" in the name. The
replacement is the MC 1.21.9 frame graph: `AddFramePassEvent` lets you add a named pass, and
`FramePassManager.PassDefinition` gives you somewhere to declare targets and
`executes(LevelRenderState state)` to draw.

**DECLARING A TARGET IS NOT OPTIONAL.** `FrameGraphBuilder` culls passes, and one that declares
nothing is dropped before it ever runs. `identifyPassesToKeep` seeds the keep-set from exactly
two places - the latest writer of an imported external resource, and any pass that called
`disableCulling` - and reaches everything else transitively. `LevelRenderer` imports `main` as an
external resource and writes it through `readsAndWrites` fifteen times while calling
`disableCulling` not once, so writing `main` IS how vanilla's own passes stay alive. This mod
declared nothing at first, on the reasoning that it could draw into whatever was already bound.
That is true of NeoForge's `RenderLevelStageEvent` and Fabric's `WorldRenderEvents`, where you
are called from inside vanilla's own pass, and false here, where the pass is yours and the graph
decides whether to run it. The curtain was never drawn on Forge while the mod loaded, ran,
logged, and passed every assertion there was.

**WHICH METHOD TO OVERRIDE DIFFERS ACROSS THE ADMITTED RANGE.** 60.0.19 calls
`extracts(bundle, pass)`; 60.1.18 calls `extracts(bundle, pass, deltaTracker)`, which does not
exist on 60.0.19 at all. Both defaults delegate to `targets(bundle, pass)`, so `targets` is the
one method the whole range reaches - and it is deprecated for removal since 1.21.10. Overriding
the undeprecated three-argument form instead would declare nothing across the older half of the
range, which looks exactly like the bug above. `PassDefinition` is also not reliably a functional
interface: on 60.0.19 all four of its methods are default and only later does
`executes(LevelRenderState)` become abstract, so a lambda binds to a SAM that does not exist
everywhere the mod is admitted. An anonymous class overriding by name does not.

That turns out to be a near-match for what this mod already does. The NeoForge renderer touches
its event exactly twice - `getLevelRenderState()` and `getPoseStack()` - and takes its buffer
source from `Minecraft.getInstance()`, which is loader-neutral. Forge's `executes` hands over the
same `LevelRenderState`. So the render seam is those two values and nothing else, which is why the
renderer body can live in `common/` instead of being written twice.

**Nothing in Forge mentions RenderPipeline** - zero hits across all 4929 classes in every
artifact on the compile classpath. There is no counterpart to `RegisterRenderPipelinesEvent`, so
a custom pipeline cannot be registered. It does not need to be: vanilla's `GlDevice.getPipeline`
is `pipelineCache.computeIfAbsent(p, p -> compilePipeline(p, defaultShaderSource))`, so a pipeline
compiles on first draw, and `precompilePipeline` is only a startup warm-up over
`RenderPipelines.getStaticPipelines()`. NeoForge's event buys an earlier compile, not the ability
to compile at all - and this mod's pipeline is built from `DEBUG_FILLED_SNIPPET`, so its shaders
are vanilla files that `defaultShaderSource` resolves. CAVEAT: that is read off the source, not
observed. RESOLVED, and the answer was no - though not for this reason. The pipeline compiles
and draws correctly; the pass it was drawing in was being culled, so nothing reached the screen.
Worth keeping as a reminder that the caveat was right to exist: the first Forge client to render
the highlight did not render it, and nothing except looking at the screen would have said so.

**Networking is channel-based.** `ChannelBuilder`, `Channel`, `EventNetworkChannel` and
`CustomPayloadEvent`; no `PayloadRegistrar` and no `RegisterPayloadHandler`. The payload records
themselves are vanilla (`CustomPacketPayload`, `StreamCodec`) so they stay in `common/`
unchanged - only registration differs, and registration was already per-loader. `ForgeConfigSpec`
exists and is close enough to NeoForge's that the config seam should bind the same way.

**A scan is only as wide as the jar you point it at.** The first pass over this ran against the
`forge` artifact alone - 1197 classes - and reported `EventBusSubscriber`, `SubscribeEvent` and
even `Mod` as ABSENT, which is impossible. `fml` and `eventbus` are separate artifacts. Globbing
every jar under the ForgeGradle mavenizer cache gives 4929 classes and the real answer. The same
mistake in a different costume as the import scan above: a confident negative from an instrument
that was never looking at the whole thing.

### One render seam fits all three

Worth writing down because the opposite was assumed for most of a session. The renderer is the
biggest client-side file in the mod (679 lines) and the three loaders reach level rendering by
visibly different routes, so the expectation was two rewrites. They converge instead, because
MC 1.21.9 rewrote rendering around `LevelRenderState` and all three loaders hand that same vanilla
object to the mod:

| loader   | LevelRenderState from                    | PoseStack from            |
|----------|------------------------------------------|---------------------------|
| NeoForge | `RenderLevelStageEvent.getLevelRenderState()` | `event.getPoseStack()` |
| Forge    | `FramePassManager.PassDefinition.executes(state)` | a fresh one          |
| Fabric   | `WorldRenderContext.worldState()`        | `context.matrices()`      |

(Fabric's sources ship under intermediary names; `class_11658` is `LevelRenderState`,
`class_11659` is `SubmitNodeCollector`, resolved out of Loom's `intermediary-v2.tiny` rather than
guessed.)

So the seam is `(LevelRenderState, PoseStack)` and nothing else. Everything else the renderer
needs it already takes from `Minecraft.getInstance()` - the buffer source, the options, the level -
which names no loader. The body moves to `common/` whole and each loader module keeps a hook of
about ten lines. Leaving it per-loader would have meant maintaining roughly 1350 duplicated lines
of vertex maths across Forge and Fabric, and every future rung would have had to port it three
times.

The PoseStack stays in the seam rather than being replaced by a `Matrix4f` computed in `common/`.
The body only ever does `pushPose(); translate(-camera); last().pose()`, so a fresh identity matrix
would be equivalent IF the stack NeoForge hands over is at identity - and that is an assumption
about NeoForge's internals, not something the mod gets to decide. Keeping the PoseStack in the
seam means the NeoForge path keeps doing exactly what it did when it was verified, and Forge,
which has no stack to hand over, passes a new one.

Which Fabric event corresponds to NeoForge's `AfterParticles` is still open: `BEFORE_TRANSLUCENT`
is the closest by position in the frame, with `BEFORE_DEBUG_RENDER` and `END_MAIN` the
alternatives. That is a question for the screenshots, not for the class list.

### What the Forge module costs, item by item

The class-presence scan said most of the port checklist had a direct counterpart, and it was right
about that. What it could not say is where the SHAPE differs, which is where all the work was.
Written down because the other eight branches have to be done again and none of this is guessable.

**Cancelling an event is a return value now.** EventBus 7 has no `setCanceled`. A cancellable event
is subscribed with `addListener(Predicate<T>)`, and returning `true` is what cancels it. So the
left-click handler, which on NeoForge opens with `event.setCanceled(true)` and then falls through
early returns, has to be inverted: every early return says `false` for "not ours, leave it alone",
and every path that handled the click says `true`. Getting that backwards is not a compile error -
it silently stops cancelling the vanilla block break, which is the only reason the handler exists.

**There is no IEventBus and no per-mod bus object.** `DeferredRegister.register` takes a
`BusGroup`, from `ModContainer.getModBusGroup()`. Game events are not registered against a bus at
all; each event class owns a static `BUS` and you add listeners to it directly.

**Config registration moved off the container.** `ModContainer.registerConfig` does not exist;
it is `ModLoadingContext.get().registerConfig(ModConfig.Type.SERVER, spec)`, taking an
`IConfigSpec`. `ForgeConfigSpec` is otherwise NeoForge's `ModConfigSpec` with a different name -
the builder calls, the value types and the get/set/save surface are identical, so the config class
is a copy with one import changed.

**`setId` has to be said out loud.** From MC 1.21.5 an `Item.Properties` carries its own registry
key. NeoForge's `DeferredRegister.Items.registerItem` fills it in from the name it was given;
Forge's `DeferredRegister` takes a plain `Supplier` and never sees the properties, so the key is
built and set by hand. Forgetting it compiles and then fails at registration.

**PayloadChannel is package-private**, so the built channel can only be held by its public
supertype, `Channel<CustomPacketPayload>`. And `build()` lives on `ChannelBuildable`, which
`PayloadFlow` implements and `PayloadProtocol` does not - so the consumer forms,
`clientbound(flow -> ...)`, hand back a protocol with nothing to build on it. The no-argument forms
keep a flow in hand the whole way down.

**The codec needs narrowing.** `NetworkProtocol.PLAY` is typed to `RegistryFriendlyByteBuf` and
`add()` wants a `StreamCodec` over exactly that. The shared codecs are declared over
`FriendlyByteBuf`, which NeoForge accepts because its registrar takes
`StreamCodec<? super RegistryFriendlyByteBuf, T>`. Java generics are invariant, so Forge does not.
A three-line adapter in the Forge module fixes it, and keeps `common/` from having to know which
loader is fussier about buffer types.

### The null datafix type, and a claim that did not survive being measured

The most consequential thing found while writing this module, and the one most likely to have
shipped broken.

`Services.SAVED_DATA_FIX_TYPE` exists because NeoForge patches `SavedDataType` to accept a null
`dataFixType` - their own comment says they have no update logic compatible with DFU - and this mod
was passing null. Forge's copy of `SavedDataType` is plain vanilla: no `@Nullable`, no
three-argument constructor.

Passing null there still COMPILES. The claim this section used to make is that it then throws the
SECOND time the world is loaded, since `DimensionDataStorage` only dereferences the type inside
`if (Files.exists(path))`. THAT WAS NEVER MEASURED, AND WHEN IT FINALLY WAS IT DID NOT REPRODUCE.
Builds binding null were put through the loading pass on Forge 60.1.18 and on Fabric, reload
scenario included; both reopened the save, read the region back with all six chunks, and logged
nothing.

On Forge the reason is in the patched source: `DimensionDataStorage.readTagFromDisk` carries an
explicit null branch, commented "Forge: Allow the data fixer to be null, leaving the modder
responsible for keeping track of their own data formats". Forge grants the same licence NeoForge
does, one class further down. On Fabric there is no such branch - `readTagFromDisk` calls
`DataFixTypes.update` on that argument with nothing in between, which should throw on a null
receiver, and it did not. That is recorded here as an observation, not as a mechanism.

Forge and Fabric bind a real type anyway, and the choice is measured rather than picked:
`SAVED_DATA_RANDOM_SEQUENCES`, `SAVED_DATA_FORCED_CHUNKS` and `SAVED_DATA_MAP_DATA` have no fixes
registered against them in `DataFixers`, where `SAVED_DATA_SCOREBOARD` has five. Binding one of the
empty ones hands DFU a real type and gives it nothing to apply to this mod's NBT. Vanilla's
signature does not say `@Nullable`, and Forge's licence is a patch that could go away - so this is
cheap insurance rather than a fix for a fault anyone has seen.

THE TEST GAP WAS THE REAL LESSON, AND IT IS NOW CLOSED. `testing/loading-pass.ps1` scenario 5
leaves the world, looks for the store on disk, reopens the same save, and puts the questions
scenarios 1 and 2 ask to the region that comes back: one region, all six chunks, asleep with
nobody near it, every member entity-ticking again from the near end, the far end still five chunks
out where it was built, and nothing new in the log. Ten assertions, taking the pass from nine to
nineteen.

It was proved by breaking the mod rather than by passing. A build whose codec encodes the regions
to nothing - `toList()` returning `List.of()` - keeps every assertion above it green and fails six
of scenario 5's, starting with the one that compares the size of the store on disk against the
empty store the same run writes for the nether: 48 bytes against 48. The store was also moved
aside and filled with rubbish between the close and the reopen, which is how the scenario was
confirmed to read what is on disk rather than anything the process still holds.

### A green build is not evidence the mod loads

Forge's jar built cleanly through every single dev-run failure in this port, which is worth saying
plainly because it is the trap that costs the most time. The jar task packages
`sourceSets.main.output`, and that is the same set of files however many directories they came
from - so `:forge:build` cannot see the problem that stops `:forge:runClient` dead.

The problem is that in a dev run the compiled classes and the processed resources are two separate
directories. FML's `ClasspathLocator` walks the classloader looking for `META-INF/mods.toml` and
treats whatever jar or directory contains it as the mod, so it finds a `mods.toml` in
`build/resources/main` declaring chunkconnector, finds no `@Mod` class beside it, and dies with
"The Mod File ... has mods that were not found". Both directories are on the classpath; nothing
tells FML they are one mod.

The fix is one line, and it is in `forge/build.gradle`:

    sourceSets.main.output.resourcesDir = layout.buildDirectory.dir('classes/java/main')

The obvious-looking fix is the wrong one. ForgeGradle 7.0.41 ACCEPTS a `mods { chunkconnector {
source sourceSets.main } }` block in the runs block and does nothing with it - no `fml.modFolders`,
no `MOD_CLASSES`, nothing in the generated run metadata. That was established by reading the
launched process's own command line, and then confirmed by deleting the block and watching the
client still load. It is not in the build file, deliberately: dead configuration with a confident
comment above it is worse than no comment.

Also note `@Mod` classes need a NO-ARG constructor on Forge. `FMLModContainer` reflects for
`getDeclaredConstructor()` with an empty array, so NeoForge's habit of taking an `IEventBus` or a
`ModContainer` parameter fails at load with `NoSuchMethodException`. Context comes from
`FMLJavaModLoadingContext.get()` instead - `getModBusGroup()`, `getContainer()`, `registerConfig()`.

WHAT "IT LOADS" IS CURRENTLY WORTH. The evidence is six log lines, in order: the mod file is found
valid, `FMLModContainer` is created for `com.chunkconnector.ForgeMod`, the modclass loads, the
config spec is tracked (so the constructor reached `registerConfig`, its second-to-last statement),
`@EventBusSubscriber` injection runs, and a resource pack is generated for the mod - after which the
client reaches its resource reload and the title screen with no `ModLoadingException`. That also
settles item registration indirectly, since `DeferredRegister` entries register during mod loading
and a missing `setId` throws there. It does NOT settle rendering, networking, commands or the wand
by itself - six log lines cannot. The passes settle those, and they do run on Forge: Dev-Harness
builds a Forge module alongside its NeoForge and Fabric ones, and loading, visual, admin and
neighbour are all green on every branch that builds Forge - 1.21.8 on 58.1.26, 1.21.10 on 60.1.18,
1.21.11 on 61.2.5 and 26.1.2 on 64.1.6.

### What the Fabric module costs, item by item

Fabric asks the least of the three loaders, and the places where it asks something DIFFERENT are
not the places the API listing suggests.

**Registration is just vanilla.** Fabric calls `onInitialize` with the built-in registries still
unfrozen, so there is no DeferredRegister, no registry event and no bus: `Registry.register` is
called in order from one method. `setId` still has to be said out loud, exactly as on Forge, since
only NeoForge's registerItem helper fills it in from the name.

**No item subclass at all.** `onItemUseFirst` is a Forge-family extension to `Item`, which is why
both Forge and NeoForge carry a four-line subclass of `ChunkLinkerItem` to reach
`useOnChunk`. Fabric reaches the same static method from `UseBlockCallback`, so it registers the
plain common class. Left-click goes through `AttackBlockCallback` in place of
`PlayerInteractEvent.LeftClickBlock`.

**Cancelling is a third different idiom.** NeoForge says `event.setCanceled(true)`, Forge returns
`true` from a `Predicate`, and Fabric returns an `InteractionResult` where anything other than
`PASS` stops vanilla handling. All three are silent failures when written backwards: nothing fails
to compile, the wand simply stops suppressing the block break.

**FORGE IS THE ODD ONE OUT ON CODECS, not NeoForge.** `PayloadTypeRegistry.playS2C()` is declared
over `RegistryFriendlyByteBuf` and its register method takes `StreamCodec<? super B, T>`, so the
shared codecs in common/ - declared over the wider `FriendlyByteBuf` - are accepted unchanged, the
same way NeoForge accepts them. Only Forge's registrar is invariant and needs the narrowing adapter.
Worth knowing before treating the Forge module as the portable shape to copy.

**No enqueueWork.** Both Forge and NeoForge hand a payload handler a context whose `enqueueWork`
moves the body off the netty thread. Fabric's networking API already calls handlers on the main
thread, so the Fabric lambdas are the bodies that are wrapped on the other two. Wrapping again
would be harmless; assuming the opposite and adding locking would not be.

**Ticking is per-level, not per-server.** Forge and NeoForge give one server-tick event and the
handler loops `getAllLevels()`; Fabric fires `END_WORLD_TICK` once per level and hands it in. Same
work and same order, but there is no single once-per-tick moment on Fabric, so anything needing one
across all levels would have to use a server tick event instead.

**Fabric API has no config system, and that is where the real divergence is.** The config is written
by hand, as JSON because Gson ships with Minecraft, into `<world>/serverconfig/` to match where the
other two put theirs. The format does not matter. THE RANGES DO: on NeoForge and Forge
`defineInRange` refuses an out-of-bounds value before the mod sees it, and nothing on Fabric would,
so `FabricConfig.clamp` enforces `[1, 256]` and `[1, 32]` on the way in from disk AND from a setter.
Without it the admin screen on Fabric would accept a region size the identical screen refuses on
NeoForge, and that divergence would first appear as a server dying under a preload.

### Reading Fabric API signatures without guessing

The cached fabric-api jars are INTERMEDIARY, so every Minecraft type in them prints as `class_3218`
and the signatures are unreadable as they stand. Two mapping files are in Loom's cache and only one
of them is the right one:

- `caches/fabric-loom/1.21.10/intermediary-v2.tiny` maps OBFUSCATED to intermediary. Looking up
  `class_3218` in it finds nothing, because intermediary is its output column, not its input.
- `caches/fabric-loom/1.21.10/layered/loom.mappings-layered+hash.*.jar` holds `mappings/mappings.tiny`
  with namespaces `intermediary named official`. Column 2 to column 3 is the lookup that turns
  `class_3218` into `ServerLevel` and `class_11658` into `LevelRenderState`.

With that in hand, `javap` on the extracted jars answers shape questions directly - which is how
`StreamCodec<? super B, T>`, the absence of `enqueueWork`, and `HudElement.render(GuiGraphics,
DeltaTracker)` were established rather than assumed.

AND USE THE PATHS THE SCAN RETURNS. The scan indexes full class PATHS; reading only the simple name
off it and writing the package from memory cost a compile cycle, because `WorldRenderEvents` is in
`...client.rendering.v1.world` and not in `...client.rendering.v1` where `HudElementRegistry`'s
neighbour `hud` package made it look like it should be.

### One pack.mcmeta has to describe two pack types

Found by reading the Fabric client's log rather than by looking for it. `common/`'s `pack.mcmeta`
used to declare `"pack_format": 34`, roughly MC 1.21.0, and Fabric was the only loader that said
so:

    Removed resource pack chunkconnector from options because it is no longer compatible

NeoForge and Forge force mod resource packs on and say nothing, which is why it survived nine
version ranges unnoticed. A warning only one loader emits is still a fact about all three.

The fix is not "write the current number", because there is no single current number. The mod
ships assets *and* one recipe, so the one shared `pack.mcmeta` is read twice: once as a client
resource pack and once as a server data pack. By 1.21.10 those have drifted apart - version.json
reports resource format 69 and data format 88 - and `PackMetadataSection` is now
`(Component description, InclusiveRange<PackFormat> supportedFormats)` with separate `CLIENT_TYPE`
and `SERVER_TYPE` codecs, `PackFormat` carrying a major and a minor.

What makes that a contradiction rather than an inconvenience is `PackFormat.lastPreMinorVersion`,
which is **64 for client resources and 81 for server data**. That per-type cutoff decides which
fields are legal, and the two rules point opposite ways:

| `min_format` major | what the codec demands |
| --- | --- |
| above the cutoff | `supported_formats` is refused - "deprecated starting from pack format 65" |
| at or below it | `supported_formats` **and** `pack_format` are both required |

A range starting at 69 is above the client cutoff and below the data one, so the same file is told
to drop `supported_formats` by one codec and to add it by the other. Declaring the two numbers
separately is not an option either: the field names are identical for both pack types.

The only shape that parses *and* comes back compatible for both puts the whole range below the
client cutoff - `min_format` at most 64, `max_format` at least 88, `supported_formats` equal to
that pair, and a `pack_format` inside it. The tightest such declaration is the one in the file,
64 to 88. It is deliberately wider than the mod's real support because it is the narrowest thing
the format can express. Nothing is lost by that: the version gate is the loader metadata
(`minecraft_version_range=[1.21.10]`, and its Fabric and Forge spellings), which refuses the jar
anywhere else, so this range is only ever read on 1.21.10.

Deleting the file instead would work on two loaders out of three. Fabric synthesises one per pack
type from the game's own `SharedConstants.getCurrentVersion().packVersion(type)`
(`ModResourcePackUtil.openDefault`), and NeoForge makes every format field optional and treats a
missing section as compatible (`ResourcePackLoader`). Forge uses vanilla's `Pack.readMetaAndCreate`
and turns a missing or unparseable section into an ERROR-stage `fml.modloading.brokenresources`.
So the file has to stay, and it has to be valid under the *vanilla* codec for both pack types.

Checked by decoding the file with `PackFormat.packCodec` for each `PackType` straight out of the
1.21.10 jar rather than from the wiki: 64.0 .. 88.* both times, compatible with 69.0 and with
88.0. The old file parsed and came back incompatible for both.
