# signin-cancel-windows.ps1 without UI Automation: the same three rounds with mouse clicks at the
# places that script logs (1024x768 runner screen) and Win32 window calls only. UI Automation
# switches on accessibility in WebView2, which most users never have on, so a crash seen only
# there would be the test's doing.
# -Mini: the mini player instead. -Minimized: close it while the main window is minimized (Windows
# hides the sign-in window with it), then bring the main window back.
param([Parameter(Mandatory)] [string] $Exe, [switch] $Mini, [switch] $Minimized)
$ErrorActionPreference = 'Stop'
Add-Type -AssemblyName System.Windows.Forms, System.Drawing
Add-Type -Namespace Native -Name W -MemberDefinition @'
[DllImport("user32.dll", CharSet = CharSet.Unicode)] public static extern System.IntPtr FindWindowW(string c, string t);
[DllImport("user32.dll")] public static extern bool IsWindowVisible(System.IntPtr h);
public struct R { public int L, T, Rt, B; }
[DllImport("user32.dll")] public static extern bool GetWindowRect(System.IntPtr h, out R r);
[DllImport("user32.dll")] public static extern bool PostMessageW(System.IntPtr h, uint m, System.IntPtr w, System.IntPtr l);
[DllImport("user32.dll")] public static extern bool ShowWindow(System.IntPtr h, int c);
[DllImport("user32.dll")] public static extern bool SetCursorPos(int x, int y);
[DllImport("user32.dll")] public static extern void mouse_event(uint f, uint x, uint y, uint d, System.UIntPtr e);
'@
function Click($x, $y) { [Native.W]::SetCursorPos($x, $y) | Out-Null; Start-Sleep -Milliseconds 200; [Native.W]::mouse_event(2, 0, 0, 0, [UIntPtr]::Zero); Start-Sleep -Milliseconds 60; [Native.W]::mouse_event(4, 0, 0, 0, [UIntPtr]::Zero) }
function LogShot($n) {
  $b = [System.Windows.Forms.Screen]::PrimaryScreen.Bounds; $full = New-Object System.Drawing.Bitmap $b.Width, $b.Height
  [System.Drawing.Graphics]::FromImage($full).CopyFromScreen($b.Location, [System.Drawing.Point]::Empty, $b.Size)
  $small = New-Object System.Drawing.Bitmap $full, 640, 480; $m = New-Object System.IO.MemoryStream
  $small.Save($m, [System.Drawing.Imaging.ImageFormat]::Jpeg); Write-Host "SHOT $n $([Convert]::ToBase64String($m.ToArray()))"
}
# The player bar has no mini player button in a window as narrow as the runner's screen.
if ($Mini) { Set-DisplayResolution -Width 1920 -Height 1080 -Force; Start-Sleep 3 }
$p = Start-Process $Exe -PassThru
for ($i = 0; $i -lt 40 -and [Native.W]::FindWindowW([NullString]::Value, 'Spotless') -eq [IntPtr]::Zero; $i++) { Start-Sleep 2 }
Start-Sleep 10
for ($i = 0; $i -lt 3; $i++) { Click 512 548; Start-Sleep 2 }   # "Not now" in the Spotify dialog
for ($i = 0; $i -lt 5; $i++) { Click 512 531; Start-Sleep 3 }   # "Not now" in the iPhone dialog, which can come late and sits higher
if ($Mini) {
  $r = New-Object Native.W+R; $main = [Native.W]::FindWindowW([NullString]::Value, 'Spotless'); [Native.W]::GetWindowRect($main, [ref] $r) | Out-Null
  Write-Host "main window $($r.L),$($r.T),$($r.Rt),$($r.B)"; LogShot 'main'
} else { [System.Windows.Forms.SendKeys]::SendWait('^,'); Start-Sleep 4 }
$c = Get-CimInstance Win32_Process -Filter "Name='msedgewebview2.exe'" | Where-Object { $_.CommandLine -notmatch '--type=' } | Select-Object -First 1
$browser = Get-Process -Id $c.ProcessId; $null = $browser.Handle
$title = if ($Mini) { 'Spotless Mini Player' } else { 'Sign in to YouTube Music · Spotless' }
$rounds = 0
for ($round = 1; $round -le 3; $round++) {
  if ($Mini) { Click ($r.Rt - 60) ($r.B - 49) } else { Click 647 519 }   # Settings' "Sign in"
  $login = [IntPtr]::Zero
  for ($i = 0; $i -lt 30 -and $login -eq [IntPtr]::Zero; $i++) { Start-Sleep 1; $login = [Native.W]::FindWindowW([NullString]::Value, $title)
    if (-not [Native.W]::IsWindowVisible($login)) { $login = [IntPtr]::Zero } }   # put away, not open
  if ($login -eq [IntPtr]::Zero) { Write-Host "round ${round}: no window called $title"; LogShot "no-window-$round"; break }
  Start-Sleep 5
  if ($round -eq 1) { LogShot 'open' }
  if ($Minimized) {
    $main = [Native.W]::FindWindowW([NullString]::Value, 'Spotless')
    [Native.W]::ShowWindow($main, 6) | Out-Null; Start-Sleep 2
    Write-Host "round ${round}: main minimized, sign-in window visible: $([Native.W]::IsWindowVisible($login))"
  }
  [Native.W]::PostMessageW($login, 0x10, [IntPtr]::Zero, [IntPtr]::Zero) | Out-Null   # WM_CLOSE, what ✕ sends
  if ($Minimized) { Start-Sleep 3; [Native.W]::ShowWindow($main, 9) | Out-Null }
  Start-Sleep 9
  if ([Native.W]::IsWindowVisible($login)) { Write-Host "round ${round}: the window is still there"; LogShot 'still-there'; break }
  if ($browser.HasExited) { Write-Host ("round $round browser ENDED at $($browser.ExitTime.ToString('HH:mm:ss.fff')) code 0x{0:X}" -f $browser.ExitCode); LogShot 'ended'; break }
  Write-Host "round $round browser running"
  $rounds = $round
}
Write-Host "mouse only, rounds: $rounds/3  alive: $(-not $p.HasExited)"
Stop-Process -Id $p.Id -Force -ErrorAction SilentlyContinue
if ($rounds -ne 3) { throw 'the app did not survive the window closing' }
