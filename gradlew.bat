@echo off
setlocal
set APP_HOME=%~dp0
set WRAPPER_JAR=%APP_HOME%gradle\wrapper\gradle-wrapper.jar
set WRAPPER_URL=https://raw.githubusercontent.com/gradle/gradle/v9.6.0/gradle/wrapper/gradle-wrapper.jar
set WRAPPER_SHA256=497c8c2a7e5031f6aa847f88104aa80a93532ec32ee17bdb8d1d2f67a194a9c7

if not exist "%WRAPPER_JAR%" (
  powershell -NoProfile -ExecutionPolicy Bypass -Command "$ErrorActionPreference='Stop'; $ProgressPreference='SilentlyContinue'; Invoke-WebRequest -Uri '%WRAPPER_URL%' -OutFile '%WRAPPER_JAR%.tmp'; Move-Item -Force '%WRAPPER_JAR%.tmp' '%WRAPPER_JAR%'"
  if errorlevel 1 exit /b 1
)

powershell -NoProfile -ExecutionPolicy Bypass -Command "$ErrorActionPreference='Stop'; $sha=[System.Security.Cryptography.SHA256]::Create(); $stream=[System.IO.File]::OpenRead('%WRAPPER_JAR%'); try { $hash=([BitConverter]::ToString($sha.ComputeHash($stream))).Replace('-','').ToLowerInvariant() } finally { $stream.Dispose(); $sha.Dispose() }; if ($hash -ne '%WRAPPER_SHA256%') { throw 'Gradle wrapper SHA-256 mismatch; refusing to run' }"
if errorlevel 1 exit /b 1

rem The Windows java launcher decodes command-line arguments with the ANSI code
rem page (sun.jnu.encoding). An absolute classpath under a non-ASCII checkout
rem path (for example a Cyrillic user folder) arrives as '?' and the wrapper
rem main class cannot be loaded. Use a project-relative classpath whenever the
rem caller is already inside the project directory.
set WRAPPER_CLASSPATH=%WRAPPER_JAR%
if /i "%CD%\"=="%APP_HOME%" set WRAPPER_CLASSPATH=gradle\wrapper\gradle-wrapper.jar

java %JAVA_OPTS% %GRADLE_OPTS% -Dorg.gradle.appname=gradlew -classpath "%WRAPPER_CLASSPATH%" org.gradle.wrapper.GradleWrapperMain %*
exit /b %ERRORLEVEL%
