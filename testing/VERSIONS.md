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
| 1.20.4 | 20.4.253 | 85 errors | `AdminActionPayload` â the payload API |
| 1.20.6 | 20.6.144 | 26 errors | `AdminActionPayload` |
| 1.21 | 21.0.167 | compiles | |
| 1.21.1 | 21.1.268 | compiles | |
| 1.21.3 | 21.3.100 | 6 errors | `AdminService:77` â no suitable method |
| 1.21.4 | 21.4.161 | 6 errors | `AdminService:77` â same |
| **1.21.5** | 21.5.101 | 40 errors | `RegionActivator:90` â `TicketType` reworked |
| 1.21.8 | 21.8.57 | 60 errors | `RegionActivator:90` |
| 1.21.10 | 21.10.64 | 74 errors | `RegionActivator:90` |
| 1.21.11 | 21.11.48 | 142 errors | `AdminActionPayload` |
| 26.1.2 | 26.1.2.130 | 101 errors | `AdminActionPayload` |
| 26.2 | 26.2.0.95 | 101 errors | `AdminActionPayload` |
| 26.3 | 26.3.0.119 | 101 errors | `AdminActionPayload` |

There is **no NeoForge for 1.20.1** â that line is Forge only. NeoForge begins at 1.20.2, where
the tooling will not cooperate, so a NeoForge-only mod effectively starts at 1.20.4.

**The probe's "first error" is the first the COMPILER reached, not the first that matters.** It
sorts by file, which has nothing to do with what a running game touches first. 1.21.5 is the
worked example: the probe blamed `TicketType` at `RegionActivator:90`, and the jar actually dies
in `RegionHighlightRenderer`'s static initialiser, long before any ticket is taken. Read the
column as "there is work in here", not as a diagnosis.

The error counts are not a difficulty ranking either. 1.21.5's 40 are one change â `TicketType`
stopped being generic â hit forty times.

**And the counts go stale the moment a port lands.** Every number above was measured against the
*1.21.1 branch's* source. Compiling the ported 1.21.3 source against 1.21.5 gave **17** errors,
not 40, because the 1.21.3 and 1.21.4 work had already fixed several of them. Two of those 17
clusters the probe had never mentioned at all â the NBT accessors returning `Optional`, and
`Item.appendHoverText` â since the probe only ever reported the first error per file.

So the table is a map drawn from one starting point. It says where work is, not how much is left
from where the climb has actually reached.

### A fourth question, found at 1.21.8

The three above are all about symbols: does the name exist, at compile time or at run time.
1.21.8 fails this branch's jar in a way none of them would catch.

```
Cannot register listeners for abstract class
net.neoforged.neoforge.client.event.RenderLevelStageEvent.
Register a listener to one of its subclasses instead!
```

Every symbol resolves. `RenderLevelStageEvent` exists, the method signature is unchanged, the
class loads. What changed is a **runtime contract**: the event became abstract, and NeoForge now
refuses a listener registered against it rather than against a concrete subclass. The jar is
rejected during subscriber registration, before any of the mod's own code runs â the same point
in startup where 1.21.5 rejected the 1.21.3 jar, but for a reason of a completely different kind.

A compile probe cannot see this, because the old spelling still compiles.

## Run results

The jar built on **this** branch, with `minecraft_version_range` widened while probing so the
loader will accept it, launched on each version through `../Version-Runner` and put through all
three passes: `loading-pass.ps1` (9 assertions), `visual-pass.ps1` (7) and `admin-pass.ps1` (14).

A control run comes first every time. If the runner itself is broken, a failure higher up means
nothing â and on this rung the control was not a formality. See "the instrument broke first".

| Minecraft | NeoForge | Loads | Loading | Visual | Admin |
|---|---|---|---|---|---|
| 1.21.5 | 21.5.101 | yes | 9/9 | 7/7 | 14/14 |
| 1.21.8 | 21.8.57 | **no** â `RenderLevelStageEvent` is abstract now | | | |

**Re-measured after the passes converged.** The five scripts in `testing/` are
byte-identical on every branch now, so their assertion counts are a property of the
scripts rather than of this branch: `loading-pass.ps1` 20, `visual-pass.ps1` 14,
`admin-pass.ps1` 15, `neighbour-pass.ps1` 10.

On this branch, NeoForge 21.5.79 ran 20/20 loading, 14/14 visual, 15/15 admin and 10/10
neighbour.

The floor probe used to skip this branch: its table probes 21.5.74 while the branch floored
at `[21.5.79,)`, and a build below an existing floor is refused by the loader rather than
by the API, so probing it would have measured the floor instead of the mod. Those four runs
were driven by hand at 21.5.79 for that reason.

Both have since changed. The floor is now `[21.5.74,)` - see the mod-bus note below - so the
probe's rung is no longer below it, and `run-passes.sh` has measured all four passes at both
21.5.74 and 21.5.101.

The sentence and table above record the earlier climb, with the pre-convergence scripts,
and are left as they were measured.

**This branch supports `[1.21.5]` exactly, and the boundary is clean on both sides.** NeoForge
never shipped a stable 1.21.6 or 1.21.7 â the release lines go 21.5 straight to 21.8 â so there
is no version between this branch and the next one to argue about. The same thing happened at
1.21.2, below the `1.21.3-neoforge` branch.

For 1.21.3 and 1.21.4 see `1.21.3-neoforge`; for 1.21 and 1.21.1, `1.21.1-neoforge`.

### What 1.21.5 needed

Seventeen compile errors in five files, which came down to four unrelated changes plus a tooltip
signature. No data or asset changes at all this time â the recipe schema and the item model
definition added for 1.21.4 both carried over untouched.

**`RegionHighlightRenderer` â the render pipeline.** This is the one that stopped the jar. 1.21.5
replaced the shader-state system with pipelines, and most of the old `CompositeState` moved
wholesale into one: the shader pair, blend function, depth test, culling, write masks, vertex
format and draw mode. What stays on `CompositeState` is the part that is not GPU state â the
layering and output target. The pipeline is built from vanilla's `DEBUG_FILLED_SNIPPET` plus the
two deviations the curtain needs, `withCull(false)` and `withDepthWrite(false)`, and has to be
handed to NeoForge through `RegisterRenderPipelinesEvent` or it has no compiled program behind it.

**`RegionActivator` â the ticket rework.** `TicketType` stopped being generic and became a
*registry object*: a record of timeout, persistence and `TicketUse`, registered through a
`DeferredRegister`. `addRegionTicket(type, pos, distance, value)` became
`addTicketWithRadius(type, pos, radius)`.

The arithmetic is unchanged â `addTicketWithRadius` computes `ChunkLevel.byStatus(FULL) - radius`,
which is exactly what "distance" meant before â so radius 0 and radius 2 still mean level 33 and
level 31, and the whole mechanism argument in `RegionActivator`'s class comment survives intact.
The ticket's `value` argument is gone, and nothing is lost with it: tickets now live in a per-chunk
list and are deduplicated by type and level, which is what the value and its comparator existed to
do.

1.21.5 also split ticket bookkeeping into a loading tracker and a simulation tracker, so
"load but do not simulate" is now *declarable* through `TicketUse.LOADING` rather than something
you get by choosing the right level. That makes a two-ticket-type design look like the intended
way to express WARMING and ACTIVE. The mod deliberately does not use it â both phases share one
`LOADING_AND_SIMULATION` type â and the reasoning is written out in `RegionActivator`. Briefly: the
two designs produce the same chunk states, and the single-type one keeps the atomic promotion a
matter of re-minimising one list rather than two trackers converging.

**`RegionStore` and `ChunkRegion` â SavedData became codec-based.** The `save(CompoundTag,
Provider)` hook is gone entirely; a `SavedData` is now declared by a `SavedDataType` holding an id,
a constructor and a `Codec`. This is a rewrite rather than an adjustment, and it is the change with
the most room to go quietly wrong, so two things about it are worth stating:

- **The on-disk format is unchanged.** `putUUID` wrote an `IntArrayTag` of four ints and
  `UUIDUtil.CODEC` is `Codec.INT_STREAM` over the same four; `putLongArray` wrote a `LongArrayTag`
  and `Codec.LONG_STREAM` goes through `NbtOps.createLongList`, which builds one. The field names
  and the save-file id are kept for the same reason. A world written by the 1.21.3 branch still
  loads here.
- **Decoding goes through `addRegion`, not straight into the maps.** The chunk index is derived
  state, and a codec that filled `regions` directly would load a world where `regionAt` returned
  null for every chunk â every region present in the admin panel and none of them owning anything.

**`ChunkLinkerItem.appendHoverText`** takes a `Consumer<Component>` instead of a `List`, plus a
`TooltipDisplay`. The tooltip lines are the item's own instructions rather than the display of a
data component, so nothing in `TooltipDisplay` applies to them.

**Needed after all, and the warning is the price.** `@EventBusSubscriber`'s `bus` argument is
deprecated for removal, and by 1.21.5 the real annotation has only `value` and `modid` — `bus`
survives as a compatibility shim. `AutomaticEventSubscriber` picks the bus **per method** by
testing the event for `IModBusEvent`, which would let one class hold both a game-bus render
listener and a mod-bus pipeline listener. It does that only from 21.5.79. Below that the
deprecated argument is the only thing deciding, so it is passed in both `Payloads` and
`ClientModBus` — and the two compile warnings each of them raises are what buys the bottom of
this branch's range.

**That floor was the mod's own, and it has been removed.** Picking the bus per method arrived
between NeoForge 21.5.78 and 21.5.79. While `RegionHighlightRenderer` held the pipeline listener
alongside its render listeners, 21.5.78 and every final below it refused the mod outright —
`RegisterRenderPipelinesEvent` reached the common bus and the client died during mod loading with
`IllegalArgumentException: IModBusEvent events are not allowed on the common NeoForge bus! Use a
mod bus instead.` Same Minecraft version, same declared Minecraft range: the `minecraft` pin
decides which NeoForge *line* can load the jar and says nothing about where in that line. Found by
binary search over the line's finals, not assumed. That gave `[21.5.79,)`.

**What the search measured was the arrangement, not the API.** `ClientModBus` now holds the
mod-bus listener on its own, as `NeoForgeClientModBus` already did on 1.21.5-multiloader — which
is why that branch floored at 21.5.74 while this one refused five builds it could have taken. The
range is now `[21.5.74,)`, and 21.5.74 is the oldest build this line published, so nothing is left
below it to refuse.

Measured at both ends rather than inferred from the sibling branch, because splitting a class is
exactly the change that fixes the old build and quietly breaks the new one:

| NeoForge | loading | visual | admin | neighbour |
| --- | --- | --- | --- | --- |
| 21.5.74 (new floor, oldest published) | 20/20 | 14/14 | 15/15 | 10/10 |
| 21.5.101 (what it builds against) | 20/20 | 14/14 | 15/15 | 10/10 |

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
a mod bug. The config spec differs by version â 21.1 writes 1144 bytes where 21.0 writes 1097 â
so each version rejects the other's file, and the `Version-Runner` run directory is shared by
every version the climb tests. Both passes now delete that file along with their world, so a run
starts from the spec of the version under test. The assertion itself was left alone: it cannot
know which warnings are furniture, and the moment it starts knowing is the moment it stops
catching things.

### Why 1.21.8 fails

```
Failed to register automatic subscribers. ModID: chunkconnector
java.lang.IllegalArgumentException: Cannot register listeners for abstract class
net.neoforged.neoforge.client.event.RenderLevelStageEvent.
Register a listener to one of its subclasses instead!
```

`RenderLevelStageEvent` is a concrete class at 1.21.5, carrying a `Stage` field that a listener
checks at the top of the method. At 1.21.8 it is abstract with a concrete subclass per stage, and
the stage check is replaced by subscribing to `RenderLevelStageEvent.AfterParticles` directly.

**The two spellings do not overlap**, which is what forces a new branch rather than a shared
file: the subclass does not exist at 1.21.5, and the bare class is rejected at 1.21.8. This is
unlike the item model definition at 1.21.4, which earlier versions simply ignored.

So the next branch's first job is that listener. What follows it is unknown â the compile probe's
60 errors for 1.21.8 were measured against the 1.21.1 source and are stale by three ports, and in
any case this failure is of a kind the probe cannot see at all.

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

**And it broke again at 1.21.5**, in a way worth recording because the control run *missed* it.

`Inventory.selected` was a public field up to 1.21.4 and the harness assigned it directly. At
1.21.5 the field is private, behind `setSelectedSlot`/`getSelectedItem`. Making a public field
private is not a compile error for an already-built jar â it is an `IllegalAccessError` thrown at
the call â so the harness loaded fine and failed only when `hold` was used.

The control run should have caught it and did not, for an embarrassing reason: the control sent
`hold minecraft:stone`, which is not what `hold` takes. The harness correctly answered *"hold
needs a hotbar slot, 0-8"*, the refusal was read as the verb working, and the real failure waited
for the mod's own loading pass to find it.

The lesson is narrow and worth having: **a verb that refuses bad input has not been tested.** A
control has to drive each verb the way the passes drive it â `hold 0`, not `hold <an item>` â or
it only proves the argument parsing works, which is the part that never breaks across versions.

Both fixes live in `Compat.java`, and both were then re-checked on 1.21.1, where the field path
is the one that runs. That re-check is not optional: the whole premise of one harness jar is that
a change made for a new version does not quietly break an old one.

The harness is therefore **one jar for every version**, with the handful of genuine differences
confined to `Compat.java`, rather than a branch per version. Two reasons. A rebuilt-per-version
instrument changes at the same moment the mod does, which is precisely the ambiguity this whole
setup exists to remove. And the harness keeps learning things about testing â that a booting
client accepts commands and silently does nothing, that a paused client swallows clicks â which
are true at every version and would otherwise need back-porting to every branch forever.

### The admin panel, which used to be the gap on this page

This section used to say the panel's buttons were never pressed, and that the rewritten
`teleportTo` was correct only by reading vanilla's source â weaker evidence than anything else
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
