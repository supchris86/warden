# Wrist Key: locks the Bitwarden desktop app (Ctrl+L in its window), then locks Windows.
# HASS.Agent runs this as a PowerShell command (WristKeyLock).
Add-Type -AssemblyName System.Windows.Forms
Add-Type @"
using System; using System.Runtime.InteropServices;
public static class WKL {
  [DllImport("user32.dll")] public static extern bool SetForegroundWindow(IntPtr h);
  [DllImport("user32.dll")] public static extern bool LockWorkStation();
}
"@
$p = Get-Process Bitwarden -ErrorAction SilentlyContinue | Where-Object { $_.MainWindowHandle -ne 0 } | Select-Object -First 1
if ($p) {
  [WKL]::SetForegroundWindow($p.MainWindowHandle) | Out-Null
  Start-Sleep -Milliseconds 400
  [System.Windows.Forms.SendKeys]::SendWait('^l')
  Start-Sleep -Milliseconds 400
}
[WKL]::LockWorkStation() | Out-Null
