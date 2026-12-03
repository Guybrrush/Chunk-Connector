# Chunk Connector

Link adjacent chunks together so they load, start running, and stop as one.

Build a machine across a chunk border and it will eventually come back broken — a crane parked
somewhere it should never have stopped, an assembly that kept turning long past its target. This
stops that.

## Download

| Minecraft | Loader |
| --- | --- |
| 26.3 | NeoForge |
| 26.2 | NeoForge |
| 26.1.2 | NeoForge |
| 1.21.11 | NeoForge |
| 1.21.10 | NeoForge |
| 1.21.8 | NeoForge |
| 1.21.5 | NeoForge |
| 1.21.3 – 1.21.4 | NeoForge |
| 1.21 – 1.21.1 | NeoForge |

No 1.21.2, 1.21.6, 1.21.7 or 1.21.9: NeoForge never shipped a stable build for any of them, so
the gaps between these branches are gaps in the loader rather than in this mod.

26.1.2 is where Minecraft's version numbering changes: 1.21.11 is the last of the 1.21 line and
26.1 is the first above it, so those two branches are adjacent despite the jump. **Every 26.x
branch needs Java 25**, which is what Mojang ships from those versions; every 1.21 branch runs
on 21.

Not published yet. Build it from the branch below in the meantime.

Needs to be on the server. Clients need it too, for the outlines, the chunk map and the admin
screen.

## What it does

- Mark the chunks a machine sits on with the **Chunk Linker**. Right-click to link a chunk,
  left-click to unlink it. They have to touch edge to edge.
- Linked chunks wake together and sleep together, so the two halves of a build are never in
  different states and never drift apart.
- **It isn't a chunkloader.** A linked region only stays awake while a player is somewhere near
  it, and lets go of everything once nobody is around. What it does do is keep the *far* end of
  your build running while you're standing at the near end.
- Regions are outlined in the world while you hold the Linker, each in its own colour, with the
  size and owner of whatever you point at shown under your crosshair.
- `/ckc map` puts a chunk map in the corner showing what's loaded and what's actually running —
  the quickest way to see whether a region is doing what you think.
- `/ckc admin_panel` lists every region on the server grouped by who linked it, with teleport and
  delete, for operators.
- Linking claims nothing. It doesn't protect chunks or stop anyone building there, so one person
  can link a shared build and everyone else just builds.

Works with any machine that spans a chunk border, not one particular mod's. No dependencies and no
mixins.

Full controls, commands and config options are in the README of each version:
**[26.3](../../tree/26.3-neoforge)** · **[26.2](../../tree/26.2-neoforge)** · **[26.1.2](../../tree/26.1-neoforge)** · **[1.21.11](../../tree/1.21.11-neoforge)** · **[1.21.10](../../tree/1.21.10-neoforge)** · **[1.21.8](../../tree/1.21.8-neoforge)** · **[1.21.5](../../tree/1.21.5-neoforge)** · **[1.21.3 – 1.21.4](../../tree/1.21.3-neoforge)** · **[1.21 – 1.21.1](../../tree/1.21.1-neoforge)**

## Source

This branch holds no code. Each Minecraft version is on its own branch.

- [`26.3-neoforge`](../../tree/26.3-neoforge) — Minecraft 26.3, JDK 25
- [`26.2-neoforge`](../../tree/26.2-neoforge) — Minecraft 26.2, JDK 25
- [`26.1-neoforge`](../../tree/26.1-neoforge) — Minecraft 26.1.2, JDK 25
- [`1.21.11-neoforge`](../../tree/1.21.11-neoforge) — Minecraft 1.21.11, JDK 21
- [`1.21.10-neoforge`](../../tree/1.21.10-neoforge) — Minecraft 1.21.10, JDK 21
- [`1.21.8-neoforge`](../../tree/1.21.8-neoforge) — Minecraft 1.21.8, JDK 21
- [`1.21.5-neoforge`](../../tree/1.21.5-neoforge) — Minecraft 1.21.5, JDK 21
- [`1.21.3-neoforge`](../../tree/1.21.3-neoforge) — Minecraft 1.21.3 and 1.21.4, JDK 21
- [`1.21.1-neoforge`](../../tree/1.21.1-neoforge) — Minecraft 1.21 and 1.21.1, JDK 21

Builds with `./gradlew build`. Each branch has a `DEVELOPMENT.md` covering the chunk ticket levels
it's built on, and a `TESTING.md` with the procedure for proving it still works.

## License

[LGPL-3.0-or-later](COPYING.LESSER), with the GPL text it builds on in [`COPYING`](COPYING).

Use it, ship it in a modpack, fork it. If you distribute a modified version, that version stays
open under the same licence. Mods that just depend on this one are unaffected. If you want to do
something the licence doesn't allow, ask.
