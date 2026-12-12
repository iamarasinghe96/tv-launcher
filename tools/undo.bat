@echo off
setlocal
cd /d "%~dp0"
title Restore the Google TV home screen

set TV=
if exist tv-ip.txt set /p TV=<tv-ip.txt
if "%TV%"=="" set /p TV=Type your TV's IP address and press Enter:
set DEV=%TV%:5555

adb connect %DEV% >nul
echo Turning the Google TV home screen back on...
adb -s %DEV% shell pm enable com.google.android.apps.tv.launcherx

set /p REMOVE=Also remove the photo launcher? (y/n):
if /i "%REMOVE%"=="y" adb -s %DEV% uninstall com.indika.tvlauncher

adb -s %DEV% shell input keyevent KEYCODE_HOME
echo Done.
pause
