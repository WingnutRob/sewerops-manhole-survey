# sewerops-manhole-survey

Sewer Ops: Manhole Survey is an offline-first Android app for field surveys.

## v0.7.0 — the three doors (built by Marvin, Dec 10, 2026)

Rob's redesign: the single long scroll is gone. After the splash,
the app opens on a HOME screen — the wow glow-lid artwork dimmed
under a navy wash (res/drawable-nodpi/home_art.webp), the SEWEROPS
wordmark centered between two cover marks — with three big doors:

- SURVEY (orange): Current Survey, GPS Capture, AIMS Comparison,
  Photo & Field Notes, Saved Surveys. Badge shows the saved count;
  an amber line under the door flags a survey in progress.
- FIX AN ADDRESS (blue): the Verify Manhole Address card.
- SETTINGS (slate): Settings + Export & Status. Shows a "Crew #
  not set" warning badge while the crew number is blank.

Door screens get a DoorHeader with a ‹ HOME pill; the Android back
button returns home too (BackHandler). All feature state stays
hoisted in SurveyApp, so hopping between doors mid-survey loses
nothing; the finder still overlays full-screen from the survey
door. Version lives at the bottom of home only. Build status:
NOT yet compiled — Rob's Studio build is the test.

## v0.6.2 — field definition fix (built by Marvin, Dec 10, 2026)

One fix on top of v0.6.1, from Rob's first look: the text-field
boxes were hard to see on the dark cards. All 10 input fields now
use a shared `sewerFieldColors()`: brighter slate border
(#6E82A8), a darker inset fill (#0E1830) so each field reads as a
box against the card, brighter labels, and an orange border +
label when focused. The theme outline color was also raised
(#2A3A5C → #5B6E94) so the finder toggle pills define better too.
Nothing else changed. Build status: NOT yet compiled — Rob's
Studio build is the test, same as v0.6.1 (which built clean).

## v0.6.1 — the glow-up (built by Marvin, Dec 10, 2026)

Pure cosmetics: **zero behavior change** from v0.6.0. Same screens,
same flow, same capture math — new skin, designed with Rob from
mockups before building:

- **Real launcher icon:** the "wow" manhole-cover artwork (tilted
  cast-iron lid, molten-orange glow) as legacy + adaptive icons.
- **Dark instrument theme:** deep navy background (#0D1526), charcoal
  cards (#182238), molten-orange primary (#FF7A1A), steel-blue and
  green accents. The old olive green is gone. Window theme switched
  to dark so nothing flashes white.
- **Branded header:** navy gradient bar with a drawn cover mark
  (iron rings, pick holes, orange flow — drawn in Compose Canvas,
  no image asset) next to the SEWER OPS wordmark.
- **Card identity:** every section title gets a colored stripe
  (orange / green / blue / slate) so crews find sections at a glance.
- **GPS accuracy as a color ring** on both capture cards: green
  ≤10 ft "GOOD", amber ≤20 ft "FAIR", red beyond "POOR", gray
  "NO FIX" — replaces the plain accuracy line.
- **Finder radar:** concentric radar rings, cross hairs, a sweep
  wedge and a soft glow behind the (still orange) navigation arrow.
- **Splash screen:** cover mark + SEWEROPS wordmark for ~1.1 s on
  cold start.
- The in-circle finder banner now uses a deep-green container
  ("you're in the circle" = green = go).

**Build status: NOT yet built in Android Studio.** Marvin's machine
has no Android SDK. Open the inner `sewerops-manhole-survey` folder
in Android Studio, Gradle sync, Run — installs as an update over
v0.6.0 and keeps saved surveys. If the build flags anything, send
the exact error text back. New API surface is all standard Compose
(darkColorScheme, Canvas drawArc/drawCircle, Brush gradients).

## v0.6.0 features (built by Marvin, Dec 10, 2026)

Everything in v0.5.0, plus **Verify Manhole Address** — for when AIMS
shows a manhole at the wrong address (wrong yard, wrong side of the
yard) and crews can't update asset records themselves:

- New **VERIFY MANHOLE ADDRESS** card: enter the MH number, stand on
  the lid, and run the same tightened 15-second GPS capture used for
  surveys (first 3 fixes discarded, 10 m gate, 5 m tier, median).
- The app **reverse-geocodes** the captured position to a street
  address (Android's built-in Geocoder — no API key). The crew
  **confirms or edits** the address before sending: geocoders can pin
  the neighbor's house, and the lookup needs a data signal. If it
  fails, the report still carries lat/lon + State Plane X/Y.
- Optional fields that make the report a complete correction ticket:
  the **address AIMS shows now** (the wrong one) and a free-text
  **"where it actually is"** note (rear yard, behind the garage…),
  plus an optional **photo** of the lid/surroundings (attached to the
  email when the mail app allows).
- **Email address correction** button: opens a composer to the report
  address (Settings; default robert.perrin@jcw.org), subject
  "Address correction MH <id> — <date>", body starting with a
  tab-separated row — date, crew, MH#, AIMS address, corrected
  address — for pasting into a spreadsheet, followed by coordinates,
  X/Y, accuracy, and the location note.

**Build status: NOT yet built in Android Studio.** Marvin's machine has
no Android SDK. Open the inner `sewerops-manhole-survey` folder in
Android Studio, Gradle sync, Run — installs as an update and keeps
saved surveys. The newest API used is the Geocoder listener form
(API 33+); if the build flags it, send the exact error text back.

## v0.5.0 features (built by Marvin, Dec 7, 2026)

Everything in v0.4.0, plus the **Finder** — a navigation mode for hunting
manholes (including buried / paved-over ones) from their AIMS coordinates:

- **Find this manhole** buttons on the AIMS comparison card (typed X/Y) and
  on any saved survey that has AIMS X/Y.
- **Full-screen finder**: big arrow + live distance in feet. The target
  AIMS X/Y is converted to lat/lon with the verified `StatePlane.kt`
  inverse; distance is plain State Plane feet, median-smoothed over the
  last 5 fixes so the readout doesn't jitter.
- **Steering**: compass heading (rotation vector, corrected to true north
  with the local magnetic declination) when standing still; GPS
  direction-of-travel while walking faster than ~1 m/s — a compass lies
  near iron and vehicles, and the target itself is iron.
- **Geiger beeps** that quicken as distance drops (silent beyond ~150 ft,
  fast under 25 ft, near-continuous inside the accuracy circle) and
  **voice callouts** of the distance. Both have on-screen toggles.
- **Best point**: the closest approach is remembered (position, distance,
  accuracy, time) for the report.
- **In-the-circle state**: when the distance is inside the phone's
  reported accuracy, the screen says so — that's sweeping / probing /
  metal-detector territory. Phone GPS only narrows a manhole to a
  ~10–20 ft circle; it cannot put you on the lid.
- **Found it** closes the finder and stamps a note onto the saved survey
  it was launched from.
- **Can't find it** opens an email composer addressed to the report email
  (Settings; default robert.perrin@jcw.org) whose body starts with a
  tab-separated row — date, crew number, manhole number — ready to paste
  into the shared spreadsheet, followed by the target X/Y, the crew's
  best point, and the closest distance reached.
- **Settings card**: crew number (e.g. JR62) and report email, stored on
  the phone.

The finder works fully offline — no AIMS access needed; it navigates to
coordinates already in the app. (Automatic AIMS lookup is the planned
v0.6, pending sanctioned GIS access.)

**Build status: NOT yet built in Android Studio.** Marvin's machine has
no Android SDK, so v0.5.0 has not produced an APK. Open in Android
Studio, Gradle sync, Run — it installs as an update over v0.4.0 and
keeps saved surveys.

## v0.4.0 features (built by Marvin, Dec 7, 2026)

Everything in v0.3.1, plus:

- **Tighter GPS gate.** The first 3 fixes of every capture are discarded while
  the receiver settles. Fixes reporting worse than 10 m horizontal accuracy
  are rejected (was 50 m in v0.3.1). If at least 3 fixes at 5 m or better
  exist, only those are used; otherwise the capture falls back to the full
  10 m pool. The capture result says which tier was used.
- **AIMS State Plane X/Y.** AIMS (Johnson County) coordinates are NAD83 /
  Kansas North State Plane (EPSG:3419) in US survey feet — not lat/lon.
  Every capture now also computes and displays State Plane X/Y from the
  GPS position (pure Kotlin Lambert Conformal Conic math in
  `StatePlane.kt`, no new dependencies), and saved surveys show their X/Y.
- **AIMS comparison in X/Y.** Enter the AIMS X and Y straight from AIMS
  (no conversion) and the app shows the offset in feet between your capture
  and the AIMS point — live, in the saved-survey list, and in the export.
  Older surveys that stored AIMS lat/lon still work (legacy fallback).
- **Export** CSV now includes `state_plane_x`, `state_plane_y`, `aims_x`,
  and `aims_y` columns; `offset_feet` prefers the AIMS X/Y comparison.

Verification: the State Plane conversion was compiled and run standalone
(Kotlin/JVM) and matches PROJ (pyproj) to better than 0.01 ft on test
points, including manhole 0114161 — app point 39.029549, -94.648281
converts to X 2264266.89, Y 271186.04, which is 20.05 ft from the AIMS
point (X 2264286.8, Y 271183.7), matching that capture's reported
18.7 ft accuracy.

Phone-reported accuracy is an estimate, not a guarantee of true position
error. The displayed sample spread is a field-quality indicator, not
survey-grade validation.

**Build status: NOT yet built in Android Studio.** Marvin's machine has no
Android SDK, so v0.4.0 has not produced an APK. First step: open in
Android Studio, Gradle sync, Build. Field test after that: re-survey
manhole 0114161 and compare the app's X/Y against AIMS (expect a gap
roughly equal to the reported accuracy).

## v0.3.1 features

- Record a manhole ID, optional AIMS coordinates, notes, and photos.
- Collect fused GPS fixes for 15 seconds at approximately one fix per second.
- Remove spatial outliers and calculate the saved coordinate from the median of accepted samples.
- Show live waiting, collecting, processing, and complete states, plus total, accepted, and rejected counts.
- Save survey records locally and export a ZIP containing CSV data and associated photos.

## Build

Open the project in Android Studio and allow Gradle sync, or run `gradlew.bat assembleDebug` from Windows. The debug APK is written to `app/build/outputs/apk/debug/app-debug.apk`.

The project uses Android SDK 35, Java 17 bytecode, and Gradle 9.6.0.
