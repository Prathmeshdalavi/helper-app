# Shared by db-backup.ps1, db-backup-verify.ps1 and db-restore.ps1. Dot-source it.
#
# Backups are encrypted with GnuPG (OpenPGP, AES-256, integrity protected), so they can be opened on
# any machine with gpg and the passphrase:  gpg --decrypt helper_app.dump.gpg > helper_app.dump
# The passphrase comes from $env:BACKUP_PASSPHRASE. It is never put on a command line or on disk:
# it is written to gpg's standard input, ahead of the data.
# Readable data is never written to disk either: pg_dump, tar and pg_restore are piped through gpg.

$ErrorActionPreference = "Stop"

function Get-BackupPassphrase {
  $p = $env:BACKUP_PASSPHRASE
  if (-not $p -or $p.Length -lt 20) {
    throw "Set `$env:BACKUP_PASSPHRASE (at least 20 characters). Keep it apart from the backups and from DATA_ENCRYPTION_KEY."
  }
  if ($p.Contains("`n") -or $p.Contains("`r")) { throw "BACKUP_PASSPHRASE must be a single line" }
  return $p
}

function Find-Tool([string]$Name, [string]$Dir) {
  if ($Dir) { return (Join-Path $Dir "$Name.exe") }
  # Windows 10 and later ship tar (bsdtar); prefer it to others on PATH.
  $system = Join-Path $env:SystemRoot "System32\$Name.exe"
  if ($Name -eq "tar" -and (Test-Path $system)) { return $system }
  $found = Get-Command $Name -ErrorAction SilentlyContinue | Select-Object -First 1
  if ($found) { return $found.Source }
  # Git for Windows ships gpg and tar.
  $git = Join-Path $env:ProgramFiles "Git\usr\bin\$Name.exe"
  if (Test-Path $git) { return $git }
  throw "$Name not found. Install it or put it on PATH."
}

# Quotes one argument for a Windows command line.
function ConvertTo-Arg([string]$a) {
  if ($a -eq "") { return '""' }
  if ($a -notmatch '[\s"]') { return $a }
  return '"' + ($a -replace '(\\*)"', '$1$1\"' -replace '(\\+)$', '$1$1') + '"'
}

function New-Proc([string]$Exe, [string[]]$Arguments, [bool]$In, [bool]$Out) {
  $info = New-Object System.Diagnostics.ProcessStartInfo
  $info.FileName = $Exe
  $info.Arguments = ($Arguments | ForEach-Object { ConvertTo-Arg $_ }) -join " "
  $info.UseShellExecute = $false
  $info.RedirectStandardInput = $In
  $info.RedirectStandardOutput = $Out
  # .NET wraps a redirected input in a writer of the console's input encoding; when that is UTF-8 it
  # writes a byte-order mark first, which would corrupt the passphrase and the data. Use one without.
  $saved = [Console]::InputEncoding
  try {
    [Console]::InputEncoding = New-Object System.Text.UTF8Encoding $false
    return [System.Diagnostics.Process]::Start($info)
  } finally {
    [Console]::InputEncoding = $saved
  }
}

function Write-Line($proc, [string]$Line) {
  $bytes = [System.Text.Encoding]::UTF8.GetBytes($Line + "`n")
  $proc.StandardInput.BaseStream.Write($bytes, 0, $bytes.Length)
  $proc.StandardInput.BaseStream.Flush()
}

# Runs From | To with the bytes copied untouched (PowerShell's own pipe would re-encode them).
# FromLine / ToLine: a line written to that process's standard input first (the passphrase).
# -DrainAll: To may stop reading early (pg_restore --list reads only the table of contents); From is
# still read to its end, so gpg checks the integrity of the whole file.
function Invoke-Pipe([string]$FromExe, [string[]]$FromArgs, [string]$ToExe, [string[]]$ToArgs,
                     [string]$FromLine = "", [string]$ToLine = "", [switch]$DrainAll) {
  # PowerShell turns a $null [string] into "", so "no line" is the empty string.
  $fromIn = $FromLine -ne ""
  $to = New-Proc $ToExe $ToArgs $true $false
  $from = New-Proc $FromExe $FromArgs $fromIn $true
  try {
    if ($fromIn) { Write-Line $from $FromLine; $from.StandardInput.Close() }
    if ($ToLine -ne "") { Write-Line $to $ToLine }
    $source = $from.StandardOutput.BaseStream
    $sink = $to.StandardInput.BaseStream
    $buffer = New-Object byte[] 1048576
    while (($n = $source.Read($buffer, 0, $buffer.Length)) -gt 0) {
      if ($null -eq $sink) { continue }
      try { $sink.Write($buffer, 0, $n) } catch [System.IO.IOException] {
        if (-not $DrainAll) { throw }
        $sink = $null
      }
    }
    try { $to.StandardInput.Close() } catch [System.IO.IOException] { if (-not $DrainAll) { throw } }
    $from.WaitForExit(); $to.WaitForExit()
  } catch {
    foreach ($p in @($from, $to)) { if (-not $p.HasExited) { $p.Kill() } }
    throw
  }
  if ($from.ExitCode -ne 0) { throw "$(Split-Path -Leaf $FromExe) failed with exit code $($from.ExitCode)" }
  if ($to.ExitCode -ne 0) { throw "$(Split-Path -Leaf $ToExe) failed with exit code $($to.ExitCode)" }
}

# gpg keeps its own state in a throw-away folder next to the backup, removed afterwards.
function New-GpgHome([string]$Near) {
  $dir = Join-Path $Near (".gnupg-" + [guid]::NewGuid().ToString("N").Substring(0, 8))
  New-Item -ItemType Directory -Force $dir | Out-Null
  return (Resolve-Path $dir).Path
}

function Remove-GpgHome([string]$Gpg, [string]$GpgHome) {
  if (-not $GpgHome -or -not (Test-Path $GpgHome)) { return }
  $conf = Join-Path (Split-Path $Gpg) "gpgconf.exe"
  if (Test-Path $conf) { & $conf --homedir $GpgHome --kill gpg-agent 2>$null | Out-Null }
  Remove-Item -Recurse -Force $GpgHome -ErrorAction SilentlyContinue
}

function Get-GpgArgs([string]$GpgHome) {
  return @("--homedir", $GpgHome, "--batch", "--no-tty", "--quiet", "--no-permission-warning", "--pinentry-mode", "loopback",
    "--passphrase-fd", "0", "--no-symkey-cache")
}

function Get-EncryptArgs([string]$GpgHome, [string]$OutFile) {
  return (Get-GpgArgs $GpgHome) + @("--symmetric", "--cipher-algo", "AES256", "--s2k-digest-algo", "SHA512",
    "--s2k-count", "65011712", "--compress-algo", "none", "--yes", "--output", $OutFile)
}

function Get-DecryptArgs([string]$GpgHome, [string]$InFile) {
  # Refuses data whose integrity protection is missing or broken.
  return (Get-GpgArgs $GpgHome) + @("--decrypt", "--output", "-", $InFile)
}

function Get-Sha256([string]$File) {
  return (Get-FileHash -Algorithm SHA256 $File).Hash.ToLowerInvariant()
}

# Checks every file listed in SHA256SUMS; throws on any difference or missing file.
function Test-Checksums([string]$Dir) {
  $sums = Join-Path $Dir "SHA256SUMS"
  if (-not (Test-Path $sums)) { throw "SHA256SUMS not found in $Dir" }
  $count = 0
  foreach ($line in Get-Content $sums) {
    if (-not $line.Trim()) { continue }
    $hash, $name = $line -split '\s+\*?', 2
    $file = Join-Path $Dir $name
    if (-not (Test-Path $file)) { throw "Missing from the backup: $name" }
    if ((Get-Sha256 $file) -ne $hash.ToLowerInvariant()) { throw "Checksum mismatch, the file was changed or damaged: $name" }
    $count++
  }
  return $count
}

# Decrypts the backup in memory and reads it back: the dump's table of contents and the archive's file
# list. Proves the passphrase, gpg's integrity check, and that both can be read to the end.
function Read-Backup([string]$Dir, [string]$Gpg, [string]$PgRestore, [string]$Tar, [string]$Passphrase) {
  $gpgHome = New-GpgHome $Dir
  try {
    $dump = Get-ChildItem $Dir -Filter "*.dump.gpg" | Select-Object -First 1
    if (-not $dump) { throw "No *.dump.gpg in $Dir" }
    $toc = Join-Path $gpgHome "toc.txt"
    Invoke-Pipe $Gpg (Get-DecryptArgs $gpgHome $dump.FullName) $PgRestore @("--list", "--file", $toc) -FromLine $Passphrase -DrainAll
    $entries = @(Get-Content $toc | Where-Object { $_ -and -not $_.StartsWith(";") })
    $result = [ordered]@{
      dumpEntries = $entries.Count
      tableData   = @($entries | Where-Object { $_ -match ' TABLE DATA ' }).Count
      storageFiles = 0
    }
    $archive = Join-Path $Dir "storage.tar.gpg"
    if (Test-Path $archive) {
      # gpg | tar -t, with tar's file list captured.
      $p = New-Proc $Tar @("-tvf", "-") $true $true
      $g = New-Proc $Gpg (Get-DecryptArgs $gpgHome $archive) $true $true
      Write-Line $g $Passphrase; $g.StandardInput.Close()
      $reader = $p.StandardOutput.ReadToEndAsync()
      # tar may stop before the archive's end padding; gpg is still read to the end (integrity check).
      $sink = $p.StandardInput.BaseStream; $buffer = New-Object byte[] 1048576
      while (($n = $g.StandardOutput.BaseStream.Read($buffer, 0, $buffer.Length)) -gt 0) {
        if ($sink) { try { $sink.Write($buffer, 0, $n) } catch [System.IO.IOException] { $sink = $null } }
      }
      try { $p.StandardInput.Close() } catch [System.IO.IOException] { }
      $g.WaitForExit(); $p.WaitForExit()
      if ($g.ExitCode -ne 0 -or $p.ExitCode -ne 0) { throw "The storage archive could not be read" }
      # Long listing: regular files start with "-", folders with "d".
      $result.storageFiles = @($reader.Result -split "`n" | Where-Object { $_.StartsWith("-") }).Count
    }
    return $result
  } finally {
    Remove-GpgHome $Gpg $gpgHome
  }
}
