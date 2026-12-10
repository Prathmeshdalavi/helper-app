# Checks a backup made by db-backup.ps1 without restoring it and without writing anything readable to
# disk: the checksums, the passphrase and gpg's integrity check, and that the dump and the storage
# archive read to the end and hold what manifest.json says. Run it on a schedule, and on the copy
# kept off-site. Passphrase: $env:BACKUP_PASSPHRASE.
param(
  [Parameter(Mandatory = $true)][string]$BackupDir,
  [string]$PgBin = "",
  [string]$GpgBin = ""
)
$ErrorActionPreference = "Stop"
. (Join-Path $PSScriptRoot "lib/backup-common.ps1")

$passphrase = Get-BackupPassphrase
if (-not (Test-Path $BackupDir)) { throw "Backup folder not found: $BackupDir" }
$dir = (Resolve-Path $BackupDir).Path
$checked = Test-Checksums $dir
$manifest = Get-Content -Raw (Join-Path $dir "manifest.json") | ConvertFrom-Json
$read = Read-Backup $dir (Find-Tool "gpg" $GpgBin) (Find-Tool "pg_restore" $PgBin) (Find-Tool "tar" "") $passphrase
foreach ($field in @("dumpEntries", "tableData", "storageFiles")) {
  if ($read[$field] -ne $manifest.$field) {
    throw "The backup holds $($read[$field]) $field, manifest.json says $($manifest.$field)"
  }
}
Write-Output "Backup OK: $dir"
Write-Output ("  {0} checksums match; {1} dump entries ({2} tables of data); {3} stored files; made {4}" -f `
  $checked, $read.dumpEntries, $read.tableData, $read.storageFiles, $manifest.createdUtc)
