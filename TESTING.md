# Checking it still works

The mod's whole promise is invisible when it's working: nothing breaks. So the only way to know it
is doing anything is to build something that breaks *without* it, and show that it doesn't *with*
it. Two tests follow: one that reproduces the real failure, and one that measures.

## The real one: a Create crane on a sequenced gearshift

**This test needs Create. The mod does not.** Chunk Connector acts on Minecraft's own chunk
loading, so it covers any machine that spans a chunk border, whatever built it. Create is used here
only because it makes the failure quick to build and impossible to miss: a sequenced gearshift
counts out instructions to an assembly that never performed them, and the result is visibly,
permanently wrong. A vanilla redstone machine split across a border drifts out of step in exactly
the same way, just less legibly.

This is the failure the mod was written for, so it is the test that matters.

A Create crane that fetches a stack at point A, rotates to point B, lowers a rope, breaks the
stack, and returns — driven on a loop by a **sequenced gearshift**, with the gearshift and the
assembly it drives in **different chunks**.

Put the gearshift where you will be standing and the assembly far enough away to leave your own
range. That way the counter keeps running while the thing it commands is frozen, which is the crane
bug exactly: the sequencer counts out instructions the assembly never performed, and nothing
re-syncs them afterwards.

Run it unlinked first and break it. Then link the chunks into one region and fail to break it.

**Result as of the last run: broke on the first attempt unlinked, and would not break linked.**

Verify the asymmetry actually happened rather than assuming it — `/ckc map on` should show the
gearshift's chunk green and the assembly's chunk bare during the unlinked run. If both stay green
you were never far enough out, and a passing linked run proves nothing.

## The measured one: two clocks

Two identical machines, far enough apart that one is well outside simulation distance when you
stand at the other.

Each is: **an observer clock → a dispenser → a barrel.** The clock is as fast as vanilla goes, so
the item count in the barrel is a direct measure of how many ticks that machine ran for.

Both are started and stopped **together, by wireless redstone, from a point between them** — never
by walking to each in turn, which would hand the second one however long the walk took.

Everything in this one is vanilla except the wireless switch; Create's redstone link is one way to
get one, and any mod's equivalent does the job.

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

## The scripted passes, and what is not in this repository

`testing/` holds a script for each area the procedure above covers by hand, and `VERSIONS.md`,
which records what every Minecraft version needed and what was measured on it.

Those scripts are driven by two instruments that sit beside this repository and are not
distributed with it:

- **Dev-Harness** drives a running game over a local socket, sending commands and capturing
  frames. It opens that socket from each loader's client entrypoint only, deliberately, so a
  dedicated server running it gains no listening port. The mod itself opens no port at all, on
  either side.
- **Version-Runner** launches a given Minecraft and loader version and puts the passes through
  it, which is how the version floors in `VERSIONS.md` were measured rather than guessed.

Relative paths under `../Dev-Harness/` and `../Version-Runner/` in `testing/` refer to those
working copies. They are instruments for developing this mod rather than parts of it, so a
clone of this repository gets the pass scripts but not the things that run them.

The procedure above needs none of it, and it is the one that shows the mod does what it claims.

`/ckc inspect` is the text form of the chunk map, and it exists because a colour cannot be
asserted on or diffed between two runs. It is open to anyone and reveals nothing the overlay
does not already draw, so it ships rather than being gated.
