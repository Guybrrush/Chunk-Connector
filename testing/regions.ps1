# Reading `ckc inspect`: which regions exist, and whose they are.
#
# WHY THIS IS A MODULE AND NOT THREE COPIES. Four passes read the same command's output, and for
# most of the climb each had its own reader. They did not agree, and the one that was wrong was
# wrong in a way that passed: see Region-Rows below. A reader that is subtly wrong in one script
# is a bug in one script; the same reader in four is four assertions that look independent and
# are not. Dot-source this instead:
#
#     . (Join-Path $PSScriptRoot 'regions.ps1')
#
# These functions are PURE - they take the lines and return numbers. Getting the lines is the
# caller's job, because the passes talk to the harness differently: the single-player ones have
# one socket, the two-player one has two and has to say which.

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

# One owner's regions, largest first. An ARRAY, because an owner can have more than one - so "is
# A's region two chunks" is not a question with a single answer, and a helper returning one number
# would go on hiding the very thing that went wrong above.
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

# How many regions there are in the dimension, regardless of owner. Separate from Region-Sizes
# because "the panel deleted one of the two" is a question about the COUNT of regions, while every
# other assertion here is about the size of one - and conflating them is how a delete that removed
# the wrong region would still look right.
#
# TWO READINGS, AND THEY MUST AGREE. `inspect` prints "region 1/N" on every line, so the total is
# available twice over: as the N the mod itself computed, and as the number of lines that actually
# arrived. The two came from different passes - loading-pass read the denominator, everything else
# counted rows - and nobody had ever checked them against each other.
#
# They differ exactly when the output was TRUNCATED. The lines are recovered from the chat buffer
# with `chat 40`, so a dimension with more regions than that fits, or a line lost to anything
# else, leaves the denominator right and the row count short. Every assertion built on the rows
# would then be quietly reading a subset. That is worth stopping for rather than returning the
# larger of the two and hoping: a short read is not a smaller world.
function Region-Total {
    param([string[]] $Lines)
    # ASSIGNED, NOT WRAPPED IN @() - see "calling these functions" at the foot of this file. The
    # first version of this line was `$rows = @(Region-Rows $Lines)`, which counts 1 whatever the
    # input, so the truncation guard below would have fired on every dimension that did not hold
    # exactly one region.
    $rows = Region-Rows $Lines
    $got = @($rows).Count
    $line = $Lines | Where-Object { $_ -match 'region \d+/\d+' } | Select-Object -First 1
    if (-not $line) { return 0 }
    # Every region line carries the same denominator - the command builds it from regions.size() -
    # so the first one is the mod's own count of the whole dimension.
    $declared = [int] ([regex]::Match($line, 'region \d+/(\d+)')).Groups[1].Value
    if ($declared -ne $got) {
        throw ("inspect says $declared regions but only $got lines came back - " +
               "the output was truncated, so every region reading here is a subset")
    }
    return $declared
}

# The chunk counts of every region, largest first, regardless of owner. The shape a single-player
# pass wants: one player owns everything, so asking by owner would mean knowing the randomised
# username Loom hands out on Fabric, for no gain.
function Region-All-Sizes {
    param([string[]] $Lines)
    $rows = Region-Rows $Lines
    $sizes = @($rows | ForEach-Object { $_.Chunks } | Sort-Object -Descending)
    return ,$sizes
}

# The single region's chunk count, when there is exactly one.
#
# THIS IS THE REPLACEMENT FOR THE OLD `Region-Count`, and it differs in the one way that matters:
# it says how many regions it saw. The old one took whichever region the store yielded first and
# returned its size, so with two regions it answered confidently about an arbitrary one. Here a
# second region makes the count -1, which fails the assertion that called it rather than quietly
# answering about the wrong thing. 0 still means none, as it did.
function Region-Count {
    param([string[]] $Lines)
    $rows = Region-Rows $Lines
    if (@($rows).Count -eq 0) { return 0 }
    if (@($rows).Count -gt 1) { return -1 }
    return $rows[0].Chunks
}

# The whole table into the transcript, every time it is read. When a region assertion fails, the
# next question is always "what WAS there" - and the passes had no way to answer it.
function Show-Regions {
    param([string[]] $Lines, [string] $When)
    $rows = Region-Rows $Lines
    if (@($rows).Count -eq 0) { "    regions $When`: none in the dimension"; return }
    "    regions $When`: " + (($rows | ForEach-Object { "$($_.Owner)=$($_.Chunks)" }) -join '  ')
}

# ---------------------------------------------------------------- calling these functions
#
# ASSIGN THE RESULT. ALWAYS. Never `@(Region-Rows $lines).Count`, never `(Region-Sizes ...)[0]`
# inline - take the return value into a variable first, then use it.
#
# Every function here ends with `return ,$array`. The leading comma wraps the array in a
# one-element array so that PowerShell's output stream, which unrolls one level on the way out,
# yields the array itself rather than its contents - which is what makes a single row come back
# as a one-element array instead of a bare object. Assignment undoes exactly that one level and
# the caller gets the array. That is the whole trick and it works.
#
# Wrapping the CALL in @() does not. The function's output is one object (the inner array), so
# @() builds an array holding one element, and `.Count` is 1 - measured, not reasoned:
#
#     rows   0     1     2     3
#     @(f).Count   1     1     1     1          <- always 1, whatever came back
#     $r = f; @($r).Count   0     1     2     3 <- the real count
#
# Both of this module's own callers got this wrong on the way in. `Region-Total` wrapped the call
# and would have reported truncation on every dimension that did not hold exactly one region;
# server-pass asked `@(Region-Rows $empty).Count -eq 0` to confirm an empty dimension and was
# told 1, so the assertion failed over a world that was correctly empty. The pipeline form of the
# same mistake is written up on Region-Sizes above; this is the expression form, and it is worse,
# because it does not depend on the data at all.
