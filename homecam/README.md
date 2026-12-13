# Home Cam: a simple CCTV viewer for Android TV

Plays your iCSee / XMEye camera's live stream full screen over your home Wi-Fi (RTSP), without the iCSee app.

## Remote controls
- **Up / Down** (or Left / Right, CH+ / CH−): switch camera
- **OK** once: show the camera name. **OK** again: open Settings
- **Menu**: open Settings
- **Back**: exit

## 1. Find your camera's details
- **IP address**: open your router's device list (look for "XM", "IPC" or "HiSilicon"), or in iCSee open the camera, then Settings → Device info / Network.
- **Username**: usually `admin`.
- **Password**: the device password set in iCSee. It is often blank on these cameras. It is not your iCSee account password.

## 2. Test the stream first (recommended)
In VLC on a computer that's on the same Wi-Fi, go to Media → Open Network Stream and enter:

```
rtsp://192.168.1.50:554/user=admin&password=YOURPASS&channel=1&stream=0.sdp?
```

If it plays, the app will work. If it doesn't, try:
```
rtsp://admin:YOURPASS@192.168.1.50:554/onvif1
rtsp://192.168.1.50:554/user=admin_password=YOURPASS_channel=1_stream=0.sdp
```
Whichever one works, paste it into the app's **Custom RTSP URL** field.

## 3. Build the APK (no Android Studio needed)
1. Create a new **private** GitHub repo and upload everything in this folder, including the hidden `.github` folder.
2. Open the **Actions** tab. The "Build APK" run starts on its own and takes about 5 minutes.
3. Open the finished run and download **HomeCam-apk** (a zip with `app-debug.apk` inside).

Or open the folder in Android Studio and click Run.

## 4. Install on the TV
```
adb connect <TV-IP>:5555
adb install -r app-debug.apk
```
Or copy the APK to a USB stick and install it with a file manager app on the TV.

Each GitHub build is signed with a fresh debug key, so to update you need to uninstall the old version first.
