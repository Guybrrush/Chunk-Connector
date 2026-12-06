# Which Minecraft versions this mod works on

A record of what was tested, how, and what broke. Kept because "supports 1.21.x" is a claim, and
this is the evidence for it.

## Three questions, which are not the same question

**Does the source compile against version X?** Answered by a compile probe: build the source
against each NeoForge line and count the errors. Cheap, and it maps the ports that would be
needed.

**Does the built jar run on version X?** Answered by launching a client of that version with the
jar people would actually download, and putting it through the full test loop.

**Do the mod's own data and assets still load?** Recipes, models and textures are versioned on a
separate schedule from the Java API, so they break without a compile error and without a crash.
Minecraft logs the failure, drops the thing, and carries on.

The three give different answers, and the last two are the ones users feel. A changed method
signature is a compile error everywhere in the file, but a `NoSuchMethodError` only on the code
path that calls it. A changed JSON schema is neither. So a mod can fail to compile against a
version and still work on it, compile cleanly and refuse to start, or start perfectly and be
unplayable because its only item has no model.

All three have now happened on this climb. Compile results are a map of the work; run results are
the support claim.

## Compile probe

One build of the **1.21.1 branch's** source against each stable NeoForge line, lowest first.
Parchment disabled, since its mappings are published per Minecraft version and a missing one looks
like a source failure when it is not.

| Minecraft | NeoForge | Result | First error |
|---|---|---|---|
| 1.20.2 | 20.2.93 | tooling | ModDevGradle cannot target it (`artifactManifestEntries`) |
| 1.20.4 | 20.4.253 | 85 errors | `AdminActionPayload` — the payload API |
| 1.20.6 | 20.6.144 | 26 errors | `AdminActionPayload` |
| 1.21 | 21.0.167 | compiles | |
| 1.21.1 | 21.1.268 | compiles | |
| **1.21.3** | 21.3.100 | 6 errors | `AdminService:77` — no suitable method |
| **1.21.4** | 21.4.161 | 6 errors | `AdminService:77` — same |
| 1.21.5 | 21.5.101 | 40 errors | `RegionActivator:90` — `TicketType` reworked |
| 1.21.8 | 21.8.57 | 60 errors | `RegionActivator:90` |
| 1.21.10 | 21.10.64 | 74 errors | `RegionActivator:90` |
| 1.21.11 | 21.11.48 | 142 errors | `AdminActionPayload` |
| 26.1.2 | 26.1.2.130 | 101 errors | `AdminActionPayload` |
| 26.2 | 26.2.0.95 | 101 errors | `AdminActionPayload` |
| 26.3 | 26.3.0.119 | 101 errors | `AdminActionPayload` |

There is **no NeoForge for 1.20.1** — that line is Forge only. NeoForge begins at 1.20.2, where
the tooling will not cooperate, so a NeoForge-only mod effectively starts at 1.20.4.

**The probe's "first error" is the first the COMPILER reached, not the first that matters.** It
sorts by file, which has nothing to do with what a running game touches first. 1.21.5 is the
worked example: the probe blamed `TicketType` at `RegionActivator:90`, and the jar actually dies
in `RegionHighlightRenderer`'s static initialiser, long before any ticket is taken. Read the
column as "there is work in here", not as a diagnosis.

The error counts are not a difficulty ranking either. 1.21.5's 40 are one change — `TicketType`
stopped being generic — hit forty times.

## Run results

The jar built on **this** branch, with `minecraft_version_range` widened while probing so the
loader will accept it, launched on each version through `../Version-Runner` and put through all
three passes: `loading-pass.ps1` (9 assertions), `visual-pass.ps1` (7) and `admin-pass.ps1` (14).

A control run comes first every time. If the runner itself is broken, a failure higher up means
nothing — and on this rung the control was not a formality. See "the instrument broke first".

| Minecraft | NeoForge | Loads | Loading | Visual | Admin |
|---|---|---|---|---|---|
| 1.21.3 | 21.3.100 | yes | 9/9 | 7/7 | 14/14 |
| 1.21.4 | 21.4.161 | yes, with the item model definition | 9/9 | 7/7 | 14/14 |
| 1.21.5 | 21.5.101 | **no** — `NoSuchFieldError: POSITION_COLOR_SHADER` | | | |

**Re-measured after the passes converged.** The five scripts in `testing/` are
byte-identical on every branch now, so their assertion counts are a property of the
scripts rather than of this branch: `loading-pass.ps1` 20, `visual-pass.ps1` 14,
`admin-pass.ps1` 15, `neighbour-pass.ps1` 10.

On this branch, NeoForge 21.3.56 ran 20/20 loading and 14/14 visual, through
`floor-probe.sh neoforge`. The admin and neighbour passes are not part of that gate;
they were run on 1.21.5 and 26.3, which are the versions where the changes to them
could behave differently.

The sentence and table above record the earlier climb, with the pre-convergence scripts,
and are left as they were measured.

**This branch supports `[1.21.3,1.21.4]`.** For 1.21 and 1.21.1 see the `1.21.1-neoforge` branch.
1.21.2 has no stable NeoForge at all, so the boundary between the two branches is clean.

### What 1.21.3 needed

Two compile errors and two data files, none of which overlap.

**`AdminService` — the teleport.** The six-argument `teleportTo(level, x, y, z, yaw, pitch)` is
gone. Its replacement takes a set of axes to treat as relative, so an empty set means absolute,
and a trailing flag for resetting the camera. Dismounting moved inside the call.

**`RegionHighlightRenderer` — the build-height bounds.** `getMinBuildHeight()` and
`getMaxBuildHeight()` became `getMinY()` and `getMaxY()`, and the second is **not** a rename: the
old one was exclusive and the new one is the highest block itself. The curtain needs the old
value, so the port reads `getMaxY() + 1`. A straight rename would have left the curtain a block
short of the build limit, and nothing would have reported it.

**The crafting recipe.** From 1.21.2, `Ingredient` reads a `HolderSet`, which accepts a bare item
id, a `#tag`, or a list. The old `{"item": "minecraft:paper"}` object parses as an empty set and
is rejected with `List is too short: 0`. The recipe is then simply absent.

**The item model definition**, needed for 1.21.4 but added here, since 1.21.3 ignores the
directory entirely and one file covering both beats a second branch.

### Why the loop passed a build that could not be played

The recipe was broken for the whole of 1.21.3's first test run and every assertion passed. On
1.21.4 the Connector had no model at all and rendered as the magenta missing-texture cube, and
the visual pass passed that too.

Both holes are the same shape. The passes **give** themselves the Connector rather than crafting
one, so a missing recipe is invisible to them. And the visual assertions ask whether the frame
*changed*, which a missing-texture cube does as reliably as the real artwork.

`loading-pass.ps1` now reads the game log and fails on any ERROR or WARN naming this mod. That is
deliberately broad: a narrower pattern would have to predict the wording of the next format
change, which is exactly what cannot be predicted. It is the ninth assertion, and it is the one
that catches both.

Broad has a price, paid immediately when the assertion was back-ported to the `1.21.1-neoforge`
branch: it failed at 1.21 on NeoForge rewriting the mod's own `chunkconnector-server.toml`. Not
a mod bug. The config spec differs by version — 21.1 writes 1144 bytes where 21.0 writes 1097 —
so each version rejects the other's file, and the `Version-Runner` run directory is shared by
every version the climb tests. Both passes now delete that file along with their world, so a run
starts from the spec of the version under test. The assertion itself was left alone: it cannot
know which warnings are furniture, and the moment it starts knowing is the moment it stops
catching things.

### Why 1.21.4 needed a file rather than a port

The same six compile errors as 1.21.3, fixed by the same two edits, so no new Java at all. What it
needed was `assets/chunkconnector/items/chunk_linker.json`.

From 1.21.4 an item no longer picks up `models/item/<id>.json` by name. It needs a model
*definition* naming the model to use, and without one the game logs `No model loaded for default
item ID` and draws the missing-texture cube. Everything below 1.21.4 ignores the directory, so the
file is inert there.

### Why 1.21.5 fails

```
Failed to register automatic subscribers. ModID: chunkconnector
java.lang.NoSuchFieldError: Class net.minecraft.client.renderer.RenderStateShard does not have
member field 'RenderStateShard$ShaderStateShard POSITION_COLOR_SHADER'
	at com.chunkconnector.client.RegionHighlightRenderer.<clinit>(RegionHighlightRenderer.java:160)
```

1.21.5 replaced the shader-state system with render pipelines, and the named shader shards went
with it. This is in a **static initialiser**, so it fires while FML is still registering the mod's
event subscribers, before any of the mod's own code has run. Everything afterwards is NeoForge
refusing to send events to a broken mod.

Note what the probe said about this version: 40 errors, first at `RegionActivator:90`, the
`TicketType` rework. That work is real and still waiting, but it is not what stops the jar. The
renderer does, and it does so first.

So the next branch has two jobs, in this order: the render pipeline rewrite, then the ticket
rework — which touches how the mod holds chunks, the mod's entire job, and is a design decision
rather than a port.

### The instrument broke first

Before any of the above could be believed, the Dev Harness had to survive 1.21.3, and it did not.
Three separate breaks, caught by running the harness **alone** on the new version before the mod
was ever installed:

| What | Symptom |
|---|---|
| `new GameRules()` gained a `FeatureFlagSet` argument | `NoSuchMethodError`, world creation refused outright |
| `Minecraft.getToasts()` became `getToastManager()` | would have left stray toasts in captures |
| `createFreshLevel`'s `Function` parameter changed type | **answered `OK`, then failed on another thread** |

The third is the one worth remembering. Erasure means the *method's* descriptor is identical
either way, so the call resolved; what did not survive was the lambda, whose compiler-generated
bridge cast the argument to 1.21.1's `RegistryAccess`. The resulting `ClassCastException` was
raised inside vanilla's own world-loading code and blamed on vanilla by the stack trace, seconds
after the harness had already replied "creating".

Had the mod been installed for that run, the obvious reading would have been that the mod broke
world loading on 1.21.3. It did not; the measuring device did.

The harness is therefore **one jar for every version**, with the handful of genuine differences
confined to `Compat.java`, rather than a branch per version. Two reasons. A rebuilt-per-version
instrument changes at the same moment the mod does, which is precisely the ambiguity this whole
setup exists to remove. And the harness keeps learning things about testing — that a booting
client accepts commands and silently does nothing, that a paused client swallows clicks — which
are true at every version and would otherwise need back-porting to every branch forever.

### The admin panel, which used to be the gap on this page

This section used to say the panel's buttons were never pressed, and that the rewritten
`teleportTo` was correct only by reading vanilla's source — weaker evidence than anything else
here. The harness grew `mouse` and `key`, and `admin-pass.ps1` now presses them.

The teleport is the one that mattered. The new call takes a set of axes to treat as **relative**,
so the port's whole correctness rests on that set being empty: pass a non-empty one and the
player lands at the anchor *plus* wherever they already were. The pass asserts the absolute
destination, which is what distinguishes the two.

Two things in it are about the test rather than the mod:

- **One click is aimed at empty panel space and asserts `handled=false`.** The harness returns
  `Screen.mouseClicked`'s own answer about whether anything took the click, and every other
  assertion here leans on it. If it were always true, the pass would be theatre.
- **The coordinates are computed, not pasted.** They come from the panel's layout rules and the
  live GUI scale read back from `status`, so the pass does not quietly depend on one window size
  having been used when the numbers were first read off a screenshot.

The delete confirmation is wall-clock, not ticks: two clicks more than three seconds apart re-arm
instead of confirming, the region survives, and nothing reports an error. The pass was written
that way the first time and passed for the wrong reason until the screenshot was checked.

## What is still not covered

**Permission.** Every `AdminService` entry point re-checks that the caller may act, because a
packet is not a command and anything can send one. Proving that needs a second, unprivileged
client, and the harness drives one.

*(The panel on 1.21 and 1.21.1 used to be listed here. `admin-pass.ps1` has since been
back-ported to the `1.21.1-neoforge` branch, where the older six-argument `teleportTo` overload
passes the same assertions. No count here: the passes are byte-identical on every branch now, so
their counts are a property of the scripts and are recorded once, under "Run results".)*
