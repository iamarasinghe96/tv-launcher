@echo off
setlocal
cd /d "%~dp0"
title Set the profile picture

set TV=
if exist tv-ip.txt set /p TV=<tv-ip.txt
if "%TV%"=="" set /p TV=Type your TV's IP address and press Enter:
echo %TV%>tv-ip.txt
set DEV=%TV%:5555

set PIC=%~1
if "%PIC%"=="" set /p PIC=Drag your picture into this window and press Enter:
set PIC=%PIC:"=%

if not exist "%PIC%" (
  echo That picture was not found: %PIC%
  pause
  exit /b 1
)

adb connect %DEV% >nul
echo Sending the picture to the TV...
adb -s %DEV% shell rm -f /sdcard/Pictures/TVPhotos/profile.*
adb -s %DEV% push "%PIC%" /sdcard/Pictures/TVPhotos/profile.jpg
if errorlevel 1 (
  echo Copy failed. Check the TV is on, then try again.
  pause
  exit /b 1
)

echo Restarting the home screen...
adb -s %DEV% shell am force-stop com.indika.tvlauncher
adb -s %DEV% shell input keyevent KEYCODE_HOME
echo Done.
pause
