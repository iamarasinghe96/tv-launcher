@echo off
setlocal
cd /d "%~dp0"
title TV launcher diagnosis

set TV=
if exist tv-ip.txt set /p TV=<tv-ip.txt
if "%TV%"=="" set /p TV=Type your TV's IP address and press Enter:
echo %TV%>tv-ip.txt
set DEV=%TV%:5555
set OUT=diagnosis.txt

adb connect %DEV%
echo.
echo Part 1 of 2: reading the TV's records (nothing is changed)...

echo ===== DEVICE ===== > %OUT%
adb -s %DEV% shell getprop ro.product.model >> %OUT% 2>&1
adb -s %DEV% shell getprop ro.build.version.release >> %OUT% 2>&1
adb -s %DEV% shell getprop ro.build.version.sdk >> %OUT% 2>&1

echo. >> %OUT%
echo ===== APPS THAT CAN ACT AS HOME ===== >> %OUT%
adb -s %DEV% shell cmd package query-activities --brief -a android.intent.action.MAIN -c android.intent.category.HOME >> %OUT% 2>&1

echo. >> %OUT%
echo ===== HOME THE TV USES NOW ===== >> %OUT%
adb -s %DEV% shell cmd package resolve-activity --brief -a android.intent.action.MAIN -c android.intent.category.HOME >> %OUT% 2>&1

echo. >> %OUT%
echo ===== DISABLED APPS ===== >> %OUT%
adb -s %DEV% shell pm list packages -d >> %OUT% 2>&1

echo. >> %OUT%
echo ===== CRASH RECORDS (kept across restarts) ===== >> %OUT%
adb -s %DEV% shell dumpsys dropbox --print data_app_crash >> %OUT% 2>&1
adb -s %DEV% shell dumpsys dropbox --print system_app_crash >> %OUT% 2>&1
adb -s %DEV% shell dumpsys dropbox --print data_app_anr >> %OUT% 2>&1
adb -s %DEV% shell dumpsys dropbox --print system_app_anr >> %OUT% 2>&1

echo.
echo Part 2 of 2: opening the photo launcher as a normal app.
echo This does NOT change your home screen. Watch the TV for about 10 seconds.

if not exist tv-launcher.apk (
  echo tv-launcher.apk is not in this folder, so part 2 is skipped. >> %OUT%
  echo tv-launcher.apk not found here, skipping part 2.
  goto done
)

echo. >> %OUT%
echo ===== TEST: INSTALL ===== >> %OUT%
adb -s %DEV% install -r tv-launcher.apk >> %OUT% 2>&1
adb -s %DEV% shell pm grant com.indika.tvlauncher android.permission.READ_MEDIA_IMAGES >> %OUT% 2>&1
adb -s %DEV% shell pm grant com.indika.tvlauncher android.permission.READ_EXTERNAL_STORAGE >> %OUT% 2>&1
adb -s %DEV% logcat -c

echo. >> %OUT%
echo ===== TEST: OPEN ===== >> %OUT%
adb -s %DEV% shell am start -W -n com.indika.tvlauncher/.MainActivity >> %OUT% 2>&1
timeout /t 10 /nobreak >nul
adb -s %DEV% exec-out screencap -p > launcher-screen.png

echo. >> %OUT%
echo ===== TEST: IS IT STILL RUNNING ===== >> %OUT%
adb -s %DEV% shell pidof com.indika.tvlauncher >> %OUT% 2>&1
adb -s %DEV% shell dumpsys activity activities | findstr /i "mResumedActivity topResumedActivity" >> %OUT% 2>&1

echo. >> %OUT%
echo ===== TEST: ERRORS ===== >> %OUT%
adb -s %DEV% logcat -d -b crash >> %OUT% 2>&1
adb -s %DEV% logcat -d | findstr /i "tvlauncher AndroidRuntime FATAL" >> %OUT% 2>&1

echo. >> %OUT%
echo ===== TEST: PHOTO FOLDER ===== >> %OUT%
adb -s %DEV% shell ls -la /sdcard/Pictures/TVPhotos >> %OUT% 2>&1

adb -s %DEV% shell input keyevent KEYCODE_HOME

:done
echo.
echo Finished. Send these back in the chat:
echo   %~dp0diagnosis.txt
echo   %~dp0launcher-screen.png
echo Also say what you saw on the TV during part 2.
pause
