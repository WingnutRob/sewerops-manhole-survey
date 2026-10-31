# sewerops-manhole-survey

Sewer Ops: Manhole Survey is an offline-first Android app for field surveys.

## v0.3.2 features

- Record a manhole ID, optional AIMS coordinates, notes, and photos.
- Collect fused GPS fixes for 15 seconds at approximately one fix per second.
- Reject invalid fixes and fixes reporting worse than 50 m horizontal accuracy.
- Remove spatial outliers, then calculate and display the saved latitude and longitude as the arithmetic mean of accepted samples.
- Show live waiting, collecting, processing, and complete states, plus total, accepted, and rejected counts.
- Save survey records locally and export a ZIP containing CSV data and associated photos.

Phone-reported accuracy is an estimate, not a guarantee of true position error. The displayed sample spread is a field-quality indicator, not survey-grade validation. This build has not been field-tested on a phone.

## Build

Open the project in Android Studio and allow Gradle sync, or run `gradlew.bat assembleDebug` from Windows. The debug APK is written to `app/build/outputs/apk/debug/app-debug.apk`.

The project uses Android SDK 35, Java 17 bytecode, and Gradle 9.6.0.
