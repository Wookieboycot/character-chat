# Makes the key that proves an update really comes from you. Run it yourself, once, in PowerShell:
#   powershell -ExecutionPolicy Bypass -File checks\make_signing_key.ps1
# The key and its password only go to the private folder and your clipboard. Never share either one.
$ErrorActionPreference = 'Stop'
$private = Join-Path (Split-Path $PSScriptRoot -Parent) 'private'
$file = Join-Path $private 'signing-key.pfx'
$note = Join-Path $private 'signing-password.txt'
New-Item -ItemType Directory -Force $private | Out-Null
if (Test-Path $file) {
    Write-Host 'You already have a key, so this uses it again.'
    $password = (Get-Content $note -Raw).Trim()
} else {
    $random = New-Object byte[] 24
    $maker = [Security.Cryptography.RandomNumberGenerator]::Create(); $maker.GetBytes($random)
    $password = ([Convert]::ToBase64String($random)) -replace '[+/=]', 'x'
    $cert = New-SelfSignedCertificate -Subject 'CN=Wookieboycot' -KeyAlgorithm RSA -KeyLength 4096 -HashAlgorithm SHA256 `
        -KeyExportPolicy Exportable -NotAfter (Get-Date).AddYears(40) -CertStoreLocation Cert:\CurrentUser\My
    Export-PfxCertificate -Cert $cert -FilePath $file -Password (ConvertTo-SecureString $password -AsPlainText -Force) | Out-Null
    Remove-Item "Cert:\CurrentUser\My\$($cert.Thumbprint)" -DeleteKey
    Set-Content $note $password -NoNewline
    Write-Host 'The key is made.'
}
Write-Host ''
Write-Host 'On GitHub, open Settings > Environments > release, and add two environment secrets.'
Set-Clipboard ([Convert]::ToBase64String([IO.File]::ReadAllBytes($file)))
Read-Host '1. Name: SIGNING_KEY. Its value is on your clipboard, so paste it, save, then press Enter here'
Set-Clipboard $password
Read-Host '2. Name: SIGNING_PASSWORD. Its value is on your clipboard, so paste it, save, then press Enter here'
Set-Clipboard ' '
Write-Host "Done. Copy both files in $private to a USB stick or another safe place. If you lose them, the app can't be updated any more."
