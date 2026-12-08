# Runs the whole backend test suite against a brand new database, then drops that database.
# It only ever creates and drops a database it named itself (hercare_test_<time>_<n>), so it cannot
# touch your own data.
#
#   .\scripts\test-isolated.ps1 -Port 5432 -User postgres          (set $env:PGPASSWORD first if needed)
#   .\scripts\test-isolated.ps1 -Port 5434 -User hercare -Runs 3
#
# -JavaHome runs the build on another JDK (for example a JDK 21) without changing your system setup.
param(
  [string]$DbHost = "127.0.0.1",
  [int]$Port = 5432,
  [string]$User = "postgres",
  [int]$Runs = 1,
  [string]$JavaHome,
  [string]$PgBin
)
$ErrorActionPreference = "Stop"
if (-not $PgBin) {
  $PgBin = Get-ChildItem "C:\Program Files\PostgreSQL" -Directory -ErrorAction SilentlyContinue |
    Sort-Object { [int]$_.Name } -Descending | Select-Object -First 1 | ForEach-Object { Join-Path $_.FullName "bin" }
}
if (-not $PgBin) { throw "PostgreSQL tools not found. Pass -PgBin." }
if ($JavaHome) { $env:JAVA_HOME = $JavaHome }
# See run-backend.ps1: works around a loopback problem on some Windows builds.
$env:JAVA_TOOL_OPTIONS = "-Djdk.net.unixdomain.tmpdir=C:\no-such-dir-for-nio"

Set-Location (Join-Path $PSScriptRoot "..\backend")
$stamp = Get-Date -Format "yyyyMMddHHmmss"
$failed = 0
for ($run = 1; $run -le $Runs; $run++) {
  $name = "hercare_test_${stamp}_$run"
  & "$PgBin\createdb.exe" -h $DbHost -p $Port -U $User -w $name
  if ($LASTEXITCODE -ne 0) { throw "Could not create $name" }
  try {
    $env:TEST_DB_URL = "jdbc:postgresql://${DbHost}:$Port/$name"
    $env:TEST_DB_USER = $User
    $env:TEST_DB_PASSWORD = if ($env:PGPASSWORD) { $env:PGPASSWORD } else { "unused" }
    Write-Host "Run $run of $Runs on a new database $name"
    # Java writes notices to stderr; that must not count as a failure.
    $ErrorActionPreference = "Continue"
    .\mvnw.cmd -B -q clean verify
    if ($LASTEXITCODE -ne 0) { $failed++ }
  } finally {
    $ErrorActionPreference = "Stop"
    & "$PgBin\dropdb.exe" -h $DbHost -p $Port -U $User -w --if-exists $name
  }
}
Write-Host "$($Runs - $failed) of $Runs runs passed"
if ($failed) { exit 1 }
