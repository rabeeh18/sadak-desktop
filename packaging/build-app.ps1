# Builds the desktop app into dist\Sadak and puts a "Sadak" shortcut on the Desktop and in dist.
# Run from the project folder:  powershell -ExecutionPolicy Bypass -File packaging\build-app.ps1
#
# The shortcut starts the app with the installed JDK's javaw.exe (a signed Microsoft binary), which runs on
# machines whose Device Guard / Smart App Control policy blocks unsigned .exe files such as jpackage launchers.
$ErrorActionPreference = 'Stop'
Set-Location (Split-Path $PSScriptRoot -Parent)

& .\mvnw.cmd -q -B clean package -DskipTests
if ($LASTEXITCODE -ne 0) { throw 'Maven build failed' }

$dist = Join-Path (Get-Location) 'dist\Sadak'
if (Test-Path $dist) { Remove-Item -Recurse -Force $dist }
New-Item -ItemType Directory -Force $dist | Out-Null
Copy-Item -Recurse target\app\* $dist
Copy-Item packaging\sadak.ico $dist

$javaw = Join-Path (Split-Path (Get-Command java).Source -Parent) 'javaw.exe'
$jar = (Get-ChildItem "$dist\sadak-desktop-*.jar" | Select-Object -First 1).FullName

function New-Shortcut([string] $path) {
    $shell = New-Object -ComObject WScript.Shell
    $lnk = $shell.CreateShortcut($path)
    $lnk.TargetPath = $javaw
    $lnk.Arguments = "-Xmx1g -Dfile.encoding=UTF-8 -jar `"$jar`""
    $lnk.WorkingDirectory = $dist
    $lnk.IconLocation = "$dist\sadak.ico"
    $lnk.Description = 'Sadak fleet operations control tower'
    $lnk.Save()
}

New-Shortcut (Join-Path $dist 'Sadak.lnk')
New-Shortcut (Join-Path ([Environment]::GetFolderPath('Desktop')) 'Sadak.lnk')
Write-Host "Built $dist; shortcut 'Sadak' is on the Desktop."
