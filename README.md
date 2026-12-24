# Chunk Connector

Link adjacent chunks so they load, start running and stop as one.

Minecraft 1.21.11, for NeoForge, Forge and Fabric.

> **Multiloader branch**, building NeoForge, Forge and Fabric from one set of shared sources.
> [`1.21.11-neoforge`](../../tree/1.21.11-neoforge) is the NeoForge-only branch for the same Minecraft version.
> [`main`](../../tree/main) lists every version and branch.

## What it does

Chunks start and stop running independently. A machine built across a chunk border does not. One
half wakes while the other stays frozen, the awake half runs on alone, and nothing puts the two back
in step: a crane parked where it should never have stopped, an assembly that kept turning past its
target. The error is permanent and it adds up every time you walk away.

Marking the chunks a machine sits on makes them wake and sleep together.

**This is not a chunkloader.** A linked region stays awake only while a player is near it, and lets
go of everything once nobody is around. What it does is keep the far end of a build running while
you stand at the near end.

## Using it

Craft a Chunk Connector from a sheet of paper and a feather, in any arrangement, and hold it.

- **Right-click** a block to link its chunk
- **Left-click** a block to unlink it
- Chunks have to touch edge to edge
- Touching two of your own regions joins them into one
- Unlinking a chunk from the middle splits a region in two, and each half then runs on its own, so
  anything built across the split stops keeping step

Holding the Connector quadruples your reach, to 18 blocks. Normal reach is 4.5, barely a quarter of
a chunk. From a chunk border the far edge of the next chunk over is exactly 16 blocks away, so 18
clears a full chunk span without stepping onto it.

Regions nearby are outlined in the world while the Connector is held, each in its own colour, yours
and other players' alike. Pointing at a linked chunk shows its size and owner under the crosshair:

```
17/32 — Steve
```

Linking claims nothing. It does not protect the chunks or stop anyone building there, so one player
can link a shared build and everyone else just builds.

## Commands

| Command | Who | What |
| --- | --- | --- |
| `/ckc map on [radius]` | anyone | chunk map in the corner, showing what is loaded and what is running |
| `/ckc map off` | anyone | hide it |
| `/ckc inspect [radius]` | anyone | the same reading as text in chat, plus a line per region |
| `/ckc admin_panel` | operators | every region on the server, grouped by who linked it |
| `/ckc access <mode>` | operators | who may link and unlink |
| `/ckc regions enable\|disable` | operators | hold regions loaded, or stop without losing any |

Each cell on the map is a chunk. The fill is what it belongs to, grey for unlinked and otherwise the
region's own colour. The dot is what it is doing.

| Dot | Meaning |
| --- | --- |
| *(none)* | not loaded |
| red | loaded, but nothing in it is running |
| yellow | partly running, the border around a live region |
| green | fully running |

A healthy region reads as a patch of one colour with a green dot in every chunk, ringed in yellow.

`radius` goes up to 32, for a 65x65 grid, since a region is easily longer than the default map.

`/ckc inspect` prints the same reading as text, for when a result has to be pasted, logged or
compared between two runs. Both read the same measurement, so the printed grid and the drawn one
cannot disagree. `.` is an unloaded chunk, `L` loaded with nothing running, `B` partly running and
`E` fully running, which is the order of the dots above. Its radius defaults to 4 and stops at 8,
because every row goes to chat as its own line. A summary line follows for each region in the
dimension, including regions well outside the grid.

## Settings

Server-side, in `chunkconnector-server.toml` on NeoForge and Forge. The two loaders put that file
in different places:

| Loader | Where the file is created |
| --- | --- |
| NeoForge | `config/`, next to the server jar. One file for every world the server runs |
| Forge | the world's own `serverconfig/` folder. A separate file per world |

- Both register it the same way, as a `SERVER` spec, and the loaders resolve that differently.
  Measured on a fresh 1.21.10 dedicated server of each: NeoForge wrote only the global file, Forge
  only the per-world one
- Single player splits the same way, `.minecraft/config/` on NeoForge and the save's own
  `serverconfig/` on Forge
- Several worlds run from one NeoForge server therefore share a config. On Forge and Fabric they
  are separate automatically

**Fabric keeps a different file in a different place.** Fabric has no config system to register a
spec with, so the mod writes its own `serverconfig/chunkconnector-server.json` inside the world
folder: JSON rather than TOML, per-world only, with no global default behind it. Option names and
defaults are the same.

| Option | Default | Meaning |
| --- | --- | --- |
| `accessMode` | `OWNER` | `EVERYONE`, `OWNER` (owner or an operator removes), or `OPS_ONLY` |
| `regionsEnabled` | `true` | Whether linked regions are actually held loaded |
| `maxRegionSize` | 32 | Most chunks allowed in one region |
| `maxChunksPerPlayer` | -1 | Most linked chunks one player may hold in total, across every dimension. `-1` for no limit |
| `preloadMarginChunks` | 4 | How far out a region starts waking up, beyond your own loading range |

- `accessMode` and `regionsEnabled` can also be set in game, with `/ckc access` and
  `/ckc regions`. The change is written through to the file, so it survives a restart
- `preloadMarginChunks` is not a performance setting. Regions start waking before you are close
  enough to load them yourself, which is what lets the whole thing start on one tick. Inert chunks
  cost almost nothing, so set it higher rather than lower when in doubt
- `maxChunksPerPlayer` is a separate ceiling from `maxRegionSize`, not a refinement of it. One
  bounds a machine, the other a player, and a 32 chunk limit per region does nothing about twenty
  regions of thirty-two. It counts every dimension and applies to operators too. Lowering it
  refuses new links rather than touching regions that already exist

## Compatibility

- No dependencies
- No mixins. It works through Minecraft's own chunk loading rather than by intercepting anything,
  so it should sit alongside other mods, performance mods included
- Works with any machine that spans a chunk border, not one particular mod's
- Needs to be on the server. Clients need it too, for the outlines, the chunk map and the admin
  screen

## Building

JDK 21, then `./gradlew build`.

- [`DEVELOPMENT.md`](DEVELOPMENT.md) covers how it works inside
- [`TESTING.md`](TESTING.md) is the procedure for checking it does what it claims

## Credits

Item artwork and mod icon by [oRandomy](https://www.fiverr.com/orandomy).

## License

[LGPL-3.0-or-later](COPYING.LESSER), with the GPL text it builds on in [`COPYING`](COPYING).

Use it, ship it in a modpack, fork it. A modified version stays open under the same licence. Mods
that only depend on this one are unaffected. For anything the licence does not allow, ask.
