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
