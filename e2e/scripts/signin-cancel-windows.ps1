# The YouTube sign-in window on Windows, opened and closed the way a user does, with no WebDriver
# or DevTools port anywhere near the app: Settings › Sign in, then the window's own ✕. Afterwards
# the app must be whole: still running, the main page still answering UI Automation, and no
# WebView2 errors in its log.
param([Parameter(Mandatory)] [string] $Exe, [string] $Out = "$env:RUNNER_TEMP\e2e-out")
$ErrorActionPreference = 'Stop'
Add-Type -AssemblyName UIAutomationClient, UIAutomationTypes, System.Windows.Forms, System.Drawing
New-Item -ItemType Directory -Force "$Out\shots" | Out-Null
$A = [System.Windows.Automation.AutomationElement]
$Scope = [System.Windows.Automation.TreeScope]
# What the page offered when a step found nothing to press.
function Seen($w) { if (-not $w) { return 'no main window' }; ((Buttons $w) | ForEach-Object { $_.Current.Name } | Where-Object { $_ } | Select-Object -Unique) -join ' | ' }
function Shot($n) { $b = [System.Windows.Forms.Screen]::PrimaryScreen.Bounds; $bmp = New-Object System.Drawing.Bitmap $b.Width, $b.Height; [System.Drawing.Graphics]::FromImage($bmp).CopyFromScreen($b.Location, [System.Drawing.Point]::Empty, $b.Size); $bmp.Save("$Out\shots\$n.png") }
# The screen as a small JPEG in the log, for runs whose artifacts are out of reach.
function LogShot($n) {
  $b = [System.Windows.Forms.Screen]::PrimaryScreen.Bounds; $full = New-Object System.Drawing.Bitmap $b.Width, $b.Height
  [System.Drawing.Graphics]::FromImage($full).CopyFromScreen($b.Location, [System.Drawing.Point]::Empty, $b.Size)
  $small = New-Object System.Drawing.Bitmap $full, 800, ([int](800 * $b.Height / $b.Width)); $m = New-Object System.IO.MemoryStream
  $small.Save($m, [System.Drawing.Imaging.ImageFormat]::Jpeg)
  Write-Host "SHOT $n $([Convert]::ToBase64String($m.ToArray()))"
}
Add-Type -Namespace Native -Name User32 -MemberDefinition @'
[DllImport("user32.dll")] public static extern bool IsIconic(System.IntPtr h);
[DllImport("user32.dll")] public static extern bool IsWindowVisible(System.IntPtr h);
[DllImport("user32.dll")] public static extern bool ShowWindow(System.IntPtr h, int c);
[DllImport("user32.dll")] public static extern bool SetWindowPos(System.IntPtr h, System.IntPtr after, int x, int y, int w, int ht, uint flags);
'@
# The app's window and every process of its web view, by role.
function Webviews($n) {
  $h = [IntPtr](Win 'Spotless').Current.NativeWindowHandle
  Write-Host "$n window: visible=$([Native.User32]::IsWindowVisible($h)) minimized=$([Native.User32]::IsIconic($h)) rect=$((Win 'Spotless').Current.BoundingRectangle)"
  $all = @(Get-CimInstance Win32_Process -Filter "Name='msedgewebview2.exe'")
  Write-Host "$n webview2 processes: $($all.Count): $(($all | ForEach-Object { $t = if ($_.CommandLine -match '--type=([\w-]+)') { $Matches[1] } else { 'browser' }; "$($_.ProcessId)<$($_.ParentProcessId)=$t@$($_.CreationDate.ToString('HH:mm:ss'))" }) -join ' ')"
}
# When, and with what code, the web view's browser process ends. Holding its handle keeps the code.
$script:Browser = $null
function WatchBrowser {
  $c = Get-CimInstance Win32_Process -Filter "Name='msedgewebview2.exe'" | Where-Object { $_.CommandLine -notmatch '--type=' } | Select-Object -First 1
  if ($c) { $script:Browser = Get-Process -Id $c.ProcessId; $null = $script:Browser.Handle; Write-Host "browser $($c.ProcessId): $($c.CommandLine)" }
}
function BrowserEnd($n) {
  $b = $script:Browser; if (-not $b) { return }
  if ($b.HasExited) { Write-Host "$n browser ENDED at $($b.ExitTime.ToString('HH:mm:ss.fff')) code 0x$('{0:X}' -f $b.ExitCode)" } else { Write-Host "$n browser running at $((Get-Date).ToString('HH:mm:ss.fff'))" }
}
function Why {
  Get-ChildItem "$env:LOCALAPPDATA\app.spotless.desktop\EBWebView\Crashpad" -Recurse -File -ErrorAction SilentlyContinue | ForEach-Object { Write-Host "crashpad: $($_.Name) $($_.Length) $($_.LastWriteTime.ToString('HH:mm:ss'))" }
  # The stack of the crash, with Microsoft's public symbols.
  $cdb = 'C:\Program Files (x86)\Windows Kits\10\Debuggers\x64\cdb.exe'
  $dmp = Get-ChildItem "$env:LOCALAPPDATA\app.spotless.desktop\EBWebView\Crashpad" -Recurse -Filter *.dmp -ErrorAction SilentlyContinue | Select-Object -First 1
  Write-Host "cdb: $(Test-Path $cdb) dump: $($dmp.FullName)"
  if ($dmp -and (Test-Path $cdb)) {
    $job = Start-Job { param($c, $d) & $c -z $d -y 'srv*C:\sym*https://msdl.microsoft.com/download/symbols' -c '.lines -d; .ecxr; r; kc 60; !analyze -v; q' 2>&1 } -ArgumentList $cdb, $dmp.FullName
    Wait-Job $job -Timeout 540 | Out-Null
    Receive-Job $job | Select-Object -First 220 | ForEach-Object { Write-Host "cdb> $_" }
  }
  return
  foreach ($l in 'Application', 'System') { Get-WinEvent -FilterHashtable @{ LogName = $l; StartTime = (Get-Date).AddMinutes(-3) } -ErrorAction SilentlyContinue | Select-Object -First 25 | ForEach-Object { $t = "$($_.Message)" -replace '\s+', ' '; Write-Host "event $l $($_.TimeCreated.ToString('HH:mm:ss')) $($_.ProviderName) $($_.Id) $($t.Substring(0, [Math]::Min(200, $t.Length)))" } }
  Get-CimInstance Win32_Process | Where-Object { $_.CreationDate -gt (Get-Date).AddMinutes(-3) } | ForEach-Object { Write-Host "started $($_.CreationDate.ToString('HH:mm:ss')) $($_.Name)" }
}
# No button found: is the page gone, or only what UI Automation sees of it?
function Diagnose($p) {
  Webviews 'stuck'
  $h = [IntPtr](Win 'Spotless').Current.NativeWindowHandle
  [Native.User32]::ShowWindow($h, 9) | Out-Null   # restore, then on top of the runner's console
  [Native.User32]::SetWindowPos($h, [IntPtr](-1), 0, 0, 0, 0, 0x43) | Out-Null
  Start-Sleep 3; LogShot 'on-top'
  for ($i = 0; $i -lt 3; $i++) { Write-Host "on top after $($i*5) s: $((Buttons (Win 'Spotless')).Count) buttons"; Start-Sleep 5 }
  Webviews 'on-top'
  Get-WinEvent -FilterHashtable @{ LogName = 'Application'; StartTime = (Get-Date).AddMinutes(-5) } -ErrorAction SilentlyContinue | Where-Object { $_.ProviderName -match 'Error|Edge|Hang' } | Select-Object -First 4 | ForEach-Object { Write-Host "event: $($_.TimeCreated) $($_.ProviderName) $(($_.Message -replace '\s+', ' ').Substring(0, [Math]::Min(300, $_.Message.Length / 2)))" }
}
function Win($name) { $A::RootElement.FindFirst($Scope::Children, (New-Object System.Windows.Automation.PropertyCondition($A::NameProperty, $name))) }
function Buttons($w) { $w.FindAll($Scope::Descendants, (New-Object System.Windows.Automation.PropertyCondition($A::ControlTypeProperty, [System.Windows.Automation.ControlType]::Button))) }
function PressAny($w, $name) { $e = $w.FindFirst($Scope::Descendants, (New-Object System.Windows.Automation.PropertyCondition($A::NameProperty, $name))); if ($e) { try { $e.GetCurrentPattern([System.Windows.Automation.InvokePattern]::Pattern).Invoke(); return $true } catch { try { $e.GetCurrentPattern([System.Windows.Automation.SelectionItemPattern]::Pattern).Select(); return $true } catch {} } }; return $false }
function Press($w, $name) { foreach ($b in Buttons $w) { if ($b.Current.Name -eq $name) { $b.GetCurrentPattern([System.Windows.Automation.InvokePattern]::Pattern).Invoke(); return $true } }; return $false }

$p = Start-Process $Exe -PassThru
$main = $null
for ($i = 0; $i -lt 40 -and -not $main; $i++) { Start-Sleep 2; $main = Win 'Spotless' }
if (-not $main) { throw 'main window never appeared' }
Start-Sleep 8
for ($i = 0; $i -lt 3; $i++) { Press $main 'Not now' | Out-Null; Start-Sleep 1 }
[System.Windows.Forms.SendKeys]::SendWait('^,')   # Settings
Start-Sleep 4
$rounds = 0
for ($round = 1; $round -le 3; $round++) {
  # Each round finds Settings' "Sign in" anew: the main page has to be alive and answering.
  $main = Win 'Spotless'
  $ok = $false
  for ($i = 0; $i -lt 15 -and -not $ok; $i++) { $ok = Press $main 'Sign in'; if (-not $ok) { Start-Sleep 1 } }
  if (-not $ok -and $round -eq 1) {
    Press $main 'Account and settings' | Out-Null; Start-Sleep 1
    PressAny $A::RootElement 'Settings' | Out-Null; Start-Sleep 3
    for ($i = 0; $i -lt 10 -and -not $ok; $i++) { $ok = Press $main 'Sign in'; if (-not $ok) { Start-Sleep 1 } }
  }
  if (-not $ok) { Write-Host "round ${round}: no Sign in button. Buttons: $(Seen $main)"; Write-Host "log: $((Get-Content "$env:APPDATA\app.spotless.desktop\encore.log" -Tail 25) -join "`n")"; Shot "signin-no-button-$round"; try { Diagnose $p } catch { Write-Host "diagnose: $_" }; break }
  $login = $null
  for ($i = 0; $i -lt 30 -and -not $login; $i++) { Start-Sleep 1; $login = $A::RootElement.FindFirst($Scope::Descendants, (New-Object System.Windows.Automation.PropertyCondition($A::NameProperty, 'Sign in to YouTube Music · Spotless'))) }
  if (-not $login) { Write-Host "round ${round}: no sign-in window. Buttons: $(Seen $main)"; Shot "signin-no-window-$round"; break }
  Start-Sleep 5
  Shot "signin-open-$round"
  Webviews "round $round, sign-in open"
  if ($round -eq 1) { WatchBrowser }
  if ($env:TAG -match 'noclose') {   # control: the same wait without closing anything
    for ($i = 0; $i -lt 30; $i++) { Start-Sleep 1; if ($script:Browser.HasExited) { break } }
    BrowserEnd 'control, sign-in never closed:'; Why; $rounds = 3; break
  }
  Write-Host "closing at $((Get-Date).ToString('HH:mm:ss.fff'))"
  $login.GetCurrentPattern([System.Windows.Automation.WindowPattern]::Pattern).Close()   # the window's ✕
  Start-Sleep 6
  # The sheet behind it may still be up: its Close/Cancel.
  # (Its "Cancel", not "Close": the title bar's own ✕ is also a button named Close, and that one
  # hides the app to the tray, which is what pressed it in an earlier version of this probe.)
  Press (Win 'Spotless') 'Cancel' | Out-Null
  Start-Sleep 3
  Shot "signin-closed-$round"
  if (-not $p.HasExited) { Webviews "round $round, sign-in closed"; BrowserEnd "round $round"; if ($script:Browser.HasExited) { Why } }
  $state = if ($p.HasExited) { "EXITED code $($p.ExitCode)" } elseif (-not (Win 'Spotless')) { 'running, main window not on screen' } else { 'running, window shown' }
  Write-Host "round ${round} after closing the sign-in window: $state"
  Copy-Item "$env:APPDATA\app.spotless.desktop\encore.log" "$Out\signin-encore-$round.log" -ErrorAction SilentlyContinue
  if ($p.HasExited -or -not (Win 'Spotless')) { break }
  $rounds = $round
}
$alive = -not $p.HasExited
$main = Win 'Spotless'
$answering = $rounds -eq 3
$log = Get-Content "$env:APPDATA\app.spotless.desktop\encore.log" -Raw
$after = $log.Substring([Math]::Max(0, $log.IndexOf('sign-in window finished')))
$errors = ($after -split "`n" | Where-Object { $_ -match 'WebView2 error|ERROR tauri_runtime_wry' }).Count
Write-Host "rounds: $rounds/3  alive: $alive  main page answering: $answering  WebView2 errors after closing: $errors"
"### Sign-in window closed by the user: alive $alive, main page answering $answering, WebView2 errors $errors" | Out-File -Append $env:GITHUB_STEP_SUMMARY
Copy-Item "$env:APPDATA\app.spotless.desktop\encore.log" "$Out\signin-encore.log"
Stop-Process -Id $p.Id -Force -ErrorAction SilentlyContinue
if (-not $alive -or -not $answering -or $errors -gt 0) { throw 'the app did not survive the sign-in window closing' }
