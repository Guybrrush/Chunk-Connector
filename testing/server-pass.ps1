# Does any of this work when the client and the server are two processes?
#
# WHAT THE OTHER FOUR PASSES CANNOT ASK. loading, visual, admin and neighbour all drive a
# single-player client, which means an integrated server inside the same JVM. That covers a great
# deal, and it structurally cannot cover the parts that only exist once there are two processes:
#
#   - a payload that has to be written to bytes, sent over a socket, and read back. In single
#     player the same payload classes are used, but over an in-memory channel in one process, so a
#     codec that writes a field the reader never reads can be wrong in both directions at once and
#     still round-trip perfectly.
#   - AdminService, whose every entry point takes a ServerPlayer. Single player has one, so the
#     code runs - but it is always the host, always an operator, and always the owner of every
#     region, so the three distinctions the service is built on are never exercised.
#   - a server config materialised for a world that no client owns, in a location that differs per
#     loader, and read at a point in startup where there is no client at all.
#   - a save on shutdown. A single-player quit and a dedicated server's `stop` are different code
#     paths, and the regions are SavedData, which is only as good as the save that writes it.
#
# HOW IT IS DRIVEN, since a dedicated server has no harness in it. Dev-Harness opens its socket
# from each loader's CLIENT entrypoint only, deliberately - a server running it gains no listening
# port. So this script talks to the harness in the CLIENT exactly as the other passes do, and the
# client talks to the server over the game connection: `cmd` sends commands through the player's
# own connection, which is the path a real player's commands take. The server gets no extra port
# and no console channel.
#
# WHAT THIS SCRIPT DOES NOT DO: delete anything. The other passes own their single-player world
# and reset it at the top. Here the world belongs to a running server process, and files under a
# live server are not this script's to remove - the runner prepares the server directory before
# the server starts, which is the only moment that is safe.
#
# THREE PHASES, because two assertions each need the server restarted underneath the client, and
# they need DIFFERENT restarts:
#
#   -Phase 1   connect, build a region, exercise the payload and admin paths, and drive the
#              panel's own buttons - Go and Delete - across the socket
#   -Phase 2   after the first restart, ask whether the region is still there; then GROW it, and
#              ask for no save at all
#   -Phase 3   after the second restart, ask whether the growth is still there
#
# WHY THE THIRD ONE EXISTS. RegionStore is SavedData, which is written only when something has
# called setDirty() on it. Phase 1 creates a region, and creation marks the store dirty - so
# anything else phase 1 did reaches the disk carried by that, whether or not it marked the store
# itself. Phase 2 therefore makes its edit in a session that has done nothing else, and asks for
# no save, so the only thing that can get it onto the disk is the edit path having marked the
# store dirty on its own. Phase 3 reads the answer. A mutation that forgets setDirty is invisible
# inside the session that makes it: every read comes from the same in-memory object and agrees
# with itself perfectly.
#
# Usage:  server-pass.ps1 -Loader neoforge -ServerDir ... -Phase 1

param(
    [Parameter(Mandatory = $true)][string] $Loader,
    [Parameter(Mandatory = $true)][string] $ServerDir,
    [int]    $Phase = 1,
    [string] $Level = 'ckc-server',
    [string] $HarnessHost = '127.0.0.1',
    [int]    $Port = 25800,
    [int]    $ServerPort = 25566
)

# Version 3 so that reading a property or key that does not exist throws instead of returning
# $null - see twoplayer-pass.ps1, where a mistyped key turned a passing check into a failing one
# with a plausible-looking zero printed next to it.
$ErrorActionPreference = 'Stop'
Set-StrictMode -Version 3

# The panel's layout and the inspect reader, shared with admin-pass so the two cannot drift.
# This pass drives the SAME screen, across a real socket instead of in-process.
. (Join-Path $PSScriptRoot 'panel.ps1')
. (Join-Path $PSScriptRoot 'regions.ps1')

$client = New-Object System.Net.Sockets.TcpClient
$client.Connect($HarnessHost, $Port)
$stream = $client.GetStream()
$stream.ReadTimeout = 120000
$writer = New-Object System.IO.StreamWriter($stream, (New-Object System.Text.UTF8Encoding $false))
$writer.AutoFlush = $true
$reader = New-Object System.IO.StreamReader($stream, [System.Text.Encoding]::UTF8)

$script:Failures = 0

function Send-Verb {
    param([string] $Verb, [switch] $Quiet)
    $writer.WriteLine($Verb)
    $reply = $reader.ReadLine()
    if (-not $Quiet) { Write-Host ("  {0,-40} {1}" -f $Verb, $reply) }
    return $reply
}

function Check {
    param([string] $What, [bool] $Ok, [string] $Detail)
    if ($Ok) { "  PASS  $What" }
    else { "  FAIL  $What  ($Detail)"; $script:Failures++ }
}

# The printed chunk map, which the mod's own comment says is read by scripts as often as by
# people. Multi-line, so it comes back through the chat buffer rather than as the `cmd` reply.
function Get-Inspect {
    param([int] $Radius = 2)
    Send-Verb 'chat clear' -Quiet | Out-Null
    Send-Verb ("cmd ckc inspect " + $Radius) -Quiet | Out-Null
    Send-Verb 'wait 6' -Quiet | Out-Null
    $reply = Send-Verb 'chat 40' -Quiet
    $body = $reply -replace '^OK ', ''
    return ($body -split '\\n') | Where-Object { $_ -match '\[ckc\]' }
}

# panel.ps1 leans on Send-Verb and Check, which are defined just above. Checked here rather than
# at the dot-source, because a guard that runs before its subject exists always fails.
Assert-Panel-Host

# WHERE A LOADER PUTS A SERVER CONFIG, which is three different answers and the reason this is
# asserted at all rather than assumed.
#
# Measured on a running server of this project's own hosts: NeoForge writes
# config/chunkconnector-server.toml in the server's root, not the per-world serverconfig/
# directory that NeoForge SERVER-type configs normally go to. Fabric has no global default at all
# and writes <world>/serverconfig/chunkconnector-server.json, which is JSON rather than TOML.
#
# A pass that checked one hard-coded path would silently assert nothing on the other two loaders.
function Config-Candidates {
    param([string] $Loader)
    switch ($Loader) {
        'fabric' {
            # Per-world only, and JSON. FabricConfig resolves it from the world's ROOT resource.
            @(Join-Path $ServerDir "$Level\serverconfig\chunkconnector-server.json")
        }
        default {
            # Both names, because 26.3 renamed ModConfig.Type SERVER to SYNCED and the file
            # followed - the same two names the single-player passes clean up.
            @(
                (Join-Path $ServerDir 'config\chunkconnector-server.toml'),
                (Join-Path $ServerDir 'config\chunkconnector-synced.toml'),
                (Join-Path $ServerDir "$Level\serverconfig\chunkconnector-server.toml"),
                (Join-Path $ServerDir "$Level\serverconfig\chunkconnector-synced.toml")
            )
        }
    }
}

# THE RUNNER HAS ALREADY CONNECTED THIS CLIENT, so this only confirms it rather than doing it.
#
# Connecting used to happen here, which put a second implementation of connect-and-wait-for-the-
# world in PowerShell beside the one in server.sh - and only the bash one knew how to check that
# the operator grant had taken. The runner owns both halves now; this is the assertion that it
# worked, which is still worth making because everything below depends on it.
function Confirm-Joined {
    for ($i = 0; $i -lt 40; $i++) {
        $s = Send-Verb 'status' -Quiet
        if ($s -match 'level=minecraft:overworld' -and $s -match 'screen=none') { return $true }
        Start-Sleep -Milliseconds 500
    }
    return $false
}

"=== server pass, phase $Phase, $Loader ==="
Send-Verb 'ping' | Out-Null
Send-Verb 'window 854 480' | Out-Null
Send-Verb 'opt pauseonlostfocus false' | Out-Null

if ($Phase -eq 1) {

    '--- 1. the client reaches a dedicated server --------------------'
    $joined = Confirm-Joined
    Check 'the client is in a world served by another process' $joined 'never reported being in the overworld'
    if (-not $joined) {
        "  FAIL-FAST: nothing below can be measured without a connection"
        # A deliberate ending still counts as finishing - see the sentinel at the foot of this file.
        'PASS-COMPLETE'
        "  $($script:Failures) failure(s)"
        exit 1
    }

    '--- 2. the mod registered its commands on a dedicated server ----'
    # Server-side registration happens through RegisterCommandsEvent on both sides, but only the
    # dedicated server's dispatcher is reached over a network connection - and only if the player
    # clears the hasPermission(2) gate, which on a server comes from ops.json rather than from
    # single player's "allow cheats".
    $regions = Send-Verb 'cmd ckc regions'
    Check 'a gated /ckc command runs for a player over the network' `
        ($regions -match 'Regions are being held loaded|Regions are stored but not being held loaded') `
        "reply: $regions"

    '--- 3. the server materialised its own config -------------------'
    $found = @(Config-Candidates $Loader | Where-Object { Test-Path $_ })
    Check 'the mod wrote a server config for a world no client owns' (@($found).Count -ge 1) `
        ("none of: " + ((Config-Candidates $Loader) -join ', '))
    if (@($found).Count) { "  at $($found[0])" }

    '--- 4. a region built over a network connection -----------------'
    # Same two chunks and the same flat-world ground level as admin-pass, so the coordinates are
    # the ones already known to work. `cmd tp` rather than the harness `tp` verb: a client-side
    # move on a dedicated server is corrected by the server, where a /tp is the server moving the
    # player itself.
    $anchorX = 100 * 16 + 8.5
    $anchorZ = 100 * 16 + 8.5
    $awayX = 101 * 16 + 8.5

    Send-Verb 'cmd give @s chunkconnector:chunk_linker' | Out-Null
    Send-Verb 'wait 20' -Quiet | Out-Null
    Send-Verb 'hold 0' | Out-Null
    Send-Verb ("cmd tp @s {0} -59 {1} 0 90" -f $anchorX, $anchorZ) -Quiet | Out-Null
    Send-Verb 'wait 20' -Quiet | Out-Null
    Send-Verb 'use' -Quiet | Out-Null
    Send-Verb 'wait 10' -Quiet | Out-Null
    Send-Verb ("cmd tp @s {0} -59 {1} 0 90" -f $awayX, $anchorZ) -Quiet | Out-Null
    Send-Verb 'wait 20' -Quiet | Out-Null
    Send-Verb 'use' -Quiet | Out-Null
    Send-Verb 'wait 20' -Quiet | Out-Null

    $built = Region-Count (Get-Inspect)
    Check 'using the linker twice made a two chunk region' ($built -eq 2) "chunks=$built"

    '--- 5. the region reached the server''s own save data ------------'
    # RegionStore is SavedData, and SavedData IS NOT WRITTEN WHEN IT CHANGES - it is written when
    # the level saves. The first version of this check looked for the file straight after making
    # the region and failed, while phase 2 passed: the store was fine and the assertion was about
    # the wrong moment. So the save is asked for explicitly, which makes this a real assertion
    # about the save path rather than a race against the autosave interval.
    #
    # Still worth separating from phase 2. A store that writes nothing and a store that reads
    # nothing back are different bugs that look identical from inside one session, and this is the
    # half that says the bytes reached the disk.
    # TWO LAYOUTS, AND NEITHER MOVE WAS THE MOD'S DOING - the same pair loading-pass.ps1 lists,
    # here against a DEDICATED server's world rather than a single-player save:
    #
    #   1.21.1 .. 1.21.11   <world>/data/chunkconnector_regions.dat
    #   26.1 onward         <world>/dimensions/minecraft/overworld/data/chunkconnector/regions.dat
    #
    # 26.1 turned the SavedData id from a String into an Identifier, so the id became a directory
    # plus a file name rather than a file name, and the per-dimension folders were renamed in the
    # same release. Both spellings are listed and the first that exists is used; the run prints
    # which one it found, because that is the part a reader would otherwise have to guess at.
    #
    # Caught by this assertion failing on all three loaders at once on the first 26.1 battery,
    # which is the shape that says instrument rather than mod - and the file was on disk the whole
    # time, under the other name.
    Send-Verb 'cmd save-all flush' | Out-Null
    $datCandidates = @(
        (Join-Path $ServerDir "$Level\data\chunkconnector_regions.dat"),
        (Join-Path $ServerDir "$Level\dimensions\minecraft\overworld\data\chunkconnector\regions.dat")
    )
    $dat = $null
    for ($i = 0; $i -lt 20 -and $null -eq $dat; $i++) {
        Start-Sleep -Milliseconds 500
        $dat = $datCandidates | Where-Object { Test-Path $_ } | Select-Object -First 1
    }
    Check 'save-all puts the regions on the server''s disk' ($null -ne $dat) `
        ("none of these exist: " + ($datCandidates -join '  |  '))
    if ($dat) { "  store on disk: $($dat.Substring($ServerDir.Length + 1))" }

    '--- 6. the admin panel crossed the socket -----------------------'
    # THE PAYLOAD ASSERTION. /ckc admin_panel makes the server call AdminService.open, which sends
    # an AdminDataPayload; the client opens AdminPanelScreen only if that payload arrived and
    # decoded. Between two processes this is a real encode, a real socket, and a real decode, so
    # the screen being open is end-to-end evidence for the codec in a way single player is not.
    Send-Verb 'cmd ckc admin_panel' | Out-Null
    $opened = $false
    for ($i = 0; $i -lt 20 -and -not $opened; $i++) {
        Start-Sleep -Milliseconds 500
        if ((Send-Verb 'status' -Quiet) -match 'screen=AdminPanelScreen') { $opened = $true }
    }
    Check 'an AdminDataPayload sent between processes opened the panel' $opened `
        "status: $(Send-Verb 'status' -Quiet)"

    Send-Verb 'key escape' -Quiet | Out-Null
    Send-Verb 'wait 5' -Quiet | Out-Null
    $s = Send-Verb 'status' -Quiet
    Check 'escape closes the panel' ($s -match 'screen=none') "status: $s"


    '--- 7. a second region, so the panel has two rows to tell apart --'
    # WHY A SECOND ONE. Every panel assertion up to now - here and in admin-pass - has run against
    # a world holding exactly one region, and that makes a whole class of bug invisible. A panel
    # that ignored the row it was given and acted on whatever the store yielded first would pass
    # every one of them. With two regions of DIFFERENT SIZES the question becomes answerable: the
    # one that survives a delete says which one the panel actually acted on.
    #
    # Far enough away not to merge. Regions grow by adjacency, so chunk (110,100) is ten chunks
    # clear of the pair at (100,100)-(101,100) and stays its own one-chunk region.
    $secondX = 110 * 16 + 8.5
    Send-Verb ("cmd tp @s {0} -59 {1} 0 90" -f $secondX, $anchorZ) -Quiet | Out-Null
    Send-Verb 'wait 20' -Quiet | Out-Null
    Send-Verb 'use' -Quiet | Out-Null
    Send-Verb 'wait 20' -Quiet | Out-Null

    $lines7 = Get-Inspect
    Show-Regions $lines7 'before any panel action'
    $sizes7 = Region-All-Sizes $lines7
    Check 'the dimension now holds a two chunk region and a one chunk region' `
        (@($sizes7).Count -eq 2 -and $sizes7[0] -eq 2 -and $sizes7[1] -eq 1) `
        "sizes: $($sizes7 -join ',')"

    '--- 8. Go teleports across the network, absolutely ---------------'
    # THE SAME BUTTON admin-pass clicks, driven through a real connection instead of in-process.
    # AdminService.teleport takes a ServerPlayer and moves them on the server; in single player
    # that player is the host, and the move happens inside the one JVM. Here the click is handled
    # on the client, the action travels as a payload, the teleport happens in another process, and
    # the position this script reads comes back over the connection. None of that is exercised by
    # the single-player pass, and the teleport call is the one that was rewritten for 1.21.3.
    $gui = Gui-Size
    ("  gui space is {0}x{1} at scale {2}" -f $gui.W, $gui.H, $gui.Scale)

    Send-Verb 'cmd ckc admin_panel' | Out-Null
    Send-Verb 'wait 20' -Quiet | Out-Null
    $s = Send-Verb 'status' -Quiet
    Check 'the panel reopened for the button checks' ($s -match 'screen=AdminPanelScreen') "status: $s"

    # The first level lists owners; clicking one drills into their regions.
    Click-At (Row-Point $gui 0) 'clicking the owner row is taken by the panel' | Out-Null
    Send-Verb 'wait 5' -Quiet | Out-Null

    # THE SELF-CHECK. Empty space below the two rows: AdminPanelScreen matches no row and answers
    # false. Without this, a `handled=true` that was always true would make every click here
    # hollow - and this pass drives the panel over a socket, where "nothing happened" and "the
    # click never arrived" look identical from this end.
    Click-At (Row-Point $gui 5) 'a click on empty panel space is NOT taken' $false | Out-Null

    $reply = Click-At (Go-Point $gui 0) 'clicking Go on the first region is taken'
    Check 'Go closes the panel' ($reply -match 'now=none') "reply: $reply"
    Send-Verb 'wait 20' -Quiet | Out-Null

    $landed = Player-Position
    # WHICH REGION WAS ROW 0. The panel lists regions in the store's iteration order, which is a
    # hash order and not predictable from here - so rather than assume, the landing says which one
    # the first row was, and the delete below is then checked against the OTHER one. This is the
    # same hash-order trap that made the old Region-Count a coin toss, handled by measuring
    # instead of guessing.
    $onFirst  = ([math]::Abs($landed.X - $anchorX) -lt 0.001 -and [math]::Abs($landed.Z - $anchorZ) -lt 0.001)
    $onSecond = ([math]::Abs($landed.X - $secondX) -lt 0.001 -and [math]::Abs($landed.Z - $anchorZ) -lt 0.001)
    # The whole point of the 1.21.3 port: teleportTo takes a set of axes to treat as RELATIVE, and
    # a non-empty one lands the player at the anchor PLUS where they already were. Asserting an
    # absolute destination is what catches that, and it has never been asserted across a socket.
    Check 'Go put the player on a region anchor, absolutely' ($onFirst -or $onSecond) `
        ("landed at $($landed.X),$($landed.Z); anchors are $anchorX,$anchorZ and $secondX,$anchorZ")

    $rowZeroChunks = if ($onFirst) { 2 } elseif ($onSecond) { 1 } else { 0 }
    $survivorChunks = if ($onFirst) { 1 } else { 2 }
    "  row 0 is the $rowZeroChunks chunk region; deleting it should leave the $survivorChunks chunk one"

    '--- 9. Delete removes the row it was given ----------------------'
    # Two clicks, because one only arms: AdminPanelScreen asks for confirmation inside a three
    # second wall-clock window. Both are sent back to back for that reason - getting it wrong does
    # not fail, it re-arms, and the region quietly survives.
    Send-Verb 'cmd ckc admin_panel' | Out-Null
    Send-Verb 'wait 20' -Quiet | Out-Null
    Click-At (Row-Point $gui 0) 'the owner row opens again' | Out-Null
    Send-Verb 'wait 5' -Quiet | Out-Null
    Click-At (Delete-Point $gui 0) 'Delete arms' | Out-Null
    Send-Verb 'wait 5' -Quiet | Out-Null
    Click-At (Delete-Point $gui 0) 'Delete confirms' | Out-Null
    Send-Verb 'wait 20' -Quiet | Out-Null
    Send-Verb 'key escape' -Quiet | Out-Null
    Send-Verb 'wait 5' -Quiet | Out-Null

    $lines9 = Get-Inspect
    Show-Regions $lines9 'after deleting row 0'
    $sizes9 = Region-All-Sizes $lines9
    # THE ASSERTION THE SINGLE-REGION PASSES CANNOT MAKE. Not "a region went away" - that is true
    # of any delete, including one that removed the wrong one. The surviving region's size names
    # which one is left, and it has to be the one row 0 was NOT.
    Check 'deleting row 0 removed that region and left the other one' `
        (@($sizes9).Count -eq 1 -and $sizes9[0] -eq $survivorChunks) `
        "wanted one region of $survivorChunks chunks, got: $($sizes9 -join ',')"

    '--- 10. put the world back for phase 2 ---------------------------'
    # Phase 2 asks whether a two chunk region survives a restart, so whatever section 9 deleted has
    # to be made good before the server stops. The survivor is deleted too rather than worked
    # around - which costs nothing and makes this a second delete through the panel - and the two
    # chunk region is then rebuilt at the original anchor with the linker.
    Send-Verb 'cmd ckc admin_panel' | Out-Null
    Send-Verb 'wait 20' -Quiet | Out-Null
    Click-At (Row-Point $gui 0) 'the owner row opens for the last region' | Out-Null
    Send-Verb 'wait 5' -Quiet | Out-Null
    Click-At (Delete-Point $gui 0) 'Delete arms on the survivor' | Out-Null
    Send-Verb 'wait 5' -Quiet | Out-Null
    Click-At (Delete-Point $gui 0) 'Delete confirms on the survivor' | Out-Null
    Send-Verb 'wait 20' -Quiet | Out-Null
    Send-Verb 'key escape' -Quiet | Out-Null
    Send-Verb 'wait 5' -Quiet | Out-Null

    $empty = Get-Inspect
    Show-Regions $empty 'after deleting both'
    $leftRows = Region-Rows $empty
    Check 'the panel emptied the dimension of regions' (@($leftRows).Count -eq 0) `
        "still there: $($empty -join ' | ')"

    Send-Verb ("cmd tp @s {0} -59 {1} 0 90" -f $anchorX, $anchorZ) -Quiet | Out-Null
    Send-Verb 'wait 20' -Quiet | Out-Null
    Send-Verb 'use' -Quiet | Out-Null
    Send-Verb 'wait 10' -Quiet | Out-Null
    Send-Verb ("cmd tp @s {0} -59 {1} 0 90" -f $awayX, $anchorZ) -Quiet | Out-Null
    Send-Verb 'wait 20' -Quiet | Out-Null
    Send-Verb 'use' -Quiet | Out-Null
    Send-Verb 'wait 20' -Quiet | Out-Null

    $rebuilt = Get-Inspect
    Show-Regions $rebuilt 'rebuilt for phase 2'
    Check 'the two chunk region is back for phase 2' ((Region-Count $rebuilt) -eq 2) `
        "chunks: $(Region-Count $rebuilt)"

    # And on the server's disk, or phase 2 would be asserting about a region that only ever
    # existed in memory after all this deleting and rebuilding.
    Send-Verb 'cmd save-all flush' | Out-Null
    Send-Verb 'wait 20' -Quiet | Out-Null

} elseif ($Phase -eq 2) {

    '--- 11. the region survived a real server restart ---------------'
    # The server was stopped and started again by the runner between the phases. This is the
    # assertion single player cannot make: a dedicated server's shutdown is its own save path, and
    # a store that is never written looks exactly like one that is never read until something
    # reloads it from disk.
    $joined = Confirm-Joined
    Check 'the client is in the restarted server' $joined 'never reported being in the overworld'
    if (-not $joined) {
        # A deliberate ending still counts as finishing - see the sentinel at the foot of this file.
        'PASS-COMPLETE'
        "  $($script:Failures) failure(s)"
        exit 1
    }

    # Back to where the region is, because inspect reports around the player.
    Send-Verb ("cmd tp @s {0} -59 {1} 0 90" -f (100 * 16 + 8.5), (100 * 16 + 8.5)) -Quiet | Out-Null
    Send-Verb 'wait 20' -Quiet | Out-Null

    $after = Region-Count (Get-Inspect)
    Check 'the two chunk region is still there after a restart' ($after -eq 2) "chunks=$after"

    '--- 12. an edit to a region that already existed ----------------'
    # WHY THERE IS A THIRD SESSION AT ALL, and it is the narrowest assertion in this pass.
    #
    # RegionStore is SavedData. SavedData is written only when something has called setDirty() on
    # it - a store the game believes is clean is skipped by both `save-all` and the shutdown save,
    # silently and by design. So a mutation that changes the store in memory and forgets to mark
    # it dirty is invisible for the whole of the session it happens in: every read comes out of
    # the same in-memory object and agrees with itself perfectly.
    #
    # Phases 1 and 2 cannot see that. Phase 1 CREATES a region, and whatever marks the store dirty
    # on creation covers everything else it did in that session - so an edit path that forgot
    # setDirty would still reach the disk, carried there by the creation. Phase 2 only READS.
    #
    # This session does one thing and one thing only: it GROWS a region that already existed when
    # the session began, and it never asks for a save. Nothing else dirties the store. If the grow
    # path forgets setDirty, the shutdown save skips the store, and phase 3 reads back two chunks.
    #
    # NO save-all HERE, deliberately. Not because save-all would hide the bug - it checks
    # isDirty() too - but because the shutdown save is the path a real server actually takes, and
    # keeping this session free of explicit saves keeps the assertion about setDirty rather than
    # about which save ran.
    # THE LINKER IS ALREADY IN THE PLAYER'S INVENTORY, restored from the server's player data
    # when they rejoined - phase 1 gave it to them. Only the held SLOT is re-selected here, and a
    # second `give` is deliberately not issued: it would land in whichever slot is free and could
    # leave something else in hand, which is a confusing way to fail an assertion about saving.
    Send-Verb 'hold 0' -Quiet | Out-Null
    $growX = 102 * 16 + 8.5
    Send-Verb ("cmd tp @s {0} -59 {1} 0 90" -f $growX, (100 * 16 + 8.5)) -Quiet | Out-Null
    Send-Verb 'wait 20' -Quiet | Out-Null
    Send-Verb 'use' -Quiet | Out-Null
    Send-Verb 'wait 20' -Quiet | Out-Null

    $grown = Get-Inspect
    Show-Regions $grown 'after growing it in the second session'
    # In memory first. If this fails the grow did not happen at all, which is a different bug from
    # the one phase 3 is looking for, and worth separating here rather than reading it off a
    # phase 3 failure.
    Check 'linking a third chunk grew the existing region in memory' `
        ((Region-Count $grown) -eq 3) "chunks: $(Region-Count $grown)"

} elseif ($Phase -eq 3) {

    '--- 13. the edit survived too, so the grow marked the store dirty'
    # The payoff for section 12. Three chunks here means the grow called setDirty() and the
    # shutdown save wrote it; two means the grow changed only memory and the session threw it
    # away. Two is the failure this pass was extended to catch, and it would look like nothing at
    # all from inside the session that made the edit.
    $joined = Confirm-Joined
    Check 'the client is in the twice-restarted server' $joined 'never reported being in the overworld'
    if (-not $joined) {
        'PASS-COMPLETE'
        "  $($script:Failures) failure(s)"
        exit 1
    }

    Send-Verb ("cmd tp @s {0} -59 {1} 0 90" -f (100 * 16 + 8.5), (100 * 16 + 8.5)) -Quiet | Out-Null
    Send-Verb 'wait 20' -Quiet | Out-Null

    $final = Get-Inspect
    Show-Regions $final 'after the second restart'
    $chunks = Region-Count $final
    Check 'the three chunk region came back, so the edit was marked dirty and saved' `
        ($chunks -eq 3) `
        ("chunks=$chunks" + $(if ($chunks -eq 2) { ' - the grow changed memory only; setDirty was not called' } else { '' }))

} else {
    # NOT A CATCH-ALL ANY MORE, and the reason is a real failure mode rather than tidiness.
    # While this script had two phases, phase 3 fell into the `else` and ran phase 2 again - which
    # asserts that a region survived a restart, and passes. A runner asking for a phase this script
    # did not have would have been told everything was fine, which is the exact shape of every
    # other bug on this project: a measurement answering confidently about something else.
    throw "server-pass.ps1 was asked for phase $Phase, which it does not have (1, 2 or 3)"
}

''
if ($script:Failures -eq 0) { "  all checks passed" } else { "  $($script:Failures) failure(s)" }
$writer.Close()
$client.Close()

# See twoplayer-pass.ps1: the runner refuses a result that does not end with this, because a
# script that dies halfway otherwise reads as a green run with fewer checks in it.
'PASS-COMPLETE'
