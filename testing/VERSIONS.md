# Which Minecraft versions this mod works on

A record of what was tested, how, and what broke. Kept because "supports 1.21.x" is a claim, and
this is the evidence for it.

## The two questions, which are not the same question

**Does the source compile against version X?** Answered by a compile probe: build the source
against each NeoForge line and count the errors. Cheap, and it maps the ports that would be
needed.

**Does the built jar run on version X?** Answered by launching a client of that version with the
jar people would actually download, and putting it through the full test loop.

These give different answers, and the second is the one users care about. A changed method
signature is a compile error everywhere in the file, but a `NoSuchMethodError` only on the code
path that calls it. So a mod can fail to compile against a version and still work on it, or
compile cleanly and die the first time one feature is used. Compile results are a map of the
work; run results are the support claim.

## Compile probe

One build of the current source against each stable NeoForge line, lowest first. Parchment
disabled, since its mappings are published per Minecraft version and a missing one looks like a
source failure when it is not.

| Minecraft | NeoForge | Result | First error |
|---|---|---|---|
| 1.20.2 | 20.2.93 | tooling | ModDevGradle cannot target it (`artifactManifestEntries`) |
| 1.20.4 | 20.4.253 | 85 errors | `AdminActionPayload` — the payload API |
| 1.20.6 | 20.6.144 | 26 errors | `AdminActionPayload` |
| **1.21** | 21.0.167 | **compiles** | |
| **1.21.1** | 21.1.268 | **compiles** | |
| 1.21.3 | 21.3.100 | 6 errors | `AdminService:77` — no suitable method |
| 1.21.4 | 21.4.161 | 6 errors | `AdminService:77` — same |
| 1.21.5 | 21.5.101 | 40 errors | `RegionActivator:90` — `TicketType` reworked |
| 1.21.8 | 21.8.57 | 60 errors | `RegionActivator:90` |
| 1.21.10 | 21.10.64 | 74 errors | `RegionActivator:90` |
| 1.21.11 | 21.11.48 | 142 errors | `AdminActionPayload` |
| 26.1.2 | 26.1.2.130 | 101 errors | `AdminActionPayload` |
| 26.2 | 26.2.0.95 | 101 errors | `AdminActionPayload` |
| 26.3 | 26.3.0.119 | 101 errors | `AdminActionPayload` |

There is **no NeoForge for 1.20.1** — that line is Forge only. NeoForge begins at 1.20.2, where
the tooling will not cooperate, so a NeoForge-only mod effectively starts at 1.20.4.

The error counts are not a difficulty ranking. 1.21.5's 40 errors are one change — `TicketType`
stopped being generic — hit forty times. The three clusters that matter:

- **`AdminActionPayload`** — the network payload API, changed below 1.21 and again at 1.21.11.
- **`AdminService:77`** — a signature change at 1.21.3, still there at 1.21.4.
- **`RegionActivator:90`** — `TicketType` reworked at 1.21.5. This one touches how the mod holds
  chunks, which is the mod's entire job, so it is a design decision rather than a port.

## Run results

The jar built on the `1.21.1-neoforge` branch, with `minecraft_version_range` widened so the
loader will accept it, launched on each version through `../Version-Runner` and put through all
three passes: `loading-pass.ps1` (9 assertions), `visual-pass.ps1` (7) and `admin-pass.ps1` (14).

A control run at the version the jar was built for comes first every time. If the runner itself
is broken, a failure higher up means nothing.

| Minecraft | NeoForge | Loads | Loading | Visual | Admin |
|---|---|---|---|---|---|
| 1.21 | 21.0.167 | yes, after the bus fix below | 9/9 | 7/7 | 14/14 |
| 1.21.1 | 21.1.248 | yes | 9/9 | 7/7 | 14/14 |
| 1.21.2 | — | no stable NeoForge exists | | | |
| 1.21.3 | 21.3.100 | **no** — `NullPointerException: Item id not set` | | | |

**Re-measured after the passes converged.** The five scripts in `testing/` are
byte-identical on every branch now, so their assertion counts are a property of the
scripts rather than of this branch: `loading-pass.ps1` 20, `visual-pass.ps1` 14,
`admin-pass.ps1` 15, `neighbour-pass.ps1` 10.

On this branch, NeoForge 21.0.143 ran 20/20 loading and 14/14 visual, through
`floor-probe.sh neoforge`. The admin and neighbour passes are not part of that gate;
they were run on 1.21.5 and 26.3, which are the versions where the changes to them
could behave differently.

The sentence and table above record the earlier climb, with the pre-convergence scripts,
and are left as they were measured.

**This branch supports `[1.21,1.21.1]`.**

### 1.21.2 is not a gap, it is empty

NeoForge published only `21.2.0-beta` and `21.2.1-beta` for 1.21.2 — no stable build was ever
released on that line. Final versions only, so there is nothing to test and nothing to claim.
The boundary between 1.21.1 and 1.21.3 is therefore clean.

### Why 1.21 needed a fix the compile probe said nothing about

The probe compiled 1.21 without a single error. The jar then refused to load on it:

```
Method Payloads.register(RegisterPayloadHandlersEvent) has @SubscribeEvent annotation,
but takes an argument that is not valid for this busclass
Caused by: IModBusEvent events are not allowed on the common NeoForge bus!
```

`@EventBusSubscriber` defaults to the game bus, and `RegisterPayloadHandlersEvent` belongs on the
mod bus. NeoForge 21.1 tolerates the mismatch and routes the event anyway; 21.0 refuses. Naming
the bus explicitly is correct on both and costs nothing.

This is the compile/run distinction with a worked example. A clean compile said 1.21 was fine. It
was not fine — it would not start. No amount of compiling would ever have found it.

21.1 marks that `bus` argument deprecated for removal, because it routes mod bus events itself
and considers it redundant. Clearing that warning would silently drop 1.21 support, so the
annotation carries a comment saying so.

### Why 1.21.3 fails

```
Chunk Connector encountered an error while dispatching RegisterEvent
java.lang.NullPointerException: Item id not set
```

From 1.21.2, `Item.Properties` must carry the item's registry id. `DeferredRegister.Items`
supplies it through `registerItem(name, factory)`, but the plain `register(name, supplier)` this
mod uses does not, so the item is constructed without one and registration throws.

This is a hard failure, not a degraded one: the mod does not load, and it takes the game's mod
loading down with it. It also has nothing to do with the six compile errors the probe found at
`AdminService:77` — those are a separate port, waiting behind this one.

A `1.21.3-neoforge` branch needs both: the item id, and the `AdminService` signature. That branch
now exists and covers 1.21.3 – 1.21.4.

## Two checks back-ported from the 1.21.3 branch

Both were found while porting, and neither is version specific, so leaving them on one branch
would have meant this one was tested to a weaker standard than the newer code.

### The resources-and-data assertion

`loading-pass.ps1` reads the game log and fails on any ERROR or WARN naming this mod. It exists
because the 1.21.3 branch passed a full green run with a crafting recipe that did not parse: the
passes give themselves the Connector rather than crafting one, so a missing recipe is invisible
to them, and a missing item model still "changes the frame" as far as the visual pass can tell.

Here it passes, which was the expected answer — the recipe format changed at 1.21.2, so this
branch's data is correct for the versions it claims. Expected is not the same as checked, and it
is checked now.

### `admin-pass.ps1`

The panel's Go and Delete buttons, pressed through the harness's `mouse` and `key` verbs. Worth
back-porting rather than assuming, because **this branch calls a different `teleportTo`**: the
six-argument overload, which 1.21.3 removed. The two branches' teleports are genuinely different
code and now both run in a test. 14/14 on 1.21 and 1.21.1.

### What the back-port found: a config written by the wrong version

On its first run at 1.21 the new assertion failed, on a NeoForge warning that the mod's own
`chunkconnector-server.toml` was "not correct" and had been rewritten.

Not a mod bug. NeoForge writes that file to match the running version's config spec, and the
specs differ by version — 21.1 writes 1144 bytes where 21.0 writes 1097 — so each rewrites the
other's on sight. The `Version-Runner` run directory is shared by every version the climb tests,
which makes the warning certain as soon as two versions are run in turn. In a real install it
happens once, on upgrade, and the values survive.

Both passes now delete that file along with their world, so each run starts from the spec of the
version actually under test. The assertion was deliberately not narrowed to exclude the message:
it cannot know which warnings are furniture, and the moment it starts knowing is the moment it
stops catching things.
