# SwipeClean
Swipe LEFT = mark photo for deletion, swipe RIGHT = keep. Fully offline (no internet permission).
Marked photos are deleted in one batch, after Android's own confirmation dialog.

## Get the APK (no Android Studio needed)
1. Create a free GitHub account, make a new repository, upload all files of this folder (keep the .github folder).
2. Open the repo's "Actions" tab -> "Build APK" -> wait ~3 min for the green tick.
3. Open that run -> "Artifacts" -> download SwipeClean-apk -> unzip -> app-debug.apk.
4. Share the APK; on the receiving phone, allow "Install unknown apps" and open it.

## Or with Android Studio
Open this folder -> Build > Build APK(s). APK is in app/build/outputs/apk/debug/.
