param(
    [Parameter(Mandatory)][string]$Java,
    [Parameter(Mandatory)][string]$ServerJar,
    [Parameter(Mandatory)][ValidatePattern('^[a-zA-Z0-9][a-zA-Z0-9.-]+$')][string]$Fixture,
    [Parameter(Mandatory)][ValidateRange(1024, 65535)][int]$Port,
    [string]$Version,
    [ValidateSet('Standard', 'Folia', 'Startup')][string]$Mode = 'Standard',
    [switch]$AcceptedEula,
    [switch]$UpgradeWorld,
    [switch]$RegionProbe,
    [switch]$InstallOnly
)

$ErrorActionPreference = 'Stop'
$repo = (Resolve-Path (Join-Path $PSScriptRoot '..')).Path
$javaPath = (Resolve-Path -LiteralPath $Java).Path
$serverPath = (Resolve-Path -LiteralPath $ServerJar).Path
if (!$Version) {
    $build = Get-Content -Raw -LiteralPath (Join-Path $repo 'build.gradle.kts')
    $Version = [regex]::Match($build, '(?m)^version = "([^"]+)"').Groups[1].Value
}
if ($Version -notmatch '^\d+\.\d+\.\d+\.\d+(?:-beta\d+)?$') { throw 'Invalid LandWard version.' }
if (!$AcceptedEula) { throw 'Pass -AcceptedEula after accepting the Minecraft server EULA.' }
$pluginJar = Join-Path $repo "build/libs/LandWard-$Version.jar"
if (!(Test-Path -LiteralPath $pluginJar)) { throw "Build LandWard $Version first with shadowJar." }

$directory = New-Item -ItemType Directory -Force -Path (Join-Path $repo "build/compatibility-tests/$Fixture")
if (netstat.exe -ano -p tcp | Select-String ":$Port\s+\S+:0\s+LISTENING\s") {
    throw "Port $Port already has a listener."
}
$plugins = New-Item -ItemType Directory -Force -Path (Join-Path $directory.FullName 'plugins')
$properties = Join-Path $directory.FullName 'server.properties'
if (Test-Path -LiteralPath $properties) {
    if (!(Select-String -Quiet -LiteralPath $properties '^server-ip=127\.0\.0\.1$') -or
        !(Select-String -Quiet -LiteralPath $properties "^server-port=$Port$") -or
        (Select-String -Quiet -LiteralPath $properties '^enable-rcon=true$')) {
        throw 'Existing fixture does not match the requested local server settings.'
    }
} else {
    @('server-ip=127.0.0.1', "server-port=$Port", 'online-mode=false', 'enable-rcon=false',
        'enable-query=false', 'view-distance=4', 'simulation-distance=3', 'level-type=minecraft:flat') |
        Set-Content -LiteralPath $properties -Encoding ascii
}
Set-Content -LiteralPath (Join-Path $directory.FullName 'eula.txt') -Value 'eula=true' -Encoding ascii
Copy-Item -LiteralPath $serverPath -Destination (Join-Path $directory.FullName 'server.jar') -Force
Copy-Item -LiteralPath $pluginJar -Destination (Join-Path $plugins.FullName 'LandWard.jar') -Force
if ($InstallOnly) { $directory.FullName; return }

$probes = switch ($Mode) {
    'Standard' {
        Copy-Item -LiteralPath (Join-Path $repo 'build/fixtures/feature-probe/LandWardFeatureProbe.jar') -Destination $plugins.FullName -Force
        [ordered]@{'featureprobe'='FEATURE'; 'featureprobe map'='MAP'; 'featureprobe locks'='LOCKS';
            'featureprobe nativelocks'='NATIVELOCKS'; 'featureprobe languages'='LANGUAGES'}
    }
    'Folia' {
        Copy-Item -LiteralPath (Join-Path $repo 'build/fixtures/folia-probe/LandWardFoliaProbe.jar') -Destination $plugins.FullName -Force
        [ordered]@{'foliaprobe'='FOLIA'}
    }
    'Startup' { [ordered]@{} }
}
if ($Mode -eq 'Standard' -and $RegionProbe) {
    Copy-Item -LiteralPath (Join-Path $repo 'build/fixtures/folia-probe/LandWardFoliaProbe.jar') -Destination $plugins.FullName -Force
    $probes.Add('foliaprobe', 'FOLIA')
}

$info = [Diagnostics.ProcessStartInfo]::new($javaPath)
$info.WorkingDirectory = $directory.FullName
$info.UseShellExecute = $false
$info.CreateNoWindow = $true
$info.RedirectStandardInput = $true
$info.RedirectStandardOutput = $true
$info.RedirectStandardError = $true
foreach ($arg in @('--enable-native-access=ALL-UNNAMED', '-Dterminal.jline=false', '-Dterminal.ansi=false',
        '-Xms256m', '-Xmx1g', '-jar', 'server.jar', '--nogui')) { $info.ArgumentList.Add($arg) }
if ($UpgradeWorld) { $info.ArgumentList.Add('--forceUpgrade') }
$log = Join-Path $directory.FullName 'logs/latest.log'
$started = [DateTime]::UtcNow
$process = [Diagnostics.Process]::Start($info)
$stdout = $process.StandardOutput.ReadToEndAsync()
$stderr = $process.StandardError.ReadToEndAsync()
function Wait-ForMarker([string]$Pattern, [int]$Seconds) {
    $deadline = [DateTime]::UtcNow.AddSeconds($Seconds)
    while (!$process.HasExited -and [DateTime]::UtcNow -lt $deadline) {
        Start-Sleep -Milliseconds 500
        if (!(Test-Path -LiteralPath $log) -or (Get-Item -LiteralPath $log).LastWriteTimeUtc -lt $started) { continue }
        $stream = [IO.File]::Open($log, 'Open', 'Read', 'ReadWrite')
        $reader = [IO.StreamReader]::new($stream)
        try { $lines = $reader.ReadToEnd() } finally { $reader.Dispose() }
        if ($lines -match 'PROBE-FAIL') { throw "Probe failed. See $log." }
        $match = $lines -split '\r?\n' | Select-String -Pattern $Pattern | Select-Object -Last 1
        if ($match) { return $match.Line }
    }
    throw "Missing $Pattern. See $log and the captured console."
}
try {
    Wait-ForMarker 'Done \(' 180
    Wait-ForMarker "Enabling LandWard v$([regex]::Escape($Version))" 15
    Wait-ForMarker 'LandWard has been enabled' 15
    foreach ($command in $probes.Keys) {
        $process.StandardInput.WriteLine($command)
        $process.StandardInput.Flush()
        Wait-ForMarker "$($probes[$command])-PROBE-PASS" 90
    }
} finally {
    if (!$process.HasExited) { $process.StandardInput.WriteLine('stop'); $process.StandardInput.Flush() }
    if (!$process.WaitForExit(30000)) { $process.Kill($true); $process.WaitForExit() }
    [IO.File]::WriteAllText((Join-Path $directory.FullName 'compatibility-console.log'), "$($stdout.Result)`n$($stderr.Result)")
}
if ($process.ExitCode -ne 0) { throw "Server exited with code $($process.ExitCode)." }
