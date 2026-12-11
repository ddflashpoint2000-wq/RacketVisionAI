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
import android.widget.Toast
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

private const val PRE_RALLY_SECONDS = 6
private const val RALLY_DURATION_SECONDS = 60

private val NeonGreen = Color(0xFF00E676)
private val NeonCyan = Color(0xFF00E5FF)
private val AmberGold = Color(0xFFFFC107)
private val AlertOrange = Color(0xFFFF9500)
private val DarkCardBg = Color(0xE60B1412)
private val DarkPillBg = Color(0xCC101C19)

enum class AppRoute {
    START_HAND_AI,
    SELECT_SPORT,
    SELECT_STROKE,
    SELECT_SHOT,
    SHOT_BRIEF,
    CAMERA_RALLY
}

enum class AiMode(val label: String, val shortLabel: String) {
    ONLINE("ONLINE AI", "Online"),
    OFFLINE("OFFLINE AI", "Offline")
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

data class ShotBriefInfo(
    val displayTitle: String,
    val racketPath: String,
    val ballPath: String,
    val aiCheckpoints: String
)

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

fun briefForShot(sport: RacketSport, stroke: StrokeType, shot: String): ShotBriefInfo {
    val cleanTitle = shot.split(" ")
        .joinToString(" ") { word ->
            if (word.length <= 2 && word.any { it.isDigit() }) word
            else word.lowercase().replaceFirstChar { it.uppercase() }
        }

    return when (sport) {
        RacketSport.TENNIS -> when (stroke) {
            StrokeType.VOLLEY -> ShotBriefInfo(
                displayTitle = cleanTitle,
                racketPath = "Short punch out in front of the hip with firm wrist and minimal backswing.",
                ballPath = "Crisp, direct trajectory past the net with controlled depth and pace.",
                aiCheckpoints = "Split-step timing, forward hip/shoulder weight transfer, and contact ahead of the body."
            )
            StrokeType.FOREHAND -> ShotBriefInfo(
                displayTitle = cleanTitle,
                racketPath = "Low-to-high brush from below contact point into a relaxed finish across or up.",
                ballPath = "Clear net clearance (~1m+) with heavy topspin or penetrating depth.",
                aiCheckpoints = "Knee bend load (~115–125°), unit turn, and hitting arm extension in front."
            )
            StrokeType.BACKHAND -> ShotBriefInfo(
                displayTitle = cleanTitle,
                racketPath = "Smooth shoulder rotation with low-to-high lift or knife-through slice path.",
                ballPath = "Consistent cross-court or down-the-line arc with reliable net margin.",
                aiCheckpoints = "Front shoulder turn, balanced knee load, and clean follow-through extension."
            )
        }
        RacketSport.PADEL -> ShotBriefInfo(
            displayTitle = cleanTitle,
            racketPath = "Compact swing kept in front of the torso without long tennis wind-ups.",
            ballPath = "Controlled flight deep into the court or off the glass with low bounce.",
            aiCheckpoints = "Low athletic knee stance (~110–120°), short backswing, and stable wrist."
        )
        RacketSport.PICKLEBALL -> ShotBriefInfo(
            displayTitle = cleanTitle,
            racketPath = "Quiet, compact shoulder-led lift with locked wrist and minimal flick.",
            ballPath = "Soft arc dipping just over the net into the kitchen or non-volley zone.",
            aiCheckpoints = "Low centre of gravity at the kitchen line, compact swing arc, and calm hands."
        )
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
    val coachingTip: String = "Get ready in your rally stance"
)

data class RallySample(
    val elapsedSeconds: Int,
    val formScore: Int,
    val kneeBendAngle: Int,
    val elbowAngle: Int,
    val habitAlert: String?
)

data class RallyCheckpoint(
    val tabLabel: String,
    val detail: String,
    val seekFraction: Float
)

data class RallySummary(
    val durationSeconds: Int,
    val avgFormScore: Int,
    val avgKneeAngle: Int,
    val avgElbowAngle: Int,
    val cleanReps: Int,
    val totalReps: Int,
    val topAlert: String?,
    val alertCount: Int,
    val feedbackDetail: String,
    val checkpoints: List<RallyCheckpoint>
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
    val avgScore = if (samples.isEmpty()) finalMetrics.formScore else samples.map { it.formScore }.average().roundToInt()
    val avgKnee = if (samples.isEmpty()) finalMetrics.kneeBendAngle else samples.map { it.kneeBendAngle }.average().roundToInt()
    val avgElbow = if (samples.isEmpty()) finalMetrics.elbowAngle else samples.map { it.elbowAngle }.average().roundToInt()
    val alerts = samples.mapNotNull { it.habitAlert }
    val topAlertEntry = alerts.groupingBy { it }.eachCount().maxByOrNull { it.value }
    val topAlert = topAlertEntry?.key ?: finalMetrics.habitAlert
    val alertCount = topAlertEntry?.value ?: if (topAlert != null) 1 else 0

    val detail = when {
        topAlert != null ->
            "[${aiMode.label}] In ${safeDuration}s of $sport $stroke ($shot), your main trigger was \"$topAlert\" ($alertCount hits). Avg form: $avgScore%, avg knee load: ${avgKnee}°."
        avgScore >= 82 ->
            "[${aiMode.label}] Strong ${safeDuration}s $sport $stroke ($shot) rally! Avg form $avgScore% with consistent leg load (${avgKnee}° avg knee angle) and ${finalMetrics.cleanReps}/${finalMetrics.totalReps} clean reps."
        else ->
            "[${aiMode.label}] Solid ${safeDuration}s $sport $stroke ($shot) rally (avg form $avgScore%). Keep legs loaded and contact out in front across the full minute."
    }

    val checkpoints = listOf(
        RallyCheckpoint(
            tabLabel = "1. Hitting Arc",
            detail = "Extend cleanly through the hitting arc (${avgElbow}° avg elbow angle) out in front for $shot.",
            seekFraction = 0.25f
        ),
        RallyCheckpoint(
            tabLabel = "2. Leg Drive",
            detail = "Maintain athletic knee bend (${avgKnee}° avg knee angle) to power body rotation through the rally.",
            seekFraction = 0.55f
        ),
        RallyCheckpoint(
            tabLabel = "3. Rally Control",
            detail = "Logged ${finalMetrics.cleanReps}/${finalMetrics.totalReps} clean reps over ${safeDuration}s in ${aiMode.label} mode.",
            seekFraction = 0.80f
        )
    )

    return RallySummary(
        durationSeconds = safeDuration,
        avgFormScore = avgScore,
        avgKneeAngle = avgKnee,
        avgElbowAngle = avgElbow,
        cleanReps = finalMetrics.cleanReps,
        totalReps = finalMetrics.totalReps,
        topAlert = topAlert,
        alertCount = alertCount,
        feedbackDetail = detail,
        checkpoints = checkpoints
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

    var currentRoute by remember { mutableStateOf(AppRoute.START_HAND_AI) }
    var isLeftHanded by remember { mutableStateOf(false) }
    var aiMode by remember { mutableStateOf(AiMode.ONLINE) }
    var selectedSport by remember { mutableStateOf(RacketSport.TENNIS) }
    var selectedStroke by remember { mutableStateOf(StrokeType.FOREHAND) }
    var selectedShot by remember { mutableStateOf("TOPSPIN FOREHAND") }
    var backhandStyle by remember { mutableStateOf(BackhandStyle.ONE_HANDED) }

    val handLabel = if (isLeftHanded) "Left-Handed" else "Right-Handed"

    when (currentRoute) {
        AppRoute.START_HAND_AI -> DominantHandAiStartScreen(
            isLeftHanded = isLeftHanded,
            aiMode = aiMode,
            onSelectHand = { lefty ->
                isLeftHanded = lefty
                currentRoute = AppRoute.SELECT_SPORT
            },
            onSelectAiMode = { mode ->
                aiMode = mode
            }
        )

        AppRoute.SELECT_SPORT -> GripStyleSportScreen(
            handLabel = handLabel,
            aiMode = aiMode,
            onSelectSport = { sport ->
                selectedSport = sport
                currentRoute = AppRoute.SELECT_STROKE
            },
            onMainMenu = { currentRoute = AppRoute.START_HAND_AI }
        )

        AppRoute.SELECT_STROKE -> GripStyleStrokeScreen(
            sport = selectedSport,
            handLabel = handLabel,
            backhandStyle = backhandStyle,
            onBackhandStyleChange = { backhandStyle = it },
            onBackToSport = { currentRoute = AppRoute.SELECT_SPORT },
            onMainMenu = { currentRoute = AppRoute.START_HAND_AI },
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
            onMainMenu = { currentRoute = AppRoute.START_HAND_AI },
            onSelectShot = { shot ->
                selectedShot = shot
                currentRoute = AppRoute.SHOT_BRIEF
            }
        )

        AppRoute.SHOT_BRIEF -> ShotInfoBriefScreen(
            sport = selectedSport,
            stroke = selectedStroke,
            shot = selectedShot,
            handLabel = handLabel,
            onBackToShot = { currentRoute = AppRoute.SELECT_SHOT },
            onMainMenu = { currentRoute = AppRoute.START_HAND_AI },
            onOpenRallyCamera = { currentRoute = AppRoute.CAMERA_RALLY }
        )

        AppRoute.CAMERA_RALLY -> GroundstrokeCameraScreen(
            selectedSport = selectedSport,
            selectedStroke = selectedStroke,
            selectedShot = selectedShot,
            backhandStyle = backhandStyle,
            isLeftHanded = isLeftHanded,
            aiMode = aiMode,
            onBackToBrief = { currentRoute = AppRoute.SHOT_BRIEF },
            onMainMenu = { currentRoute = AppRoute.START_HAND_AI }
        )
    }
}

// ==========================================
// 3. PRE-RECORDING SCREENS (HAND/AI, SPORT, STROKE, SHOT, BRIEF)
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
private fun DominantHandAiStartScreen(
    isLeftHanded: Boolean,
    aiMode: AiMode,
    onSelectHand: (Boolean) -> Unit,
    onSelectAiMode: (AiMode) -> Unit
) {
    CourtBackdrop {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .padding(horizontal = 24.dp, vertical = 28.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.SpaceEvenly
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    text = "RacketVision AI",
                    color = NeonGreen,
                    fontSize = 36.sp,
                    fontWeight = FontWeight.ExtraBold,
                    textAlign = TextAlign.Center
                )
                Spacer(modifier = Modifier.height(10.dp))
                Text(
                    text = "Select Your Dominant\nHand",
                    color = Color.White,
                    fontSize = 23.sp,
                    fontWeight = FontWeight.Bold,
                    lineHeight = 30.sp,
                    textAlign = TextAlign.Center
                )
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(210.dp),
                horizontalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                val handOptions = listOf(
                    Triple(true, "LEFT\nHANDED", isLeftHanded),
                    Triple(false, "RIGHT\nHANDED", !isLeftHanded)
                )
                handOptions.forEach { (lefty, label, isSelected) ->
                    Surface(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .clickable { onSelectHand(lefty) },
                        shape = RoundedCornerShape(26.dp),
                        color = DarkCardBg,
                        border = BorderStroke(
                            width = if (isSelected) 1.5.dp else 1.dp,
                            color = if (isSelected) NeonGreen.copy(alpha = 0.65f) else Color.White.copy(alpha = 0.14f)
                        )
                    ) {
                        Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(16.dp)) {
                            Text(
                                text = label,
                                color = Color.White,
                                fontSize = 22.sp,
                                fontWeight = FontWeight.ExtraBold,
                                lineHeight = 28.sp,
                                textAlign = TextAlign.Center
                            )
                        }
                    }
                }
            }

            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(
                    text = "AI Analysis Mode",
                    color = Color.White.copy(alpha = 0.9f),
                    fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold,
                    textAlign = TextAlign.Center
                )

                Spacer(modifier = Modifier.height(14.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    AiMode.entries.forEach { mode ->
                        val active = aiMode == mode
                        val activeColor = if (mode == AiMode.ONLINE) NeonCyan else NeonGreen

                        Button(
                            onClick = { onSelectAiMode(mode) },
                            modifier = Modifier
                                .weight(1f)
                                .height(54.dp),
                            shape = RoundedCornerShape(18.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = if (active) activeColor else DarkCardBg,
                                contentColor = if (active) Color.Black else Color.White.copy(alpha = 0.78f)
                            ),
                            border = if (active) null else BorderStroke(1.dp, Color.White.copy(alpha = 0.12f))
                        ) {
                            Text(
                                text = mode.label,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.ExtraBold,
                                maxLines = 1,
                                softWrap = false
                            )
                        }
                    }
                }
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
    onSelectShot: (String) -> Unit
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
                    text = "$handLabel • Select Shot",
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
                            .clickable { onSelectShot(shotName) },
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
                                text = "Guide →",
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

@Composable
private fun ShotInfoBriefScreen(
    sport: RacketSport,
    stroke: StrokeType,
    shot: String,
    handLabel: String,
    onBackToShot: () -> Unit,
    onMainMenu: () -> Unit,
    onOpenRallyCamera: () -> Unit
) {
    val brief = remember(sport, stroke, shot) { briefForShot(sport, stroke, shot) }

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
                        onClick = onBackToShot,
                        shape = CircleShape,
                        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.2f)),
                        colors = ButtonDefaults.outlinedButtonColors(
                            containerColor = DarkPillBg,
                            contentColor = Color.White
                        )
                    ) {
                        Text("← Shot", fontSize = 14.sp)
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
                    text = "${sport.upperLabel} • ${stroke.label} • $handLabel",
                    color = Color.White.copy(alpha = 0.85f),
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Medium,
                    textAlign = TextAlign.Center
                )

                Spacer(modifier = Modifier.height(6.dp))

                Text(
                    text = brief.displayTitle,
                    color = NeonGreen,
                    fontSize = 32.sp,
                    fontWeight = FontWeight.ExtraBold,
                    textAlign = TextAlign.Center
                )
            }

            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f, fill = false)
                    .padding(vertical = 14.dp)
                    .verticalScroll(rememberScrollState()),
                shape = RoundedCornerShape(24.dp),
                color = DarkCardBg,
                border = BorderStroke(1.dp, Color.White.copy(alpha = 0.14f))
            ) {
                Column(modifier = Modifier.padding(20.dp)) {
                    Text(
                        text = "Racket Path",
                        color = NeonCyan,
                        fontSize = 17.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = brief.racketPath,
                        color = Color.White,
                        fontSize = 15.sp,
                        lineHeight = 22.sp
                    )

                    Spacer(modifier = Modifier.height(16.dp))

                    Text(
                        text = "Ball Path",
                        color = AmberGold,
                        fontSize = 17.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = brief.ballPath,
                        color = Color.White,
                        fontSize = 15.sp,
                        lineHeight = 22.sp
                    )

                    Spacer(modifier = Modifier.height(16.dp))

                    Text(
                        text = "AI Checkpoints",
                        color = NeonGreen,
                        fontSize = 17.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = brief.aiCheckpoints,
                        color = Color.White,
                        fontSize = 15.sp,
                        lineHeight = 22.sp
                    )
                }
            }

            Button(
                onClick = onOpenRallyCamera,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(56.dp),
                shape = CircleShape,
                colors = ButtonDefaults.buttonColors(
                    containerColor = NeonGreen,
                    contentColor = Color.Black
                )
            ) {
                Text(
                    text = "OPEN RALLY CAMERA  →",
                    fontSize = 16.sp,
                    fontWeight = FontWeight.ExtraBold,
                    maxLines = 1,
                    softWrap = false
                )
            }
        }
    }
}

// ==========================================
// 4. 6s PRE-COUNTDOWN + 60s RALLY CAMERA
// ==========================================

@Composable
fun GroundstrokeCameraScreen(
    selectedSport: RacketSport,
    selectedStroke: StrokeType,
    selectedShot: String,
    backhandStyle: BackhandStyle,
    isLeftHanded: Boolean,
    aiMode: AiMode,
    onBackToBrief: () -> Unit,
    onMainMenu: () -> Unit
) {
    val context = LocalContext.current
    val activity = context as ComponentActivity

    var metrics by remember { mutableStateOf(GroundstrokeMetrics()) }
    var isFrontCamera by remember { mutableStateOf(false) }
    var orientation by remember { mutableStateOf(FilmingOrientation.VERTICAL) }

    // 5-7s pre-screen countdown (6s) before 60s recording begins
    var isPreCountdown by remember { mutableStateOf(true) }
    var prepSecondsRemaining by remember { mutableIntStateOf(PRE_RALLY_SECONDS) }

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

    fun startSixtySecondRally() {
        val capture = videoCapture ?: return
        if (isRecording) return
        rallySamples.clear()
        analyzer.resetRallyStats()
        lastRallySummary = null
        secondsRemaining = RALLY_DURATION_SECONDS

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

    // 5-7 second pre-screen countdown before 60s recording starts
    LaunchedEffect(isPreCountdown, videoCapture) {
        if (isPreCountdown) {
            prepSecondsRemaining = PRE_RALLY_SECONDS
            while (isPreCountdown && prepSecondsRemaining > 0) {
                delay(1000L)
                prepSecondsRemaining -= 1
            }
            if (isPreCountdown && prepSecondsRemaining <= 0) {
                isPreCountdown = false
                if (videoCapture != null) {
                    startSixtySecondRally()
                }
            }
        }
    }

    LaunchedEffect(isRecording, metrics.formScore, metrics.kneeBendAngle, metrics.elbowAngle, metrics.habitAlert) {
        if (isRecording) {
            val elapsed = (RALLY_DURATION_SECONDS - secondsRemaining).coerceAtLeast(0)
            rallySamples.add(
                RallySample(
                    elapsedSeconds = elapsed,
                    formScore = metrics.formScore,
                    kneeBendAngle = metrics.kneeBendAngle,
                    elbowAngle = metrics.elbowAngle,
                    habitAlert = metrics.habitAlert
                )
            )
        }
    }

    LaunchedEffect(isRecording) {
        if (isRecording) {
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
        RallyAnalysisReplayScreen(
            videoUri = savedReplayUri!!,
            shotTitle = selectedShot,
            summary = lastRallySummary ?: buildRallySummary(
                samples = emptyList(),
                finalMetrics = metrics,
                elapsedSeconds = RALLY_DURATION_SECONDS,
                sport = selectedSport,
                stroke = selectedStroke,
                shot = selectedShot,
                aiMode = aiMode
            ),
            onMainMenu = {
                savedReplayUri = null
                onMainMenu()
            },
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
            key("$isFrontCamera-$orientation") {
                AndroidView(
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
            }

            GroundstrokeStickOverlay(metrics)
        }

        // Top HUD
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
                        isPreCountdown = false
                        if (isRecording) finishRallyRecording()
                        onBackToBrief()
                    }
                ) {
                    Text(
                        text = "← Guide",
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
                    val timerText = if (isPreCountdown) {
                        "GET SET ${prepSecondsRemaining}S"
                    } else {
                        val mins = secondsRemaining / 60
                        val secs = secondsRemaining % 60
                        String.format("%02d:%02d", mins, secs)
                    }
                    Text(
                        text = timerText,
                        color = if (isPreCountdown) AmberGold else Color.White,
                        fontWeight = FontWeight.ExtraBold,
                        fontSize = 13.sp,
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

        // 5-7s Pre-screen overlay before 60s recording begins
        if (isPreCountdown) {
            Column(
                modifier = Modifier
                    .align(Alignment.Center)
                    .background(Color(0xCC07120F), RoundedCornerShape(24.dp))
                    .padding(horizontal = 28.dp, vertical = 22.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(
                    text = "GET INTO RALLY POSITION",
                    color = NeonGreen,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.ExtraBold
                )
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = "${prepSecondsRemaining}s",
                    color = Color.White,
                    fontSize = 44.sp,
                    fontWeight = FontWeight.ExtraBold
                )
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = "60s recording starts automatically",
                    color = Color.LightGray,
                    fontSize = 13.sp
                )
                Spacer(modifier = Modifier.height(12.dp))
                OutlinedButton(
                    onClick = {
                        isPreCountdown = false
                        startSixtySecondRally()
                    },
                    shape = CircleShape,
                    border = BorderStroke(1.dp, NeonGreen)
                ) {
                    Text("START NOW", color = NeonGreen, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                }
            }
        }

        // Bottom HUD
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
                        isPreCountdown = false
                        startSixtySecondRally()
                    }
                },
                colors = ButtonDefaults.buttonColors(
                    containerColor = if (isRecording) Color.Red else NeonGreen
                ),
                shape = CircleShape,
                modifier = Modifier.padding(bottom = 10.dp)
            ) {
                Text(
                    text = if (isRecording) "STOP & ANALYZE RALLY" else "START 60s RALLY",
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
// 5. NEON STICK FIGURE & ANALYSIS REPLAY SCREEN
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
        val skeletonColor = if (metrics.habitAlert == null) NeonGreen else AlertOrange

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
fun RallyAnalysisReplayScreen(
    videoUri: Uri,
    shotTitle: String,
    summary: RallySummary,
    onMainMenu: () -> Unit,
    onClose: () -> Unit
) {
    val context = LocalContext.current
    var hideUi by remember { mutableStateOf(false) }
    var showArmArc by remember { mutableStateOf(true) }
    var showBallMarker by remember { mutableStateOf(true) }
    var showLegsOverlay by remember { mutableStateOf(false) }
    var selectedCheckpointIndex by remember { mutableIntStateOf(0) }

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

    val activeCheckpoint = summary.checkpoints.getOrElse(selectedCheckpointIndex) {
        summary.checkpoints.first()
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding(),
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            // Top bar + layer filter pills (matching analysis layout)
            if (!hideUi) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Surface(
                            shape = CircleShape,
                            color = DarkPillBg,
                            modifier = Modifier.clickable { onMainMenu() }
                        ) {
                            Text(
                                text = "Main",
                                color = NeonGreen,
                                fontWeight = FontWeight.Bold,
                                fontSize = 13.sp,
                                maxLines = 1,
                                softWrap = false,
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp)
                            )
                        }

                        Surface(
                            shape = CircleShape,
                            color = DarkPillBg,
                            modifier = Modifier
                                .weight(1f)
                                .clickable { onClose() }
                        ) {
                            Text(
                                text = "$shotTitle ${summary.avgFormScore}%",
                                color = Color.White,
                                fontWeight = FontWeight.Bold,
                                fontSize = 13.sp,
                                textAlign = TextAlign.Center,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp)
                            )
                        }

                        Surface(
                            shape = CircleShape,
                            color = DarkPillBg,
                            modifier = Modifier.clickable { hideUi = true }
                        ) {
                            Text(
                                text = "Hide UI",
                                color = Color.White,
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 12.sp,
                                maxLines = 1,
                                softWrap = false,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                            )
                        }

                        Surface(
                            shape = CircleShape,
                            color = NeonGreen,
                            modifier = Modifier.clickable {
                                Toast.makeText(
                                    context,
                                    "Rally saved to gallery (${summary.avgFormScore}% avg)",
                                    Toast.LENGTH_SHORT
                                ).show()
                            }
                        ) {
                            Text(
                                text = "Save",
                                color = Color.Black,
                                fontWeight = FontWeight.ExtraBold,
                                fontSize = 13.sp,
                                maxLines = 1,
                                softWrap = false,
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp)
                            )
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Button(
                            onClick = { showArmArc = !showArmArc },
                            modifier = Modifier
                                .weight(1f)
                                .height(42.dp),
                            shape = RoundedCornerShape(14.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = if (showArmArc) NeonCyan else DarkCardBg,
                                contentColor = if (showArmArc) Color.Black else Color.White
                            ),
                            border = if (showArmArc) null else BorderStroke(1.dp, Color.White.copy(alpha = 0.2f))
                        ) {
                            Text("Arm Arc", fontWeight = FontWeight.Bold, fontSize = 13.sp, maxLines = 1)
                        }

                        Button(
                            onClick = { showBallMarker = !showBallMarker },
                            modifier = Modifier
                                .weight(1f)
                                .height(42.dp),
                            shape = RoundedCornerShape(14.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = if (showBallMarker) AmberGold else DarkCardBg,
                                contentColor = if (showBallMarker) Color.Black else Color.White
                            ),
                            border = if (showBallMarker) null else BorderStroke(1.dp, Color.White.copy(alpha = 0.2f))
                        ) {
                            Text("Ball", fontWeight = FontWeight.Bold, fontSize = 13.sp, maxLines = 1)
                        }

                        Button(
                            onClick = { showLegsOverlay = !showLegsOverlay },
                            modifier = Modifier
                                .weight(1f)
                                .height(42.dp),
                            shape = RoundedCornerShape(14.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = if (showLegsOverlay) NeonGreen else DarkCardBg,
                                contentColor = if (showLegsOverlay) Color.Black else Color.White
                            ),
                            border = if (showLegsOverlay) null else BorderStroke(1.dp, Color.White.copy(alpha = 0.2f))
                        ) {
                            Text("Legs", fontWeight = FontWeight.Bold, fontSize = 13.sp, maxLines = 1)
                        }
                    }
                }
            } else {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(12.dp),
                    contentAlignment = Alignment.TopEnd
                ) {
                    Surface(
                        shape = CircleShape,
                        color = DarkPillBg,
                        modifier = Modifier.clickable { hideUi = false }
                    ) {
                        Text(
                            text = "Show UI",
                            color = NeonGreen,
                            fontWeight = FontWeight.Bold,
                            fontSize = 12.sp,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                        )
                    }
                }
            }

            // Video + optional Arm Arc / Ball / Legs markers
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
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

                Canvas(modifier = Modifier.fillMaxSize()) {
                    val w = size.width
                    val h = size.height
                    if (showArmArc) {
                        drawCircle(
                            color = NeonCyan.copy(alpha = 0.3f),
                            radius = 38f,
                            center = Offset(w * 0.48f, h * 0.44f)
                        )
                        drawCircle(
                            color = NeonCyan,
                            radius = 12f,
                            center = Offset(w * 0.48f, h * 0.44f)
                        )
                    }
                    if (showBallMarker) {
                        drawCircle(
                            color = AmberGold.copy(alpha = 0.35f),
                            radius = 42f,
                            center = Offset(w * 0.28f, h * 0.36f)
                        )
                        drawCircle(
                            color = AmberGold,
                            radius = 14f,
                            center = Offset(w * 0.28f, h * 0.36f)
                        )
                    }
                    if (showLegsOverlay) {
                        drawLine(
                            color = NeonGreen,
                            start = Offset(w * 0.46f, h * 0.58f),
                            end = Offset(w * 0.42f, h * 0.76f),
                            strokeWidth = 10f,
                            cap = StrokeCap.Round
                        )
                        drawLine(
                            color = NeonGreen,
                            start = Offset(w * 0.54f, h * 0.58f),
                            end = Offset(w * 0.58f, h * 0.76f),
                            strokeWidth = 10f,
                            cap = StrokeCap.Round
                        )
                    }
                }
            }

            // Bottom analysis coaching panel (Tip 1/3..3/3, scrubber, speed pills, rally summary)
            if (!hideUi) {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
                    color = Color(0xF00B1412),
                    border = BorderStroke(1.dp, Color.White.copy(alpha = 0.12f))
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 14.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "Rally Ref • Tip ${selectedCheckpointIndex + 1}/${summary.checkpoints.size}",
                                color = Color.LightGray,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                text = "${summary.durationSeconds}s Clip",
                                color = NeonGreen,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }

                        Spacer(modifier = Modifier.height(10.dp))

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            summary.checkpoints.forEachIndexed { index, cp ->
                                val selected = index == selectedCheckpointIndex
                                Surface(
                                    modifier = Modifier
                                        .weight(1f)
                                        .clickable {
                                            selectedCheckpointIndex = index
                                            if (videoDuration > 1L) {
                                                val targetMs = (cp.seekFraction * videoDuration).toLong()
                                                sliderPosition = cp.seekFraction
                                                exoPlayer.seekTo(targetMs)
                                            }
                                        },
                                    shape = RoundedCornerShape(12.dp),
                                    color = if (selected) NeonCyan else DarkCardBg,
                                    border = BorderStroke(
                                        1.dp,
                                        if (selected) NeonCyan else Color.White.copy(alpha = 0.2f)
                                    )
                                ) {
                                    Text(
                                        text = cp.tabLabel,
                                        color = if (selected) Color.Black else Color.White,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Bold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        textAlign = TextAlign.Center,
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 9.dp)
                                    )
                                }
                            }
                        }

                        Spacer(modifier = Modifier.height(10.dp))

                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(14.dp),
                            color = Color(0xFF10231F)
                        ) {
                            Row(
                                modifier = Modifier.padding(12.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(8.dp)
                                        .background(NeonCyan, CircleShape)
                                )
                                Spacer(modifier = Modifier.width(10.dp))
                                Text(
                                    text = "${activeCheckpoint.detail}  ${summary.feedbackDetail}",
                                    color = Color.White,
                                    fontSize = 13.sp,
                                    lineHeight = 18.sp
                                )
                            }
                        }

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
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            listOf(0.25f to "0.25x", 0.5f to "0.5x", 1.0f to "1.0x").forEach { (speed, label) ->
                                val selected = abs(playbackSpeed - speed) < 0.01f
                                Button(
                                    onClick = {
                                        playbackSpeed = speed
                                        exoPlayer.playbackParameters = PlaybackParameters(speed)
                                        exoPlayer.play()
                                    },
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(42.dp),
                                    shape = RoundedCornerShape(12.dp),
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = if (selected) NeonGreen else DarkCardBg,
                                        contentColor = if (selected) Color.Black else Color.White
                                    ),
                                    border = if (selected) null else BorderStroke(1.dp, Color.White.copy(alpha = 0.2f))
                                ) {
                                    Text(
                                        text = label,
                                        fontWeight = FontWeight.ExtraBold,
                                        fontSize = 14.sp,
                                        maxLines = 1,
                                        softWrap = false
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
