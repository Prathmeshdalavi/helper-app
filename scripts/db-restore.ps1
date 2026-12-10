# Restores a backup into a NEW database. It never drops or overwrites an existing database or folder;
# switching the application over is a deliberate, separate step (change DB_URL and STORAGE_DIR).
#
#   Encrypted backup from db-backup.ps1 (checksums are checked first; passphrase: $env:BACKUP_PASSPHRASE):
#     db-restore.ps1 -BackupDir backups\<stamp> -NewDatabase helper_app_restored -StorageDir <new empty folder>
#   Older unencrypted dump:
#     db-restore.ps1 -DumpFile backups\<stamp>\helper_app.dump -NewDatabase helper_app_restored
#
# The restored backend also needs the DATA_ENCRYPTION_KEY the data was sealed with; it refuses to
# start with any other key.
param(
  [string]$BackupDir = "",
  [string]$DumpFile = "",
  [Parameter(Mandatory = $true)][string]$NewDatabase,
  [string]$StorageDir = "",
  [string]$HostName = "localhost",
  [int]$Port = 5432,
  [string]$User = "hercare",
  [string]$PgBin = "",
  [string]$GpgBin = ""
)
$ErrorActionPreference = "Stop"
. (Join-Path $PSScriptRoot "lib/backup-common.ps1")

if (($BackupDir -eq "") -eq ($DumpFile -eq "")) { throw "Give either -BackupDir or -DumpFile" }
if ($NewDatabase -notmatch '^[a-z_][a-z0-9_]{0,62}$') { throw "Use lower case letters, digits and underscores" }
if ($StorageDir -and (Test-Path $StorageDir) -and (Get-ChildItem -Force $StorageDir | Select-Object -First 1)) {
  throw "The storage folder is not empty; give a new one: $StorageDir"
}
$createdb = Find-Tool "createdb" $PgBin
$pgRestore = Find-Tool "pg_restore" $PgBin
$conn = @("-h", $HostName, "-p", "$Port", "-U", $User)

if ($DumpFile) {
  if (-not (Test-Path $DumpFile)) { throw "Dump file not found: $DumpFile" }
  & $createdb @conn $NewDatabase
  if ($LASTEXITCODE -ne 0) { throw "Could not create $NewDatabase (does it already exist?)" }
  & $pgRestore @conn -d $NewDatabase --no-owner --exit-on-error $DumpFile
  if ($LASTEXITCODE -ne 0) { throw "pg_restore failed with exit code $LASTEXITCODE" }
  Write-Output "Restored into $NewDatabase. Copy the matching storage folder to STORAGE_DIR, then point DB_URL at it."
  return
}

$passphrase = Get-BackupPassphrase
$gpg = Find-Tool "gpg" $GpgBin
if (-not (Test-Path $BackupDir)) { throw "Backup folder not found: $BackupDir" }
$dir = (Resolve-Path $BackupDir).Path
$checked = Test-Checksums $dir
$dump = Get-ChildItem $dir -Filter "*.dump.gpg" | Select-Object -First 1
if (-not $dump) { throw "No *.dump.gpg in $dir" }
$archive = Join-Path $dir "storage.tar.gpg"
if ((Test-Path $archive) -and -not $StorageDir) { throw "This backup has uploaded files: give -StorageDir, a new empty folder" }

# gpg checks integrity only at the end of a file, so read the whole backup once before creating anything:
# a damaged or altered backup is refused without leaving a half-restored database behind.
$read = Read-Backup $dir $gpg $pgRestore (Find-Tool "tar" "") $passphrase
$manifest = Join-Path $dir "manifest.json"
if (Test-Path $manifest) {
  $expected = Get-Content -Raw $manifest | ConvertFrom-Json
  foreach ($field in @("dumpEntries", "tableData", "storageFiles")) {
    if ($read[$field] -ne $expected.$field) { throw "The backup holds $($read[$field]) $field, manifest.json says $($expected.$field)" }
  }
}

& $createdb @conn $NewDatabase
if ($LASTEXITCODE -ne 0) { throw "Could not create $NewDatabase (does it already exist?)" }
$gpgHome = New-GpgHome $dir
$done = $false
try {
  # pg_restore reads the dump from the pipe, in order; nothing readable touches the disk.
  Invoke-Pipe $gpg (Get-DecryptArgs $gpgHome $dump.FullName) $pgRestore ($conn + @("-d", $NewDatabase, "--no-owner", "--exit-on-error")) -FromLine $passphrase
  $files = 0
  if (Test-Path $archive) {
    New-Item -ItemType Directory -Force $StorageDir | Out-Null
    $storage = (Resolve-Path $StorageDir).Path
    Invoke-Pipe $gpg (Get-DecryptArgs $gpgHome $archive) (Find-Tool "tar" "") @("-C", $storage, "-xf", "-") -FromLine $passphrase
    $files = @(Get-ChildItem -Recurse -File $storage).Count
    if ($files -ne $read.storageFiles) { throw "Restored $files stored files, the backup holds $($read.storageFiles)" }
  }
  $done = $true
} finally {
  Remove-GpgHome $gpg $gpgHome
  if (-not $done) {
    Write-Warning "The restore did not finish. Do not use $NewDatabase$(if ($StorageDir) { " or $StorageDir" }); drop them and start again."
  }
}
Write-Output "Restored into $NewDatabase ($checked checksums matched, $files stored files)."
Write-Output "Next: set DB_URL to it, STORAGE_DIR to $StorageDir, and the DATA_ENCRYPTION_KEY of the backed-up system."
