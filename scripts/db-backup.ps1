# Dumps the database (custom format) and copies the encrypted uploads next to it.
# Password: set $env:PGPASSWORD or use pgpass; it is never passed on the command line.
param(
  [string]$HostName = "localhost",
  [int]$Port = 5432,
  [string]$Database = "helper_app",
  [string]$User = "hercare",
  [string]$StorageDir = "backend/var/storage",
  [string]$OutDir = "backups",
  [string]$PgBin = ""
)
$ErrorActionPreference = "Stop"
$dump = if ($PgBin) { Join-Path $PgBin "pg_dump.exe" } else { "pg_dump" }
$stamp = Get-Date -Format "yyyyMMdd-HHmmss"
$target = Join-Path $OutDir $stamp
New-Item -ItemType Directory -Force $target | Out-Null
& $dump -h $HostName -p $Port -U $User -Fc -f (Join-Path $target "$Database.dump") $Database
if ($LASTEXITCODE -ne 0) { throw "pg_dump failed with exit code $LASTEXITCODE" }
if (Test-Path $StorageDir) { Copy-Item -Recurse $StorageDir (Join-Path $target "storage") }
Write-Output "Backup written to $target"
Write-Output "Keep DATA_ENCRYPTION_KEY separately: the uploads and payout details cannot be read without it."
