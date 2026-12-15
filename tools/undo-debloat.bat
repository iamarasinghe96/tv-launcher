@echo off
setlocal EnableExtensions EnableDelayedExpansion
cd /d "%~dp0"
title Switch TCL extras back on
set "ADB=%~dp0adb.exe"
set "LIST=%~dp0debloat-list.txt"
set /p TV=<"%~dp0tv-ip.txt"
set "DEV=%TV%:5555"

"%ADB%" connect %DEV% >nul 2>&1
echo Switching back on everything in debloat-list.txt...
for /f "usebackq tokens=* delims=" %%L in ("%LIST%") do (
  set "LINE=%%L"
  if not "!LINE:~0,1!"=="#" (
    "%ADB%" -s %DEV% shell pm enable !LINE! >nul 2>&1 && echo    on: !LINE!
  )
)
if exist "%~dp0debloat-done.txt" del "%~dp0debloat-done.txt"
echo Done. Restart the TV once.
pause
