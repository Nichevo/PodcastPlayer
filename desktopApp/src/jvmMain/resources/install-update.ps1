# Puts a downloaded version in the place of the one that's running. The app starts this and closes.
#
#   $Install    the app's folder            D:\Apps\PodcastPlayer
#   $Install-new       the new version, unpacked and checked by the app
#   $Install-previous  where the version it replaces is kept, until the next update
#
# Whatever goes wrong, the version that was there is put back and opened again, and result.txt
# tells it why. Folders are only deleted if they carry the mark of an update.
param([string]$Install, [string]$Exe, [string]$Updates)
$ErrorActionPreference = 'Stop'
$new = "$Install-new"
$old = "$Install-previous"
$mark = '.podcastplayer-update'
$started = Join-Path $Updates 'started.txt'
$carried = @()

function Say($text) { Write-Output "$(Get-Date -Format HH:mm:ss) $text" }
function Tell($why) { Say "Failed: $why"; [IO.File]::WriteAllText((Join-Path $Updates 'result.txt'), $why) }

function Running {
  @(Get-Process | Where-Object { $_.Path -and $_.Path.StartsWith("$Install\", [StringComparison]::OrdinalIgnoreCase) })
}

function Wait-Closed($seconds) {
  $until = (Get-Date).AddSeconds($seconds)
  while ((Running).Count -gt 0) {
    if ((Get-Date) -gt $until) { return $false }
    Start-Sleep -Milliseconds 250
  }
  return $true
}

# A virus scanner or a closing program can hold a folder for a moment.
function Move-Patiently($from, $to) {
  for ($i = 0; ; $i++) {
    try { [IO.Directory]::Move($from, $to); return } catch { if ($i -ge 60) { throw }; Start-Sleep -Milliseconds 500 }
  }
}

function Open-App { Start-Process -FilePath (Join-Path $Install $Exe) -WorkingDirectory $Install }

function Put-Back {
  foreach ($name in $script:carried) {
    if (Test-Path -LiteralPath (Join-Path $Install $name)) { Move-Item -LiteralPath (Join-Path $Install $name) -Destination $old }
  }
  $script:carried = @()
  if (Test-Path -LiteralPath $Install) { Move-Patiently $Install $new }
  Move-Patiently $old $Install
}

Remove-Item -LiteralPath $started -Force -ErrorAction SilentlyContinue
if (-not (Wait-Closed 90)) { Tell 'The app did not close in time.'; exit 1 }
Say 'The app has closed'

$swapped = $false
try {
  if (Test-Path -LiteralPath $old) {
    if (-not (Test-Path -LiteralPath (Join-Path $old $mark))) { throw "There is another folder at $old." }
    Remove-Item -LiteralPath $old -Recurse -Force
  }
  Move-Patiently $Install $old
  $swapped = $true
  New-Item -ItemType File -Force -Path (Join-Path $old $mark) | Out-Null
  Move-Patiently $new $Install
  # What the new version doesn't bring: the tools, when they're the same, and anything of your own.
  foreach ($item in @(Get-ChildItem -LiteralPath $old -Force)) {
    if (-not (Test-Path -LiteralPath (Join-Path $Install $item.Name))) {
      Move-Item -LiteralPath $item.FullName -Destination $Install
      $carried += $item.Name
    }
  }
  Say 'The new version is in place'
  Open-App
  $until = (Get-Date).AddSeconds(120)
  while (-not (Test-Path -LiteralPath $started)) {
    if ((Get-Date) -gt $until) { throw 'The new version did not start.' }
    Start-Sleep -Milliseconds 250
  }
  Say 'The new version has started'
} catch {
  $why = $_.Exception.Message
  try {
    if ($swapped) {
      Running | Stop-Process -Force -ErrorAction SilentlyContinue
      Wait-Closed 30 | Out-Null
      Put-Back
      Say 'The version from before is back'
    }
  } catch { $why = "$why Putting the version from before back failed too: $($_.Exception.Message) It is in $old." }
  Tell $why
  if (Test-Path -LiteralPath (Join-Path $Install $Exe)) { Open-App }
  Remove-Item -LiteralPath $PSCommandPath -Force -ErrorAction SilentlyContinue
  exit 1
}
Remove-Item -LiteralPath $started, $PSCommandPath -Force -ErrorAction SilentlyContinue
