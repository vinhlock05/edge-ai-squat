# Launch the standard wrapper using a relative classpath. On Windows, cmd.exe can
# corrupt non-ASCII characters in an absolute classpath from gradlew.bat.
$ErrorActionPreference = 'Stop'
$a01Java = if ($env:JAVA_HOME) { Join-Path $env:JAVA_HOME 'bin\java.exe' } else { 'java' }
Push-Location -LiteralPath $PSScriptRoot
try {
    & $a01Java '-Dorg.gradle.appname=gradlew' -classpath '.\gradle\wrapper\gradle-wrapper.jar' org.gradle.wrapper.GradleWrapperMain @args
    $a01ExitCode = $LASTEXITCODE
} finally {
    Pop-Location
}
exit $a01ExitCode
