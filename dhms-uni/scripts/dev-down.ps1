# scripts/dev-down.ps1
# Tear down the dev cluster. Pass -Purge to also delete the volumes (DB data).
#
# Usage:
#   ./scripts/dev-down.ps1
#   ./scripts/dev-down.ps1 -Purge

[CmdletBinding()]
param(
    [switch]$Purge
)

$ErrorActionPreference = 'Stop'
Set-StrictMode -Version Latest

$root = Resolve-Path (Join-Path $PSScriptRoot '..')
$compose = Join-Path $root 'docker-compose.uni.yml'

if ($Purge) {
    Write-Host "[dev-down] Stopping containers AND removing volumes (data will be lost)..."
    docker compose -f $compose down -v
} else {
    Write-Host "[dev-down] Stopping containers (volumes preserved)..."
    docker compose -f $compose down
}
if ($LASTEXITCODE -ne 0) { throw "docker compose down failed (exit $LASTEXITCODE)" }
Write-Host "[dev-down] Done."
