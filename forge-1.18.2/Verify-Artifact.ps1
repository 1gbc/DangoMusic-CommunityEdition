param(
    [Parameter(Mandatory)]
    [string]$Path
)
$ErrorActionPreference = 'Stop'
Add-Type -AssemblyName System.IO.Compression.FileSystem
$utf8 = [Text.UTF8Encoding]::new($false, $true)
$jar = [IO.Compression.ZipFile]::OpenRead((Resolve-Path -LiteralPath $Path).Path)
$classes = 0
$jsonFiles = 0
try {
    $names = [Collections.Generic.HashSet[string]]::new([StringComparer]::Ordinal)
    foreach ($entry in $jar.Entries) {
        if (!$names.Add($entry.FullName)) { throw "Duplicate entry: $($entry.FullName)" }
        if ($entry.FullName.EndsWith('.class')) {
            if ($entry.FullName -match '^(kotlin|org/joml|javazoom|com/jcraft|com/google/zxing|net/minecraft|org/lwjgl)/') {
                throw "Unrelocated or host class: $($entry.FullName)"
            }
            $stream = $entry.Open()
            $bytes = [IO.MemoryStream]::new()
            try { $stream.CopyTo($bytes); $data = $bytes.ToArray() }
            finally { $stream.Dispose(); $bytes.Dispose() }
            if ($data.Length -lt 8 -or [Convert]::ToHexString($data[0..3]) -ne 'CAFEBABE') {
                throw "Invalid class: $($entry.FullName)"
            }
            $major = [int]$data[6] * 256 + [int]$data[7]
            if ($major -gt 61) { throw "Class requires newer than Java 17: $($entry.FullName)" }
            $constants = [Text.Encoding]::Latin1.GetString($data)
            if ($constants -match 'cpw/mods/fml/|net/neoforged/|org/lwjgl/input/') {
                throw "Incompatible platform reference: $($entry.FullName)"
            }
            $classes++
        } elseif ($entry.FullName.EndsWith('.json')) {
            $reader = [IO.StreamReader]::new($entry.Open(), $utf8, $false)
            try { $text = $reader.ReadToEnd() } finally { $reader.Dispose() }
            if ($text.Contains([char]0xFFFD)) { throw "Replacement character: $($entry.FullName)" }
            $null = ConvertFrom-Json -InputObject $text
            $jsonFiles++
        }
    }
    foreach ($required in @(
        'META-INF/mods.toml',
        'META-INF/LICENSE',
        'META-INF/LICENSE-DangoMusic-GPL-3.0.txt',
        'dangomusicce/forge/DangoMusicForge.class',
        'dangomusicce/shadow/kotlin/Unit.class',
        'dangomusicce/shadow/joml/Matrix4f.class',
        'dangomusicce/shadow/javazoom/jl/decoder/Decoder.class',
        'dangomusicce/shadow/jcraft/jorbis/VorbisFile.class',
        'dangomusicce/shadow/zxing/qrcode/QRCodeWriter.class'
    )) {
        if (!$names.Contains($required)) { throw "Missing runtime entry: $required" }
    }
    foreach ($helper in @(
        @{ Entry = 'apple-player'; Executable = 'DangoApplePlayer'; Licenses = $true },
        @{ Entry = 'bilibili-live'; Executable = 'BilibiliLiveHelper'; Licenses = $false }
    )) {
        $entry = $jar.GetEntry("assets/dangomusicce/$($helper.Entry)/windows-x64.zip")
        if (!$entry) { throw "Missing helper: $($helper.Entry)" }
        $memory = [IO.MemoryStream]::new()
        $stream = $entry.Open()
        try { $stream.CopyTo($memory) } finally { $stream.Dispose() }
        $memory.Position = 0
        $bundle = [IO.Compression.ZipArchive]::new($memory, [IO.Compression.ZipArchiveMode]::Read)
        try {
            foreach ($suffix in @('.exe', '.dll', '.runtimeconfig.json', '.deps.json')) {
                if (!$bundle.GetEntry("$($helper.Executable)$suffix")) {
                    throw "Incomplete $($helper.Entry) helper: $suffix"
                }
            }
            if ($helper.Licenses -and !$bundle.GetEntry('licenses/LICENSE.txt')) {
                throw 'Missing WebView2 SDK license'
            }
        } finally { $bundle.Dispose(); $memory.Dispose() }
    }
    "Artifact verified: $classes classes (Java <= 17), $jsonFiles UTF-8 JSON files, relocated libraries and both helpers."
} finally { $jar.Dispose() }
Get-FileHash -LiteralPath $Path -Algorithm SHA256
