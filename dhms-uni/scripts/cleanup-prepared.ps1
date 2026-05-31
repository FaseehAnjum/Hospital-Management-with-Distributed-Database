# scripts/cleanup-prepared.ps1
#
# Roll back any orphan 2PC transactions left behind by a crashed coordinator
# or a previous interrupted test run. Safe to re-run any time.
#
# An "orphan" is a row in pg_prepared_xacts that no application is going to
# COMMIT / ROLLBACK -- it sits there holding ROW EXCLUSIVE locks and will
# stall every subsequent UPDATE on the same row. This script wipes them.
#
# Use it:
#   1. Before re-running tests 6, 7, 8, 9 if a previous attempt stalled.
#   2. After a hard kill of the backend during a remote-transfer.

$ErrorActionPreference = 'Stop'

$nodes = @('dhms-pg1', 'dhms-pg2', 'dhms-pg3')

foreach ($n in $nodes) {
    Write-Host "--- $n ---" -ForegroundColor Cyan
    $gids = docker exec $n psql -U dhms -d dhms -tAc "SELECT gid FROM pg_prepared_xacts;"
    if ([string]::IsNullOrWhiteSpace($gids)) {
        Write-Host "  no prepared transactions"
        continue
    }
    foreach ($gid in $gids -split "`n") {
        $gid = $gid.Trim()
        if (-not $gid) { continue }
        Write-Host "  rolling back $gid"
        # Use single-quoted, embedded SQL -- the gid is alphanumeric+dashes only.
        docker exec $n psql -U dhms -d dhms -c "ROLLBACK PREPARED '$gid';" | Out-Null
    }
}

Write-Host ""
Write-Host "Verifying no orphans remain..." -ForegroundColor Cyan
foreach ($n in $nodes) {
    $remaining = docker exec $n psql -U dhms -d dhms -tAc "SELECT count(*) FROM pg_prepared_xacts;"
    Write-Host ("  {0} -> {1} prepared xact(s)" -f $n, $remaining.Trim())
}
