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
| 1.21.10 | 21.10.64 | yes | 9/9 | 8/8 | 14/14 |
| 1.21.11 | 21.11.48 | no | - | - | - |

The 1.21.11 row is what THIS branch's source does on 1.21.11 - 37 compile errors, detailed
below. It was ported on `1.21.11-multiloader`, which runs green on all three loaders across all
six passes.

**Re-measured after the passes converged.** The five scripts in `testing/` are byte-identical on
every branch now, so their assertion counts are a property of the scripts rather than of this
branch: `loading-pass.ps1` 20, `visual-pass.ps1` 14, `admin-pass.ps1` 15, `neighbour-pass.ps1` 10.

All three loaders ran green at their floors: NeoForge 21.10.63, Forge 60.0.19 and Fabric API
0.137.0, each 20/20 loading and 14/14 visual, through `floor-probe.sh all:1.21.10-multiloader`.

This was the first branch with three loaders. `1.21.8-multiloader` carries the same layout
down one Minecraft line and `1.21.11-multiloader` one line up. See those branches for their own
results.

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
version between this branch and `1.21.8-multiloader` to argue about, and none between it
and `1.21.11-multiloader` above. The same thing happened at
1.21.2 and 1.21.6/1.21.7, below the `1.21.3-neoforge` and `1.21.8-neoforge` branches.

For 1.21.11 see `1.21.11-multiloader`; for 1.21.8, `1.21.8-multiloader`; for 1.21.5,
`1.21.5-neoforge`; for 1.21.3 and 1.21.4, `1.21.3-neoforge`; for 1.21 and 1.21.1,
`1.21.1-neoforge`. `1.21.8-neoforge` and `1.21.11-neoforge` are the NeoForge-only branches for
those two lines, and remain where each one's own climb is recorded in first-person detail.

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

### Why 1.21.11 failed here

37 errors, and they are not about chunks at all. `net.minecraft.resources.ResourceLocation` is
gone, taking 20 of them, and `RenderType`, `RenderStateShard` and `Util` are gone with it. The
permission API changed too: `ServerPlayer.hasPermissions(int)` and `CommandSourceStack
.hasPermission(int)` are both gone, which touches every `AdminService` entry point and the
command tree.

**"Gone" is as far as this measurement reaches, and an earlier version of this section went
further than it should have.** It said `ResourceLocation` had "moved package", and that the other
three "moved with it". Of the four that is true of exactly two. `ResourceLocation` was *renamed*
to `Identifier` inside the package it was already in. `RenderStateShard` was *deleted* outright,
and a porter following that sentence would have gone looking for a package that does not exist.
Only `RenderType` and `Util` actually moved.

The mistake is left on the page rather than quietly fixed, because of how it was made. `javac`
reports a symbol it could not resolve; it cannot tell a class that moved from one that was
renamed or deleted, so all three arrive as `cannot find symbol` and the reader supplies the
difference. That is the same shape as every other confident instrument recorded here — an answer
about something the tool was not measuring. A compile probe bounds the work. It does not describe
it.

The probe had said 142 for 1.21.11 and named `AdminActionPayload` as the first error — stale
again, and this time misleading as well: `AdminActionPayload`'s errors here are all
`ResourceLocation` imports, not the payload API the probe was pointing at.

That was a real porting job rather than a mechanical sweep, and it is done. `1.21.11-multiloader`
carries it: green on all three loaders across all six passes, 234 assertions. What it needed in
full, including the two shapes the permission change arrives in, is recorded there.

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
passes the same assertions. No count here: the passes are byte-identical on every branch now, so
their counts are a property of the scripts and are recorded once, under "Run results".)*
