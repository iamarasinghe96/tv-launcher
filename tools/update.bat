@echo off
setlocal
cd /d "%~dp0"
title Update the TV launcher

set TV=
if exist tv-ip.txt set /p TV=<tv-ip.txt
if "%TV%"=="" set /p TV=Type your TV's IP address and press Enter:
echo %TV%>tv-ip.txt
set DEV=%TV%:5555

if not exist tv-launcher.apk (
  echo tv-launcher.apk is not in this folder. Download the new one from the GitHub release first.
  pause
  exit /b 1
)

adb connect %DEV% >nul
echo Installing the new version (your app order, photos and settings are kept)...
adb -s %DEV% install -r tv-launcher.apk
if errorlevel 1 (
  echo Update failed. The old version is still installed and working.
  pause
  exit /b 1
)
adb -s %DEV% shell am force-stop com.indika.tvlauncher
adb -s %DEV% shell input keyevent KEYCODE_HOME
echo Done.
pause
