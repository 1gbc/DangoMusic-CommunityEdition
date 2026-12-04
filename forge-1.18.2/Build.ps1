param(
    [string[]]$Tasks = @('build'),
    [string]$JavaHome = $env:JAVA_HOME,
    [string]$DotnetExecutable = 'dotnet',
    [switch]$Offline
)
$ErrorActionPreference = 'Stop'
if (!$JavaHome) {
    throw 'Set JAVA_HOME to a JDK 17 installation or pass -JavaHome.'
}
$java = Join-Path $JavaHome 'bin/java.exe'
if (!(Test-Path -LiteralPath $java)) { throw "JDK not found: $java" }

# JDK 17 on Chinese Windows reads compiler argfiles in the native code page.
# Keep source/resource encoding UTF-8; this setting affects only this build JVM.
$encoding = if ($IsWindows) { [Text.Encoding]::Default.CodePage } else { 65001 }
if ($IsWindows) { $encoding = [Globalization.CultureInfo]::CurrentCulture.TextInfo.ANSICodePage }
$fileEncoding = if ($encoding -eq 936) { 'GBK' } else { 'UTF-8' }
$jvm = "-Xmx3G -Dfile.encoding=$fileEncoding -Dsun.stdout.encoding=UTF-8 -Dsun.stderr.encoding=UTF-8"
$buildArgs = @(
    "-Dfile.encoding=$fileEncoding",
    '-Dsun.stdout.encoding=UTF-8', '-Dsun.stderr.encoding=UTF-8',
    '-classpath', (Join-Path $PSScriptRoot 'gradle/wrapper/gradle-wrapper.jar'),
    'org.gradle.wrapper.GradleWrapperMain',
    '-p', $PSScriptRoot, '--no-daemon', '--console=plain',
    "-Dorg.gradle.jvmargs=$jvm",
    "-Porg.gradle.java.installations.paths=$JavaHome",
    "-PdotnetExecutable=$DotnetExecutable"
)
if ($Offline) { $buildArgs += '--offline' }
& $java @buildArgs @Tasks
exit $LASTEXITCODE
