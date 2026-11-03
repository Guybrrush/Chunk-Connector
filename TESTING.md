# Checking it still works

The mod's whole promise is invisible when it's working: nothing breaks. So the only way to know it
is doing anything is to build something that breaks *without* it, and show that it doesn't *with*
it. This is that test, written down so it can be run again after a change.

## The machine

Two identical machines, far enough apart that one is well outside simulation distance when you
stand at the other.

Each is: **an observer clock → a dispenser → a barrel.** The clock is as fast as vanilla goes, so
the item count in the barrel is a direct measure of how many ticks that machine ran for.

Both are started and stopped **together, by wireless redstone, from a point between them** — never
by walking to each in turn, which would hand the second one however long the walk took.

Link the two machines' chunks into one region with the Chunk Linker.

## Running it

1. Fill both dispensers far beyond what the run can consume.
2. Stand in the middle. Start both with the one switch.
3. Move around enough to unload and reload the far end several times.
4. Return to the middle. Stop both with the one switch.
5. Compare the barrels.

**Equal counts mean the two ends ran for the same number of ticks.** With two independent clocks,
that is the start-and-stop-together property measured directly, not inferred.

Then **run the control**: unlink the regions and do it again, identically. The counts should now
differ, and badly. Without this step an equal result only shows the machine works, not that the mod
is why — the chunks could simply have stayed loaded the whole time.

## Variant worth keeping

With the clocks running, log out while standing next to only *one* of the machines, then log back
in and stop them. Counts should still match.

This exercises the login path, which skips the pre-load margin — see the gap section in
`DEVELOPMENT.md`. It is the case most likely to regress.

## What makes a result worthless

- **Either end hit a limit.** If both dispensers ran dry, both barrels hold exactly the number you
  loaded, whatever the timing did. Bound the run by *time*, not by supply, and check afterwards
  that both dispensers still had plenty left.
- **Stopped one at a time.** Any walk between the two ends is handed straight to the second one as
  extra ticks. One switch, from the middle.
- **Simulation distance left high.** The wake margin is `simulationDistance + preloadMarginChunks`,
  so at a high simulation distance a region wakes from dozens of chunks away and the far end never
  goes dormant in either run. Keep simulation distance low — around 5 is plenty. Don't raise *view*
  distance either; it drags simulation distance with it.

## Watch it happen

Run `/ckc map on 20` throughout. The far end should be **green** for the whole linked run, and go
bare within seconds of walking off during the control. If it stays green while unlinked, the chunks
were never leaving simulation range and neither run tested anything.

If the far end is green and the counts still differ, that's a real defect and worth chasing.
