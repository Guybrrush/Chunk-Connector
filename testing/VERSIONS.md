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
| 1.21.3 | 21.3.100 | 6 errors | `AdminService:77` — no suitable method |
| 1.21.4 | 21.4.161 | 6 errors | `AdminService:77` — same |
| 1.21.5 | 21.5.101 | 40 errors | `RegionActivator:90` — `TicketType` reworked |
| 1.21.8 | 21.8.57 | 60 errors | `RegionActivator:90` |
| **1.21.10** | 21.10.64 | 74 errors | `RegionActivator:90` |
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

**And the counts go stale the moment a port lands.** Every number above was measured against the
*1.21.1 branch's* source. Compiling the ported 1.21.3 source against 1.21.5 gave **17** errors,
not 40, because the 1.21.3 and 1.21.4 work had already fixed several of them. Two of those 17
clusters the probe had never mentioned at all — the NBT accessors returning `Optional`, and
`Item.appendHoverText` — since the probe only ever reported the first error per file.

So the table is a map drawn from one starting point. It says where work is, not how much is left
from where the climb has actually reached.

### A fourth question, found when 1.21.8 rejected the 1.21.5 jar

The three above are all about symbols: does the name exist, at compile time or at run time. The
1.21.5 jar failed on 1.21.8 in a way none of them would catch.

```
Cannot register listeners for abstract class
net.neoforged.neoforge.client.event.RenderLevelStageEvent.
Register a listener to one of its subclasses instead!
```

Every symbol resolved. `RenderLevelStageEvent` existed, the method signature was unchanged, the
class loaded. What changed was a **runtime contract**: the event became abstract, and NeoForge
refuses a listener registered against it rather than against a concrete subclass. The jar was
rejected during subscriber registration, before any of the mod's own code ran — the same point in
startup where 1.21.5 had rejected the 1.21.3 jar, but for a reason of a completely different kind.

A compile probe cannot see this, because the old spelling still compiles.

### A fifth, which is about return types

Also worth separating out, because it bit the **harness** rather than the mod and is invisible in
a diff. `Window.getGuiScale()` returns `double` up to 1.21.5 and `int` at 1.21.8. Same name, same
empty argument list; one word changed in the source.

But the return type is part of the JVM method descriptor, so an already-compiled call asks for
`()D`, 1.21.8 offers only `()I`, and the result is a `NoSuchMethodError` thrown at the call site.
A rename at least announces itself at compile time on the next build. A return-type change
compiles identically forever and only fails in a jar built against the older version — which is
exactly the situation every entry in the Run results table above is testing.

### A sixth, where the replacement cannot be written down

1.21.10 added one more, and it is the hardest to work around. `mouseClicked(double, double, int)`
became `mouseClicked(MouseButtonEvent, boolean)` — not a rename and not an added parameter, but
*loose primitives replaced by a record class that did not exist in the older version*.

The difference matters for anything that must run on both. A rename can be handled by trying two
names; an added parameter, by trying two signatures. Here the new call needs an instance of
`MouseButtonEvent`, so a jar that also has to run on 1.21.8 cannot even name the type — the fix
has to reflect on the **constructor** before it can reflect on the method. Source being ported
to a single version never sees this; one artifact spanning versions always does.

It cost the harness four shims. See "the instrument broke first".

## Run results

The jar built on **this** branch, with `minecraft_version_range` widened while probing so the
loader will accept it, launched on each version through `../Version-Runner` and put through all
three passes: `loading-pass.ps1` (9 assertions), `visual-pass.ps1` (8) and `admin-pass.ps1` (14).

A control run comes first every time, now as a script: `../Dev-Harness/control-pass.ps1`, run with
the mod absent. If the instrument is broken, a failure higher up means nothing — and on the
previous rung it found four breaks before the mod was installed, on this one four more. See "the
instrument broke first".

| Minecraft | NeoForge | Loads | Loading | Visual | Admin |
|---|---|---|---|---|---|
| 1.21.10 | 21.10.64 | yes | 20/20 | 14/14 | 15/15 |
| 1.21.11 | 21.11.48 | yes | 20/20 | 14/14 | 15/15 |

THE NEOFORGE-ONLY BRANCHES ARE A SEPARATE FAMILY. `1.21.1-neoforge` through `26.3-neoforge` carry
five scripts, identical to each other and NOT to these: they predate strict mode, the
PASS-COMPLETE sentinel and the shared modules, and each is the record of its own climb rather
than a thing still being run. Measured, not assumed - only `frames.ps1` is shared by both
families.

**Re-measured after the passes converged.** The scripts in `testing/` are byte-identical on
every multiloader branch, so their assertion counts belong to the scripts rather than to this
branch: `loading-pass.ps1` 20, `visual-pass.ps1` 14, `admin-pass.ps1` 15, `neighbour-pass.ps1`
10, `server-pass.ps1` 28, `twoplayer-pass.ps1` 10. Both rows above carry those counts, not the
9/9 and 8/8 the first 1.21.10 run printed; `neighbour-pass.ps1` has no column because it did not
exist then.

All three loaders ran green at their floors: NeoForge 21.10.63, Forge 60.0.19 and Fabric API
0.137.0, each 20/20 loading and 14/14 visual, through `floor-probe.sh all:1.21.10-multiloader`.

This was the only branch with three loaders until `1.21.8-multiloader`, which carries the same
layout down one Minecraft line. See that branch for its own results.

## This branch: the multiloader layout, one Minecraft line up

Branched from `1.21.10-multiloader`, and taken after `1.21.8-multiloader` deliberately. 1.21.8
was done first because its delta does not touch the payload classes, which is where the three
loaders diverge most — that rung proved the structure with one new variable. This rung is the
other one: 1.21.11 rewrites `ResourceLocation` and the permission API, both of which run straight
through the payloads and every entry point, and it was worth knowing the layout was sound before
changing them.

| | loading | visual | admin | neighbour | server | two-player |
|---|---|---|---|---|---|---|
| NeoForge 21.11.48 | 20 | 14 | 15 | 10 | 28 | 10 |
| Forge 1.21.11-61.2.5 | 20 | 14 | 15 | 10 | 28 | 10 |
| Fabric 0.141.7+1.21.11 | 20 | 14 | 15 | 10 | 28 | 10 |

291 assertions, no failures. Parchment 2025.12.20. The server column was 9 until the two gaps
below were closed; the other five passes are unchanged by that work, which is itself the check
that extracting their shared parts changed nothing.

### One floor on this branch cannot be measured, and that is the toolchain's fault

Every row above was measured at the top of its line, and the floors had never been measured at
all — this branch shipped the ranges it inherited from `1.21.10-multiloader`. Probed: NeoForge
21.11.42 green, Fabric API 0.141.0 green, and Forge `[61.0.0,)` **unreachable**. Forge 61.0.0 is
the one build on its line that ForgeGradle cannot provision. It recompiles Minecraft from Forge's
own published sources and javac refuses them, four minutes in, before the game exists:

    EntitySelectorParser.java:34: error: a type with the same simple name is already defined
                                         by the single-type-import of Doubles

That is a failure in the instrument, not in the mod, and the distinction has teeth: a player
installing 61.0.0 from the Forge installer never recompiles anything, so the range is not being
lowered on the strength of it. 61.0.1 is the lowest build that provisions — found by resolving the
host's runtime classpath once per build rather than by launching 34 clients — and it is green on
the full loading and visual passes. `PassDefinition` read out of all 34 published Forge 61
universal jars with `javap` says the shape is identical from 61.0.0 to 61.1.10, with
`executes(LevelRenderState)` becoming abstract at 61.1.11 and the pass overriding it either way,
so a green 61.0.1 is the closest reachable evidence for the floor itself. The probe's own verdict
line says that rather than claiming the range.

**That case taught `floor-probe.sh` something it had got wrong.** Its guard refused any candidate
that was not exactly the declared floor, on the correct reasoning that a build *below* a floor is
refused by the loader rather than by the API — so probing it would measure the floor. Above the
floor the loader accepts it, and here that was the only thing measurable at all, so the guard
compares versions now instead of strings. Field-wise and numeric: lexically 58.0.9 sorts above
58.0.10, and a ten-build gap at the bottom of a Forge line is exactly what this project measures
— see `1.21.8-multiloader`, where that gap was real.

### The Fabric floor is where reading the jars gave the wrong answer

Every other boundary on this page was found by reading published artifacts rather than by running
them, so the one case where that method is wrong is worth more space than the cases where it
worked.

`>=0.141.0` was green at 0.141.0 and admitted 8 of the 28 builds this line published. The jars
said the floor could be 0.137.0: `rendering.v1.world.WorldRenderEvents` is absent at 0.136.3 and
present at 0.137.0 — the same boundary `1.21.10-multiloader` found, because that release nested the
class under `.world` on both lines at once — and every other type this module names is present
from there up. So the range was lowered to `>=0.137.0` and probed.

**The client never came up, and not for anything to do with the mod.** Fabric API 0.137.0 cannot
apply its own mixins to final 1.21.11:

    Mixin apply for mod fabric-registry-sync-v0 failed ... @Inject annotation on disconnectAfter
    could not find any targets matching 'method_18096(Lnet/minecraft/class_437;Z)V'

`method_18096(class_437, boolean)` is `Minecraft.disconnect(Screen, boolean)`, which this version
does not have. Those are builds published against 1.21.11 **pre-releases**, and
`fabric-lifecycle-events-v1` fails the same way on several of them. The surface this mod uses is
intact on every one — which is exactly why class presence could not see it. **Presence of a class
and a member is a necessary condition, not a sufficient one**, and this is the worked example of
the gap: the mod's own dependencies were all there and the platform could not start.

Where it actually starts was found by walking the launch alone, one build at a time. That is cheap
in a way a full probe is not: a build whose mixins do not apply dies in about twenty seconds, where
the loading and visual passes spend minutes to learn the same thing. The split is clean rather than
a flap:

| builds | |
|---|---|
| 0.135.1 .. 0.139.3 | the client never comes up; registry-sync or lifecycle-events fails to apply |
| 0.139.4 .. 0.141.7 | comes up — 0.139.4, 0.139.5, 0.140.0, 0.140.2, 0.141.0 and 0.141.7 all checked |

So the floor is `>=0.139.4`, probed green there on the full loading and visual passes. **14 of the
28 builds**, where the inherited range admitted 8 and the jar reading would have promised six that
cannot start at all.

The screenshots were looked at, not just counted. The curtain renders correctly against real
terrain — occluded where a dirt column stands in front of it, transparent over water, the ground
glow and the top fade both intact — so the render type survived being rebuilt on `RenderSetup`.
The chunk-map overlay still draws, and corner posts still read as posts rather than as seams.

**The loader modules needed nothing.** Forge 61 and Fabric API 0.141.7 present the same render
and event surfaces their 1.21.10 counterparts did, so every change on this rung is in `common/`
except the `Identifier` rename, which is a rename everywhere. That is the first rung where the
three loader modules have been silent, and it is the layout paying for itself: the whole 1.21.11
delta lands in one copy of the code.

**Nothing was read off the jars this time.** On 1.21.8 two findings had to be taken from `javap`
because analogy with 1.21.10 would have been wrong. Here analogy held, and the reason is worth
separating from luck: 1.21.8 was a step *down* into a Forge generation with a different bus model,
while 1.21.11 is a step up within the same one. Stepping down is where the surprises were.

For 1.21.10 see `1.21.10-multiloader`; for 1.21.8, `1.21.8-multiloader`; for 1.21.5,
`1.21.5-neoforge`; for 1.21.3 and 1.21.4, `1.21.3-neoforge`; for 1.21 and 1.21.1,
`1.21.1-neoforge`. `1.21.11-neoforge` is the NeoForge-only branch this one supersedes for
NeoForge, and remains the place its own port is recorded in first-person detail.

## What one player on one process could not reach

Two passes were added after the four above, because the four share a shape that hides a whole
class of behaviour: one client, running an integrated server, owning everything in the world.

`server-pass.ps1` (9 assertions, two phases) puts the client and the server in separate
processes, which is the only way to reach the payload layer, `RegionSync`'s send paths and the
`ServerPlayer` entry points of `AdminService`. The server is stopped and restarted between the
phases, so the persistence assertions are about what the server **wrote** rather than about what
was still in memory. The runner owns the restart; the pass cannot.

`twoplayer-pass.ps1` (10 assertions) adds a second client, and with it the distinctions that
collapse when there is only one player:

- `RegionSync.sendToAll` iterates `level.players()`. With one of them it is `sendTo` by another
  name, and "everyone in the dimension gets the new picture" is never tested. B's frame is
  measured before and after A edits a region, and must gain a block of one hue.
- Every region belongs to the only player there is, so the owner checks in `RegionEditor` can
  never refuse. Both refusals are now read off the action bar, where the mod puts them.
- The only player is an operator, so the permission gate on `/ckc` has only been tested from the
  side that passes. A is an operator and B is not, asserted both ways at join time — a B that
  happened to be one would make every permission assertion pass for the wrong reason.

**A refused link still claims the chunk.** Found by this pass rather than stated anywhere: when B
right-clicks a chunk next to a region owned by A, the mod says the neighbour is someone else's and
declines to connect — and B ends up owning a new one-chunk region there. Defensible, since it
refused to *join* rather than to *claim*, but it is behaviour nobody had written down, and the
pass now prints the whole region table on every read so it stays visible.

| | loading | visual | admin | neighbour | server | two-player |
|---|---|---|---|---|---|---|
| NeoForge 21.10.64 | 20 | 14 | 15 | 10 | 9 | 10 |
| Forge 1.21.10-60.1.18 | 20 | 14 | 15 | 10 | 9 | 10 |
| Fabric 0.138.4+1.21.10 | 20 | 14 | 15 | 10 | 9 | 10 |

**Three loaders, three different places for the server's config** — measured on a dedicated
server, which is the only place the difference is observable at all:

| NeoForge | `run-server/config/chunkconnector-server.toml` | one file, beside the server jar, shared by every world |
| Forge | `run-server/<world>/serverconfig/chunkconnector-server.toml` | one per world |
| Fabric | `run-server/<world>/serverconfig/chunkconnector-server.json` | one per world, JSON |

All three register the config the same way. They simply resolve it differently, and a NeoForge
server therefore cannot give two worlds different settings. The README documents the first two
from single-player measurements; Fabric's was not written down anywhere until this pass ran on it.

The sentence and table above record the earlier climb, with the pre-convergence scripts, and are
left as they were measured.

**This branch supports `[1.21.10]` exactly, and the boundary is clean on both sides.** NeoForge
shipped no stable 1.21.9 — its release lines run 21.5, 21.8, 21.10, 21.11 — so there is no
version between this branch and `1.21.8-neoforge` to argue about. The same thing happened at
1.21.2 and 1.21.6/1.21.7, below the `1.21.3-neoforge` and `1.21.8-neoforge` branches.

For 1.21.8 see `1.21.8-neoforge`; for 1.21.5, `1.21.5-neoforge`; for 1.21.3 and 1.21.4,
`1.21.3-neoforge`; for 1.21 and 1.21.1, `1.21.1-neoforge`.

The screenshots were looked at, not just counted. The curtain renders correctly against real
terrain — occluded by a hillside, depth and transparency intact — so the render pipeline
registered at 1.21.5 survived 1.21.10's render-state refactor. The chunk-map overlay still draws
two regions in distinct colours.

### What 1.21.8 needed

Thirteen compile errors in seven files, from five unrelated changes. No data or asset changes
again — the recipe schema and item model definition have now carried unchanged across four
branches.

**`RegionHighlightRenderer` — the render listener.** The one that rejected the 1.21.5 jar.
`RenderLevelStageEvent` was a concrete class with a `Stage` field, so every listener ran for
every stage and opened with `if (getStage() != ...) return;`. At 1.21.8 it is abstract with one
subclass per stage, and the stage is declared by the **parameter type**:
`onRenderLevel(RenderLevelStageEvent.AfterParticles event)`. The guard clause disappears.

**`@EventBusSubscriber`'s `bus` argument is gone.** Not deprecated — removed, so the line that
earlier branches need is now a compile error. The 1.21.5 notes predicted this rung exactly, and
the divergence from the 1.21.1 branch that kept the argument alive is now forced rather than
chosen. `AutomaticEventSubscriber` has picked the bus per method by testing for `IModBusEvent`
since 21.1, so nothing is lost.

**`ServerPlayer.server` is private.** The replacement used here is `player.level().getServer()`
rather than the inherited `getServer()`, because `ServerLevel.getServer()` is annotated
`@Nonnull` while `Entity.getServer()` is `@Nullable` — and `AdminService` has no sensible
behaviour for a null server. Taking the nullable one would have meant adding a branch that can
never be reached.

**`ServerPlayer.serverLevel()` became `level()`**, which now covariantly returns `ServerLevel`.
A straight rename at three call sites.

**`PacketDistributor.sendToServer` moved to `ClientPacketDistributor`.** A sensible split —
`PacketDistributor` is now server-to-client only — and it affects `AdminPanelScreen`, which is
client-side already.

### What the instrument needed at 1.21.8, which was more

At 1.21.8 the mod needed five changes; the **harness** needed four, and they were the more
interesting ones. All four are in `Compat.java`, and all four are shapes worth recognising:

| What | Shape | Why it is nasty |
|---|---|---|
| `Window.getGuiScale()` `double` → `int` | return type | descriptor change; compiles forever, fails only in a prebuilt jar |
| `Screenshot.grab` gained `int downscaleFactor` | inserted parameter | crashed the client outright |
| `ClientLevel.disconnect()` gained a `Component` | inserted parameter | thrown on the render thread, after the verb answered OK |
| `Minecraft.disconnect(Screen)` gained a `boolean` | inserted parameter | **hidden behind the one above** until it was fixed |

The last pair is the 1.21.3 `createFreshLevel` lesson repeating: `leave` hands its work to
`mc.execute`, so the verb replies "leaving" and the error lands on another thread a moment later,
taking the client with it. From a test script that looks like the connection dropping for no
reason rather than like a broken verb.

And the two of them stacked. Fixing `ClientLevel.disconnect` only revealed that
`Minecraft.disconnect` had changed too — a second break that no amount of reading the first stack
trace would have shown.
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

### What 1.21.10 needed

Eight errors, five distinct changes. The probe had predicted 74, against 1.21.1 source — stale
for the third rung running.

**The ticket system was reworked again, one rung after it was reworked.** `TicketType.TicketUse`
— the enum introduced at 1.21.5 that made "load but do not simulate" declarable — is gone, and
the same information is now int bit flags on the record: `FLAG_PERSIST`, `FLAG_LOADING`,
`FLAG_SIMULATION`, plus two that are new. So the constructor is `(timeout, flags)` and
`LOADING_AND_SIMULATION` is `FLAG_LOADING | FLAG_SIMULATION`.

The previous version of this page left a note asking whoever took this rung to re-check the
mechanism argument in `RegionActivator`'s class comment rather than assume a third rework was
also cosmetic. Checked, and it holds:

| What the comment depends on | At 1.21.10 |
|---|---|
| `addTicketWithRadius` computes `ChunkLevel.byStatus(FULL) - radius` | unchanged |
| tickets deduplicate by `isTicketSameTypeAndLevel` | unchanged |
| both chunk-updated listeners propagate | unchanged |
| `packTickets` filters on `persist()` | unchanged |

So `level = 33 - radius` is true for a third consecutive rework, and radius 0 = level 33 /
radius 2 = level 31 still hold.

**The rework also added a flag this mod deliberately does not set, and the reasoning is the
interesting part.** `FLAG_KEEP_DIMENSION_ACTIVE` stops `ServerLevel`'s `emptyTime` counter, which
after 300 player-less ticks halts entity and block-entity ticking in a level. For a chunk loader
that looks like exactly the right flag — a region that goes quiet when the last player logs out
sounds broken.

It is not, because the behaviour was never there to preserve. Through 1.21.8 that gate read
`!players.isEmpty() || hasForcedChunks()`; at 1.21.10 the player half is expressed as
`PLAYER_SIMULATION` carrying the new flag. Either way a region ticket has never held a dimension
awake. Setting it would make 1.21.10 behave differently from every branch below it, which is a
feature decision rather than a port. `/forceload` is still the way to ask for that, and it still
works alongside a region. `Registration.java` records this at the registration site.

`FLAG_CAN_EXPIRE_IF_UNLOADED` only means anything for a type with a timeout, and this one has
`NO_TIMEOUT`.

**`GameProfileCache` split in two, and the obvious replacement is a trap.** `getProfileCache()`
is gone from `MinecraftServer`; `Services` now exposes `nameToIdCache()` and `profileResolver()`.
`profileResolver().fetchById(uuid)` returns a `GameProfile` and looks like the port — it is the
wrong one. Its cache loader calls `MinecraftSessionService.fetchProfile`, a **blocking HTTP
request to Mojang's session server**, on the server thread, once per admin-panel row, returning
nothing at all on an offline-mode or LAN server. `nameToIdCache().get(uuid)` is the in-memory
read backed by `usercache.json` that the old call actually was.

This is the first change in the climb where both candidates compile, both return a plausible
type, and only one of them is correct — a compile probe and a green test run would both have
missed it, because the test server is online-mode and a cache hit on the player who just joined
looks identical either way.

The rest:

| Change | Port |
|---|---|
| `Level.isClientSide` went private | `isClientSide()` |
| `GameProfile` became a record in this authlib | `getName()` → `name()` |
| `RenderLevelStageEvent` lost `getCamera()` to the render-state refactor | `getLevelRenderState().cameraRenderState.pos` |
| `GuiEventListener` replaced loose primitives with event records | `mouseClicked(MouseButtonEvent, boolean)` |

### What 1.21.11 needed

The probe that measured this rung from the branch below is quoted in full on `1.21.10-multiloader`:
37 errors, and a prediction that `RenderType`, `RenderStateShard` and `Util` had all "moved
package" along with `ResourceLocation`. The error count was about right. The description was not,
and the way it was wrong is the same way every other confident instrument on this page has been
wrong — it answered about something it was not measuring. `javac` reports a symbol it cannot
resolve. It cannot tell a class that moved from a class that no longer exists, so both arrive as
`cannot find symbol` and the reader supplies the difference.

Four distinct changes, sixteen files.

**`ResourceLocation` became `Identifier`**, in the same package. A rename across twelve files in
all four modules, and the one genuinely mechanical change on the rung. `ResourceKey.location()`
became `identifier()` with it, and `FriendlyByteBuf.writeResourceLocation`/`readResourceLocation`
became `writeIdentifier`/`readIdentifier`.

**`net.minecraft.Util` became `net.minecraft.util.Util`.** One import.

**`RenderStateShard` did not move. It was deleted**, and this is where the probe's reading would
have sent a porter looking for a package that does not exist. 1.21.5 began this by moving GPU
state out of `RenderStateShard` and into `RenderPipeline`, leaving `CompositeState` holding the
rest; 1.21.11 finishes it. The leftovers are named types in a new `renderer.rendertype` package —
`LayeringTransform` and `OutputTarget` — `CompositeState` is `RenderSetup`, and `RenderSetup`
absorbed the buffer-size and sort flags that used to be positional arguments to `RenderType
.create()`. So `create` now takes a name and a setup and nothing else. `RenderType` itself did
move, into the same new package, which is presumably what the probe was generalising from.

Every value in the mod's render type is the one from the branch below. `affectsCrumbling` was
`false` and is now simply not asked for; `sortOnUpload` was `true` and is now a call rather than a
positional boolean.

**Numeric op levels became named permissions**, and this one arrives in two shapes because the mod
asks the question in two places.

| Asking about | Up to 1.21.10 | At 1.21.11 |
|---|---|---|
| a player (`AdminService`, `RegionEditor`) | `player.hasPermissions(2)` | `player.permissions().hasPermission(Permissions.COMMANDS_GAMEMASTER)` |
| a command source (`ChunkConnectorCommands`) | `source.hasPermission(2)` | `Commands.hasPermission(new PermissionCheck.Require(Permissions.COMMANDS_GAMEMASTER))` |

The levels still exist as `PermissionLevel` — ALL(0), MODERATORS(1), GAMEMASTERS(2), ADMINS(3),
OWNERS(4) — and `Permissions.COMMANDS_GAMEMASTER` is defined as `HasCommandLevel(GAMEMASTERS)`.
So both lines ask the *same* question the old ones asked: satisfied by level 2 and above, and by
nothing below it. The `PermissionCheck` is built once as a constant because Brigadier calls
`requires` on every suggestion for every player.

**What was deliberately not done.** The new API invites minting a `Permission.Atom` of this mod's
own, so a server could grant region administration without granting `/gamemode`. That is a better
model and it is not taken here: it would mean this branch gates on something no other branch has,
so one server config would behave differently on 1.21.10 and 1.21.11. A port keeps the behaviour.
Changing who may administer regions is a feature, and belongs in a commit that says so.

**The harness needed nothing at all**, which is the first rung where that has been true. The
`Compat` shims resolve `ResourceKey.location()`/`identifier()` by name search and `Registry
.getKey`'s changed return type by not naming the type — both written on the previous rung
*against* this one, from the probe. The jars built for 1.21.8 ran unchanged on 1.21.11.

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
private is not a compile error for an already-built jar — it is an `IllegalAccessError` thrown at
the call — so the harness loaded fine and failed only when `hold` was used.

The control run should have caught it and did not, for an embarrassing reason: the control sent
`hold minecraft:stone`, which is not what `hold` takes. The harness correctly answered *"hold
needs a hotbar slot, 0-8"*, the refusal was read as the verb working, and the real failure waited
for the mod's own loading pass to find it.

The lesson is narrow and worth having: **a verb that refuses bad input has not been tested.** A
control has to drive each verb the way the passes drive it — `hold 0`, not `hold <an item>` — or
it only proves the argument parsing works, which is the part that never breaks across versions.

Both fixes live in `Compat.java`, and both were then re-checked on 1.21.1, where the field path
is the one that runs. That re-check is not optional: the whole premise of one harness jar is that
a change made for a new version does not quietly break an old one.

**So at 1.21.8 the control became a script**, `Dev-Harness/control-pass.ps1`, and it paid for
itself on its first run. It found all four of that rung's instrument breaks before the mod was
installed, where the ad-hoc version had found none of 1.21.5's. Two of them it found only
because of rules written into it from the two misses above:

- *A verb that refuses bad input has not been tested.* It sends `hold 0` after giving the player
  something, never `hold <an item id>`.
- *A verb that hands work to another thread cannot be checked by its reply.* After `world` and
  after `leave` it ticks, re-reads `status`, and asserts on that. `leave` is the one this caught:
  it answered OK and killed the client a moment later.

It also needed a third rule it did not have, and failed its own 1.21.1 re-check to teach it: the
control world is deleted before each run. A save written by 1.21.8 puts Minecraft's
BackupConfirmScreen in front of the load on 1.21.1, no world opens, and nine assertions fail in a
cascade that looks exactly like a broken harness. Same shape as the shared config file below —
one run directory, many versions, files only one version understands.

**At 1.21.10 it found four more, and this time they were a new shape.** The whole
`GuiEventListener` hierarchy stopped taking loose primitives and started taking event records:

```
mouseClicked(double, double, int)  ->  mouseClicked(MouseButtonEvent, boolean)
mouseReleased(double, double, int) ->  mouseReleased(MouseButtonEvent)
keyPressed(int, int, int)          ->  keyPressed(KeyEvent)
keyReleased(int, int, int)         ->  keyReleased(KeyEvent)
```

Every earlier break was a rename, a return type, or an added parameter on a method the harness
*calls* on a vanilla class — each one caught by a single `NoSuchMethodError` at the call site,
and each one fixable by naming the other spelling. This one needs **classes that did not exist
when the harness jar was compiled**, so the new call cannot be written down at all without
reflecting on the constructors as well as the methods. A shim that only tried the new names
would not build; one that only tried the old would die inside `mouse` and `key` — the two verbs
the entire admin pass is built on.

The shims therefore try the *new* path first, which inverts `invokeFirst`'s usual
newest-name-first reasoning for a different reason: here the attempt is itself the version check.
If `Class.forName` on `MouseButtonEvent` fails, the version is older and the primitive signature
is used.

Without the control pass these would have surfaced as fourteen admin-pass failures on a mod that
was working perfectly, and the obvious reading would have been that the panel was broken.

The harness is **one jar for every version**, with the handful of genuine differences
confined to `Compat.java`, rather than a branch per version. Two reasons. A rebuilt-per-version
instrument changes at the same moment the mod does, which is precisely the ambiguity this whole
setup exists to remove. And the harness keeps learning things about testing — that a booting
client accepts commands and silently does nothing, that a paused client swallows clicks — which
are true at every version and would otherwise need back-porting to every branch forever.

That claim is re-earned on every rung rather than assumed. After the 1.21.10 shims went in, the
control pass was re-run on **21.1.248, 21.5.101, 21.8.57 and 21.10.64** — 20/20 on each, with the
same jar.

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

### What the panel and the save path had never been asked

Two gaps closed together, both of them things a single process cannot be asked about, and both
found by looking at what the passes DID rather than at what they were named.

**The panel's buttons had never been pressed on a dedicated server.** `admin-pass` clicks Go and
Delete, and has since the panel existed - but in single player, where the click, the action and
the teleport all happen in one JVM, and the player is always the host, always an operator, and
always the owner of everything listed. `server-pass` opened the panel across a socket, asserted
that the payload had arrived and decoded, and then pressed Escape. Sections 7-10 press the
buttons: the click is handled on the client, the action travels as a payload, the teleport and
the delete happen in another process, and the position read back comes over the connection. The
teleport call is the one that was rewritten for 1.21.3, and until now its only cross-process
evidence was that the panel had opened.

**One region made a whole class of bug invisible.** Every panel assertion on this project - here
and in `admin-pass` - ran against a world holding exactly one region. A panel that ignored the row
it was handed and acted on whatever the store yielded first would have passed all of them. There
are two now, of different sizes, and the one that survives a delete names which the panel actually
acted on.

Which row is which is **measured, not assumed**. The panel lists regions in the store's iteration
order, which is a hash order - the same thing that made the old `Region-Count` a coin toss. So Go
is clicked first and the landing position says which region row 0 was; Delete is then checked
against the other one. The transcript prints the deduction:

    row 0 is the 2 chunk region; deleting it should leave the 1 chunk one
    regions after deleting row 0: Dev=1

**A third session, for `setDirty()`.** `RegionStore` is `SavedData`, which is written only when
something has called `setDirty()` on it; a store the game believes is clean is skipped by both
`save-all` and the shutdown save, silently and by design. So a mutation that changes the store in
memory and forgets to mark it is invisible for the whole of the session it happens in - every read
comes out of the same in-memory object and agrees with itself perfectly.

Phases 1 and 2 structurally could not catch that. Phase 1 CREATES a region, and creation marks the
store dirty, so anything else that session did reaches the disk carried by that. Phase 2 only
READ. Phase 2 now makes one edit - it grows the region by a chunk - in a session that has done
nothing else and asks for no save at all, and phase 3 reads the answer back after a second
restart. The only thing that can get that edit onto the disk is the grow path having marked the
store itself.

**The new assertion was checked by breaking it**, which is the only way to know a green test has
teeth. `RegionStore.reindex` is the single call the grow path makes, and with no merge involved it
is the only `setDirty()` in the whole of phase 2. With that one line commented out:

| | phase 1 | phase 2 | phase 3 |
|---|---|---|---|
| intact | 23 pass | 3 pass | 2 pass |
| `setDirty()` removed from `reindex` | 23 pass | 3 pass | **1 pass, 1 fail** |

and the failure names its own cause: `chunks=2 - the grow changed memory only; setDirty was not
called`. The line was restored afterwards.

`server-pass` goes from 9 assertions to 28.

### The instruments were sharing less than they looked

Driving the same screen from two passes meant the panel's layout had to stop being written down
twice, so it is `panel.ps1` now, and the `ckc inspect` reader is `regions.ps1`. That second one
was overdue: four passes read the same command's output and **no two of them agreed**. Three still
carried the `region 1/` reading already found to be a coin toss on hash order; `loading-pass` had
a fourth that read the denominator of `region 1/N` instead, which is the mod's own count and is
right. `Region-Total` now does both and throws if they disagree - which is what a truncated chat
buffer looks like, and would otherwise silently turn every region reading into a reading of a
subset.

**Extracting it found the same trap one level further out.** `return ,$array` is undone by
ASSIGNMENT, not by `@()`. Measured rather than reasoned:

| rows returned | 0 | 1 | 2 | 3 |
|---|---|---|---|---|
| `@(Region-Rows $x).Count` | 1 | 1 | 1 | 1 |
| `$r = Region-Rows $x; @($r).Count` | 0 | 1 | 2 | 3 |

Always 1, whatever came back - it does not depend on the data at all, which makes it worse than
the pipeline form of the same mistake already written up here. Both of the new module's first
callers had it. One of them failed this pass over a world that was correctly empty, which is how
it was found.

### The crash the new coverage found on its first run

Worth separating from everything above, because it is the first entry on this page that is a bug
in the MOD rather than in an instrument, and because it had been there since the client cache was
written.

The extended server pass ran for the first time, on Fabric, and the client died at the moment the
runner stopped the server for the phase 3 restart:

    java.util.ConcurrentModificationException
      at java.util.ArrayList$Itr.next
      at RegionHighlightRenderer.renderLevel(RegionHighlightRenderer.java:245)

`ClientRegionCache`'s own comment said it was "replaced wholesale on every sync rather than
patched". That was *nearly* true, and the gap was the bug: `accept()` called `clear()` on the same
`ArrayList` and refilled it, and `regions()` handed that live list to the renderer. During the
refill the list holds neither the old contents nor the new ones, and the render thread may be
holding an iterator over it.

**Which thread, measured rather than assumed.** The first diagnosis blamed `accept()`, and that
was wrong in a way worth recording, because a later reader "fixing" `accept()` would break
something else. All three loaders deliver a payload on the main thread: NeoForge and Forge through
`context.enqueueWork`, and Fabric because its payload handlers are documented as running there -
"This is called on the render thread", in `ClientPlayNetworking`. `ClientAdminData` depends on
exactly that when it calls `setScreen`, and the admin panel works on Fabric, which is the evidence.

`clear()` is the one that differs, and it is reached from a disconnect:

| Loader | Disconnect announced by | Thread |
|---|---|---|
| NeoForge | `ClientPlayerNetworkEvent.LoggingOut`, from `Minecraft.disconnect()` | main |
| Forge | the same event | main |
| Fabric | `ClientPlayConnectionEvents.DISCONNECT`, from `ClientPlayNetworkAddon` | netty, no guarantee offered |

So a server shutting down underneath a player standing in a region with the linker out wiped the
cache mid-iteration, on Fabric and nowhere else. Single player never sees it - there is no
connection to drop - and the old two-phase server pass restarted once, with the player parked
away from a region.

The fix is at the cache rather than at the loader seam: the regions, the chunk index and the size
cap are one immutable snapshot behind a single volatile reference, and every update builds new
collections and swaps that reference once. A reader takes one look and then owns a snapshot
nothing will touch - all of the old state or all of the new, never the gap. The two collections
share one record rather than sitting in two volatile fields, because swapping them in turn leaves
a window where the region list is new and the chunk index is still old, which is how a highlight
gets drawn in the wrong place once a month.

Written to be correct whatever thread a loader chooses, rather than correct for as long as every
loader keeps choosing the main one. A race is not reproducible on demand, so the evidence is
structural - the old code had a window by construction and the new code has none - plus the Fabric
server pass run three times over, green each time.

### And the guard it had just been given, proving itself

`server-pass.ps1` names its phases explicitly and throws on one it does not have. That was added
defensively, with a commit message describing a failure that had not happened. It then happened,
because this family of branches was propagated one branch short.

Asked for phase 3, the two-phase script still sitting on the un-propagated branch fell into its
`else`, ran phase 2 a second time, printed "the two chunk region is still there after a restart",
and ended with `PASS-COMPLETE`. The runner reported **OK -- 11 checks** and nothing anywhere said
that the `setDirty` assertion it had asked for did not exist on that branch. The newer script
would have refused, and could not, from a branch that did not have it yet.

The tell was the count: 11 where the other two branches said 28. Which is the argument for the
assertion counts being a property of the scripts and recorded in one place - a number that is
supposed to match across branches is a number that says something when it does not.

## What is still not covered

**Permission.** Every `AdminService` entry point re-checks that the caller may act, because a
packet is not a command and anything can send one. Proving that needs a second, unprivileged
client, and the harness drives one.

**Offline owner names, as of 1.21.10.** `resolveName` now reads `nameToIdCache()` — the
`usercache.json`-backed map — rather than the removed `getProfileCache()`. Every pass runs a
single-player client whose own name is always in that cache, so the branch that matters (an
owner who has logged out, or whose region was made on another machine) is exercised by nothing
here. The choice of cache was made by reading the two candidates' implementations, not by
measuring them; see "what 1.21.10 needed" for why the other one would have been a blocking
network call.

*(The panel on 1.21 and 1.21.1 used to be listed here. `admin-pass.ps1` has since been
back-ported to the `1.21.1-neoforge` branch, where the older six-argument `teleportTo` overload
passes the same assertions. No count here: the passes are byte-identical on every multiloader
branch, so their counts are a property of the scripts and are recorded once, under "Run results".)*
