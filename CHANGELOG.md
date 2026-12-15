# Changelog

## 1.0.0

First release.

- Link adjacent chunks into a region with the Chunk Connector, crafted from a sheet of paper and a
  feather. Right-click a block to link its chunk, left-click to unlink. Chunks link edge to edge,
  touching two of your own regions joins them, and unlinking from the middle splits a region in two.
- A region loads, starts running and stops as one, so a machine built across a chunk border never
  has one half running against a frozen other half.
- Regions nearby are outlined in the world while the Connector is held, each in its own colour,
  yours and other players' alike. Pointing at a linked chunk shows its size and owner.
- `/ckc map` draws a chunk grid in the corner; `/ckc inspect` prints the same reading as text, for
  when a result has to be pasted, logged or compared between runs. Both read the same measurement,
  so the drawn grid and the printed one cannot disagree.
- `/ckc admin_panel`, `/ckc access` and `/ckc regions` for operators: every region grouped by who
  linked it, who may link and unlink, and holding regions loaded or stopping without losing any.
- Server-side settings, with identical option names and defaults on both loaders.

Linking claims nothing: it does not protect a chunk or stop anyone building there.

**Not a chunkloader.** A region stays awake only while a player is near it and lets go of everything
once nobody is around.

Earlier history is pre-release and lives in the commit log.
