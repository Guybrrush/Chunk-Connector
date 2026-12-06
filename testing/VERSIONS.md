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
| 1.21.10 | 21.10.64 | 74 errors | `RegionActivator:90` |
| **1.21.11** | 21.11.48 | 142 errors | `AdminActionPayload` |
| **26.1.2** | 26.1.2.130 | 101 errors | `AdminActionPayload` |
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

The gap has never closed. Measured from the branch directly below in each case: 1.21.8 predicted
60 and cost 13, 1.21.10 predicted 74 and cost 8, 1.21.11 predicted 142 and cost 37, 26.1
predicted 101 and cost 70. And the named "first error" has been `AdminActionPayload` for the last
two rungs running, while being about something else entirely both times.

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

It has since happened twice more, so it is a pattern rather than an incident: at 1.21.11 loose
primitives became `NameAndId`, and at 26.1 `LevelSettings`' `hardcore` and `difficulty` became
`LevelSettings.DifficultySettings`. Each time the fix has the same shape - reflect on the
constructor first, and read the new type out of the parameter list of the method that wants it
rather than naming it.

### A seventh, where nothing changed except what the code means

26.2 produced the only one of these that **no** amount of building, loading or running will tell
you about.

```java
.withDepthStencilState(new DepthStencilState(CompareOp.LESS_THAN_OR_EQUAL, false))
```

That line is correct at 26.1 and wrong at 26.2, and it is the same line. 26.2 moved Minecraft to a
**reversed-Z depth buffer**: near is 1.0, far is 0.0, so the comparison that means "closer than
what is already there" went from `LESS_THAN_OR_EQUAL` to `GREATER_THAN_OR_EQUAL`. Every vanilla
pipeline flipped with it - `DepthStencilState.DEFAULT` included.

`CompareOp` kept its name, its package, and all of its constants. The constructor kept its
signature. So the code above compiles, the pipeline registers, the mod loads with a clean log, and
the region boundary is then drawn **only where terrain is in front of it** - inside-out, invisible
exactly where it should be solid.

The first six questions all have a mechanical detector. A compile catches the first; launching
catches the second and third; a listener registration or a `NoSuchMethodError` catches the fourth
and fifth; the sixth is caught by the compiler as soon as you try to name the new type. This one
has none. There is no error to grep for, because nothing is wrong as far as the JVM is concerned.
It was caught by a screenshot and could not have been caught by anything else, which retroactively
justifies every capture on this page.

The general shape: **when a mod states GPU state explicitly rather than inheriting it, it also
owns the conventions that state is expressed in.** Stating it is still the right call — the comment
in `RegionHighlightRenderer` argues why, and 26.1's own history of the vanilla debug snippet
quietly acquiring and keeping a depth-write flag is the argument. But the price is that a
convention flip is now a silent bug rather than an inherited fix, and the only instrument that
reads it is your eyes.

### An eighth, behind a setting the tests never touch

26.3 produced one that is worse than the seventh in a specific way: it is a **hard crash**, not a
cosmetic fault, and every instrument this project owns reported green anyway.

26.3 deleted `OutputTarget` — the thing that used to say which framebuffer a render type drew
into — and `RenderSetupBuilder.setOutputTarget` with it, because order-independent transparency
replaced the composite-from-a-second-target model. A render type now carries a companion
`OitPipelineSet` instead. The obvious port is to drop the call that no longer compiles:

```java
RenderSetup.builder(REGION_SURFACE_PIPELINE)
        .sortOnUpload()
        .setLayeringTransform(LayeringTransform.VIEW_OFFSET_Z_LAYERING)
        .createRenderSetup()          // and nothing where setOutputTarget used to be
```

That compiles, loads, registers, draws, and passes **every assertion on this page**. OIT sits
behind `improvedTransparency`, a plain checkbox in Video Settings that **defaults to off** — also
set by a graphics preset and toggleable from a debug keybind. With it off nothing reaches the OIT
path. With it on, `SubmitNodeCollection` collapses every translucent bucket into one
`oitTranslucent` phase — `afterTerrain` included, which is the bucket this mod submits to — and
`PreparedRenderType.drawFromBufferOit` throws on the first frame a region is visible:

```
java.lang.IllegalStateException: Render type chunkconnector_region_surface does not have OIT
pipelines set up.
    at PreparedRenderType.drawFromBufferOit(PreparedRenderType.java:34)
```

**This was built and watched happening, not reasoned about.** A jar with the call simply dropped
was put in front of a 26.3 client with the setting on; it died on the first frame after one chunk
was linked, with the crash report above. The same jar had just produced control 29/29, loading
10/10, visual 7/7 and admin 14/14. The screenshots looked right, because the harness never turns
the setting on.

So the eighth question is not "did it break" but **"did it break anywhere the tests do not go"** —
and the honest answer is that this project's instruments only ever measure the default
configuration of one client. The fix was found by reading what the deleted method had been *for*,
which is the only detector this category has.

## Run results

The jar built on **this** branch, launched through `../Version-Runner` and put through all three
passes: `loading-pass.ps1` (10 assertions), `visual-pass.ps1` (7) and `admin-pass.ps1` (14). No
range widening was needed this time - there is no version above to probe.

A control run comes first every time, now as a script: `../Dev-Harness/control-pass.ps1`, run with
the mod absent. If the instrument is broken, a failure higher up means nothing — and it has now
found instrument breaks on five consecutive rungs: four at 1.21.8, four at 1.21.10, five at
1.21.11, ten failures from two root causes at 26.1, and at 26.2 six separate breaks plus the
discovery that its own first assertion had never checked anything. See "the instrument broke
first".

**26.3 is the first rung in six where it did not break at all** - 29/29 with nothing changed in
`Compat.java`, so this is also the first rung that owes no regression sweep. The reason is
legible rather than lucky: 26.3 extracted the GPU abstraction into `com.mojang.renderpearl` and
left `blaze3d`'s window, platform and vertex layer where it was. The harness drives a client;
the mod draws with a pipeline. The split happened to fall between them.

| Minecraft | NeoForge | Loads | Loading | Visual | Admin |
|---|---|---|---|---|---|
| 26.3 | 26.3.0.119 | yes | 10/10 | 7/7 | 14/14 |

**Re-measured after the passes converged.** The five scripts in `testing/` are
byte-identical on every branch now, so their assertion counts are a property of the
scripts rather than of this branch: `loading-pass.ps1` 20, `visual-pass.ps1` 14,
`admin-pass.ps1` 15, `neighbour-pass.ps1` 10.

On this branch, NeoForge 26.3.0.76 ran 20/20 loading, 14/14 visual, 15/15 admin and 10/10
neighbour.

The sentence and table above record the earlier climb, with the pre-convergence scripts,
and are left as they were measured.

**This branch supports `[26.3]` exactly, and that is the whole 26.3 line** - NeoForge has published
41 final builds in the 26.3 series, from 26.3.0.76 to 26.3.0.119, and every one of them targets
Minecraft 26.3, so the pin is not narrower than the evidence.

Both boundaries are clean, and the one above is of a kind this page has not had before:

- **Below:** 26.2 is its own Minecraft version with its own branch, `26.2-neoforge`. Nothing sits
  between them. The 26.2 jar, range widened, dies here with `NoSuchFieldError: ModConfig$Type does
  not have member field 'SERVER'` - the boundary that branch recorded, and the one this rung
  fixed.
- **Above:** nothing. **26.3.0.119 is the newest NeoForge build in existence**, and there is no
  26.4 or 27.x, not even a beta. For the first time in this climb the upward boundary is not a
  version that breaks the jar but the end of the tree, so there is nothing to probe and nothing to
  record. This branch is the top.

For 26.2 see `26.2-neoforge`; for 26.1.2, `26.1-neoforge`; for 1.21.11, `1.21.11-neoforge`; for 1.21.10,
`1.21.10-neoforge`; for 1.21.8, `1.21.8-neoforge`; for 1.21.5, `1.21.5-neoforge`; for 1.21.3 and
1.21.4, `1.21.3-neoforge`; for 1.21 and 1.21.1, `1.21.1-neoforge`.

The screenshots were looked at, not just counted, and on this rung they were looked at **twice** -
once with improved transparency off and once with it on, because off is the only state the three
passes ever see. The boundary renders correctly in both: occluded by the terrain steps and the
hillside in front of it on generated terrain, blending over the tree trunk and leaves behind it.
With OIT on that is also the proof that `setOitPipelines` is wired correctly, since the
alternative is not a wrong-looking frame but a crash. The chunk-map overlay still draws its grid,
its text, its coloured cells and its player marker. The admin panel was photographed separately,
populated, because `admin-pass.ps1` asserts on it without ever capturing it.

One thing the captures show that is **not** a 26.3 regression: a single-chunk region fills the
whole frame with its colour at close range, and the crosshair readout is drawn in the region's own
colour against that wash, so it reads colour-on-colour. Both are long-standing and are on this
page's open list, not this rung's.

The client log was read too: zero `ERROR` or `FATAL` lines from the mod, and the loading pass's
own log-cleanliness assertion passed. The log does carry vanilla's own `oshi` failures reading
Windows performance counters, inside `SystemReport.ignoreErrors` where vanilla swallows them -
present with the mod absent as well, and not ours.

Worth recording from that log: **26.3 ran on Vulkan**, not OpenGL -
`com.mojang.renderpearl.backend.vulkan.VulkanBackend: Preferring discrete GPU`. The renderpearl
extraction is not a repackaging exercise; it shipped a second backend and that backend is the
default on this machine. Every 26.3 result on this page was measured through it.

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

37 errors, and almost none of them about chunks. The probe had said 142 and named
`AdminActionPayload` as the first error — stale again, and misleading this time as well:
`AdminActionPayload`'s errors here are all `ResourceLocation` imports, not the payload API the
probe was pointing at.

**`ResourceLocation` was renamed `Identifier`**, which accounts for about twenty of the 37, plus
`ResourceKey.location()` → `identifier()` and `FriendlyByteBuf.readResourceLocation()` →
`readIdentifier()`. For source being ported this is find-and-replace. It is not harmless, though
— see what it did to the harness below.

**`RenderStateShard` finished dying.** At 1.21.5 the GPU state moved into `RenderPipeline` and
`CompositeState` kept the remainder; at 1.21.11 the class is gone outright and its leftovers are
named types in a new `client.renderer.rendertype` package:

| 1.21.10 | 1.21.11 |
|---|---|
| `RenderStateShard.VIEW_OFFSET_Z_LAYERING` | `LayeringTransform.VIEW_OFFSET_Z_LAYERING` |
| `RenderStateShard.ITEM_ENTITY_TARGET` | `OutputTarget.ITEM_ENTITY_TARGET` |
| `RenderType.CompositeState` | `RenderSetup` |
| `create(name, size, crumbling, sort, pipeline, state)` | `create(name, setup)` |

`RenderType` and `Util` moved package in the same sweep. Every value the mod passes is unchanged;
only where it is written down moved again.

**Numeric op levels became named permissions**, and this is the one place where the port had a
real decision in it. `hasPermissions(2)` and `source.hasPermission(2)` are both gone; a player
now carries a `PermissionSet` and is asked about a named `Permission`. The levels survive as
`PermissionLevel` — ALL(0), MODERATORS(1), GAMEMASTERS(2), ADMINS(3), OWNERS(4) — and
`Permissions.COMMANDS_GAMEMASTER` is defined as `HasCommandLevel(GAMEMASTERS)`, so it asks
exactly what the old call asked.

The tempting alternative is for the mod to mint a `Permission.Atom` of its own, so a server could
grant region administration without granting `/gamemode`. That is a better model and it is
deliberately not taken: it would mean this branch gating on something no other branch has, so the
same server config would behave differently on 1.21.10 and 1.21.11. A port keeps the behaviour.
Changing who may administer regions is a feature, and belongs on its own.

**`ServerPlayer.playNotifySound` was removed**, with no replacement. The obvious substitute is
`level.playSound(...)` and it is wrong: that broadcasts to everyone in earshot, so a second player
standing nearby would hear the refusal buzz for a click they did not make. These sounds are the
wand answering one person. `RegionEditor` now sends the `ClientboundSoundPacket` the removed
method used to send, to that player's connection only.

One benign log entry survives the run, and it is NeoForge's own: `neoforge:custom_time_packet`
arriving after `leave` has torn the client level down, NPEing inside
`ClientPayloadHandler.handle`. No mod class appears anywhere in the trace.

### What 26.1 needed

70 errors in 14 files, from six changes — and this is the first rung where the version number
itself changed shape, so the expectation going in was a rewrite. It was not one. Six changes, and
four of them are renames.

The probe had said 101 and named `AdminActionPayload`. Stale again, and wrong again in the same
way as at 1.21.11: `AdminActionPayload` has no payload problem on this version at all.

**`ChunkPos` became a record**, which is 41 of the 70 on its own and is the only change that
touches the type this mod is built around.

| 1.21.11 | 26.1 |
|---|---|
| `pos.x`, `pos.z` (public fields) | `pos.x()`, `pos.z()` |
| `new ChunkPos(long)` | `ChunkPos.unpack(long)` |
| `new ChunkPos(BlockPos)` | `ChunkPos.containing(BlockPos)` |
| `pos.toLong()` | `pos.pack()` |
| `ChunkPos.asLong(x, z)` | `ChunkPos.pack(x, z)` |

The count is large and the risk is nil: every one is mechanical. **The packing is bit-for-bit
identical** — 26.1's `pack` is `x & 0xFFFFFFFFL | (z & 0xFFFFFFFFL) << 32` and 1.21.11's `asLong`
was the same expression, and `unpack` matches the old `ChunkPos(long)` constructor exactly. That
matters because those longs are what `RegionStore` persists and what `RegionSync` puts on the
wire; had the layout moved, a mechanical rename would have silently corrupted every saved region.
It was checked rather than assumed.

**`GuiGraphics` was renamed `GuiGraphicsExtractor`, and `render()` became
`extractRenderState()`.** The name is catching up with what the class has done since 1.21.6: it
stopped drawing anything and started appending to a `GuiRenderState` that is submitted later.
`Renderable` declares `extractRenderState` now, so an override still called `render` compiles
against nothing and fails `@Override` — which is exactly how it surfaced. The drawing calls moved
with it, `drawString` → `text` and `drawCenteredString` → `centeredText`, same parameters and the
same `dropShadow` default. `fill`, `enableScissor`, `disableScissor`, `guiWidth` and `guiHeight`
were untouched.

**`SavedDataType`'s id went from `String` to `Identifier`, which moves the file.**
`SavedDataStorage` resolves it as `id.withSuffix(".dat").resolveAgainst(<world>/data)` and
`Identifier.resolveAgainst` is `root.resolve(namespace, path)` — so the id is now a directory plus
a file name. Vanilla moved with it: `chunk_tickets.dat` is now `data/minecraft/chunk_tickets.dat`.

`"chunkconnector_regions"` becomes `chunkconnector:regions` → `data/chunkconnector/regions.dat`.
The hand-written prefix existed only because every mod's saved data used to share one flat
directory; the namespace does that job now. The alternative,
`Identifier.withDefaultNamespace("chunkconnector_regions")`, would have kept the file name by
squatting in vanilla's namespace, and was rejected. **Nothing migrates the old file** —
`SavedDataStorage.readSavedData` has no legacy fallback — but a 1.21.11 world cannot be opened by
26.1 without vanilla's own world upgrade anyway, and vanilla relocated its own saved data in the
same release.

**`displayClientMessage(Component, boolean)` was removed.** Both call sites passed `true`, which
is precisely `sendOverlayMessage`: at 1.21.11 `displayClientMessage` was a one-line forward to
`sendSystemMessage(component, actionBar)`, and `sendOverlayMessage` is
`sendSystemMessage(component, true)`. Same packet, same chat-visibility gate.

**`RenderPipeline.Builder.withDepthWrite(boolean)` folded into a `DepthStencilState` record**
alongside the depth test — `DepthStencilState(CompareOp, boolean writeDepth, float, float)` — so
the test has to be restated with the flag. The pipeline keeps the state it had.

A small thing worth recording, because checking it changed the answer: the port states the pair
explicitly rather than inheriting it, and the first version of this note said the explicit call
had been redundant since 1.21.5. It had not. `DEBUG_FILLED_SNIPPET` leaves depth write alone at
1.21.5, 1.21.8 and 1.21.10 - the mod's own call was carrying the behaviour on all three - and
only at **1.21.11** did vanilla add `.withDepthWrite(false)` to the snippet, quietly making it
redundant. 26.1 kept it.

Which is the argument for writing it out. A vanilla *debug* pipeline is free to change for
vanilla's reasons and has already done so once in four versions; depth write being off is one of
the three sentences that pipeline exists for. Inherited, it would stop being true on whichever
version takes it back out, and the only symptom would be the curtain no longer blending through
itself.

**`RenderLevelStageEvent.AfterParticles` is gone**, and the whole stage list was renamed around
vanilla's opaque/translucent "features" split. Both lists in firing order:

| # | 1.21.11 | 26.1 |
|---|---|---|
| 1 | AfterSky | AfterSky |
| 2 | AfterOpaqueBlocks | AfterOpaqueBlocks |
| 3 | AfterEntities | AfterOpaqueFeatures |
| 4 | AfterTranslucentBlocks | AfterTranslucentFeatures |
| 5 | AfterTripwireBlocks | AfterTranslucentBlocks |
| 6 | **AfterParticles** | **AfterTranslucentParticles** |
| 7 | AfterWeather | AfterWeather |
| 8 | AfterLevel | AfterLevel |

Side by side in order, not a mapping: only row 6 is a correspondence this port claims, and the
middle rows are shown lined up only because both lists happen to have eight entries. What
vanilla did to rows 3–5 was not checked, because nothing here fires on them.

Row 6 needed no judgement call. The curtain is translucent and must be drawn after everything it
blends over, so what it needs is *the last stage before weather* — `AfterParticles` then,
`AfterTranslucentParticles` now, whose own javadoc says it fires after translucent particle
features. Same position in the pipeline, different name.

**Three things that did not change, each checked rather than assumed.**

`TicketType` is untouched — same package, same five flags, same two constructors as 1.21.10 and
1.21.11. After three reworks in three rungs that was not the expectation.

`level = 33 - radius` holds for a **fourth** consecutive version:
`ChunkLevel.byStatus(FullChunkStatus.FULL)` is still 33, `addTicketWithRadius` still computes
`33 - radius`, `isTicketSameTypeAndLevel` is unchanged, and `packTickets` still filters on
`persist()`.

`FLAG_KEEP_DIMENSION_ACTIVE` stays unset. `ServerLevel`'s `emptyTime` gate still reads
`chunkSource.hasActiveTickets() || hasForcedChunks(this)`, so setting the flag would make region
tickets hold a dimension awake — which they have never done on any lower branch. That would be a
feature change, not a port.

**One metadata change, caught by the loading pass rather than the compiler.** 26.1 deprecated
`logoFile` and split it into `bannerFile` (the wide image) and `iconFile` (a square one). Both
now point at the same `logo.png`, which is 256×256: `banner()` still falls back to `logoFile` so
nothing about the look changes, but `icon()` has no fallback at all, so without `iconFile` the new
square slot would simply be empty — and a square image is what that slot was added for.

**The client log is clean.** Zero `ERROR` or `FATAL` lines across the whole run with the mod
installed - including the benign `neoforge:custom_time_packet` NPE that 1.21.11 produced on every
`leave`, which is gone. The only warnings are vanilla's own ten `/teleport` argument-ambiguity
notices, emitted at command-tree build before any mod is involved.

**No Parchment on this branch, and not by choice.** Parchment publishes per Minecraft version and
its data stops at 1.21.11; there is no 26.x release of it. Pointing the build at older mappings
would not be a fallback, it would be wrong names on a different jar. The cost is readability:
method parameters decompile as `p_123456_`. The build also needs **Java 25** — Mojang ships it to
end users from 26.1, so 21 will not load — and ModDevGradle **2.0.149**. This is the first rung in
the climb that changes the language level.

### What 26.3 needed

**Ten compile errors in two files, from two changes — one of them the largest single refactor in
the climb so far, and the other the first break NeoForge has ever caused here.** And then one more
edit that nothing reported, because the method it replaced had simply ceased to exist.

**Minecraft extracted its GPU abstraction into a separate library.** `com.mojang.blaze3d` went
from 376 classes to 158; `com.mojang.renderpearl` arrived with 269, split into `api`, `backend`
and `frontend` — and the backend has **two** implementations, OpenGL and Vulkan. `RenderPipeline`,
`DepthStencilState` and `CompareOp` are now `renderpearl.api.pipeline` types. That is four of this
rung's ten errors and all four are import lines.

What survived matters as much as what moved. `blaze3d` kept `platform.Window`,
`platform.InputConstants`, `vertex.PoseStack`, `vertex.VertexConsumer` and `pipeline.RenderTarget`
— the window, input and vertex layer. The split is between *talking to a GPU* and *talking to a
game*, and it is clean enough that the Dev Harness, which only ever does the latter, needed no
change at all.

The move is a move, checked rather than assumed: `CompareOp` has the same eight constants in the
same order, and `DepthStencilState` is the same record with one component added (`stencilTest`,
contributed by NeoForge) and the two-argument constructor intact. **`DepthStencilState.DEFAULT` is
still `(GREATER_THAN_OR_EQUAL, true)`** — reversed-Z survives, so 26.2's fix is still the right way
round. That is one `javap` and it is the only thing that could have told us.

**`ModConfig.Type` lost `SERVER`.** The first boundary in this climb caused by NeoForge rather
than Minecraft: `{COMMON, CLIENT, SERVER, STARTUP}` became `{LOCAL, CLIENT, SYNCED, STARTUP}`, so
the axis is now "is it synchronised" rather than "which side owns it". `SERVER` is `SYNCED`, and
that was established three ways rather than guessed — same ordinal (2), NeoForge moved its own
server config to `SYNCED` in the same release, and the loader's log string
`"...with default server config"` was edited to `"...with default synced config"` in place. The
two-path loading is unchanged too: instance-wide `config/` as primary, the world's `serverconfig/`
as an override, exactly as at 26.2.

It is a rename with a user-visible edge, and the edge is not the mod's to fix.
`ModConfig.Type.extension()` is `name().toLowerCase()` and the file is `<modid>-<extension>.toml`,
so the config is `chunkconnector-synced.toml` here and was `chunkconnector-server.toml` below.
There is **no migration in the loader** — grepped for, not assumed — so an existing file is not
read and a fresh one is written with defaults. A server operator crossing this boundary has to
rename the file by hand. Worth saying out loud in a release note.

**And the edit nothing reported.** `OutputTarget` was deleted outright rather than moved, taking
`setOutputTarget` with it, because order-independent transparency replaced the draw-to-a-second-
target model; vanilla renamed `ENTITY_TRANSLUCENT_CULL_ITEM_TARGET` to `ENTITY_TRANSLUCENT_CULL`
in the same release, which is the rename conceding the target is gone. The replacement is a
companion `OitPipelineSet` on the render type — three pipelines, one per OIT stage. Dropping the
call instead would have compiled and passed every test on this page and crashed any player who
ticks Improved Transparency; see "an eighth, behind a setting the tests never touch", where that
jar was built and watched dying.

Two details of the fix are worth keeping. The base snippet is `OIT_DEBUG_FILLED_SNIPPET`, which
deliberately carries **no** depth-stencil or colour-target state because each OIT stage supplies
its own — the 26.2 lesson seen from the other side, since the explicit `GREATER_THAN_OR_EQUAL`
that is right on the main pipeline would be wrong here. And the `Identifier` overload of
`OitPipelineSet.builder` is not optional for a mod: the `String` one is deprecated and resolves
into `minecraft:`, which would file three mod pipelines under vanilla's namespace.

**Nothing else needed touching.** `ChunkPos`, `SavedDataType`, `GuiGraphicsExtractor`,
`SubmitCustomGeometryEvent`, `RenderPhaseKeys.AFTER_TERRAIN`, `CustomFeatureRenderer.Submit` and
`LayeringTransform.VIEW_OFFSET_Z_LAYERING` are all unchanged. `TicketType` is the same three-field
record for a third version, and `level = 33 - radius` holds for a **sixth** consecutive one -
`addTicketWithRadius` still computes `ChunkLevel.byStatus(FULL) - radius`, and `byStatus(FULL)` is
still 33.

### What 26.2 needed

**Nine compile errors in two files, from three API changes — and one change the compiler could
not see at all.** The cheapest rung since 1.21.10 to compile, and the most interesting one to get
*right*, because the smallest edit on it was the one that mattered most.

**`RenderSetupBuilder.bufferSize(int)` is gone**, and not renamed: `javap` finds no trace of it on
`RenderSetup` either. It was a hint for how much room to reserve in the immediate-mode buffer a
`RenderType` drew into, and immediate-mode drawing no longer exists (below), so there is nothing
left to size. The call is deleted; nothing takes its place. This was the symbol named in the 26.1
branch's upward probe, so it is the one break on this rung that was known in advance.

**`Minecraft.screen` and `Minecraft.setScreen(Screen)` are gone**, along with most of what used to
hang off the client in that area. 26.2 split the old `Gui` in two: the new `Gui` owns what is in
*front* of the world — the open screen, the loading overlay, the toast manager — and a new `Hud`,
reached through the public `Gui.hud` field, owns what is drawn *on* it — chat, the action bar, the
boss bar, the debug overlay. `minecraft.gui.screen()` and `minecraft.gui.setScreen(...)` replace
the two the mod used. `Minecraft.setScreenAndShow(Screen)` survives and forwards to the same
place, but it also forces a frame — it exists for the disconnect path — so it is not the
substitute it looks like.

**`MultiBufferSource` has been deleted from the game.** Not moved, not renamed: there is not one
reference to the name left in the 26.2 sources. `RenderBuffers` survives as three accessors for
terrain-section buffers and `Minecraft.renderBuffers()` is gone with it. The whole
take-a-buffer / write-quads / `endBatch` idiom that every mod with custom world geometry is built
on is simply not an API any more.

What replaced it is deferred **submission**. Everything that is not terrain is submitted into a
`SubmitNodeCollector` during a collect phase, bucketed by what kind of thing it is, and the frame
is then drawn bucket by bucket from the frame graph. NeoForge's `SubmitCustomGeometryEvent` hands
a mod the collector, a `PoseStack` and the level render state; the geometry itself goes in a
callback invoked later in the frame with a `VertexConsumer` the renderer owns. The pose is
snapshotted at submit time (`poseStack.last().copy()`), and submit space is camera-relative
exactly as the stage event's was, so `translate(-camera)` is unchanged.

**And the obvious call is the wrong one.** `submitCustomGeometry(poseStack, renderType, callback)`
is the documented entry point, and it routes by render type: anything blended lands in the
`translucentCustomGeometry` bucket, which is drawn inside `executeTranslucent()` — *before*
translucent terrain. Translucent terrain writes depth (`DepthStencilState.DEFAULT`). So the
boundary would be laid down first and then painted over by every pane of glass and every block of
water in front of it, which is the exact failure the stage choice has existed to avoid since
1.21.8.

`submitSpecial(RenderPhaseKey, SubmitNode)` is NeoForge's way to pick the bucket directly, and
`RenderPhaseKeys.AFTER_TERRAIN` is the one wanted. The 26.2 level pass runs: solid features →
translucent features → outlines → **translucent terrain** → `AfterTranslucentBlocks` →
`executeTranslucentAfterTerrain()` → `AfterTranslucentParticles` → weather. So `AFTER_TERRAIN`
sits between the last two stage events this listener has ever used. Same position in the pipeline
for the fourth version running, reached by a third different mechanism. The node is
`CustomFeatureRenderer.Submit`, a public record of the three things `submitCustomGeometry` would
have packed together itself.

Worth noting what did *not* have to change: `RenderLevelStageEvent.AfterTranslucentParticles`
still exists at 26.2 and would still accept the listener. The stage was never the problem. What
went away was anything to draw with once you were in it.

**The one that compiled and was wrong: the depth comparison inverted.** See "a seventh question"
above. `DepthStencilState.DEFAULT` went from `(LESS_THAN_OR_EQUAL, true)` to
`(GREATER_THAN_OR_EQUAL, true)` because 26.2 moved to a reversed-Z depth buffer, and the mod's
explicitly-stated `CompareOp.LESS_THAN_OR_EQUAL` kept compiling while meaning the opposite.

The contrast with `LayeringTransform.VIEW_OFFSET_Z_LAYERING` on the line below it is the lesson.
That constant is also about depth, is also passed the same `1.0F` it always was, and needed no
change at all — because it names an *intent* ("bias toward the camera") that vanilla re-implements
against its own conventions, rather than a raw comparison the mod has to express itself. Stating
GPU state explicitly is still right, for the reasons the 26.1 comment gives, but the bill comes
due here: whatever you state, you own the conventions it is stated in.

**Nothing else needed touching.** The region store, the ticket logic, the networking, the item,
the command tree and the admin panel all compiled and ran unchanged. `ChunkPos` is still the
record it became at 26.1, `SavedDataType` still takes an `Identifier`, `GuiGraphicsExtractor` is
still the GUI type, `TicketType` is untouched for a second version, and `level = 33 - radius`
holds for a **fifth**.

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

**At 1.21.11 it broke in five places, two of which it only found on the second try.**

Three were predicted before the client was ever started, by checking every class the harness
imports against the new version's sources rather than waiting to be surprised:

| What | Shape |
|---|---|
| `GameRules` moved to `world.level.gamerules` | moved class |
| `GraphicsStatus` → `GraphicsPreset`, and `graphicsMode()` → `graphicsPreset()` | renamed class *and* getter |
| `source.hasPermission(2)` in the harness's own `/dh` command | removed method |

The `GameRules` move is the instructive one, because **a moved class is worse than a renamed
method**: it poisons every signature the type appears in. Fixing the `GameRules` constructor
lookup alone would have left a `NoSuchMethodError` at `new LevelSettings(..., GameRules, ...)`,
whose compiled descriptor still named the old package. The shim therefore does not keep a list of
package names to try — it finds `LevelSettings`' seven-argument constructor and reads the
`GameRules` class out of its own parameter types. Whatever package this version put it in, that
is the class it wants.

Two more only appeared when the control pass ran, and both came from the `ResourceLocation`
rename reaching into **return types**:

- `ResourceKey.location()` → `identifier()`. An ordinary rename, two names.
- `Registry.getKey(T)` kept its name and its one argument, and changed only what it returns.
  That is the `getGuiScale()` shape from 1.21.8 exactly: the compiled call asks for
  `(Ljava/lang/Object;)Lnet/minecraft/resources/ResourceLocation;`, 1.21.11 offers only
  `...Identifier;`, and it fails with a `NoSuchMethodError` naming a method that is plainly still
  there.

**And the control pass reported one of its own five failures as a pass.** The check for a screen
being open was written as "`status` does not contain `screen=none`". `status` was answering
`ERR java.lang.NoSuchMethodError: ...ResourceKey.location()`, which does not contain
`screen=none` either, so the negative match was satisfied by the error.

That is the `hold minecraft:stone` lesson in a new place: **an assertion must require the
evidence it is looking for, not merely fail to see the evidence against it.** The script now has
a `Check-Not` that demands an `OK` reply before it will consider the pattern at all, and both
negative checks go through it.

**At 26.1 the control pass reported ten failures, from two root causes.** That ratio is the point
of running it: ten red lines on a working mod would have been unreadable, and were in fact
unreadable until they were traced back.

The first is the harness's third `LevelSettings` break in three rungs, and the biggest:

```
1.21.11  (String levelName, GameType, boolean hardcore, Difficulty, boolean allowCommands,
          GameRules, WorldDataConfiguration)
26.1     (String levelName, GameType, DifficultySettings, boolean allowCommands,
          WorldDataConfiguration)
```

Two things happened at once. `hardcore` and `difficulty` folded into a nested
`LevelSettings.DifficultySettings(Difficulty, boolean hardcore, boolean locked)` that did not
exist before — the `MouseButtonEvent` shape again, a replacement that cannot be written down
without reflecting on a constructor as well as a method. And `GameRules` left `LevelSettings`
entirely; vanilla now hands rules to `createLevelFromExistingSettings` separately, so the
seven-argument branch's reason for reading parameter types has no counterpart on the new path.

The new branch goes first and **self-gates on arity**: the two constructors differ in length, so
finding a five-argument one *is* the version check, and no `Class.forName` is needed. The
`DifficultySettings` class is read out of that constructor's own parameter types, for the same
reason the old branch reads `GameRules` out of its own — the version is the authority on where
its types live.

Six of the ten failures were that one break. No world meant no gamerules, no clock, no `hold`.

**The second root cause was not a version difference at all, and that is the more useful half.**

Minecraft puts an `AccessibilityOnboardingScreen` in front of the title screen whenever
`options.onboardAccessibility` is true, which it is in any run directory that has never finished
onboarding. Six rungs had run in one where the flag happened to be false. At 26.1 it came back
true, and the control pass read it as two unrelated failures: a click aimed at the title screen
was **accepted** where the assertion was that clicking with no screen open is refused, and the
pause menu then opened over the onboarding screen rather than over the world.

Nothing in the harness knew the screen could be there. It belongs in `clean`, for exactly the
reason the tutorial hint does — state that sits in the frame, is not under test, and differs
between runs — except that it is worse than the tutorial, because it also swallows the clicks the
admin pass is built on. `clean` now calls `onboardingAccessibilityFinished()` so it does not come
back, and replaces the open screen if one is up, since its only way out is a `Runnable` vanilla
handed it that is not reachable from here. It matches by **name**, not by class: naming a vanilla
onboarding class is precisely what breaks a one-jar instrument on the next version.

**And the control pass was again claiming more than it proved.** The check reading "the client is
at the title screen, with no save open" only ever tested `level=none` and `overlay=none` — the
save being shut. It said nothing about what screen was on top, and passed happily with the
onboarding screen in front. It has been renamed to what it actually tests, and a real
title-screen assertion now runs after `clean`:

```
PASS  the save is closed - no world and no loading overlay
PASS  the title screen is actually in front, with nothing over it
```

That is the same fault as `Check-Not` one rung earlier, and the same fault as
`hold minecraft:stone` four rungs before that: **an assertion that is easier to satisfy than the
thing it is named after.** Three times now, found three different ways, and never by the
assertion itself.

With both fixed, 26.1.2.130 runs the control pass clean: 29 checks, 29 passes, the twenty-ninth
being the new title-screen one.

#### At 26.2 the instrument broke in six places, and then admitted it had never been a control

26.2 is the worst rung the harness has had, and the most useful. Six separate breaks, every one a
`NoSuchMethodError` or `NoSuchFieldError` at runtime — the harness is built against 1.21.1 and run
everywhere, so the compiler sees none of them.

| What | Through 26.1 | At 26.2 |
|---|---|---|
| the open screen | `Minecraft.screen` | `Gui.screen()` |
| setting it | `Minecraft.setScreen(Screen)` | `Gui.setScreen(Screen)` |
| chat | `Gui.getChat()` | `Gui.hud.getChat()` |
| the action bar | `Gui.setOverlayMessage(...)` | `Gui.hud.setOverlayMessage(...)` |
| toasts | `Minecraft.getToastManager()` | `Gui.toastManager()` |
| the loading overlay | `Minecraft.getOverlay()` | `Gui.overlay()` |
| the screenshot framebuffer | `Minecraft.getMainRenderTarget()` | `GameRenderer.mainRenderTarget()` |
| the HUD-hidden flag | `Options.hideGui` (settable field) | `Hud.isHidden()` + `Hud.toggle()` |

Most of that is one structural change seen eight ways: the old `Gui` split in two, with the new
`Gui` keeping what is drawn *in front of* the world and a new `Hud` taking what is drawn *on* it.
So `Compat` gained one hop — ask the gui object for its `hud`, and where there is no such field
the gui object *is* the hud — and each accessor reflects off whichever answered.

`Options.hideGui` is the odd one and the instructive one. It was a public boolean: readable,
assignable, **idempotent**. It is now a private field behind a getter and a `toggle()`, with no
setter, and it is no longer written to options.txt at all. Asking for an absolute value has become
a read-modify-write, so a shim written as a bare `toggle()` would work the first time and silently
invert the HUD on the second. Since the whole purpose of that flag here is to make two screenshots
comparable, the symptom would have been a difference in an image rather than an error.

**One of the six crashed the client instead of reporting.** `shot` was the only verb that did not
go through `onClient`, because it needs the screenshot callback rather than a return value — and
so it was the only one without the `catch (Throwable)` that turns a missing method into an `ERR`
reply. The `getMainRenderTarget` break therefore escaped the render-thread task and killed the
client mid-pass, taking the following twenty assertions with it and leaving the control pass
reporting a dropped connection rather than the one missing method it had just found. An instrument
that dies instead of reporting is the worst kind: the failure it produces does not name its cause.

**A shim that blamed itself for the game's error.** `getMethod` throwing `NoSuchMethodException`
means the member is absent — try the next spelling. `invoke` throwing `InvocationTargetException`
means the member was found, called, and the game's own code threw inside it. Both are
`ReflectiveOperationException`, so a single catch reports the second as the first: `menu pause`
answered *"neither Minecraft.setScreen(Screen) nor Gui.setScreen(Screen) is usable"* when
`Gui.setScreen` had been called and had thrown. That sent me looking for a third spelling which
does not exist. The target's own exception is now rethrown unwrapped.

**`cmd` reported that a command had been sent, and sending is not running.** The server parses and
executes asynchronously and answers in chat, so `"sent"` only ever meant a string had left the
client. Every `Check-Ok ... 'cmd ...'` in every pass was asserting that the harness could talk.

It surfaced because 26.2 renamed **every gamerule** into a namespaced registry — `doDaylightCycle`
is `minecraft:advance_time`, `doInsomnia` is `minecraft:spawn_phantoms`, `naturalRegeneration` is
`minecraft:natural_health_regeneration`, and so on for the whole list. Saved worlds get a
DataFixer; the command does not. So the control pass sent `gamerule doDaylightCycle false`, the
server answered *"Incorrect argument for command"*, the harness said OK, and the assertion named
"gamerules can be set" passed.

**It was caught by looking at the control screenshot**, which had the red error sitting in the chat
box. Sixth instance on this project of an assertion easier to satisfy than the thing it is named
after, and the sixth found by something other than the assertion.

`cmd` now waits four ticks and reads the answer back, and refusals are detected by **colour** —
every refusal in the game goes through `CommandSourceStack.sendFailure`, which wraps the message
in `ChatFormatting.RED` — rather than by text, which is translated and reworded between versions.
A new `gamerule` verb takes the legacy spelling, tries the modern id first where one is known, and
falls back; "tries first" is a real attempt with a real answer now that refusals are visible.

##### And then the premise itself

The first assertion in the control pass — the one that makes a control a control — read:

```powershell
Check-Not 'no mod under test is loaded' $ping 'loaded=true'
```

`ping`'s `loaded=` flag has only ever been `mc.level != null`. **It is about whether a level is
open and has nothing to do with mods at all.** At the title screen, which is where this runs, it
is false whatever is sitting in the mods folder. The assertion was true by construction and would
have passed with the mod under test installed.

That is the worst one on this project. Not a check measuring something weaker than its name, but
the *premise of the control* measuring nothing whatsoever — and every `INSTRUMENT OK` banner this
script has ever printed rested on it.

The field is renamed `level=` to stop it lying, a `mods` verb now reports the loaded mod ids
(`ModList.get().getMods()` — checked with `javap` to be identical on FML loader 10.0.32 and
12.0.17, rather than assumed), and the assertion is a **whitelist**:

```powershell
$expected = @('minecraft', 'neoforge', 'devharness')
```

A whitelist deliberately, not a blacklist: a blacklist would need telling the id of the mod under
test, and would then pass for every *other* mod that happened to be installed.

**And it was tested by making it fail.** Run with the mod deliberately present, the control pass
now reports `FAIL no mod under test is loaded (also loaded: chunkconnector)` and exactly 28 other
passes. The old assertion said PASS in that same situation. A control assertion that has never
been seen to fail is not a control assertion.

**The seventh instance, and the one the control pass itself caused.** Its escape-closes-the-screen
check clicked a fixed pixel on the pause menu and then pressed escape. At 26.2 the pause menu was
relaid out — feedback and bug-report went from full-width text buttons to `SpriteIconButton`s, the
rest widened from 200 to 204 — so that pixel now opens a `ConfirmLinkScreen`, escape dismisses the
confirm, and the assertion failed on a harness that was working perfectly. It had been measuring
"escape closes whatever the click happened to open". It now re-opens the pause menu first, so it
measures what it is named after.

With all of it fixed, 26.2.0.95 runs the control pass clean: **29 checks, 29 passes**.

#### The scaffolding has the same disease

The regression sweep — one script that launches every lower rung and runs the control pass on
each — has now reported a **false BROKEN twice**, and both times the instrument was fine.

1. PowerShell 5.1 does not capture `Write-Host` through `| Out-String`. `control-pass.ps1`
   writes its verdict with `Write-Host`, so the captured output was empty and the match for
   `INSTRUMENT OK` failed on all four versions — each of which had printed `INSTRUMENT OK`.
2. A `powershell.exe` spawned fresh refuses unsigned scripts without `-ExecutionPolicy Bypass`.
   The control pass never ran at all; the sweep read a missing file and called it BROKEN on all
   five versions.

Both are the same fault as `hold minecraft:stone`, as `Check-Not`, and as the title-screen
assertion above, wearing different clothes: **a check that cannot distinguish "the thing failed"
from "the check did not happen" is not a check.** It is worse here than in the harness, because
the sweep's whole job is to say whether the instrument can be trusted.

The sweep now has **three** outcomes — OK, BROKEN, and INCONCLUSIVE — and an empty or
verdict-less output file is INCONCLUSIVE, with the spawned shell's own stderr kept beside it.
There is no path through it that turns silence into a result.

**And it is now a file.** Until 26.2 the sweep was retyped into a scratch directory on each rung
while this page described it as a tool — which is the documentation version of the same fault: a
thing claimed to exist, that had to be rebuilt from memory to be used, and could therefore differ
silently from what is written here. It lives at `../Version-Runner/regression-sweep.sh`, it knows
which Java toolchain each rung needs, and it **refuses to run** if `run/mods` holds anything but
the harness — because a control pass with the mod under test still installed is not a control
pass, and that is exactly the mistake the control pass itself had been making (below).

The harness is **one jar for every version**, with the handful of genuine differences
confined to `Compat.java`, rather than a branch per version. Two reasons. A rebuilt-per-version
instrument changes at the same moment the mod does, which is precisely the ambiguity this whole
setup exists to remove. And the harness keeps learning things about testing — that a booting
client accepts commands and silently does nothing, that a paused client swallows clicks — which
are true at every version and would otherwise need back-porting to every branch forever.

That claim is re-earned on every rung rather than assumed. After the 1.21.10 shims went in, the
control pass was re-run on **21.1.248, 21.5.101, 21.8.57 and 21.10.64** - 20/20 on each, with the
same jar.

The 26.1 work owed the same sweep and got it, because neither of its changes is confined to 26.1:
the new `LevelSettings` branch sits in front of the path every lower version takes, and `clean`
now calls `onboardingAccessibilityFinished()` unconditionally.

26.2 owed the largest sweep yet, and for the same reason magnified. It added eleven accessors to
`Compat`, plus the private `hud()` helper that most of them go through, and not one of them is
26.2-specific: each is a fallback chain sitting in front of the path every lower version takes.
A chain written in the wrong order breaks 1.21.1, not 26.2. The compiler cannot say so either
way, because it only ever sees 1.21.1 and the whole mechanism is reflection — so a sweep is the
only thing standing between a new shim and six silently broken rungs.

**29/29 on 21.1.248, 21.5.101, 21.8.57, 21.10.64, 21.11.48, 26.1.2.130 and 26.2.0.95** — seven
versions, one jar, spanning the 1.21-to-26.x rename, and the first sweep run from the script
rather than retyped.

### The test that had been asking for an illegal value since 1.21.3

Found at 1.21.11, by one stray `ERROR` line in an otherwise clean client log — and it was never
a 1.21.11 bug.

`loading-pass.ps1` opens by pinning the client's distances low, so a region can be walked out of
in one short hop. It sent `opt simdistance 4`. Minecraft's simulation distance has a **minimum of
5**, and `OptionInstance.set` does not clamp an illegal value — it logs one line and falls back
to **the option's default**, which is 12. Not the old value. Not the nearest legal one.

So on every run, on every version, the pass set simulation distance to 12 while asking for 4.
The harness answered `OK simdistance=4`, because `opt` echoed the argument it was given rather
than reading the option back.

**The results from those runs still stand**, and the reason is worth stating precisely rather
than waving at. Render distance was also pinned, to 4, and nothing outside render distance is
loaded at all — so nothing six chunks out could have been entity-ticking whatever simulation
distance said. The pass also carries an independent guard, "simulation distance is actually low",
which probes a chunk six out and fails if the player is loading everything. That guard passed on
every run. The measurement was sound; the stated reason for it was not.

Two fixes, because there were two faults:

- The harness's `opt` now **reads the option back** and reports what took, marking a mismatch as
  `(REFUSED <value>)`. A verb that reports its argument is not evidence of anything, which is a
  sentence this page has now written three times about three different things.
- The pass asks for 5 and **asserts on the reply**, so a future version moving the floor again
  fails loudly instead of silently widening the test.

This one is worth keeping on the page because of where it came from. The control pass did not
catch it — `opt simdistance 4` is in the control too, and it reported `OK` there as well. Nothing
in the assertion-based loop caught it. It surfaced only because the client log was read after a
green run, which is the same habit that the screenshots exist to enforce.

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

**Two NeoForge builds per line, and everything below the floor is now refused.** Every branch
pins `minecraft_version_range` tightly, and until this rung the `neoforge` dependency was `[1,)` -
unbounded. The Minecraft pin decides which NeoForge *line* can load the jar; it says nothing about
where in that line. NeoForge's API is not frozen within a line, so the untested direction was
**downward**: a jar compiled against the newest build can call something an older build of the
same line does not have, and the result is a `NoSuchMethodError` the version range did not
prevent.

That gap is now closed by measurement rather than by guessing. `Version-Runner/floor-probe.sh`
builds each branch's jar, launches the **oldest final build of its line**, and runs the loading
pass there; the floor is that build when the pass is green. Flooring instead at the build each
branch was developed against would have been honest but harsh - on the 1.21.1 line that is 247 of
263 finals locked out for no reason.

Eight of the nine lines accept their oldest final. **1.21.5 does not**, and it is the single
clearest vindication of the exercise: 21.5.78 and every final below it reject the jar outright,
because `@EventBusSubscriber` here names no bus and relies on NeoForge inferring one from the
event type - inference that arrived between 21.5.78 and 21.5.79. Same Minecraft version, same
declared range, and nothing in `[1,)` to stop it. `bisect-floor.sh` found 21.5.79 by binary
search, and the loading pass is green there.

So what each branch now proves is two builds of its line, the oldest and the newest, and what it
refuses is everything below the first - with a message an operator can act on:

```
Mod chunkconnector requires neoforge 21.5.79 or above
```

| Branch | Minecraft | Floor | Finals in range | How the floor was found |
|---|---|---|---|---|
| `1.21.1-neoforge` | 1.21, 1.21.1 | 21.0.143 | 21.0.x + 21.1.x | oldest final of the lower line |
| `1.21.3-neoforge` | 1.21.3, 1.21.4 | 21.3.56 | 21.3.x + 21.4.x | oldest final of the lower line |
| `1.21.5-neoforge` | 1.21.5 | 21.5.79 | 21.5.79-21.5.101 | **bisected** - 21.5.78 and below reject |
| `1.21.8-neoforge` | 1.21.8 | 21.8.9 | 21.8.x | oldest final of the line |
| `1.21.10-neoforge` | 1.21.10 | 21.10.63 | 21.10.x | oldest final of the line |
| `1.21.11-neoforge` | 1.21.11 | 21.11.42 | 21.11.x | oldest final of the line |
| `26.1-neoforge` | 26.1.2 | 26.1.2.71 | 26.1.2.x | oldest final of the line |
| `26.2-neoforge` | 26.2 | 26.2.0.57 | 26.2.0.x | oldest final of the line |
| `26.3-neoforge` | 26.3 | 26.3.0.76 | all 41 finals | oldest final of the line |

The two branches that span two Minecraft versions floor at the oldest build of the **lower** line,
since that is the older of the two sets of builds they must accept.

**The middle of each line is still untested**, and a floor does nothing about that. For 26.3 the
one API this rung newly depends on was checked across the line rather than assumed:
`RegisterRenderPipelinesEvent` has the same three methods, `registerOitPipelineSet` included, in
26.3.0.76 and 26.3.0.119. That is one API on one branch.

**The floor had a trap in it, and the test came back the colour I was hoping for.** `gradle.properties`
had one property, `loader_version_range`, and the template used it **twice**: once for the
`neoforge` dependency and once for `loaderVersion` - which is not a NeoForge range at all, but the
range for the **javafml language loader**. javafml versions independently: 4.0.21, 5.0.6, 7.0.10,
7.0.13 and 9.0.16 across the lines this mod supports. At the MDK's `[1,)` both fields are
vacuously true, which is exactly why sharing one property never mattered and why nothing ever
caught it.

Putting a NeoForge range there matches no javafml version in existence, so the jar was refused on
**every** build of **every** line:

```
Language loader javafml version 7.0.10 is incompatible with [21.5.79,)
required by Mod File: chunkconnector-0.1.0.jar
```

A rejection at load, in the negative test, on the build that was *supposed* to be rejected. Nine
branches were broken and the result looked like success. What caught it was reading the refusal
instead of counting it. The floor now lives in its own `neo_version_range`, used only by the
`neoforge` dependency; `loaderVersion` stays at `[1,)`, the value every branch has passed its
tests with. Both directions are verified on both template variants: 21.5.78 refused for the right
reason, 21.5.79 green, 26.3.0.119 green.

**That is the tenth instance of this project's recurring fault, and the floor work produced the
ninth as well** - in the tool built to close the gap. `floor-probe.sh` shipped without stopping
the previous iteration's client: `./stop-clients.ps1` run from bash is parsed as a shell script
and dies on `param(`, silently, under a redirect. So nine clients accumulated, the **first** one
kept port 25800 and answered every query, and four branches were reported OK having never been
measured at all. It was caught because a stale "requires minecraft X" message named the *next*
branch's jar.

Both tools now refuse to measure the wrong thing rather than measure it quietly: they stop clients
through `powershell.exe -File`, read the Minecraft range back out of the **installed** jar and
compare it with what the branch declares, refuse to launch if anything already holds 25800, and
ask the client that answers which NeoForge build it is before trusting a word it says. Nine
instances in the harness and the tools, one in the test scripts, and every one of them an
assertion that was easier to satisfy than the thing it was named after.

**And the passes had the same bug this rung.** `loading-pass.ps1` and `admin-pass.ps1` reset the
mod's config between runs by deleting it by exact name - and the name was
`chunkconnector-server.toml`, which 26.3 renamed. The guard re-checked the filename it had just
built, so it matched nothing and said nothing, and the step became a permanent no-op the moment
the config type changed. It was found by grepping these scripts for something else entirely.

Both now aim at `chunkconnector-synced.toml`, **throw** if pointed at any other name, and print
`no previous config to remove` when there is nothing there - because a cleanup that cannot report
doing nothing is indistinguishable from one that works. That is the eighth instance of this
project's recurring fault, and the first one found in the test scripts rather than in the harness.

**Non-default client settings.** Everything on this page is one client in its default
configuration. 26.3 showed what that misses: a jar that passed all four passes and looked right in
every screenshot crashed on the first frame for anyone who ticked Improved Transparency. Graphics
settings, resource packs, GUI scales other than 2 and window sizes other than 854x480 are
exercised by nothing here.

**Dedicated servers and more than one player.** Every pass drives a single-player client, so the
server side is always the integrated one, in the same JVM, with one player who is always an
operator and always in the name cache. Nothing here starts a dedicated server, joins one, or has
two clients disagree - which is also why the permission and offline-name gaps above cannot be
closed with the current harness.

**One machine, one GPU, one driver.** All rendering results come from a single NVIDIA laptop GPU.
From 26.3 they come through **Vulkan**, since that is what renderpearl picks here - so the OpenGL
backend of the very same version is untested, as is every other vendor's driver.

**The older branches were measured with a weaker instrument.** The suite grew as the climb went
on: the loading pass had 9 assertions below 1.21.11 and has 10 now, and the control pass went from
20 checks to 29. A green row near the bottom of the table was green against fewer questions than a
green row near the top, and those branches have not been re-run with the current suite.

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

**Saved-data migration across the 1.21 / 26.x boundary.** `RegionStore`'s file moved from
`data/chunkconnector_regions.dat` to `data/chunkconnector/regions.dat` at 26.1, because the id
became an `Identifier` and the namespace became a directory. Nothing in the mod migrates it, and
nothing here tests what happens to a world carried across - every pass creates its world fresh.
Vanilla will not open a 1.21.11 save on 26.1 without its own upgrade, and relocated its own saved
data in the same release, so the gap is real but not obviously the mod's to close.

*(The panel on 1.21 and 1.21.1 used to be listed here. `admin-pass.ps1` has since been
back-ported to the `1.21.1-neoforge` branch, where the older six-argument `teleportTo` overload
passes the same assertions. No count here: the passes are byte-identical on every branch now, so
their counts are a property of the scripts and are recorded once, under "Run results".)*
