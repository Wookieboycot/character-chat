# Walks through the last steps before the first release. Nothing here is sent to Claude.
param([switch]$Test)
$ErrorActionPreference = 'Stop'
$root = Split-Path $PSScriptRoot -Parent
Set-Location $root
function Step($n, $text) { Write-Host ''; Write-Host "Step $n of 5: $text" -ForegroundColor Cyan }
function Open($url) { if ($Test) { Write-Host "(would open $url)" } else { Start-Process $url } }
function Stop-Here($why) { Write-Host ''; Write-Host $why -ForegroundColor Yellow; Read-Host 'Press Enter to close'; exit 1 }
$repo = 'https://github.com/Wookieboycot/character-chat'

Step 1 'Getting the newest version of the project'
if (-not $Test) {
    git pull --ff-only
    if ($LASTEXITCODE -ne 0) { Stop-Here 'The project could not be updated. Copy the message above to Claude.' }
}

Step 2 'Your private word list'
Write-Host 'Add your name, email, workplace and city, one on each line. Then save and close the window.'
if (-not $Test) { Start-Process notepad.exe -ArgumentList "`"$PSScriptRoot\words.txt`"" -Wait }

Step 3 'Looking for those words in everything that is on GitHub'
$python = @('py', 'python', 'python3') | Where-Object { Get-Command $_ -ErrorAction SilentlyContinue } | Select-Object -First 1
if (-not $python) { Stop-Here 'Python is needed for this. Install it from the Microsoft Store (search for Python 3), then start this again.' }
& $python checks\private_scan.py
if ($LASTEXITCODE -ne 0) { Stop-Here 'It found something, the list is empty, or Python is missing. Nothing was changed. Tell Claude what it says above. The words themselves are not shown.' }

Step 4 'The approval step on GitHub'
Write-Host 'A page opens. Type  release  as the name and press Configure environment.'
Write-Host 'Then tick Required reviewers, pick yourself, and press Save protection rules.'
Open "$repo/settings/environments/new"
Read-Host 'Press Enter when that is saved. Keep the page open'

Step 5 'The signing key'
Write-Host 'On the same page, under Environment secrets, press Add environment secret twice, as shown below.'
& "$root\checks\make_signing_key.ps1"

Write-Host ''
Write-Host 'All done. Tell Claude: the key is in' -ForegroundColor Green
Read-Host 'Press Enter to close'
