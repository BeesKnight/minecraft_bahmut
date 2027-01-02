param(
    [Parameter(Mandatory=$true)][string[]]$Log,
    [switch]$Timeline
)
$pattern = '^(?:\[[^\]]+\] \[[^\]]+/INFO\] \[(?:lastbahmut|la)\.playtest/?\]: )?LB-PLAY tick=(?<tick>\d+) participant=(?<who>\d+) role=(?<role>\w+) mode=(?<mode>\w+) event=(?<event>\w+) target=(?<target>[-/\w]+) answer=(?<answer>\w+) reason=(?<reason>[-\w]+) ms=(?<ms>\d+)$'
$sequence = 0
$events = foreach ($file in $Log) {
    foreach ($line in (Get-Content -Encoding UTF8 -LiteralPath $file -ErrorAction Stop)) {
        if ($line -match $pattern) {
            [PSCustomObject]@{
                Sequence = $sequence++
                Tick = [long]$Matches.tick
                Player = [int]$Matches.who
                Mode = $Matches.mode
                Role = $Matches.role
                Event = $Matches.event
                Target = $Matches.target
                Answer = $Matches.answer
                Reason = $Matches.reason
                Ms = [long]$Matches.ms
            }
        }
    }
}
if (-not $events) { throw 'No LB-PLAY entries in the selected files.' }
if ($Timeline) {
    $events | Sort-Object Tick,Player,Sequence | Select-Object Tick,Player,Mode,Role,Event,Target,Answer,Reason,Ms
    return
}
foreach ($person in ($events | Group-Object Player, Mode)) {
    $time = @{ FIELD=0L; MENU=0L; PLANNING=0L; RIDE=0L; AID=0L }
    $posts = @{}
    $cancelled = 0
    $submitted = 0
    $orders = @(foreach ($row in $person.Group) {
        if ($row.Event -eq 'interval') { $time[$row.Target] += $row.Ms }
        elseif ($row.Event -eq 'wheel') {
            if ($row.Reason -eq 'cancelled') { $cancelled++ }
            if ($row.Reason -eq 'submitted') { $submitted++ }
        }
        elseif ($row.Event -eq 'return') {
            # Input files can overlap after a restart. Count a fall only once.
            if ($row.Target -match '^\d+/post$') {
                $id = $row.Target
                if (!$posts.ContainsKey($id)) { $posts[$id] = @{ Arrived=$false; Result=$null } }
                if ($row.Answer -eq 'arrived') { $posts[$id].Arrived = $true }
                elseif ($row.Answer -in 'active','interrupted' -and !$posts[$id].Result) { $posts[$id].Result = $row }
            }
        }
        elseif ($row.Answer -ne 'client') { $row }
    })
    $active = $time.FIELD + $time.MENU
    $latency = @($orders.Ms | Sort-Object)
    $arrivals = @($posts.Values | Where-Object { $_.Arrived })
    $actions = @($arrivals | Where-Object { $_.Result.Answer -eq 'active' })
    $rapid = @($actions | Where-Object { $_.Result.Ms -lt 90000 }).Count
    $interrupted = @($arrivals | Where-Object { $_.Result.Answer -eq 'interrupted' }).Count
    [PSCustomObject]@{
        Participant = $person.Group[0].Player
        Mode = $person.Group[0].Mode
        FieldSeconds = $time.FIELD/1000
        MenuSeconds = $time.MENU/1000
        PlanningSeconds = $time.PLANNING/1000
        RideSeconds = $time.RIDE/1000
        AidSeconds = $time.AID/1000
        MenuPctOfFieldAndMenu = if ($active) { [Math]::Round($time.MENU*100/$active, 1) }
        WheelCancelled = $cancelled
        WheelSubmitted = $submitted
        PostArrivals = $arrivals.Count
        PostActions = $actions.Count
        PostUnder90 = $rapid
        PostUnder90Pct = if ($arrivals.Count) { [Math]::Round($rapid*100/$arrivals.Count, 1) }
        PostInterrupted = $interrupted
        PostPending = $arrivals.Count - $actions.Count - $interrupted
        Commands = $orders.Count
        Replayed = @($orders | Where-Object Answer -eq 'replayed').Count
        Denied = @($orders | Where-Object Answer -eq 'denied').Count
        Unclassified = @($orders | Where-Object Answer -eq 'reply').Count
        ServerP95Ms = if ($orders.Count) { $latency[[Math]::Ceiling($orders.Count*0.95)-1] }
    }
}
