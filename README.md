# RowForge (Android Studio project)
1. Android Studio > Open > select this folder. Let Gradle sync (needs internet the first time).
2. Plug in your phone (USB debugging on) and press Run. Build > Build APK(s) gives an installable APK.
3. Erg screen: tap the round erg icon. PM5 = Bluetooth, PM3 = USB OTG cable (accept the USB permission pop-up).
Structure: assets/index.html = the whole UI. Pm5Ble.kt / Pm3Usb.kt feed live data into it through Bridge.kt.
Unverified on hardware: PM5 force-curve packet layout, PM3 report IDs and force-plot command.

## Build the APK without Android Studio (GitHub)
1. Make a free GitHub account, create a new repository, and upload everything in this folder (keep the .github folder).
2. Open the repo's Actions tab, run "Build APK" (it also runs on every upload).
3. When it finishes (about 5 minutes), open the run and download the RowForge-apk artifact. Unzip it and install app-debug.apk on your phone (allow "install unknown apps").
