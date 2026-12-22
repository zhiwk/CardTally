param(
    [Parameter(Mandatory = $true)]
    [string]$ApkPath,
    [switch]$Capture,
    [string]$SourcePath = '',
    [string]$OutputPath = '',
    [string]$AaptPath = ''
)

$ErrorActionPreference = 'Stop'

function Resolve-AaptPath([string]$Explicit) {
    if ($Explicit) {
        if (-not (Test-Path -LiteralPath $Explicit -PathType Leaf)) {
            throw "aapt not found: $Explicit"
        }
        return (Resolve-Path -LiteralPath $Explicit).Path
    }
    $candidates = [System.Collections.Generic.List[string]]::new()
    foreach ($sdk in @($env:ANDROID_HOME, $env:ANDROID_SDK_ROOT)) {
        if ($sdk) {
            $buildTools = Join-Path (Join-Path $sdk 'build-tools') '34.0.0'
            $candidates.Add((Join-Path $buildTools 'aapt.exe'))
            $candidates.Add((Join-Path $buildTools 'aapt'))
        }
    }
    $command = Get-Command 'aapt' -ErrorAction SilentlyContinue
    if ($command -and $command.Source) {
        $candidates.Add($command.Source)
    }
    foreach ($candidate in $candidates) {
        if (Test-Path -LiteralPath $candidate -PathType Leaf) {
            return $candidate
        }
    }
    throw 'aapt not found. Set ANDROID_HOME or pass -AaptPath.'
}

function Ensure-ParentDirectory([string]$Path) {
    $parent = Split-Path -Parent $Path
    if ($parent -and -not (Test-Path -LiteralPath $parent)) {
        New-Item -ItemType Directory -Path $parent -Force | Out-Null
    }
}

if (-not (Test-Path -LiteralPath $ApkPath -PathType Leaf)) {
    throw "APK not found: $ApkPath"
}
$apk = (Resolve-Path -LiteralPath $ApkPath).Path
$apkDirectory = Split-Path -Parent $apk
$baseName = [System.IO.Path]::GetFileNameWithoutExtension($apk)
if (-not $SourcePath) {
    $SourcePath = Join-Path $apkDirectory ($baseName + '.build-source.txt')
}
if (-not $OutputPath) {
    $OutputPath = Join-Path $apkDirectory ($baseName + '.build-info.txt')
}
$sha256 = (Get-FileHash -LiteralPath $apk -Algorithm SHA256).Hash.ToLowerInvariant()

if ($Capture) {
    # This is the only branch that reads repository state or current wall-clock time.
    # Run it immediately after a successful build; it writes an explicit source bound
    # to this APK's SHA-256 so later delivery commands never infer from current state.
    $root = Split-Path $PSScriptRoot -Parent
    $commitOutput = @(& git -C $root rev-parse HEAD 2>&1 | ForEach-Object { "$_" })
    if ($LASTEXITCODE -ne 0) {
        throw "Unable to read git commit: $($commitOutput -join [Environment]::NewLine)"
    }
    $commit = ($commitOutput -join '').Trim()
    if ($commit -notmatch '^[0-9a-f]{40,64}$') {
        throw "Unexpected git commit format: $commit"
    }
    $statusOutput = @(& git -C $root status --porcelain=v1 --untracked-files=normal 2>&1 | ForEach-Object { "$_" })
    if ($LASTEXITCODE -ne 0) {
        throw "Unable to read git status: $($statusOutput -join [Environment]::NewLine)"
    }
    $dirty = @($statusOutput | Where-Object { -not [string]::IsNullOrWhiteSpace($_) }).Count -gt 0
    $capturedAt = [DateTime]::UtcNow.ToString('yyyy-MM-ddTHH:mm:ss') + 'Z'
    $sourceLines = @(
        'format=cardtally-build-source-v1',
        "apk_sha256=$sha256",
        "commit=$commit",
        "worktree_dirty=$($dirty.ToString().ToLowerInvariant())",
        "build_time_utc=$capturedAt"
    )
    Ensure-ParentDirectory $SourcePath
    Set-Content -LiteralPath $SourcePath -Value $sourceLines -Encoding UTF8
}

$aapt = Resolve-AaptPath $AaptPath
$aaptOutput = @(& $aapt dump badging $apk 2>&1 | ForEach-Object { "$_" })
if ($LASTEXITCODE -ne 0) {
    throw "aapt dump badging failed: $($aaptOutput -join [Environment]::NewLine)"
}
$packageLine = $aaptOutput | Where-Object { $_ -match '^package:' } | Select-Object -First 1
if (-not $packageLine) {
    throw 'APK package metadata not found.'
}
$match = [regex]::Match($packageLine, "^package: name='([^']+)' versionCode='([0-9]+)' versionName='([^']*)'")
if (-not $match.Success) {
    throw "Unexpected aapt package line: $packageLine"
}
$packageName = $match.Groups[1].Value
$versionCode = $match.Groups[2].Value
$versionName = $match.Groups[3].Value
$debuggable = @($aaptOutput | Where-Object { $_ -match '^application-debuggable' }).Count -gt 0
switch ($packageName) {
    'com.example.cardtally' { $channel = 'dev' }
    'com.example.cardtally.release' { $channel = 'release' }
    'com.example.cardtally.verification' { $channel = 'verification' }
    default { $channel = 'unknown' }
}

$sourceStatus = 'missing'
$commit = 'unknown'
$worktreeDirty = 'unknown'
$buildTime = 'unknown'
if (Test-Path -LiteralPath $SourcePath -PathType Leaf) {
    try {
        $source = @{}
        $rawLines = Get-Content -LiteralPath $SourcePath -Encoding UTF8
        foreach ($rawLine in $rawLines) {
            $line = "$rawLine".Trim()
            if (-not $line) { continue }
            $lineMatch = [regex]::Match($line, '^([a-z_]+)=(.*)$')
            if (-not $lineMatch.Success) { throw 'Invalid source line' }
            $key = $lineMatch.Groups[1].Value
            if ($source.ContainsKey($key)) { throw 'Duplicate source key' }
            $source[$key] = $lineMatch.Groups[2].Value
        }
        $requiredKeys = @('apk_sha256', 'build_time_utc', 'commit', 'format', 'worktree_dirty')
        $validShape = $source.Count -eq $requiredKeys.Count
        foreach ($key in $requiredKeys) {
            if (-not $source.ContainsKey($key)) { $validShape = $false }
        }
        if (-not $validShape -or $source['format'] -ne 'cardtally-build-source-v1') {
            $sourceStatus = 'invalid'
        } elseif ($source['apk_sha256'] -notmatch '^[0-9a-f]{64}$') {
            $sourceStatus = 'invalid'
        } elseif ($source['apk_sha256'] -ne $sha256) {
            $sourceStatus = 'mismatch'
        } elseif ($source['commit'] -notmatch '^[0-9a-f]{40,64}$' -or
                  $source['worktree_dirty'] -notin @('true', 'false') -or
                  $source['build_time_utc'] -notmatch '^\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:\d{2}Z$') {
            $sourceStatus = 'invalid'
        } else {
            $sourceStatus = 'matched'
            $commit = $source['commit']
            $worktreeDirty = $source['worktree_dirty']
            $buildTime = $source['build_time_utc']
        }
    } catch {
        $sourceStatus = 'invalid'
        $commit = 'unknown'
        $worktreeDirty = 'unknown'
        $buildTime = 'unknown'
    }
}
Ensure-ParentDirectory $OutputPath
$lines = @(
    "channel=$channel",
    "application_id=$packageName",
    "version_name=$versionName",
    "version_code=$versionCode",
    "debuggable=$($debuggable.ToString().ToLowerInvariant())",
    "commit=$commit",
    "worktree_dirty=$worktreeDirty",
    "build_time_utc=$buildTime",
    "sha256=$sha256",
    "source=$sourceStatus"
)
Set-Content -LiteralPath $OutputPath -Value $lines -Encoding UTF8
Write-Output $OutputPath
