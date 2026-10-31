# Sewer Ops: Manhole Survey — Android development v0.3.1

A native Android Studio starter project for an offline-first manhole survey companion app.

## Current starter features
- Enter a manhole ID and optional existing AIMS latitude/longitude.
- Capture 15 seconds of fused-location readings, reject fixes reporting worse than 50 m accuracy, remove obvious spatial outliers, and use median coordinates for the saved position.
- Show latitude, longitude, and the phone-reported horizontal accuracy converted to feet.
- Calculate the distance from the new position to entered AIMS coordinates.
- Take a photo using the phone camera and associate its URI with the current unsaved survey.
- Save survey records locally on the device.
- Export a ZIP package to Downloads containing CSV, copied photo files, an HTML photo index, and a README.
- Display saved survey summaries.

## Important limitations in this prototype
- The phone's reported accuracy is an estimate, not a guarantee of true position error. The displayed spread shows how far accepted samples fell from their median center; it is a field-quality indicator, not survey-grade validation.
- Photos are copied into the exported ZIP under photos/. The CSV photo_files column lists their filenames, and Photo_Index.html provides a visual photo gallery by manhole ID. Extract the ZIP before opening the HTML index.
- No direct AIMS connection or automatic write-back is implemented.
- No GNSS receiver/Bluetooth integration is implemented yet.
- Accuracy is the phone's reported estimate, not a guarantee of actual position error.
- This is a starter project; it has not been built or tested on the user's phone in this environment.

## Build on Windows
1. Install Android Studio: https://developer.android.com/studio
2. Open this folder in Android Studio.
3. Allow Gradle sync and install the requested Android SDK if prompted.
4. Connect the Samsung phone with USB debugging enabled, or use an emulator.
5. Press Run.
6. Grant location and camera permissions when asked.

If Android Studio reports a Gradle/SDK version mismatch, use the IDE's suggested compatible SDK/Gradle update.

## Suggested next milestones
1. Field-test the 15-second GPS collection on the phone and tune the accuracy and outlier thresholds from recorded results.
2. Add photo captions and a survey detail screen.
3. Export a ZIP with CSV/GeoJSON, manifest, and photos.
4. Add GeoJSON export for mapping workflows.
5. Add optional Bluetooth GNSS input if the workplace receiver exposes a supported data stream.
6. Add Bluetooth control link for the M5Stack StickS3.
7. Validate coordinate export schema with an authorized AIMS administrator before production use.


## v0.2 changes
- Material theme primary/secondary colors changed to Olive Drab `#6B8E23`.
- Export button now creates a ZIP package with `SewerOps_Surveys.csv`, copied photo files, `Photo_Index.html`, and `README_Export.txt`.
- The CSV itself does not embed images (CSV cannot contain image objects); use the included HTML photo index or open files from the photos folder.

## v0.3 working changes
- GPS capture filters reported accuracy worse than 50 m and rejects spatial outliers more than the larger of 15 m or three times the median sample distance from the initial median center.
- The saved coordinate and reported accuracy use medians of the accepted samples. Capture status reports accepted sample count, median reported accuracy, and sample spread.
- A capture with fewer than three accepted samples is rejected as unstable.
- This is a separate development copy. The v0.1 and v0.2 source folders are not modified.



## v0.3.1 development changes
- Shows live waiting, collecting, processing, and complete states with a progress indicator.
- Shows total, accepted, and rejected GPS sample counts, including spatial outlier rejections.
- Updates app version to 0.3.1 (versionCode 4).
