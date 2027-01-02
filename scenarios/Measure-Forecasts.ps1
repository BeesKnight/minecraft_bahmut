param(
    [Parameter(Mandatory=$true)][string[]]$Log
)

$pattern = 'LB-FORECAST issued=(?<issued>\d+) deployed=(?<deployed>\d+) predicted=[012] percent=(?<group>70|80) correct=(?<correct>[01])$'
$totals = @{ '70'=0; '80'=0 }
$hits = @{ '70'=0; '80'=0 }
foreach ($file in $Log) {
    foreach ($line in (Get-Content -Encoding UTF8 -LiteralPath $file -ErrorAction Stop)) {
        if ($line -notmatch $pattern) { continue }
        if ([long]$Matches.deployed -le [long]$Matches.issued) { continue }
        $group = $Matches.group
        $totals[$group]++
        $hits[$group] += [int]$Matches.correct
    }
}
foreach ($group in '70','80') {
    [PSCustomObject]@{
        ForecastPercent = [int]$group
        Compared = $totals[$group]
        Correct = $hits[$group]
        ObservedPercent = if ($totals[$group]) { [Math]::Round(100*$hits[$group]/$totals[$group],2) }
    }
}
