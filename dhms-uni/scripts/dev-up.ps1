# scripts/dev-up.ps1
# Bring up the 3-node Postgres cluster on this laptop (dev mode).
# Idempotent: safe to run repeatedly.
#
# Usage:
#   ./scripts/dev-up.ps1

[CmdletBinding()]
param()

$ErrorActionPreference = 'Stop'
Set-StrictMode -Version Latest

$root = Resolve-Path (Join-Path $PSScriptRoot '..')
$compose = Join-Path $root 'docker-compose.uni.yml'

if (-not (Test-Path $compose)) {
    throw "docker-compose.uni.yml not found at $compose"
}

Write-Host "[dev-up] Starting Postgres containers (pg1 5432, pg2 5433, pg3 5434)..."
docker compose -f $compose up -d
if ($LASTEXITCODE -ne 0) { throw "docker compose up failed (exit $LASTEXITCODE)" }

Write-Host "[dev-up] Waiting for all three containers to report healthy..."
$deadline = (Get-Date).AddSeconds(60)
$containers = @('dhms-pg1','dhms-pg2','dhms-pg3')
while ((Get-Date) -lt $deadline) {
    $allHealthy = $true
    foreach ($c in $containers) {
        $state = (docker inspect -f '{{.State.Health.Status}}' $c 2>$null)
        if ($state -ne 'healthy') { $allHealthy = $false; break }
    }
    if ($allHealthy) {
        Write-Host "[dev-up] All Postgres containers are healthy."
        Write-Host "[dev-up] Next: ./scripts/seed-all.ps1"
        return
    }
    Start-Sleep -Seconds 2
}

Write-Warning "[dev-up] Timed out waiting for containers to become healthy. Check 'docker ps'."
