@echo off
setlocal
cd /d "%~dp0"
title Send photos to the TV

set TV=
if exist tv-ip.txt set /p TV=<tv-ip.txt
if "%TV%"=="" set /p TV=Type your TV's IP address and press Enter:
echo %TV%>tv-ip.txt
set DEV=%TV%:5555

set SRC=%~1
if "%SRC%"=="" set /p SRC=Drag your photo folder into this window and press Enter:
set SRC=%SRC:"=%

if not exist "%SRC%\" (
  echo That folder was not found: %SRC%
  pause
  exit /b 1
)

adb connect %DEV% >nul
echo Copying photos from %SRC% to the TV. Large folders take a few minutes...
adb -s %DEV% shell mkdir -p /sdcard/Pictures/TVPhotos
adb -s %DEV% push "%SRC%\." /sdcard/Pictures/TVPhotos/
if errorlevel 1 (
  echo Copy failed. Check the TV is on, then try again.
  pause
  exit /b 1
)

echo Restarting the home screen so it picks up the new photos...
adb -s %DEV% shell am force-stop com.indika.tvlauncher
adb -s %DEV% shell input keyevent KEYCODE_HOME

echo.
echo Done.
pause
