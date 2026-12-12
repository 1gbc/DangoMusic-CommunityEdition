param(
    [Parameter(Mandatory, Position = 0)]
    [ValidateSet('1.7.10', '1.18.2', '1.20.1', '1.21.1')]
    [string]$Target,
    [string[]]$Tasks = @('build'),
    [string]$JavaHome,
    [string]$Jdk8Home,
    [string]$DotnetExecutable,
    [ValidateRange(0, 65535)]
    [int]$ProxyPort = 0,
    [switch]$Offline
)
$ErrorActionPreference = 'Stop'
$builder = @{
    '1.7.10' = @{Directory = '.'; Jdk = '25'}
    '1.18.2' = @{Directory = 'forge-1.18.2'; Jdk = '17'}
    '1.20.1' = @{Directory = 'forge-1.20.1'; Jdk = '17'}
    '1.21.1' = @{Directory = 'neoforge-1.21.1'; Jdk = '21'}
}[$Target]
$directory = Join-Path $PSScriptRoot $builder.Directory

# Optional local overrides. This is a PowerShell data file, never dot-sourced.
$localFile = Join-Path $PSScriptRoot 'out/build-local.psd1'
$settings = @{}
if (Test-Path -LiteralPath $localFile -PathType Leaf) {
    $settings = Import-PowerShellDataFile -LiteralPath $localFile
}
if (!$JavaHome) { $JavaHome = $settings["Jdk$($builder.Jdk)Home"] }
if (!$JavaHome) { $JavaHome = $env:JAVA_HOME }
if (!$JavaHome) { throw "Set JAVA_HOME or pass -JavaHome for JDK $($builder.Jdk)." }
if (!$Jdk8Home) { $Jdk8Home = $settings.Jdk8Home }
if (!$DotnetExecutable) { $DotnetExecutable = $settings.DotnetExecutable }
if (!$DotnetExecutable) { $DotnetExecutable = 'dotnet' }
$binary = if ($env:OS -eq 'Windows_NT') { 'bin/java.exe' } else { 'bin/java' }
$java = Join-Path $JavaHome $binary
if (!(Test-Path -LiteralPath $java)) { throw "JDK $($builder.Jdk) not found at $java" }

# JDK 17 uses the native code page for compiler argument files on Chinese Windows.
$encoding = 'UTF-8'
if ($builder.Jdk -eq '17' -and $env:OS -eq 'Windows_NT' -and
    [Globalization.CultureInfo]::CurrentCulture.TextInfo.ANSICodePage -eq 936) {
    $encoding = 'GBK'
}
$vm = @("-Dfile.encoding=$encoding", '-Dsun.stdout.encoding=UTF-8', '-Dsun.stderr.encoding=UTF-8')
if ($ProxyPort -gt 0 -and !$Offline) {
    foreach ($scheme in @('http', 'https')) {
        $vm += "-D$scheme.proxyHost=127.0.0.1"
        $vm += "-D$scheme.proxyPort=$ProxyPort"
    }
}
$launcher = @('-classpath', (Join-Path $directory 'gradle/wrapper/gradle-wrapper.jar'),
              'org.gradle.wrapper.GradleWrapperMain', '--no-daemon', '--console=plain', '--no-scan',
              "-Dorg.gradle.jvmargs=-Xmx3G -Dfile.encoding=$encoding -Dsun.stdout.encoding=UTF-8 -Dsun.stderr.encoding=UTF-8",
              "-PdotnetExecutable=$DotnetExecutable")
if ($Target -eq '1.7.10' -and $Jdk8Home) {
    $launcher += "-Porg.gradle.java.installations.paths=$Jdk8Home,$JavaHome"
}
if ($Offline) {
    $launcher += '--offline'
    # ForgeGradle checks two remote repositories at startup even in offline mode.
    # Skip only this preflight when Gradle cannot fetch dependencies.
    if ($Target -in '1.18.2', '1.20.1') { $launcher += '-Dnet.minecraftforge.gradle.check.certs=false' }
}

Push-Location -LiteralPath $directory
try {
    & $java @vm @launcher @Tasks
    if ($LASTEXITCODE -ne 0) { throw "Minecraft $Target Gradle build failed with exit code $LASTEXITCODE." }
} finally {
    Pop-Location
}
