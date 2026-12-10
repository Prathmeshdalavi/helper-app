# Backs up the database and the uploaded files, encrypted, with checksums, and reads the backup back
# before reporting success. Writes OutDir/<stamp>/:
#   <Database>.dump.gpg   pg_dump custom format, encrypted
#   storage.tar.gpg       the storage folder (files already sealed with DATA_ENCRYPTION_KEY), encrypted again
#   SHA256SUMS            checksums of the files above
#   manifest.json         what the backup holds, as read back from it (no personal data)
# Nothing readable is written to disk. Check a backup again later with db-backup-verify.ps1.
#
# Database password: $env:PGPASSWORD or pgpass. Backup passphrase: $env:BACKUP_PASSPHRASE.
# Neither is passed on a command line. Keep the passphrase and DATA_ENCRYPTION_KEY apart from the
# backups: both are needed to read the uploads and payout details after a restore.
param(
  [string]$HostName = "localhost",
  [int]$Port = 5432,
  [string]$Database = "helper_app",
  [string]$User = "hercare",
  [string]$StorageDir = "backend/var/storage",
  [string]$OutDir = "backups",
  [string]$PgBin = "",
  [string]$GpgBin = ""
)
$ErrorActionPreference = "Stop"
. (Join-Path $PSScriptRoot "lib/backup-common.ps1")

$passphrase = Get-BackupPassphrase
$pgDump = Find-Tool "pg_dump" $PgBin
$pgRestore = Find-Tool "pg_restore" $PgBin
$gpg = Find-Tool "gpg" $GpgBin
$tar = Find-Tool "tar" ""

$stamp = Get-Date -Format "yyyyMMdd-HHmmss"
$target = Join-Path $OutDir $stamp
New-Item -ItemType Directory -Force $target | Out-Null
$target = (Resolve-Path $target).Path
$gpgHome = New-GpgHome $target
$ok = $false
try {
  $dumpFile = Join-Path $target "$Database.dump.gpg"
  Invoke-Pipe $pgDump @("-h", $HostName, "-p", "$Port", "-U", $User, "-Fc", $Database) `
    $gpg (Get-EncryptArgs $gpgHome $dumpFile) -ToLine $passphrase
  $names = @("$Database.dump.gpg")

  $storageFiles = 0
  if (Test-Path $StorageDir) {
    $storage = (Resolve-Path $StorageDir).Path
    $storageFiles = @(Get-ChildItem -Recurse -File $storage).Count
    Invoke-Pipe $tar @("-C", $storage, "-cf", "-", ".") $gpg (Get-EncryptArgs $gpgHome (Join-Path $target "storage.tar.gpg")) -ToLine $passphrase
    $names += "storage.tar.gpg"
  } else {
    Write-Warning "Storage folder not found, only the database is backed up: $StorageDir"
  }

  $names | ForEach-Object { "{0}  {1}" -f (Get-Sha256 (Join-Path $target $_)), $_ } |
    Set-Content -Encoding ascii (Join-Path $target "SHA256SUMS")
  Remove-GpgHome $gpg $gpgHome; $gpgHome = $null

  # Read it back now, so a backup that cannot be restored is noticed today.
  $read = Read-Backup $target $gpg $pgRestore $tar $passphrase
  if ($read.storageFiles -ne $storageFiles) {
    throw "The storage archive holds $($read.storageFiles) files, the folder had $storageFiles"
  }
  [ordered]@{
    format       = 1
    database     = $Database
    createdUtc   = (Get-Date).ToUniversalTime().ToString("yyyy-MM-ddTHH:mm:ssZ")
    pgDump       = ((& $pgDump --version) -join " ")
    encryption   = "OpenPGP symmetric, AES-256, integrity protected (gpg)"
    dumpEntries  = $read.dumpEntries
    tableData    = $read.tableData
    storageFiles = $read.storageFiles
  } | ConvertTo-Json | Set-Content -Encoding utf8 (Join-Path $target "manifest.json")
  $ok = $true
} finally {
  Remove-GpgHome $gpg $gpgHome
  if (-not $ok) {
    # Leave nothing that looks like a usable backup.
    Get-ChildItem $target -File -ErrorAction SilentlyContinue | Remove-Item -Force
    Remove-Item $target -Recurse -Force -ErrorAction SilentlyContinue
  }
}
Write-Output "Backup written and read back: $target"
Write-Output ("  {0} dump entries ({1} tables of data), {2} stored files" -f $read.dumpEntries, $read.tableData, $read.storageFiles)
Write-Output "Keep BACKUP_PASSPHRASE and DATA_ENCRYPTION_KEY apart from the backups: a restore needs both."
