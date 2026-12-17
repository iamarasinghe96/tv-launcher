@echo off
setlocal EnableExtensions
cd /d "%~dp0"
title Family Home TV launcher

rem ================= Settings you can change =================
set "PHOTOS=D:\Downloads\Photos-1-001"
set "VISION=D:\Downloads\VisionBoard"
rem ===========================================================

set "REPO=https://github.com/iamarasinghe96/tv-launcher/releases/download/latest"
set "PKG=com.indika.tvlauncher"
set "SERVICE=com.indika.tvlauncher/com.indika.tvlauncher.HomeButtonService"
set "GOOGLE=com.google.android.apps.tv.launcherx"
set "RECOVERY=com.google.android.tungsten.setupwraith"
set "LOG=%~dp0tv-launcher-log.txt"
set "TMPF=%~dp0last-output.txt"

>>"%LOG%" echo.
>>"%LOG%" echo ==================== %date% %time% ====================

rem ---------- 1. Update this file to the newest version ----------
if /i "%~1"=="updated" goto updated
call :say Checking for a newer version of this file...
curl -fsSL -o "%~dp0tv-launcher.new.bat" "%REPO%/tv-launcher.bat" >>"%LOG%" 2>&1
if exist "%~dp0tv-launcher.new.bat" for %%F in ("%~dp0tv-launcher.new.bat") do if %%~zF LSS 2000 del "%~dp0tv-launcher.new.bat"
if not exist "%~dp0tv-launcher.new.bat" (
  call :say    Could not check for updates, carrying on with this version.
  goto updated
)
fc /b "%~dp0tv-launcher.new.bat" "%~f0" >nul 2>&1
if errorlevel 1 (
  call :say    Found a newer version, restarting with it...
  copy /y "%~dp0tv-launcher.new.bat" "%~f0" >nul & del "%~dp0tv-launcher.new.bat" & "%~f0" updated & exit /b
)
del "%~dp0tv-launcher.new.bat"
:updated

echo.
echo   1 = Install or update the photo launcher  [default]
echo   2 = Go back to the normal Google TV home screen
echo.
set "MODE=1"
set /p "MODE=Type 1 or 2 and press Enter: "
>>"%LOG%" echo Mode chosen: %MODE%

rem ---------- 2. Make sure ADB is here ----------
set "ADB="
if exist "%~dp0adb.exe" set "ADB=%~dp0adb.exe"
if not defined ADB if exist "%~dp0platform-tools\adb.exe" set "ADB=%~dp0platform-tools\adb.exe"
if not defined ADB (
  call :say Downloading ADB from Google, one time only...
  curl -fsSL -o "%~dp0platform-tools.zip" "https://dl.google.com/android/repository/platform-tools-latest-windows.zip" >>"%LOG%" 2>&1
  tar -xf "%~dp0platform-tools.zip" -C "%~dp0" >>"%LOG%" 2>&1
  del "%~dp0platform-tools.zip" >nul 2>&1
  if exist "%~dp0platform-tools\adb.exe" set "ADB=%~dp0platform-tools\adb.exe"
)
if not defined ADB (
  call :say Could not find or download adb.exe. See %LOG%
  goto finish_fail
)

rem ---------- 3. Connect to the TV ----------
:connect
set "TV="
if exist "%~dp0tv-ip.txt" set /p TV=<"%~dp0tv-ip.txt"
if defined TV (
  call :say Connecting to the TV at %TV%...
  "%ADB%" connect %TV%:5555 >"%TMPF%" 2>&1
  type "%TMPF%" >>"%LOG%"
  findstr /c:"connected to" "%TMPF%" >nul && goto connected
)
echo.
call :say The TV was not found at "%TV%".
echo   Check the TV is switched on and connected to Wi-Fi.
echo   Its address is in: Settings - Network and Internet - your Wi-Fi network - IP address.
set "TV="
set /p "TV=Type the TV's IP address and press Enter: "
if not defined TV goto finish_fail
>"%~dp0tv-ip.txt" echo %TV%
goto connect

:connected
set "DEV=%TV%:5555"
set /a TRIES=0
:auth
"%ADB%" -s %DEV% get-state >"%TMPF%" 2>&1
findstr /x "device" "%TMPF%" >nul && goto authed
set /a TRIES+=1
if %TRIES%==1 call :say Look at the TV: if it asks "Allow USB debugging?", tick Always allow and press OK.
if %TRIES% GEQ 30 (
  call :say The TV did not allow the connection.
  type "%TMPF%" >>"%LOG%"
  goto finish_fail
)
timeout /t 2 /nobreak >nul
"%ADB%" connect %DEV% >nul 2>&1
goto auth
:authed
call :say    Connected.
>>"%LOG%" echo --- TV details ---
"%ADB%" -s %DEV% shell getprop ro.product.model >>"%LOG%" 2>&1
"%ADB%" -s %DEV% shell getprop ro.build.version.release >>"%LOG%" 2>&1

>>"%LOG%" echo --- Recent launcher crashes and freezes ---
"%ADB%" -s %DEV% shell dumpsys dropbox --print data_app_crash > "%TMPF%" 2>&1
"%ADB%" -s %DEV% shell dumpsys dropbox --print data_app_anr >> "%TMPF%" 2>&1
findstr /i /c:"tvlauncher" /c:"Exception" /c:"Caused by" /c:"at com.indika" /c:"Drop box" "%TMPF%" >>"%LOG%"
>>"%LOG%" echo --- Launcher memory ---
"%ADB%" -s %DEV% shell dumpsys meminfo com.indika.tvlauncher > "%TMPF%" 2>&1
findstr /i /c:"TOTAL" "%TMPF%" >>"%LOG%"

if "%MODE%"=="2" goto restore

rem ---------- 4. Get the newest launcher ----------
call :say Downloading the newest launcher...
curl -fsSL -o "%~dp0tv-launcher.apk.new" "%REPO%/tv-launcher.apk" >>"%LOG%" 2>&1
if exist "%~dp0tv-launcher.apk.new" (
  move /y "%~dp0tv-launcher.apk.new" "%~dp0tv-launcher.apk" >nul
) else (
  call :say    Download failed, using the copy already in this folder.
)
if not exist "%~dp0tv-launcher.apk" (
  call :say No tv-launcher.apk available.
  goto finish_fail
)

call :say Installing it on the TV...
call :run "%ADB%" -s %DEV% install -r "%~dp0tv-launcher.apk"
findstr /c:"Success" "%TMPF%" >nul && goto installed
findstr /c:"INCOMPATIBLE" "%TMPF%" >nul || goto install_fail
call :say    The old copy was signed differently, so it is being replaced.
call :run "%ADB%" -s %DEV% uninstall %PKG%
call :run "%ADB%" -s %DEV% install "%~dp0tv-launcher.apk"
findstr /c:"Success" "%TMPF%" >nul && goto installed
:install_fail
call :say Install failed. Nothing else on the TV was changed.
goto finish_fail
:installed
"%ADB%" -s %DEV% shell pm grant %PKG% android.permission.READ_EXTERNAL_STORAGE >>"%LOG%" 2>&1
"%ADB%" -s %DEV% shell pm grant %PKG% android.permission.READ_MEDIA_IMAGES >>"%LOG%" 2>&1
rem Lets the launcher switch its Home-button helper back on by itself after a crash or update.
"%ADB%" -s %DEV% shell pm grant %PKG% android.permission.WRITE_SECURE_SETTINGS >>"%LOG%" 2>&1
rem Lets the launcher pause Prime and step back exactly 3 s after an ad (playback-control access).
"%ADB%" -s %DEV% shell cmd notification allow_listener %PKG%/com.indika.tvlauncher.MediaListener >>"%LOG%" 2>&1
rem Lets the launcher install its own updates from the TV (it still asks "Install?" each time).
"%ADB%" -s %DEV% shell appops set %PKG% REQUEST_INSTALL_PACKAGES allow >>"%LOG%" 2>&1

>>"%LOG%" echo --- YouTube and SmartTube apps on the TV ---
"%ADB%" -s %DEV% shell pm list packages > "%TMPF%" 2>&1
findstr /i "tube teamsmart liskovsoft" "%TMPF%" >>"%LOG%"
findstr /i "teamsmart liskovsoft smarttube" "%TMPF%" >nul || call :say Note: SmartTube was not found on the TV, so YouTube will open normally.

rem ---------- 4b. Home Cam, the camera viewer app ----------
rem On hold until the camera details are ready: set INSTALL_HOMECAM=1 to install it.
set "INSTALL_HOMECAM=0"
if not "%INSTALL_HOMECAM%"=="1" goto no_homecam
call :say Getting the newest Home Cam...
curl -fsSL -o "%~dp0homecam.apk.new" "%REPO%/homecam.apk" >>"%LOG%" 2>&1
if exist "%~dp0homecam.apk.new" move /y "%~dp0homecam.apk.new" "%~dp0homecam.apk" >nul
if not exist "%~dp0homecam.apk" goto no_homecam
call :say Installing Home Cam on the TV, this one is bigger and takes a minute...
"%ADB%" -s %DEV% install -r "%~dp0homecam.apk" >"%TMPF%" 2>&1
type "%TMPF%" >>"%LOG%"
findstr /c:"Success" "%TMPF%" >nul && (call :say    Home Cam installed.) || (call :say    Home Cam could not be installed, see the log. The launcher is not affected.)
:no_homecam

rem ---------- 5. Photos ----------
if exist "%PHOTOS%\" (
  call :say Copying new photos from %PHOTOS%...
  "%ADB%" -s %DEV% shell mkdir -p /sdcard/Pictures/TVPhotos >>"%LOG%" 2>&1
  "%ADB%" -s %DEV% push --sync "%PHOTOS%\." /sdcard/Pictures/TVPhotos/ >>"%LOG%" 2>&1
  if errorlevel 1 (call :say    Some photos could not be copied, see the log.) else (call :say    Photos are up to date.)
) else (
  call :say Photo folder %PHOTOS% not found, skipping photos.
)

rem ---------- 5b. Vision board pictures ----------
if not exist "%VISION%\" goto no_vision
call :say Copying vision board pictures from %VISION%...
"%ADB%" -s %DEV% shell mkdir -p /sdcard/Pictures/VisionBoard >>"%LOG%" 2>&1
"%ADB%" -s %DEV% push --sync "%VISION%\." /sdcard/Pictures/VisionBoard/ >>"%LOG%" 2>&1
:no_vision

rem ---------- 6. Make sure Google's apps are ON ----------
rem The old method switched them off, which can cut the TV's Wi-Fi.
call :say Making sure Google's home and setup apps are switched on...
"%ADB%" -s %DEV% shell pm enable %RECOVERY% >>"%LOG%" 2>&1
"%ADB%" -s %DEV% shell pm enable %GOOGLE% >>"%LOG%" 2>&1

rem ---------- 7. Turn on the Home-button helper ----------
call :say Allowing the launcher to start by itself, which TCL blocks by default...
call :run "%ADB%" -s %DEV% shell appops set %PKG% android:auto_start allow
call :run "%ADB%" -s %DEV% shell appops set %PKG% RUN_ANY_IN_BACKGROUND allow
call :run "%ADB%" -s %DEV% shell cmd deviceidle whitelist +%PKG%
"%ADB%" -s %DEV% shell appops get %PKG% >"%TMPF%" 2>&1
findstr /c:"APP_AUTO_START" "%TMPF%" >>"%LOG%"

call :say Turning on the Home-button helper...
"%ADB%" -s %DEV% shell settings get secure enabled_accessibility_services >"%TMPF%" 2>&1
set "BEFORE="
set /p BEFORE=<"%TMPF%"
>>"%LOG%" echo Accessibility services before: "%BEFORE%"
if not exist "%~dp0original-accessibility.txt" (
  >"%~dp0original-accessibility.txt" echo %BEFORE%
)
set "NEW=%BEFORE%"
if "%BEFORE%"=="" set "NEW=%SERVICE%"
if "%BEFORE%"=="null" set "NEW=%SERVICE%"
echo %BEFORE% | findstr /c:"%SERVICE%" >nul
if errorlevel 1 if not "%NEW%"=="%SERVICE%" set "NEW=%BEFORE%:%SERVICE%"
rem Switch it off for a moment so the TV re-checks it with the new permission.
"%ADB%" -s %DEV% shell settings delete secure enabled_accessibility_services >>"%LOG%" 2>&1
timeout /t 2 /nobreak >nul
call :run "%ADB%" -s %DEV% shell settings put secure enabled_accessibility_services %NEW%
call :run "%ADB%" -s %DEV% shell settings put secure accessibility_enabled 1

rem ---------- 7b. Google Tasks link, if you have one ----------
if not exist "%~dp0tasks-url.txt" goto no_tasks
set "TASKS="
set /p TASKS=<"%~dp0tasks-url.txt"
if not defined TASKS goto no_tasks
call :say Sending your Google Tasks link to the launcher...
"%ADB%" -s %DEV% shell am start -n %PKG%/.MainActivity --es tasks_url '%TASKS%' >>"%LOG%" 2>&1
:no_tasks

rem ---------- 8. Test it ----------
call :say Testing: opening Google's home screen and checking the photos replace it...
"%ADB%" -s %DEV% logcat -c >nul 2>&1
timeout /t 3 /nobreak >nul
"%ADB%" -s %DEV% shell am start -W -n %GOOGLE%/.home.HomeActivity >>"%LOG%" 2>&1
timeout /t 4 /nobreak >nul
call :check_front
if "%FRONTOK%"=="1" goto it_works
call :say    Not yet, trying once more with the Home button...
"%ADB%" -s %DEV% shell input keyevent KEYCODE_HOME >>"%LOG%" 2>&1
timeout /t 5 /nobreak >nul
call :check_front
if "%FRONTOK%"=="1" goto it_works

rem ---------- 9. It did not work: put everything back ----------
echo.
call :say It did NOT work, so everything is being put back.
call :diagnose
call :remove_helper
"%ADB%" -s %DEV% shell input keyevent KEYCODE_HOME >>"%LOG%" 2>&1
call :say Your TV is back to the normal Google TV home screen.
call :say The launcher stays installed as a normal app, which is harmless.
goto finish_fail

:it_works
echo.
call :say It works: Home now opens your photos.
>>"%LOG%" echo --- Front screen after test ---
type "%TMPF%" >>"%LOG%"
goto finish_ok

rem ---------- Mode 2: back to normal Google TV ----------
:restore
call :say Switching Google's home and setup apps back on...
"%ADB%" -s %DEV% shell pm enable %RECOVERY% >>"%LOG%" 2>&1
"%ADB%" -s %DEV% shell pm enable %GOOGLE% >>"%LOG%" 2>&1
call :remove_helper
"%ADB%" -s %DEV% shell input keyevent KEYCODE_HOME >>"%LOG%" 2>&1
call :say Done: the normal Google TV home screen is back.
call :say The launcher stays installed as a normal app; you can still open it from your apps.
goto finish_ok

rem ================= helpers =================
:check_front
set "FRONTOK=0"
"%ADB%" -s %DEV% shell dumpsys activity activities >"%~dp0front.txt" 2>&1
findstr /c:"ResumedActivity" "%~dp0front.txt" >"%TMPF%"
findstr /c:"%PKG%" "%TMPF%" >nul && set "FRONTOK=1"
>>"%LOG%" echo Front screen check, result %FRONTOK%:
type "%TMPF%" >>"%LOG%"
del "%~dp0front.txt" >nul 2>&1
exit /b 0

:remove_helper
set "ORIG="
if exist "%~dp0original-accessibility.txt" set /p ORIG=<"%~dp0original-accessibility.txt"
if "%ORIG%"=="" set "ORIG=null"
echo %ORIG% | findstr /c:"%SERVICE%" >nul && set "ORIG=null"
if "%ORIG%"=="null" (
  call :run "%ADB%" -s %DEV% shell settings delete secure enabled_accessibility_services
) else (
  call :run "%ADB%" -s %DEV% shell settings put secure enabled_accessibility_services %ORIG%
)
exit /b 0

:diagnose
>>"%LOG%" echo --- DIAGNOSIS ---
>>"%LOG%" echo Home apps:
"%ADB%" -s %DEV% shell cmd package query-activities --brief -a android.intent.action.MAIN -c android.intent.category.HOME >>"%LOG%" 2>&1
>>"%LOG%" echo Disabled apps:
"%ADB%" -s %DEV% shell pm list packages -d >>"%LOG%" 2>&1
>>"%LOG%" echo Accessibility settings:
"%ADB%" -s %DEV% shell settings get secure enabled_accessibility_services >>"%LOG%" 2>&1
"%ADB%" -s %DEV% shell settings get secure accessibility_enabled >>"%LOG%" 2>&1
>>"%LOG%" echo Accessibility service state:
"%ADB%" -s %DEV% shell dumpsys accessibility >"%~dp0a11y.txt" 2>&1
findstr /i "tvlauncher Bound Enabled" "%~dp0a11y.txt" >>"%LOG%" 2>&1
del "%~dp0a11y.txt" >nul 2>&1
>>"%LOG%" echo Launcher log and crashes:
"%ADB%" -s %DEV% logcat -d -b crash >>"%LOG%" 2>&1
"%ADB%" -s %DEV% logcat -d >"%~dp0logcat.txt" 2>&1
findstr /i "tvlauncher HomeButtonService AndroidRuntime FATAL" "%~dp0logcat.txt" >>"%LOG%" 2>&1
del "%~dp0logcat.txt" >nul 2>&1
exit /b 0

:say
echo %*
>>"%LOG%" echo %*
exit /b 0

:run
>>"%LOG%" echo ^> %*
%* >"%TMPF%" 2>&1
set "RC=%errorlevel%"
type "%TMPF%"
type "%TMPF%" >>"%LOG%"
exit /b %RC%

:finish_fail
echo.
echo The full details are saved in:
echo   %LOG%
echo Send that file to Claude if you want it looked at.
>>"%LOG%" echo RESULT: FAILED
pause
exit /b 1

:finish_ok
>>"%LOG%" echo RESULT: OK
echo.
pause
exit /b 0
