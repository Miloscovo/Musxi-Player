param([Parameter(Mandatory=$true)][string]$HostPath)
$ErrorActionPreference='Stop'
Add-Type -AssemblyName UIAutomationClient
$menuItems=[System.Windows.Automation.PropertyCondition]::new(
 [System.Windows.Automation.AutomationElement]::ControlTypeProperty,
 [System.Windows.Automation.ControlType]::MenuItem)
Add-Type @'
using System;
using System.Text;
using System.Runtime.InteropServices;
public class TrayCheck {
 public delegate bool Callback(IntPtr window,IntPtr arg);
 [DllImport("user32.dll")] public static extern bool EnumWindows(Callback callback,IntPtr arg);
 [DllImport("user32.dll")] public static extern bool EnumChildWindows(IntPtr parent,Callback callback,IntPtr arg);
 [DllImport("user32.dll")] public static extern uint GetWindowThreadProcessId(IntPtr window,out uint pid);
 [DllImport("user32.dll",CharSet=CharSet.Unicode)] public static extern int GetClassName(IntPtr window,StringBuilder name,int length);
 [DllImport("user32.dll",CharSet=CharSet.Unicode)] public static extern int GetWindowText(IntPtr window,StringBuilder name,int length);
 [DllImport("user32.dll")] public static extern bool IsWindowVisible(IntPtr window);
 [DllImport("user32.dll")] public static extern bool IsIconic(IntPtr window);
 [DllImport("user32.dll")] public static extern IntPtr GetWindowLongPtr(IntPtr window,int index);
 [DllImport("user32.dll")] public static extern IntPtr SendMessage(IntPtr window,uint msg,IntPtr wp,IntPtr lp);
 [DllImport("user32.dll")] public static extern IntPtr GetForegroundWindow();
 [DllImport("user32.dll")] public static extern bool SetWindowPos(IntPtr window,IntPtr after,int x,int y,int width,int height,uint flags);
 [DllImport("shell32.dll")] public static extern int Shell_NotifyIconGetRect(ref IconIdentifier identifier,out Rect rect);
 public struct IconIdentifier {public uint size;public IntPtr window;public uint id;public Guid guid;}
 [DllImport("user32.dll")] public static extern bool GetClientRect(IntPtr window,out Rect rect);
 [DllImport("user32.dll")] public static extern bool GetWindowRect(IntPtr window,out Rect rect);
 [DllImport("user32.dll")] public static extern bool GetCursorPos(out Point point);
 [DllImport("user32.dll")] public static extern bool SetCursorPos(int x,int y);
 [DllImport("user32.dll")] public static extern IntPtr MonitorFromPoint(Point point,uint flags);
 [DllImport("user32.dll")] public static extern bool GetMonitorInfo(IntPtr monitor,ref MonitorInfo info);
 [DllImport("user32.dll")] public static extern int GetWindowRgn(IntPtr window,IntPtr region);
 [DllImport("gdi32.dll")] public static extern IntPtr CreateRectRgn(int left,int top,int right,int bottom);
 [DllImport("gdi32.dll")] public static extern bool PtInRegion(IntPtr region,int x,int y);
 [DllImport("gdi32.dll")] public static extern bool DeleteObject(IntPtr value);
 [DllImport("user32.dll")] public static extern uint GetDpiForWindow(IntPtr window);
 [DllImport("user32.dll")] public static extern IntPtr SetThreadDpiAwarenessContext(IntPtr context);
 [DllImport("user32.dll")] public static extern bool PostMessage(IntPtr window,uint msg,IntPtr wp,IntPtr lp);
 [DllImport("shell32.dll",CharSet=CharSet.Unicode)] public static extern bool Shell_NotifyIcon(uint message,ref NotifyIconData data);
 [StructLayout(LayoutKind.Sequential,CharSet=CharSet.Unicode)] public struct NotifyIconData {
  public uint size;public IntPtr window;public uint id,flags,message;public IntPtr icon;
  [MarshalAs(UnmanagedType.ByValTStr,SizeConst=128)]public string tip;
  public uint state,stateMask;
  [MarshalAs(UnmanagedType.ByValTStr,SizeConst=256)]public string info;
  public uint timeout;
  [MarshalAs(UnmanagedType.ByValTStr,SizeConst=64)]public string title;
  public uint infoFlags;public Guid guid;public IntPtr balloonIcon;
 }
 public struct Rect {public int left,top,right,bottom;}
 public struct Point {public int x,y;}
 public struct MonitorInfo {public int size;public Rect monitor,work;public uint flags;}
}
'@
function Class-Name([IntPtr]$window) {
 $name=New-Object Text.StringBuilder 128;[void][TrayCheck]::GetClassName($window,$name,128);return $name.ToString()
}
function Find-TestWindow([string]$class,[bool]$includeHidden=$false) {
 $script:found=[IntPtr]::Zero
 [void][TrayCheck]::EnumWindows({param($window,$unused)
  $owner=[uint32]0;[void][TrayCheck]::GetWindowThreadProcessId($window,[ref]$owner)
  $title=New-Object Text.StringBuilder 128;[void][TrayCheck]::GetWindowText($window,$title,128)
  if($owner -eq $app.Id -and (Class-Name $window) -eq $class -and ($class -ne 'MusxiFullscreenAppOverlay' -or $title.ToString() -eq 'Musxi Player 歌词悬浮组件') -and ($includeHidden -or [TrayCheck]::IsWindowVisible($window))) {$script:found=$window}
  return $true
 },[IntPtr]::Zero)
 return $script:found
}
function Wait-For([scriptblock]$condition,[string]$reason) {
 $deadline=[Diagnostics.Stopwatch]::StartNew()
 while(-not (& $condition)) {
  if($app.HasExited -or $deadline.ElapsedMilliseconds -gt 10000) {throw $reason}
  Start-Sleep -Milliseconds 30
 }
}
function Click-At([IntPtr]$target,[int]$x,[int]$y) {
 $point=[IntPtr](($y -shl 16) -bor $x)
 [void][TrayCheck]::PostMessage($target,0x200,[IntPtr]::Zero,$point)
 [void][TrayCheck]::PostMessage($target,0x201,[IntPtr]1,$point)
 [void][TrayCheck]::PostMessage($target,0x202,[IntPtr]::Zero,$point)
}
function Key([int]$key) {
 [void][TrayCheck]::PostMessage($window,0x100,[IntPtr]$key,[IntPtr]1)
 [void][TrayCheck]::PostMessage($window,0x101,[IntPtr]$key,[IntPtr]0x40000001)
}
function Click-Close {
 $rect=New-Object TrayCheck+Rect;[void][TrayCheck]::GetClientRect($window,[ref]$rect)
 Click-At $window ($rect.right-22) 15
 Start-Sleep -Milliseconds 300
}
function Click-Menu([IntPtr]$target,[int]$y) {
 $scale=[TrayCheck]::GetDpiForWindow($target)/96.0
 Click-At $target ([int](80*$scale)) ([int]($y*$scale))
}
function Open-Menu {
 Wait-For { (Find-TestWindow 'MusxiTrayMenu' $true) -eq [IntPtr]::Zero } 'Previous tray menu did not finish closing'
 $point=New-Object TrayCheck+Point;[void][TrayCheck]::GetCursorPos([ref]$point)
 [void][TrayCheck]::PostMessage($window,0x802C,[IntPtr]::Zero,[IntPtr]0x1007B)
 Wait-For { (Find-TestWindow 'MusxiTrayMenu') -ne [IntPtr]::Zero } 'Tray menu did not open'
 $panel=Find-TestWindow 'MusxiTrayMenu';$script:content=[IntPtr]::Zero
 $bounds=New-Object TrayCheck+Rect;[void][TrayCheck]::GetWindowRect($panel,[ref]$bounds)
 $scale=[TrayCheck]::GetDpiForWindow($panel)/96.0
 if($bounds.bottom -gt $point.y -or ($bounds.right-$bounds.left) -ne [int](208*$scale) -or
   ($bounds.bottom-$bounds.top) -ne [int](156*$scale)) {throw 'Tray menu has a backing-window margin or is below the pointer'}
 $region=[TrayCheck]::CreateRectRgn(0,0,0,0)
 try {
  $kind=[TrayCheck]::GetWindowRgn($panel,$region);$corner=[TrayCheck]::PtInRegion($region,0,0);$inside=[TrayCheck]::PtInRegion($region,20,20)
  if($kind -eq 0 -or $corner -or -not $inside) {throw "Tray region incorrect: kind=$kind corner=$corner inside=$inside"}
 } finally {[void][TrayCheck]::DeleteObject($region)}
 Wait-For {
  [void][TrayCheck]::EnumChildWindows($panel,{param($child,$unused)
   if((Class-Name $child) -eq 'Chrome_RenderWidgetHostHWND') {$script:content=$child};return $true
  },[IntPtr]::Zero)
  $script:content -ne [IntPtr]::Zero
 } 'Tray menu CEF renderer did not start'
 # The renderer HWND can precede React mounting and the native lyrics subscription.
 # Wait for all four menu items, including the initially disabled lock action.
 Wait-For {
  $menu=[System.Windows.Automation.AutomationElement]::FromHandle($panel)
  $items=$menu.FindAll([System.Windows.Automation.TreeScope]::Descendants,$menuItems)
  $items.Count -eq 4 -and !$items[3].Current.IsOffscreen
 } 'Tray menu did not finish rendering the lyrics actions'
 return $script:content
}
# PowerShell is DPI-unaware; without this, window and cursor coordinates are
# virtualized on scaled displays and the physical-pixel menu checks fail.
[void][TrayCheck]::SetThreadDpiAwarenessContext([IntPtr](-4))
$hostExe=(Resolve-Path -LiteralPath $HostPath).Path
$preferences=Join-Path $env:LOCALAPPDATA 'MusxiPlayer-Test\fullscreen-app-overlay.json'
$savedPreferences=if(Test-Path -LiteralPath $preferences){[IO.File]::ReadAllBytes($preferences)}else{$null}
$mainPreferences=Join-Path $env:LOCALAPPDATA 'MusxiPlayer-Test\window.json'
$savedMainPreferences=if(Test-Path -LiteralPath $mainPreferences){[IO.File]::ReadAllBytes($mainPreferences)}else{$null}
[IO.Directory]::CreateDirectory([IO.Path]::GetDirectoryName($preferences)) | Out-Null
[IO.File]::WriteAllText($preferences,'{"version":2,"enabled":true,"visible":false,"lyricsVisible":true,"trackVisible":false,"hideOnHover":false,"topmost":true,"lyricsMode":"single","lyricsFontSize":20,"lyrics":{"x":-2147483648,"y":-2147483648,"width":640,"height":200},"track":{"x":-2147483648,"y":-2147483648,"width":360,"height":120}}')
[IO.File]::WriteAllText($mainPreferences,'{"version":1,"x":2147483647,"y":0,"width":2147483647,"height":850,"maximized":false}')
$app=Start-Process -FilePath $hostExe -ArgumentList '--test-app' -WindowStyle Hidden -PassThru
$window=[IntPtr]::Zero
$originalCursor=New-Object TrayCheck+Point;[void][TrayCheck]::GetCursorPos([ref]$originalCursor)
try {
 Wait-For { (Find-TestWindow 'MusxiPlayerTestHost') -ne [IntPtr]::Zero } 'No test window (close an existing test instance before running)'
 $window=Find-TestWindow 'MusxiPlayerTestHost';Start-Sleep -Seconds 2
 if([TrayCheck]::SendMessage($window,0x7F,[IntPtr]0,[IntPtr]::Zero) -eq [IntPtr]::Zero -or
    [TrayCheck]::SendMessage($window,0x7F,[IntPtr]1,[IntPtr]::Zero) -eq [IntPtr]::Zero) {throw 'Main window application icons were not assigned'}
 # Keep the page and its hit regions fixed until interactive resize ends.
 $beforeResize=New-Object TrayCheck+Rect;[void][TrayCheck]::GetWindowRect($window,[ref]$beforeResize)
 $resizeScale=[TrayCheck]::GetDpiForWindow($window)/96.0
 [void][TrayCheck]::SetWindowPos($window,[IntPtr]::Zero,40,40,[int](914*$resizeScale),[int](600*$resizeScale),0x14)
 Wait-For {
  $sized=New-Object TrayCheck+Rect;[void][TrayCheck]::GetWindowRect($window,[ref]$sized)
  $point=[IntPtr]((($sized.top+[int](15*$resizeScale)) -shl 16) -bor ($sized.left+[int](848*$resizeScale)))
  [TrayCheck]::SendMessage($window,0x84,[IntPtr]::Zero,$point).ToInt32() -eq 1
 } 'Initial resize viewport did not settle'
 [void][TrayCheck]::SendMessage($window,0x231,[IntPtr]::Zero,[IntPtr]::Zero)
 try {
  foreach($width in @(850,914,882,946,850)){
   [void][TrayCheck]::SetWindowPos($window,[IntPtr]::Zero,40,40,[int]($width*$resizeScale),[int](560*$resizeScale),0x14)
   Wait-For {
    $sized=New-Object TrayCheck+Rect;[void][TrayCheck]::GetWindowRect($window,[ref]$sized)
    $y=$sized.top+[int](15*$resizeScale)
    $caption=[IntPtr](($y -shl 16) -bor ($sized.left+[int](764*$resizeScale)))
    $button=[IntPtr](($y -shl 16) -bor ($sized.left+[int](848*$resizeScale)))
    [TrayCheck]::SendMessage($window,0x84,[IntPtr]::Zero,$caption).ToInt32() -eq 2 -and
     ($width -lt 860 -or [TrayCheck]::SendMessage($window,0x84,[IntPtr]::Zero,$button).ToInt32() -eq 1)
   } 'CEF control positions changed before resize release'
  }
 } finally {[void][TrayCheck]::SendMessage($window,0x232,[IntPtr]::Zero,[IntPtr]::Zero)}
 Wait-For {
  $sized=New-Object TrayCheck+Rect;[void][TrayCheck]::GetWindowRect($window,[ref]$sized)
  $y=$sized.top+[int](15*$resizeScale)
  $caption=[IntPtr](($y -shl 16) -bor ($sized.left+[int](700*$resizeScale)))
  $button=[IntPtr](($y -shl 16) -bor ($sized.left+[int](784*$resizeScale)))
  [TrayCheck]::SendMessage($window,0x84,[IntPtr]::Zero,$caption).ToInt32() -eq 2 -and
   [TrayCheck]::SendMessage($window,0x84,[IntPtr]::Zero,$button).ToInt32() -eq 1
 } 'CEF controls did not move to their final positions after resize release'
 [void][TrayCheck]::SetWindowPos($window,[IntPtr]::Zero,$beforeResize.left,$beforeResize.top,
  $beforeResize.right-$beforeResize.left,$beforeResize.bottom-$beforeResize.top,0x14)
 Start-Sleep -Milliseconds 400
 # Keep the pointer outside the lyrics window so hover editing cannot override the lock.
 $monitor=New-Object TrayCheck+MonitorInfo;$monitor.size=[Runtime.InteropServices.Marshal]::SizeOf($monitor)
 [void][TrayCheck]::GetMonitorInfo([TrayCheck]::MonitorFromPoint($originalCursor,2),[ref]$monitor)
 [void][TrayCheck]::SetCursorPos(($monitor.work.left+10),($monitor.work.bottom-10))
 if((Find-TestWindow 'MusxiFullscreenAppOverlay') -ne [IntPtr]::Zero) {
  $content=Open-Menu;Click-Menu $content 60
  Wait-For { (Find-TestWindow 'MusxiFullscreenAppOverlay') -eq [IntPtr]::Zero } 'Existing desktop lyrics did not close'
 }
 $content=Open-Menu;Click-Menu $content 60
 Wait-For { (Find-TestWindow 'MusxiFullscreenAppOverlay') -ne [IntPtr]::Zero } 'Tray desktop open failed'
 $desktop=Find-TestWindow 'MusxiFullscreenAppOverlay'
 $style=[TrayCheck]::GetWindowLongPtr($desktop,-20).ToInt64()
 if(($style -band 0x08080088) -ne 0x08080088){throw 'Desktop layered/tool/topmost/noactivate style missing'}
 $content=Open-Menu;Click-Menu $content 96
 Wait-For { ([TrayCheck]::GetWindowLongPtr($desktop,-20).ToInt64() -band 0x20) -eq 0 } 'Tray desktop unlock failed'
 $content=Open-Menu;Click-Menu $content 96
 Wait-For { ([TrayCheck]::GetWindowLongPtr($desktop,-20).ToInt64() -band 0x20) -ne 0 } 'Tray desktop lock failed'
 # The menu can still own focus after its command has completed.
 Wait-For {
  (Find-TestWindow 'MusxiTrayMenu' $true) -eq [IntPtr]::Zero -and
   [TrayCheck]::GetForegroundWindow() -ne [IntPtr]::Zero
 } 'Tray menu did not finish closing before the focus check'
 $focus=[TrayCheck]::GetForegroundWindow();$dpi=[TrayCheck]::GetDpiForWindow($desktop)/96.0
 [void][TrayCheck]::SetWindowPos($desktop,[IntPtr]::Zero,80,120,[int](480*$dpi),[int](180*$dpi),0x14)
 Start-Sleep -Milliseconds 300
 if([TrayCheck]::GetForegroundWindow() -ne $focus){
  $afterFocus=[TrayCheck]::GetForegroundWindow()
  throw "Desktop resize changed focus: $(Class-Name $focus) ($focus) -> $(Class-Name $afterFocus) ($afterFocus); desktop=$desktop"
 }
 $icon=New-Object TrayCheck+IconIdentifier
 $icon.size=[Runtime.InteropServices.Marshal]::SizeOf($icon);$icon.window=$window;$icon.id=1
 $tray=New-Object TrayCheck+NotifyIconData
 $tray.size=[Runtime.InteropServices.Marshal]::SizeOf($tray);$tray.window=$window;$tray.id=1
 Wait-For {
  $bounds=New-Object TrayCheck+Rect
  # Overflow-hidden icons may have no rectangle; a no-op NIM_MODIFY still confirms registration.
  [TrayCheck]::Shell_NotifyIconGetRect([ref]$icon,[ref]$bounds) -eq 0 -or [TrayCheck]::Shell_NotifyIcon(1,[ref]$tray)
 } 'Tray icon was not registered before the first minimize'
 if([TrayCheck]::IsIconic($window)){throw 'Startup unexpectedly minimized the main window'}
 Click-Close;Key 27;Start-Sleep -Milliseconds 200
 if(-not [TrayCheck]::IsWindowVisible($window)){throw 'Cancel hid the window'}
 Click-Close;Key 13
 Wait-For { -not [TrayCheck]::IsWindowVisible($window) } 'Shadcn minimize did not hide the window'
 Start-Sleep -Milliseconds 500
 if($app.HasExited){throw 'Tray minimize terminated the application'}
 if(-not [TrayCheck]::IsWindowVisible($desktop)){throw 'Main hide also hid desktop lyrics'}
 [void][TrayCheck]::SetCursorPos(($monitor.work.left+10),($monitor.work.bottom-10))
 $content=Open-Menu
 if([TrayCheck]::IsWindowVisible($window)){throw 'Opening the tray menu restored the main window'}
 Click-Menu $content 24
 Wait-For { [TrayCheck]::IsWindowVisible($window) } 'Shadcn tray show command failed'
 Wait-For { (Find-TestWindow 'MusxiTrayMenu' $true) -eq [IntPtr]::Zero } 'Tray menu was not dismissed'
 $content=Open-Menu;Click-Menu $content 24
 Wait-For { -not [TrayCheck]::IsWindowVisible($window) } 'Shadcn tray hide command failed'
 Wait-For { (Find-TestWindow 'MusxiTrayMenu' $true) -eq [IntPtr]::Zero } 'Tray menu was not destroyed'
 [void][TrayCheck]::PostMessage($window,0x802C,[IntPtr]::Zero,[IntPtr]0x10203)
 Wait-For { [TrayCheck]::IsWindowVisible($window) } 'Tray double click did not restore'
 [void][TrayCheck]::PostMessage($window,0x112,[IntPtr]0xF020,[IntPtr]::Zero)
 Wait-For { [TrayCheck]::IsIconic($window) } 'Normal minimize no longer uses taskbar'
 [void][TrayCheck]::PostMessage($window,0x802C,[IntPtr]::Zero,[IntPtr]0x10203)
 Wait-For { -not [TrayCheck]::IsIconic($window) } 'Tray restore left window minimized'
 [void][TrayCheck]::PostMessage($desktop,0x10,[IntPtr]::Zero,[IntPtr]::Zero)
 Wait-For { (Find-TestWindow 'MusxiFullscreenAppOverlay') -eq [IntPtr]::Zero } 'Desktop-only close failed'
 if($app.HasExited){throw 'Closing desktop terminated main player'}
 $content=Open-Menu;Click-Menu $content 60
 Wait-For { (Find-TestWindow 'MusxiFullscreenAppOverlay') -ne [IntPtr]::Zero } 'Desktop reopen failed'
 $desktop=Find-TestWindow 'MusxiFullscreenAppOverlay'
 Wait-For { ([TrayCheck]::GetWindowLongPtr($desktop,-20).ToInt64() -band 0x20) -ne 0 } 'Desktop did not retain its lock before exit'
 $expandedBounds=New-Object TrayCheck+Rect;[void][TrayCheck]::GetWindowRect($window,[ref]$expandedBounds)
 $client=New-Object TrayCheck+Rect;[void][TrayCheck]::GetClientRect($window,[ref]$client)
 $mainDpi=[TrayCheck]::GetDpiForWindow($window)/96.0
 # The floating dock has the same 102 DIP height at both responsive widths.
 $dockHeight=102
 Click-At $window ([int]($client.right/2)) ([int]($client.bottom-$dockHeight*$mainDpi))
 Wait-For {
  $compactBounds=New-Object TrayCheck+Rect;[void][TrayCheck]::GetWindowRect($window,[ref]$compactBounds)
  ($compactBounds.bottom-$compactBounds.top)/$mainDpi -lt 200
 } 'Player strip did not collapse before exit'
 $content=Open-Menu;Click-Menu $content 132
 if(-not $app.WaitForExit(10000) -or $app.ExitCode -ne 0){throw 'Shadcn tray exit did not complete cleanly'}
 $settings=Get-Content -LiteralPath $preferences -Raw | ConvertFrom-Json
 if(-not $settings.visible -or -not $settings.lyricsVisible -or $settings.lyrics.width -ne 480 -or $settings.lyrics.height -ne 180) {
  throw "Desktop exit did not preserve visibility and DIP size: $($settings | ConvertTo-Json -Compress)"
 }
 # Simulate a removed monitor and extreme coordinates; restoration must clamp.
 $settings.lyrics.x=[int]::MaxValue;$settings.lyrics.y=[int]::MaxValue
 [IO.File]::WriteAllText($preferences,($settings | ConvertTo-Json))
 $app=Start-Process -FilePath $hostExe -ArgumentList '--test-app' -WindowStyle Hidden -PassThru
 Wait-For { (Find-TestWindow 'MusxiPlayerTestHost') -ne [IntPtr]::Zero } 'Restart main window failed'
 $window=Find-TestWindow 'MusxiPlayerTestHost'
 $restoredBounds=New-Object TrayCheck+Rect;[void][TrayCheck]::GetWindowRect($window,[ref]$restoredBounds)
 if($restoredBounds.right-$restoredBounds.left -ne $expandedBounds.right-$expandedBounds.left -or
    $restoredBounds.bottom-$restoredBounds.top -ne $expandedBounds.bottom-$expandedBounds.top) {
  throw 'Exiting compact mode overwrote the full window startup dimensions'
 }
 Wait-For { (Find-TestWindow 'MusxiFullscreenAppOverlay') -ne [IntPtr]::Zero } 'Desktop preference did not restore'
 $desktop=Find-TestWindow 'MusxiFullscreenAppOverlay';$bounds=New-Object TrayCheck+Rect
 [void][TrayCheck]::GetWindowRect($desktop,[ref]$bounds)
 $point=New-Object TrayCheck+Point;$point.x=$bounds.left;$point.y=$bounds.top
 [void][TrayCheck]::GetMonitorInfo([TrayCheck]::MonitorFromPoint($point,2),[ref]$monitor)
 if($bounds.left -lt $monitor.work.left -or $bounds.top -lt $monitor.work.top -or $bounds.right -gt $monitor.work.right -or $bounds.bottom -gt $monitor.work.bottom) {
  throw 'Restored desktop is outside the work area'
 }
 if(([TrayCheck]::GetWindowLongPtr($desktop,-20).ToInt64() -band 0x20) -eq 0){throw 'Restored desktop did not retain click-through'}
 $content=Open-Menu;Click-Menu $content 132
 if(-not $app.WaitForExit(10000) -or $app.ExitCode -ne 0){throw 'Restarted player exit failed'}
 Write-Output 'PASS: main/tray lifecycle, desktop lock/unlock/independent close/resize, focus, preference restore and offscreen clamp'
} finally {
 [void][TrayCheck]::SetCursorPos($originalCursor.x,$originalCursor.y)
 if(-not $app.HasExited -and $window -ne [IntPtr]::Zero) {
  [void][TrayCheck]::PostMessage($window,0x10,[IntPtr]::Zero,[IntPtr]::Zero)
  [void]$app.WaitForExit(10000)
 }
 if($app.HasExited) {
  if($null -ne $savedPreferences){[IO.File]::WriteAllBytes($preferences,$savedPreferences)}
  elseif(Test-Path -LiteralPath $preferences){Remove-Item -LiteralPath $preferences}
  if($null -ne $savedMainPreferences){[IO.File]::WriteAllBytes($mainPreferences,$savedMainPreferences)}
  elseif(Test-Path -LiteralPath $mainPreferences){Remove-Item -LiteralPath $mainPreferences}
 }
}
