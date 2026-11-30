param([switch]$DeviceTests)
$ErrorActionPreference = 'Stop'
$taskProjectRoot = Split-Path -Parent $PSScriptRoot
# Select a compatible configured/downloaded JDK without depending on one user's installation name.
$taskJavaCandidates = @($env:JAVA_HOME) + @(Get-ChildItem -LiteralPath (Join-Path $env:USERPROFILE '.jdks') -Directory -ErrorAction SilentlyContinue | Sort-Object Name -Descending | Select-Object -ExpandProperty FullName)
$taskCompatibleJavaFound = $false
foreach ($taskJavaCandidate in $taskJavaCandidates) {
    if ($taskJavaCandidate -and (Test-Path -LiteralPath (Join-Path $taskJavaCandidate 'bin\java.exe'))) {
        # The JDK release file also works in Windows PowerShell, where java -version's stderr can become a terminating error.
        $taskJavaRelease = Join-Path $taskJavaCandidate 'release'
        $taskJavaVersion = if (Test-Path -LiteralPath $taskJavaRelease) { Get-Content -LiteralPath $taskJavaRelease -Raw } else { '' }
        if ($taskJavaVersion -match 'JAVA_VERSION="(17|18|19|20|21|22|23)([."])') { $env:JAVA_HOME = $taskJavaCandidate; $taskCompatibleJavaFound = $true; break }
    }
}
if (-not $taskCompatibleJavaFound) { throw 'Set JAVA_HOME to JDK 17 or 21, or select one in Android Studio Gradle settings.' }
$env:GRADLE_USER_HOME = Join-Path $taskProjectRoot '.gradle-user-home'
$taskBuildTasks = @(':app:assembleDebug', ':app:testDebugUnitTest', ':app:lintDebug', ':app:assembleDebugAndroidTest')
if ($DeviceTests) { $taskBuildTasks += ':app:connectedDebugAndroidTest' }
Push-Location $taskProjectRoot
try {
    & .\gradlew.bat @taskBuildTasks --console=plain --no-daemon
    if ($LASTEXITCODE -ne 0) { throw "Build/checks failed with exit code $LASTEXITCODE" }
} finally { Pop-Location }
