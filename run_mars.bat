@echo off
setlocal
pushd "%~dp0MARS-MIPS"
echo Compiling sources to "%~dp0classes"...
if not exist "%~dp0classes" mkdir "%~dp0classes"
javac -encoding UTF-8 -nowarn -J-Xshare:off -d "%~dp0classes" @sources.txt
if %ERRORLEVEL% neq 0 (
  echo Compilation failed with %ERRORLEVEL%.
  pause
  popd
  exit /b %ERRORLEVEL%
)
echo Copying MARS runtime resources...
copy /Y "%~dp0MARS-MIPS\Config.properties" "%~dp0classes\" >nul
copy /Y "%~dp0MARS-MIPS\PseudoOps.txt" "%~dp0classes\" >nul
copy /Y "%~dp0MARS-MIPS\Settings.properties" "%~dp0classes\" >nul
copy /Y "%~dp0MARS-MIPS\Syscall.properties" "%~dp0classes\" >nul
copy /Y "%~dp0MARS-MIPS\*.xml" "%~dp0classes\" >nul
xcopy /E /I /Y /Q "%~dp0MARS-MIPS\images" "%~dp0classes\images" >nul
xcopy /E /I /Y /Q "%~dp0MARS-MIPS\help" "%~dp0classes\help" >nul
xcopy /E /I /Y /Q "%~dp0MARS-MIPS\mars\simulator\pipeline\samples" "%~dp0classes\mars\simulator\pipeline\samples" >nul
popd
echo Launching MARS (from compiled classes)...
java -cp "%~dp0classes" Mars %*
endlocal
