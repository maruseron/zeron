param(
    [switch]$Check,
    [string]$BaseRef = ""
)

$ErrorActionPreference = "Stop"

$root = Split-Path -Parent $PSScriptRoot
$checklistPath = Join-Path $root "documents/developer_guides/java-formatting-checklist.txt"
$header = @(
    "# Java files formatted with Palantir Java Format through Spotless.",
    "# One repository-relative path per line, sorted.",
    "# Run scripts/format-changed.ps1 after editing Java files; it formats changed",
    "# files and adds new ones here. -Check verifies changed files in CI.",
    "# Do not remove entries for files that still exist."
)

$mvn = if ($env:OS -eq "Windows_NT") { "mvnw.cmd" } else { "mvnw" }
$mvnPath = Join-Path $root $mvn
if (-not (Test-Path -LiteralPath $mvnPath)) {
    throw "Maven wrapper not found at $mvnPath."
}

function Invoke-GitLines([string[]]$Arguments) {
    $output = & git -C $root @Arguments
    if ($LASTEXITCODE -ne 0) {
        throw "git $($Arguments -join ' ') failed."
    }
    return @($output | ForEach-Object { $_.Trim() } | Where-Object { $_ })
}

if ($BaseRef -match "^0+$") {
    $BaseRef = ""
}
if ($BaseRef) {
    & git -C $root rev-parse --verify "$BaseRef^{commit}" *> $null
    if ($LASTEXITCODE -ne 0) {
        throw "Base ref '$BaseRef' is not available in this checkout."
    }
}

$changed = if ($BaseRef) {
    Invoke-GitLines @("diff", "--name-only", "--diff-filter=ACMR", "$BaseRef...HEAD", "--", "*.java")
} else {
    @(
        Invoke-GitLines @("diff", "--name-only", "--diff-filter=ACMR", "HEAD", "--", "*.java")
        Invoke-GitLines @("ls-files", "--others", "--exclude-standard", "--", "*.java")
    ) | Sort-Object -Unique
}
$changed = @($changed | Where-Object { $_ } | ForEach-Object { $_.Replace("\", "/") } | Sort-Object -Unique)

function Read-Checklist {
    if (-not (Test-Path -LiteralPath $checklistPath)) {
        return @()
    }
    return @(
        (Get-Content -LiteralPath $checklistPath -Encoding UTF8 |
            ForEach-Object { $_.Trim() } |
            Where-Object { $_ -and -not $_.StartsWith("#") })
    )
}

function Write-Checklist([string[]]$Entries) {
    $sorted = @($Entries | Sort-Object -Unique)
    $lines = @($header) + $sorted
    [System.IO.File]::WriteAllText(
        $checklistPath,
        ($lines -join "`r`n") + "`r`n",
        [System.Text.UTF8Encoding]::new($false)
    )
}

function Test-Exists([string]$RelativePath) {
    return Test-Path -LiteralPath (Join-Path $root $RelativePath) -PathType Leaf
}

function ConvertTo-SpotlessPattern([string]$File) {
    $segments = $File -split "/"
    $escaped = ($segments | ForEach-Object { [regex]::Escape($_) }) -join "[\\/]"
    return ".*[\\/]$escaped$"
}

function Invoke-Spotless([string]$Goal, [string[]]$Files) {
    $previousArgs = $env:MAVEN_ARGS
    try {
        foreach ($file in $Files) {
            $pattern = ConvertTo-SpotlessPattern $file
            $spotlessArg = "-DspotlessFiles=$pattern"
            $env:MAVEN_ARGS = if ($previousArgs) { "$previousArgs $spotlessArg" } else { $spotlessArg }
            & $mvnPath -B -ntp -q $Goal
            if ($LASTEXITCODE -ne 0) {
                exit $LASTEXITCODE
            }
        }
    } finally {
        $env:MAVEN_ARGS = $previousArgs
    }
}

$checklist = @(Read-Checklist)
$existingChecklist = @($checklist | Where-Object { Test-Exists $_ })
$deletedChecklist = @($checklist | Where-Object { -not (Test-Exists $_) })

if ($Check) {
    if ($deletedChecklist.Count -gt 0) {
        throw "Remove deleted files from $checklistPath`: $($deletedChecklist -join ', ')"
    }
    $missing = @($changed | Where-Object { $checklist -notcontains $_ })
    if ($missing.Count -gt 0) {
        throw "Changed Java files are not in the formatting checklist. Run scripts/format-changed.ps1: $($missing -join ', ')"
    }
    if ($changed.Count -gt 0) {
        Invoke-Spotless "spotless:check" $changed
    }
    Write-Host "Formatting checklist and Spotless checks passed for $($changed.Count) changed Java file(s)."
    exit 0
}

if ($changed.Count -gt 0) {
    Invoke-Spotless "spotless:apply" $changed
}
$missing = @($changed | Where-Object { $existingChecklist -notcontains $_ })
$updated = @($existingChecklist + $missing | Sort-Object -Unique)
if ($deletedChecklist.Count -gt 0 -or $updated.Count -ne $checklist.Count) {
    Write-Checklist $updated
}
if ($missing.Count -gt 0) {
    Write-Host "Added to formatting checklist: $($missing -join ', ')"
}
Write-Host "Formatted $($changed.Count) changed Java file(s)."
