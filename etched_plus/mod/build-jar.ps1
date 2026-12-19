$ErrorActionPreference = 'Stop'
$projectDir = $PSScriptRoot
$addonDir = Split-Path -Parent $projectDir
$moduleDir = Split-Path -Parent $addonDir
$env:JAVA_HOME = 'C:\Program Files\Zulu\zulu-17'
$env:GRADLE_USER_HOME = Join-Path $moduleDir '.gradle-home'
$env:PATH = (Join-Path $env:JAVA_HOME 'bin') + ';' + $env:PATH

Push-Location $projectDir
try {
    & .\gradlew.bat --offline --no-daemon clean build
    if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }
}
finally { Pop-Location }

$dist = Join-Path $addonDir 'dist'
New-Item -ItemType Directory -Force $dist | Out-Null
$jar = Get-ChildItem (Join-Path $projectDir 'build\libs') -Filter 'etched_plus-*.jar' | Where-Object { $_.Name -notlike '*-unobfuscated*' } | Select-Object -First 1
if (-not $jar) { throw "gradle produced no jar in build\libs" }

# the jar must really carry the code (merge-source-sets=true once shipped a resources-only jar)
Add-Type -AssemblyName System.IO.Compression.FileSystem
$zip = [System.IO.Compression.ZipFile]::OpenRead($jar.FullName)
try {
    $names = @($zip.Entries | ForEach-Object { $_.FullName })
} finally { $zip.Dispose() }
$classes = @($names | Where-Object { $_ -like '*.class' })
$required = @('com/chenjin/etchedplus/EtchedPlus.class', 'META-INF/mods.toml', 'etched_plus.mixins.json', 'etched_plus.refmap.json', 'com/chenjin/etchedplus/shadow/jaad/aac/Decoder.class', 'com/chenjin/etchedplus/shadow/concentus/OpusDecoder.class')
$missing = @($required | Where-Object { $names -notcontains $_ })
if ($classes.Count -eq 0 -or $missing.Count -gt 0) {
    throw "jar is incomplete: $($classes.Count) classes; missing: $($missing -join ', ')"
}
Write-Host "== jar check: $($classes.Count) classes"

Copy-Item $jar.FullName $dist -Force
Write-Host "== jar: $(Join-Path $dist $jar.Name)"

if ($env:ETCHED_PLUS_SKIP_DEPLOY -eq '1') { Write-Host '== deployment skipped'; exit 0 }

# Verify staging before removing an older Etched Plus build.
# Override with ETCHED_PLUS_PRISM_MODS; defaults to the Prism instance 1.20.1(7).
$prismMods = if ($env:ETCHED_PLUS_PRISM_MODS) { $env:ETCHED_PLUS_PRISM_MODS } else { Join-Path $env:APPDATA 'PrismLauncher\instances\1.20.1(7)\.minecraft\mods' }
if (-not (Test-Path -LiteralPath $prismMods)) { Write-Host "== deployment skipped (mods folder not found: $prismMods)"; exit 0 }
try {
    $staged = Join-Path $prismMods ("etched_plus-" + [Guid]::NewGuid().ToString('N') + ".tmp")
    Copy-Item -LiteralPath (Join-Path $dist $jar.Name) -Destination $staged
    if ((Get-FileHash -LiteralPath $staged).Hash -ne (Get-FileHash -LiteralPath $jar.FullName).Hash) {
        throw "staged copy hash mismatch"
    }
    Get-ChildItem -LiteralPath $prismMods -File -Filter 'etched_plus-*.jar' |
        Where-Object { $_.Name -like 'etched_plus-*.jar' } |
        ForEach-Object { Remove-Item -LiteralPath $_.FullName -Force }
    Rename-Item -LiteralPath $staged -NewName $jar.Name
}
catch { throw "cannot update Prism mods (is the game running?): $_" }
Write-Host "== deployed: $(Join-Path $prismMods $jar.Name)"


