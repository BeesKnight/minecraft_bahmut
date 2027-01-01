param(
    [Parameter(Mandatory=$true)][string[]]$Log
)
$pattern = 'LB-PLAY tick=(?<tick>\d+) participant=(?<who>\d+) role=(?<role>\w+) mode=(?<mode>\w+) event=(?<event>\w+) target=(?<target>[-/\w]+) answer=(?<answer>\w+) reason=(?<reason>[-\w]+) ms=(?<ms>\d+)$'
$events = foreach ($file in $Log) {
    foreach ($line in (Get-Content -Encoding UTF8 -LiteralPath $file -ErrorAction Stop)) {
        if ($line -match $pattern) {
            [PSCustomObject]@{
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
foreach ($person in ($events | Group-Object Player, Mode)) {
    $time = @{ FIELD=0L; MENU=0L; PLANNING=0L; RIDE=0L; AID=0L }
    $orders = @()
    foreach ($row in $person.Group) {
        if ($row.Event -eq 'interval') { $time[$row.Target] += $row.Ms }
        else { $orders += $row }
    }
    $active = $time.FIELD + $time.MENU
    $latency = @($orders.Ms | Sort-Object)
    [PSCustomObject]@{
        Participant = $person.Group[0].Player
        Mode = $person.Group[0].Mode
        FieldSeconds = $time.FIELD/1000
        MenuSeconds = $time.MENU/1000
        PlanningSeconds = $time.PLANNING/1000
        RideSeconds = $time.RIDE/1000
        AidSeconds = $time.AID/1000
        MenuPctOfFieldAndMenu = if ($active) { [Math]::Round($time.MENU*100/$active, 1) }
        Commands = $orders.Count
        Denied = @($orders | Where-Object Answer -eq 'denied').Count
        Unclassified = @($orders | Where-Object Answer -eq 'reply').Count
        ServerP95Ms = if ($orders.Count) { $latency[[Math]::Ceiling($orders.Count*0.95)-1] }
    }
}
