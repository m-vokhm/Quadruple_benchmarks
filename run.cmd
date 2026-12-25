@echo off
rem Runs the benchmarks on Windows, like run.sh on Linux, and saves the log, the results and the tables
rem into runs\<YYYY_MM_DD>\ (see RunBenchmarks). The cooling of the CPU between the benchmarks works only
rem on Linux (it reads the sensors of the CPU); here the benchmarks run one after another without it.
rem
rem Usage: run.cmd [-Q <Quadruple version>] [JMH options and benchmark names]
rem   -Q  the version of Quadruple to test (1.7.1 and later are taken from Maven Central, the earlier ones
rem       must be in the local Maven repository); by default, the version set in pom.xml.
rem       The jar for it is built if it does not exist.
rem Options for RunBenchmarks itself (system properties) go into JAVA_OPTS, e.g.
rem   set JAVA_OPTS=-Dcooling=off
rem Examples:
rem   run.cmd                                   all the benchmarks
rem   run.cmd -prof gc ParseBench               parsing only, with the allocation profiler
rem   run.cmd -Q 1.3.1 QuadArithmeticBench      the arithmetic of Quadruple 1.3.1

setlocal
cd /d "%~dp0"

rem The default version: the line <quadruple.version>1.7.1</quadruple.version> of pom.xml
for /f "tokens=3 delims=<>" %%v in ('findstr /c:"<quadruple.version>" pom.xml') do set "version=%%v"

rem All the arguments go to RunBenchmarks, except -Q <version>
set "args=%*"
if /i "%~1"=="-Q" (
  set "version=%~2"
  if "%~3"=="" (set "args=") else (call set "args=%%args:*%~2 =%%")
)

rem The version as a number, e.g. 1.3.1 -> 10301 (a suffix such as -SNAPSHOT is ignored)
for /f "tokens=1-3 delims=.-" %%a in ("%version%") do set /a "vnum=%%a*10000+%%b*100+%%c"

set "jar=target\benchmarks-%version%.jar"
if exist "%jar%" goto run

echo Building %jar%
rem The versions before 1.4.0 don't have QuadValue, those before 1.6.0 don't have the whole QuadMath
set "profile="
if %vnum% lss 10600 set "profile=-P before-1.6"
if %vnum% lss 10400 set "profile=-P before-1.4"
rem There may be classes that use QuadValue or QuadMath
if defined profile (
  if exist target\classes rmdir /s /q target\classes
  if exist target\generated-sources rmdir /s /q target\generated-sources
)
rem Maven Central has the versions from 1.7.1, the earlier ones exist only under the old coordinates
set "coords="
if %vnum% lss 10701 set "coords=-Dquadruple.groupId=com.mvohm.quadruple -Dquadruple.artifactId=Quadruple"
call mvn -q package -Dquadruple.version=%version% %profile% %coords%
if errorlevel 1 exit /b 1

:run
java %JAVA_OPTS% -cp "%jar%" com.mvohm.quadruple.quadruple_benchmark.RunBenchmarks %args%
