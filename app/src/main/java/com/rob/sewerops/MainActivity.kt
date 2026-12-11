package com.rob.sewerops

import android.Manifest
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.hardware.GeomagneticField
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.location.Geocoder
import android.location.Location
import android.media.AudioManager
import android.media.ToneGenerator
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.SystemClock
import android.provider.MediaStore
import android.speech.tts.TextToSpeech
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import com.google.android.gms.tasks.CancellationTokenSource
import kotlinx.coroutines.delay
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.math.*

data class Survey(
    val id: String,
    val latitude: Double?,
    val longitude: Double?,
    val accuracyFeet: Double?,
    val timestamp: Long,
    val notes: String,
    val aimsLatitude: Double?,
    val aimsLongitude: Double?,
    val aimsX: Double? = null,
    val aimsY: Double? = null,
    val photos: List<String> = emptyList()
) {
    companion object {
        fun fromJson(o: JSONObject): Survey {
            fun nullableDouble(key: String): Double? =
                if (o.isNull(key)) null else o.optDouble(key).takeIf { it.isFinite() }
            val photoArray = o.optJSONArray("photos") ?: JSONArray()
            val photoList = (0 until photoArray.length()).mapNotNull { photoArray.optString(it, null) }
            return Survey(
                id = o.optString("id", ""),
                latitude = nullableDouble("latitude"),
                longitude = nullableDouble("longitude"),
                accuracyFeet = nullableDouble("accuracyFeet"),
                timestamp = o.optLong("timestamp", System.currentTimeMillis()),
                notes = o.optString("notes", ""),
                aimsLatitude = nullableDouble("aimsLatitude"),
                aimsLongitude = nullableDouble("aimsLongitude"),
                aimsX = nullableDouble("aimsX"),
                aimsY = nullableDouble("aimsY"),
                photos = photoList
            )
        }
    }
}

/** A manhole to navigate to, in AIMS State Plane feet (EPSG:3419). */
data class FinderTarget(
    val id: String,
    val xFt: Double,
    val yFt: Double
)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme(
                colorScheme = darkColorScheme(
                    primary = Color(0xFFFF7A1A),
                    onPrimary = Color(0xFF1B1206),
                    primaryContainer = Color(0xFF17301F),
                    onPrimaryContainer = Color(0xFF8FE3AC),
                    secondary = Color(0xFF4DA3FF),
                    onSecondary = Color(0xFF081426),
                    tertiary = Color(0xFF35D07F),
                    background = Color(0xFF0D1526),
                    onBackground = Color(0xFFEDF2F9),
                    surface = Color(0xFF182238),
                    onSurface = Color(0xFFEDF2F9),
                    surfaceVariant = Color(0xFF1F2A44),
                    onSurfaceVariant = Color(0xFFA9BCD9),
                    outline = Color(0xFF5B6E94),
                    outlineVariant = Color(0xFF2A3A5C)
                )
            ) {
                var showSplash by remember { mutableStateOf(true) }
                LaunchedEffect(Unit) {
                    delay(1100)
                    showSplash = false
                }
                if (showSplash) SplashScreen() else SurveyApp()
            }
        }
    }
}

@Composable
fun SurveyApp() {
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences("sewer_ops", Context.MODE_PRIVATE) }
    var manholeId by remember { mutableStateOf("") }
    var notes by remember { mutableStateOf("") }
    var aimsX by remember { mutableStateOf("") }
    var aimsY by remember { mutableStateOf("") }
    var latitude by remember { mutableStateOf<Double?>(null) }
    var longitude by remember { mutableStateOf<Double?>(null) }
    var accuracyFeet by remember { mutableStateOf<Double?>(null) }
    var status by remember { mutableStateOf("Ready for survey") }
    var gpsPhase by remember { mutableStateOf("Waiting for GPS") }
    var gpsCaptureActive by remember { mutableStateOf(false) }
    var gpsProgress by remember { mutableStateOf(0f) }
    var gpsSampleCount by remember { mutableStateOf(0) }
    var gpsAcceptedCount by remember { mutableStateOf(0) }
    var gpsRejectedCount by remember { mutableStateOf(0) }
    var photos by remember { mutableStateOf(listOf<String>()) }
    var surveys by remember { mutableStateOf(loadSurveys(prefs)) }
    var photoUri by remember { mutableStateOf<Uri?>(null) }
    var pendingPhotoFor by remember { mutableStateOf("") }
    var crewNumber by remember { mutableStateOf(prefs.getString("crew_number", "") ?: "") }
    var reportEmail by remember {
        mutableStateOf(prefs.getString("report_email", "robert.perrin@jcw.org") ?: "robert.perrin@jcw.org")
    }
    var finderTarget by remember { mutableStateOf<FinderTarget?>(null) }
    var finderSourceTimestamp by remember { mutableStateOf<Long?>(null) }
    // v0.7.0 navigation: "home" | "survey" | "fix" | "settings".
    // All feature state stays hoisted here, so hopping between doors
    // mid-survey loses nothing.
    var screen by remember { mutableStateOf("home") }

    fun handleFound() {
        val ts = finderSourceTimestamp
        if (ts != null) {
            val all = loadSurveys(prefs).toMutableList()
            val idx = all.indexOfFirst { it.timestamp == ts }
            if (idx >= 0) {
                val s = all[idx]
                val stamp = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())
                val newNotes = (s.notes + "\nFound via finder $stamp.").trim()
                all[idx] = s.copy(notes = newNotes)
                prefs.edit().putString(
                    "surveys",
                    JSONArray(all.map { it.toJson() }.toList()).toString()
                ).apply()
                surveys = all
            }
        }
        status = "Marked as found in the finder."
        finderTarget = null
        finderSourceTimestamp = null
    }

    // --- Address verification (v0.6.0) ---
    var verifyMhId by remember { mutableStateOf("") }
    var verifyAimsAddress by remember { mutableStateOf("") }
    var verifyLat by remember { mutableStateOf<Double?>(null) }
    var verifyLon by remember { mutableStateOf<Double?>(null) }
    var verifyAccFt by remember { mutableStateOf<Double?>(null) }
    var verifyTimestamp by remember { mutableStateOf(0L) }
    var verifyStatus by remember { mutableStateOf("Stand on the manhole and capture GPS.") }
    var verifyCaptureActive by remember { mutableStateOf(false) }
    var verifyProgress by remember { mutableStateOf(0f) }
    var verifyAddress by remember { mutableStateOf("") }
    var verifyNote by remember { mutableStateOf("") }
    var verifyPhotos by remember { mutableStateOf(listOf<String>()) }
    var photoForVerify by remember { mutableStateOf(false) }

    fun refreshSurveys() { surveys = loadSurveys(prefs) }

    val locationPermission = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { grants ->
        if (grants[Manifest.permission.ACCESS_FINE_LOCATION] == true ||
            grants[Manifest.permission.ACCESS_COARSE_LOCATION] == true) {
            status = "Location permission granted. Tap Capture GPS."
        } else status = "Location permission denied."
    }

    val cameraPermission = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) status = "Camera permission granted. Tap Take photo again."
        else status = "Camera permission denied."
    }

    val cameraLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.TakePicture()
    ) { success ->
        val uri = photoUri
        if (success && uri != null) {
            if (photoForVerify) {
                verifyPhotos = verifyPhotos + uri.toString()
                verifyStatus = "Photo attached to this verification."
            } else {
                photos = photos + uri.toString()
                status = "Photo attached to current survey."
            }
        } else status = "Photo was not saved."
    }
    fun captureGps() {
        if (gpsCaptureActive) return

        val fine = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.ACCESS_FINE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED

        val coarse = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.ACCESS_COARSE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED

        if (!fine && !coarse) {
            gpsPhase = "Waiting for GPS"
            status = "Location permission is required to start GPS capture."
            locationPermission.launch(
                arrayOf(
                    Manifest.permission.ACCESS_FINE_LOCATION,
                    Manifest.permission.ACCESS_COARSE_LOCATION
                )
            )
            return
        }

        latitude = null
        longitude = null
        accuracyFeet = null
        gpsPhase = "Collecting"
        gpsCaptureActive = true
        gpsProgress = 0f
        gpsSampleCount = 0
        gpsAcceptedCount = 0
        gpsRejectedCount = 0
        status = "Collecting GPS readings (0 received; about 15 seconds)."
        val client = LocationServices.getFusedLocationProviderClient(context)
        val readings = mutableListOf<Location>()
        var receivedCount = 0
        val callback = object : com.google.android.gms.location.LocationCallback() {
            override fun onLocationResult(
                result: com.google.android.gms.location.LocationResult
            ) {
                for (loc in result.locations) {
                    receivedCount += 1
                    // Discard the first 3 fixes while the receiver settles;
                    // they count as received/rejected but are never used.
                    val settling = receivedCount <= 3
                    if (!settling &&
                        loc.latitude.isFinite() &&
                        loc.longitude.isFinite() &&
                        loc.accuracy.isFinite() &&
                        loc.accuracy in 0.1f..10f &&
                        loc.latitude in -90.0..90.0 &&
                        loc.longitude in -180.0..180.0
                    ) {
                        readings.add(loc)
                    }
                    gpsSampleCount = receivedCount
                    gpsAcceptedCount = readings.size
                    gpsRejectedCount = receivedCount - readings.size
                    if (gpsCaptureActive) {
                        status = "Collecting GPS readings ($receivedCount received; accuracy pass: ${readings.size} accepted, ${receivedCount - readings.size} rejected)."
                    }
                }
            }
        }

        val request = com.google.android.gms.location.LocationRequest.Builder(
            Priority.PRIORITY_HIGH_ACCURACY,
            1000L
        ).setMinUpdateIntervalMillis(1000L).build()

        try {
            client.requestLocationUpdates(
                request,
                callback,
                android.os.Looper.getMainLooper()
            ).addOnSuccessListener {
                val handler = android.os.Handler(android.os.Looper.getMainLooper())
                val startedAt = SystemClock.elapsedRealtime()
                val finishCapture = object : Runnable {
                    override fun run() {
                        val elapsed = SystemClock.elapsedRealtime() - startedAt
                        gpsProgress = (elapsed / 15_000f).coerceIn(0f, 1f)
                        val remainingSeconds = ((15_000L - elapsed).coerceAtLeast(0L) + 999L) / 1_000L
                        if (elapsed < 15_000L) {
                            status = "Collecting GPS readings ($receivedCount received; about $remainingSeconds seconds left)."
                            handler.postDelayed(this, minOf(1_000L, 15_000L - elapsed))
                            return
                        }

                        gpsPhase = "Processing results"
                        status = "Processing $receivedCount GPS readings..."
                        handler.postDelayed({
                            client.removeLocationUpdates(callback)
                            gpsSampleCount = receivedCount
                            // Accuracy tiers: prefer readings at 5 m or better.
                            // If at least 3 of those exist, use only them; otherwise
                            // fall back to the full pool that passed the 10 m gate.
                            val bestTier = readings.filter { it.accuracy <= 5f }
                            val pool = if (bestTier.size >= 3) bestTier else readings
                            val tierNote = if (bestTier.size >= 3)
                                "Used the 5 m tier (${bestTier.size} readings)."
                            else
                                "5 m tier had only ${bestTier.size} reading(s); used the 10 m fallback pool (${readings.size} readings)."
                            val initiallyAccepted = pool.size
                            val centerLat = pool.map { it.latitude }.medianOrNull()
                            val centerLon = pool.map { it.longitude }.medianOrNull()
                            if (centerLat == null || centerLon == null) {
                                gpsAcceptedCount = 0
                                gpsRejectedCount = receivedCount
                                gpsCaptureActive = false
                                gpsPhase = "Capture complete"
                                status = "Capture complete: 0 accepted, $receivedCount rejected. No readings met the 10 m accuracy limit (the first 3 settling fixes are always discarded). Move outdoors, keep the phone still, and try again."
                            } else {
                                fun distanceMeters(loc: Location): Float {
                                    val result = FloatArray(1)
                                    Location.distanceBetween(centerLat, centerLon, loc.latitude, loc.longitude, result)
                                    return result[0]
                                }
                                val distances = pool.map { distanceMeters(it).toDouble() }
                                val medianDistance = distances.medianOrNull() ?: 0.0
                                val outlierLimitMeters = maxOf(15.0, medianDistance * 3.0)
                                val accepted = pool.filter { distanceMeters(it) <= outlierLimitMeters }
                                gpsAcceptedCount = accepted.size
                                gpsRejectedCount = receivedCount - accepted.size
                                if (accepted.size < 3) {
                                    gpsCaptureActive = false
                                    gpsPhase = "Capture complete"
                                    status = "Capture complete: ${accepted.size} accepted, ${receivedCount - accepted.size} rejected. At least 3 stable readings are needed; keep the phone still and try again."
                                } else {
                                    latitude = accepted.map { it.latitude }.medianOrNull()
                                    longitude = accepted.map { it.longitude }.medianOrNull()
                                    accuracyFeet = accepted.map { it.accuracy.toDouble() }.medianOrNull()?.times(3.28084)
                                    val spreadFeet = accepted.maxOf(::distanceMeters) * 3.28084
                                    val spatiallyRejected = initiallyAccepted - accepted.size
                                    gpsCaptureActive = false
                                    gpsPhase = "Capture complete"
                                    val sp = if (latitude != null && longitude != null)
                                        KansasNorthStatePlane.forward(latitude!!, longitude!!) else null
                                    val spNote = sp?.let {
                                        " State Plane (EPSG:3419): X ${"%.1f".format(Locale.US, it.first)}, Y ${"%.1f".format(Locale.US, it.second)}."
                                    } ?: ""
                                    status = "Capture complete: ${accepted.size} accepted, ${receivedCount - accepted.size} rejected (${spatiallyRejected} spatial outliers). Median reported accuracy: ${"%.1f".format(Locale.US, accuracyFeet)} ft; spread from center: ${"%.1f".format(Locale.US, spreadFeet)} ft. $tierNote$spNote Phone estimates are not survey-grade validation."
                                }
                            }
                        }, 120L)
                    }
                }
                handler.post(finishCapture)
            }.addOnFailureListener {
                client.removeLocationUpdates(callback)
                gpsCaptureActive = false
                gpsPhase = "Capture complete"
                status = "GPS error: ${it.localizedMessage ?: "unknown error"}"
            }
        } catch (e: SecurityException) {
            client.removeLocationUpdates(callback)
            gpsCaptureActive = false
            gpsPhase = "Capture complete"
            status = "Location permission is required. Please grant it and try again."
        }
    }

    fun applyGeocodeResult(addresses: List<android.location.Address>) {
        val a = addresses.firstOrNull()
        if (a == null) {
            verifyStatus = "Address lookup found nothing for this spot. Type the address in manually — the coordinates are still in the report."
            return
        }
        val line = a.getAddressLine(0)
        val street = listOfNotNull(a.subThoroughfare, a.thoroughfare).joinToString(" ")
        val composed = listOfNotNull(
            street.ifBlank { null }, a.locality, a.adminArea, a.postalCode
        ).joinToString(", ")
        verifyAddress = line ?: composed
        verifyStatus = "Address looked up from GPS. Check it against the house you're standing at — fix it if it names the neighbor."
    }

    fun geocodeVerifyAddress(lat: Double, lon: Double) {
        verifyStatus = "Looking up the address for this position…"
        try {
            val geocoder = Geocoder(context, Locale.US)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                geocoder.getFromLocation(lat, lon, 1) { addresses ->
                    applyGeocodeResult(addresses)
                }
            } else {
                Thread {
                    try {
                        @Suppress("DEPRECATION")
                        val results = geocoder.getFromLocation(lat, lon, 1) ?: emptyList()
                        android.os.Handler(android.os.Looper.getMainLooper()).post {
                            applyGeocodeResult(results)
                        }
                    } catch (e: Exception) {
                        android.os.Handler(android.os.Looper.getMainLooper()).post {
                            verifyStatus = "Address lookup failed. Type the address in manually — the coordinates are still in the report."
                        }
                    }
                }.start()
            }
        } catch (e: Exception) {
            verifyStatus = "Address lookup unavailable on this phone. Type the address in manually — the coordinates are still in the report."
        }
    }

    fun captureVerifyGps() {
        if (verifyCaptureActive) return

        val fine = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.ACCESS_FINE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED

        val coarse = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.ACCESS_COARSE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED

        if (!fine && !coarse) {
            verifyStatus = "Location permission is required to start GPS capture."
            locationPermission.launch(
                arrayOf(
                    Manifest.permission.ACCESS_FINE_LOCATION,
                    Manifest.permission.ACCESS_COARSE_LOCATION
                )
            )
            return
        }

        verifyLat = null
        verifyLon = null
        verifyAccFt = null
        verifyCaptureActive = true
        verifyProgress = 0f
        verifyStatus = "Collecting GPS readings (0 received; about 15 seconds)."
        val client = LocationServices.getFusedLocationProviderClient(context)
        val readings = mutableListOf<Location>()
        var receivedCount = 0
        val callback = object : com.google.android.gms.location.LocationCallback() {
            override fun onLocationResult(
                result: com.google.android.gms.location.LocationResult
            ) {
                for (loc in result.locations) {
                    receivedCount += 1
                    // Same gate as survey captures: first 3 fixes discarded,
                    // 10 m accuracy limit.
                    val settling = receivedCount <= 3
                    if (!settling &&
                        loc.latitude.isFinite() &&
                        loc.longitude.isFinite() &&
                        loc.accuracy.isFinite() &&
                        loc.accuracy in 0.1f..10f &&
                        loc.latitude in -90.0..90.0 &&
                        loc.longitude in -180.0..180.0
                    ) {
                        readings.add(loc)
                    }
                    if (verifyCaptureActive) {
                        verifyStatus = "Collecting GPS readings ($receivedCount received; accuracy pass: ${readings.size} accepted, ${receivedCount - readings.size} rejected)."
                    }
                }
            }
        }

        val request = com.google.android.gms.location.LocationRequest.Builder(
            Priority.PRIORITY_HIGH_ACCURACY,
            1000L
        ).setMinUpdateIntervalMillis(1000L).build()

        try {
            client.requestLocationUpdates(
                request,
                callback,
                android.os.Looper.getMainLooper()
            ).addOnSuccessListener {
                val handler = android.os.Handler(android.os.Looper.getMainLooper())
                val startedAt = SystemClock.elapsedRealtime()
                val finishCapture = object : Runnable {
                    override fun run() {
                        val elapsed = SystemClock.elapsedRealtime() - startedAt
                        verifyProgress = (elapsed / 15_000f).coerceIn(0f, 1f)
                        val remainingSeconds = ((15_000L - elapsed).coerceAtLeast(0L) + 999L) / 1_000L
                        if (elapsed < 15_000L) {
                            verifyStatus = "Collecting GPS readings ($receivedCount received; about $remainingSeconds seconds left)."
                            handler.postDelayed(this, minOf(1_000L, 15_000L - elapsed))
                            return
                        }

                        verifyStatus = "Processing $receivedCount GPS readings..."
                        handler.postDelayed({
                            client.removeLocationUpdates(callback)
                            // Same tiers as survey captures: 5 m pool preferred.
                            val bestTier = readings.filter { it.accuracy <= 5f }
                            val pool = if (bestTier.size >= 3) bestTier else readings
                            val centerLat = pool.map { it.latitude }.medianOrNull()
                            val centerLon = pool.map { it.longitude }.medianOrNull()
                            if (centerLat == null || centerLon == null) {
                                verifyCaptureActive = false
                                verifyStatus = "Capture complete: 0 accepted, $receivedCount rejected. No readings met the 10 m accuracy limit (the first 3 settling fixes are always discarded). Stay at the lid, keep the phone still, and try again."
                            } else {
                                fun distanceMeters(loc: Location): Float {
                                    val result = FloatArray(1)
                                    Location.distanceBetween(centerLat, centerLon, loc.latitude, loc.longitude, result)
                                    return result[0]
                                }
                                val distances = pool.map { distanceMeters(it).toDouble() }
                                val medianDistance = distances.medianOrNull() ?: 0.0
                                val outlierLimitMeters = maxOf(15.0, medianDistance * 3.0)
                                val accepted = pool.filter { distanceMeters(it) <= outlierLimitMeters }
                                if (accepted.size < 3) {
                                    verifyCaptureActive = false
                                    verifyStatus = "Capture complete: ${accepted.size} accepted, ${receivedCount - accepted.size} rejected. At least 3 stable readings are needed; keep the phone still and try again."
                                } else {
                                    val vLat = accepted.map { it.latitude }.medianOrNull()
                                    val vLon = accepted.map { it.longitude }.medianOrNull()
                                    val vAcc = accepted.map { it.accuracy.toDouble() }.medianOrNull()?.times(3.28084)
                                    verifyCaptureActive = false
                                    if (vLat != null && vLon != null) {
                                        verifyLat = vLat
                                        verifyLon = vLon
                                        verifyAccFt = vAcc
                                        verifyTimestamp = System.currentTimeMillis()
                                        verifyStatus = "Captured at the lid: ${accepted.size} readings, accuracy ${vAcc?.let { "%.1f ft".format(Locale.US, it) } ?: "—"}."
                                        geocodeVerifyAddress(vLat, vLon)
                                    } else {
                                        verifyStatus = "Capture failed to produce a position. Try again."
                                    }
                                }
                            }
                        }, 120L)
                    }
                }
                handler.post(finishCapture)
            }.addOnFailureListener {
                client.removeLocationUpdates(callback)
                verifyCaptureActive = false
                verifyStatus = "GPS error: ${it.localizedMessage ?: "unknown error"}"
            }
        } catch (e: SecurityException) {
            client.removeLocationUpdates(callback)
            verifyCaptureActive = false
            verifyStatus = "Location permission is required. Please grant it and try again."
        }
    }

    fun sendVerifyReport() {
        val id = verifyMhId.trim()
        if (id.isBlank()) { verifyStatus = "Enter the manhole number first."; return }
        val vLat = verifyLat
        val vLon = verifyLon
        if (vLat == null || vLon == null) {
            verifyStatus = "Capture a GPS location while standing on the manhole first."
            return
        }
        val today = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())
        val crew = crewNumber.trim()
        val sp = KansasNorthStatePlane.forward(vLat, vLon)
        val aimsAddr = verifyAimsAddress.trim()
        val corrAddr = verifyAddress.trim()
        val row = listOf(
            today, crew.ifBlank { "?" }, id,
            aimsAddr.ifBlank { "—" }, corrAddr.ifBlank { "—" }
        ).joinToString("\t")
        val body = buildString {
            appendLine(row)
            appendLine()
            appendLine("Address correction for manhole $id")
            appendLine("Date: $today")
            appendLine("Crew: ${crew.ifBlank { "(not set)" }}")
            appendLine("Address AIMS shows: ${aimsAddr.ifBlank { "(not provided)" }}")
            appendLine("Corrected address (from GPS at the lid): ${corrAddr.ifBlank { "(lookup unavailable — see coordinates)" }}")
            appendLine("Where it actually is: ${verifyNote.trim().ifBlank { "—" }}")
            appendLine("Captured lat/lon: ${"%.7f".format(Locale.US, vLat)}, ${"%.7f".format(Locale.US, vLon)}")
            appendLine("State Plane X: ${"%.1f".format(Locale.US, sp.first)}  Y: ${"%.1f".format(Locale.US, sp.second)}")
            appendLine("GPS accuracy: ${verifyAccFt?.let { "%.1f ft".format(Locale.US, it) } ?: "—"}")
            appendLine("Time: ${iso(verifyTimestamp)}")
            if (verifyPhotos.isNotEmpty()) appendLine("Photos taken in app: ${verifyPhotos.size} (first one attached)")
        }
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "message/rfc822"
            if (reportEmail.isNotBlank()) putExtra(Intent.EXTRA_EMAIL, arrayOf(reportEmail.trim()))
            putExtra(Intent.EXTRA_SUBJECT, "Address correction MH $id — $today")
            putExtra(Intent.EXTRA_TEXT, body)
            val firstPhoto = verifyPhotos.firstOrNull()
            if (firstPhoto != null) {
                putExtra(Intent.EXTRA_STREAM, Uri.parse(firstPhoto))
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
        }
        try {
            context.startActivity(Intent.createChooser(intent, "Email address correction"))
            verifyStatus = "Report opened in your email app — check it and hit send."
        } catch (_: Exception) {
            Toast.makeText(context, "No email app found", Toast.LENGTH_LONG).show()
        }
    }

    fun saveSurvey() {
        val id = manholeId.trim()
        if (id.isBlank()) { status = "Enter a manhole ID before saving."; return }
        if (latitude == null || longitude == null) { status = "Capture a GPS location first."; return }
        val item = Survey(
            id = id,
            latitude = latitude,
            longitude = longitude,
            accuracyFeet = accuracyFeet,
            timestamp = System.currentTimeMillis(),
            notes = notes,
            aimsLatitude = null,
            aimsLongitude = null,
            aimsX = aimsX.toDoubleOrNull(),
            aimsY = aimsY.toDoubleOrNull(),
            photos = photos
        )
        val all = loadSurveys(prefs).toMutableList()
        all.add(0, item)
        prefs.edit().putString("surveys", JSONArray(all.map { it.toJson() }.toList()).toString()).apply()
        surveys = all
        status = "Saved ${item.id} locally on this phone."
        photos = emptyList()
        notes = ""
    }

    fun exportCsv() {
        val all = loadSurveys(prefs)
        if (all.isEmpty()) { status = "No saved surveys to export."; return }

        fun safeFilePart(value: String): String =
            value.replace(Regex("[^A-Za-z0-9_-]"), "_").ifBlank { "manhole" }

        val photoIndex = mutableMapOf<Pair<Long, String>, String>()
        val photoBytes = mutableListOf<Pair<String, ByteArray>>()
        val htmlRows = StringBuilder()

        // Copy each saved photo into the export package so it travels with the survey.
        all.forEach { survey ->
            survey.photos.forEachIndexed { index, rawUri ->
                try {
                    val fileName = "${safeFilePart(survey.id)}_${survey.timestamp}_photo${index + 1}.jpg"
                    val input = context.contentResolver.openInputStream(Uri.parse(rawUri))
                    if (input != null) {
                        val bytes = input.use { it.readBytes() }
                        val zipPath = "photos/$fileName"
                        photoBytes.add(zipPath to bytes)
                        photoIndex[survey.timestamp to rawUri] = fileName
                        htmlRows.append(
                            """<section><h2>${htmlEscape(survey.id)}</h2><p>${htmlEscape(iso(survey.timestamp))}</p><p>${htmlEscape(survey.notes)}</p><img src="photos/${htmlEscape(fileName)}" alt="Photo for ${htmlEscape(survey.id)}"></section>"""
                        )
                    }
                } catch (_: Exception) {
                    // Keep the survey row even if an older photo URI is no longer readable.
                }
            }
        }

        val header = "manhole_id,latitude,longitude,state_plane_x,state_plane_y,accuracy_feet,timestamp_iso,aims_latitude,aims_longitude,aims_x,aims_y,offset_feet,notes,photo_files,photo_count"
        val rows = all.map { s ->
            val sp = if (s.latitude != null && s.longitude != null)
                KansasNorthStatePlane.forward(s.latitude, s.longitude) else null
            // Offset prefers the AIMS State Plane X/Y (plain distance in feet
            // in that plane); falls back to legacy AIMS lat/lon for old records.
            val offset = when {
                sp != null && s.aimsX != null && s.aimsY != null ->
                    hypot(sp.first - s.aimsX, sp.second - s.aimsY).toString()
                s.latitude != null && s.longitude != null && s.aimsLatitude != null && s.aimsLongitude != null ->
                    distanceFeet(s.latitude, s.longitude, s.aimsLatitude, s.aimsLongitude).toString()
                else -> ""
            }
            val fileNames = s.photos.mapNotNull { rawUri -> photoIndex[s.timestamp to rawUri] }
            listOf(
                s.id, s.latitude?.toString() ?: "", s.longitude?.toString() ?: "",
                sp?.first?.toString() ?: "", sp?.second?.toString() ?: "",
                s.accuracyFeet?.toString() ?: "", iso(s.timestamp),
                s.aimsLatitude?.toString() ?: "", s.aimsLongitude?.toString() ?: "",
                s.aimsX?.toString() ?: "", s.aimsY?.toString() ?: "",
                offset, s.notes, fileNames.joinToString("|"), fileNames.size.toString()
            ).joinToString(",") { csvEscape(it) }
        }
        val csvContent = (listOf(header) + rows).joinToString("\r\n")
        val htmlContent = """
            <!doctype html><html><head><meta charset="utf-8"><title>Sewer Ops Photo Index</title>
            <style>body{font-family:Arial,sans-serif;margin:24px;background:#f5f6ef;color:#222}
            h1{color:#556b2f}section{background:white;border-radius:10px;padding:16px;margin:16px 0}
            img{max-width:100%;max-height:560px;object-fit:contain}p{white-space:pre-wrap}</style>
            </head><body><h1>Sewer Ops — Manhole Photo Index</h1>
            <p>Extract this ZIP before opening this page so the photos folder stays beside it.</p>
            $htmlRows
            </body></html>
        """.trimIndent()

        try {
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, "SewerOps_SurveyPackage_${System.currentTimeMillis()}.zip")
                put(MediaStore.Downloads.MIME_TYPE, "application/zip")
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q)
                    put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
            }
            val uri = context.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
            if (uri != null) {
                context.contentResolver.openOutputStream(uri)?.use { output ->
                    ZipOutputStream(output.buffered()).use { zip ->
                        zip.putNextEntry(ZipEntry("SewerOps_Surveys.csv"))
                        zip.write(csvContent.toByteArray(Charsets.UTF_8))
                        zip.closeEntry()

                        zip.putNextEntry(ZipEntry("Photo_Index.html"))
                        zip.write(htmlContent.toByteArray(Charsets.UTF_8))
                        zip.closeEntry()

                        photoBytes.forEach { (path, bytes) ->
                            zip.putNextEntry(ZipEntry(path))
                            zip.write(bytes)
                            zip.closeEntry()
                        }

                        val readme = """
                            Sewer Ops survey export

                            SewerOps_Surveys.csv contains survey records. The photo_files column lists image filenames included in the photos/ folder.
                            Photo_Index.html is a visual index of photos linked to manhole IDs.
                            Extract the ZIP before opening Photo_Index.html so relative photo links work.
                            AIMS coordinates are included for comparison only; this package does not update AIMS.
                        """.trimIndent()
                        zip.putNextEntry(ZipEntry("README_Export.txt"))
                        zip.write(readme.toByteArray(Charsets.UTF_8))
                        zip.closeEntry()
                    }
                }
                status = "Exported ZIP to Downloads with CSV, ${photoBytes.size} photo(s), and a photo index."
            } else status = "Export failed: could not create ZIP in Downloads."
        } catch (e: Exception) {
            status = "Export failed: ${e.localizedMessage ?: "unknown error"}"
        }
    }

    val requestCamera = {
        photoForVerify = false
        pendingPhotoFor = manholeId.ifBlank { "unassigned" }
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
            val values = ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, "SewerOps_${pendingPhotoFor}_${System.currentTimeMillis()}.jpg")
                put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q)
                    put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/SewerOps")
            }
            photoUri = context.contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
            photoUri?.let { cameraLauncher.launch(it) } ?: run { status = "Could not create photo file." }
        } else cameraPermission.launch(Manifest.permission.CAMERA)
    }

    val requestVerifyCamera = {
        photoForVerify = true
        pendingPhotoFor = verifyMhId.ifBlank { "verify" }
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
            val values = ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, "SewerOps_${pendingPhotoFor}_${System.currentTimeMillis()}.jpg")
                put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q)
                    put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/SewerOps")
            }
            photoUri = context.contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
            photoUri?.let { cameraLauncher.launch(it) } ?: run { verifyStatus = "Could not create photo file." }
        } else cameraPermission.launch(Manifest.permission.CAMERA)
    }

    val currentStatePlane = if (latitude != null && longitude != null)
        KansasNorthStatePlane.forward(latitude!!, longitude!!) else null

    val offset = if (currentStatePlane != null && aimsX.toDoubleOrNull() != null && aimsY.toDoubleOrNull() != null)
        hypot(currentStatePlane.first - aimsX.toDouble(), currentStatePlane.second - aimsY.toDouble()) else null

    BackHandler(enabled = screen != "home" && finderTarget == null) { screen = "home" }

    Scaffold(
        topBar = {
            if (screen != "home") {
                when (screen) {
                    "fix" -> DoorHeader("FIX AN ADDRESS", "VERIFY MANHOLE ADDRESS", onHome = { screen = "home" })
                    "settings" -> DoorHeader("SETTINGS", "CREW • EMAIL • EXPORT", onHome = { screen = "home" })
                    else -> DoorHeader("SURVEY", "CAPTURE • COMPARE • FIND", onHome = { screen = "home" })
                }
            }
        }
    ) { padding ->
        val activeFinder = finderTarget
        if (activeFinder != null) {
            FinderScreen(
                target = activeFinder,
                crewNumber = crewNumber,
                reportEmail = reportEmail,
                onClose = {
                    finderTarget = null
                    finderSourceTimestamp = null
                },
                onFound = { handleFound() },
                modifier = Modifier.padding(padding)
            )
        } else if (screen == "home") {
            val inProgressLabel = when {
                manholeId.isNotBlank() -> "Survey in progress — MH $manholeId"
                latitude != null -> "Survey in progress — GPS captured"
                else -> null
            }
            HomeScreen(
                savedCount = surveys.size,
                inProgressLabel = inProgressLabel,
                crewMissing = crewNumber.isBlank(),
                onSurvey = { screen = "survey" },
                onFix = { screen = "fix" },
                onSettings = { screen = "settings" },
                modifier = Modifier.padding(padding)
            )
        } else {
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding).padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            contentPadding = PaddingValues(top = 12.dp, bottom = 28.dp)
        ) {
            if (screen == "survey") item {
                Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Box(Modifier.size(width = 4.dp, height = 16.dp).background(Color(0xFFFF7A1A), RoundedCornerShape(2.dp)))
                            Text("CURRENT SURVEY", fontWeight = FontWeight.Bold, letterSpacing = 1.2.sp, color = Color(0xFFD7E2F2))
                        }
                        OutlinedTextField(
                            colors = sewerFieldColors(),
                            value = manholeId, onValueChange = { manholeId = it },
                            label = { Text("Manhole ID") }, modifier = Modifier.fillMaxWidth(),
                            singleLine = true
                        )
                        OutlinedTextField(
                            colors = sewerFieldColors(),
                            value = aimsX, onValueChange = { aimsX = it },
                            label = { Text("Existing AIMS X — State Plane ft (optional)") },
                            modifier = Modifier.fillMaxWidth(), singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal)
                        )
                        OutlinedTextField(
                            colors = sewerFieldColors(),
                            value = aimsY, onValueChange = { aimsY = it },
                            label = { Text("Existing AIMS Y — State Plane ft (optional)") },
                            modifier = Modifier.fillMaxWidth(), singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal)
                        )
                        Text("AIMS uses Kansas North State Plane (EPSG:3419) X/Y in US survey feet — copy them straight from AIMS, no conversion needed.")
                    }
                }
            }
            if (screen == "survey") item {
                Card {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Box(Modifier.size(width = 4.dp, height = 16.dp).background(Color(0xFF35D07F), RoundedCornerShape(2.dp)))
                            Text("GPS CAPTURE", fontWeight = FontWeight.Bold, letterSpacing = 1.2.sp, color = Color(0xFFD7E2F2))
                        }
                        Text("Latitude: ${latitude?.let { "%.7f".format(Locale.US, it) } ?: "—"}")
                        Text("Longitude: ${longitude?.let { "%.7f".format(Locale.US, it) } ?: "—"}")
                        Text("State Plane X: ${currentStatePlane?.let { "%.1f".format(Locale.US, it.first) } ?: "—"}")
                        Text("State Plane Y: ${currentStatePlane?.let { "%.1f".format(Locale.US, it.second) } ?: "—"}")
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            AccuracyRing(accuracyFeet, Modifier.size(72.dp))
                            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text("REPORTED ACCURACY", style = MaterialTheme.typography.labelSmall, letterSpacing = 1.2.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                Text(accuracyFeet?.let { "±${"%.1f".format(Locale.US, it)} ft" } ?: "No fix yet", fontWeight = FontWeight.Bold)
                            }
                        }
                        Text("Status: $gpsPhase")
                        Text("Readings: $gpsSampleCount total • $gpsAcceptedCount accepted • $gpsRejectedCount rejected")
                        if (gpsCaptureActive) {
                            LinearProgressIndicator(progress = { gpsProgress }, modifier = Modifier.fillMaxWidth())
                        }
                        Text(status)
                        Button(
                            onClick = { captureGps() },
                            enabled = !gpsCaptureActive,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(if (gpsCaptureActive) "Collecting GPS…" else "Capture GPS (15 seconds)")
                        }
                        Text("The first 3 fixes are discarded while the receiver settles. Fixes over 10 m reported accuracy are rejected; if at least 3 fixes at 5 m or better exist, only those are used. Spatial outliers are removed before calculating the median position.")
                    }
                }
            }
            if (screen == "survey") item {
                Card {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Box(Modifier.size(width = 4.dp, height = 16.dp).background(Color(0xFF4DA3FF), RoundedCornerShape(2.dp)))
                            Text("AIMS COMPARISON", fontWeight = FontWeight.Bold, letterSpacing = 1.2.sp, color = Color(0xFFD7E2F2))
                        }
                        Text("Distance from entered AIMS X/Y: ${offset?.let { "%.1f ft".format(Locale.US, it) } ?: "Enter AIMS X/Y and capture GPS"}")
                        Text("This is a review aid, not an automatic approval to change official coordinates.")
                        val typedX = aimsX.toDoubleOrNull()
                        val typedY = aimsY.toDoubleOrNull()
                        if (typedX != null && typedY != null) {
                            Button(
                                onClick = {
                                    finderTarget = FinderTarget(manholeId.ifBlank { "Manhole" }, typedX, typedY)
                                    finderSourceTimestamp = null
                                },
                                modifier = Modifier.fillMaxWidth()
                            ) { Text("Find this manhole") }
                        }
                    }
                }
            }
            if (screen == "fix") item {
                Card {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Box(Modifier.size(width = 4.dp, height = 16.dp).background(Color(0xFF4DA3FF), RoundedCornerShape(2.dp)))
                            Text("VERIFY MANHOLE ADDRESS", fontWeight = FontWeight.Bold, letterSpacing = 1.2.sp, color = Color(0xFFD7E2F2))
                        }
                        Text("For when AIMS shows a manhole at the wrong address. Stand on the lid, capture GPS, confirm the address it finds, and email the correction.")
                        OutlinedTextField(
                            colors = sewerFieldColors(),
                            value = verifyMhId, onValueChange = { verifyMhId = it },
                            label = { Text("Manhole ID") }, modifier = Modifier.fillMaxWidth(),
                            singleLine = true
                        )
                        OutlinedTextField(
                            colors = sewerFieldColors(),
                            value = verifyAimsAddress, onValueChange = { verifyAimsAddress = it },
                            label = { Text("Address AIMS shows now — the wrong one (optional)") },
                            modifier = Modifier.fillMaxWidth(), singleLine = true
                        )
                        val vSp = if (verifyLat != null && verifyLon != null)
                            KansasNorthStatePlane.forward(verifyLat!!, verifyLon!!) else null
                        Text("Captured: ${verifyLat?.let { "%.7f".format(Locale.US, it) } ?: "—"}, ${verifyLon?.let { "%.7f".format(Locale.US, it) } ?: "—"}")
                        if (vSp != null) Text("State Plane X: ${"%.1f".format(Locale.US, vSp.first)} • Y: ${"%.1f".format(Locale.US, vSp.second)}")
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            AccuracyRing(verifyAccFt, Modifier.size(60.dp))
                            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text("REPORTED ACCURACY", style = MaterialTheme.typography.labelSmall, letterSpacing = 1.2.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                Text(verifyAccFt?.let { "±${"%.1f".format(Locale.US, it)} ft" } ?: "No fix yet", fontWeight = FontWeight.Bold)
                            }
                        }
                        if (verifyCaptureActive) {
                            LinearProgressIndicator(progress = { verifyProgress }, modifier = Modifier.fillMaxWidth())
                        }
                        Text(verifyStatus)
                        Button(
                            onClick = { captureVerifyGps() },
                            enabled = !verifyCaptureActive,
                            modifier = Modifier.fillMaxWidth()
                        ) { Text(if (verifyCaptureActive) "Collecting GPS…" else "Capture GPS at the lid (15 seconds)") }
                        OutlinedTextField(
                            colors = sewerFieldColors(),
                            value = verifyAddress, onValueChange = { verifyAddress = it },
                            label = { Text("Corrected address — check it, fix it if it's the neighbor's") },
                            modifier = Modifier.fillMaxWidth()
                        )
                        OutlinedTextField(
                            colors = sewerFieldColors(),
                            value = verifyNote, onValueChange = { verifyNote = it },
                            label = { Text("Where it actually is (rear yard, behind garage…)") },
                            modifier = Modifier.fillMaxWidth(), minLines = 2
                        )
                        Button(onClick = { requestVerifyCamera() }, modifier = Modifier.fillMaxWidth()) { Text("Take photo of the lid / surroundings") }
                        Text("${verifyPhotos.size} photo(s) attached to this verification")
                        Button(onClick = { sendVerifyReport() }, modifier = Modifier.fillMaxWidth()) { Text("Email address correction") }
                    }
                }
            }
            if (screen == "survey") item {
                Card {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Box(Modifier.size(width = 4.dp, height = 16.dp).background(Color(0xFFFF7A1A), RoundedCornerShape(2.dp)))
                            Text("PHOTO & FIELD NOTES", fontWeight = FontWeight.Bold, letterSpacing = 1.2.sp, color = Color(0xFFD7E2F2))
                        }
                        Button(onClick = { requestCamera() }, modifier = Modifier.fillMaxWidth()) { Text("Take photo for this manhole") }
                        Text("${photos.size} photo(s) attached to current unsaved survey")
                        OutlinedTextField(
                            colors = sewerFieldColors(),
                            value = notes, onValueChange = { notes = it },
                            label = { Text("Notes / landmarks / observations") },
                            modifier = Modifier.fillMaxWidth(), minLines = 2
                        )
                        Button(onClick = { saveSurvey() }, modifier = Modifier.fillMaxWidth()) { Text("Save manhole survey") }
                    }
                }
            }
            if (screen == "settings") item {
                Card {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Box(Modifier.size(width = 4.dp, height = 16.dp).background(Color(0xFF5E7191), RoundedCornerShape(2.dp)))
                            Text("SETTINGS", fontWeight = FontWeight.Bold, letterSpacing = 1.2.sp, color = Color(0xFFD7E2F2))
                        }
                        OutlinedTextField(
                            colors = sewerFieldColors(),
                            value = crewNumber,
                            onValueChange = {
                                crewNumber = it
                                prefs.edit().putString("crew_number", it).apply()
                            },
                            label = { Text("My crew number (e.g. JR62)") },
                            modifier = Modifier.fillMaxWidth(), singleLine = true
                        )
                        OutlinedTextField(
                            colors = sewerFieldColors(),
                            value = reportEmail,
                            onValueChange = {
                                reportEmail = it
                                prefs.edit().putString("report_email", it).apply()
                            },
                            label = { Text("Can't-find report email") },
                            modifier = Modifier.fillMaxWidth(), singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email)
                        )
                        Text("Can't-find reports from the finder are emailed to this address with a spreadsheet-ready row (date, crew, manhole).")
                    }
                }
            }
            if (screen == "settings") item {
                Card {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Box(Modifier.size(width = 4.dp, height = 16.dp).background(Color(0xFF5E7191), RoundedCornerShape(2.dp)))
                            Text("EXPORT & STATUS", fontWeight = FontWeight.Bold, letterSpacing = 1.2.sp, color = Color(0xFFD7E2F2))
                        }
                        Button(onClick = { exportCsv() }, modifier = Modifier.fillMaxWidth()) { Text("Export survey package (CSV + photos)") }
                        Text(status)
                        Text("Records are stored locally on this phone. Back up exported files; uninstalling the app can remove local records.")
                    }
                }
            }
            if (screen == "survey") item { Text("SAVED SURVEYS (${surveys.size})", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold) }
            if (screen == "survey") items(surveys) { s ->
                Card {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(s.id, fontWeight = FontWeight.Bold)
                        Text("${s.latitude?.let { "%.6f".format(Locale.US, it) } ?: "—"}, ${s.longitude?.let { "%.6f".format(Locale.US, it) } ?: "—"}")
                        val sp = if (s.latitude != null && s.longitude != null)
                            KansasNorthStatePlane.forward(s.latitude, s.longitude) else null
                        if (sp != null) Text("State Plane X: ${"%.1f".format(Locale.US, sp.first)} • Y: ${"%.1f".format(Locale.US, sp.second)}")
                        if (sp != null && s.aimsX != null && s.aimsY != null)
                            Text("Offset from AIMS X/Y: ${"%.1f ft".format(Locale.US, hypot(sp.first - s.aimsX, sp.second - s.aimsY))}")
                        val savedX = s.aimsX
                        val savedY = s.aimsY
                        if (savedX != null && savedY != null) {
                            Button(
                                onClick = {
                                    finderTarget = FinderTarget(s.id, savedX, savedY)
                                    finderSourceTimestamp = s.timestamp
                                },
                                modifier = Modifier.fillMaxWidth()
                            ) { Text("Find this manhole") }
                        }
                        Text("Accuracy: ${s.accuracyFeet?.let { "%.1f ft".format(Locale.US, it) } ?: "—"} • ${iso(s.timestamp)}")
                        if (s.notes.isNotBlank()) Text(s.notes)
                        Text("Photos: ${s.photos.size}")
                    }
                }
            }
        }
        }
    }
}

/** Initial (true) bearing in degrees, 0 = north, clockwise. */
private fun initialBearingDeg(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
    val p1 = Math.toRadians(lat1)
    val p2 = Math.toRadians(lat2)
    val dl = Math.toRadians(lon2 - lon1)
    val y = sin(dl) * cos(p2)
    val x = cos(p1) * sin(p2) - sin(p1) * cos(p2) * cos(dl)
    return (Math.toDegrees(atan2(y, x)) + 360.0) % 360.0
}

@Composable
private fun FinderScreen(
    target: FinderTarget,
    crewNumber: String,
    reportEmail: String,
    onClose: () -> Unit,
    onFound: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val targetLatLon = remember(target) { KansasNorthStatePlane.inverse(target.xFt, target.yFt) }
    var liveLat by remember { mutableStateOf<Double?>(null) }
    var liveLon by remember { mutableStateOf<Double?>(null) }
    var liveAccFt by remember { mutableStateOf<Double?>(null) }
    var smoothedDistFt by remember { mutableStateOf<Double?>(null) }
    var compassHeading by remember { mutableStateOf<Float?>(null) }
    var gpsHeading by remember { mutableStateOf<Float?>(null) }
    var bestDistFt by remember { mutableStateOf<Double?>(null) }
    var bestLat by remember { mutableStateOf<Double?>(null) }
    var bestLon by remember { mutableStateOf<Double?>(null) }
    var bestAccFt by remember { mutableStateOf<Double?>(null) }
    var bestTimeMs by remember { mutableStateOf(0L) }
    var beepsOn by remember { mutableStateOf(true) }
    var voiceOn by remember { mutableStateOf(true) }
    var circleAnnounced by remember { mutableStateOf(false) }
    val distWindow = remember { mutableListOf<Double>() }

    val hasPermission =
        ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED

    // Text-to-speech for distance callouts.
    var tts by remember { mutableStateOf<TextToSpeech?>(null) }
    DisposableEffect(Unit) {
        lateinit var engine: TextToSpeech
        engine = TextToSpeech(context) { code ->
            if (code == TextToSpeech.SUCCESS) {
                try { engine.language = Locale.US } catch (_: Exception) { }
            }
        }
        tts = engine
        onDispose {
            try { engine.stop(); engine.shutdown() } catch (_: Exception) { }
        }
    }

    // Geiger-counter beeper.
    val toneGen = remember { ToneGenerator(AudioManager.STREAM_MUSIC, 80) }
    DisposableEffect(Unit) {
        onDispose { try { toneGen.release() } catch (_: Exception) { } }
    }
    LaunchedEffect(beepsOn) {
        while (true) {
            val d = smoothedDistFt
            val acc = liveAccFt
            if (!beepsOn || d == null) {
                delay(400)
                continue
            }
            val inCircleNow = acc != null && d <= acc
            val intervalMs = when {
                inCircleNow -> 250L
                d < 25.0 -> 350L
                d < 50.0 -> 600L
                d < 100.0 -> 1000L
                d < 150.0 -> 1600L
                else -> 0L
            }
            if (intervalMs > 0L) {
                try { toneGen.startTone(ToneGenerator.TONE_PROP_BEEP, 110) } catch (_: Exception) { }
                delay(intervalMs)
            } else {
                delay(500)
            }
        }
    }

    // Voice distance callouts.
    LaunchedEffect(voiceOn) {
        var lastSpokenDist: Double? = null
        var lastSpokenAt = 0L
        while (true) {
            delay(2000)
            if (!voiceOn) continue
            val d = smoothedDistFt ?: continue
            val acc = liveAccFt
            val now = System.currentTimeMillis()
            if (acc != null && d <= acc && !circleAnnounced) {
                circleAnnounced = true
                tts?.speak(
                    "You are within the accuracy circle. Start sweeping.",
                    TextToSpeech.QUEUE_FLUSH, null, "finder-circle"
                )
                lastSpokenDist = d
                lastSpokenAt = now
                continue
            }
            val changed = lastSpokenDist == null || abs(d - lastSpokenDist!!) >= 10.0
            val due = now - lastSpokenAt >= 10_000L
            if (changed && due) {
                tts?.speak(
                    "${d.roundToInt()} feet",
                    TextToSpeech.QUEUE_FLUSH, null, "finder-dist"
                )
                lastSpokenDist = d
                lastSpokenAt = now
            }
        }
    }

    // Live GPS + compass.
    DisposableEffect(hasPermission) {
        if (!hasPermission) {
            onDispose { }
        } else {
            val client = LocationServices.getFusedLocationProviderClient(context)
            val callback = object : com.google.android.gms.location.LocationCallback() {
                override fun onLocationResult(
                    result: com.google.android.gms.location.LocationResult
                ) {
                    for (loc in result.locations) {
                        if (!loc.latitude.isFinite() || !loc.longitude.isFinite()) continue
                        liveLat = loc.latitude
                        liveLon = loc.longitude
                        liveAccFt = if (loc.hasAccuracy()) loc.accuracy * 3.28084 else null
                        gpsHeading = if (loc.hasBearing() && loc.hasSpeed() && loc.speed > 1.0f)
                            loc.bearing else null
                        val sp = KansasNorthStatePlane.forward(loc.latitude, loc.longitude)
                        val d = hypot(sp.first - target.xFt, sp.second - target.yFt)
                        distWindow.add(d)
                        while (distWindow.size > 5) distWindow.removeAt(0)
                        smoothedDistFt = distWindow.sorted()[distWindow.size / 2]
                        val bd = bestDistFt
                        if (bd == null || d < bd) {
                            bestDistFt = d
                            bestLat = loc.latitude
                            bestLon = loc.longitude
                            bestAccFt = liveAccFt
                            bestTimeMs = System.currentTimeMillis()
                        }
                    }
                }
            }
            val request = com.google.android.gms.location.LocationRequest.Builder(
                Priority.PRIORITY_HIGH_ACCURACY, 1000L
            ).setMinUpdateIntervalMillis(500L).build()
            try {
                client.requestLocationUpdates(request, callback, android.os.Looper.getMainLooper())
            } catch (_: SecurityException) { }

            val sensorManager = context.getSystemService(Context.SENSOR_SERVICE) as SensorManager
            val rotationSensor = sensorManager.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)
            val listener = object : SensorEventListener {
                override fun onSensorChanged(event: SensorEvent) {
                    val matrix = FloatArray(9)
                    SensorManager.getRotationMatrixFromVector(matrix, event.values)
                    val orientation = FloatArray(3)
                    SensorManager.getOrientation(matrix, orientation)
                    var azimuth = Math.toDegrees(orientation[0].toDouble()).toFloat()
                    val lat = liveLat
                    val lon = liveLon
                    val declination = if (lat != null && lon != null) {
                        try {
                            GeomagneticField(
                                lat.toFloat(), lon.toFloat(), 0f, System.currentTimeMillis()
                            ).declination
                        } catch (_: Exception) { 0f }
                    } else 0f
                    azimuth += declination
                    compassHeading = (azimuth + 360f) % 360f
                }

                override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) { }
            }
            if (rotationSensor != null) {
                sensorManager.registerListener(listener, rotationSensor, SensorManager.SENSOR_DELAY_UI)
            }
            onDispose {
                client.removeLocationUpdates(callback)
                if (rotationSensor != null) sensorManager.unregisterListener(listener)
            }
        }
    }

    fun sendCantFind() {
        val today = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())
        val crew = crewNumber.trim()
        val row = "$today\t${crew.ifBlank { "?" }}\t${target.id}"
        val bLat = bestLat
        val bLon = bestLon
        val bDist = bestDistFt
        val bAcc = bestAccFt
        val body = buildString {
            appendLine(row)
            appendLine()
            appendLine("Can't find manhole ${target.id}")
            appendLine("Date: $today")
            appendLine("Crew: ${crew.ifBlank { "(not set)" }}")
            appendLine(
                "Target AIMS X: ${"%.1f".format(Locale.US, target.xFt)}  Y: ${"%.1f".format(Locale.US, target.yFt)}"
            )
            if (bLat != null && bLon != null && bDist != null) {
                val bestSp = KansasNorthStatePlane.forward(bLat, bLon)
                appendLine("Closest approach: ${"%.1f".format(Locale.US, bDist)} ft")
                appendLine(
                    "Best point lat/lon: ${"%.7f".format(Locale.US, bLat)}, ${"%.7f".format(Locale.US, bLon)}"
                )
                appendLine(
                    "Best point State Plane X: ${"%.1f".format(Locale.US, bestSp.first)}  Y: ${"%.1f".format(Locale.US, bestSp.second)}"
                )
                appendLine(
                    "GPS accuracy at best point: ${bAcc?.let { "%.1f ft".format(Locale.US, it) } ?: "—"}"
                )
                appendLine("Time: ${iso(bestTimeMs)}")
            } else {
                appendLine("No GPS fix was captured during the search.")
            }
        }
        val intent = Intent(Intent.ACTION_SENDTO).apply {
            data = Uri.parse("mailto:")
            if (reportEmail.isNotBlank()) putExtra(Intent.EXTRA_EMAIL, arrayOf(reportEmail.trim()))
            putExtra(Intent.EXTRA_SUBJECT, "Can't find MH ${target.id} — $today")
            putExtra(Intent.EXTRA_TEXT, body)
        }
        try {
            context.startActivity(Intent.createChooser(intent, "Email can't-find report"))
        } catch (_: Exception) {
            Toast.makeText(context, "No email app found", Toast.LENGTH_LONG).show()
        }
    }

    val headingDeg = gpsHeading?.toDouble() ?: compassHeading?.toDouble()
    val bearingDeg = if (liveLat != null && liveLon != null)
        initialBearingDeg(liveLat!!, liveLon!!, targetLatLon.first, targetLatLon.second) else null
    val arrowRotation = if (bearingDeg != null && headingDeg != null)
        (bearingDeg - headingDeg + 360.0) % 360.0 else bearingDeg
    val distNow = smoothedDistFt
    val accNow = liveAccFt
    val inCircle = distNow != null && accNow != null && distNow <= accNow

    Column(
        modifier = modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text("FINDING ${target.id}", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
        Text(
            "Target AIMS X: ${"%.1f".format(Locale.US, target.xFt)} • Y: ${"%.1f".format(Locale.US, target.yFt)}"
        )
        if (!hasPermission) {
            Text("Location permission is needed for the finder. Grant it via GPS capture on the survey screen, then come back.")
        }
        Text(
            text = distNow?.let {
                if (it < 100.0) "${"%.1f".format(Locale.US, it)} ft" else "${"%.0f".format(Locale.US, it)} ft"
            } ?: "Waiting for GPS…",
            style = MaterialTheme.typography.displayMedium,
            fontWeight = FontWeight.Bold,
            color = if (inCircle) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
        )
        if (inCircle) {
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)) {
                Text(
                    "YOU'RE WITHIN ±${"%.0f".format(Locale.US, accNow ?: 0.0)} FT — START SWEEPING / PROBING",
                    modifier = Modifier.padding(16.dp),
                    fontWeight = FontWeight.Bold
                )
            }
        }
        val arrowColor = MaterialTheme.colorScheme.primary
        if (arrowRotation != null && distNow != null) {
            Box(Modifier.size(250.dp).align(Alignment.CenterHorizontally)) {
                Canvas(Modifier.fillMaxSize()) {
                    val cx = size.width / 2f
                    val cy = size.height / 2f
                    val rMax = size.minDimension / 2f
                    drawArc(
                        color = Color(0xFFFF7A1A), startAngle = -115f, sweepAngle = 55f,
                        useCenter = true, alpha = 0.13f
                    )
                    listOf(1.0f, 0.72f, 0.44f).forEach { f ->
                        drawCircle(
                            color = Color(0xFF2A3A5C), radius = rMax * f,
                            style = Stroke(width = 1.5.dp.toPx())
                        )
                    }
                    drawLine(Color(0xFF1B2947), Offset(cx, cy - rMax), Offset(cx, cy + rMax), 1.5.dp.toPx())
                    drawLine(Color(0xFF1B2947), Offset(cx - rMax, cy), Offset(cx + rMax, cy), 1.5.dp.toPx())
                    drawCircle(color = Color(0xFFFFB066), radius = 3.5.dp.toPx(), center = Offset(cx + rMax * 0.52f, cy - rMax * 0.62f))
                }
                Canvas(Modifier.fillMaxSize()) {
                    val cx = size.width / 2f
                    val cy = size.height / 2f
                    val u = size.minDimension / 2f
                    drawCircle(color = Color(0xFFFF7A1A), radius = u * 0.52f, alpha = 0.16f)
                    rotate(degrees = arrowRotation.toFloat(), pivot = Offset(cx, cy)) {
                        val path = Path().apply {
                            moveTo(cx, cy - 0.85f * u)
                            lineTo(cx + 0.30f * u, cy + 0.15f * u)
                            lineTo(cx + 0.12f * u, cy + 0.15f * u)
                            lineTo(cx + 0.12f * u, cy + 0.80f * u)
                            lineTo(cx - 0.12f * u, cy + 0.80f * u)
                            lineTo(cx - 0.12f * u, cy + 0.15f * u)
                            lineTo(cx - 0.30f * u, cy + 0.15f * u)
                            close()
                        }
                        drawPath(path, arrowColor)
                    }
                }
            }
            if (headingDeg == null) {
                Text("Walk a few steps so the arrow can orient to your direction of travel.")
            }
        }
        Text("GPS accuracy: ${accNow?.let { "±${"%.1f".format(Locale.US, it)} ft" } ?: "—"}")
        if (bestDistFt != null) {
            Text("Closest so far: ${"%.1f".format(Locale.US, bestDistFt)} ft")
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { beepsOn = !beepsOn }) {
                Text(if (beepsOn) "Beeps: ON" else "Beeps: OFF")
            }
            OutlinedButton(onClick = { voiceOn = !voiceOn }) {
                Text(if (voiceOn) "Voice: ON" else "Voice: OFF")
            }
        }
        Text("Beeps speed up as you close in. The compass can be thrown off near iron and vehicles — while walking, the arrow follows your GPS direction of travel instead.")
        Button(onClick = onFound, modifier = Modifier.fillMaxWidth()) { Text("Found it") }
        Button(onClick = { sendCantFind() }, modifier = Modifier.fillMaxWidth()) { Text("Can't find it — email report") }
        TextButton(onClick = onClose, modifier = Modifier.fillMaxWidth()) { Text("Close finder") }
    }
}

private fun Iterable<Double>.medianOrNull(): Double? {
    val sorted = filter { it.isFinite() }.sorted()
    if (sorted.isEmpty()) return null
    val middle = sorted.size / 2
    return if (sorted.size % 2 == 1) sorted[middle]
    else (sorted[middle - 1] + sorted[middle]) / 2.0
}

/** Drawn manhole-cover brand mark: iron rings, pick holes, orange flow. */
@Composable
private fun CoverMark(modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val cx = size.width / 2f
        val cy = size.height / 2f
        val r = size.minDimension / 2f
        drawCircle(color = Color(0xFF232B38), radius = r * 0.96f)
        drawCircle(
            color = Color(0xFF39445A), radius = r * 0.96f,
            style = Stroke(width = r * 0.035f)
        )
        listOf(0.79f, 0.63f, 0.47f).forEach { f ->
            drawCircle(
                color = Color(0xFF12161F), radius = r * f,
                style = Stroke(width = r * 0.06f)
            )
        }
        drawCircle(color = Color(0xFF0B0E13), radius = r * 0.075f, center = Offset(cx - r * 0.56f, cy))
        drawCircle(color = Color(0xFF0B0E13), radius = r * 0.075f, center = Offset(cx + r * 0.56f, cy))
        val wave = Path().apply {
            moveTo(cx - r * 0.38f, cy + r * 0.06f)
            quadraticBezierTo(cx - r * 0.18f, cy - r * 0.16f, cx, cy + r * 0.01f)
            quadraticBezierTo(cx + r * 0.18f, cy + r * 0.17f, cx + r * 0.38f, cy - r * 0.02f)
        }
        drawPath(wave, color = Color(0xFFFF7A1A), style = Stroke(width = r * 0.10f, cap = StrokeCap.Round))
        val wave2 = Path().apply {
            moveTo(cx - r * 0.28f, cy + r * 0.24f)
            quadraticBezierTo(cx - r * 0.10f, cy + r * 0.10f, cx + r * 0.06f, cy + r * 0.21f)
            quadraticBezierTo(cx + r * 0.16f, cy + r * 0.29f, cx + r * 0.28f, cy + r * 0.20f)
        }
        drawPath(wave2, color = Color(0xFFFF7A1A), style = Stroke(width = r * 0.08f, cap = StrokeCap.Round))
    }
}

/** Text-field colors that stay readable on the dark cards: bright slate
 *  border, darker inset fill, orange focus. (v0.6.2 — Rob: the field
 *  boxes were hard to see.) */
@Composable
private fun sewerFieldColors() = OutlinedTextFieldDefaults.colors(
    focusedBorderColor = Color(0xFFFF7A1A),
    unfocusedBorderColor = Color(0xFF6E82A8),
    focusedContainerColor = Color(0xFF0E1830),
    unfocusedContainerColor = Color(0xFF0E1830),
    focusedLabelColor = Color(0xFFFFB066),
    unfocusedLabelColor = Color(0xFFB9C9E2),
    cursorColor = Color(0xFFFF7A1A)
)

/** GPS accuracy as a color ring: green ≤10 ft, amber ≤20 ft, red beyond. */
@Composable
private fun AccuracyRing(accuracyFeet: Double?, modifier: Modifier = Modifier) {
    val acc = accuracyFeet
    val tierColor = when {
        acc == null -> Color(0xFF5E7191)
        acc <= 10.0 -> Color(0xFF35D07F)
        acc <= 20.0 -> Color(0xFFFFB02E)
        else -> Color(0xFFFF5252)
    }
    val tierLabel = when {
        acc == null -> "NO FIX"
        acc <= 10.0 -> "GOOD"
        acc <= 20.0 -> "FAIR"
        else -> "POOR"
    }
    val sweep = if (acc == null) 0f else
        (360f * (1f - ((acc - 3.0).coerceIn(0.0, 37.0) / 37.0).toFloat())).coerceAtLeast(36f)
    Box(modifier, contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            val stroke = size.minDimension * 0.09f
            drawCircle(color = Color(0xFF263453), style = Stroke(width = stroke))
            if (acc != null) {
                drawArc(
                    color = tierColor,
                    startAngle = -90f,
                    sweepAngle = sweep,
                    useCenter = false,
                    style = Stroke(width = stroke, cap = StrokeCap.Round)
                )
            }
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                acc?.let { "±${"%.0f".format(Locale.US, it)}" } ?: "—",
                fontWeight = FontWeight.ExtraBold, fontSize = 14.sp, color = Color.White
            )
            Text(tierLabel, fontSize = 8.5.sp, fontWeight = FontWeight.Bold, color = tierColor)
        }
    }
}

@Composable
private fun SplashScreen() {
    Box(
        Modifier.fillMaxSize().background(
            Brush.radialGradient(listOf(Color(0xFF17305E), Color(0xFF0D1526)))
        ),
        contentAlignment = Alignment.Center
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            CoverMark(Modifier.size(168.dp))
            Spacer(Modifier.height(22.dp))
            Text(
                "SEWEROPS", fontSize = 27.sp, fontWeight = FontWeight.ExtraBold,
                letterSpacing = 4.sp, color = Color.White
            )
            Text(
                "MANHOLE SURVEY", fontSize = 11.sp,
                letterSpacing = 5.sp, color = Color(0xFF8FA3C4)
            )
            Spacer(Modifier.height(30.dp))
            Text(
                "LINE CLEANING & INSPECTION", fontSize = 10.sp,
                letterSpacing = 3.sp, color = Color(0xFF5E7191)
            )
        }
    }
}

/** Header for the three door screens: a ‹ HOME pill and the door title. */
@Composable
private fun DoorHeader(title: String, subtitle: String, onHome: () -> Unit) {
    Row(
        Modifier.fillMaxWidth()
            .background(Brush.verticalGradient(listOf(Color(0xFF12244A), Color(0xFF0D1B36))))
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        OutlinedButton(
            onClick = onHome,
            shape = RoundedCornerShape(50),
            border = BorderStroke(1.5.dp, Color(0xFF8A5426)),
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
        ) {
            Text("‹ HOME", color = Color(0xFFFFB066), fontWeight = FontWeight.Bold, fontSize = 12.sp, letterSpacing = 1.sp)
        }
        Column {
            Text(title, color = Color.White, fontWeight = FontWeight.Black, fontSize = 16.sp, letterSpacing = 1.8.sp)
            Text(subtitle, color = Color(0xFF8FA3C4), fontSize = 9.5.sp, letterSpacing = 2.2.sp)
        }
    }
}

/** v0.7.0 home: the wow glow-lid art dimmed under a navy wash, the
 *  wordmark centered between two cover marks, three big job doors. */
@Composable
private fun HomeScreen(
    savedCount: Int,
    inProgressLabel: String?,
    crewMissing: Boolean,
    onSurvey: () -> Unit,
    onFix: () -> Unit,
    onSettings: () -> Unit,
    modifier: Modifier = Modifier
) {
    Box(modifier.fillMaxSize()) {
        Image(
            painter = painterResource(R.drawable.home_art),
            contentDescription = null,
            modifier = Modifier.fillMaxSize(),
            contentScale = ContentScale.Crop
        )
        Box(Modifier.fillMaxSize().background(Color(0xB30D1526)))
        Box(
            Modifier.fillMaxSize().background(
                Brush.verticalGradient(
                    listOf(Color(0x590D1526), Color.Transparent, Color(0x8C0D1526))
                )
            )
        )
        Column(
            Modifier.fillMaxSize().padding(horizontal = 20.dp, vertical = 18.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Spacer(Modifier.height(16.dp))
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                CoverMark(Modifier.size(38.dp))
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("SEWEROPS", color = Color.White, fontWeight = FontWeight.Black, fontSize = 20.sp, letterSpacing = 2.8.sp)
                    Text("MANHOLE SURVEY", color = Color(0xFF8FA3C4), fontSize = 9.5.sp, letterSpacing = 3.sp)
                }
                CoverMark(Modifier.size(38.dp))
            }
            Spacer(Modifier.height(30.dp))
            Text("PICK THE JOB", color = Color(0xFF8FA3C4), fontSize = 11.sp, letterSpacing = 3.4.sp)
            Spacer(Modifier.height(14.dp))
            DoorButton(
                title = "SURVEY",
                subtitle = "Capture GPS • Compare to AIMS • Find it",
                badge = if (savedCount > 0) "$savedCount saved" else null,
                warnBadge = false,
                container = Color(0xFFF96F0E),
                content = Color(0xFF1B1206),
                borderColor = null,
                onClick = onSurvey
            )
            if (inProgressLabel != null) {
                Row(
                    Modifier.fillMaxWidth().padding(start = 4.dp, top = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(7.dp)
                ) {
                    Box(Modifier.size(8.dp).background(Color(0xFFFFB02E), RoundedCornerShape(50)))
                    Text(inProgressLabel, color = Color(0xFFFFB02E), fontSize = 12.sp)
                }
            }
            Spacer(Modifier.height(14.dp))
            DoorButton(
                title = "FIX AN ADDRESS",
                subtitle = "Stand on the lid • Email the correction",
                badge = null,
                warnBadge = false,
                container = Color(0xFF2E7FE0),
                content = Color(0xFF081426),
                borderColor = null,
                onClick = onFix
            )
            Spacer(Modifier.height(14.dp))
            DoorButton(
                title = "SETTINGS",
                subtitle = "Crew number • Report email • Export",
                badge = if (crewMissing) "Crew # not set" else null,
                warnBadge = true,
                container = Color(0xFF1B2740),
                content = Color(0xFFDCE6F5),
                borderColor = Color(0xFF33497A),
                onClick = onSettings
            )
            Spacer(Modifier.weight(1f))
            Text("SEWER OPS • v0.7.0", color = Color(0xFF5E7191), fontSize = 10.sp, letterSpacing = 2.sp)
        }
    }
}

/** One big home-screen door: title, one-line contents, optional badge. */
@Composable
private fun DoorButton(
    title: String,
    subtitle: String,
    badge: String?,
    warnBadge: Boolean,
    container: Color,
    content: Color,
    borderColor: Color?,
    onClick: () -> Unit
) {
    Button(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth().height(84.dp),
        shape = RoundedCornerShape(16.dp),
        colors = ButtonDefaults.buttonColors(containerColor = container, contentColor = content),
        border = borderColor?.let { BorderStroke(1.5.dp, it) },
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp)
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, fontSize = 19.sp, fontWeight = FontWeight.Black, letterSpacing = 0.8.sp)
            Text(subtitle, fontSize = 12.sp, color = content.copy(alpha = 0.82f))
        }
        if (badge != null) {
            Box(
                Modifier.background(
                    if (warnBadge) Color(0xFF4A2E10) else Color(0x4D000000),
                    RoundedCornerShape(50)
                ).padding(horizontal = 9.dp, vertical = 4.dp)
            ) {
                Text(
                    badge, fontSize = 10.5.sp, fontWeight = FontWeight.Bold,
                    color = if (warnBadge) Color(0xFFFFB02E) else Color(0xFFFFE1C2)
                )
            }
        }
    }
}

private fun loadSurveys(prefs: android.content.SharedPreferences): List<Survey> {
    return try {
        val array = JSONArray(prefs.getString("surveys", "[]") ?: "[]")
        (0 until array.length()).map { i -> Survey.fromJson(array.getJSONObject(i)) }.reversed()
    } catch (_: Exception) { emptyList() }
}

private fun Survey.toJson(): JSONObject = JSONObject().apply {
    put("id", id)
    put("latitude", latitude ?: JSONObject.NULL)
    put("longitude", longitude ?: JSONObject.NULL)
    put("accuracyFeet", accuracyFeet ?: JSONObject.NULL)
    put("timestamp", timestamp)
    put("notes", notes)
    put("aimsLatitude", aimsLatitude ?: JSONObject.NULL)
    put("aimsLongitude", aimsLongitude ?: JSONObject.NULL)
    put("aimsX", aimsX ?: JSONObject.NULL)
    put("aimsY", aimsY ?: JSONObject.NULL)
    put("photos", JSONArray(photos))
}

private fun iso(time: Long): String =
    SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ssXXX", Locale.US).format(Date(time))

private fun csvEscape(value: String): String = "\"" + value.replace("\"", "\"\"") + "\""

private fun htmlEscape(value: String): String = value.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")

private fun distanceFeet(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
    val r = 6371000.0
    val p1 = Math.toRadians(lat1)
    val p2 = Math.toRadians(lat2)
    val dp = Math.toRadians(lat2 - lat1)
    val dl = Math.toRadians(lon2 - lon1)
    val a = sin(dp / 2).pow(2) + cos(p1) * cos(p2) * sin(dl / 2).pow(2)
    return (2 * r * atan2(sqrt(a), sqrt(1 - a))) * 3.28084
}
