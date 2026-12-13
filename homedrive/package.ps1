param(
    [Parameter()]
    [ValidatePattern('^\d+(\.\d+){0,2}$')]
    [string]$Version = "1.0.0"
)

$ErrorActionPreference = "Stop"

Set-Location $PSScriptRoot

$buildDirectory = Join-Path $PSScriptRoot "build"
$classesDirectory = Join-Path $buildDirectory "classes"
$inputDirectory = Join-Path $buildDirectory "input"
$distDirectory = Join-Path $PSScriptRoot "dist"
$gsonJar = Join-Path $PSScriptRoot "lib\gson-2.11.0.jar"

if (-not (Test-Path -LiteralPath $gsonJar)) {
    throw "Gson dependency not found: $gsonJar"
}
if (-not (Get-Command candle.exe -ErrorAction SilentlyContinue) -or
    -not (Get-Command light.exe -ErrorAction SilentlyContinue)) {
    throw "WiX Toolset 3 or later is required to build the Windows installer."
}

if (Test-Path -LiteralPath $buildDirectory) {
    Remove-Item -LiteralPath $buildDirectory -Recurse -Force
}
if (Test-Path -LiteralPath $distDirectory) {
    Remove-Item -LiteralPath $distDirectory -Recurse -Force
}

New-Item -ItemType Directory -Path $classesDirectory, $inputDirectory, $distDirectory | Out-Null

$sources = Get-ChildItem -Path (Join-Path $PSScriptRoot "src\frontend") -Filter "*.java"
& javac -encoding UTF-8 -cp $gsonJar -d $classesDirectory $sources.FullName
if ($LASTEXITCODE -ne 0) {
    throw "Java compilation failed."
}

Copy-Item -LiteralPath (Join-Path $PSScriptRoot "src\images") -Destination (Join-Path $classesDirectory "images") -Recurse

Push-Location $classesDirectory
try {
    & jar --extract --file $gsonJar
    if ($LASTEXITCODE -ne 0) {
        throw "Extracting the Gson dependency failed."
    }
}
finally {
    Pop-Location
}

$appJar = Join-Path $inputDirectory "HouseDriver.jar"
& jar --create --file $appJar --main-class frontend.App -C $classesDirectory .
if ($LASTEXITCODE -ne 0) {
    throw "Creating the application JAR failed."
}

& jpackage `
    --type exe `
    --name HouseDriver `
    --app-version $Version `
    --input $inputDirectory `
    --main-jar "HouseDriver.jar" `
    --main-class frontend.App `
    --dest $distDirectory `
    --win-dir-chooser `
    --win-menu `
    --win-menu-group "HouseDriver" `
    --win-shortcut `
    --vendor "HouseDriver"
if ($LASTEXITCODE -ne 0) {
    throw "Creating the Windows installer failed."
}

$generatedInstaller = Get-ChildItem -Path $distDirectory -Filter "HouseDriver-*.exe" | Select-Object -First 1
if ($null -eq $generatedInstaller) {
    throw "The Windows installer was not created in $distDirectory."
}
Move-Item -LiteralPath $generatedInstaller.FullName -Destination (Join-Path $distDirectory "HouseDriver-Setup.exe")
Write-Host "Created $distDirectory\HouseDriver-Setup.exe"
