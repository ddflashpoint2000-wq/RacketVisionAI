package com.example.racketvisionai

import android.Manifest
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Matrix
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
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
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import com.google.mediapipe.framework.image.BitmapImageBuilder
import com.google.mediapipe.tasks.components.containers.NormalizedLandmark
import com.google.mediapipe.tasks.core.BaseOptions
import com.google.mediapipe.tasks.vision.core.RunningMode
import com.google.mediapipe.tasks.vision.poselandmarker.PoseLandmarker
import com.google.mediapipe.tasks.vision.poselandmarker.PoseLandmarkerResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.util.Optional
import java.util.concurrent.Executors
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.roundToInt

// ==========================================
// 1. NAVIGATION, SPORT MODES & BIOMECHANICS
// ==========================================

private const val PRE_RALLY_SECONDS = 6
private const val RALLY_DURATION_SECONDS = 60
private const val MAX_ANALYZED_VIDEO_FRAMES = 96
private const val MIN_LANDMARK_CONFIDENCE = 0.25f

private val NeonGreen = Color(0xFF00E676)
private val NeonCyan = Color(0xFF00E5FF)
private val SwingAmber = Color(0xFFFFAB00)
private val LegsCoral = Color(0xFFFF4081)
private val MutedSkeletonTeal = Color(0xFF4DB6AC)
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
    RALLY_READY,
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

enum class BodyFocusPart(val label: String, val compactLabel: String, val tabTitle: String) {
    ARMS("Swing", "Swing", "Swing"),
    BODY("Body", "Body", "Body"),
    LEGS("Legs", "Legs", "Legs")
}

enum class ShotPhase(val label: String) {
    READY("Ready"),
    TURN("Turn"),
    SIDE_ON("Side On"),
    OPEN_STANCE("Open Stance"),
    MID_AIR("Mid-Air")
}

data class AnalysisProgressState(
    val progress: Float = 0f,
    val estimatedSecondsLeft: Int = 3
)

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
                racketPath = "Short punch out in front of the body with a firm, steady wrist.",
                ballPath = "Direct, crisp ball past the net with controlled depth.",
                aiCheckpoints = "Split-step timing, smooth forward weight shift, and contact out in front."
            )
            StrokeType.FOREHAND -> ShotBriefInfo(
                displayTitle = cleanTitle,
                racketPath = "Low-to-high brush up through contact into a relaxed finish.",
                ballPath = "Safe net clearance with topspin or clean depth.",
                aiCheckpoints = "Knee bend load, early shoulder turn, and swinging out in front."
            )
            StrokeType.BACKHAND -> ShotBriefInfo(
                displayTitle = cleanTitle,
                racketPath = "Smooth shoulder turn with a clean low-to-high lift or slice path.",
                ballPath = "Steady cross-court or down-the-line flight over the net.",
                aiCheckpoints = "Front shoulder turn, balanced leg load, and smooth follow-through."
            )
        }
        RacketSport.PADEL -> ShotBriefInfo(
            displayTitle = cleanTitle,
            racketPath = "Short, compact swing in front of your body without a big wind-up.",
            ballPath = "Controlled flight deep into the court or off the glass.",
            aiCheckpoints = "Low athletic stance, compact backswing, and calm wrist."
        )
        RacketSport.PICKLEBALL -> ShotBriefInfo(
            displayTitle = cleanTitle,
            racketPath = "Calm, compact shoulder-led lift with a steady wrist.",
            ballPath = "Soft, controlled arc over the net into the kitchen.",
            aiCheckpoints = "Low stance at the line, short swing path, and quiet hands."
        )
    }
}

data class GroundstrokeMetrics(
    val landmarks: List<NormalizedLandmark> = emptyList(),
    val kneeBendAngle: Int = 0,
    val elbowAngle: Int = 0,
    val torsoTiltAngle: Int = 0,
    val formScore: Int = 0,
    val cleanReps: Int = 0,
    val totalReps: Int = 0,
    val habitAlert: String? = null
)

data class TrackedPoseFrame(
    val timestampMs: Long,
    val landmarks: List<NormalizedLandmark>,
    val kneeAngle: Int,
    val elbowAngle: Int,
    val torsoAngle: Int,
    val formScore: Int,
    val alert: String?,
    val phase: ShotPhase = ShotPhase.READY
)

data class RallyCheckpoint(
    val part: BodyFocusPart,
    val tabLabel: String,
    val phaseLabel: String,
    val detail: String,
    val needsImprovement: Boolean,
    val seekFraction: Float
)

data class RallySummary(
    val durationSeconds: Int,
    val avgFormScore: Int,
    val swingNeedsWork: Boolean,
    val bodyNeedsWork: Boolean,
    val legsNeedsWork: Boolean,
    val swingTip: String,
    val bodyTip: String,
    val legsTip: String,
    val checkpoints: List<RallyCheckpoint>,
    val trackedFrames: List<TrackedPoseFrame> = emptyList(),
    val videoAspectRatio: Float = 0f
)

private fun isLandmarkConfident(lm: NormalizedLandmark): Boolean {
    val vis = lm.visibility().orElse(1f)
    val pres = lm.presence().orElse(1f)
    return vis >= MIN_LANDMARK_CONFIDENCE && pres >= MIN_LANDMARK_CONFIDENCE
}

fun calculateJointAngle(a: NormalizedLandmark, b: NormalizedLandmark, c: NormalizedLandmark): Double {
    val radians = atan2((c.y() - b.y()).toDouble(), (c.x() - b.x()).toDouble()) -
            atan2((a.y() - b.y()).toDouble(), (a.x() - b.x()).toDouble())
    var angle = abs(radians * 180.0 / Math.PI)
    if (angle > 180.0) angle = 360.0 - angle
    return angle
}

fun evaluatePoseLandmarks(
    pose: List<NormalizedLandmark>,
    isLeftHanded: Boolean
): Triple<Int, Int, Int> {
    val shoulderIdx = if (isLeftHanded) 11 else 12
    val elbowIdx = if (isLeftHanded) 13 else 14
    val wristIdx = if (isLeftHanded) 15 else 16
    val hipIdx = if (isLeftHanded) 23 else 24
    val kneeIdx = if (isLeftHanded) 25 else 26
    val ankleIdx = if (isLeftHanded) 27 else 28

    val elbowAngle = calculateJointAngle(pose[shoulderIdx], pose[elbowIdx], pose[wristIdx]).toInt()
    val kneeAngle = calculateJointAngle(pose[hipIdx], pose[kneeIdx], pose[ankleIdx]).toInt()
    val torsoAngle = calculateJointAngle(pose[shoulderIdx], pose[hipIdx], pose[ankleIdx]).toInt()

    return Triple(kneeAngle, elbowAngle, torsoAngle)
}

private fun detectShotPhase(
    pose: List<NormalizedLandmark>,
    baselineAnkleY: Float?,
    isLeftHanded: Boolean
): ShotPhase {
    if (pose.size < 29) return ShotPhase.READY

    val leftAnkle = pose[27]
    val rightAnkle = pose[28]
    val ankleY = maxOf(leftAnkle.y(), rightAnkle.y())
    val stanceWidth = abs(leftAnkle.x() - rightAnkle.x())
    val shoulderWidth = abs(pose[11].x() - pose[12].x())

    if (baselineAnkleY != null && (baselineAnkleY - ankleY) > 0.045f) {
        return ShotPhase.MID_AIR
    }

    val shoulderIdx = if (isLeftHanded) 11 else 12
    val wristIdx = if (isLeftHanded) 15 else 16
    val wristHeightDiff = abs(pose[wristIdx].y() - pose[shoulderIdx].y())

    if (stanceWidth > 0.16f && shoulderWidth > 0.11f) {
        return ShotPhase.OPEN_STANCE
    }

    if (shoulderWidth < 0.075f) {
        return ShotPhase.SIDE_ON
    }

    if (shoulderWidth in 0.075f..0.13f && wristHeightDiff > 0.06f) {
        return ShotPhase.TURN
    }

    return ShotPhase.READY
}

private fun Triple<Int, Int, Int>.toScore(
    pose: List<NormalizedLandmark>,
    sport: RacketSport,
    isLeftHanded: Boolean
): Pair<Int, String?> {
    val (kneeAngle, elbowAngle, _) = this
    val hipIdx = if (isLeftHanded) 23 else 24
    val wristIdx = if (isLeftHanded) 15 else 16
    val wristBehindHip = if (isLeftHanded) {
        pose[wristIdx].x() - pose[hipIdx].x()
    } else {
        pose[hipIdx].x() - pose[wristIdx].x()
    }

    return when (sport) {
        RacketSport.TENNIS -> {
            val kneeScore = max(0, 100 - abs(kneeAngle - 120))
            val swingScore = if (elbowAngle in 115..165) 95 else 72
            val s = ((kneeScore + swingScore) / 2).coerceIn(45, 99)
            val alert = if (kneeAngle > 148) "Bend knees more to load legs" else null
            s to alert
        }
        RacketSport.PADEL -> {
            val isOverSwinging = wristBehindHip > 0.14f
            val kneeScore = max(0, 100 - abs(kneeAngle - 115))
            val s = (if (isOverSwinging) kneeScore - 25 else kneeScore).coerceIn(40, 99)
            val alert = if (isOverSwinging) "Keep backswing compact in front" else null
            s to alert
        }
        RacketSport.PICKLEBALL -> {
            val isBigSwing = wristBehindHip > 0.11f || elbowAngle > 155
            val kneeScore = max(0, 100 - abs(kneeAngle - 110))
            val s = (if (isBigSwing) kneeScore - 25 else kneeScore).coerceIn(40, 99)
            val alert = if (isBigSwing) "Keep swing short with steady wrist" else null
            s to alert
        }
    }
}

fun buildRallySummary(
    frames: List<TrackedPoseFrame>,
    fallbackMetrics: GroundstrokeMetrics,
    durationSeconds: Int,
    sport: RacketSport,
    stroke: StrokeType,
    shot: String,
    aiMode: AiMode,
    isLeftHanded: Boolean = false,
    videoAspectRatio: Float = 0f
): RallySummary {
    val safeDuration = durationSeconds.coerceAtLeast(1)
    val avgScore = if (frames.isEmpty()) fallbackMetrics.formScore else frames.map { it.formScore }.average().roundToInt()
    val avgKnee = if (frames.isEmpty()) fallbackMetrics.kneeBendAngle else frames.map { it.kneeAngle }.average().roundToInt()
    val avgElbow = if (frames.isEmpty()) fallbackMetrics.elbowAngle else frames.map { it.elbowAngle }.average().roundToInt()
    val avgTorso = if (frames.isEmpty()) fallbackMetrics.torsoTiltAngle else frames.map { it.torsoAngle }.average().roundToInt()

    val validFrames = frames.filter { it.landmarks.size >= 29 }
    val dominantPhase = if (validFrames.isEmpty()) {
        ShotPhase.READY
    } else {
        validFrames.groupingBy { it.phase }.eachCount().maxByOrNull { it.value }?.key ?: ShotPhase.READY
    }

    val alerts = frames.mapNotNull { it.alert }
    val topAlert = alerts.groupingBy { it }.eachCount().maxByOrNull { it.value }?.key ?: fallbackMetrics.habitAlert

    val swingNeedsWork = avgElbow !in 115..165 || topAlert?.contains("swing", ignoreCase = true) == true
    val bodyNeedsWork = avgTorso !in 142..176
    val legsNeedsWork = avgKnee > 138 || topAlert?.contains("knee", ignoreCase = true) == true || topAlert?.contains("leg", ignoreCase = true) == true

    val sportName = sport.label
    val strokeName = stroke.label.lowercase()

    val swingTip = when (dominantPhase) {
        ShotPhase.READY -> when (sport) {
            RacketSport.PADEL -> "Padel ready: keep your racket up in front of your chest with a relaxed elbow so you react fast off the glass."
            RacketSport.PICKLEBALL -> "Pickleball ready: hold your paddle up at chest height with a quiet wrist before the volley."
            RacketSport.TENNIS -> "Tennis ready: keep your racket centered in front of your body with soft elbows ready to turn."
        }
        ShotPhase.TURN -> when (sport) {
            RacketSport.PADEL -> "Padel turn: turn your shoulders early without a long tennis wind-up behind your back."
            RacketSport.PICKLEBALL -> "Pickleball turn: keep the backswing small—turn from the shoulders and keep the paddle out in front."
            RacketSport.TENNIS -> if (swingNeedsWork) {
                "Tennis $strokeName turn: smooth out your elbow angle on the backswing so you can brush cleanly through contact."
            } else {
                "Tennis $strokeName turn: nice early shoulder turn—keep the racket path flowing smoothly into the strike zone."
            }
        }
        ShotPhase.SIDE_ON -> when (sport) {
            RacketSport.PADEL -> "Side-on padel $strokeName: stay compact through the hitting zone and avoid over-swinging wide."
            RacketSport.PICKLEBALL -> "Side-on pickleball $strokeName: shorten the swing arc so you control pace rather than swinging late."
            RacketSport.TENNIS -> if (swingNeedsWork) {
                "Side-on tennis $strokeName: bring contact slightly further in front so your hitting arm isn't jammed."
            } else {
                "Side-on tennis $strokeName: clean alignment—let the racket accelerate smoothly up through the ball."
            }
        }
        ShotPhase.OPEN_STANCE -> when (sport) {
            RacketSport.PADEL -> "Open-stance padel $strokeName: keep your hitting arm compact and forward as you recover."
            RacketSport.PICKLEBALL -> "Open-stance pickleball $strokeName: keep hands steady out in front instead of sweeping wide."
            RacketSport.TENNIS -> if (swingNeedsWork) {
                "Open-stance tennis $strokeName: keep your swing arc smooth and low-to-high rather than arming the ball late."
            } else {
                "Open-stance tennis $strokeName: strong racket acceleration through the ball from an open base."
            }
        }
        ShotPhase.MID_AIR -> when (sport) {
            RacketSport.PADEL -> "Mid-air padel shot: keep your paddle hand firm and compact while airborne so you don't lose control."
            RacketSport.PICKLEBALL -> "Mid-air pickleball shot: keep your swing short and controlled while off the ground."
            RacketSport.TENNIS -> "Mid-air tennis shot: stay smooth through contact without over-swinging while jumping or reaching."
        }
    }

    val bodyTip = when (dominantPhase) {
        ShotPhase.READY -> "Ready posture: stay tall through your core with eyes level so you can read the ball early."
        ShotPhase.TURN -> if (bodyNeedsWork) {
            "Turn balance: keep your upper body steady as you rotate—avoid leaning or collapsing forward early."
        } else {
            "Turn balance: your shoulder and torso turn looks composed as you set up the $strokeName."
        }
        ShotPhase.SIDE_ON -> if (bodyNeedsWork) {
            "Side-on posture: hold your core steady rather than tipping sideways as you step into the $strokeName."
        } else {
            "Side-on posture: good side-on rotation—stay balanced through the hitting zone before recovering."
        }
        ShotPhase.OPEN_STANCE -> if (bodyNeedsWork) {
            "Open-stance rotation: don't spin your chest open too fast—let your torso rotate under control."
        } else {
            "Open-stance rotation: nice hip-to-shoulder coil and control in an open stance."
        }
        ShotPhase.MID_AIR -> if (bodyNeedsWork) {
            "Mid-air body control: brace your core in the air so your torso doesn't twist off-line before landing."
        } else {
            "Mid-air body control: steady torso alignment while airborne."
        }
    }

    val legsTip = when (dominantPhase) {
        ShotPhase.READY -> when (sport) {
            RacketSport.PADEL -> "Padel ready stance: stay low on the balls of your feet so you can react fast to wall bounces."
            RacketSport.PICKLEBALL -> "Pickleball ready stance: stay low at the kitchen line with soft knees ready to block or dink."
            RacketSport.TENNIS -> if (legsNeedsWork) {
                "Tennis ready stance: soften your knees slightly so you can push off quickly on the first step."
            } else {
                "Tennis ready stance: alert, athletic knee bend ready for the next rally ball."
            }
        }
        ShotPhase.TURN -> if (legsNeedsWork) {
            "Turn leg load: bend your knees a bit more as you turn so your legs load power for the $strokeName."
        } else {
            "Turn leg load: good knee bend while turning into the $strokeName."
        }
        ShotPhase.SIDE_ON -> if (legsNeedsWork) {
            "Side-on footwork: sink slightly lower into your back/outside leg as you move side-on to set your base."
        } else {
            "Side-on footwork: solid side-on leg position supporting your balance."
        }
        ShotPhase.OPEN_STANCE -> if (legsNeedsWork) {
            "Open-stance leg drive: load your outside leg a touch deeper to drive upward through the open stance."
        } else {
            "Open-stance leg drive: good loading on your open-stance base through contact."
        }
        ShotPhase.MID_AIR -> if (legsNeedsWork) {
            "Mid-air landing: land softly with bent knees to absorb the drop and stay balanced for the next shot."
        } else {
            "Mid-air landing: soft, controlled leg absorption coming down from the shot."
        }
    }

    fun seekForPhase(target: ShotPhase, defaultFrac: Float): Float {
        if (validFrames.isEmpty()) return defaultFrac
        val idx = validFrames.indexOfFirst { it.phase == target }
        return if (idx >= 0) (idx.toFloat() / validFrames.size).coerceIn(0.05f, 0.92f) else defaultFrac
    }

    val checkpoints = listOf(
        RallyCheckpoint(
            part = BodyFocusPart.ARMS,
            tabLabel = "1. Swing",
            phaseLabel = dominantPhase.label,
            detail = swingTip,
            needsImprovement = swingNeedsWork,
            seekFraction = seekForPhase(dominantPhase, 0.25f)
        ),
        RallyCheckpoint(
            part = BodyFocusPart.BODY,
            tabLabel = "2. Body",
            phaseLabel = dominantPhase.label,
            detail = bodyTip,
            needsImprovement = bodyNeedsWork,
            seekFraction = seekForPhase(ShotPhase.TURN, 0.55f)
        ),
        RallyCheckpoint(
            part = BodyFocusPart.LEGS,
            tabLabel = "3. Legs",
            phaseLabel = dominantPhase.label,
            detail = legsTip,
            needsImprovement = legsNeedsWork,
            seekFraction = seekForPhase(ShotPhase.OPEN_STANCE, 0.80f)
        )
    )

    return RallySummary(
        durationSeconds = safeDuration,
        avgFormScore = avgScore,
        swingNeedsWork = swingNeedsWork,
        bodyNeedsWork = bodyNeedsWork,
        legsNeedsWork = legsNeedsWork,
        swingTip = swingTip,
        bodyTip = bodyTip,
        legsTip = legsTip,
        checkpoints = checkpoints,
        trackedFrames = frames,
        videoAspectRatio = videoAspectRatio
    )
}

private fun decodeFastVideoFrame(
    retriever: MediaMetadataRetriever,
    posMs: Long
): Bitmap? {
    val timeUs = posMs * 1000L
    return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        retriever.getScaledFrameAtTime(
            timeUs,
            MediaMetadataRetriever.OPTION_CLOSEST,
            540,
            960
        )
    } else {
        retriever.getFrameAtTime(timeUs, MediaMetadataRetriever.OPTION_CLOSEST)
    }
}

suspend fun analyzeVideoFileForPose(
    context: Context,
    videoUri: Uri,
    sport: RacketSport,
    stroke: StrokeType,
    shot: String,
    aiMode: AiMode,
    isLeftHanded: Boolean,
    onProgress: (AnalysisProgressState) -> Unit = {}
): RallySummary = withContext(Dispatchers.Default) {
    val retriever = MediaMetadataRetriever()
    val tracked = mutableListOf<TrackedPoseFrame>()
    var durationMs = 1000L
    var aspectRatio = 0f
    val startTimeMs = SystemClock.elapsedRealtime()

    var landmarker: PoseLandmarker? = null
    try {
        retriever.setDataSource(context, videoUri)
        durationMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
            ?.toLongOrNull()?.coerceAtLeast(500L) ?: 1000L

        val baseOptions = BaseOptions.builder()
            .setModelAssetPath("pose_landmarker_lite.task")
            .build()
        val options = PoseLandmarker.PoseLandmarkerOptions.builder()
            .setBaseOptions(baseOptions)
            .setRunningMode(RunningMode.VIDEO)
            .setNumPoses(1)
            .setMinPoseDetectionConfidence(0.35f)
            .setMinTrackingConfidence(0.35f)
            .build()
        landmarker = PoseLandmarker.createFromOptions(context, options)

        val stepMs = max(250L, durationMs / MAX_ANALYZED_VIDEO_FRAMES)
        val totalSteps = max(1, ceil(durationMs.toDouble() / stepMs.toDouble()).toInt().coerceAtMost(MAX_ANALYZED_VIDEO_FRAMES))

        var baselineAnkleY: Float? = null
        var posMs = 0L
        var stepIndex = 0
        while (posMs <= durationMs && tracked.size < MAX_ANALYZED_VIDEO_FRAMES) {
            val frameBitmap = decodeFastVideoFrame(retriever, posMs)
            if (frameBitmap != null) {
                try {
                    if (aspectRatio <= 0f && frameBitmap.width > 0 && frameBitmap.height > 0) {
                        aspectRatio = frameBitmap.width.toFloat() / frameBitmap.height.toFloat()
                    }
                    val mpImage = BitmapImageBuilder(frameBitmap).build()
                    val res = landmarker.detectForVideo(mpImage, posMs)
                    val pose = res.landmarks().firstOrNull()
                    if (pose != null && pose.size >= 29) {
                        val maxAnkle = maxOf(pose[27].y(), pose[28].y())
                        baselineAnkleY = if (baselineAnkleY == null) maxAnkle else maxOf(baselineAnkleY!!, maxAnkle)

                        val phase = detectShotPhase(pose, baselineAnkleY, isLeftHanded)
                        val angles = evaluatePoseLandmarks(pose, isLeftHanded)
                        val (score, alert) = angles.toScore(pose, sport, isLeftHanded)
                        tracked.add(
                            TrackedPoseFrame(
                                timestampMs = posMs,
                                landmarks = pose,
                                kneeAngle = angles.first,
                                elbowAngle = angles.second,
                                torsoAngle = angles.third,
                                formScore = score,
                                alert = alert,
                                phase = phase
                            )
                        )
                    }
                } finally {
                    frameBitmap.recycle()
                }
            }

            stepIndex++
            val fraction = (stepIndex.toFloat() / totalSteps.toFloat()).coerceIn(0.02f, 0.99f)
            val elapsedSec = max(0.15f, (SystemClock.elapsedRealtime() - startTimeMs) / 1000f)
            val estimatedTotalSec = elapsedSec / fraction
            val estLeft = max(1, ceil((estimatedTotalSec - elapsedSec).toDouble()).toInt())
            withContext(Dispatchers.Main) {
                onProgress(AnalysisProgressState(progress = fraction, estimatedSecondsLeft = estLeft))
            }

            posMs += stepMs
        }
    } catch (_: Exception) {
    } finally {
        try {
            landmarker?.close()
            retriever.release()
        } catch (_: Exception) {
        }
    }

    withContext(Dispatchers.Main) {
        onProgress(AnalysisProgressState(progress = 1f, estimatedSecondsLeft = 0))
    }

    val durationSec = (durationMs / 1000L).toInt().coerceAtLeast(1)
    buildRallySummary(
        frames = tracked,
        fallbackMetrics = GroundstrokeMetrics(
            kneeBendAngle = 122,
            elbowAngle = 142,
            torsoTiltAngle = 160,
            formScore = 78
        ),
        durationSeconds = durationSec,
        sport = sport,
        stroke = stroke,
        shot = shot,
        aiMode = aiMode,
        isLeftHanded = isLeftHanded,
        videoAspectRatio = aspectRatio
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
        try {
            val frameTime = SystemClock.uptimeMillis()
            val rawBitmap = imageProxy.toBitmap()
            val matrix = Matrix().apply {
                postRotate(imageProxy.imageInfo.rotationDegrees.toFloat())
                if (isFrontCamera) {
                    postScale(-1f, 1f)
                }
            }
            val rotatedBitmap = Bitmap.createBitmap(
                rawBitmap, 0, 0, rawBitmap.width, rawBitmap.height, matrix, true
            )
            if (rotatedBitmap !== rawBitmap) {
                rawBitmap.recycle()
            }
            val mpImage = BitmapImageBuilder(rotatedBitmap).build()
            poseLandmarker?.detectAsync(mpImage, frameTime)
        } catch (_: Exception) {
        } finally {
            imageProxy.close()
        }
    }

    private fun processPoseResult(result: PoseLandmarkerResult) {
        val pose = result.landmarks().firstOrNull() ?: return
        if (pose.size < 29) return

        val hipIdx = if (isLeftHanded) 23 else 24
        val wristIdx = if (isLeftHanded) 15 else 16

        val angles = evaluatePoseLandmarks(pose, isLeftHanded)
        val (score, habitWarning) = angles.toScore(pose, currentSport, isLeftHanded)

        val now = SystemClock.uptimeMillis()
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
            kneeBendAngle = angles.first,
            elbowAngle = angles.second,
            torsoTiltAngle = angles.third,
            formScore = score,
            cleanReps = cleanRepCount,
            totalReps = totalRepCount,
            habitAlert = habitWarning
        )

        mainHandler.post {
            onResults(emitted)
        }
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

    var replayUri by remember { mutableStateOf<Uri?>(null) }
    var replaySummary by remember { mutableStateOf<RallySummary?>(null) }
    var isAnalyzingImported by remember { mutableStateOf(false) }
    var analysisProgress by remember { mutableStateOf(AnalysisProgressState()) }

    val handLabel = if (isLeftHanded) "Left-Handed" else "Right-Handed"

    val importVideoLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetContent()
    ) { pickedUri: Uri? ->
        if (pickedUri != null) {
            replayUri = pickedUri
            analysisProgress = AnalysisProgressState(progress = 0.03f, estimatedSecondsLeft = 3)
            isAnalyzingImported = true
        }
    }

    LaunchedEffect(replayUri, isAnalyzingImported) {
        val uri = replayUri
        if (uri != null && isAnalyzingImported) {
            replaySummary = analyzeVideoFileForPose(
                context = context,
                videoUri = uri,
                sport = selectedSport,
                stroke = selectedStroke,
                shot = selectedShot,
                aiMode = aiMode,
                isLeftHanded = isLeftHanded,
                onProgress = { state -> analysisProgress = state }
            )
            isAnalyzingImported = false
        }
    }

    if (isAnalyzingImported && replayUri != null) {
        AnalyzingProgressScreen(
            shotTitle = selectedShot,
            progressState = analysisProgress
        )
        return
    }

    if (replayUri != null && replaySummary != null) {
        RallyAnalysisReplayScreen(
            videoUri = replayUri!!,
            shotTitle = selectedShot,
            summary = replaySummary!!,
            onMainMenu = {
                replayUri = null
                replaySummary = null
                currentRoute = AppRoute.START_HAND_AI
            },
            onClose = {
                replayUri = null
                replaySummary = null
            }
        )
        return
    }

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
            onOpenRallyOptions = { currentRoute = AppRoute.RALLY_READY }
        )

        AppRoute.RALLY_READY -> RallyStartOrImportScreen(
            sport = selectedSport,
            stroke = selectedStroke,
            shot = selectedShot,
            handLabel = handLabel,
            aiMode = aiMode,
            onBackToBrief = { currentRoute = AppRoute.SHOT_BRIEF },
            onMainMenu = { currentRoute = AppRoute.START_HAND_AI },
            onStartRecordingFlow = { currentRoute = AppRoute.CAMERA_RALLY },
            onImportVideo = { importVideoLauncher.launch("video/*") }
        )

        AppRoute.CAMERA_RALLY -> GroundstrokeCameraScreen(
            selectedSport = selectedSport,
            selectedStroke = selectedStroke,
            selectedShot = selectedShot,
            backhandStyle = backhandStyle,
            isLeftHanded = isLeftHanded,
            aiMode = aiMode,
            onBackToReady = { currentRoute = AppRoute.RALLY_READY },
            onMainMenu = { currentRoute = AppRoute.START_HAND_AI },
            onRecordingAnalyzed = { uri, summary ->
                replayUri = uri
                replaySummary = summary
            }
        )
    }
}

// ==========================================
// 3. PRE-RECORDING & START/IMPORT SCREENS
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
    onOpenRallyOptions: () -> Unit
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
                        text = "Swing Path",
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
                        text = "What AI Watches",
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
                onClick = onOpenRallyOptions,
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
                    text = "CONTINUE  →",
                    fontSize = 16.sp,
                    fontWeight = FontWeight.ExtraBold,
                    maxLines = 1,
                    softWrap = false
                )
            }
        }
    }
}

@Composable
private fun RallyStartOrImportScreen(
    sport: RacketSport,
    stroke: StrokeType,
    shot: String,
    handLabel: String,
    aiMode: AiMode,
    onBackToBrief: () -> Unit,
    onMainMenu: () -> Unit,
    onStartRecordingFlow: () -> Unit,
    onImportVideo: () -> Unit
) {
    CourtBackdrop {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .padding(horizontal = 22.dp, vertical = 18.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                OutlinedButton(
                    onClick = onBackToBrief,
                    shape = CircleShape,
                    border = BorderStroke(1.dp, Color.White.copy(alpha = 0.2f)),
                    colors = ButtonDefaults.outlinedButtonColors(
                        containerColor = DarkPillBg,
                        contentColor = Color.White
                    )
                ) {
                    Text("← Guide", fontSize = 14.sp)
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

            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    text = "${sport.upperLabel} • ${stroke.label} • $handLabel",
                    color = NeonCyan,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold
                )
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = shot,
                    color = NeonGreen,
                    fontSize = 28.sp,
                    fontWeight = FontWeight.ExtraBold,
                    textAlign = TextAlign.Center
                )
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = "6s countdown starts only after pressing Start Recording",
                    color = Color.White.copy(alpha = 0.85f),
                    fontSize = 14.sp,
                    textAlign = TextAlign.Center
                )
            }

            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                Button(
                    onClick = onStartRecordingFlow,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(64.dp),
                    shape = RoundedCornerShape(22.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = NeonGreen,
                        contentColor = Color.Black
                    )
                ) {
                    Text(
                        text = "START RECORDING (6S COUNTDOWN + 60S)",
                        fontSize = 14.sp,
                        fontWeight = FontWeight.ExtraBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                OutlinedButton(
                    onClick = onImportVideo,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(60.dp),
                    shape = RoundedCornerShape(22.dp),
                    border = BorderStroke(1.5.dp, NeonCyan),
                    colors = ButtonDefaults.outlinedButtonColors(
                        containerColor = DarkCardBg,
                        contentColor = NeonCyan
                    )
                ) {
                    Text(
                        text = "IMPORT VIDEO FOR BODY TRACKING",
                        fontSize = 14.sp,
                        fontWeight = FontWeight.ExtraBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            Text(
                text = "Engine: ${aiMode.label}",
                color = Color.LightGray,
                fontSize = 13.sp
            )
        }
    }
}

@Composable
private fun AnalyzingProgressScreen(
    shotTitle: String,
    progressState: AnalysisProgressState
) {
    val pct = (progressState.progress * 100f).roundToInt().coerceIn(0, 100)
    val timeLeftLabel = if (pct >= 100 || progressState.estimatedSecondsLeft <= 0) {
        "Almost done • 100%"
    } else {
        "~${progressState.estimatedSecondsLeft}s left • $pct%"
    }

    CourtBackdrop {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 28.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Text(
                text = "Analyzing $shotTitle...",
                color = Color.White,
                fontSize = 22.sp,
                fontWeight = FontWeight.Bold,
                textAlign = TextAlign.Center
            )
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = "Checking swing, body & leg phases",
                color = NeonCyan,
                fontSize = 14.sp,
                textAlign = TextAlign.Center
            )

            Spacer(modifier = Modifier.height(28.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Time left",
                    color = Color.White.copy(alpha = 0.8f),
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    softWrap = false
                )
                Text(
                    text = timeLeftLabel,
                    color = NeonGreen,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.ExtraBold,
                    maxLines = 1,
                    softWrap = false
                )
            }

            Spacer(modifier = Modifier.height(8.dp))

            LinearProgressIndicator(
                progress = { progressState.progress.coerceIn(0f, 1f) },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(10.dp)
                    .clip(CircleShape),
                color = NeonGreen,
                trackColor = DarkCardBg
            )
        }
    }
}

// ==========================================
// 4. MAIN RECORDING SCREEN (6S COUNTDOWN -> 60S RALLY)
// ==========================================

@Composable
fun GroundstrokeCameraScreen(
    selectedSport: RacketSport,
    selectedStroke: StrokeType,
    selectedShot: String,
    backhandStyle: BackhandStyle,
    isLeftHanded: Boolean,
    aiMode: AiMode,
    onBackToReady: () -> Unit,
    onMainMenu: () -> Unit,
    onRecordingAnalyzed: (Uri, RallySummary) -> Unit
) {
    val context = LocalContext.current
    val activity = context as ComponentActivity

    var metrics by remember { mutableStateOf(GroundstrokeMetrics()) }
    var isFrontCamera by remember { mutableStateOf(false) }
    var orientation by remember { mutableStateOf(FilmingOrientation.VERTICAL) }

    var hasStartedCountdown by remember { mutableStateOf(false) }
    var prepSecondsRemaining by remember { mutableIntStateOf(PRE_RALLY_SECONDS) }

    var isRecording by remember { mutableStateOf(false) }
    var secondsRemaining by remember { mutableIntStateOf(RALLY_DURATION_SECONDS) }
    var activeRecording by remember { mutableStateOf<Recording?>(null) }
    var videoCapture by remember { mutableStateOf<VideoCapture<Recorder>?>(null) }

    val recordedFrames = remember { mutableStateListOf<TrackedPoseFrame>() }

    val analysisExecutor = remember { Executors.newSingleThreadExecutor() }
    val analyzer = remember {
        GroundstrokeAnalyzer(context) { newMetrics ->
            metrics = newMetrics
        }
    }

    LaunchedEffect(selectedSport, selectedStroke, selectedShot, backhandStyle, isLeftHanded, isFrontCamera) {
        analyzer.currentSport = selectedSport
        analyzer.currentStroke = selectedStroke
        analyzer.currentShot = selectedShot
        analyzer.backhandStyle = backhandStyle
        analyzer.isLeftHanded = isLeftHanded
        analyzer.isFrontCamera = isFrontCamera
    }

    fun cleanupRecordingState() {
        hasStartedCountdown = false
        activeRecording?.stop()
        activeRecording = null
        isRecording = false
    }

    fun beginSixtySecondCapture() {
        val capture = videoCapture ?: return
        if (isRecording) return
        recordedFrames.clear()
        analyzer.resetRallyStats()
        secondsRemaining = RALLY_DURATION_SECONDS

        val liveAspectRatio = if (orientation == FilmingOrientation.VERTICAL) 9f / 16f else 16f / 9f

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
                    val uri = event.outputResults.outputUri
                    val elapsed = (RALLY_DURATION_SECONDS - secondsRemaining).coerceAtLeast(1)
                    val summary = buildRallySummary(
                        frames = recordedFrames.toList(),
                        fallbackMetrics = metrics,
                        durationSeconds = elapsed,
                        sport = selectedSport,
                        stroke = selectedStroke,
                        shot = selectedShot,
                        aiMode = aiMode,
                        isLeftHanded = isLeftHanded,
                        videoAspectRatio = liveAspectRatio
                    )
                    onRecordingAnalyzed(uri, summary)
                }
            }
        isRecording = true
    }

    fun triggerCountdownThenRecord() {
        if (isRecording || hasStartedCountdown) return
        prepSecondsRemaining = PRE_RALLY_SECONDS
        hasStartedCountdown = true
    }

    LaunchedEffect(hasStartedCountdown) {
        if (hasStartedCountdown) {
            prepSecondsRemaining = PRE_RALLY_SECONDS
            while (hasStartedCountdown && prepSecondsRemaining > 0) {
                delay(1000L)
                prepSecondsRemaining -= 1
            }
            if (hasStartedCountdown && prepSecondsRemaining <= 0) {
                hasStartedCountdown = false
                beginSixtySecondCapture()
            }
        }
    }

    LaunchedEffect(isRecording, metrics.landmarks, metrics.formScore, metrics.kneeBendAngle, metrics.elbowAngle, metrics.torsoTiltAngle) {
        if (isRecording && metrics.landmarks.isNotEmpty()) {
            val elapsedMs = ((RALLY_DURATION_SECONDS - secondsRemaining).coerceAtLeast(0)) * 1000L
            val phase = detectShotPhase(metrics.landmarks, null, isLeftHanded)
            recordedFrames.add(
                TrackedPoseFrame(
                    timestampMs = elapsedMs,
                    landmarks = metrics.landmarks,
                    kneeAngle = metrics.kneeBendAngle,
                    elbowAngle = metrics.elbowAngle,
                    torsoAngle = metrics.torsoTiltAngle,
                    formScore = metrics.formScore,
                    alert = metrics.habitAlert,
                    phase = phase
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
                cleanupRecordingState()
            }
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            cleanupRecordingState()
            analyzer.close()
            analysisExecutor.shutdown()
        }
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

            GroundstrokeStickOverlay(
                landmarks = metrics.landmarks,
                hasAlert = metrics.habitAlert != null
            )
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .statusBarsPadding()
                .padding(top = 8.dp, start = 12.dp, end = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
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
                        cleanupRecordingState()
                        onBackToReady()
                    }
                ) {
                    Text(
                        text = "← Back",
                        color = Color.White,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 13.sp,
                        maxLines = 1,
                        softWrap = false,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp)
                    )
                }

                Surface(
                    shape = CircleShape,
                    color = if (isRecording) Color(0xE6FF3B30) else DarkPillBg
                ) {
                    val timerText = if (hasStartedCountdown) {
                        "COUNTDOWN ${prepSecondsRemaining}S"
                    } else if (isRecording) {
                        val mins = secondsRemaining / 60
                        val secs = secondsRemaining % 60
                        String.format("%02d:%02d", mins, secs)
                    } else {
                        "READY • 60S"
                    }
                    Text(
                        text = timerText,
                        color = if (hasStartedCountdown) AmberGold else Color.White,
                        fontWeight = FontWeight.ExtraBold,
                        fontSize = 13.sp,
                        maxLines = 1,
                        softWrap = false,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp)
                    )
                }

                Surface(
                    shape = CircleShape,
                    color = DarkPillBg,
                    modifier = Modifier.clickable {
                        cleanupRecordingState()
                        onMainMenu()
                    }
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
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "${selectedSport.upperLabel} • $selectedShot",
                    color = NeonGreen,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .weight(1f)
                        .padding(end = 8.dp)
                        .background(Color(0x99000000), RoundedCornerShape(8.dp))
                        .padding(horizontal = 8.dp, vertical = 5.dp)
                )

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
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp)
                        )
                    }

                    Surface(
                        shape = CircleShape,
                        color = if (orientation == FilmingOrientation.HORIZONTAL) NeonGreen else DarkPillBg,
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
                            color = if (orientation == FilmingOrientation.HORIZONTAL) Color.Black else NeonGreen,
                            fontWeight = FontWeight.Bold,
                            fontSize = 12.sp,
                            maxLines = 1,
                            softWrap = false,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp)
                        )
                    }
                }
            }
        }

        if (hasStartedCountdown) {
            Column(
                modifier = Modifier
                    .align(Alignment.Center)
                    .background(Color(0xCC07120F), RoundedCornerShape(24.dp))
                    .padding(horizontal = 32.dp, vertical = 24.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(
                    text = "GET READY TO RECORD",
                    color = NeonGreen,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.ExtraBold
                )
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = "$prepSecondsRemaining",
                    color = Color.White,
                    fontSize = 52.sp,
                    fontWeight = FontWeight.ExtraBold
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = "60s rally capture starting...",
                    color = Color.LightGray,
                    fontSize = 13.sp
                )
            }
        }

        Button(
            onClick = {
                if (isRecording) {
                    cleanupRecordingState()
                } else if (!hasStartedCountdown) {
                    triggerCountdownThenRecord()
                }
            },
            colors = ButtonDefaults.buttonColors(
                containerColor = if (isRecording) Color.Red else NeonGreen
            ),
            shape = CircleShape,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(bottom = 24.dp)
                .height(54.dp)
        ) {
            val btnText = when {
                isRecording -> "STOP & ANALYZE RALLY"
                hasStartedCountdown -> "COUNTDOWN (${prepSecondsRemaining}S)..."
                else -> "START RECORDING (6S → 60S)"
            }
            Text(
                text = btnText,
                color = if (isRecording) Color.White else Color.Black,
                fontWeight = FontWeight.ExtraBold,
                maxLines = 1,
                softWrap = false,
                modifier = Modifier.padding(horizontal = 12.dp)
            )
        }
    }
}

// ==========================================
// 5. STICKMAN SKELETON & ANALYSIS REPLAY SCREEN
// ==========================================

private fun computeFittedVideoRect(
    containerWidth: Float,
    containerHeight: Float,
    videoAspectRatio: Float
): Rect {
    if (containerWidth <= 0f || containerHeight <= 0f || videoAspectRatio <= 0f) {
        return Rect(0f, 0f, containerWidth, containerHeight)
    }
    val containerAspect = containerWidth / containerHeight
    return if (videoAspectRatio > containerAspect) {
        val fittedHeight = containerWidth / videoAspectRatio
        val top = (containerHeight - fittedHeight) / 2f
        Rect(0f, top, containerWidth, top + fittedHeight)
    } else {
        val fittedWidth = containerHeight * videoAspectRatio
        val left = (containerWidth - fittedWidth) / 2f
        Rect(left, 0f, left + fittedWidth, containerHeight)
    }
}

private fun focusAccentColor(part: BodyFocusPart): Color {
    return when (part) {
        BodyFocusPart.ARMS -> SwingAmber
        BodyFocusPart.BODY -> NeonCyan
        BodyFocusPart.LEGS -> LegsCoral
    }
}

@Composable
fun GroundstrokeStickOverlay(
    landmarks: List<NormalizedLandmark>,
    hasAlert: Boolean = false,
    focusPart: BodyFocusPart? = null,
    highlightNeedsWork: Boolean = false,
    videoAspectRatio: Float = 0f
) {
    if (landmarks.isEmpty()) return

    val nearArmPairs = listOf(11 to 13, 13 to 15)
    val farArmPairs = listOf(12 to 14, 14 to 16)
    val bodyConnections = listOf(11 to 12, 11 to 23, 12 to 24, 23 to 24)
    val nearLegPairs = listOf(23 to 25, 25 to 27)
    val farLegPairs = listOf(24 to 26, 26 to 28)

    Canvas(modifier = Modifier.fillMaxSize()) {
        val drawRect = if (videoAspectRatio > 0f) {
            computeFittedVideoRect(size.width, size.height, videoAspectRatio)
        } else {
            Rect(0f, 0f, size.width, size.height)
        }

        fun mapPoint(idx: Int): Offset? {
            if (idx !in landmarks.indices) return null
            val lm = landmarks[idx]
            if (!isLandmarkConfident(lm)) return null
            val nx = lm.x().coerceIn(0f, 1f)
            val ny = lm.y().coerceIn(0f, 1f)
            return Offset(
                x = drawRect.left + nx * drawRect.width,
                y = drawRect.top + ny * drawRect.height
            )
        }

        val isSideOn = if (landmarks.size > 12 && isLandmarkConfident(landmarks[11]) && isLandmarkConfident(landmarks[12])) {
            abs(landmarks[11].x() - landmarks[12].x()) < 0.075f
        } else {
            false
        }

        val activeColor = focusPart?.let(::focusAccentColor) ?: if (hasAlert) AlertOrange else NeonGreen

        fun drawSegmentList(
            pairs: List<Pair<Int, Int>>,
            isFocusedGroup: Boolean,
            isFarSide: Boolean
        ) {
            val color = when {
                isFocusedGroup && isFarSide && isSideOn -> activeColor.copy(alpha = 0.45f)
                isFocusedGroup -> activeColor
                isFarSide && isSideOn -> MutedSkeletonTeal.copy(alpha = 0.22f)
                else -> MutedSkeletonTeal.copy(alpha = 0.36f)
            }
            val width = when {
                isFocusedGroup && isFarSide && isSideOn -> 5.0f
                isFocusedGroup -> 8.0f
                else -> 3.5f
            }
            pairs.forEach { (startIdx, endIdx) ->
                val start = mapPoint(startIdx)
                val end = mapPoint(endIdx)
                if (start != null && end != null) {
                    drawLine(
                        color = color,
                        start = start,
                        end = end,
                        strokeWidth = width,
                        cap = StrokeCap.Round
                    )
                }
            }
        }

        drawSegmentList(nearArmPairs, isFocusedGroup = focusPart == BodyFocusPart.ARMS, isFarSide = false)
        drawSegmentList(farArmPairs, isFocusedGroup = focusPart == BodyFocusPart.ARMS, isFarSide = true)
        drawSegmentList(bodyConnections, isFocusedGroup = focusPart == BodyFocusPart.BODY, isFarSide = false)
        drawSegmentList(nearLegPairs, isFocusedGroup = focusPart == BodyFocusPart.LEGS, isFarSide = false)
        drawSegmentList(farLegPairs, isFocusedGroup = focusPart == BodyFocusPart.LEGS, isFarSide = true)

        listOf(11, 12, 13, 14, 15, 16, 23, 24, 25, 26, 27, 28).forEach { idx ->
            val pt = mapPoint(idx)
            if (pt != null) {
                val isHighlightedJoint = when (focusPart) {
                    BodyFocusPart.ARMS -> idx in 11..16
                    BodyFocusPart.BODY -> idx in listOf(11, 12, 23, 24)
                    BodyFocusPart.LEGS -> idx in 23..28
                    null -> false
                }
                drawCircle(
                    color = if (isHighlightedJoint) activeColor else Color.White.copy(alpha = 0.75f),
                    radius = if (isHighlightedJoint) 6.5f else 4.2f,
                    center = pt
                )
            }
        }
    }
}

private fun interpolatePoseFrame(
    frames: List<TrackedPoseFrame>,
    posMs: Long
): TrackedPoseFrame? {
    if (frames.isEmpty()) return null
    if (frames.size == 1 || posMs <= frames.first().timestampMs) return frames.first()
    if (posMs >= frames.last().timestampMs) return frames.last()

    val nextIdx = frames.indexOfFirst { it.timestampMs >= posMs }
    if (nextIdx <= 0) return frames.first()
    val prev = frames[nextIdx - 1]
    val next = frames[nextIdx]
    val span = (next.timestampMs - prev.timestampMs).coerceAtLeast(1L)
    val t = ((posMs - prev.timestampMs).toFloat() / span.toFloat()).coerceIn(0f, 1f)

    if (prev.landmarks.size != next.landmarks.size) {
        return if (t < 0.5f) prev else next
    }

    val blendedLandmarks = prev.landmarks.zip(next.landmarks).map { (a, b) ->
        val vis = when {
            isLandmarkConfident(a) && isLandmarkConfident(b) ->
                a.visibility().orElse(1f) + (b.visibility().orElse(1f) - a.visibility().orElse(1f)) * t
            isLandmarkConfident(a) -> a.visibility().orElse(1f)
            isLandmarkConfident(b) -> b.visibility().orElse(1f)
            else -> 0f
        }
        val pres = minOf(a.presence().orElse(1f), b.presence().orElse(1f))
        NormalizedLandmark.create(
            a.x() + (b.x() - a.x()) * t,
            a.y() + (b.y() - a.y()) * t,
            a.z() + (b.z() - a.z()) * t,
            Optional.of(vis),
            Optional.of(pres)
        )
    }

    return TrackedPoseFrame(
        timestampMs = posMs,
        landmarks = blendedLandmarks,
        kneeAngle = (prev.kneeAngle + (next.kneeAngle - prev.kneeAngle) * t).roundToInt(),
        elbowAngle = (prev.elbowAngle + (next.elbowAngle - prev.elbowAngle) * t).roundToInt(),
        torsoAngle = (prev.torsoAngle + (next.torsoAngle - prev.torsoAngle) * t).roundToInt(),
        formScore = (prev.formScore + (next.formScore - prev.formScore) * t).roundToInt(),
        alert = if (t < 0.5f) prev.alert else next.alert,
        phase = if (t < 0.5f) prev.phase else next.phase
    )
}

@Composable
private fun CompactPlayStopIcon(
    isPlaying: Boolean,
    tint: Color,
    modifier: Modifier = Modifier
) {
    Canvas(modifier = modifier.size(16.dp)) {
        val w = size.width
        val h = size.height
        if (isPlaying) {
            val barWidth = w * 0.24f
            drawRect(
                color = tint,
                topLeft = Offset(w * 0.2f, h * 0.16f),
                size = androidx.compose.ui.geometry.Size(barWidth, h * 0.68f)
            )
            drawRect(
                color = tint,
                topLeft = Offset(w * 0.56f, h * 0.16f),
                size = androidx.compose.ui.geometry.Size(barWidth, h * 0.68f)
            )
        } else {
            val path = androidx.compose.ui.graphics.Path().apply {
                moveTo(w * 0.24f, h * 0.16f)
                lineTo(w * 0.82f, h * 0.50f)
                lineTo(w * 0.24f, h * 0.84f)
                close()
            }
            drawPath(path = path, color = tint)
        }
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
    var selectedFocusPart by remember { mutableStateOf(BodyFocusPart.ARMS) }

    var playbackSpeed by remember { mutableFloatStateOf(0.5f) }
    var isPlaying by remember { mutableStateOf(true) }
    var sliderPosition by remember { mutableFloatStateOf(0f) }
    var videoDuration by remember { mutableLongStateOf(1L) }
    var videoAspectRatio by remember { mutableFloatStateOf(summary.videoAspectRatio) }

    val exoPlayer = remember {
        ExoPlayer.Builder(context).build().apply {
            setMediaItem(MediaItem.fromUri(videoUri))
            repeatMode = ExoPlayer.REPEAT_MODE_ALL
            playbackParameters = PlaybackParameters(playbackSpeed)
            prepare()
            playWhenReady = true
        }
    }

    DisposableEffect(exoPlayer) {
        val listener = object : Player.Listener {
            override fun onVideoSizeChanged(videoSize: VideoSize) {
                if (videoSize.width > 0 && videoSize.height > 0) {
                    val rot = ((videoSize.unappliedRotationDegrees % 360) + 360) % 360
                    val rawRatio = videoSize.width.toFloat() / videoSize.height.toFloat()
                    videoAspectRatio = if (rot == 90 || rot == 270) 1f / rawRatio else rawRatio
                }
            }

            override fun onIsPlayingChanged(playing: Boolean) {
                isPlaying = playing
            }
        }
        exoPlayer.addListener(listener)
        onDispose {
            exoPlayer.removeListener(listener)
            exoPlayer.release()
        }
    }

    LaunchedEffect(exoPlayer) {
        while (true) {
            if (exoPlayer.duration > 0) {
                val dur = exoPlayer.duration
                videoDuration = dur
                if (exoPlayer.isPlaying || sliderPosition == 0f) {
                    sliderPosition = (exoPlayer.currentPosition.toFloat() / dur).coerceIn(0f, 1f)
                }
            }
            delay(50L)
        }
    }

    val currentPosMs = (sliderPosition * videoDuration).toLong()
    val activePoseFrame = remember(summary.trackedFrames, currentPosMs) {
        interpolatePoseFrame(summary.trackedFrames, currentPosMs)
    }

    val selectedCheckpointIndex = BodyFocusPart.entries.indexOf(selectedFocusPart).coerceAtLeast(0)
    val activeCheckpoint = summary.checkpoints.getOrElse(selectedCheckpointIndex) {
        summary.checkpoints.first()
    }

    val livePhaseLabel = activePoseFrame?.phase?.label ?: activeCheckpoint.phaseLabel

    val partNeedsWork = when (selectedFocusPart) {
        BodyFocusPart.ARMS -> summary.swingNeedsWork
        BodyFocusPart.BODY -> summary.bodyNeedsWork
        BodyFocusPart.LEGS -> summary.legsNeedsWork
    }

    fun selectFocusAndSeek(part: BodyFocusPart, seekFraction: Float? = null) {
        selectedFocusPart = part
        if (seekFraction != null && videoDuration > 1L) {
            val targetMs = (seekFraction * videoDuration).toLong()
            sliderPosition = seekFraction
            exoPlayer.seekTo(targetMs)
        }
    }

    fun togglePlayPause() {
        if (exoPlayer.isPlaying) {
            exoPlayer.pause()
            isPlaying = false
        } else {
            exoPlayer.playbackParameters = PlaybackParameters(playbackSpeed)
            exoPlayer.play()
            isPlaying = true
        }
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
            if (!hideUi) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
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
                                fontSize = 12.sp,
                                maxLines = 1,
                                softWrap = false,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp)
                            )
                        }

                        Surface(
                            shape = CircleShape,
                            color = DarkPillBg,
                            modifier = Modifier.clickable { onClose() }
                        ) {
                            Text(
                                text = "← Back",
                                color = Color.White,
                                fontWeight = FontWeight.Bold,
                                fontSize = 12.sp,
                                maxLines = 1,
                                softWrap = false,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp)
                            )
                        }

                        Spacer(modifier = Modifier.weight(1f))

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
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp)
                            )
                        }

                        Surface(
                            shape = CircleShape,
                            color = NeonGreen,
                            modifier = Modifier.clickable {
                                Toast.makeText(
                                    context,
                                    "Analysis saved (${summary.avgFormScore}% avg)",
                                    Toast.LENGTH_SHORT
                                ).show()
                            }
                        ) {
                            Text(
                                text = "Save",
                                color = Color.Black,
                                fontWeight = FontWeight.ExtraBold,
                                fontSize = 12.sp,
                                maxLines = 1,
                                softWrap = false,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp)
                            )
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        BodyFocusPart.entries.forEach { part ->
                            val selected = selectedFocusPart == part
                            val accent = focusAccentColor(part)

                            Button(
                                onClick = { selectFocusAndSeek(part) },
                                modifier = Modifier
                                    .weight(1f)
                                    .height(36.dp),
                                contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp),
                                shape = RoundedCornerShape(12.dp),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = if (selected) accent else DarkCardBg,
                                    contentColor = if (selected) Color.Black else Color.White
                                ),
                                border = BorderStroke(
                                    width = if (selected) 1.5.dp else 1.dp,
                                    color = if (selected) accent else accent.copy(alpha = 0.55f)
                                )
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(6.dp)
                                            .background(
                                                if (selected) Color.Black else accent,
                                                CircleShape
                                            )
                                    )
                                    Text(
                                        text = part.label,
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 11.sp,
                                        maxLines = 1,
                                        softWrap = false,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                    }
                }
            } else {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        BodyFocusPart.entries.forEach { part ->
                            val selected = selectedFocusPart == part
                            val accent = focusAccentColor(part)
                            Surface(
                                shape = CircleShape,
                                color = if (selected) accent else DarkPillBg,
                                border = BorderStroke(1.dp, accent.copy(alpha = 0.7f)),
                                modifier = Modifier.clickable { selectFocusAndSeek(part) }
                            ) {
                                Text(
                                    text = part.compactLabel,
                                    color = if (selected) Color.Black else Color.White,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 11.sp,
                                    maxLines = 1,
                                    softWrap = false,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                                )
                            }
                        }
                    }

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
                            maxLines = 1,
                            softWrap = false,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                        )
                    }
                }
            }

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

                GroundstrokeStickOverlay(
                    landmarks = activePoseFrame?.landmarks.orEmpty(),
                    hasAlert = activePoseFrame?.alert != null,
                    focusPart = selectedFocusPart,
                    highlightNeedsWork = partNeedsWork,
                    videoAspectRatio = videoAspectRatio
                )
            }

            if (!hideUi) {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(topStart = 22.dp, topEnd = 22.dp),
                    color = Color(0xF00B1412),
                    border = BorderStroke(1.dp, Color.White.copy(alpha = 0.12f))
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 10.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "Coaching Check • ${selectedCheckpointIndex + 1}/${summary.checkpoints.size}",
                                color = Color.LightGray,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                text = "Phase: $livePhaseLabel",
                                color = focusAccentColor(selectedFocusPart),
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }

                        Spacer(modifier = Modifier.height(6.dp))

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            summary.checkpoints.forEach { cp ->
                                val selected = cp.part == selectedFocusPart
                                val accent = focusAccentColor(cp.part)
                                Surface(
                                    modifier = Modifier
                                        .weight(1f)
                                        .clickable {
                                            selectFocusAndSeek(cp.part, cp.seekFraction)
                                        },
                                    shape = RoundedCornerShape(12.dp),
                                    color = if (selected) accent else DarkCardBg,
                                    border = BorderStroke(
                                        1.dp,
                                        if (selected) accent else accent.copy(alpha = 0.45f)
                                    )
                                ) {
                                    Text(
                                        text = cp.tabLabel,
                                        color = if (selected) Color.Black else Color.White,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Bold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        textAlign = TextAlign.Center,
                                        modifier = Modifier.padding(horizontal = 4.dp, vertical = 7.dp)
                                    )
                                }
                            }
                        }

                        Spacer(modifier = Modifier.height(6.dp))

                        val accent = focusAccentColor(selectedFocusPart)
                        val dotColor = if (activeCheckpoint.needsImprovement) AlertOrange else accent
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(12.dp),
                            color = Color(0xFF10231F)
                        ) {
                            Row(
                                modifier = Modifier.padding(10.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(8.dp)
                                        .background(dotColor, CircleShape)
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    text = activeCheckpoint.detail,
                                    color = Color.White,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    lineHeight = 16.sp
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
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = if (isPlaying) AlertOrange else NeonGreen,
                                modifier = Modifier
                                    .height(38.dp)
                                    .clickable { togglePlayPause() }
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 12.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    CompactPlayStopIcon(
                                        isPlaying = isPlaying,
                                        tint = Color.Black
                                    )
                                    Text(
                                        text = if (isPlaying) "Pause" else "Play",
                                        color = Color.Black,
                                        fontWeight = FontWeight.ExtraBold,
                                        fontSize = 12.sp,
                                        maxLines = 1,
                                        softWrap = false
                                    )
                                }
                            }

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
                                        .height(38.dp),
                                    contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp),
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
                                        fontSize = 13.sp,
                                        maxLines = 1,
                                        softWrap = false
                                    )
                                }
                            }
                        }
                    }
                }
            } else {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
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
                        ),
                        modifier = Modifier.fillMaxWidth()
                    )

                    Spacer(modifier = Modifier.height(6.dp))

                    Surface(
                        shape = CircleShape,
                        color = if (isPlaying) AlertOrange else NeonGreen,
                        modifier = Modifier
                            .height(42.dp)
                            .clickable { togglePlayPause() }
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 18.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            CompactPlayStopIcon(
                                isPlaying = isPlaying,
                                tint = Color.Black
                            )
                            Text(
                                text = if (isPlaying) "Stop" else "Play",
                                color = Color.Black,
                                fontWeight = FontWeight.ExtraBold,
                                fontSize = 13.sp,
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
