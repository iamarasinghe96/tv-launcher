@echo off
setlocal
cd /d "%~dp0"
title TV launcher setup

set PKG=com.indika.tvlauncher
set OURS=com.indika.tvlauncher/.MainActivity
set GOOGLE=com.google.android.apps.tv.launcherx
set RECOVERY=com.google.android.tungsten.setupwraith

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

echo Connecting to the TV...
adb connect %DEV%
echo If the TV asks "Allow USB debugging?", tick "Always allow" and press OK.
pause
adb connect %DEV% >nul

echo.
echo 1. Installing the launcher...
adb -s %DEV% install -r tv-launcher.apk
if errorlevel 1 (
  echo Install failed. Nothing on the TV was changed.
  pause
  exit /b 1
)
adb -s %DEV% shell pm grant %PKG% android.permission.READ_EXTERNAL_STORAGE 2>nul
adb -s %DEV% shell pm grant %PKG% android.permission.READ_MEDIA_IMAGES 2>nul
adb -s %DEV% shell mkdir -p /sdcard/Pictures/TVPhotos

echo.
echo 2. Checking the launcher opens...
adb -s %DEV% shell am start -W -n %OURS% | findstr /c:"Status: ok" >nul
if errorlevel 1 (
  echo The launcher did not open. Your home screen was NOT changed.
  pause
  exit /b 1
)
timeout /t 4 /nobreak >nul
adb -s %DEV% shell pidof %PKG% >nul
if errorlevel 1 (
  echo The launcher closed by itself. Your home screen was NOT changed.
  pause
  exit /b 1
)

echo.
echo 3. Asking Android to use it as the home screen (Google's stays switched on)...
adb -s %DEV% shell cmd package set-home-activity %OURS%
call :check_home
if "%HOMEOK%"=="1" goto success

echo    Google TV ignored that, so its home screen has to be switched off.
echo 4. Switching off Google's home screen and checking what Home opens now...
adb -s %DEV% shell pm disable-user --user 0 %GOOGLE%
adb -s %DEV% shell cmd package set-home-activity %OURS%
call :check_home
if "%HOMEOK%"=="1" goto success

echo    Google TV's hidden recovery screen is next in line, so it has to be switched off too.
echo 5. Switching off the hidden recovery screen and checking again...
adb -s %DEV% shell pm disable-user --user 0 %RECOVERY%
adb -s %DEV% shell cmd package set-home-activity %OURS%
call :check_home
if "%HOMEOK%"=="1" goto success

echo.
echo    Home would still NOT open the launcher, so the change is being undone now.
adb -s %DEV% shell pm enable %RECOVERY%
adb -s %DEV% shell pm enable %GOOGLE%
set UNDONE=0
adb -s %DEV% get-state 2>nul | findstr /x "device" >nul
if not errorlevel 1 (
  adb -s %DEV% shell pm list packages -d > disabled-check.txt 2>&1
  findstr /c:"%GOOGLE%" disabled-check.txt >nul || set UNDONE=1
)
if "%UNDONE%"=="0" (
  echo    WARNING: the TV did not respond, so the undo may NOT have worked.
  echo    Wait a minute, then run undo.bat.
  pause
  exit /b 1
)
echo    Your normal Google TV home screen is back. Send diagnosis.txt from diagnose.bat to Claude.
adb -s %DEV% shell input keyevent KEYCODE_HOME
pause
exit /b 1

:success
echo.
echo Home now opens the photo launcher.
adb -s %DEV% shell input keyevent KEYCODE_HOME
echo Done. If anything looks wrong, run undo.bat.
pause
exit /b 0

:check_home
set HOMEOK=0
rem Switching Google apps off can drop the ADB link for a moment, so reconnect first.
timeout /t 3 /nobreak >nul
adb disconnect %DEV% >nul 2>&1
adb connect %DEV% >nul 2>&1
timeout /t 2 /nobreak >nul
adb -s %DEV% shell cmd package resolve-activity --brief -a android.intent.action.MAIN -c android.intent.category.HOME > home-check.txt 2>&1
findstr /c:"%OURS%" home-check.txt >nul && set HOMEOK=1
echo    Home currently opens:
type home-check.txt
exit /b 0
