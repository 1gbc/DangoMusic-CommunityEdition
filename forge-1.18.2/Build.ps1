# Compatible entry point for existing 1.18.2 build commands.
param(
    [string[]]$Tasks = @('build'),
    [string]$JavaHome,
    [string]$DotnetExecutable,
    [switch]$Offline
)
& (Join-Path $PSScriptRoot '../Build.ps1') -Target 1.18.2 @PSBoundParameters
