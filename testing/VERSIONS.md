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
loader will accept it, launched on each version through `../Version-Runner` and put through both
passes: `loading-pass.ps1` (8 assertions) and `visual-pass.ps1` (7).

A control run at the version the jar was built for comes first every time. If the runner itself
is broken, a failure higher up means nothing.

| Minecraft | NeoForge | Loads | Loading pass | Visual pass |
|---|---|---|---|---|
| 1.21 | 21.0.167 | yes, after the bus fix below | 8/8 | 7/7 |
| 1.21.1 | 21.1.248 | yes | 8/8 | 7/7 |
| 1.21.2 | — | no stable NeoForge exists | | |
| 1.21.3 | 21.3.100 | **no** — `NullPointerException: Item id not set` | | |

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

A `1.21.3-neoforge` branch needs both: the item id, and the `AdminService` signature.
