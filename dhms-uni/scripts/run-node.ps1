# scripts/run-node.ps1
# Start the backend (Spring Boot) and frontend (Vite dev server) for a single
# node, both in this PowerShell session via background jobs. Press Ctrl+C to
# stop; the script will tear both children down on exit.
#
# Usage:
#   ./scripts/run-node.ps1 -Node node1
#   ./scripts/run-node.ps1 -Node node2 -BackendOnly
#   ./scripts/run-node.ps1 -Node node3 -FrontendOnly

[CmdletBinding()]
param(
    [Parameter(Mandatory)]
    [ValidateSet('node1','node2','node3')]
    [string] $Node,

    [switch] $BackendOnly,
    [switch] $FrontendOnly
)

$ErrorActionPreference = 'Stop'
Set-StrictMode -Version Latest

$root        = Resolve-Path (Join-Path $PSScriptRoot '..')
$backendDir  = Join-Path $root 'backend'
$frontendDir = Join-Path $root 'frontend'

$jobs = @()

if (-not $FrontendOnly) {
    Write-Host "[run-node] starting backend with profile=$Node on :8080"
    $jobs += Start-Job -Name "dhms-backend-$Node" -ScriptBlock {
        param($dir, $node)
        Set-Location $dir
        mvn -q spring-boot:run "-Dspring-boot.run.profiles=$node"
    } -ArgumentList $backendDir, $Node
}

if (-not $BackendOnly) {
    Write-Host "[run-node] starting frontend (Vite) on :5173"
    $jobs += Start-Job -Name "dhms-frontend-$Node" -ScriptBlock {
        param($dir)
        Set-Location $dir
        if (-not (Test-Path 'node_modules')) {
            npm install
        }
        npm run dev
    } -ArgumentList $frontendDir
}

try {
    Write-Host "[run-node] running. Press Ctrl+C to stop. Live logs:"
    while ($true) {
        foreach ($j in $jobs) { Receive-Job -Job $j }
        Start-Sleep -Seconds 1
        if ($jobs | Where-Object { $_.State -ne 'Running' }) { break }
    }
} finally {
    Write-Host ""
    Write-Host "[run-node] stopping child jobs..."
    foreach ($j in $jobs) {
        try { Stop-Job -Job $j -ErrorAction SilentlyContinue } catch {}
        try { Remove-Job -Job $j -Force -ErrorAction SilentlyContinue } catch {}
    }
}
