# Family Home: an ad-free TV launcher

A replacement home screen for the TCL Google TV. It keeps the same layout as the Google TV home screen: profile picture, Home and Settings at the top, the clock, a big banner and your app rows. The banner shows **your own photos** in rotation, where the Google TV home screen shows promos.

- The banner crossfades to a new photo every 10 seconds, with a slow zoom. The date each photo was taken is shown from its EXIF data.
- Tall phone photos are shown whole, not cropped, over a soft blurred copy of themselves.
- Your apps appear as 16:9 banners. **Hold OK** on an app to move it, hide it or open its app info.
- **Hold OK on the Settings button** for launcher options: show hidden apps, reload photos, and where the photo folder is.
- If a photo in the folder is named `profile.jpg`, it is used as the round picture at the top left.
- Small and light: no ads, no tracking, no network access, and only two photos in memory at a time.

## One-time setup (Windows)

1. **Turn on developer mode on the TV.** Go to Settings → System → About, then press OK 7 times on **Android TV OS build**. Next, open Settings → System → Developer options and turn on **USB debugging**.
2. **Find the TV's IP address** under Settings → Network & Internet → your Wi-Fi network.
3. **Get ADB.** Download *SDK Platform-Tools for Windows* from https://developer.android.com/tools/releases/platform-tools and unzip it.
4. **Download the launcher.** Open this repo's **Releases** → *Latest build* page. Download `tv-launcher.apk`, `setup-tv.bat`, `push-photos.bat` and `undo.bat` into the `platform-tools` folder.
5. Double-click **setup-tv.bat** and type the TV's IP address. When the TV asks *Allow USB debugging?*, tick *Always allow* and press OK.

## Adding your Google Photos

1. On a computer, open photos.google.com and open an album (or select photos). Then choose **⋮ → Download all** (or **Download**).
2. Unzip the download.
3. Drag the unzipped folder onto **push-photos.bat**. You can do this again any time to add more photos.

You can also copy photos to `Pictures/TVPhotos` on the TV with a USB stick and a file manager app.

## Undo

Run **undo.bat**. It turns the Google TV home screen back on, and can also uninstall this launcher. Setup only *disables* the Google home screen and never deletes it.

Without a computer, you can also do this on the TV: Settings → Apps → See all apps → Show system apps → *Google TV Home* → Enable.

## Notes

- If a system update brings the Google home screen back, run `setup-tv.bat` again.
- This launcher doesn't remove ads that are shown *inside* other apps, such as YouTube.
- Each push to `main` builds a new APK on GitHub Actions and publishes it as the *Latest build* release. Every build is signed with the same key, so updates install over the previous version.
