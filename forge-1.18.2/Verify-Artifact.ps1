param(
    [Parameter(Mandatory)]
    [string]$Path
)
$ErrorActionPreference = 'Stop'
$checker = Join-Path $PSScriptRoot '../tools/ci/verify_artifact.py'
$python = if ($env:OS -eq 'Windows_NT') { 'python' } else { 'python3' }
& $python -X utf8 -B $checker 1.18.2 --jar (Resolve-Path -LiteralPath $Path).Path
if ($LASTEXITCODE -ne 0) { throw 'Artifact verification failed.' }
