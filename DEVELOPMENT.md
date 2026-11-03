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

A contraption that keeps moving out of sight is sometimes invisible on return — fully functional,
fully colliding, just not drawn. F3+A has no effect; only leaving and re-entering render distance,
or joining with it already in range, restores it.

This is [Create #10660](https://github.com/Creators-of-Create/Create/issues/10660), open against
the same stack this was tested on: Create 6.0.10, Flywheel 1.0.6, Minecraft 1.21.1, NeoForge
21.1.x. The reporter's summary of the rule explains the behaviour exactly:

> The train renders correctly if it is already inside my render distance at the moment I join the
> server. The problem only occurs when the train enters my render distance while I am already
> connected and playing.

Which is why relogging *next to* the machine fixes it and relogging away from it does not.

**Nothing here causes it, and nothing here can fix it.** The reporter raised server simulation
distance to 32 with no change, so it isn't about what is ticking; they also ruled out the Flywheel
backend, shaders, and a long list of performance mods. It is a race in the client render path
between entity tracking and render section rebuild.

The trigger is a contraption that keeps **moving while out of sight** and is then looked at again.
It reproduces with Create alone — no chunk loader, this mod uninstalled — at render distance 5 and
simulation distance 5, stepping only a few chunks out and back.

Raising simulation distance to 12, which widens the band of chunks that tick without being
rendered, did not visibly change how often it happened. That is a handful of attempts rather than a
measured rate, so read it as "the band size is not obviously the variable" and not as evidence that
it has no effect. What it does rule out is the band being *necessary*: at 5 and 5 there is barely
one, and it still happens.

So this mod does not cause the bug, does not appear to change the odds on any given return, and
cannot fix it. Its only bearing is that keeping machines running is the point of it, so there is
more often something still moving out there to come back to.

## Where things live

| | |
| --- | --- |
| `region/RegionActivator` | the state machine and the ticket work — the heart of it |
| `region/RegionStore` | per-dimension persistence; regions structurally cannot span dimensions |
| `region/RegionEditor` | every rule about who may edit what, in one place |
| `debug/ChunkDebugTracker` | reads chunk state from the chunk map, independently of what the mod believes |
| `admin/AdminService` | server half of the panel; re-checks permission on every action |
| `client/` | highlight, readout, chunk map, admin screen |
