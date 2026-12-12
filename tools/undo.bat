@echo off
setlocal
cd /d "%~dp0"
title Restore the Google TV home screen

set TV=
if exist tv-ip.txt set /p TV=<tv-ip.txt
if "%TV%"=="" set /p TV=Type your TV's IP address and press Enter:
set DEV=%TV%:5555

adb connect %DEV% >nul
echo Switching the Google TV home screen back on...
adb -s %DEV% shell pm enable com.google.android.tungsten.setupwraith
adb -s %DEV% shell pm enable com.google.android.apps.tv.launcherx
adb -s %DEV% shell cmd package set-home-activity com.google.android.apps.tv.launcherx/.home.HomeActivity

echo.
echo Type YES (in capitals) to also remove the photo launcher, or just press Enter to keep it installed.
set REMOVE=
set /p REMOVE=Remove it?
if "%REMOVE%"=="YES" adb -s %DEV% uninstall com.indika.tvlauncher

adb -s %DEV% shell input keyevent KEYCODE_HOME
echo Done.
pause
