@echo off
setlocal EnableExtensions EnableDelayedExpansion
cd /d "%~dp0"
title Switch off TCL extras
set "ADB=%~dp0adb.exe"
set "LIST=%~dp0debloat-list.txt"
set "LOG=%~dp0debloat-log.txt"
set "DONE=%~dp0debloat-done.txt"
set /p TV=<"%~dp0tv-ip.txt"
set "DEV=%TV%:5555"

if not exist "%LIST%" (echo debloat-list.txt is missing. & pause & exit /b 1)
"%ADB%" connect %DEV% >nul 2>&1
"%ADB%" -s %DEV% get-state 2>nul | findstr /x "device" >nul || (echo The TV was not found at %TV%. & pause & exit /b 1)

echo This switches off TCL extras listed in debloat-list.txt, in 4 batches.
echo Nothing is uninstalled. undo-debloat.bat switches them all back on.
echo After each batch it checks the TV still answers on Wi-Fi.
echo.
set /p "GO=Type YES to start: "
if not "%GO%"=="YES" (echo Nothing was changed. & pause & exit /b 0)

>>"%LOG%" echo ===== %date% %time% =====
set BATCH=0
for /f "usebackq tokens=* delims=" %%L in ("%LIST%") do (
  set "LINE=%%L"
  if /i "!LINE:~0,8!"=="# Batch " (
    if !BATCH! GTR 0 call :check || goto stopped
    set /a BATCH+=1
    echo Batch !BATCH!...
  )
  if not "!LINE:~0,1!"=="#" (
    "%ADB%" -s %DEV% shell pm list packages -e !LINE! | findstr /x "package:!LINE!" >nul
    if !errorlevel!==0 (
      "%ADB%" -s %DEV% shell pm disable-user --user 0 !LINE! >>"%LOG%" 2>&1
      >>"%DONE%" echo !LINE!
      echo    off: !LINE!
    ) else (
      echo    skipped, not on this TV or already off: !LINE!
    )
  )
)
call :check || goto stopped
echo.
echo Done. Restart the TV once (unplug for 10 seconds), then check Wi-Fi, Inputs, HDMI and your apps.
echo If anything is wrong, run undo-debloat.bat.
pause
exit /b 0

:check
timeout /t 4 /nobreak >nul
"%ADB%" -s %DEV% shell echo ok 2>nul | findstr "ok" >nul && exit /b 0
"%ADB%" connect %DEV% >nul 2>&1
timeout /t 4 /nobreak >nul
"%ADB%" -s %DEV% shell echo ok 2>nul | findstr "ok" >nul && exit /b 0
exit /b 1

:stopped
echo.
echo The TV stopped answering after batch %BATCH%, so the rest was NOT done.
echo When the TV is back on Wi-Fi, run undo-debloat.bat. The apps switched off so far are in debloat-done.txt.
>>"%LOG%" echo STOPPED after batch %BATCH%
pause
exit /b 1
