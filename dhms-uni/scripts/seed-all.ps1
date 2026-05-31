# scripts/seed-all.ps1
# Apply schema + per-node seed data to the three Postgres containers.
#
# Order (must match Milestones 1-2):
#   1. 00_extensions.sql   on every node
#   2. 01_schema.sql       on every node
#   3. 02_fdw_setup.sql    on every node  (requires the others to exist)
#   4. 03_global_views.sql on every node  (requires step 3)
#   5. 04_seed_nodeN.sql   on the matching node only
#
# Files arrive in Milestones 1 and 2; this script tolerates missing files so
# you can run it incrementally while building.
#
# Usage:
#   ./scripts/seed-all.ps1

[CmdletBinding()]
param()

$ErrorActionPreference = 'Stop'
Set-StrictMode -Version Latest

$root = Resolve-Path (Join-Path $PSScriptRoot '..')
$sqlDir = Join-Path $root 'db\uni'

$nodes = @(
    @{ Container = 'dhms-pg1'; Node = 'node1'; SeedFile = '04_seed_node1.sql' },
    @{ Container = 'dhms-pg2'; Node = 'node2'; SeedFile = '04_seed_node2.sql' },
    @{ Container = 'dhms-pg3'; Node = 'node3'; SeedFile = '04_seed_node3.sql' }
)

function Invoke-Psql {
    param(
        [Parameter(Mandatory)] [string]   $Container,
        [Parameter(Mandatory)] [string]   $SqlPath,
        [string[]]                        $PsqlArgs = @()
    )
    if (-not (Test-Path $SqlPath)) {
        Write-Host "  - skip (not yet written): $SqlPath"
        return
    }
    Write-Host "  - applying $(Split-Path $SqlPath -Leaf) on $Container"
    $args = @('exec','-i',$Container,'psql','-v','ON_ERROR_STOP=1','-U','dhms','-d','dhms') + $PsqlArgs
    Get-Content -Raw $SqlPath | docker @args
    if ($LASTEXITCODE -ne 0) { throw "psql failed on $Container with $SqlPath (exit $LASTEXITCODE)" }
}

# Files that are identical on every node and take no per-node arguments.
$plain = @(
    (Join-Path $sqlDir '00_extensions.sql'),
    (Join-Path $sqlDir '01_schema.sql')
)

foreach ($file in $plain) {
    Write-Host "[seed-all] $(Split-Path $file -Leaf) on all nodes"
    foreach ($n in $nodes) {
        Invoke-Psql -Container $n.Container -SqlPath $file
    }
}

# Files that need to know which node they're being applied to (FDW setup uses
# this to pick the right two remote servers; global views uses it to know
# which remote_* schemas exist).
$nodeAware = @(
    (Join-Path $sqlDir '02_fdw_setup.sql'),
    (Join-Path $sqlDir '03_global_views.sql')
)

foreach ($file in $nodeAware) {
    Write-Host "[seed-all] $(Split-Path $file -Leaf) on all nodes (node-aware)"
    foreach ($n in $nodes) {
        Invoke-Psql -Container $n.Container -SqlPath $file -PsqlArgs @('-v', "node=$($n.Node)")
    }
}

Write-Host "[seed-all] per-node seeds"
foreach ($n in $nodes) {
    $seed = Join-Path $sqlDir $n.SeedFile
    Invoke-Psql -Container $n.Container -SqlPath $seed
}

Write-Host "[seed-all] Done."
