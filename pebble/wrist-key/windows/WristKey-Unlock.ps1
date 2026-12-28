# Wrist Key: unlocks the Bitwarden desktop app by typing the master password saved by Save-WristKeyPassword.ps1.
# HASS.Agent runs this as a PowerShell command (WristKeyUnlock). It only types when Bitwarden's own window is in
# front, and never when Windows is locked.
Add-Type -AssemblyName System.Windows.Forms
Add-Type -AssemblyName Microsoft.VisualBasic
Add-Type @"
using System; using System.Runtime.InteropServices; using System.Text;
public static class WK {
  [DllImport("user32.dll")] public static extern IntPtr GetForegroundWindow();
  [DllImport("user32.dll")] public static extern int GetWindowText(IntPtr h, StringBuilder s, int n);
  [DllImport("user32.dll")] public static extern bool ShowWindow(IntPtr h, int c);
  [DllImport("user32.dll")] public static extern bool SetForegroundWindow(IntPtr h);
  [DllImport("user32.dll")] public static extern uint GetWindowThreadProcessId(IntPtr h, out uint pid);
  public static uint ForegroundPid() { uint pid; GetWindowThreadProcessId(GetForegroundWindow(), out pid); return pid; }
  public static string Title() { var s = new StringBuilder(256); GetWindowText(GetForegroundWindow(), s, 256); return s.ToString(); }
}
"@

$file = Join-Path $env:LOCALAPPDATA 'WristKey\master.dat'
if (-not (Test-Path $file)) { Write-Error 'Run Save-WristKeyPassword.ps1 first.'; exit 1 }
if (Get-Process LogonUI -ErrorAction SilentlyContinue) { Write-Error 'Windows is locked.'; exit 1 }

# Start Bitwarden if it isn't running, then bring its window to the front.
$p = Get-Process Bitwarden -ErrorAction SilentlyContinue | Where-Object { $_.MainWindowHandle -ne 0 } | Select-Object -First 1
if (-not $p) {
  $exe = Join-Path $env:LOCALAPPDATA 'Programs\Bitwarden\Bitwarden.exe'
  if (Test-Path $exe) { Start-Process $exe } else { Start-Process 'bitwarden://' }
  for ($i = 0; $i -lt 30 -and -not $p; $i++) { Start-Sleep -Milliseconds 500; $p = Get-Process Bitwarden -ErrorAction SilentlyContinue | Where-Object { $_.MainWindowHandle -ne 0 } | Select-Object -First 1 }
  Start-Sleep -Seconds 2
}
if (-not $p) { Write-Error 'Bitwarden did not open.'; exit 1 }
[WK]::ShowWindow($p.MainWindowHandle, 9) | Out-Null   # restore
[WK]::SetForegroundWindow($p.MainWindowHandle) | Out-Null
try { [Microsoft.VisualBasic.Interaction]::AppActivate($p.Id) } catch {}
Start-Sleep -Milliseconds 600

# Type only into Bitwarden.
$front = Get-Process -Id ([WK]::ForegroundPid()) -ErrorAction SilentlyContinue
if (-not $front -or $front.ProcessName -ne 'Bitwarden') {
  Write-Error "Bitwarden isn't in front ($([WK]::Title())); not typing."; exit 1
}

$secure = Get-Content $file | ConvertTo-SecureString
$bstr = [Runtime.InteropServices.Marshal]::SecureStringToBSTR($secure)
try {
  $plain = [Runtime.InteropServices.Marshal]::PtrToStringBSTR($bstr)
  # SendKeys treats + ^ % ~ ( ) { } [ ] as commands: wrap each in braces.
  $keys = [regex]::Replace($plain, '[+^%~(){}\[\]]', { param($m) '{' + $m.Value + '}' })
  [System.Windows.Forms.SendKeys]::SendWait($keys)
  [System.Windows.Forms.SendKeys]::SendWait('{ENTER}')
} finally {
  [Runtime.InteropServices.Marshal]::ZeroFreeBSTR($bstr)
  $plain = $null; $keys = $null
}
