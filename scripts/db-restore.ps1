# Restores a dump into a NEW database. It never drops or overwrites an existing one;
# switching the application over is a deliberate, separate step (change DB_URL).
param(
  [Parameter(Mandatory = $true)][string]$DumpFile,
  [Parameter(Mandatory = $true)][string]$NewDatabase,
  [string]$HostName = "localhost",
  [int]$Port = 5432,
  [string]$User = "hercare",
  [string]$PgBin = ""
)
$ErrorActionPreference = "Stop"
if (-not (Test-Path $DumpFile)) { throw "Dump file not found: $DumpFile" }
if ($NewDatabase -notmatch '^[a-z_][a-z0-9_]{0,62}$') { throw "Use lower case letters, digits and underscores" }
$createdb = if ($PgBin) { Join-Path $PgBin "createdb.exe" } else { "createdb" }
$restore = if ($PgBin) { Join-Path $PgBin "pg_restore.exe" } else { "pg_restore" }
& $createdb -h $HostName -p $Port -U $User $NewDatabase
if ($LASTEXITCODE -ne 0) { throw "Could not create $NewDatabase (does it already exist?)" }
& $restore -h $HostName -p $Port -U $User -d $NewDatabase --no-owner --exit-on-error $DumpFile
if ($LASTEXITCODE -ne 0) { throw "pg_restore failed with exit code $LASTEXITCODE" }
Write-Output "Restored into $NewDatabase. Copy the matching storage folder to STORAGE_DIR, then point DB_URL at it."
