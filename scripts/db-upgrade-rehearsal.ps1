# Rehearses a schema upgrade on a COPY of a database. The source database is only read (pg_dump).
# Build the jar first (mvnw package). Password: set $env:PGPASSWORD or use pgpass.
# The copy is left in place for inspection; drop it yourself when you are satisfied.
param(
  [string]$HostName = "127.0.0.1",
  [int]$Port = 5432,
  [string]$User = "postgres",
  [string]$Source = "helper_app",
  [string]$Copy = "helper_app_rehearsal",
  [string]$Jar = "backend/target/helper-backend-0.0.1-SNAPSHOT.jar",
  [string]$PgBin = "C:\Program Files\PostgreSQL\18\bin",
  [int]$HttpPort = 8099
)
$ErrorActionPreference = "Stop"
if ($Copy -eq $Source -or $Copy -notlike "*rehearsal*") { throw "The copy must be a different database with 'rehearsal' in its name." }
if (-not (Test-Path $Jar)) { throw "Jar not found: $Jar" }

$conn = @("-h", $HostName, "-p", $Port, "-U", $User)
$work = Join-Path $env:TEMP ("upgrade-rehearsal-" + (Get-Date -Format "yyyyMMdd-HHmmss"))
New-Item -ItemType Directory -Force $work | Out-Null

function Invoke-Pg([string]$Tool, [string[]]$Arguments) {
  & (Join-Path $PgBin "$Tool.exe") @Arguments
  if ($LASTEXITCODE -ne 0) { throw "$Tool failed with exit code $LASTEXITCODE" }
}

function Get-RowCounts([string]$Database) {
  $sql = @'
SELECT table_name || '=' || (xpath('/row/c/text()', query_to_xml(format('select count(*) as c from %I', table_name), false, true, '')))[1]::text
  FROM information_schema.tables WHERE table_schema = 'public' AND table_type = 'BASE TABLE' ORDER BY 1
'@
  $counts = @{}
  foreach ($line in (Invoke-Pg "psql" ($conn + @("-d", $Database, "-tAc", $sql)))) {
    if ($line) { $name, $rows = $line.Split("="); $counts[$name] = [long]$rows }
  }
  return $counts
}

$dump = Join-Path $work "source.dump"
Invoke-Pg "pg_dump" ($conn + @("-Fc", "-f", $dump, $Source))
Invoke-Pg "createdb" ($conn + @($Copy))
Invoke-Pg "pg_restore" ($conn + @("--no-owner", "-d", $Copy, $dump))
$before = Get-RowCounts $Copy

# A rehearsal is a local run; the application has no default profile.
$env:SPRING_PROFILES_ACTIVE = "dev"
$env:DB_URL = "jdbc:postgresql://${HostName}:$Port/$Copy"
$env:DB_USERNAME = $User
$env:DB_PASSWORD = if ($env:PGPASSWORD) { $env:PGPASSWORD } else { "from-pgpass" }
$env:STORAGE_DIR = Join-Path $work "storage"
$log = Join-Path $work "backend.log"
$process = Start-Process java -ArgumentList @("-Xmx384m", "-jar", $Jar, "--server.port=$HttpPort") -PassThru -NoNewWindow -RedirectStandardOutput $log -RedirectStandardError (Join-Path $work "backend.err")
$started = $false
for ($i = 0; $i -lt 90 -and -not $process.HasExited; $i++) {
  Start-Sleep -Seconds 2
  if ((Test-Path $log) -and (Select-String -Path $log -Pattern "Started HelperBackendApplication" -Quiet)) { $started = $true; break }
}
if (-not $process.HasExited) { Stop-Process -Id $process.Id -Force }
if (-not $started) { throw "The backend did not start on the copy. See $log" }

$after = Get-RowCounts $Copy
$lost = $before.Keys | Where-Object { $_ -ne "flyway_schema_history" -and ($null -eq $after[$_] -or $after[$_] -lt $before[$_]) }
$version = Invoke-Pg "psql" ($conn + @("-d", $Copy, "-tAc", "select max(version::int) from flyway_schema_history where success"))
Write-Output "Tables before: $($before.Count)   after: $($after.Count)   schema version: $version"
$before.Keys | Where-Object { $before[$_] -gt 0 } | Sort-Object | ForEach-Object { Write-Output ("  {0}: {1} -> {2}" -f $_, $before[$_], $after[$_]) }
if ($lost) { throw "Rows or tables were lost: $($lost -join ', ')" }
Write-Output "No table lost any rows. The source database '$Source' was not changed. Copy kept: $Copy"
