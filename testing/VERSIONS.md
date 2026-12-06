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

## Run results

The jar built on **this** branch, with `minecraft_version_range` widened while probing so the
loader will accept it, launched on each version through `../Version-Runner` and put through all
three passes: `loading-pass.ps1` (10 assertions), `visual-pass.ps1` (7) and `admin-pass.ps1` (14).

A control run comes first every time, now as a script: `../Dev-Harness/control-pass.ps1`, run with
the mod absent. If the instrument is broken, a failure higher up means nothing — and it has now
found instrument breaks on four consecutive rungs: four at 1.21.8, four at 1.21.10, five at
1.21.11, and at 26.1 ten failures from two root causes. See "the instrument broke first".

| Minecraft | NeoForge | Loads | Loading | Visual | Admin |
|---|---|---|---|---|---|
| 26.1.2 | 26.1.2.130 | yes | 10/10 | 7/7 | 14/14 |

**Re-measured after the passes converged.** The five scripts in `testing/` are
byte-identical on every branch now, so their assertion counts are a property of the
scripts rather than of this branch: `loading-pass.ps1` 20, `visual-pass.ps1` 14,
`admin-pass.ps1` 15, `neighbour-pass.ps1` 10.

On this branch, NeoForge 26.1.2.71 ran 20/20 loading and 14/14 visual, through
`floor-probe.sh neoforge`. The admin and neighbour passes are not part of that gate;
they were run on 1.21.5 and 26.3, which are the versions where the changes to them
could behave differently.

The sentence and table above record the earlier climb, with the pre-convergence scripts,
and are left as they were measured.

**This branch supports `[26.1.2]` exactly, and that is the whole 26.1 line.** NeoForge has
published 58 builds in the 26.1 series and every one of them targets Minecraft 26.1.2, so the
pin is not narrower than the evidence — there is nothing else in 26.1 to support.

Both boundaries are clean and both are gaps in Minecraft, not in the mod:

- **Below:** 21.11 is NeoForge's last 1.21 series; above it the versioning scheme changes to
  26.x. `1.21.11-neoforge` is the branch underneath, with nothing between.
- **Above:** `26.2-neoforge`, with nothing between. The 26.1.2 jar, range widened, crashes on
  launch at 26.2.0.95 with `NoSuchMethodError: RenderSetup$RenderSetupBuilder.bufferSize(int)`
  — raised during `constructMods`, in `RegionHighlightRenderer`'s static initialiser. `javap` on
  the 26.2 jar says `bufferSize` is gone from `RenderSetup` *and* its builder entirely, not
  renamed, so buffer sizing has left render setup altogether. It was deleted rather than
  translated at the next rung, because immediate-mode drawing — the thing that buffer was for —
  no longer exists at 26.2 either.

That crash is the 1.21.5 shape exactly — a missing symbol in this one class's static initialiser,
raised while FML is still constructing mods, before anything of the mod's own has run. Three
rungs apart, the same file is the first thing to die.

It was also only the first thing to die. A launch crash stops at the first missing symbol, so
this probe measured where 26.1 stops, not how far 26.2 is away: the actual rung needed nine
compile fixes across three API changes, and a fourth that compiled cleanly and inverted the depth
test. A boundary probe establishes *that* a new branch is needed. It says nothing about its size.

For 26.2 see `26.2-neoforge`; for 1.21.11, `1.21.11-neoforge`; for 1.21.10, `1.21.10-neoforge`; for 1.21.8,
`1.21.8-neoforge`; for 1.21.5, `1.21.5-neoforge`; for 1.21.3 and 1.21.4, `1.21.3-neoforge`; for
1.21 and 1.21.1, `1.21.1-neoforge`.

The screenshots were looked at, not just counted. The curtain renders correctly on generated
terrain, occluded by what stands in front of it and blending over what is behind, so the
`DepthStencilState` fold preserved the depth state the two separate builder calls used to carry.
The chunk-map overlay still draws its grid, its text and its player marker — which is the whole
`GuiGraphicsExtractor` rename proved visually, since that overlay is drawn entirely through it.
The admin panel was photographed separately, populated, because `admin-pass.ps1` asserts on it
without ever capturing it and the GUI rename touches it harder than anything else.

The client log was read too, and on this rung the loading pass read it for us: its
log-cleanliness assertion caught NeoForge warning that `logoFile` is deprecated at 26.1, split
into `bannerFile` and `iconFile`. That is the only thing the three passes found wrong with the
mod on this version, and it is metadata rather than behaviour - but it is also the assertion that
exists because a previous rung shipped a build whose only item had no model.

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
now calls `onboardingAccessibilityFinished()` unconditionally. **29/29 on 21.1.248, 21.5.101,
21.8.57, 21.10.64 and 21.11.48**, and 29/29 on 26.1.2.130 — six versions, one jar, spanning the
1.21-to-26.x rename.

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
