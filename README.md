# Chunk Connector

Link adjacent chunks together so they load, start running, and stop **as one**.

## Why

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

Craft a **Chunk Linker** and hold it:

- **Right-click** a block — links that chunk
- **Left-click** a block — unlinks it

Chunks have to touch edge to edge. Touching two of your own regions joins them into one. Unlinking
a chunk from the middle splits a region in two, and each half then runs on its own — so anything
built across the split stops keeping step.

While the Linker is in your hand, nearby regions are outlined in the world, each in its own colour,
and pointing at a linked chunk shows its size and owner under your crosshair:

```
17/32 — Steve
```

Other players' regions show up faded. The rest of the rules are on the item's tooltip.

Linking claims nothing. It doesn't protect the chunks or stop anyone building there — for a shared
build, one person links the whole thing and everyone else just builds.

## Commands

| Command | Who | What |
| --- | --- | --- |
| `/ckc map on [radius]` | anyone | a chunk map in the corner, showing what's loaded and what's running |
| `/ckc map off` | anyone | hide it |
| `/ckc admin_panel` | operators | every region on the server, grouped by who linked it |
| `/ckc access <mode>` | operators | who may link and unlink |

The chunk map is the quickest way to see whether a region is doing what you expect: a healthy one
is a patch of its own colour with a green dot in every chunk.

## Settings

Server-side, in `serverconfig/chunkconnector-server.toml`:

| Option | Default | Meaning |
| --- | --- | --- |
| `accessMode` | `OWNER` | `EVERYONE`, `OWNER` (owner or an operator removes), or `OPS_ONLY` |
| `maxRegionSize` | 32 | Most chunks allowed in one region |
| `preloadMarginChunks` | 4 | How far out a region starts waking up |

`accessMode` can also be changed in game with `/ckc access`, without a restart.

## Compatibility

No dependencies, and no mixins — it works through Minecraft's own chunk loading rather than by
intercepting anything. It should sit alongside other mods, performance mods included, and it works
with any machine that spans a chunk border rather than one particular mod's.

## Versions

This branch is a landing page. The mod itself lives on a branch per Minecraft version:

| Branch | Minecraft | Loader |
| --- | --- | --- |
| [`1.21.1-neoforge`](../../tree/1.21.1-neoforge) | 1.21.1 | NeoForge |

Each version branch carries its own `DEVELOPMENT.md` (how it works inside) and `TESTING.md` (how to
check it still does).

## Licence

Copyright (C) 2026 Corentin

Chunk Connector is free software: you can redistribute it and/or modify it under the terms of the
GNU Lesser General Public License as published by the Free Software Foundation, either version 3
of the Licence, or (at your option) any later version. See [`COPYING.LESSER`](COPYING.LESSER) and
[`COPYING`](COPYING).
