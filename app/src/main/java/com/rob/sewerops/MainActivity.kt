package com.rob.sewerops

import android.Manifest
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.location.Location
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.SystemClock
import android.provider.MediaStore
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import com.google.android.gms.tasks.CancellationTokenSource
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
                photos = photoList
            )
        }
    }
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            val oliveDrab = androidx.compose.ui.graphics.Color(0xFF6B8E23)
            MaterialTheme(
                colorScheme = lightColorScheme(
                    primary = oliveDrab,
                    onPrimary = androidx.compose.ui.graphics.Color.White,
                    secondary = oliveDrab,
                    onSecondary = androidx.compose.ui.graphics.Color.White,
                    tertiary = androidx.compose.ui.graphics.Color(0xFF556B2F)
                )
            ) { SurveyApp() }
        }
    }
}

@Composable
fun SurveyApp() {
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences("sewer_ops", Context.MODE_PRIVATE) }
    var manholeId by remember { mutableStateOf("") }
    var notes by remember { mutableStateOf("") }
    var aimsLat by remember { mutableStateOf("") }
    var aimsLon by remember { mutableStateOf("") }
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
            photos = photos + uri.toString()
            status = "Photo attached to current survey."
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
                    if (loc.latitude.isFinite() &&
                        loc.longitude.isFinite() &&
                        loc.accuracy.isFinite() &&
                        loc.accuracy in 0.1f..50f &&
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
                            val initiallyAccepted = readings.size
                            val centerLat = readings.map { it.latitude }.medianOrNull()
                            val centerLon = readings.map { it.longitude }.medianOrNull()
                            if (centerLat == null || centerLon == null) {
                                gpsAcceptedCount = 0
                                gpsRejectedCount = receivedCount
                                gpsCaptureActive = false
                                gpsPhase = "Capture complete"
                                status = "Capture complete: 0 accepted, $receivedCount rejected. No readings met the 50 m accuracy limit. Move outdoors and try again."
                            } else {
                                fun distanceMeters(loc: Location): Float {
                                    val result = FloatArray(1)
                                    Location.distanceBetween(centerLat, centerLon, loc.latitude, loc.longitude, result)
                                    return result[0]
                                }
                                val distances = readings.map { distanceMeters(it).toDouble() }
                                val medianDistance = distances.medianOrNull() ?: 0.0
                                val outlierLimitMeters = maxOf(15.0, medianDistance * 3.0)
                                val accepted = readings.filter { distanceMeters(it) <= outlierLimitMeters }
                                gpsAcceptedCount = accepted.size
                                gpsRejectedCount = receivedCount - accepted.size
                                if (accepted.size < 3) {
                                    gpsCaptureActive = false
                                    gpsPhase = "Capture complete"
                                    status = "Capture complete: ${accepted.size} accepted, ${receivedCount - accepted.size} rejected. At least 3 stable readings are needed; keep the phone still and try again."
                                } else {
                                    latitude = accepted.map { it.latitude }.average()
                                    longitude = accepted.map { it.longitude }.average()
                                    accuracyFeet = accepted.map { it.accuracy.toDouble() }.medianOrNull()?.times(3.28084)
                                    val spreadFeet = accepted.maxOf(::distanceMeters) * 3.28084
                                    val spatiallyRejected = initiallyAccepted - accepted.size
                                    gpsCaptureActive = false
                                    gpsPhase = "Capture complete"
                                    status = "Capture complete: ${accepted.size} accepted, ${receivedCount - accepted.size} rejected (${spatiallyRejected} spatial outliers). Averaged coordinate uses the arithmetic mean of accepted fixes. Median reported accuracy: ${"%.1f".format(Locale.US, accuracyFeet)} ft; spread from center: ${"%.1f".format(Locale.US, spreadFeet)} ft. Phone estimates are not survey-grade validation."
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
            aimsLatitude = aimsLat.toDoubleOrNull(),
            aimsLongitude = aimsLon.toDoubleOrNull(),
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

        val header = "manhole_id,latitude,longitude,accuracy_feet,timestamp_iso,aims_latitude,aims_longitude,offset_feet,notes,photo_files,photo_count"
        val rows = all.map { s ->
            val offset = if (s.latitude != null && s.longitude != null && s.aimsLatitude != null && s.aimsLongitude != null)
                distanceFeet(s.latitude, s.longitude, s.aimsLatitude, s.aimsLongitude).toString() else ""
            val fileNames = s.photos.mapNotNull { rawUri -> photoIndex[s.timestamp to rawUri] }
            listOf(
                s.id, s.latitude?.toString() ?: "", s.longitude?.toString() ?: "",
                s.accuracyFeet?.toString() ?: "", iso(s.timestamp),
                s.aimsLatitude?.toString() ?: "", s.aimsLongitude?.toString() ?: "",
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

    val offset = if (latitude != null && longitude != null && aimsLat.toDoubleOrNull() != null && aimsLon.toDoubleOrNull() != null)
        distanceFeet(latitude!!, longitude!!, aimsLat.toDouble(), aimsLon.toDouble()) else null

    Scaffold(
        topBar = {
            TopAppBarCompat(
                title = "SEWER OPS",
                subtitle = "MANHOLE SURVEY • v0.1"
            )
        }
    ) { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding).padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            contentPadding = PaddingValues(top = 12.dp, bottom = 28.dp)
        ) {
            item {
                Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("CURRENT SURVEY", fontWeight = FontWeight.Bold)
                        OutlinedTextField(
                            value = manholeId, onValueChange = { manholeId = it },
                            label = { Text("Manhole ID") }, modifier = Modifier.fillMaxWidth(),
                            singleLine = true
                        )
                        OutlinedTextField(
                            value = aimsLat, onValueChange = { aimsLat = it },
                            label = { Text("Existing AIMS latitude (optional)") },
                            modifier = Modifier.fillMaxWidth(), singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal)
                        )
                        OutlinedTextField(
                            value = aimsLon, onValueChange = { aimsLon = it },
                            label = { Text("Existing AIMS longitude (optional)") },
                            modifier = Modifier.fillMaxWidth(), singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal)
                        )
                    }
                }
            }
            item {
                Card {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("GPS CAPTURE", fontWeight = FontWeight.Bold)
                        Text("Averaged latitude: ${latitude?.let { "%.7f".format(Locale.US, it) } ?: "—"}")
                        Text("Averaged longitude: ${longitude?.let { "%.7f".format(Locale.US, it) } ?: "—"}")
                        Text("Median reported accuracy: ${accuracyFeet?.let { "%.1f ft".format(Locale.US, it) } ?: "—"}")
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
                        Text("The displayed and saved coordinate is the arithmetic mean of accepted fixes after accuracy and spatial-outlier filtering.")
                    }
                }
            }
            item {
                Card {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("AIMS COMPARISON", fontWeight = FontWeight.Bold)
                        Text("Distance from entered AIMS point: ${offset?.let { "%.1f ft".format(Locale.US, it) } ?: "Enter AIMS coordinates and capture GPS"}")
                        Text("This is a review aid, not an automatic approval to change official coordinates.")
                    }
                }
            }
            item {
                Card {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("PHOTO & FIELD NOTES", fontWeight = FontWeight.Bold)
                        Button(onClick = { requestCamera() }, modifier = Modifier.fillMaxWidth()) { Text("Take photo for this manhole") }
                        Text("${photos.size} photo(s) attached to current unsaved survey")
                        OutlinedTextField(
                            value = notes, onValueChange = { notes = it },
                            label = { Text("Notes / landmarks / observations") },
                            modifier = Modifier.fillMaxWidth(), minLines = 2
                        )
                        Button(onClick = { saveSurvey() }, modifier = Modifier.fillMaxWidth()) { Text("Save manhole survey") }
                    }
                }
            }
            item {
                Card {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("EXPORT & STATUS", fontWeight = FontWeight.Bold)
                        Button(onClick = { exportCsv() }, modifier = Modifier.fillMaxWidth()) { Text("Export survey package (CSV + photos)") }
                        Text(status)
                        Text("Records are stored locally on this phone. Back up exported files; uninstalling the app can remove local records.")
                    }
                }
            }
            item { Text("SAVED SURVEYS (${surveys.size})", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold) }
            items(surveys) { s ->
                Card {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(s.id, fontWeight = FontWeight.Bold)
                        Text("${s.latitude?.let { "%.6f".format(Locale.US, it) } ?: "—"}, ${s.longitude?.let { "%.6f".format(Locale.US, it) } ?: "—"}")
                        Text("Accuracy: ${s.accuracyFeet?.let { "%.1f ft".format(Locale.US, it) } ?: "—"} • ${iso(s.timestamp)}")
                        if (s.notes.isNotBlank()) Text(s.notes)
                        Text("Photos: ${s.photos.size}")
                    }
                }
            }
        }
    }
}

private fun Iterable<Double>.medianOrNull(): Double? {
    val sorted = filter { it.isFinite() }.sorted()
    if (sorted.isEmpty()) return null
    val middle = sorted.size / 2
    return if (sorted.size % 2 == 1) sorted[middle]
    else (sorted[middle - 1] + sorted[middle]) / 2.0
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TopAppBarCompat(title: String, subtitle: String) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp)) {
        Text(title, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Black)
        Text(subtitle, style = MaterialTheme.typography.labelMedium)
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
