
# Chunk Connector

For Minecraft 1.21.1 / NeoForge.

> **This is the 1.21.1 branch.** [`main`](../../tree/main) indexes every supported version.

Link adjacent chunks together so they load, start running, and stop as one.

## What it does

Build a machine across a chunk border and it will eventually come back broken — a crane parked
somewhere it should never have stopped, an assembly that kept turning long past its target.

Chunks start and stop running independently. A machine doesn't. When one half of a build is awake
and the other is frozen, the awake half carries on alone, and nothing puts the two back in step
afterwards. The error is permanent, and it adds up every time you walk away.

This mod lets you mark the chunks a machine sits on. From then on they wake together and sleep
together, so the halves are never in different states.

**It isn't a chunkloader.** A linked region only stays awake while a player is somewhere near it,
and lets go of everything once nobody is around. What it does do is keep the *far* end of your
build running while you're standing at the near end.

## Using it

Craft a **Chunk Connector** — a sheet of paper and a feather, in any arrangement — and hold it:

- **Right-click** a block — links that chunk
- **Left-click** a block — unlinks it

While it's in your hand you reach four times as far as usual — 18 blocks, which clears a whole
chunk's span. Marking out a region is work done at the scale of chunks, and normal reach is barely
a quarter of one — without the extra reach you end up walking onto almost every chunk you want to
mark, hunting for a block close enough to hit.

Chunks have to touch edge to edge. Touching two of your own regions joins them into one. Unlinking
a chunk from the middle splits a region in two, and each half then runs on its own — so anything
built across the split stops keeping step.

While the Connector is in your hand, nearby regions are outlined in the world, each in its own colour,
and pointing at a linked chunk shows its size and owner under your crosshair:

```
17/32 — Steve
```

Every region gets its own colour, yours and other people's alike, so two that meet are told apart
at a glance. Where they share a border the wall between them shows each side the colour of the
region it is standing in. The rest of the rules are on the item's tooltip.

Linking claims nothing. It doesn't protect the chunks or stop anyone building there — for a shared
build, one person links the whole thing and everyone else just builds.

## Commands

| Command | Who | What |
| --- | --- | --- |
| `/ckc map on [radius]` | anyone | a chunk map in the corner, showing what's loaded and what's running |
| `/ckc map off` | anyone | hide it |
| `/ckc admin_panel` | operators | every region on the server, grouped by who linked it |
| `/ckc access <mode>` | operators | who may link and unlink |
| `/ckc regions enable\|disable` | operators | hold regions loaded, or stop without losing any |

The chunk map is the quickest way to see whether a region is doing what you expect. Each cell is a
chunk: the fill says what it belongs to — grey for unlinked, otherwise the region's own colour —
and the dot says what it's doing.

| Dot | Meaning |
| --- | --- |
| *(none)* | not loaded |
| red | loaded, but nothing in it is running |
| yellow | partly running — this is the border around a live region |
| green | fully running |

A healthy region is a patch of its own colour with a green dot in every chunk, ringed in yellow.

`radius` goes up to 32, for a 65×65 grid, since a region is easily longer than the default map.

## Settings

Server-side, in `config/chunkconnector-server.toml` — next to the server jar on a dedicated
server, or in `.minecraft/config/` in single player. NeoForge also reads a per-world override
from the world's own `serverconfig/` folder, if you want one world to differ from the rest.

| Option | Default | Meaning |
| --- | --- | --- |
| `accessMode` | `OWNER` | `EVERYONE`, `OWNER` (owner or an operator removes), or `OPS_ONLY` |
| `maxRegionSize` | 32 | Most chunks allowed in one region |
| `preloadMarginChunks` | 4 | How far out a region starts waking up, beyond your own loading range |

`accessMode` can also be changed in game with `/ckc access`, without a restart.
`preloadMarginChunks` isn't a performance setting — regions start waking *before* you're close
enough to load them yourself, which is what lets the whole thing start on one tick. Inert chunks
cost almost nothing, so err generous.

## Compatibility

No dependencies, and no mixins — it works through Minecraft's own chunk loading rather than by
intercepting anything, so it should sit alongside other mods, performance mods included. It works
with any machine that spans a chunk border rather than one particular mod's.

Needs to be on the server. Clients need it too, for the outlines, the chunk map and the admin
screen.

### Create contraptions can turn invisible

A contraption that kept moving while it was out of view is sometimes invisible when it comes back.
It still works and still collides — only the rendering is missing. F3+A doesn't help; relogging
next to it does, as does leaving and re-entering render distance.

This is [an open bug in Create's render path](https://github.com/Creators-of-Create/Create/issues/10660),
not something this mod does — it reproduces with Create on its own, with this mod uninstalled. Note
that it needn't be far: render distance is a radius, so a machine sitting near the edge of view
only takes a couple of steps to cross it.

## Implementation

[`DEVELOPMENT.md`](DEVELOPMENT.md) covers how it works inside — the chunk ticket levels it's built
on, why the handover is atomic, and the border a live region can't avoid leaving around itself.
[`TESTING.md`](TESTING.md) is the procedure for checking it still does what it claims, since a mod
whose whole job is that nothing breaks is otherwise invisible when it works.

Builds with `./gradlew build`. JDK 21.

## License

[LGPL-3.0-or-later](COPYING.LESSER), with the GPL text it builds on in [`COPYING`](COPYING).

Use it, ship it in a modpack, fork it. If you distribute a modified version, that version stays
open under the same licence. Mods that just depend on this one are unaffected. If you want to do
something the licence doesn't allow, ask.
