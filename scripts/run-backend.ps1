# Runs the backend locally (dev profile). Set DB_URL, DB_USERNAME, DB_PASSWORD or ADMIN_PHONES first to
# override the defaults in application.properties / application-dev.properties.
#
# The JVM option below works around "Unable to establish loopback connection" (Java's Unix domain
# sockets fail on some Windows builds): pointing it at a folder that does not exist makes Java use
# ordinary loopback TCP instead. It has no other effect.
param([switch]$Test)
$ErrorActionPreference = "Stop"
Set-Location (Join-Path $PSScriptRoot "..\backend")
if ($Test) {
  if (-not $env:TEST_DB_URL) { throw "Set TEST_DB_URL, TEST_DB_USER and TEST_DB_PASSWORD (a database whose name contains 'test')." }
  .\mvnw.cmd -B verify
} else {
  # The application has no default profile. This script is for your own computer only.
  if (-not $env:SPRING_PROFILES_ACTIVE) { $env:SPRING_PROFILES_ACTIVE = "dev" }
  .\mvnw.cmd spring-boot:run "-Dspring-boot.run.jvmArguments=-Djdk.net.unixdomain.tmpdir=C:\no-such-dir-for-nio"
}
exit $LASTEXITCODE
