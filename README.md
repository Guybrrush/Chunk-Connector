| *(none)* | not loaded | nothing there |# Chunk Connector

Link adjacent chunks into a region that loads, starts ticking, and stops **as one unit**.

## The problem

Build a machine across a chunk border and it will eventually come back broken — a crane parked
somewhere it should never have stopped, an assembly that kept turning long past its target.

The cause isn't any one mod. Chunks start and stop ticking independently; a machine doesn't.
Minecraft also has more than one "loaded" state — a chunk can hold its blocks and block entities
while ticking none of them — so a machine's halves can genuinely be in different states at the
same moment.

When that happens, whichever half is still ticking **runs blind against a frozen counterpart**. A
sequencer counts out instructions the assembly it drives never performed. A rotating part keeps
turning with nothing left to tell it to stop. Nothing re-syncs afterwards, so the error is
permanent and accumulates every time you walk away.

## What this does

A linked region is brought up with **every chunk inert** — loaded, but ticking nothing — and only
begins ticking once all of them are present, all on the same tick. On the way out they stop
together too. Nothing ever ticks against a frozen neighbour, so the desync has no window to occur
in.

**This is not a chunkloader.** A region holds its chunks only while a player is near *the region*,
and releases everything once nobody is around. Away from players it costs nothing — which is what
makes it defensible on servers where always-on loaders aren't. What it does do while a player is
around is hold the far end of a region up even though nobody is near that end; that is the point.

A live region also keeps a **one-chunk border** ticking around itself, and a second ring loaded but
inert. That isn't a choice — Minecraft spreads a chunk's ticket level to its neighbours, and
nothing a mod adds can push it back down. The practical upshot: unlinking a chunk that still
touches the region won't stop it ticking. The tool says so when it happens.

## Using it

Craft a **Chunk Linker** and hold it:

- **Right-click** a block — adds that chunk to a region, connecting it to an adjacent one if
  there is one. Touching two of your regions merges them.
- **Left-click** a block — removes that chunk from its region.

While the Linker is in your hand, every region nearby is outlined in the world — its border only,
as a fence at eye level, in a colour of its own. Other players' regions show up faded. Point at a
linked chunk and its size and owner appear just under the crosshair, tinted to match its outline:

```
17/32 — Steve
```

Regions must be **orthogonally contiguous**. Removing a chunk from the middle of one splits it
into two separate regions rather than refusing the edit. Watch the colours when you do: the two
halves come back as two different ones, which is the warning that anything spanning the split is
no longer linked together.

The rules are on the Linker's tooltip rather than repeated in chat every time you click — nothing
the wand does writes to chat at all. Momentary answers ("already linked", "split into 2") go to the
action bar, and the rest you can read on the item when you want it.

Linking grants no rights over the chunks — it doesn't claim, protect, or restrict building. For a
shared build, one person links the whole thing and everyone else just builds.

## Seeing what's going on

```
/ckc map on
```

Puts a chunk map in the bottom-right corner, 25×25 chunks centred on you, updating four times a
second, with a ring-and-arrow marker on your own chunk showing which way you are facing. Available
to anyone — it only reveals the state of the chunks around yourself.

A region is easily longer than that, and a map that stops short of the far end is no use for the
thing you most want to check, so the radius is an optional second argument — up to 32, for a 65×65
grid:

```bash
/ckc map on 24
```

The overlay shrinks its cells to fit the screen rather than spilling off it. Don't reach for a
bigger *view distance* instead: that changes simulation distance with it, which widens the margin
at which regions wake and makes the test prove less.

Each cell says two separate things. The **fill** is what the chunk belongs to: light grey for
unlinked, the region's own colour otherwise, at full strength. The **mark** is what the chunk is
doing, read off its ticket level on the server — a coloured dot in a dark ring, so it stays
readable whatever colour the region underneath it happens to be:

| mark | state | meaning |
| --- | --- | --- |
| *(none)* | not loaded | nothing there |
| red dot | `FULL` | loaded, ticking nothing |
| yellow dot | `BLOCK_TICKING` | block entities tick, entities don't — this is a region's border |
| green dot | `ENTITY_TICKING` | fully running |

Keeping the two apart is the point: "linked" and "ticking" coming apart is the whole class of
problem here, and one colour per cell would hide the disagreement worth seeing. A healthy region is
its own colour with green dots throughout, ringed by yellow.

## Administering it

```bash
/ckc admin_panel
```

Operators only. Lists every region on the server, across all dimensions, grouped by who linked it
and sorted by how much they hold — because the first question is almost always *who is using the
most*. Click an owner to see their regions, each with its size, dimension, position, and what it's
currently doing (`DORMANT` / `WARMING` / `ACTIVE`).

Two actions per region: **Go** teleports you there, and **Delete** removes it — twice, since the
button asks for confirmation first.

The panel decides nothing for itself. Every button sends a request and redraws from the list the
server sends back, so what you're looking at is always what the server just said. Permission is
re-checked on **every action**, not just on the command that opened the panel: a packet isn't a
command, and anything can send one. An operator who loses permission mid-session has the panel
taken away on their next click.

## Configuration

Server-side (`serverconfig/chunkconnector-server.toml`):

`accessMode` can also be changed without a restart, and `/ckc access` on its own reports the current
one:

```bash
/ckc access ops_only
```

| Option | Default | Meaning |
| --- | --- | --- |
| `accessMode` | `OWNER` | `EVERYONE`, `OWNER` (owner or operator removes), or `OPS_ONLY` |
| `maxRegionSize` | 32 | Maximum chunks in one region |
| `preloadMarginChunks` | 4 | Extra chunks beyond simulation distance at which a region wakes |

`preloadMarginChunks` isn't a performance knob. Regions wake *before* a player is close enough to
load any member themselves, so the whole region can be ready and start on one tick. Shrink it too
far and the ragged start returns. Inert chunks cost almost nothing, so err generous.

## Compatibility

No mod dependencies and **no mixins**. Holding chunks inert uses vanilla's own chunk ticket
levels rather than intercepting tick loops — which is where performance mods live — so this should
sit alongside anything.

Works with any machine that spans a chunk border, not just one mod's.

## Status

Early, but feature-complete for what it set out to do: linking, the in-world highlight and
readout, the chunk map, the admin panel and the access command all work.

One known gap: a player who teleports or logs in next to a region skips the pre-load margin, so
that region gets a single ragged start. Closing it properly would mean a mixin, which isn't worth
trading the compatibility for.
