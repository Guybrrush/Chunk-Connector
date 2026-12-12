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

## This branch: the first unobfuscated Minecraft

Branched from `1.21.11-multiloader`. The smallest version jump on this page by Minecraft's own
numbering, and the largest by what it changed underneath: **26.1 is the first release Mojang ships
unobfuscated**, and that moved the toolchain rather than the mod.

| | loading | visual | admin | neighbour | server | two-player |
|---|---|---|---|---|---|---|
| NeoForge 26.1.2.130 | 20 | 14 | 15 | 10 | 28 | 10 |
| Forge 26.1.2-64.1.6 | 20 | 14 | 15 | 10 | 28 | 10 |
| Fabric 0.155.4+26.1.2 | 20 | 14 | 15 | 10 | 28 | 10 |

291 assertions, no failures. **No Parchment**, and not by choice: it publishes per Minecraft
version and its data stops at 1.21.11, because from here there is nothing left for it to name.
Java 25, which 26.1 requires of the game itself — a 21 toolchain will not even load.

**All three loaders also ran green at their floors**, which was not true of this branch when the
291 above were counted: NeoForge 26.1.2.71, Forge 26.1.2-64.0.0 and Fabric API 0.145.4, each
20/20 loading and 14/14 visual, through `floor-probe.sh all:26.1-multiloader`. Every row in the
table above was measured at the *top* of its line, so those are the other ends — and the Forge one
is the end where `extracts(bundle, pass)` is still abstract.

**The Fabric floor came down to the whole published line to get there.** It was `>=0.155.0`, which
was probed green and admitted 4 of the 18 builds published for 26.1.2. That number came from a
guess made while porting this branch: `LevelRenderEvents.BEFORE_TRANSLUCENT_TERRAIN` arrives with
Fabric API's world-to-level rename, so a floor at the rename would be exact. The rename is real
and the inference was wrong — it landed with 26.1 *support*, in 0.145.4, the first build of the
line, and all 18 carry the whole surface this module names.

Checking that needed the **superinterface hierarchy**, which is worth recording because the first
version of the check was wrong in the opposite direction: `levelState()` is declared on
`LevelTerrainRenderContext`, not on `LevelRenderContext`, so a declared-only `javap` lookup
reported it missing on 0.155.4 — the build all 291 assertions above ran on. A check that calls a
known-good build broken is not a conservative check, it is a broken one.

So the range is `>=0.145.4`, probed green there: **18 of 18**, up from 4. The lowering had to come
first, because a build below a declared floor is refused by the loader rather than by the API.

The screenshots were looked at, not just counted. The curtain still blends through itself, which
is the evidence that one `DepthStencilState` record is carrying what `withDepthWrite(false)` did;
it is occluded correctly where terrain stands in front of it; and both HUD elements draw through
the renamed `GuiGraphicsExtractor` — the chunk map in its corner with the player marker, and the
crosshair readout tinted to match its region.

**And the loader modules were not silent this time**, which ends the run 1.21.11 started. All three
needed work, and in Fabric's case so did both instruments. The sections below are in the order the
rung actually went: the mod's own delta was the known quantity, and the toolchain was not.

For 1.21.11 see `1.21.11-multiloader`; for 1.21.10, `1.21.10-multiloader`; for 1.21.8,
`1.21.8-multiloader`; for 1.21.5, `1.21.5-multiloader`; for 1.21.3 and 1.21.4,
`1.21.3-multiloader`; for 1.21 and 1.21.1, `1.21.1-multiloader`. The last three of those were
single-loader NeoForge branches until the descent recorded at the end of this page, and the
`-neoforge` branches they supersede are still where each version's own port is written up. `26.1-neoforge` is the NeoForge-only branch this one
supersedes for NeoForge, and remains the place its own port is recorded in first-person detail —
it is also the reference this port's vanilla half was taken from.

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

### What 26.1 needed in the mod

The vanilla half of this rung was a known quantity before it started: the port came off the
`1.21.11-neoforge -> 26.1-neoforge` delta, which is a finished green port of the same code in the
single-loader layout. Fifteen files, and every change in one of six shapes.

| | |
|---|---|
| `ChunkPos` is a record | `toLong`/`asLong` are `pack`, `new ChunkPos(long)` is `unpack`, `new ChunkPos(BlockPos)` is `containing`, and `.x`/`.z` are `.x()`/`.z()` |
| `GuiGraphics` | is `GuiGraphicsExtractor`, `render()` is `extractRenderState()`, `drawString` is `text`, `drawCenteredString` is `centeredText` |
| `RenderPipeline` | `withDepthWrite(false)` is gone; the test and the flag are one `DepthStencilState` record |
| `LevelRenderState` | moved to `renderer.state.level` |
| `SavedDataType` | its id is an `Identifier`, which moves the file |
| `ServerPlayer` | `displayClientMessage(c, true)` is gone; `sendOverlayMessage(c)` is the same call |

**The one that was not a rename was `ChunkPos.pack`**, and it is the only change on this rung that
could have corrupted a world. Those longs are the saved bytes of every region, written through
`ChunkRegion.CODEC`. Checked rather than assumed: 26.1's `pack` is
`x & 0xFFFFFFFFL | (z & 0xFFFFFFFFL) << 32`, character for character the old `asLong`, and
`unpack` reads the halves back the way the old constructor did. Identical layout, so the rename
was safe to apply mechanically — which, had it not been, it would not have been, and nothing would
have complained until someone opened an old world.

**The saved-data id does move the file, and nothing migrates it.** `chunkconnector_regions` becomes
`chunkconnector:regions`, which resolves as a directory plus a name rather than a name, so the
store is `data/chunkconnector/regions.dat` under the dimension. Vanilla moved with it in the same
release — `chunk_tickets.dat` is `data/minecraft/chunk_tickets.dat` now — and
`SavedDataStorage.readSavedData` has no legacy fallback path. Not a regression this branch can
fix: a 1.21.11 world cannot be opened by 26.1 at all without vanilla's own world upgrade.
What that upgrade does to a real save was unmeasured when this was written and is measured now,
under "the pre-26.1 world upgrade" below. The short version: the old file survives untouched,
so this is an orphaning rather than a loss, and a migration is still open to whoever wants it.
`loading-pass.ps1` already knew both layouts, from the 26.x NeoForge branches; `server-pass.ps1`
did not, which is one of the two rig faults below.

**NeoForge reshuffled the render stages** and `AfterParticles` is not among them: the eight named
after what had just been drawn became eight named after vanilla's opaque/translucent features
split. `RegionHighlightRenderer`'s own comment picks the replacement without a judgement call,
which is what that comment is for — the last stage before weather, here `AfterTranslucentParticles`,
whose javadoc says it fires after translucent particle features. Same position, same guarantee.

**Forge 64 removed `FramePassManager.PassDefinition.targets()`**, which the comment being replaced
had anticipated in writing. It said the replacement would be a thing to measure rather than guess
at, so it was measured — and measuring it found more than the replacement. See below.

**Fabric API moved its whole surface in one release**, following vanilla's long-running "world" to
"level" rename through its own package names: `LevelRenderEvents.BEFORE_TRANSLUCENT_TERRAIN`,
`ServerEntityLevelChangeEvents`, `ServerTickEvents.END_LEVEL_TICK`,
`PayloadTypeRegistry.clientboundPlay`/`serverboundPlay`, `CreativeModeTabEvents`. Every one read
off the 0.155.4 jar rather than inferred, which mattered for the render stage: the new list holds
no `BEFORE_TRANSLUCENT` under any name, and `BEFORE_TRANSLUCENT_TERRAIN` is what that one became
rather than a different position in the frame. Nothing in it changed shape — four renames and a
package move, no new arguments, no new types.

### MOJANG STOPPED OBFUSCATING, WHICH IS A FACT ABOUT FABRIC

The compile probe said almost nothing about this rung, because the thing that had to change first
was not in the mod at all. `:fabric:compileJava` failed before reading a single source file:

    Failed to setup Minecraft, java.lang.RuntimeException:
    Failed to find official mojang mappings for 26.1.2

Measured on Mojang's own version manifests, which is where this is decidable rather than
inferable:

| | `client_mappings` | `server_mappings` |
|---|---|---|
| 1.21.11 | yes | yes |
| 26.1, 26.1.1, 26.1.2 | **none** | **none** |

There is nothing left to deobfuscate — the client jar holds 10,888 `net/minecraft/...` classes and
no short obfuscated ones at its root — so no mappings file is published. Fabric's own metadata says
the same from the other side: `intermediary` for 26.1.2 is version `0.0.0` and the Yarn list for it
is empty. Yarn is no longer offered at all.

**NeoForge and Forge were never affected, for the same reason that broke Fabric.** Their `official`
mapping channel has no work to do, so both toolchains simply stopped doing it. Which is why the
three 26.x NeoForge branches were finished long before this one, and why this page's Fabric column
was the whole of the problem.

Loom did not need a bump. It **split**:

    net.fabricmc.fabric-loom        non-obfuscated, 26.1 and newer
    net.fabricmc.fabric-loom-remap  obfuscated, 1.21.11 and older
    fabric-loom                     the old short id, now an alias of -remap

at the same 1.19.7 — which is why pinning a newer version would never have helped, and why the
failure named a missing download rather than an unsupported version. Three consequences in the
module, all mechanical once the plugin is right: no `mappings` dependency and no replacement for
it, `mod*` configurations become the plain Gradle ones, and `jar` is the finished artifact rather
than `remapJar`. A fourth is in the access widener, which the non-remapping plugin refuses in the
`named` namespace — "Expected official namespace for access widener entry, found: named". With one
namespace holding Mojang's names, the entry is unchanged and only the declared namespace moved.

### The instruments split, and only one of them could

Neither instrument could reach 26.1 when this rung started, and the two needed opposite answers.

`Version-Runner`'s Fabric host had written its own ceiling down at 1.21.11, with the measurements,
and ended "lifting it means a Loom that tolerates an unobfuscated game". That Loom existed. The
host applies whichever of the two the launched version calls for — both ids on the classpath with
`apply false`, one applied by name, chosen on the Minecraft major parsed as a number so it keeps
answering on 27 — and the `mappings` declaration is conditional with it, because the non-remapping
plugin has no such configuration to put a line in.

`Dev-Harness` could not do that, and the difference is the point. A host produces nothing: it
downloads a client and launches it, so there is nothing to confuse and one set of run directories
is better than two. The harness produces an ARTIFACT, and the two artifacts are not
interchangeable in either direction — disassembled, its 1.21.8 jar carries 449 `class_NNNN` /
`method_NNNN` references and the unobfuscated game has no such names.

So the harness has a second Fabric module, `fabric26`, building `devharness-fabric26-0.1.0.jar`
beside `devharness-fabric-0.1.0.jar` with neither glob matching the other. That breaks this
project's own rule — one jar per loader, so that at every rung the mod changes and the instrument
does not — and it is broken by Mojang rather than by choice: **Fabric now has two floors.**

**Which one gets installed is resolved, not remembered.** `harness_module` picks `fabric26` from a
Minecraft major of 26 or more, `harness_jar` takes the version as a required argument on every
loader — a default would have meant a caller that forgot it silently installed a jar the loader
cannot read — and `regression-sweep.sh` installs per rung rather than per loader, because a Fabric
sweep spanning the boundary would otherwise have run half its rungs with the wrong instrument.

That needed a `host_mc_version`, and writing it caught the mistake it exists for. A Fabric rung is
named `<api>+<minecraft>`, so reading the leading number off `0.155.4+26.1.2` gives **0**, and 0 is
below 26 — every 26.x Fabric run would have been handed the obfuscated jar and reported the
instrument missing. It refuses on NeoForge, where a rung names a build and the Minecraft line is a
convention that file cannot check.

One source break in the harness, and it is the first the split FORCED rather than found:
`Minecraft.resizeDisplay()` is `resizeGui()` at 26.1. All four modules share `Verbs.java`, so one
of the two names cannot be written down literally — it goes through `Compat.resizeGui` and
`invokeFirst` now, which is exactly what that shim is for. Checked as a rename before being treated
as one: 26.1's `resizeGui` does the same four steps in the same order.

### Forge 64 has a break inside it, and the declared range was wrong

`forge_version_range` said `[64.0.0,)` — the optimistic whole-line default every unprobed
multiloader branch starts with — and this is the rung where that default was false.

Read `FramePassManager.PassDefinition` out of all 24 published Forge 64 universal jars with
`javap`, which is the method the 1.21.10 entry describes for exactly this class of bug:

| builds | `extracts(bundle, pass)` | `extracts(bundle, pass, deltaTracker)` |
|---|---|---|
| 64.0.0 .. 64.0.13 | **abstract** | does not exist |
| 64.0.14 .. 64.1.6 | default, deprecated for removal at 26.2 | default, and what `insertForgePasses` calls |

So a pass overriding only the three-argument form is not a `PassDefinition` at all below 64.0.14 —
the two-argument one is left unimplemented and the first rendered frame dies with the same
`AbstractMethodError` 60.0.0 produced one Minecraft line down. Overriding only the two-argument
form works everywhere today and breaks at 26.2.

Overriding **both** reaches all 24 builds and survives the removal, for four lines and one
suppression; the alternative was declaring `[64.0.14,)` and shutting out 13 builds that work. Every
other part of the Forge surface this module touches — `AddFramePassEvent`,
`AddGuiOverlayLayersEvent`, `executes(LevelRenderState)` — is identical at both ends of the line,
so this is the only break in it.

**And then it was run.** `floor-probe.sh` gained a Forge rung for this branch at `26.1.2-64.0.0`,
the far end of the line from the 64.1.6 all 291 assertions were measured on, and it came back green
on the full loading and visual passes. The javap reading above is now a client that drew a frame at
the one build where `extracts(bundle, pass)` is abstract — which is the build the single-overload
version of this pass could not have loaded on.

### Two rig faults, both caught by failing on all three loaders at once

Which is a shape worth naming on its own. The mod cannot be wrong three different ways
simultaneously, so a failure identical across NeoForge, Forge and Fabric is about the instrument
before anything is read. Both of these were, and both were 26.1 renaming a sentence.

**The operator check.** All six server and two-player passes aborted with `not_operator`. The grant
had taken and the command had run — 26.1 reworked `/time` into per-dimension time with time
markers, so the admin-command line in the server log changed:

    1.21.x   [Dev: Set the time to 6000]
    26.1     [Dev: Set minecraft:overworld to time marker minecraft:noon]

`time set noon` is accepted by both, so only the check needed widening. It mattered for the second
client too, where the check is INVERTED: against the old pattern alone, B would have looked
correctly refused on 26.1 while actually being unmeasured either way.

**The save-path assertion**, which is the mod's own id change arriving somewhere that had not been
updated for it. `server-pass.ps1` still hardcoded the first layout and the file was on the server's
disk the whole time under the other name. Both spellings are listed now, and the change was
propagated to the three sibling multiloader branches unchanged — the pass scripts being
byte-identical across them is what makes their assertion counts a property of the scripts, and what
makes a count that differs mean something.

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

### The pre-26.1 world upgrade, which was the last thing here taken on trust

The store move above was recorded as something a player would meet and nothing here had ever
watched happen. `upgrade-assert.sh` in Version-Runner does now: it builds a six-chunk region on
`1.21.11-multiloader` at NeoForge 21.11.42, closes the world, then opens that same save on this
branch at 26.1.2.71 and asks what came through. Two clients, two Minecraft versions, and one
saves folder - which is the only thing the two phases share, and the whole mechanism.

**The regions do not survive.** Six chunks went in; none came out.

    regions after the upgrade: none in the dimension
    new store: dimensions\minecraft\overworld\data\chunkconnector\regions.dat, 48 bytes
    the pre-26.1 file is STILL THERE: data\chunkconnector_regions.dat, 146 bytes

48 bytes is the empty-store envelope this page has measured in three separate save trees. So 26.1
wrote a fresh, empty store at the new path while the real one sat untouched at the old one. **The
data is orphaned, not destroyed**, and that is the whole difference between a loss and a migration
somebody can still write.

**Vanilla says so itself**, and it is the loading pass's deliberately broad log check - any ERROR
or WARN naming this mod - that caught it:

    [FileFixUtil] Failed to delete directory '/DIM1\data', as it's not empty.
      Content: [/DIM1\data\chunkconnector_regions.dat, /DIM1\data\neoforge_data_attachments.dat]

That is the game's own file fixer moving the per-dimension folders to the new layout, finding this
mod's files in the way, and leaving them. It names the file. A migration therefore has three
sources to read rather than one, because the old layout put each dimension's store somewhere
different:

| dimension | pre-26.1 path |
|---|---|
| overworld | `<save>/data/chunkconnector_regions.dat` |
| the nether | `<save>/DIM-1/data/chunkconnector_regions.dat` |
| the end | `<save>/DIM1/data/chunkconnector_regions.dat` |

**The upgrade is not silent, and that bears on how bad this is.** Vanilla asks twice before it
touches anything - `BackupConfirmScreen` ("Create a backup before upgrading this world?") and then
`ConfirmScreen` ("Upgrading World Completed - Do you want to join the world now?"). So a player is
always offered a backup first, and the orphaned file is in that backup as well as in the save.
Both prompts are asserted rather than clicked past, so a release that stopped asking fails here.

**Pressed by label, not by coordinate**, which is why `buttons` and `press` were added to
Dev-Harness. The three buttons move with the window size, the GUI scale and the Minecraft version,
so a hardcoded position would have measured this machine's window instead of the upgrade - and
would have done it silently, by pressing whatever had moved into those pixels. `press` refuses on
zero matches and on several, so a version that rewords a button fails loudly instead of pressing
Cancel and reporting that it worked. Worth saying how the pass learned the shape of this: the
first run knew about neither dialog and reported a stuck client, and the second knew about one.

## The descent to 1.21, which made the range two loaders wide

Three new branches - `1.21.5-multiloader`, `1.21.3-multiloader`, `1.21.1-multiloader` - each cut
from the one above it rather than from `1.21.8-multiloader`. Every floor below is measured, and
every one is the oldest build its line published except Fabric at 1.21.5.

| Branch | Minecraft | NeoForge | Fabric API |
|---|---|---|---|
| `1.21.5-multiloader` | 1.21.5 | `[21.5.74,)`, 45 of 45 | `>=0.118.1`, 33 of 44 |
| `1.21.3-multiloader` | 1.21.3, 1.21.4 | `[21.3.56,)`, 45 of 45 | `>=0.106.1`, 10 of 10 |
| `1.21.1-multiloader` | 1.21, 1.21.1 | `[21.0.143,)`, whole line | `>=0.101.2`, 39 of 39 |

**FORGE IS DELIBERATELY ABSENT BELOW 1.21.8, and not for want of effort.** Forge has no hook that
draws in the level before 58.0.10: 131 client event classes at 55.1.18 and none of them draws
there, no frame graph, and `RenderLevelStageEvent` was always NeoForge's. `AddGuiOverlayLayersEvent`
exists, so the HUD half would work and only the region curtain - the point of the mod - would be
missing. Mixing into vanilla rendering to fake it was considered and declined. The reason is
recorded in each branch's `settings.gradle` where the `include 'forge'` used to be.

**1.21.5 was the expensive one, and all four of its faults were real.** `EventBusSubscriber` picks
its bus PER CLASS on this line, not per method, so one mod-bus listener sharing a class with game-bus
listeners kills the whole class at CONSTRUCT - and `AutomaticEventSubscriber` names only the first
offender, so a mixed class reads as one stray listener. That forced the client mod-bus listener into
its own file. Fabric API 0.114.1 through 0.118.0 cannot apply their own mixins to released 1.21.5
at all, because they were published against pre-releases. And the Fabric module had been reading
seven private vanilla render members through `fabric-transitive-access-wideners-v1` without ever
declaring them, which works on the API builds a branch happens to pin and nowhere else.

**1.21.1 cost one run, for a data file rather than code.** The crafting recipe needs the
`{"item": "..."}` ingredient form below 1.21.2, where `Ingredient` reads a `HolderSet` above it.
That is a DATA error - logged once at load, recipe absent afterwards, item still obtainable - so
every pass that gives itself the Connector passes. Only the loading pass's insistence that the mod
log NOTHING caught it, the same breadth that caught vanilla's `FileFixUtil` during the 26.1 world
upgrade.

**AND THE MINECRAFT RANGES ARE MEASURED TOO, which took a fifth script.** Two of these branches
span two Minecraft versions, and `floor-probe.sh` launches only the one the branch compiles
against - so each span had an end that the loader would hand the jar to on the strength of the
jar's own metadata and nothing else. `../Version-Runner/span-probe.sh` launches the other end.
Each rung names the Minecraft version it expects and the launch log is read back to confirm it,
because a span run that quietly provisioned the compile target would look identical to a pass.

| Branch | End measured | On | Result |
|---|---|---|---|
| `1.21.1-multiloader` | 1.21.1, NeoForge | 21.1.1, oldest of 263 | green |
| `1.21.1-multiloader` | 1.21, Fabric | 0.102.0+1.21 | green |
| `1.21.3-multiloader` | 1.21.4, NeoForge | 21.4.121, oldest of 39 | green |
| `1.21.3-multiloader` | 1.21.4, Fabric | 0.119.4+1.21.4 | green after a fix |

TWO OF THOSE RUNGS ARE NOT THE ONES THE PROBLEM LOOKED LIKE. The NeoForge end of
`1.21.1-multiloader` is 1.21.1 - its own compile target - because its floor rung 21.0.143 is a
1.21 build, so NeoForge had run the bottom of that range and never the top. The first version of
the span script refused that rung on the grounds that the compile target must already be covered,
which was a guess dressed as a check; it now says what it cannot know and runs.

**THE ONE BREAK WAS pack.mcmeta, AND IT WAS A REAL ONE.** Every branch declared `pack_format` 64
with `supported_formats` `[64, 88]` - 1.21.8's resource format, and a window reaching up to 26.x.
The descent carried that file down unchanged, which left all three new branches BELOW the range
their own metadata claimed to support. Resource formats are 34 at 1.21 and 1.21.1, 42 at 1.21.3,
46 at 1.21.4, 55 at 1.21.5 and 64 at 1.21.8, read from each version's `version.json` rather than
recalled. `1.21.3-multiloader` now declares `[42, 46]`, a genuine span, because a single value
would be wrong at one end of its range whichever end it named. The branches from 1.21.8 up sit
inside the old window, so nothing shipping was affected.

What it actually cost is narrower than the message suggests - `Removed resource pack
chunkconnector from options because it is no longer compatible`, with the pack present in the
ResourceManager on the next line of the log, because Fabric registers a mod's pack as built-in
regardless. The assets were never missing; what 1.21.4 dropped was the stale `options.txt` entry
naming them. The loading pass caught it because it asserts this mod logs NOTHING, which is the
third time today that assertion earned its keep.

AND IT SHOWED UP ON EXACTLY ONE OF THE TEN RUNS THAT TOUCH THESE BRANCHES. 1.21.1, 1.21.3 and
1.21.5 were all equally outside the window and all equally green, on both loaders - NeoForge does
not check the format, and Fabric only complains when `options.txt` happens to name the pack. It
took the one Minecraft version nothing had ever launched to say so.

## The access wideners, and a claim about them that was wrong

Every Fabric module now declares the vanilla render members it reads. They did not before: the
curtain's `RenderType` is built from members that are private, protected or package-private, and
the modules reached them through Fabric API's `fabric-transitive-access-wideners-v1`, which widens
a broad set of render internals for anything that depends on it. Nothing was broken - the jars
compiled, loaded and drew - but their access to vanilla rested on a list somebody else maintains
for their own reasons, and a build that stopped widening one member would have failed at FIRST
DRAW, not at build and not at load.

| Branch | Namespace | Render entries |
|---|---|---|
| `1.21.1`, `1.21.3` | named | 8 - the seven `RenderStateShard` fields and the 7-argument `create` |
| `1.21.5`, `1.21.8`, `1.21.10` | named | 7 |
| `1.21.11` | named | 2 |
| `26.1` | official | 2 |

**AND IT WAS FOUR BRANCHES, NOT THE THREE THIS WAS WRITTEN UP AS.** `26.1-multiloader` - this one -
had the identical gap and was not in the list. The three named branches were the ones noticed; the
fourth was found only by checking rather than by remembering.

**THE FLOORS DID NOT MOVE, AND THE EARLIER ENTRY HERE SAID THEY WOULD.** It claimed this made the
floors "narrower than necessary". That was wrong, and each floor turns out to have been sitting on
a real constraint the whole time: `1.21.8` at `>=0.129.0` is the oldest build its line ever
published, 11 of 11; `1.21.10` at `>=0.137.0` is the first build carrying `WorldRenderEvents` at
all, with the three below it lacking the hook; `1.21.11` at `>=0.139.4` is the first build whose
client even starts, 0.135.1 through 0.139.3 failing to apply their own mixins. The transitive
widener was never what held any of them up. What the declaration buys is that the dependency is
the mod's own - which was the half of the original claim that was true.

Counts differ per branch because the render system does, not because some branches declare less of
the same list. 1.21.11 needs two where 1.21.10 needs seven because it finished pulling
`RenderStateShard` apart: `LayeringTransform.VIEW_OFFSET_Z_LAYERING`,
`OutputTarget.ITEM_ENTITY_TARGET`, `RenderSetup.builder` and every builder method this mod calls
became public there. Five of 1.21.10's seven entries would name members that do not exist at
1.21.11. Every entry was read with `javap` from that version's own jar - Loom's named jar below
1.21.11, and `minecraft-merged.jar` directly at 26.1, which ships unobfuscated.

One debt is left on the branches above: `1.21.5-neoforge` declares `[21.5.79,)` with nothing
measured behind it.


## What 26.2 needed, and the constant whose meaning inverted

Two loaders here, not three. See `settings.gradle` for why Forge is absent; the short version is
that its hook outlived the API it drew with.

**The depth buffer reversed, and the compiler cannot see it.** `DepthStencilState.DEFAULT` went
from `(LESS_THAN_OR_EQUAL, true)` at 26.1 to `(GREATER_THAN_OR_EQUAL, true)`, and every vanilla
pipeline flipped with it — `DEBUG_FILLED_SNIPPET`, which this mod's pipeline is built from, now
reads `(GREATER_THAN_OR_EQUAL, false)`. Minecraft moved to a reversed-Z depth buffer: near is
1.0, far is 0.0, so "closer" is the GREATER comparison now.

Nothing about the enum's name, type or arity changed. The old line compiled unchanged and meant
the opposite of what it said — the curtain drawn only where terrain is in FRONT of it, hidden
everywhere it should show. No error, no warning, no log line, and every assertion in
`loading-pass.ps1` still green.

This page has collected six kinds of break so far: a missing symbol, a changed descriptor, a
renamed type, a reworked API, a data file the loader silently dropped, and a listener the bus
refused. This is a seventh and the worst-behaved of them: **a constant whose spelling stayed put
while its meaning inverted.** Only `visual-pass.ps1` stands between it and a shipped jar that
draws nothing a player would recognise.

**`MultiBufferSource` is deleted from the game.** Not moved, not renamed. `RenderBuffers`
survives as three terrain-section accessors and `Minecraft.renderBuffers()` is gone with it.
Immediate mode — take a buffer, write quads, `endBatch` — is not an API any more. Geometry is
submitted into a collector during a collect phase, bucketed, and drawn from the frame graph.

So `renderLevel` does not draw. It is `buildSubmit`, returning a vanilla
`CustomFeatureRenderer.Submit` — pose snapshot, render type, callback — or null when there is
nothing to draw. Every type in that node is vanilla, so the whole node belongs in `common/`; what
is not loader-neutral is the collector and the choice of bucket, and each module now makes that
one call and nothing else. That is a NARROWER seam than the method it replaces, which had to be
handed a `PoseStack` and trusted to find a buffer.

**The obvious call is the wrong one on both loaders.** NeoForge's `submitCustomGeometry` and
Fabric's `TRANSLUCENT_CUSTOM_GEOMETRY` route by render type into a bucket drawn BEFORE translucent
terrain. Terrain writes depth. The curtain would be laid down and then painted over by every pane
of glass and every block of water in front of it — the exact failure the render-stage choice has
existed to avoid since 1.21.8. Both modules name the bucket explicitly instead:
`submitSpecial(RenderPhaseKeys.AFTER_TERRAIN, node)` on NeoForge,
`submitCustom(SubmitRenderPhases.AFTER_TERRAIN, node)` on Fabric. Same position in the pipeline,
for the fourth Minecraft line running, reached now by a third mechanism.

**The access widener needed nothing, which is not what the rewrite suggested.** `RenderType.create`
is still package-private with the same `(String, RenderSetup)` descriptor and still the only
overload; the snippet field is still private; `getVisibleChunkIfPresent` is still protected. And
the submit path adds nothing — `PoseStack.Pose.copy()`, `.pose()`,
`SubmitNodeCollector.CustomGeometryRenderer.render` and the `Submit` constructor are all public
already. A large rewrite of HOW geometry reaches the screen turned out to be orthogonal to WHICH
members a mod is allowed to name.

### The floors, and a first-draw failure from a new direction

| Loader | Floor | Line position | Measured |
|---|---|---|---|
| NeoForge | `26.2.0.57` | oldest of the line | loading + visual green |
| Fabric API | `0.153.0+26.2` | 24th of 36 | loading + visual green; `0.152.2` probed broken |
| Forge | — | — | no module; see `settings.gradle` |

NeoForge's floor is free, as it was at 26.1. Fabric's is not, and the reason is a class that did
not exist yet: `SubmitRenderPhases`, which names the bucket above. `LevelRenderEvents
.COLLECT_SUBMITS` exists far below 0.153.0 and fires normally, so the older builds get as far as
calling this mod and then die inside it.

**And they die at FIRST DRAW.** 0.152.2 compiles this module without complaint, loads it, reaches
the title screen, joins a world, and throws `NoClassDefFoundError: SubmitRenderPhases` the first
time the level renders. That is the failure shape the access-widener section warns about, arriving
from a direction it does not cover: the member was fine, the CLASS was missing. A build-and-load
check calls 0.152.2 green.

Found by unpacking the nested `fabric-rendering-v1` jar out of each API bundle — six downloads
rather than an eighteen-build walk — then certified from both sides by probe. 13 of the 36 builds
on the line are admitted, and the newest is among them, so no player is shut out.

**Two rig faults of mine, both in the wrapper rather than the instrument.** The bisection helper's
pattern matched two rungs, so each step silently overwrote the NeoForge candidate with a Fabric
API version; and the helper filtered the probe's output to `FLOOR-*` lines, so when `floor-probe.sh`
correctly refused to measure a dirty working tree, the refusal arrived as silence. Both failed
toward "nothing was measured" while looking like a clean result — the same shape as the span-probe
guard and the `client.sh` poll loop before it. The instrument was right all three times.


### Run results at 26.2

Every pass, both loaders, at the versions the branch declares. 97 assertions per loader, 194 in
all, no failures.

| Loader | Version | Loading | Visual | Admin | Neighbour | Server | Two-player |
|---|---|---|---|---|---|---|---|
| NeoForge | 26.2.0.95 | 20/20 | 14/14 | 15/15 | 10/10 | 28/28 | 10/10 |
| Fabric | 0.161.1+26.2 | 20/20 | 14/14 | 15/15 | 10/10 | 28/28 | 10/10 |

The floors above were measured on `loading` and `visual` only, which is what `floor-probe.sh`
runs. These rows are the deeper set at the declared versions, so the rung meets the same standard
as the branches below it rather than resting on the floor probe alone.


## What 26.3 needed, and two of my predictions it refuted

Two loaders, as at 26.2. Forge was re-checked at 66 rather than carried over — zero `*Submit*`
classes, 127 client event classes, `PassDefinition` still handing a pass no collector and no
consumer. It did change shape (`extracts` is three-argument now and both methods are abstract, so
the deprecated form whose removal 26.2 scheduled is in fact gone), but none of that gives a mod
anywhere to put geometry. See `settings.gradle`.

**The GPU state left blaze3d.** `DepthStencilState`, `RenderPipeline` and `CompareOp` moved to
`com.mojang.renderpearl.api.pipeline.*`, Mojang's new render module. Same names, same shapes,
three import lines — the cheapest kind of break on this page.

**`OutputTarget` is deleted, and translucency is OIT now.** `ITEM_ENTITY_TARGET` used to say "draw
into the item-entity framebuffer", which was how a translucent thing got composited after terrain
without fighting it for depth. 26.3 moves translucency to order-independent transparency, where a
translucent render type is drawn three times — once per stage (depth bounds, transmittance,
accumulate), each with its own pipeline. The question changed from "which buffer" to "which three
pipelines", and the answer goes in `setOitPipelines`.

### The OIT set, where this branch departs from `26.3-neoforge`

That branch builds its own `OitPipelineSet` through `OitPipelineSet.builder(Identifier, ..)`, and
its own comment is clear that the `Identifier` overload is **NeoForge's addition** — vanilla has
only `builder(String, ..)`, which resolves the name into the `minecraft:` namespace. A multiloader
`common/` can call neither: NeoForge's overload does not exist on Fabric, and the vanilla one would
put three mod pipelines in vanilla's namespace.

It turned out not to be worth solving. Vanilla builds `OIT_DEBUG_FILLED_BOX` as
`OitPipelineSet.builder("debug_filled_box", RenderPipeline.builder(OIT_DEBUG_FILLED_SNIPPET))
.build()` and registers it itself — read out of `RenderPipelines`' static initialiser with
`javap -c`, not assumed — and the neoforge branch's custom set is that same construction with no
modifiers and a different location string. Identical GPU state. So reusing vanilla's set needs no
NeoForge-only overload, no registration on either loader (vanilla already did it), and no access
widener, because `OIT_DEBUG_FILLED_BOX` is public where `OIT_DEBUG_FILLED_SNIPPET` is private. What
is given up is having the mod's own name on three debug labels.

### The widener descriptor went stale and nothing complained

`DEBUG_FILLED_SNIPPET` is a `renderpearl` `Snippet` at 26.3 where it was a `blaze3d` one. The
widener came up from 26.2 still naming the old type, and the Fabric module **compiled clean** while
reading that private field: Loom matched the entry on owner and name and did not hold the
descriptor against it.

So a stale descriptor here is neither a build error nor a load error. That is the whole reason every
branch re-reads these members out of its own jar with `javap` rather than trusting that a green
build means the widener still describes the game.

### `ModConfig.Type.SERVER` is gone — the first rung broken by NeoForge, not Minecraft

The enum went `{COMMON, CLIENT, SERVER, STARTUP}` to `{LOCAL, CLIENT, SYNCED, STARTUP}`: the axis is
"is it synchronised" rather than "which side owns it". `SERVER` is `SYNCED` — same ordinal, same
two-path loading, and NeoForge's own javadoc still calls `Type.SYNCED` "server configs".

It has a user-visible edge. `Type.extension()` is `name().toLowerCase()` and the file is
`<modid>-<extension>.toml`, so the config is `chunkconnector-synced.toml` here and was
`chunkconnector-server.toml` below. The loader has no migration for that, so an existing file is
not read and a fresh one is written with defaults. **A server operator upgrading across this
boundary has to rename the file by hand**, and that belongs in a release note.

### pack.mcmeta, where my correction was worse than the staleness

26.3's resource format is 97 and its data format 121. The file carried `pack_format` 64 with
`supported_formats` `[64, 88]` up from 1.21.8.

The old range was stale but **not harmful**: measured across every branch that carried it, 1.21.8
is 64, 1.21.10 is 69, 1.21.11 is 75, 26.1.2 is 84 and 26.2 is 88 — exactly the declared ceiling, so
it was sound for five branches and got one more version out of its guess than whoever wrote it knew.
At 26.3 the full pass set still ran green with it in place, and `chunkconnector` sat in the
ResourceManager with no "no longer compatible" line, because both loaders register a mod's pack as
built-in whatever its format claims.

Then setting `pack_format` to 97 crossed a deprecation threshold that 64 had been sitting below, and
the game said so outright: *"Pack key supported_formats is deprecated starting from pack format 65.
Remove supported_formats from your pack.mcmeta."* Five warnings a launch, and because the loading
pass asserts this mod logs nothing, **the NeoForge floor probe went from green to red on a change
meant to be a correction.** The instrument caught my edit, not the game's.

The shape was then taken from vanilla rather than guessed: 26.3's own datapacks declare only
`min_format` and `max_format`, no `pack_format` and no `supported_formats`. The window here is 97 to
121 because this jar is BOTH packs at once — Minecraft reads one `pack.mcmeta` for the resource role
and the data role, validating against a different current format each time, which is why the
warnings quoted two different thresholds (65 and 82).

### The floors, and two markers that predicted nothing

| Loader | Floor | Line position | Measured |
|---|---|---|---|
| NeoForge | `26.3.0.76` | oldest of 41 | loading + visual green |
| Fabric API | `0.160.3+26.3` | 30th of 45 | loading + visual green; `0.160.2` broken |
| Forge | — | — | no module |

Fabric's floor is set by **Fabric API failing against release 26.3**, not by anything in this mod.
`0.153.1` dies applying `fabric-entity-events-v1`'s `PlayerMixin`, whose `@Inject` on
`startSleepInBed` declares `(BlockPos, CallbackInfoReturnable)` where 26.3 wants
`(AbstractBedBlock, BlockState, BedRule, BlockPos, CallbackInfoReturnable)`. `0.160.2`, one build
below the floor, gets further and dies on *"Mixin transformation of
net.minecraft.client.renderer.extract.LevelExtractor failed"* inside `Minecraft.<init>`. Both are
builds made against a 26.3 snapshot that is not the release.

**I predicted this floor twice and was wrong twice.** First at `0.162.0`, where Fabric's rendering
mixins move from `blaze3d` to `renderpearl` — but `0.161.0` and `0.160.3` probe green with the
blaze3d-targeted mixins still in them, because those fail as WARNINGS and nothing this mod uses
depends on them. Then on a marker reading the bed-rule signature out of each build's
`fabric-entity-events-v1` jar, which came back identical on a build that works and one that does
not. That second marker was validated against the two already-measured points before being
trusted, which is the only reason it cost nothing. **Class presence predicts nothing here; the walk
took six probes.**

### The rig fault the walk uncovered, which is worth more than the floor

`which-client.ps1` exited with **no output at all** when nothing was listening on the harness port.
`client.sh` read that empty string as the owning host, compared it against the loader it wanted,
found them unequal, and reported `port 25800 is held by the <blank> host, not fabric` — a
cross-loader mixup that had not happened. The blank in the message was the only clue, and it hid a
real verdict three runs in a row.

`which-client.ps1` now prints `host=none`, and `client.sh` has a separate `owner_unknown` status:
reaching that check means the harness ANSWERED, so a client was up, and if the OS then reports
nobody listening then the client answered and went away between the two questions. The probe calls
that INCONCLUSIVE and says nothing was measured, which leaves the floor unclaimed rather than
wrongly explained.

This is the **third** time this rig has failed in that same direction, after the span-probe guard
that skipped a rung it could not reason about and the `client.sh` poll loop. The pattern is always
an unknown turned into an assertion.

### Run results at 26.3

Every pass, both loaders, at the versions the branch declares. 97 assertions per loader, 194 in all,
no failures.

| Loader | Version | Loading | Visual | Admin | Neighbour | Server | Two-player |
|---|---|---|---|---|---|---|---|
| NeoForge | 26.3.0.119 | 20/20 | 14/14 | 15/15 | 10/10 | 28/28 | 10/10 |
| Fabric | 0.169.0+26.3 | 20/20 | 14/14 | 15/15 | 10/10 | 28/28 | 10/10 |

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
