$ErrorActionPreference = "Stop"

$repositoryRoot = (Resolve-Path (Join-Path $PSScriptRoot "..")).Path
$pom = [xml](Get-Content -LiteralPath (Join-Path $repositoryRoot "pom.xml") -Raw)
$projectVersion = $pom.SelectSingleNode("/*[local-name()='project']/*[local-name()='version']").InnerText
$versionsSource = Get-Content -LiteralPath (Join-Path $repositoryRoot "src\main\java\com\maruseron\zeron\domain\ZeronVersions.java") -Raw
$libraryIndexMatch = [regex]::Match(
    $versionsSource, '(?m)^\s*public\s+static\s+final\s+int\s+API_INDEX_SCHEMA_VERSION\s*=\s*(\d+)\s*;')
if (-not $libraryIndexMatch.Success) {
    throw "Could not read the Zeron library-index version."
}
$libraryIndexVersion = $libraryIndexMatch.Groups[1].Value
$standardLibraryMatch = [regex]::Match(
    $versionsSource, '(?m)^\s*public\s+static\s+final\s+int\s+STANDARD_LIBRARY_API_VERSION\s*=\s*(\d+)\s*;')
if (-not $standardLibraryMatch.Success) {
    throw "Could not read the Zeron standard-library API version."
}
$standardLibraryApiVersion = $standardLibraryMatch.Groups[1].Value
$packageName = "zeron-$projectVersion"
$workRoot = Join-Path $repositoryRoot "target\release-work"
$stageRoot = Join-Path $workRoot $packageName
$releaseRoot = Join-Path $repositoryRoot "target\releases"
$archivePath = Join-Path $releaseRoot "$packageName.zip"
$compilerJar = Join-Path $stageRoot "lib\zeron.jar"
$standardLibraryJarName = "zeron-stdlib-index-v$libraryIndexVersion-api-v$standardLibraryApiVersion.jar"
$standardLibraryJar = Join-Path $stageRoot "lib\$standardLibraryJarName"
$testInstallationRoot = Join-Path ([System.IO.Path]::GetTempPath()) "zeron-test-install-$([guid]::NewGuid().ToString('N'))"
$previousPath = $env:Path

Push-Location $repositoryRoot
try {
    $testCompilerJar = Join-Path $testInstallationRoot "lib\zeron.jar"
    $testStandardLibraryJar = Join-Path $testInstallationRoot "lib\$standardLibraryJarName"

    Write-Output "Staging a temporary Zeron installation for the test suite..."
    & mvn -B -DskipTests package
    if ($LASTEXITCODE -ne 0) { throw "Maven bootstrap package failed with exit code $LASTEXITCODE." }

    $bootstrapCompilerJar = Join-Path $repositoryRoot "target\zeron-$projectVersion.jar"
    if (-not (Test-Path -LiteralPath $bootstrapCompilerJar -PathType Leaf)) {
        throw "Expected bootstrap compiler JAR was not produced: $bootstrapCompilerJar"
    }

    Write-Output "Regenerating the shared-metadata reference pages..."
    & java -cp (Join-Path $repositoryRoot "target\classes") `
        com.maruseron.zeron.cli.DocumentationGenerator (Join-Path $repositoryRoot "guide")
    if ($LASTEXITCODE -ne 0) { throw "Reference-page generation failed with exit code $LASTEXITCODE." }
    foreach ($referencePage in @("39-command-reference.md", "40-manifest-reference.md")) {
        $referencePagePath = Join-Path $repositoryRoot "guide\$referencePage"
        if (-not (Test-Path -LiteralPath $referencePagePath -PathType Leaf)) {
            throw "Reference-page generation did not produce guide\$referencePage."
        }
    }

    New-Item -ItemType Directory -Path (Join-Path $testInstallationRoot "bin") -Force | Out-Null
    New-Item -ItemType Directory -Path (Join-Path $testInstallationRoot "lib") -Force | Out-Null
    New-Item -ItemType Directory -Path (Join-Path $testInstallationRoot "share\zeron\errorcode") -Force | Out-Null
    New-Item -ItemType Directory -Path (Join-Path $testInstallationRoot "share\zeron\stdlib") -Force | Out-Null

    Copy-Item -LiteralPath $bootstrapCompilerJar -Destination $testCompilerJar
    Copy-Item -LiteralPath (Join-Path $repositoryRoot "distribution\bin\zeron") `
        -Destination (Join-Path $testInstallationRoot "bin\zeron")
    Copy-Item -LiteralPath (Join-Path $repositoryRoot "distribution\bin\zeron.cmd") `
        -Destination (Join-Path $testInstallationRoot "bin\zeron.cmd")
    Copy-Item -Path (Join-Path $repositoryRoot "src\main\resources\errorcode\*.md") `
        -Destination (Join-Path $testInstallationRoot "share\zeron\errorcode")
    Copy-Item -Path (Join-Path $repositoryRoot "src\main\resources\stdlib\*") `
        -Destination (Join-Path $testInstallationRoot "share\zeron\stdlib") -Recurse

    & java -jar $testCompilerJar --build-stdlib (Join-Path $testInstallationRoot "lib\stdlib") `
        --jar-output $testStandardLibraryJar
    if ($LASTEXITCODE -ne 0) { throw "Test standard-library packaging failed with exit code $LASTEXITCODE." }

    $env:Path = "$(Join-Path $testInstallationRoot 'bin');$previousPath"
    & mvn "-Dzeron.home=$testInstallationRoot" clean package
    if ($LASTEXITCODE -ne 0) { throw "Maven package failed with exit code $LASTEXITCODE." }

    $builtCompilerJar = Join-Path $repositoryRoot "target\zeron-$projectVersion.jar"
    if (-not (Test-Path -LiteralPath $builtCompilerJar -PathType Leaf)) {
        throw "Expected shaded compiler JAR was not produced: $builtCompilerJar"
    }

    $stdlibSuiteManifest = Join-Path $repositoryRoot "stdlib-tests\zeron.toml"
    $stdlibSuiteOutput = & zeron test --manifest $stdlibSuiteManifest stdlib-runtime 2>&1
    if ($LASTEXITCODE -ne 0) {
        $stdlibSuiteReport = $stdlibSuiteOutput -join [Environment]::NewLine
        throw "Packaged compiler failed the standard-library test suite: $stdlibSuiteReport"
    }

    if (Test-Path -LiteralPath $stageRoot) {
        Remove-Item -LiteralPath $stageRoot -Recurse -Force
    }
    if (Test-Path -LiteralPath $archivePath) {
        Remove-Item -LiteralPath $archivePath -Force
    }
    New-Item -ItemType Directory -Path (Join-Path $stageRoot "bin") -Force | Out-Null
    New-Item -ItemType Directory -Path (Join-Path $stageRoot "lib") -Force | Out-Null
    New-Item -ItemType Directory -Path (Join-Path $stageRoot "share\zeron\errorcode") -Force | Out-Null
    New-Item -ItemType Directory -Path (Join-Path $stageRoot "share\zeron\stdlib") -Force | Out-Null

    Copy-Item -LiteralPath $builtCompilerJar -Destination $compilerJar
    Copy-Item -LiteralPath (Join-Path $repositoryRoot "distribution\bin\zeron") `
        -Destination (Join-Path $stageRoot "bin\zeron")
    Copy-Item -LiteralPath (Join-Path $repositoryRoot "distribution\bin\zeron.cmd") `
        -Destination (Join-Path $stageRoot "bin\zeron.cmd")
    Copy-Item -Path (Join-Path $repositoryRoot "src\main\resources\errorcode\*.md") `
        -Destination (Join-Path $stageRoot "share\zeron\errorcode")
    Copy-Item -Path (Join-Path $repositoryRoot "src\main\resources\stdlib\*") `
        -Destination (Join-Path $stageRoot "share\zeron\stdlib") -Recurse
    $expectedSourceCount = (Get-ChildItem -LiteralPath (Join-Path $repositoryRoot "src\main\resources\stdlib") `
        -Filter "*.zn" -File -Recurse | Measure-Object).Count
    $bundledSourceCount = (Get-ChildItem -LiteralPath (Join-Path $stageRoot "share\zeron\stdlib") `
        -Filter "*.zn" -File -Recurse | Measure-Object).Count
    if ($bundledSourceCount -ne $expectedSourceCount) {
        throw "Expected $expectedSourceCount standard-library source files but bundled $bundledSourceCount."
    }

    & java -jar $compilerJar --build-stdlib (Join-Path $stageRoot "lib\stdlib") `
        --jar-output $standardLibraryJar
    if ($LASTEXITCODE -ne 0) { throw "Standard-library packaging failed with exit code $LASTEXITCODE." }

    $launcher = Join-Path $stageRoot "bin\zeron.cmd"
    $explanation = & $launcher explain ZR2014
    if ($LASTEXITCODE -ne 0 -or ($explanation -join "`n") -notmatch "ZR2014: Type mismatch") {
        throw "Packaged compiler failed the diagnostic explanation smoke test."
    }

    $versionOutput = & $launcher version
    if ($LASTEXITCODE -ne 0 -or ($versionOutput -join "`n") -ne "zeron $projectVersion") {
        throw "Packaged compiler reported an unexpected version: $($versionOutput -join "`n")"
    }

    $smokeRoot = Join-Path $stageRoot "smoke"
    $smokeSource = Join-Path $smokeRoot "src\Main.zn"
    New-Item -ItemType Directory -Path (Split-Path -Parent $smokeSource) -Force | Out-Null
    $smokeProgram = @'
fn main(): Unit performs IoFailure = println("zeron-release-smoke-ok");
'@
    [System.IO.File]::WriteAllText($smokeSource, $smokeProgram, (New-Object System.Text.UTF8Encoding($false)))
    $smokeManifest = @"
[project]
entry = "src/Main.zn"
source-roots = ["src"]
output = "output"
"@
    [System.IO.File]::WriteAllText((Join-Path $smokeRoot "zeron.toml"),
        $smokeManifest, (New-Object System.Text.UTF8Encoding($false)))
    $smokeOutput = & $launcher run --manifest (Join-Path $smokeRoot "zeron.toml") 2>&1
    if ($LASTEXITCODE -ne 0 -or ($smokeOutput -join "`n") -notmatch "zeron-release-smoke-ok") {
        throw "Packaged default-standard-library smoke test failed: $($smokeOutput -join "`n")"
    }
    if (Test-Path (Join-Path $smokeRoot "output\zeron\collections\ArrayList.class")) {
        throw "Default build compiled standard-library sources into the program output."
    }

    $sourceSmokeManifest = @"
[project]
entry = "src/Main.zn"
source-roots = ["src"]
output = "output-source"

[platform]
stdlib = "source"
"@
    $sourceSmokeManifestPath = Join-Path $smokeRoot "zeron-source.toml"
    [System.IO.File]::WriteAllText($sourceSmokeManifestPath,
        $sourceSmokeManifest, (New-Object System.Text.UTF8Encoding($false)))
    $sourceSmokeOutput = & $launcher run --manifest $sourceSmokeManifestPath 2>&1
    if ($LASTEXITCODE -ne 0 -or ($sourceSmokeOutput -join "`n") -notmatch "zeron-release-smoke-ok") {
        throw "Packaged bundled-source smoke test failed: $($sourceSmokeOutput -join "`n")"
    }
    Remove-Item -LiteralPath $smokeRoot -Recurse -Force

    New-Item -ItemType Directory -Path $releaseRoot -Force | Out-Null
    Add-Type -AssemblyName System.IO.Compression
    Add-Type -AssemblyName System.IO.Compression.FileSystem
    $archive = [System.IO.Compression.ZipFile]::Open(
        $archivePath, [System.IO.Compression.ZipArchiveMode]::Create)
    try {
        Get-ChildItem -LiteralPath $stageRoot -File -Recurse |
            Sort-Object FullName |
            ForEach-Object {
                $relativePath = $_.FullName.Substring($stageRoot.Length).TrimStart([char[]]@('\', '/')) -replace '\\', '/'
                [System.IO.Compression.ZipFileExtensions]::CreateEntryFromFile(
                    $archive, $_.FullName, "$packageName/$relativePath",
                    [System.IO.Compression.CompressionLevel]::Optimal) | Out-Null
            }
    } finally {
        $archive.Dispose()
    }
    $archiveEntries = [System.IO.Compression.ZipFile]::OpenRead($archivePath)
    try {
        $entryNames = $archiveEntries.Entries.FullName
        foreach ($requiredEntry in @(
                "$packageName/lib/zeron.jar",
                "$packageName/lib/$standardLibraryJarName",
                "$packageName/share/zeron/errorcode/ZR2014.md",
                "$packageName/share/zeron/stdlib/zeron/lang/option.zn",
                "$packageName/bin/zeron",
                "$packageName/bin/zeron.cmd")) {
            if ($entryNames -notcontains $requiredEntry) {
                throw "Release archive is missing $requiredEntry."
            }
        }
    } finally {
        $archiveEntries.Dispose()
    }
    $hash = (Get-FileHash -LiteralPath $archivePath -Algorithm SHA256).Hash.ToLowerInvariant()
    Set-Content -LiteralPath "$archivePath.sha256" -Encoding ascii -Value "$hash  $packageName.zip"

    Write-Output "Release prototype created:"
    Write-Output "  $archivePath"
    Write-Output "  $archivePath.sha256"
} finally {
    Pop-Location
    $env:Path = $previousPath
    if (Test-Path -LiteralPath $testInstallationRoot) {
        Remove-Item -LiteralPath $testInstallationRoot -Recurse -Force -ErrorAction SilentlyContinue
    }
}
