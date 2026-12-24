# Chunk Connector

Link adjacent chunks so they load, start running and stop as one.
This is meant to fix chunk borders breaking machines. Initially created to fix machines from the 
Create Mod, but should also work with any redstone or modded machine that breaks from chunk borders

Build a machine across a chunk border and it eventually comes back broken: a crane parked somewhere
it should never have stopped, an assembly that kept turning long past its target. This stops that.

## Versions

| Minecraft | JDK | Loaders | Branches |
| --- | --- | --- | --- |
| 26.3 | 25 | NeoForge, Fabric | [`26.3-multiloader`](../../tree/26.3-multiloader), [`26.3-neoforge`](../../tree/26.3-neoforge) |
| 26.2 | 25 | NeoForge, Fabric | [`26.2-multiloader`](../../tree/26.2-multiloader), [`26.2-neoforge`](../../tree/26.2-neoforge) |
| 26.1.2 | 25 | NeoForge, Forge, Fabric | [`26.1-multiloader`](../../tree/26.1-multiloader), [`26.1-neoforge`](../../tree/26.1-neoforge) |
| 1.21.11 | 21 | NeoForge, Forge, Fabric | [`1.21.11-multiloader`](../../tree/1.21.11-multiloader), [`1.21.11-neoforge`](../../tree/1.21.11-neoforge) |
| 1.21.10 | 21 | NeoForge, Forge, Fabric | [`1.21.10-multiloader`](../../tree/1.21.10-multiloader), [`1.21.10-neoforge`](../../tree/1.21.10-neoforge) |
| 1.21.8 | 21 | NeoForge, Forge, Fabric | [`1.21.8-multiloader`](../../tree/1.21.8-multiloader), [`1.21.8-neoforge`](../../tree/1.21.8-neoforge) |
| 1.21.5 | 21 | NeoForge, Fabric | [`1.21.5-multiloader`](../../tree/1.21.5-multiloader), [`1.21.5-neoforge`](../../tree/1.21.5-neoforge) |
| 1.21.3, 1.21.4 | 21 | NeoForge, Fabric | [`1.21.3-multiloader`](../../tree/1.21.3-multiloader), [`1.21.3-neoforge`](../../tree/1.21.3-neoforge) |
| 1.21, 1.21.1 | 21 | NeoForge, Fabric | [`1.21.1-multiloader`](../../tree/1.21.1-multiloader), [`1.21.1-neoforge`](../../tree/1.21.1-neoforge) |

Two branches per Minecraft version. The `-multiloader` branch builds every loader listed for that
version from one set of shared sources, and is where current work lands. The `-neoforge` branch
builds NeoForge alone.

Versions not listed are not supported. NeoForge never shipped a stable build for them, and
these branches follow NeoForge.

Needs to be on the server. Clients need it too, for the outlines, the chunk map and the admin
screen.

## How it works

- Mark the chunks a machine sits on with the **Chunk Connector**, crafted from a sheet of paper and
  a feather. Right-click a block to link its chunk, left-click to unlink it. Chunks have to touch
  edge to edge.
- Linked chunks wake together and sleep together, so the two halves of a build are never in
  different states and never drift apart.
- **It is not a chunkloader.** A linked region stays awake only while a player is somewhere near
  it, and lets go of everything once nobody is around. What it does do is keep the far end of a
  build running while you stand at the near end.
- Regions are outlined in the world while the Connector is held, each in its own colour, with the
  size and owner of whatever you point at shown under the crosshair.
- `/ckc map` puts a chunk map in the corner showing what is loaded and what is actually running.
- `/ckc admin_panel` lists every region on the server grouped by who linked it, with teleport and
  delete, for operators.
- Linking claims nothing. It does not protect chunks or stop anyone building there, so one player
  can link a shared build and everyone else just builds.

Works with any machine that spans a chunk border, not one particular mod's. No dependencies and no
mixins.

Full controls, commands and config options are in the README on each branch.

## Source

This branch holds no code. Every Minecraft version is on its own pair of branches, listed above.

Builds with `./gradlew build`. Each branch carries a `DEVELOPMENT.md` covering the chunk ticket
levels it is built on, and a `TESTING.md` with the procedure for proving it still works.

## Credits

Item artwork and mod icon by [oRandomy](https://www.fiverr.com/orandomy).

## License

[LGPL-3.0-or-later](COPYING.LESSER), with the GPL text it builds on in [`COPYING`](COPYING).

Use it, ship it in a modpack, fork it. A modified version stays open under the same licence. Mods
that only depend on this one are unaffected. For anything the licence does not allow, ask.
