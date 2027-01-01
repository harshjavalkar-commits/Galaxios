<#
Publishes both apps as a release, and tells SideStore and the watch that there is an update.

  powershell -ExecutionPolicy Bypass -File .\release.ps1 -Notes "What's new"

The version is MARKETING_VERSION in ios\project.yml. Commit and push first: the iPhone app comes from
the GitHub build of the latest commit that changed it. Needs the GitHub command line (gh), signed in.
#>
param([Parameter(Mandatory)][string]$Notes, [string]$Repo = 'sherifrahim/galaxios')

$ErrorActionPreference = 'Stop'
Set-Location $PSScriptRoot
function Stop-IfFailed([string]$What) { if ($LASTEXITCODE -ne 0) { Write-Host $What -ForegroundColor Red; exit 1 } }

$version = (Select-String -Path 'ios\project.yml' -Pattern 'MARKETING_VERSION: "(.+)"').Matches[0].Groups[1].Value
if (git status --porcelain) { Write-Host 'Commit your changes first.' -ForegroundColor Red; exit 1 }

& .\build.ps1
Stop-IfFailed 'The watch app did not build.'

# From any branch: the check below makes sure it has the same iPhone code
$run = gh run list --repo $Repo --workflow ios.yml --status success --limit 1 --json databaseId,headSha | ConvertFrom-Json
if (-not $run) { Write-Host 'No iPhone build on GitHub has succeeded (yet).' -ForegroundColor Red; exit 1 }
git diff --quiet $run.headSha HEAD -- ios
Stop-IfFailed 'The iPhone app changed after its last build. Push, and wait for the new one.'
$folder = Join-Path $env:TEMP "galaxios-$version"
Remove-Item $folder -Recurse -Force -ErrorAction SilentlyContinue
gh run download $run.databaseId --repo $Repo --name Galaxios-ipa --dir $folder
Stop-IfFailed 'The iPhone app could not be downloaded.'
Copy-Item "$folder\Galaxios.ipa" Galaxios.ipa -Force

# What SideStore reads to offer the update on the iPhone
$source = Get-Content apps.json -Raw -Encoding UTF8 | ConvertFrom-Json
$entry = [ordered]@{
    version = $version; buildVersion = '1'; date = (Get-Date -Format 'yyyy-MM-dd'); localizedDescription = $Notes
    downloadURL = "https://github.com/$Repo/releases/download/v$version/Galaxios.ipa"
    size = (Get-Item Galaxios.ipa).Length; minOSVersion = '17.0'
}
$source.apps[0].versions = @([pscustomobject]$entry) + @($source.apps[0].versions | Where-Object { $_.version -ne $version })
[IO.File]::WriteAllText("$PSScriptRoot\apps.json", ($source | ConvertTo-Json -Depth 12) + "`n")

# The files first, so nobody is offered an update that isn't there yet
# From a file: Windows PowerShell passes quotes inside an argument to gh wrongly
$notesFile = Join-Path $env:TEMP "galaxios-$version-notes.md"
[IO.File]::WriteAllText($notesFile, $Notes)
gh release create "v$version" Galaxios.apk Galaxios.ipa --repo $Repo --title "Galaxios $version" --notes-file $notesFile
Stop-IfFailed 'The release could not be made.'
git add apps.json
git commit -m "Offer Galaxios $version"
# Quietly: Windows PowerShell takes git's progress messages for errors
git push --quiet
Stop-IfFailed 'The release is there, but apps.json was not pushed.'
Write-Host "`nGalaxios $version is out." -ForegroundColor Green
