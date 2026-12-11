package com.example.racketvisionai

import android.Manifest
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Matrix
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.MediaStore
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.video.MediaStoreOutputOptions
import androidx.camera.video.Quality
import androidx.camera.video.QualitySelector
import androidx.camera.video.Recorder
import androidx.camera.video.Recording
import androidx.camera.video.VideoCapture
import androidx.camera.video.VideoRecordEvent
import androidx.camera.view.PreviewView
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackParameters
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import com.google.mediapipe.framework.image.BitmapImageBuilder
import com.google.mediapipe.tasks.components.containers.NormalizedLandmark
import com.google.mediapipe.tasks.core.BaseOptions
import com.google.mediapipe.tasks.vision.core.RunningMode
import com.google.mediapipe.tasks.vision.poselandmarker.PoseLandmarker
import com.google.mediapipe.tasks.vision.poselandmarker.PoseLandmarkerResult
import kotlinx.coroutines.delay
import java.util.concurrent.Executors
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.max
import kotlin.math.roundToInt

// ==========================================
// 1. NAVIGATION, SPORT MODES & BIOMECHANICS
// ==========================================

private const val RALLY_DURATION_SECONDS = 60

private val NeonGreen = Color(0xFF00E676)
private val NeonCyan = Color(0xFF00E5FF)
private val AmberGold = Color(0xFFFFC107)
private val DarkCardBg = Color(0xE60B1412)
private val DarkPillBg = Color(0xCC101C19)

enum class AppRoute {
    START,
    SELECT_SPORT,
    SELECT_STROKE,
    SELECT_SHOT,
    CAMERA_RALLY
}

enum class AiMode(val label: String, val shortLabel: String) {
    OFFLINE("Offline AI", "Offline"),
    ONLINE("Online AI", "Online")
}

enum class FilmingOrientation(val label: String) {
    VERTICAL("Vertical"),
    HORIZONTAL("Horizontal")
}

enum class RacketSport(val label: String, val upperLabel: String) {
    TENNIS("Tennis", "TENNIS"),
    PADEL("Padel", "PADEL"),
    PICKLEBALL("Pickleball", "PICKLEBALL")
}

enum class StrokeType(val label: String, val upperLabel: String) {
    VOLLEY("Volley", "VOLLEY"),
    FOREHAND("Forehand", "FOREHAND"),
    BACKHAND("Backhand", "BACKHAND")
}

enum class BackhandStyle(val shortCode: String, val label: String) {
    ONE_HANDED("1H", "Backhand: 1H"),
    TWO_HANDED("2H", "Backhand: 2H")
}

fun shotsFor(sport: RacketSport, stroke: StrokeType, backhandStyle: BackhandStyle): List<String> {
    return when (sport) {
        RacketSport.TENNIS -> when (stroke) {
            StrokeType.VOLLEY -> listOf("FOREHAND VOLLEY", "BACKHAND VOLLEY", "DROP VOLLEY")
            StrokeType.FOREHAND -> listOf("TOPSPIN FOREHAND", "FLAT FOREHAND", "INSIDE-OUT FOREHAND")
            StrokeType.BACKHAND -> listOf(
                "TOPSPIN ${backhandStyle.shortCode}",
                "SLICE ${backhandStyle.shortCode}",
                "FLAT ${backhandStyle.shortCode}"
            )
        }
        RacketSport.PADEL -> when (stroke) {
            StrokeType.VOLLEY -> listOf("BLOCK VOLLEY", "AGGRESSIVE VOLLEY", "WALL REBOUND")
            StrokeType.FOREHAND -> listOf("CONTROL FOREHAND", "BAJADA / TOPSPIN", "CHIOUITA")
            StrokeType.BACKHAND -> listOf(
                "CONTROL ${backhandStyle.shortCode}",
                "GLASS DEFENSE ${backhandStyle.shortCode}",
                "SLICE ${backhandStyle.shortCode}"
            )
        }
        RacketSport.PICKLEBALL -> when (stroke) {
            StrokeType.VOLLEY -> listOf("PUNCH VOLLEY", "BLOCK AT KITCHEN", "SPEED-UP")
            StrokeType.FOREHAND -> listOf("SOFT DINK", "THIRD-SHOT DROP", "DRIVE FOREHAND")
            StrokeType.BACKHAND -> listOf(
                "SOFT DINK ${backhandStyle.shortCode}",
                "THIRD-SHOT DROP ${backhandStyle.shortCode}",
                "ROLL ${backhandStyle.shortCode}"
            )
        }
    }
}

data class GroundstrokeMetrics(
    val landmarks: List<NormalizedLandmark> = emptyList(),
    val kneeBendAngle: Int = 0,
    val elbowAngle: Int = 0,
    val formScore: Int = 0,
    val cleanReps: Int = 0,
    val totalReps: Int = 0,
    val habitAlert: String? = null,
    val coachingTip: String = "Step into the frame and start your 1-minute rally"
)

data class RallySample(
    val elapsedSeconds: Int,
    val formScore: Int,
    val kneeBendAngle: Int,
    val habitAlert: String?
)

data class RallySummary(
    val durationSeconds: Int,
    val avgFormScore: Int,
    val avgKneeAngle: Int,
    val cleanReps: Int,
    val totalReps: Int,
    val topAlert: String?,
    val alertCount: Int,
    val feedbackHeadline: String,
    val feedbackDetail: String
)

fun buildRallySummary(
    samples: List<RallySample>,
    finalMetrics: GroundstrokeMetrics,
    elapsedSeconds: Int,
    sport: RacketSport,
    stroke: StrokeType,
    shot: String,
    aiMode: AiMode
): RallySummary {
    val safeDuration = elapsedSeconds.coerceAtLeast(1)
    if (samples.isEmpty()) {
        return RallySummary(
            durationSeconds = safeDuration,
            avgFormScore = finalMetrics.formScore,
            avgKneeAngle = finalMetrics.kneeBendAngle,
            cleanReps = finalMetrics.cleanReps,
            totalReps = finalMetrics.totalReps,
            topAlert = finalMetrics.habitAlert,
            alertCount = if (finalMetrics.habitAlert != null) 1 else 0,
            feedbackHeadline = "$sport • $shot (${safeDuration}s • ${aiMode.shortLabel})",
            feedbackDetail = finalMetrics.coachingTip
        )
    }

    val avgScore = samples.map { it.formScore }.average().roundToInt()
    val avgKnee = samples.map { it.kneeBendAngle }.average().roundToInt()
    val alerts = samples.mapNotNull { it.habitAlert }
    val topAlertEntry = alerts.groupingBy { it }.eachCount().maxByOrNull { it.value }
    val topAlert = topAlertEntry?.key
    val alertCount = topAlertEntry?.value ?: 0

    val detail = when {
        topAlert != null ->
            "[${aiMode.label}] In ${safeDuration}s of $sport $stroke ($shot), your main trigger was \"$topAlert\" ($alertCount frames). Avg form: $avgScore%, avg knee angle: ${avgKnee}°."
        avgScore >= 82 ->
            "[${aiMode.label}] Strong ${safeDuration}s $sport $stroke ($shot) rally! Avg form $avgScore% with consistent leg load (${avgKnee}° avg knee angle) and ${finalMetrics.cleanReps}/${finalMetrics.totalReps} clean reps."
        else ->
            "[${aiMode.label}] Solid ${safeDuration}s $sport $stroke ($shot) block (avg form $avgScore%). Focus on staying low and keeping contact out in front through fatigue."
    }

    return RallySummary(
        durationSeconds = safeDuration,
        avgFormScore = avgScore,
        avgKneeAngle = avgKnee,
        cleanReps = finalMetrics.cleanReps,
        totalReps = finalMetrics.totalReps,
        topAlert = topAlert,
        alertCount = alertCount,
        feedbackHeadline = "$sport • $shot (${safeDuration}s • ${aiMode.shortLabel})",
        feedbackDetail = detail
    )
}

class GroundstrokeAnalyzer(
    context: Context,
    private val onResults: (GroundstrokeMetrics) -> Unit
) {
    private val mainHandler = Handler(Looper.getMainLooper())
    private var poseLandmarker: PoseLandmarker? = null

    var currentSport: RacketSport = RacketSport.TENNIS
    var currentStroke: StrokeType = StrokeType.FOREHAND
    var currentShot: String = "TOPSPIN FOREHAND"
    var backhandStyle: BackhandStyle = BackhandStyle.ONE_HANDED
    var isLeftHanded: Boolean = false
    var aiMode: AiMode = AiMode.OFFLINE
    var isFrontCamera: Boolean = false

    private var cleanRepCount = 0
    private var totalRepCount = 0
    private var wasSwinging = false
    private var lastSwingTimestamp = 0L

    init {
        val baseOptions = BaseOptions.builder()
            .setModelAssetPath("pose_landmarker_lite.task")
            .build()

        val options = PoseLandmarker.PoseLandmarkerOptions.builder()
            .setBaseOptions(baseOptions)
            .setRunningMode(RunningMode.LIVE_STREAM)
            .setNumPoses(1)
            .setMinPoseDetectionConfidence(0.5f)
            .setMinTrackingConfidence(0.5f)
            .setResultListener { result: PoseLandmarkerResult, _ ->
                processPoseResult(result)
            }
            .build()

        poseLandmarker = PoseLandmarker.createFromOptions(context, options)
    }

    fun resetRallyStats() {
        cleanRepCount = 0
        totalRepCount = 0
        wasSwinging = false
        lastSwingTimestamp = 0L
    }

    fun close() {
        poseLandmarker?.close()
        poseLandmarker = null
    }

    fun analyzeFrame(imageProxy: ImageProxy) {
        val frameTime = SystemClock.uptimeMillis()
        val bitmap = imageProxy.toBitmap()
        val matrix = Matrix().apply {
            postRotate(imageProxy.imageInfo.rotationDegrees.toFloat())
            if (isFrontCamera) {
                postScale(-1f, 1f)
            }
        }
        val rotatedBitmap = Bitmap.createBitmap(
            bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true
        )
        val mpImage = BitmapImageBuilder(rotatedBitmap).build()
        poseLandmarker?.detectAsync(mpImage, frameTime)
        imageProxy.close()
    }

    private fun processPoseResult(result: PoseLandmarkerResult) {
        val pose = result.landmarks().firstOrNull() ?: return
        if (pose.size < 29) return

        val shoulderIdx = if (isLeftHanded) 11 else 12
        val elbowIdx = if (isLeftHanded) 13 else 14
        val wristIdx = if (isLeftHanded) 15 else 16
        val hipIdx = if (isLeftHanded) 23 else 24
        val kneeIdx = if (isLeftHanded) 25 else 26
        val ankleIdx = if (isLeftHanded) 27 else 28

        val elbowAngle = calculateAngle(pose[shoulderIdx], pose[elbowIdx], pose[wristIdx]).toInt()
        val kneeAngle = calculateAngle(pose[hipIdx], pose[kneeIdx], pose[ankleIdx]).toInt()

        val wristBehindHip = if (isLeftHanded) {
            pose[wristIdx].x() - pose[hipIdx].x()
        } else {
            pose[hipIdx].x() - pose[wristIdx].x()
        }

        val now = SystemClock.uptimeMillis()
        var habitWarning: String? = null
        var tip = ""
        var score = 80
        val modeTag = if (aiMode == AiMode.ONLINE) "[Online AI • $currentShot]" else "[Offline AI • $currentShot]"

        when (currentSport) {
            RacketSport.TENNIS -> {
                val kneeScore = max(0, 100 - abs(kneeAngle - 120))
                val swingScore = if (elbowAngle in 115..165) 95 else 72
                score = ((kneeScore + swingScore) / 2).coerceIn(45, 99)

                if (kneeAngle > 148) {
                    habitWarning = "Stiff Knees — Load Legs!"
                    val diff = kneeAngle - 120
                    tip = "$modeTag Bend knees ${diff}° deeper for heavy topspin power"
                } else if (elbowAngle < 105) {
                    tip = "$modeTag Extend hitting arm out in front of your front hip at contact"
                } else {
                    tip = "$modeTag Great Tennis unit turn! Low-to-high brush through the ball"
                }
            }

            RacketSport.PADEL -> {
                val isOverSwinging = wristBehindHip > 0.14f
                val kneeScore = max(0, 100 - abs(kneeAngle - 115))
                score = (if (isOverSwinging) kneeScore - 25 else kneeScore).coerceIn(40, 99)

                if (isOverSwinging) {
                    habitWarning = "TENNIS BACKSWING ALERT!"
                    tip = "$modeTag Keep paddle in front of your torso — shorten swing for glass rebounds"
                } else if (kneeAngle > 142) {
                    tip = "$modeTag Get lower in your knees for low padel wall bounces"
                } else {
                    tip = "$modeTag Compact Padel ready stance! Clean block and control in front"
                }
            }

            RacketSport.PICKLEBALL -> {
                val isBigSwing = wristBehindHip > 0.11f || elbowAngle > 155
                val kneeScore = max(0, 100 - abs(kneeAngle - 110))
                score = (if (isBigSwing) kneeScore - 25 else kneeScore).coerceIn(40, 99)

                if (isBigSwing) {
                    habitWarning = "BIG SWING / WRIST FLICK ALERT!"
                    tip = "$modeTag Lock your wrist and lift softly from the shoulder at the kitchen line"
                } else if (kneeAngle > 138) {
                    tip = "$modeTag Drop hips lower at the Non-Volley Zone for fast hands"
                } else {
                    tip = "$modeTag Textbook Pickleball dink posture! Soft hands and low centre of gravity"
                }
            }
        }

        val wristNearCenter = abs(pose[wristIdx].x() - pose[hipIdx].x()) < 0.08f
        if (wristNearCenter && !wasSwinging && (now - lastSwingTimestamp > 1400L)) {
            wasSwinging = true
            lastSwingTimestamp = now
            totalRepCount++
            if (habitWarning == null && score >= 75) {
                cleanRepCount++
            }
        } else if (!wristNearCenter) {
            wasSwinging = false
        }

        val emitted = GroundstrokeMetrics(
            landmarks = pose,
            kneeBendAngle = kneeAngle,
            elbowAngle = elbowAngle,
            formScore = score,
            cleanReps = cleanRepCount,
            totalReps = totalRepCount,
            habitAlert = habitWarning,
            coachingTip = tip
        )

        mainHandler.post {
            onResults(emitted)
        }
    }

    private fun calculateAngle(a: NormalizedLandmark, b: NormalizedLandmark, c: NormalizedLandmark): Double {
        val radians = atan2((c.y() - b.y()).toDouble(), (c.x() - b.x()).toDouble()) -
                atan2((a.y() - b.y()).toDouble(), (a.x() - b.x()).toDouble())
        var angle = abs(radians * 180.0 / Math.PI)
        if (angle > 180.0) angle = 360.0 - angle
        return angle
    }
}

// ==========================================
// 2. MAIN ACTIVITY, PERMISSIONS & FLOW
// ==========================================

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            RacketVisionApp()
        }
    }
}

@Composable
fun RacketVisionApp() {
    val context = LocalContext.current
    var hasPermissions by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED &&
                ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        )
    }

    val launcher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { perms ->
        hasPermissions = perms.values.all { it }
    }

    LaunchedEffect(Unit) {
        if (!hasPermissions) {
            launcher.launch(arrayOf(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO))
        }
    }

    if (!hasPermissions) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black),
            contentAlignment = Alignment.Center
        ) {
            Text(
                "Please grant Camera & Mic permissions to start RacketVision AI",
                color = Color.White,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(24.dp)
            )
        }
        return
    }

    var currentRoute by remember { mutableStateOf(AppRoute.START) }
    var selectedSport by remember { mutableStateOf(RacketSport.TENNIS) }
    var selectedStroke by remember { mutableStateOf(StrokeType.FOREHAND) }
    var selectedShot by remember { mutableStateOf("TOPSPIN FOREHAND") }
    var backhandStyle by remember { mutableStateOf(BackhandStyle.ONE_HANDED) }
    var isLeftHanded by remember { mutableStateOf(false) }
    var aiMode by remember { mutableStateOf(AiMode.OFFLINE) }

    val handLabel = if (isLeftHanded) "Left-Handed" else "Right-Handed"

    when (currentRoute) {
        AppRoute.START -> GripStyleStartScreen(
            isLeftHanded = isLeftHanded,
            aiMode = aiMode,
            onToggleHandedness = { isLeftHanded = !isLeftHanded },
            onToggleAiMode = {
                aiMode = if (aiMode == AiMode.OFFLINE) AiMode.ONLINE else AiMode.OFFLINE
            },
            onStart = { currentRoute = AppRoute.SELECT_SPORT }
        )

        AppRoute.SELECT_SPORT -> GripStyleSportScreen(
            handLabel = handLabel,
            aiMode = aiMode,
            onSelectSport = { sport ->
                selectedSport = sport
                currentRoute = AppRoute.SELECT_STROKE
            },
            onMainMenu = { currentRoute = AppRoute.START }
        )

        AppRoute.SELECT_STROKE -> GripStyleStrokeScreen(
            sport = selectedSport,
            handLabel = handLabel,
            backhandStyle = backhandStyle,
            onBackhandStyleChange = { backhandStyle = it },
            onBackToSport = { currentRoute = AppRoute.SELECT_SPORT },
            onMainMenu = { currentRoute = AppRoute.START },
            onSelectStroke = { stroke ->
                selectedStroke = stroke
                val availableShots = shotsFor(selectedSport, stroke, backhandStyle)
                selectedShot = availableShots.first()
                currentRoute = AppRoute.SELECT_SHOT
            }
        )

        AppRoute.SELECT_SHOT -> GripStyleShotScreen(
            sport = selectedSport,
            stroke = selectedStroke,
            handLabel = handLabel,
            shots = shotsFor(selectedSport, selectedStroke, backhandStyle),
            onBackToStroke = { currentRoute = AppRoute.SELECT_STROKE },
            onMainMenu = { currentRoute = AppRoute.START },
            onSelectShotAndRecord = { shot ->
                selectedShot = shot
                currentRoute = AppRoute.CAMERA_RALLY
            }
        )

        AppRoute.CAMERA_RALLY -> GroundstrokeCameraScreen(
            selectedSport = selectedSport,
            selectedStroke = selectedStroke,
            selectedShot = selectedShot,
            backhandStyle = backhandStyle,
            isLeftHanded = isLeftHanded,
            aiMode = aiMode,
            onBackToShots = { currentRoute = AppRoute.SELECT_SHOT }
        )
    }
}

// ==========================================
// 3. GRIP-STYLE PRE-RECORDING SCREENS
// ==========================================

@Composable
private fun CourtBackdrop(content: @Composable BoxScope.() -> Unit) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    colors = listOf(
                        Color(0xFF040A08),
                        Color(0xFF071A15),
                        Color(0xFF040908)
                    )
                )
            )
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val w = size.width
            val h = size.height
            val lineColor = NeonGreen.copy(alpha = 0.14f)

            drawLine(lineColor, Offset(w * 0.12f, h * 0.68f), Offset(w * 0.88f, h * 0.68f), 2f)
            drawLine(lineColor, Offset(w * 0.22f, h * 0.78f), Offset(w * 0.78f, h * 0.78f), 2f)
            drawLine(lineColor, Offset(w * 0.30f, h * 0.90f), Offset(w * 0.70f, h * 0.90f), 2f)
            drawLine(lineColor, Offset(w * 0.50f, h * 0.68f), Offset(w * 0.50f, h * 0.90f), 2f)
            drawLine(lineColor, Offset(w * 0.32f, h * 0.68f), Offset(w * 0.22f, h * 0.90f), 2f)
            drawLine(lineColor, Offset(w * 0.68f, h * 0.68f), Offset(w * 0.78f, h * 0.90f), 2f)
        }
        content()
    }
}

@Composable
private fun GripStyleStartScreen(
    isLeftHanded: Boolean,
    aiMode: AiMode,
    onToggleHandedness: () -> Unit,
    onToggleAiMode: () -> Unit,
    onStart: () -> Unit
) {
    CourtBackdrop {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .padding(horizontal = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Text(
                text = "RacketVision AI",
                color = NeonGreen,
                fontSize = 38.sp,
                fontWeight = FontWeight.ExtraBold,
                textAlign = TextAlign.Center
            )

            Spacer(modifier = Modifier.height(10.dp))

            Text(
                text = "Tennis • Padel • Pickleball",
                color = Color.White,
                fontSize = 19.sp,
                fontWeight = FontWeight.SemiBold,
                textAlign = TextAlign.Center
            )

            Spacer(modifier = Modifier.height(6.dp))

            Text(
                text = "60s Rally Telemetry & Form Coach",
                color = Color.White.copy(alpha = 0.85f),
                fontSize = 16.sp,
                textAlign = TextAlign.Center
            )

            Spacer(modifier = Modifier.height(20.dp))

            FilterChip(
                selected = isLeftHanded,
                onClick = onToggleHandedness,
                label = {
                    Text(
                        text = if (isLeftHanded) "Stance: Left-Handed (Tap to switch)" else "Stance: Right-Handed (Tap to switch)",
                        color = Color.White,
                        fontSize = 12.sp
                    )
                },
                colors = FilterChipDefaults.filterChipColors(
                    containerColor = DarkPillBg,
                    selectedContainerColor = Color(0xFF122C24)
                ),
                border = FilterChipDefaults.filterChipBorder(
                    enabled = true,
                    selected = isLeftHanded,
                    borderColor = NeonGreen.copy(alpha = 0.5f),
                    selectedBorderColor = NeonGreen
                )
            )

            Spacer(modifier = Modifier.height(10.dp))

            FilterChip(
                selected = aiMode == AiMode.ONLINE,
                onClick = onToggleAiMode,
                label = {
                    Text(
                        text = "AI Engine: ${aiMode.label} (Tap to switch)",
                        color = if (aiMode == AiMode.ONLINE) NeonCyan else NeonGreen,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                },
                colors = FilterChipDefaults.filterChipColors(
                    containerColor = DarkPillBg,
                    selectedContainerColor = Color(0xFF0E252B)
                ),
                border = FilterChipDefaults.filterChipBorder(
                    enabled = true,
                    selected = aiMode == AiMode.ONLINE,
                    borderColor = NeonCyan.copy(alpha = 0.5f),
                    selectedBorderColor = NeonCyan
                )
            )

            Spacer(modifier = Modifier.height(24.dp))

            OutlinedButton(
                onClick = onStart,
                shape = CircleShape,
                border = BorderStroke(1.5.dp, NeonGreen),
                colors = ButtonDefaults.outlinedButtonColors(
                    containerColor = Color(0x660B1D17),
                    contentColor = NeonGreen
                ),
                contentPadding = PaddingValues(horizontal = 32.dp, vertical = 12.dp)
            ) {
                Text(
                    text = "START  →",
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 1.sp
                )
            }
        }
    }
}

@Composable
private fun GripStyleSportScreen(
    handLabel: String,
    aiMode: AiMode,
    onSelectSport: (RacketSport) -> Unit,
    onMainMenu: () -> Unit
) {
    CourtBackdrop {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .padding(horizontal = 24.dp, vertical = 20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            Spacer(modifier = Modifier.height(12.dp))

            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    text = "RacketVision AI",
                    color = NeonGreen,
                    fontSize = 36.sp,
                    fontWeight = FontWeight.ExtraBold,
                    textAlign = TextAlign.Center
                )
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = "$handLabel • ${aiMode.shortLabel}\nSelect Sport",
                    color = Color.White,
                    fontSize = 22.sp,
                    fontWeight = FontWeight.Bold,
                    lineHeight = 28.sp,
                    textAlign = TextAlign.Center
                )
            }

            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                RacketSport.entries.forEach { sport ->
                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onSelectSport(sport) },
                        shape = RoundedCornerShape(24.dp),
                        color = DarkCardBg,
                        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.14f))
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 24.dp, vertical = 24.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = sport.upperLabel,
                                color = Color.White,
                                fontSize = 22.sp,
                                fontWeight = FontWeight.ExtraBold
                            )
                            Text(
                                text = "→",
                                color = NeonCyan,
                                fontSize = 20.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }
            }

            OutlinedButton(
                onClick = onMainMenu,
                shape = CircleShape,
                border = BorderStroke(1.dp, Color.White.copy(alpha = 0.2f)),
                colors = ButtonDefaults.outlinedButtonColors(
                    containerColor = DarkPillBg,
                    contentColor = Color.White
                ),
                contentPadding = PaddingValues(horizontal = 24.dp, vertical = 12.dp)
            ) {
                Text("← Main Menu", fontSize = 15.sp, fontWeight = FontWeight.Medium)
            }
        }
    }
}

@Composable
private fun GripStyleStrokeScreen(
    sport: RacketSport,
    handLabel: String,
    backhandStyle: BackhandStyle,
    onBackhandStyleChange: (BackhandStyle) -> Unit,
    onBackToSport: () -> Unit,
    onMainMenu: () -> Unit,
    onSelectStroke: (StrokeType) -> Unit
) {
    CourtBackdrop {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp, vertical = 16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    OutlinedButton(
                        onClick = onBackToSport,
                        shape = CircleShape,
                        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.2f)),
                        colors = ButtonDefaults.outlinedButtonColors(
                            containerColor = DarkPillBg,
                            contentColor = Color.White
                        )
                    ) {
                        Text("← Sport", fontSize = 14.sp)
                    }

                    OutlinedButton(
                        onClick = onMainMenu,
                        shape = CircleShape,
                        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.2f)),
                        colors = ButtonDefaults.outlinedButtonColors(
                            containerColor = DarkPillBg,
                            contentColor = NeonGreen
                        )
                    ) {
                        Text("Main Menu", fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                    }
                }

                Spacer(modifier = Modifier.height(14.dp))

                Text(
                    text = sport.upperLabel,
                    color = NeonGreen,
                    fontSize = 32.sp,
                    fontWeight = FontWeight.ExtraBold
                )
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = "$handLabel • Select\nStroke",
                    color = Color.White,
                    fontSize = 21.sp,
                    fontWeight = FontWeight.Bold,
                    lineHeight = 27.sp,
                    textAlign = TextAlign.Center
                )
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f, fill = false)
                    .verticalScroll(rememberScrollState())
                    .padding(vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                StrokeType.entries.forEach { stroke ->
                    val title = if (stroke == StrokeType.BACKHAND) {
                        "BACKHAND (${backhandStyle.shortCode})"
                    } else {
                        stroke.upperLabel
                    }

                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onSelectStroke(stroke) },
                        shape = RoundedCornerShape(22.dp),
                        color = DarkCardBg,
                        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.14f))
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 20.dp, vertical = 20.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = title,
                                color = Color.White,
                                fontSize = 18.sp,
                                fontWeight = FontWeight.ExtraBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f).padding(end = 12.dp)
                            )
                            Text(
                                text = "Shots →",
                                color = NeonCyan,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                softWrap = false
                            )
                        }
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                BackhandStyle.entries.forEach { style ->
                    val selected = backhandStyle == style
                    Button(
                        onClick = { onBackhandStyleChange(style) },
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp),
                        shape = CircleShape,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = if (selected) AmberGold else DarkPillBg,
                            contentColor = if (selected) Color.Black else Color.White
                        )
                    ) {
                        Text(
                            text = style.label,
                            fontWeight = FontWeight.Bold,
                            fontSize = 14.sp,
                            maxLines = 1
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun GripStyleShotScreen(
    sport: RacketSport,
    stroke: StrokeType,
    handLabel: String,
    shots: List<String>,
    onBackToStroke: () -> Unit,
    onMainMenu: () -> Unit,
    onSelectShotAndRecord: (String) -> Unit
) {
    CourtBackdrop {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp, vertical = 16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    OutlinedButton(
                        onClick = onBackToStroke,
                        shape = CircleShape,
                        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.2f)),
                        colors = ButtonDefaults.outlinedButtonColors(
                            containerColor = DarkPillBg,
                            contentColor = Color.White
                        )
                    ) {
                        Text("← Stroke", fontSize = 14.sp)
                    }

                    OutlinedButton(
                        onClick = onMainMenu,
                        shape = CircleShape,
                        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.2f)),
                        colors = ButtonDefaults.outlinedButtonColors(
                            containerColor = DarkPillBg,
                            contentColor = NeonGreen
                        )
                    ) {
                        Text("Main Menu", fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                    }
                }

                Spacer(modifier = Modifier.height(16.dp))

                Text(
                    text = "${sport.upperLabel} • ${stroke.label}",
                    color = NeonGreen,
                    fontSize = 28.sp,
                    fontWeight = FontWeight.ExtraBold,
                    textAlign = TextAlign.Center
                )
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = "$handLabel • Select Shot (60s Rally)",
                    color = Color.White,
                    fontSize = 19.sp,
                    fontWeight = FontWeight.Bold,
                    textAlign = TextAlign.Center
                )
            }

            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                shots.forEach { shotName ->
                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onSelectShotAndRecord(shotName) },
                        shape = RoundedCornerShape(22.dp),
                        color = DarkCardBg,
                        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.14f))
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 20.dp, vertical = 20.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = shotName,
                                color = Color.White,
                                fontSize = 17.sp,
                                fontWeight = FontWeight.ExtraBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f).padding(end = 12.dp)
                            )
                            Text(
                                text = "60s Rally →",
                                color = NeonGreen,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                softWrap = false
                            )
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(12.dp))
        }
    }
}

// ==========================================
// 4. 1-MINUTE RALLY CAMERA + REPLAY FEEDBACK
// ==========================================

@Composable
fun GroundstrokeCameraScreen(
    selectedSport: RacketSport,
    selectedStroke: StrokeType,
    selectedShot: String,
    backhandStyle: BackhandStyle,
    isLeftHanded: Boolean,
    aiMode: AiMode,
    onBackToShots: () -> Unit
) {
    val context = LocalContext.current
    val activity = context as ComponentActivity

    var metrics by remember { mutableStateOf(GroundstrokeMetrics()) }
    var isFrontCamera by remember { mutableStateOf(false) }
    var orientation by remember { mutableStateOf(FilmingOrientation.VERTICAL) }
    var isRecording by remember { mutableStateOf(false) }
    var secondsRemaining by remember { mutableIntStateOf(RALLY_DURATION_SECONDS) }
    var activeRecording by remember { mutableStateOf<Recording?>(null) }
    var videoCapture by remember { mutableStateOf<VideoCapture<Recorder>?>(null) }

    val rallySamples = remember { mutableStateListOf<RallySample>() }
    var savedReplayUri by remember { mutableStateOf<Uri?>(null) }
    var lastRallySummary by remember { mutableStateOf<RallySummary?>(null) }

    val analysisExecutor = remember { Executors.newSingleThreadExecutor() }
    val analyzer = remember {
        GroundstrokeAnalyzer(context) { newMetrics ->
            metrics = newMetrics
        }
    }

    LaunchedEffect(selectedSport, selectedStroke, selectedShot, backhandStyle, isLeftHanded, aiMode, isFrontCamera) {
        analyzer.currentSport = selectedSport
        analyzer.currentStroke = selectedStroke
        analyzer.currentShot = selectedShot
        analyzer.backhandStyle = backhandStyle
        analyzer.isLeftHanded = isLeftHanded
        analyzer.aiMode = aiMode
        analyzer.isFrontCamera = isFrontCamera
    }

    LaunchedEffect(isRecording, metrics.formScore, metrics.kneeBendAngle, metrics.habitAlert) {
        if (isRecording) {
            val elapsed = (RALLY_DURATION_SECONDS - secondsRemaining).coerceAtLeast(0)
            rallySamples.add(
                RallySample(
                    elapsedSeconds = elapsed,
                    formScore = metrics.formScore,
                    kneeBendAngle = metrics.kneeBendAngle,
                    habitAlert = metrics.habitAlert
                )
            )
        }
    }

    fun finishRallyRecording() {
        val elapsed = (RALLY_DURATION_SECONDS - secondsRemaining).coerceAtLeast(1)
        lastRallySummary = buildRallySummary(
            samples = rallySamples.toList(),
            finalMetrics = metrics,
            elapsedSeconds = elapsed,
            sport = selectedSport,
            stroke = selectedStroke,
            shot = selectedShot,
            aiMode = aiMode
        )
        activeRecording?.stop()
        activeRecording = null
        isRecording = false
    }

    LaunchedEffect(isRecording) {
        if (isRecording) {
            secondsRemaining = RALLY_DURATION_SECONDS
            while (isRecording && secondsRemaining > 0) {
                delay(1000L)
                secondsRemaining -= 1
            }
            if (isRecording && secondsRemaining <= 0) {
                finishRallyRecording()
            }
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            activeRecording?.stop()
            analyzer.close()
            analysisExecutor.shutdown()
        }
    }

    if (savedReplayUri != null) {
        GroundstrokeReplayScreen(
            videoUri = savedReplayUri!!,
            summary = lastRallySummary ?: buildRallySummary(
                samples = emptyList(),
                finalMetrics = metrics,
                elapsedSeconds = RALLY_DURATION_SECONDS,
                sport = selectedSport,
                stroke = selectedStroke,
                shot = selectedShot,
                aiMode = aiMode
            ),
            onClose = { savedReplayUri = null }
        )
        return
    }

    val cameraSelector = if (isFrontCamera) {
        CameraSelector.DEFAULT_FRONT_CAMERA
    } else {
        CameraSelector.DEFAULT_BACK_CAMERA
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
    ) {
        // Camera viewfinder: full-bleed for Vertical, 16:9 letterboxed box for Horizontal
        Box(
            modifier = Modifier
                .align(Alignment.Center)
                .then(
                    if (orientation == FilmingOrientation.VERTICAL) {
                        Modifier.fillMaxSize()
                    } else {
                        Modifier
                            .fillMaxWidth()
                            .aspectRatio(16f / 9f)
                    }
                )
        ) {
            AndroidView(
                key = "$isFrontCamera-$orientation",
                modifier = Modifier.fillMaxSize(),
                factory = { ctx ->
                    val previewView = PreviewView(ctx).apply {
                        scaleType = PreviewView.ScaleType.FILL_CENTER
                    }
                    val cameraProviderFuture = ProcessCameraProvider.getInstance(ctx)
                    cameraProviderFuture.addListener({
                        val cameraProvider = cameraProviderFuture.get()
                        val preview = Preview.Builder().build().also {
                            it.setSurfaceProvider(previewView.surfaceProvider)
                        }

                        val recorder = Recorder.Builder()
                            .setQualitySelector(QualitySelector.from(Quality.FHD))
                            .build()
                        videoCapture = VideoCapture.withOutput(recorder)

                        val imageAnalysis = ImageAnalysis.Builder()
                            .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                            .build()
                            .also {
                                it.setAnalyzer(analysisExecutor) { proxy ->
                                    analyzer.analyzeFrame(proxy)
                                }
                            }

                        cameraProvider.unbindAll()
                        cameraProvider.bindToLifecycle(
                            activity,
                            cameraSelector,
                            preview,
                            videoCapture,
                            imageAnalysis
                        )
                    }, ContextCompat.getMainExecutor(ctx))
                    previewView
                }
            )

            GroundstrokeStickOverlay(metrics)
        }

        // Top HUD: back button, 60s countdown, camera flip, and vertical/horizontal toggle
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .statusBarsPadding()
                .padding(top = 8.dp, start = 12.dp, end = 12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Surface(
                    shape = CircleShape,
                    color = DarkPillBg,
                    modifier = Modifier.clickable {
                        if (isRecording) finishRallyRecording()
                        onBackToShots()
                    }
                ) {
                    Text(
                        text = "← Shots",
                        color = Color.White,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 13.sp,
                        maxLines = 1,
                        softWrap = false,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                    )
                }

                Surface(
                    shape = CircleShape,
                    color = if (isRecording) Color(0xE6FF3B30) else DarkPillBg
                ) {
                    val mins = secondsRemaining / 60
                    val secs = secondsRemaining % 60
                    Text(
                        text = String.format("%02d:%02d", mins, secs),
                        color = Color.White,
                        fontWeight = FontWeight.ExtraBold,
                        fontSize = 14.sp,
                        maxLines = 1,
                        softWrap = false,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp)
                    )
                }

                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Surface(
                        shape = CircleShape,
                        color = DarkPillBg,
                        modifier = Modifier.clickable { isFrontCamera = !isFrontCamera }
                    ) {
                        Text(
                            text = if (isFrontCamera) "Front" else "Back",
                            color = NeonCyan,
                            fontWeight = FontWeight.Bold,
                            fontSize = 12.sp,
                            maxLines = 1,
                            softWrap = false,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp)
                        )
                    }

                    Surface(
                        shape = CircleShape,
                        color = DarkPillBg,
                        modifier = Modifier.clickable {
                            orientation = if (orientation == FilmingOrientation.VERTICAL) {
                                FilmingOrientation.HORIZONTAL
                            } else {
                                FilmingOrientation.VERTICAL
                            }
                        }
                    ) {
                        Text(
                            text = if (orientation == FilmingOrientation.VERTICAL) "Vert" else "Horiz",
                            color = NeonGreen,
                            fontWeight = FontWeight.Bold,
                            fontSize = 12.sp,
                            maxLines = 1,
                            softWrap = false,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp)
                        )
                    }
                }
            }

            Text(
                text = "${selectedSport.upperLabel} • $selectedShot • ${aiMode.shortLabel}",
                color = NeonGreen,
                fontSize = 13.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .padding(top = 6.dp)
                    .background(Color(0x99000000), RoundedCornerShape(8.dp))
                    .padding(horizontal = 8.dp, vertical = 4.dp)
            )

            metrics.habitAlert?.let { alertMsg ->
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 8.dp)
                        .background(Color(0xDDFF3B30), RoundedCornerShape(12.dp))
                        .padding(horizontal = 14.dp, vertical = 8.dp)
                ) {
                    Text(
                        text = alertMsg,
                        color = Color.White,
                        fontWeight = FontWeight.Bold,
                        fontSize = 13.sp
                    )
                }
            }
        }

        // Bottom HUD: record button + live telemetry card
        Column(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(16.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Button(
                onClick = {
                    if (isRecording) {
                        finishRallyRecording()
                    } else {
                        val capture = videoCapture ?: return@Button
                        rallySamples.clear()
                        analyzer.resetRallyStats()
                        lastRallySummary = null

                        val contentValues = ContentValues().apply {
                            put(
                                MediaStore.MediaColumns.DISPLAY_NAME,
                                "${selectedSport.label}_${selectedShot.replace(" ", "_")}_${System.currentTimeMillis()}.mp4"
                            )
                            put(MediaStore.MediaColumns.MIME_TYPE, "video/mp4")
                        }
                        val outputOptions = MediaStoreOutputOptions.Builder(
                            context.contentResolver,
                            MediaStore.Video.Media.EXTERNAL_CONTENT_URI
                        ).setContentValues(contentValues).build()

                        activeRecording = capture.output
                            .prepareRecording(context, outputOptions)
                            .withAudioEnabled()
                            .start(ContextCompat.getMainExecutor(context)) { event ->
                                if (event is VideoRecordEvent.Finalize && !event.hasError()) {
                                    savedReplayUri = event.outputResults.outputUri
                                }
                            }
                        isRecording = true
                    }
                },
                colors = ButtonDefaults.buttonColors(
                    containerColor = if (isRecording) Color.Red else NeonGreen
                ),
                shape = CircleShape,
                modifier = Modifier.padding(bottom = 10.dp)
            ) {
                Text(
                    text = if (isRecording) "STOP & REVIEW RALLY" else "START 60s RALLY",
                    color = if (isRecording) Color.White else Color.Black,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    softWrap = false
                )
            }

            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(24.dp),
                colors = CardDefaults.cardColors(containerColor = Color(0xCC121A1E))
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        SportMetricGauge("Form Score", "${metrics.formScore}%", NeonGreen, Modifier.weight(1f))
                        SportMetricGauge("Clean Reps", "${metrics.cleanReps}/${metrics.totalReps}", NeonCyan, Modifier.weight(1f))
                        SportMetricGauge("Knee Load", "${metrics.kneeBendAngle}°", NeonCyan, Modifier.weight(1f))
                    }

                    Spacer(modifier = Modifier.height(12.dp))

                    Text(
                        text = metrics.coachingTip,
                        color = Color.White,
                        fontSize = 14.sp,
                        lineHeight = 19.sp
                    )
                }
            }
        }
    }
}

// ==========================================
// 5. NEON STICK FIGURE & REPLAY
// ==========================================

@Composable
fun GroundstrokeStickOverlay(metrics: GroundstrokeMetrics) {
    val landmarks = metrics.landmarks
    if (landmarks.isEmpty()) return

    val connections = listOf(
        11 to 12, 11 to 13, 13 to 15, 12 to 14, 14 to 16,
        11 to 23, 12 to 24, 23 to 24, 23 to 25, 25 to 27, 24 to 26, 26 to 28
    )

    Canvas(modifier = Modifier.fillMaxSize()) {
        val skeletonColor = if (metrics.habitAlert == null) NeonGreen else Color(0xFFFF9500)

        connections.forEach { (startIdx, endIdx) ->
            if (startIdx < landmarks.size && endIdx < landmarks.size) {
                val start = Offset(landmarks[startIdx].x() * size.width, landmarks[startIdx].y() * size.height)
                val end = Offset(landmarks[endIdx].x() * size.width, landmarks[endIdx].y() * size.height)
                drawLine(color = skeletonColor, start = start, end = end, strokeWidth = 10f, cap = StrokeCap.Round)
            }
        }

        listOf(11, 12, 13, 14, 15, 16, 23, 24, 25, 26, 27, 28).forEach { idx ->
            if (idx < landmarks.size) {
                drawCircle(
                    color = Color.White,
                    radius = 11f,
                    center = Offset(landmarks[idx].x() * size.width, landmarks[idx].y() * size.height)
                )
            }
        }
    }
}

@Composable
fun SportMetricGauge(label: String, value: String, ringColor: Color, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier.padding(horizontal = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Box(contentAlignment = Alignment.Center, modifier = Modifier.size(76.dp)) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                drawArc(
                    color = ringColor.copy(alpha = 0.25f),
                    startAngle = 0f, sweepAngle = 360f, useCenter = false,
                    style = Stroke(width = 7.dp.toPx())
                )
                drawArc(
                    color = ringColor,
                    startAngle = -90f, sweepAngle = 285f, useCenter = false,
                    style = Stroke(width = 7.dp.toPx(), cap = StrokeCap.Round)
                )
            }
            Text(
                text = value,
                color = Color.White,
                fontWeight = FontWeight.Bold,
                fontSize = 13.sp,
                maxLines = 1
            )
        }
        Spacer(modifier = Modifier.height(6.dp))
        Text(
            text = label,
            color = Color.LightGray,
            fontSize = 11.sp,
            maxLines = 1
        )
    }
}

@Composable
fun GroundstrokeReplayScreen(
    videoUri: Uri,
    summary: RallySummary,
    onClose: () -> Unit
) {
    val context = LocalContext.current
    var playbackSpeed by remember { mutableFloatStateOf(0.5f) }
    var sliderPosition by remember { mutableFloatStateOf(0f) }
    var videoDuration by remember { mutableLongStateOf(1L) }

    val exoPlayer = remember {
        ExoPlayer.Builder(context).build().apply {
            setMediaItem(MediaItem.fromUri(videoUri))
            repeatMode = ExoPlayer.REPEAT_MODE_ALL
            playbackParameters = PlaybackParameters(playbackSpeed)
            prepare()
            playWhenReady = true
        }
    }

    LaunchedEffect(exoPlayer) {
        while (true) {
            if (exoPlayer.duration > 0) {
                videoDuration = exoPlayer.duration
                sliderPosition = exoPlayer.currentPosition.toFloat() / videoDuration
            }
            delay(50L)
        }
    }

    DisposableEffect(Unit) {
        onDispose { exoPlayer.release() }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
    ) {
        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { ctx ->
                PlayerView(ctx).apply {
                    player = exoPlayer
                    useController = false
                    layoutParams = FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT
                    )
                }
            }
        )

        Button(
            onClick = onClose,
            modifier = Modifier
                .align(Alignment.TopEnd)
                .statusBarsPadding()
                .padding(top = 16.dp, end = 16.dp),
            colors = ButtonDefaults.buttonColors(containerColor = Color(0xCC121A1E))
        ) {
            Text("Done", color = Color.White)
        }

        Column(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .navigationBarsPadding()
                .background(Color(0xE6121A1E), RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp))
                .padding(16.dp)
        ) {
            Text(
                text = "${summary.feedbackHeadline} • Avg ${summary.avgFormScore}% • ${summary.cleanReps}/${summary.totalReps} Clean",
                color = NeonGreen,
                fontWeight = FontWeight.Bold,
                fontSize = 14.sp
            )

            Slider(
                value = sliderPosition.coerceIn(0f, 1f),
                onValueChange = { fraction ->
                    sliderPosition = fraction
                    exoPlayer.pause()
                    exoPlayer.seekTo((fraction * videoDuration).toLong())
                },
                colors = SliderDefaults.colors(
                    thumbColor = NeonGreen,
                    activeTrackColor = NeonGreen
                )
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                listOf(0.25f to "0.25x Slow", 0.5f to "0.5x Slow", 1.0f to "1.0x Live").forEach { (speed, label) ->
                    FilterChip(
                        selected = playbackSpeed == speed,
                        onClick = {
                            playbackSpeed = speed
                            exoPlayer.playbackParameters = PlaybackParameters(speed)
                            exoPlayer.play()
                        },
                        label = {
                            Text(
                                text = label,
                                fontSize = 12.sp,
                                maxLines = 1,
                                softWrap = false
                            )
                        }
                    )
                }
            }

            Spacer(modifier = Modifier.height(8.dp))

            Text(
                text = summary.feedbackDetail,
                color = Color.White,
                fontSize = 13.sp,
                lineHeight = 18.sp
            )
        }
    }
}
