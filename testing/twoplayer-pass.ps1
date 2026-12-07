# The parts of this mod that need two players on one server.
#
# WHY A PASS OF ITS OWN. server-pass.ps1 put a client and a dedicated server in separate
# processes, which reached the payload layer and AdminService's ServerPlayer entry points. It
# still had one player, and with one player a whole set of distinctions collapses:
#
#   - RegionSync.sendToAll iterates level.players(). With one of them it is sendTo by another
#     name, so "everyone in the dimension gets the new picture" is never actually tested.
#   - Every region belongs to the only player there is, so the owner checks in RegionEditor can
#     never refuse, and the branches that refuse have never run.
#   - The only player is an operator, so the permission gate on /ckc has only ever been tested
#     from the side that passes.
#
# Three of the region editor's messages cannot be produced at all in single player: the two about
# somebody else's region, and the operators-only refusal. Those are the assertions here.
#
# WHO IS WHO. A is the first client, an operator by way of ops.json, on the harness's default
# port. B is the second client, NOT an operator, on 25801, running as Dev2 in its own game
# directory. Both are already connected to the server by the runner before this script starts.
#
# WHERE THE MESSAGES ARE. Not chat. RegionEditor says all of this through
# displayClientMessage(component, true), which is the action bar, so these read it with the
# harness's `bar` verb - which exists because of this pass. `bar clear` before the act and `bar`
# after is the protocol; the field holds its last message long after it has faded, so reading
# without clearing cannot tell what just happened from what happened a minute ago.
#
# Usage:  twoplayer-pass.ps1 -Loader neoforge -RunDirB ... -ServerDir ...

param(
    [Parameter(Mandatory = $true)][string] $Loader,
    [Parameter(Mandatory = $true)][string] $RunDirB,
    [string] $Level = 'ckc-server',
    [string] $HarnessHost = '127.0.0.1',
    [int]    $PortA = 25800,
    [int]    $PortB = 25801,
    [string] $NameB = 'Dev2',
    # A'S NAME IS NOT A CONSTANT. On Fabric, Loom invents the dev username on every run, so the
    # runner reads it out of A's own log and hands it in here. Region ownership is reported by
    # name, and a wrong default would not fail loudly - it would simply match no region at all.
    [Parameter(Mandatory = $true)][string] $NameA
)

# STRICT MODE, AND WHY IT IS NOT DECORATION. This pass once reported a flat FAIL on a check that
# had in fact succeeded - the curtain was in the capture, 1046 saturated pixels of it - because it
# read $c.GainFraction from a hashtable whose key is Fraction. PowerShell hands back $null for a
# key that is not there, so the comparison was $null -gt 0.0005 (false) and the printed reading
# was 100.0 * $null (zero). A wrong key does not look wrong; it looks like a failing assertion,
# and the number beside it looks like evidence. Version 3 makes reading an absent property throw.
$ErrorActionPreference = 'Stop'
Set-StrictMode -Version 3
. (Join-Path $PSScriptRoot 'frames.ps1')

$script:Failures = 0

function Connect-Harness {
    param([int] $Port)
    $c = New-Object System.Net.Sockets.TcpClient
    $c.Connect($HarnessHost, $Port)
    $s = $c.GetStream()
    $s.ReadTimeout = 120000
    $w = New-Object System.IO.StreamWriter($s, (New-Object System.Text.UTF8Encoding $false))
    $w.AutoFlush = $true
    $r = New-Object System.IO.StreamReader($s, [System.Text.Encoding]::UTF8)
    return @{ Client = $c; Writer = $w; Reader = $r }
}

$A = Connect-Harness $PortA
$B = Connect-Harness $PortB

function Send-To {
    param([hashtable] $Who, [string] $Verb, [string] $Label, [switch] $Quiet)
    $Who.Writer.WriteLine($Verb)
    $reply = $Who.Reader.ReadLine()
    if (-not $Quiet) { Write-Host ("  {0} {1,-36} {2}" -f $Label, $Verb, $reply) }
    return $reply
}

function A { param([string] $Verb, [switch] $Quiet) Send-To $A $Verb 'A' -Quiet:$Quiet }
function B { param([string] $Verb, [switch] $Quiet) Send-To $B $Verb 'B' -Quiet:$Quiet }

function Check {
    param([string] $What, [bool] $Ok, [string] $Detail)
    if ($Ok) { "  PASS  $What" }
    else { "  FAIL  $What  ($Detail)"; $script:Failures++ }
}

# The action bar, cleared then read. Returns whatever the act put there.
function Bar-After {
    param([hashtable] $Who, [string] $Label, [scriptblock] $Act)
    Send-To $Who 'bar clear' $Label -Quiet | Out-Null
    & $Act
    Send-To $Who 'wait 10' $Label -Quiet | Out-Null
    $reply = Send-To $Who 'bar' $Label -Quiet
    return ($reply -replace '^OK ?', '')
}

function Get-Inspect {
    param([hashtable] $Who, [string] $Label, [int] $Radius = 2)
    Send-To $Who 'chat clear' $Label -Quiet | Out-Null
    Send-To $Who ("cmd ckc inspect " + $Radius) $Label -Quiet | Out-Null
    Send-To $Who 'wait 6' $Label -Quiet | Out-Null
    $reply = Send-To $Who 'chat 40' $Label -Quiet
    return (($reply -replace '^OK ', '') -split '\\n') | Where-Object { $_ -match '\[ckc\]' }
}

# EVERY REGION IN THE DIMENSION, READ BY OWNER - and why reading one by its index was wrong.
#
# `ckc inspect` prints one line per region in the WHOLE dimension, numbered "region 1/2" in the
# region store's own iteration order. That number says nothing about who owns the region or where
# the player is standing. The first version of this matched the line beginning `region 1/` and
# called the chunk count beside it A's, which held for exactly as long as A owned the only region
# in the world. The moment B's refused link left a one-chunk region of B's own behind, the reading
# silently became B's - and two assertions that A's region had NOT changed failed, reporting A's
# region at one chunk. The identical run passed on NeoForge and Fabric, where the store happened
# to yield A's region first. The assertion was a coin toss on hash order, and it had been winning.
function Region-Rows {
    param([string[]] $Lines)
    $rows = @()
    foreach ($line in $Lines) {
        $m = [regex]::Match($line, 'region \d+/\d+ owner=(.+?) chunks=(\d+)')
        if ($m.Success) {
            $rows += [pscustomobject]@{ Owner = $m.Groups[1].Value; Chunks = [int] $m.Groups[2].Value }
        }
    }
    return ,$rows
}

# One owner's regions, largest first. An ARRAY, because an owner can have more than one - A has
# two by section 5 - so "is A's region two chunks" is not a question with a single answer, and a
# helper returning one number would go on hiding the very thing that went wrong here.
#
# ASSIGNED, NOT PIPED, and that is not a style choice. Region-Rows ends with `return ,$rows` so a
# single row is not unrolled into a bare object. Pipe that return value straight into Where-Object
# and the pipeline unrolls the OUTER array instead, handing the scriptblock the whole row array as
# one item: `$_.Owner` then member-enumerates to @('Dev','Dev2'), and @('Dev','Dev2') -eq 'Dev'
# returns a one-element array, which is truthy. Every row passes the filter. This reported A as
# owning every region in the world - 2,1 and then 2,2,1 - and the number was wrong in the
# believable direction. Show-Regions assigns first, which is why its table was right all along.
function Region-Sizes {
    param([string[]] $Lines, [string] $Owner)
    $rows = Region-Rows $Lines
    $sizes = @($rows |
        Where-Object { $_.Owner -eq $Owner } |
        ForEach-Object { $_.Chunks } |
        Sort-Object -Descending)
    return ,$sizes
}

# The whole table into the transcript, every time it is read. When a region assertion fails, the
# next question is always "what WAS there" - and this pass had no way to answer it.
function Show-Regions {
    param([string[]] $Lines, [string] $When)
    $rows = Region-Rows $Lines
    if (@($rows).Count -eq 0) { "    regions $When`: none in the dimension"; return }
    "    regions $When`: " + (($rows | ForEach-Object { "$($_.Owner)=$($_.Chunks)" }) -join '  ')
}

# The same flat-world ground level and the same two chunks the other passes use, so the
# coordinates are ones already known to work. A's region is (100,100)+(101,100); the chunk at
# (102,100) is its neighbour, which is what B will be refused.
$groundY = -59
function ChunkMid { param([int] $c) return $c * 16 + 8.5 }

# B IS MOVED BY A, because /tp needs permission 2 and B has none.
#
# This is the trap that made every assertion in sections 3 to 5 fail at once while looking like
# three unrelated problems. B was told to teleport itself, the command was refused exactly as it
# should have been, and B stayed at spawn - so its `use` landed on untouched ground far from A's
# region and said nothing, and its camera never faced the thing it was meant to photograph. The
# refusals were invisible because those sends were -Quiet.
#
# Everything a non-operator cannot do for itself has to be done TO it by the operator, and it is
# asserted here rather than hoped for: a silent failure to move is what cost the first three runs.
function Move-B {
    param([int] $ChunkX, [int] $ChunkZ, [double] $Y = $groundY, [int] $Yaw = 0, [int] $Pitch = 90)
    $reply = A ("cmd tp {0} {1} {2} {3} {4} {5}" -f $NameB, (ChunkMid $ChunkX), $Y, (ChunkMid $ChunkZ), $Yaw, $Pitch) -Quiet
    if ($reply -notmatch 'Teleported') {
        Check "B could be moved to chunk $ChunkX,$ChunkZ" $false "tp reply: $reply"
        return $false
    }
    B 'wait 20' -Quiet | Out-Null
    return $true
}

"=== two player pass, $Loader ==="
A 'ping' | Out-Null
B 'ping' | Out-Null

# ---------------------------------------------------------------- 1. the gate, from the other side

'--- 1. a non-operator is refused a gated command ----------------'
# /ckc regions is .requires(hasPermission(2)), which brigadier applies by hiding the node - so a
# non-operator does not get "you may not", they get an unknown command. Either way the thing that
# must not happen is the command working.
$bReg = B 'cmd ckc regions'
Check 'B, who is not an operator, cannot run /ckc regions' `
    ($bReg -notmatch 'Regions are being held loaded|Regions are stored but not') "reply: $bReg"

# THE SELF-CHECK. Without this, a B whose commands were broken for any other reason would pass
# the assertion above and prove nothing about permissions.
$bInspect = Get-Inspect $B 'B'
Check 'B can still run the ungated /ckc inspect' (@($bInspect).Count -ge 1) `
    "no [ckc] lines came back for B"

$aReg = A 'cmd ckc regions'
Check 'A, who is an operator, can run the same command' `
    ($aReg -match 'Regions are being held loaded|Regions are stored but not') "reply: $aReg"

# ---------------------------------------------------------------- 2. A builds a region

'--- 2. A builds a two chunk region ------------------------------'
A 'cmd give @s chunkconnector:chunk_linker' | Out-Null
A 'wait 20' -Quiet | Out-Null
A 'hold 0' | Out-Null
A ("cmd tp @s {0} {1} {2} 0 90" -f (ChunkMid 100), $groundY, (ChunkMid 100)) -Quiet | Out-Null
A 'wait 20' -Quiet | Out-Null
A 'use' -Quiet | Out-Null
A 'wait 10' -Quiet | Out-Null
A ("cmd tp @s {0} {1} {2} 0 90" -f (ChunkMid 101), $groundY, (ChunkMid 100)) -Quiet | Out-Null
A 'wait 20' -Quiet | Out-Null
A 'use' -Quiet | Out-Null
A 'wait 20' -Quiet | Out-Null

$lines2 = Get-Inspect $A 'A'
Show-Regions $lines2 'after A built'
$built = Region-Sizes $lines2 $NameA
Check 'A has a two chunk region for B to bump into' (@($built).Count -eq 1 -and $built[0] -eq 2) `
    "A's regions: $($built -join ',')"

# ---------------------------------------------------------------- 3. somebody else's neighbour

'--- 3. B cannot link onto the edge of A''s region ----------------'
# "Not connected - neighbour is someone else's". This branch of RegionEditor cannot run in single
# player at all: it needs a neighbouring chunk owned by a DIFFERENT uuid.
# A GIVES IT TO B, because B cannot give it to itself: /give needs permission 2, which is exactly
# what B does not have and what section 1 just established. The first version of this had B run
# /give on itself, which was silently refused, so B had an empty hand and `use` did nothing at
# all - and an empty action bar looks identical to a refusal that never came.
A ("cmd give {0} chunkconnector:chunk_linker" -f $NameB) | Out-Null
B 'wait 20' -Quiet | Out-Null
B 'hold 0' | Out-Null
[void](Move-B -ChunkX 102 -ChunkZ 100)

$msg = Bar-After $B 'B' { B 'use' -Quiet | Out-Null }
Check 'B is told the neighbour is someone else''s' ($msg -match "neighbour is someone else") "action bar: '$msg'"

# A's region must be untouched by the attempt.
$lines3 = Get-Inspect $A 'A'
Show-Regions $lines3 'after B was refused'
$after = Region-Sizes $lines3 $NameA
Check 'and A''s region is still two chunks' (@($after).Count -eq 1 -and $after[0] -eq 2) `
    "A's regions: $($after -join ',')"

# ---------------------------------------------------------------- 4. somebody else's chunk

'--- 4. B cannot unlink a chunk of A''s region --------------------'
# "That region belongs to ...", which is the accessMode OWNER refusal. Also unreachable in single
# player: the chunk has to be linked and owned by someone else.
[void](Move-B -ChunkX 100 -ChunkZ 100)

$msg2 = Bar-After $B 'B' { B 'attack' -Quiet | Out-Null }
if ($msg2 -notmatch 'belongs to') {
    # The linker may remove on use rather than on attack; try the other one before failing, and
    # say which worked, because that is a fact about the item and worth knowing.
    $msg2 = Bar-After $B 'B' { B 'use' -Quiet | Out-Null }
}
Check 'B is told the region belongs to someone else' ($msg2 -match 'belongs to') "action bar: '$msg2'"

$lines4 = Get-Inspect $A 'A'
Show-Regions $lines4 'after B''s attempt'
$still = Region-Sizes $lines4 $NameA
Check 'and A''s region survived B''s attempt' (@($still).Count -eq 1 -and $still[0] -eq 2) `
    "A's regions: $($still -join ',')"

# ---------------------------------------------------------------- 5. sendToAll reaches B

'--- 5. a region A makes is published to B -----------------------'
# THE RegionSync ASSERTION, and the only one of these that is not a message.
#
# RegionSync.sendToAll walks level.players(), so with two of them it does something sendTo does
# not. B's client only knows about a region if that payload arrived and decoded, and the only
# thing B can observe it with is the curtain the mod draws - so this is the visual instrument the
# visual pass uses, pointed at the second client: park B looking at where the region is, capture,
# have A grow the region, capture again, and ask which colour gained ground.
#
# A WHOLE NEW REGION, SOMEWHERE EMPTY, rather than growing the one near B. Section 3 leaves B
# owning the chunk it was refused a merge into, so the ground around A's region is no longer empty
# and "what changed" would be ambiguous. Two fresh chunks at (120,100) with B parked three chunks
# east of them gives a before frame of plain superflat and an after frame with a curtain in it.
#
# B STAYS ON THE GROUND. A raised camera would need the player not to fall, and nothing here
# stops that; a flat world at eye level sees a curtain three chunks off perfectly well. Yaw 90 is
# due west, which is -X, so B looks back along the row towards the new region.
$shotsB = Join-Path $RunDirB 'screenshots'
B 'window 854 480' | Out-Null
[void](Move-B -ChunkX 124 -ChunkZ 100 -Y ($groundY + 1) -Yaw 90 -Pitch 0)
B 'wait 40' -Quiet | Out-Null
B 'clean' -Quiet | Out-Null
# opt hidegui, not hidegui: it is one of the `opt` verb's options, and the bare form came back as
# an unknown verb, which `-Quiet` then hid.
B 'opt hidegui true' | Out-Null
B 'wait 20' -Quiet | Out-Null
B 'shot two-before' | Out-Null
B 'wait 10' -Quiet | Out-Null

A ("cmd tp @s {0} {1} {2} 0 90" -f (ChunkMid 120), $groundY, (ChunkMid 100)) -Quiet | Out-Null
A 'wait 20' -Quiet | Out-Null
A 'use' -Quiet | Out-Null
A 'wait 10' -Quiet | Out-Null
A ("cmd tp @s {0} {1} {2} 0 90" -f (ChunkMid 121), $groundY, (ChunkMid 100)) -Quiet | Out-Null
A 'wait 20' -Quiet | Out-Null
A 'use' -Quiet | Out-Null
A 'wait 40' -Quiet | Out-Null

$lines5 = Get-Inspect $A 'A'
Show-Regions $lines5 'after A built the second'
$grown = Region-Sizes $lines5 $NameA
# BOTH of A's regions, not "a region of A's that is two chunks". A owns two by now and the old
# check could not tell them apart, so it would have passed on the first one alone had the second
# never been made - which is precisely the thing section 5 exists to watch B receive.
Check 'A made a second two chunk region for B to see' `
    (@($grown).Count -eq 2 -and $grown[0] -eq 2 -and $grown[1] -eq 2) "A's regions: $($grown -join ',')"

B 'wait 20' -Quiet | Out-Null
B 'shot two-after' | Out-Null
B 'wait 10' -Quiet | Out-Null
B 'opt hidegui false' -Quiet | Out-Null

$before = Join-Path $shotsB 'two-before.png'
$afterP = Join-Path $shotsB 'two-after.png'
if ((Test-Path $before) -and (Test-Path $afterP)) {
    $c = Measure-ColourGain -Before $before -After $afterP
    $gainPct = [math]::Round(100.0 * $c.Fraction, 3)
    "  B's frame gained $gainPct% of sampled pixels at $($c.BestHue)deg"
    # The same question the visual pass asks of the curtain: saturated pixels arriving in one hue.
    # A superflat noon scene holds none this vivid, which is what makes the reading the mod's.
    Check 'B''s own view changed when A edited the region' ($c.Fraction -gt 0.0005) `
        "gain $gainPct% at $($c.BestHue)deg"
} else {
    Check 'B captured two frames to compare' $false "missing $before or $afterP"
}

''
if ($script:Failures -eq 0) { "  all checks passed" } else { "  $($script:Failures) failure(s)" }
$A.Writer.Close(); $A.Client.Close()
$B.Writer.Close(); $B.Client.Close()

# THE SENTINEL, and it exists because of a real false green. A pass that dies halfway prints only
# the assertions it reached, and a runner that counts PASS and FAIL lines calls that a success -
# which is exactly what happened here with a syntax error in section 5: eight passes, no
# failures, "OK on 21.10.64". This line is the script saying it reached the end, and the runner
# refuses any result without it.
'PASS-COMPLETE'
