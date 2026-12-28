# Wrist Key: saves your Bitwarden master password for the unlock command, encrypted with Windows DPAPI.
# Only your Windows account on this PC can decrypt it. Run once (and again after changing the master password):
#   powershell -ExecutionPolicy Bypass -File Save-WristKeyPassword.ps1
$dir = Join-Path $env:LOCALAPPDATA 'WristKey'
New-Item -ItemType Directory -Force -Path $dir | Out-Null
$secure = Read-Host -AsSecureString 'Bitwarden master password'
$secure | ConvertFrom-SecureString | Set-Content -Path (Join-Path $dir 'master.dat') -Encoding ASCII
# Only you can read the file.
icacls (Join-Path $dir 'master.dat') /inheritance:r /grant:r "$($env:USERNAME):(R,W)" | Out-Null
Write-Host "Saved to $dir\master.dat (encrypted for $env:USERNAME on $env:COMPUTERNAME)."
