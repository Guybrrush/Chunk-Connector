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
# TWO PHASES, because one assertion needs the server to be restarted underneath the client:
#
#   -Phase 1   connect, build a region, exercise the payload and admin paths
#   -Phase 2   after the runner has stopped and restarted the server, reconnect and ask whether
#              the region is still there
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

function Region-Count {
    param([string[]] $Lines)
    $line = $Lines | Where-Object { $_ -match 'region 1/' } | Select-Object -First 1
    if (-not $line) { return 0 }
    $m = [regex]::Match($line, 'chunks=(\d+)')
    if (-not $m.Success) { return 0 }
    return [int] $m.Groups[1].Value
}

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
    Send-Verb 'cmd save-all flush' | Out-Null
    $dat = Join-Path $ServerDir "$Level\data\chunkconnector_regions.dat"
    $saved = $false
    for ($i = 0; $i -lt 20 -and -not $saved; $i++) {
        Start-Sleep -Milliseconds 500
        if (Test-Path $dat) { $saved = $true }
    }
    Check 'save-all puts the regions on the server''s disk' $saved "expected $dat"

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

} else {

    '--- 7. the region survived a real server restart ----------------'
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
}

''
if ($script:Failures -eq 0) { "  all checks passed" } else { "  $($script:Failures) failure(s)" }
$writer.Close()
$client.Close()

# See twoplayer-pass.ps1: the runner refuses a result that does not end with this, because a
# script that dies halfway otherwise reads as a green run with fewer checks in it.
'PASS-COMPLETE'
