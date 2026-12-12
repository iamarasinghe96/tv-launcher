@echo off
setlocal
cd /d "%~dp0"
title TV launcher setup

if not exist adb.exe (
  echo adb.exe is not in this folder.
  echo Put this file, tv-launcher.apk and the other .bat files inside your platform-tools folder.
  pause
  exit /b 1
)
if not exist tv-launcher.apk (
  echo tv-launcher.apk is not in this folder. Download it from the GitHub release first.
  pause
  exit /b 1
)

set TV=
if exist tv-ip.txt set /p TV=<tv-ip.txt
if "%TV%"=="" set /p TV=Type your TV's IP address (for example 192.168.1.50) and press Enter:
echo %TV%>tv-ip.txt
set DEV=%TV%:5555

echo.
echo Connecting to the TV...
adb connect %DEV%
echo.
echo Look at the TV now. If it asks "Allow USB debugging?", tick "Always allow" and press OK.
pause
adb connect %DEV% >nul

echo.
echo 1/4 Installing the launcher...
adb -s %DEV% install -r tv-launcher.apk
if errorlevel 1 (
  echo Install failed. Check that the TV is on and USB debugging is allowed, then run this again.
  pause
  exit /b 1
)

echo 2/4 Letting it read the photo folder...
adb -s %DEV% shell pm grant com.indika.tvlauncher android.permission.READ_MEDIA_IMAGES 2>nul
adb -s %DEV% shell pm grant com.indika.tvlauncher android.permission.READ_EXTERNAL_STORAGE 2>nul
adb -s %DEV% shell mkdir -p /sdcard/Pictures/TVPhotos

echo 3/4 Turning off the Google TV home screen (undo.bat turns it back on)...
adb -s %DEV% shell pm disable-user --user 0 com.google.android.apps.tv.launcherx

echo 4/4 Opening the new home screen...
adb -s %DEV% shell input keyevent KEYCODE_HOME

echo.
echo Done. Now drag your photo folder onto push-photos.bat.
pause
