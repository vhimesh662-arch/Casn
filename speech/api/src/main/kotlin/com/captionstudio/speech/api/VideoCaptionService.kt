package com.captionstudio.speech.api

import android.app.Notification
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.Uri
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import com.captionstudio.core.model.CaptionDocument
import com.captionstudio.core.model.CaptionLanguage
import com.captionstudio.core.model.EngineTranscript
import com.captionstudio.core.model.FusionResult
import com.captionstudio.core.model.RecognizedSegment
import com.captionstudio.core.model.RecognizedWord
import com.captionstudio.core.model.SpeechEngineType
import com.captionstudio.core.model.TranscriptFusion
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.coroutines.resume
import kotlin.math.roundToInt

/**
 * Runs the fixed video pipeline in the app process:
 *
 * 1. Decode the video audio once, then Phone Voice (Android built-in speech)
 * 2. Studio Accuracy (Whisper), skipped while the phone is overheated
 * 3. Lite Offline (Vosk)
 * 4. Compare and fuse raw engine results
 * 5. Prepare the readable final caption document
 * 6. Burn captions into the original video and export an MP4 copy
 *
 * Only one speech engine is active at a time; the host process releases the
 * engine before the next stage starts. Any engine failure or skip is recorded
 * with a plain-language message and later stages still run. The decoded audio
 * cache is always removed when the run ends.
 */
class VideoCaptionService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var processingJob: Job? = null
    private var exportJob: Job? = null
    private var cancelCleanupJob: Job? = null

    @Volatile
    private var cancelRequested = false

    @Volatile
    private var exportCancelRequested = false

    @Volatile
    private var currentWaiter: CompletableDeferred<StageOutcome>? = null

    @Volatile
    private var currentSession: SpeechSession? = null

    @Volatile
    private var activeExporter: CaptionVideoExporter? = null

    @Volatile
    private var currentSourceUri: String? = null

    private var displayName: String = "Video"
    private var currentLanguage: CaptionLanguage = CaptionLanguage.ENGLISH
    private var lastNotifiedProgress = -1

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        SpeechNotifications.ensureChannels(this)
        VideoAudioCache.sweep(applicationContext)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_CANCEL -> {
                val state = VideoCaptionStateStore.state.value
                val processingActive = state.phase == VideoCaptionPhase.PROCESSING ||
                    (processingJob?.isActive == true && state.phase != VideoCaptionPhase.DONE)
                val exportActive = state.phase == VideoCaptionPhase.DONE &&
                    (state.export.status == VideoExportStatus.RUNNING ||
                        state.export.status == VideoExportStatus.NOT_STARTED)
                when {
                    processingActive -> requestCancelProcessing()
                    exportActive -> requestCancelExport()
                    else -> {
                        stopForeground(STOP_FOREGROUND_REMOVE)
                        stopSelf()
                    }
                }
                return START_NOT_STICKY
            }

            ACTION_CANCEL_EXPORT -> {
                if (VideoCaptionStateStore.state.value.phase == VideoCaptionPhase.DONE) {
                    requestCancelExport()
                } else {
                    stopForeground(STOP_FOREGROUND_REMOVE)
                    stopSelf()
                }
                return START_NOT_STICKY
            }

            ACTION_RETRY_EXPORT -> {
                startRetryExport()
                return START_NOT_STICKY
            }

            ACTION_START -> {
                handleStart(intent)
                return START_NOT_STICKY
            }

            else -> {
                stopSelf()
                return START_NOT_STICKY
            }
        }
    }

    private fun handleStart(intent: Intent) {
        val uriText = intent.getStringExtra(EXTRA_VIDEO_URI)
        val name = intent.getStringExtra(EXTRA_DISPLAY_NAME)
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
            ?: "Video"
        val language = CaptionLanguage.fromCode(intent.getStringExtra(EXTRA_LANGUAGE))
        val whisperPath = intent.getStringExtra(EXTRA_WHISPER_MODEL_PATH)
        val voskPath = intent.getStringExtra(EXTRA_VOSK_MODEL_PATH)

        if (!promoteToForeground(
                SpeechNotifications.videoNotification(
                    context = this,
                    title = "$name · Making captions",
                    status = "Preparing…",
                    progressPercent = 0,
                ),
            )
        ) {
            failBeforeStart("Couldn't start making captions. Please try again.")
            return
        }

        if (processingJob?.isActive == true || exportJob?.isActive == true) {
            return
        }
        if (uriText.isNullOrBlank() || language == null) {
            failBeforeStart("Couldn't start making captions. Please try again.")
            return
        }
        if (!isValidWhisperModel(whisperPath) || !isValidVoskModel(voskPath)) {
            failBeforeStart(
                "The language packs aren't ready. Download them from Language packs and try again.",
            )
            return
        }

        cancelRequested = false
        exportCancelRequested = false
        cancelCleanupJob = null
        currentSourceUri = uriText
        displayName = name
        currentLanguage = language
        lastNotifiedProgress = -1

        VideoCaptionStateStore.update { current ->
            if (current.phase == VideoCaptionPhase.PROCESSING &&
                current.sourceUri == uriText
            ) {
                current.copy(
                    displayName = name,
                    language = language,
                    stages = initialVideoStages(),
                    progressPercent = 0,
                    transcripts = emptyList(),
                    fusion = null,
                    document = null,
                    export = VideoExportState(),
                    cancelling = false,
                    errorMessage = null,
                )
            } else if (current.phase == VideoCaptionPhase.DONE && current.document != null) {
                current
            } else {
                VideoCaptionState(
                    phase = VideoCaptionPhase.PROCESSING,
                    sourceUri = uriText,
                    displayName = name,
                    language = language,
                    progressPercent = 0,
                    stages = initialVideoStages(),
                    export = VideoExportState(),
                )
            }
        }

        val safeUri = uriText
        val safeWhisperPath = whisperPath!!
        val safeVoskPath = voskPath!!
        processingJob = scope.launch {
            try {
                runPipeline(
                    videoUri = Uri.parse(safeUri),
                    language = language,
                    whisperModelPath = safeWhisperPath,
                    voskModelPath = safeVoskPath,
                )
            } catch (_: CancellationException) {
                // Cancellation is completed by the cleanup coroutine.
            } catch (_: Throwable) {
                if (!cancelRequested) {
                    val current = VideoCaptionStateStore.state.value
                    if (current.phase == VideoCaptionPhase.DONE &&
                        current.export.status == VideoExportStatus.RUNNING
                    ) {
                        handleExportOutcome(
                            VideoExportOutcome.Failure(
                                "We couldn't save the captioned video. Your captions are safe; please try again or share the SRT file.",
                            ),
                        )
                    } else {
                        publishFailure(
                            "Something went wrong while making captions. Please try again.",
                        )
                    }
                }
            } finally {
                if (!cancelRequested) {
                    withContext(NonCancellable) {
                        stopForeground(STOP_FOREGROUND_REMOVE)
                        stopSelf()
                    }
                }
            }
        }
    }

    private fun startRetryExport() {
        val state = VideoCaptionStateStore.state.value
        val document = state.document
        val uri = state.sourceUri
        if (state.phase != VideoCaptionPhase.DONE || document == null || uri.isNullOrBlank()) {
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return
        }
        if (exportJob?.isActive == true || processingJob?.isActive == true) {
            return
        }
        currentSourceUri = uri
        displayName = state.displayName.trim().ifBlank { "Video" }
        currentLanguage = state.language

        if (!promoteToForeground(
                SpeechNotifications.videoNotification(
                    context = this,
                    title = "$displayName · Saving video",
                    status = "Starting…",
                    progressPercent = 0,
                ),
            )
        ) {
            val message = "Couldn't start saving the video on this phone. Please try again."
            VideoCaptionStateStore.update { current ->
                if (current.phase == VideoCaptionPhase.DONE && current.document != null) {
                    val stages = current.stages.map { stage ->
                        if (stage.id == VideoStageId.VIDEO_EXPORT) {
                            stage.copy(status = VideoStageStatus.FAILED, message = message)
                        } else {
                            stage
                        }
                    }
                    current.copy(
                        stages = stages,
                        progressPercent = computeOverallProgress(stages),
                        export = current.export.copy(
                            status = VideoExportStatus.FAILED,
                            errorMessage = message,
                        ),
                    )
                } else {
                    current
                }
            }
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return
        }

        cancelRequested = false
        exportCancelRequested = false
        lastNotifiedProgress = -1
        var stateForNotification: VideoCaptionState? = null
        VideoCaptionStateStore.update { current ->
            if (current.phase == VideoCaptionPhase.DONE &&
                current.document != null &&
                current.sourceUri == uri
            ) {
                val stages = current.stages.map { stage ->
                    if (stage.id == VideoStageId.VIDEO_EXPORT) {
                        stage.copy(
                            status = VideoStageStatus.RUNNING,
                            progressPercent = 0,
                            message = "Saving captioned video…",
                        )
                    } else {
                        stage
                    }
                }
                val next = current.copy(
                    stages = stages,
                    progressPercent = computeOverallProgress(stages),
                    export = VideoExportState(
                        status = VideoExportStatus.RUNNING,
                        progressPercent = 0,
                        errorMessage = null,
                    ),
                )
                stateForNotification = next
                next
            } else {
                current
            }
        }
        stateForNotification?.let { notifyExportProgressIfNeeded(it) }

        exportJob = scope.launch {
            try {
                val outcome = awaitExport(document)
                handleExportOutcome(outcome)
            } catch (_: CancellationException) {
                // Service destroyed.
            } catch (_: Throwable) {
                handleExportOutcome(
                    VideoExportOutcome.Failure(
                        "We couldn't save the captioned video. Your captions are safe; please try again or share the SRT file.",
                    ),
                )
            } finally {
                if (!cancelRequested) {
                    withContext(NonCancellable) {
                        stopForeground(STOP_FOREGROUND_REMOVE)
                        stopSelf()
                    }
                }
            }
        }
    }

    private fun promoteToForeground(notification: Notification): Boolean {
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(
                    NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC,
                )
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
            true
        } catch (_: Throwable) {
            false
        }
    }

    private suspend fun runPipeline(
        videoUri: Uri,
        language: CaptionLanguage,
        whisperModelPath: String,
        voskModelPath: String,
    ) {
        var audioFile: File? = null
        val transcripts = mutableListOf<EngineTranscript>()
        try {
            if (cancelRequested) throw CancellationException("cancelled")

            // Stage 1 begins with decoding the audio once into the shared cache.
            updateStage(
                stageId = VideoStageId.PHONE_VOICE,
                status = VideoStageStatus.RUNNING,
                progress = 0,
                message = "Preparing audio from the video…",
            )
            val decoded = try {
                decodeVideoAudioToCache(
                    context = applicationContext,
                    uri = videoUri,
                    shouldCancel = { cancelRequested },
                    onProgress = { percent ->
                        val stageProgress = (percent * 0.2f).roundToInt().coerceIn(0, 20)
                        updateRunningProgress(VideoStageId.PHONE_VOICE, stageProgress)
                    },
                )
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (decodeError: CaptionDecodeException) {
                val message = decodeError.message ?: "We couldn't read the audio from this video."
                updateStage(VideoStageId.PHONE_VOICE, VideoStageStatus.FAILED, 100, message)
                publishFailure(message)
                return
            } catch (_: Throwable) {
                val message =
                    "We couldn't read the audio from this video. Please try another file."
                updateStage(VideoStageId.PHONE_VOICE, VideoStageStatus.FAILED, 100, message)
                publishFailure(message)
                return
            }
            audioFile = decoded.file
            if (cancelRequested) throw CancellationException("cancelled")

            // Stage 1: Phone Voice.
            if (!isPhoneVoiceAvailableForVideo()) {
                val reason = if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
                    "Phone Voice isn't available for videos on this phone."
                } else {
                    "Phone Voice isn't available on this phone."
                }
                updateStage(
                    VideoStageId.PHONE_VOICE,
                    VideoStageStatus.SKIPPED,
                    100,
                    reason,
                )
                transcripts += EngineTranscript(SpeechEngineType.ANDROID_SPEECH)
                updateCollectedTranscripts(transcripts.toList())
            } else {
                runAndRecordEngineStage(
                    stageId = VideoStageId.PHONE_VOICE,
                    engine = SpeechEngineType.ANDROID_SPEECH,
                    language = language,
                    modelPath = null,
                    audioPath = decoded.file.absolutePath,
                    runningMessage = "Listening with Phone Voice…",
                    initialProgress = 20,
                    progressStart = 20,
                    progressEnd = 100,
                    transcripts = transcripts,
                )
            }
            if (cancelRequested) throw CancellationException("cancelled")

            // Stage 2: Studio Accuracy (Whisper).
            if (isPhoneOverheating()) {
                val reason =
                    "Studio Accuracy was skipped because your phone is warm. Let it cool and try again for extra accuracy."
                updateStage(
                    VideoStageId.STUDIO_ACCURACY,
                    VideoStageStatus.SKIPPED,
                    100,
                    reason,
                )
                transcripts += EngineTranscript(SpeechEngineType.WHISPER)
                updateCollectedTranscripts(transcripts.toList())
            } else {
                runAndRecordEngineStage(
                    stageId = VideoStageId.STUDIO_ACCURACY,
                    engine = SpeechEngineType.WHISPER,
                    language = language,
                    modelPath = whisperModelPath,
                    audioPath = decoded.file.absolutePath,
                    runningMessage = "Listening with Studio Accuracy…",
                    initialProgress = 0,
                    progressStart = 0,
                    progressEnd = 100,
                    transcripts = transcripts,
                )
            }
            if (cancelRequested) throw CancellationException("cancelled")

            // Stage 3: Lite Offline (Vosk).
            runAndRecordEngineStage(
                stageId = VideoStageId.LITE_OFFLINE,
                engine = SpeechEngineType.VOSK,
                language = language,
                modelPath = voskModelPath,
                audioPath = decoded.file.absolutePath,
                runningMessage = "Listening with Lite Offline…",
                initialProgress = 0,
                progressStart = 0,
                progressEnd = 100,
                transcripts = transcripts,
            )
            if (cancelRequested) throw CancellationException("cancelled")

            // Stage 4: compare and fuse raw engine results.
            updateStage(
                VideoStageId.TRANSCRIPT_COMPARISON,
                VideoStageStatus.RUNNING,
                0,
                "Comparing the results…",
            )
            val fusion = TranscriptFusion.fuse(transcripts.toList(), language)
            recordFusion(fusion)
            if (cancelRequested) throw CancellationException("cancelled")
            updateStage(VideoStageId.TRANSCRIPT_COMPARISON, VideoStageStatus.DONE, 100, null)

            // Stage 5: prepare readable final captions with uncertainty flags.
            updateStage(
                VideoStageId.FINAL_CAPTIONS,
                VideoStageStatus.RUNNING,
                0,
                "Writing readable captions…",
            )
            val cues = fusion.cues.mapIndexed { index, cue ->
                cue.copy(index = index + 1)
            }
            if (cues.isEmpty()) {
                val message =
                    "No speech in ${language.displayName} was clear enough to caption. " +
                        "Try a clearer video or another language."
                updateStage(VideoStageId.FINAL_CAPTIONS, VideoStageStatus.FAILED, 100, message)
                publishFailure(message, transcripts.toList(), fusion)
                return
            }
            val document = CaptionDocument(
                title = displayName,
                language = language,
                cues = cues,
            )
            updateStage(VideoStageId.FINAL_CAPTIONS, VideoStageStatus.DONE, 100, null)
            if (cancelRequested) throw CancellationException("cancelled")
            if (!publishResult(document, transcripts.toList(), fusion)) return

            // Stage 6: burn captions into the video.
            if (!beginExportState()) return
            val exportOutcome = awaitExport(document)
            handleExportOutcome(exportOutcome)
        } finally {
            withContext(NonCancellable) {
                val activeSession = currentSession
                currentSession = null
                val waiter = currentWaiter
                currentWaiter = null
                if (activeSession != null) {
                    runCatching { activeSession.cancelAndAwaitRelease() }
                }
                waiter?.complete(StageOutcome.Cancelled)
                val file = audioFile
                audioFile = null
                if (file != null) {
                    runCatching { file.delete() }
                }
            }
        }
    }

    private suspend fun runAndRecordEngineStage(
        stageId: VideoStageId,
        engine: SpeechEngineType,
        language: CaptionLanguage,
        modelPath: String?,
        audioPath: String,
        runningMessage: String,
        initialProgress: Int,
        progressStart: Int,
        progressEnd: Int,
        transcripts: MutableList<EngineTranscript>,
    ) {
        if (cancelRequested) throw CancellationException("cancelled")
        updateStage(stageId, VideoStageStatus.RUNNING, initialProgress, runningMessage)
        val outcome = runEngineStage(
            stageId = stageId,
            engine = engine,
            language = language,
            modelPath = modelPath,
            audioPath = audioPath,
            progressStart = progressStart,
            progressEnd = progressEnd,
        )
        when (outcome) {
            is StageOutcome.Completed -> {
                transcripts += outcome.transcript
                updateStage(stageId, VideoStageStatus.DONE, 100, null)
            }

            is StageOutcome.Skipped -> {
                transcripts += outcome.transcript ?: EngineTranscript(engine)
                updateStage(stageId, VideoStageStatus.SKIPPED, 100, outcome.message)
            }

            is StageOutcome.Failed -> {
                transcripts += outcome.transcript ?: EngineTranscript(engine)
                updateStage(stageId, VideoStageStatus.FAILED, 100, outcome.message)
            }

            StageOutcome.Cancelled -> throw CancellationException("cancelled")
        }
        updateCollectedTranscripts(transcripts.toList())
    }

    private suspend fun runEngineStage(
        stageId: VideoStageId,
        engine: SpeechEngineType,
        language: CaptionLanguage,
        modelPath: String?,
        audioPath: String,
        progressStart: Int,
        progressEnd: Int,
    ): StageOutcome {
        if (cancelRequested) return StageOutcome.Cancelled
        val words = mutableListOf<RecognizedWord>()
        val segments = mutableListOf<RecognizedSegment>()
        val textParts = mutableListOf<String>()
        val waiter = CompletableDeferred<StageOutcome>()
        currentWaiter = waiter

        fun buildTranscript(): EngineTranscript = EngineTranscript(
            engine = engine,
            text = textParts.joinToString(" ").trim().ifBlank {
                words.joinToString(" ") { it.word }
            },
            words = words.toList(),
            segments = segments.toList(),
        )

        val listener = object : SpeechSessionListener {
            override fun onProgress(percent: Int) {
                if (waiter.isCompleted) return
                val clamped = percent.coerceIn(0, 100)
                val stageProgress =
                    progressStart + (((progressEnd - progressStart) * clamped) / 100)
                updateRunningProgress(stageId, stageProgress)
            }

            override fun onFinal(result: FinalSpeechResult) {
                if (waiter.isCompleted) return
                if (result.words.isNotEmpty()) words += result.words
                if (result.segments.isNotEmpty()) segments += result.segments
                val text = result.text.trim()
                if (text.isNotEmpty()) {
                    textParts += text
                } else if (result.words.isNotEmpty()) {
                    textParts += result.words.joinToString(" ") { it.word }
                }
            }

            override fun onDone() {
                waiter.complete(StageOutcome.Completed(buildTranscript()))
            }

            override fun onError(message: String) {
                waiter.complete(
                    StageOutcome.Failed(
                        message = message.ifBlank {
                            "This step couldn't finish. Please try again."
                        },
                        transcript = buildTranscript(),
                    ),
                )
            }

            override fun onSkipped(message: String) {
                waiter.complete(
                    StageOutcome.Skipped(
                        message = message.ifBlank { "This step was skipped." },
                        transcript = buildTranscript(),
                    ),
                )
            }
        }

        val client = SpeechEngineClient.getInstance(applicationContext)
        val newSession = withContext(NonCancellable) {
            try {
                client.startSession(
                    engine = engine,
                    language = language,
                    modelPath = modelPath,
                    mode = SpeechMode.FILE,
                    listener = listener,
                    audioPath = audioPath,
                )
            } catch (_: CancellationException) {
                null
            } catch (_: Throwable) {
                null
            }
        }
        if (newSession == null) {
            if (currentWaiter === waiter) currentWaiter = null
            if (waiter.isCompleted) return waiter.await()
            return StageOutcome.Failed(
                message = "This step couldn't start. Please try again.",
                transcript = buildTranscript(),
            )
        }
        currentSession = newSession
        if (cancelRequested) {
            withContext(NonCancellable) {
                runCatching { newSession.cancelAndAwaitRelease() }
            }
            if (currentSession === newSession) currentSession = null
            if (currentWaiter === waiter) currentWaiter = null
            return StageOutcome.Cancelled
        }
        val outcome = try {
            waiter.await()
        } catch (cancelled: CancellationException) {
            withContext(NonCancellable) {
                runCatching { newSession.cancelAndAwaitRelease() }
            }
            if (currentSession === newSession) currentSession = null
            if (currentWaiter === waiter) currentWaiter = null
            throw cancelled
        }
        if (outcome !is StageOutcome.Cancelled) {
            if (currentSession === newSession) currentSession = null
        }
        if (currentWaiter === waiter) currentWaiter = null
        return outcome
    }

    private fun updateStage(
        stageId: VideoStageId,
        status: VideoStageStatus,
        progress: Int,
        message: String?,
    ) {
        var updated: VideoCaptionState? = null
        VideoCaptionStateStore.update { current ->
            if (current.phase != VideoCaptionPhase.PROCESSING ||
                current.sourceUri != currentSourceUri
            ) {
                return@update current
            }
            val stages = current.stages.map { stage ->
                if (stage.id == stageId) {
                    stage.copy(
                        status = status,
                        progressPercent = progress.coerceIn(0, 100),
                        message = message,
                    )
                } else {
                    stage
                }
            }
            val next = current.copy(
                stages = stages,
                progressPercent = computeOverallProgress(stages),
            )
            updated = next
            next
        }
        updated?.let { notifyProcessingProgressIfNeeded(it) }
    }

    private fun updateRunningProgress(stageId: VideoStageId, progress: Int) {
        var updated: VideoCaptionState? = null
        VideoCaptionStateStore.update { current ->
            if (current.phase != VideoCaptionPhase.PROCESSING ||
                current.sourceUri != currentSourceUri
            ) {
                return@update current
            }
            val stages = current.stages.map { stage ->
                if (stage.id == stageId && stage.status == VideoStageStatus.RUNNING) {
                    stage.copy(progressPercent = progress.coerceIn(0, 100))
                } else {
                    stage
                }
            }
            val next = current.copy(
                stages = stages,
                progressPercent = computeOverallProgress(stages),
            )
            updated = next
            next
        }
        updated?.let { notifyProcessingProgressIfNeeded(it) }
    }

    private fun updateCollectedTranscripts(transcripts: List<EngineTranscript>) {
        VideoCaptionStateStore.update { current ->
            if (current.phase == VideoCaptionPhase.PROCESSING &&
                current.sourceUri == currentSourceUri
            ) {
                current.copy(transcripts = transcripts)
            } else {
                current
            }
        }
    }

    private fun recordFusion(fusion: FusionResult) {
        VideoCaptionStateStore.update { current ->
            if (current.phase == VideoCaptionPhase.PROCESSING &&
                current.sourceUri == currentSourceUri
            ) {
                current.copy(fusion = fusion)
            } else {
                current
            }
        }
    }

    private fun publishResult(
        document: CaptionDocument,
        transcripts: List<EngineTranscript>,
        fusion: FusionResult,
    ): Boolean {
        var published = false
        VideoCaptionStateStore.update { current ->
            if (current.phase != VideoCaptionPhase.PROCESSING ||
                current.sourceUri != currentSourceUri
            ) {
                return@update current
            }
            val stages = current.stages.map { stage ->
                if (stage.id == VideoStageId.VIDEO_EXPORT) {
                    stage.copy(
                        status = VideoStageStatus.PENDING,
                        progressPercent = 0,
                        message = null,
                    )
                } else {
                    stage
                }
            }
            val next = current.copy(
                phase = VideoCaptionPhase.DONE,
                stages = stages,
                transcripts = transcripts,
                fusion = fusion,
                document = document,
                export = VideoExportState(),
                progressPercent = computeOverallProgress(stages),
                cancelling = false,
                errorMessage = null,
            )
            published = true
            next
        }
        return published
    }

    private fun publishFailure(
        message: String,
        transcripts: List<EngineTranscript>? = null,
        fusion: FusionResult? = null,
    ) {
        if (cancelRequested) return
        VideoCaptionStateStore.update { current ->
            if (current.phase != VideoCaptionPhase.PROCESSING ||
                current.sourceUri != currentSourceUri
            ) {
                current
            } else {
                current.copy(
                    phase = VideoCaptionPhase.FAILED,
                    transcripts = transcripts ?: current.transcripts,
                    fusion = fusion ?: current.fusion,
                    export = VideoExportState(),
                    cancelling = false,
                    errorMessage = message,
                )
            }
        }
    }

    private fun beginExportState(): Boolean {
        var started = false
        var stateForNotification: VideoCaptionState? = null
        VideoCaptionStateStore.update { current ->
            if (current.phase != VideoCaptionPhase.DONE ||
                current.sourceUri != currentSourceUri ||
                current.document == null
            ) {
                return@update current
            }
            val stages = current.stages.map { stage ->
                if (stage.id == VideoStageId.VIDEO_EXPORT) {
                    stage.copy(
                        status = VideoStageStatus.RUNNING,
                        progressPercent = 0,
                        message = "Saving captioned video…",
                    )
                } else {
                    stage
                }
            }
            val next = current.copy(
                stages = stages,
                progressPercent = computeOverallProgress(stages),
                export = VideoExportState(
                    status = VideoExportStatus.RUNNING,
                    progressPercent = 0,
                    errorMessage = null,
                ),
            )
            started = true
            stateForNotification = next
            next
        }
        lastNotifiedProgress = -1
        stateForNotification?.let { notifyExportProgressIfNeeded(it) }
        return started
    }

    private suspend fun awaitExport(document: CaptionDocument): VideoExportOutcome {
        if (cancelRequested || exportCancelRequested) return VideoExportOutcome.Cancelled
        val uri = currentSourceUri
            ?: return VideoExportOutcome.Failure(
                "We couldn't read this video anymore. Please pick it again.",
            )
        return suspendCancellableCoroutine { continuation ->
            val exporter = CaptionVideoExporter(
                appContext = applicationContext,
                sourceUri = Uri.parse(uri),
                document = document,
                onProgress = { percent -> updateExportProgress(percent) },
                onOutcome = { outcome ->
                    activeExporter = null
                    if (continuation.isActive) continuation.resume(outcome)
                },
            )
            activeExporter = exporter
            if (exportCancelRequested) {
                exporter.cancel()
            }
            continuation.invokeOnCancellation {
                if (activeExporter === exporter) activeExporter = null
                exporter.cancel()
            }
            exporter.start()
        }
    }

    private fun updateExportProgress(percent: Int) {
        val clamped = percent.coerceIn(0, 100)
        var stateForNotification: VideoCaptionState? = null
        VideoCaptionStateStore.update { current ->
            if (current.phase != VideoCaptionPhase.DONE ||
                current.sourceUri != currentSourceUri ||
                current.document == null ||
                current.export.status != VideoExportStatus.RUNNING
            ) {
                return@update current
            }
            val stages = current.stages.map { stage ->
                if (stage.id == VideoStageId.VIDEO_EXPORT &&
                    (stage.status == VideoStageStatus.PENDING ||
                        stage.status == VideoStageStatus.RUNNING)
                ) {
                    stage.copy(
                        status = VideoStageStatus.RUNNING,
                        progressPercent = clamped,
                    )
                } else {
                    stage
                }
            }
            val next = current.copy(
                stages = stages,
                progressPercent = computeOverallProgress(stages),
                export = current.export.copy(
                    status = VideoExportStatus.RUNNING,
                    progressPercent = clamped,
                    errorMessage = null,
                ),
            )
            stateForNotification = next
            next
        }
        stateForNotification?.let { notifyExportProgressIfNeeded(it) }
    }

    private fun handleExportOutcome(outcome: VideoExportOutcome) {
        when (outcome) {
            is VideoExportOutcome.Success -> {
                updateExportTerminal(
                    status = VideoExportStatus.DONE,
                    outputPath = outcome.outputFile.absolutePath,
                    errorMessage = null,
                    stageStatus = VideoStageStatus.DONE,
                    stageMessage = null,
                    forceProgress = 100,
                )
            }

            is VideoExportOutcome.Failure -> {
                updateExportTerminal(
                    status = VideoExportStatus.FAILED,
                    outputPath = null,
                    errorMessage = outcome.message,
                    stageStatus = VideoStageStatus.FAILED,
                    stageMessage = outcome.message,
                    forceProgress = null,
                )
            }

            VideoExportOutcome.Cancelled -> {
                updateExportTerminal(
                    status = VideoExportStatus.FAILED,
                    outputPath = null,
                    errorMessage = "Saving the captioned video was stopped. You can try again.",
                    stageStatus = VideoStageStatus.SKIPPED,
                    stageMessage = "Saving was stopped.",
                    forceProgress = null,
                )
            }
        }
    }

    private fun updateExportTerminal(
        status: VideoExportStatus,
        outputPath: String?,
        errorMessage: String?,
        stageStatus: VideoStageStatus,
        stageMessage: String?,
        forceProgress: Int?,
    ) {
        VideoCaptionStateStore.update { current ->
            if (current.phase != VideoCaptionPhase.DONE ||
                current.sourceUri != currentSourceUri ||
                current.document == null
            ) {
                return@update current
            }
            val stages = current.stages.map { stage ->
                if (stage.id == VideoStageId.VIDEO_EXPORT) {
                    stage.copy(
                        status = stageStatus,
                        progressPercent = if (forceProgress != null) {
                            forceProgress
                        } else {
                            stage.progressPercent
                        },
                        message = stageMessage,
                    )
                } else {
                    stage
                }
            }
            val export = current.export.copy(
                status = status,
                progressPercent = if (forceProgress != null) {
                    forceProgress
                } else {
                    current.export.progressPercent
                },
                outputPath = if (status == VideoExportStatus.DONE) outputPath else null,
                errorMessage = if (status == VideoExportStatus.FAILED) errorMessage else null,
                mimeType = current.export.mimeType ?: "video/mp4",
            )
            current.copy(
                stages = stages,
                progressPercent = computeOverallProgress(stages),
                export = export,
            )
        }
    }

    private fun requestCancelProcessing() {
        if (cancelCleanupJob?.isActive == true) return
        cancelRequested = true
        VideoCaptionStateStore.update { current ->
            if (current.phase == VideoCaptionPhase.PROCESSING) {
                current.copy(cancelling = true)
            } else {
                current
            }
        }
        currentWaiter?.complete(StageOutcome.Cancelled)
        val job = processingJob
        cancelCleanupJob = scope.launch {
            runCatching { job?.join() }
            withContext(NonCancellable) {
                VideoAudioCache.sweep(applicationContext)
            }
            VideoCaptionStateStore.update { current ->
                if (current.phase == VideoCaptionPhase.PROCESSING) {
                    VideoCaptionState()
                } else {
                    current
                }
            }
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
    }

    private fun requestCancelExport() {
        val state = VideoCaptionStateStore.state.value
        if (state.phase != VideoCaptionPhase.DONE) return
        if (state.export.status != VideoExportStatus.RUNNING &&
            state.export.status != VideoExportStatus.NOT_STARTED
        ) {
            return
        }
        exportCancelRequested = true
        val exporter = activeExporter
        if (exporter != null) {
            exporter.cancel()
            return
        }
        val jobActive = processingJob?.isActive == true || exportJob?.isActive == true
        if (!jobActive) {
            handleExportOutcome(VideoExportOutcome.Cancelled)
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
    }

    private fun failBeforeStart(message: String) {
        VideoCaptionStateStore.update { current ->
            when (current.phase) {
                VideoCaptionPhase.PROCESSING -> current.copy(
                    phase = VideoCaptionPhase.FAILED,
                    errorMessage = message,
                    cancelling = false,
                )

                VideoCaptionPhase.IDLE -> VideoCaptionState(
                    phase = VideoCaptionPhase.FAILED,
                    errorMessage = message,
                    stages = initialVideoStages(),
                )

                else -> current
            }
        }
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun notifyProcessingProgressIfNeeded(state: VideoCaptionState) {
        if (state.phase != VideoCaptionPhase.PROCESSING) return
        val percent = state.progressPercent.coerceIn(0, 100)
        if (percent == lastNotifiedProgress) return
        lastNotifiedProgress = percent
        notifyVideo(
            title = "$displayName · Making captions",
            status = "Making captions… $percent%",
            progressPercent = percent,
        )
    }

    private fun notifyExportProgressIfNeeded(state: VideoCaptionState) {
        if (state.phase != VideoCaptionPhase.DONE ||
            state.export.status != VideoExportStatus.RUNNING
        ) {
            return
        }
        val percent = state.export.progressPercent.coerceIn(0, 100)
        if (percent == lastNotifiedProgress) return
        lastNotifiedProgress = percent
        notifyVideo(
            title = "$displayName · Saving video",
            status = "Saving captioned video… $percent%",
            progressPercent = percent,
        )
    }

    private fun notifyVideo(title: String, status: String, progressPercent: Int) {
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
            ?: return
        runCatching {
            manager.notify(
                NOTIFICATION_ID,
                SpeechNotifications.videoNotification(
                    context = this,
                    title = title,
                    status = status,
                    progressPercent = progressPercent,
                ),
            )
        }
    }

    private fun isPhoneVoiceAvailableForVideo(): Boolean =
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            SystemSpeechSupport.isBuiltInAvailable(applicationContext)

    private fun isPhoneOverheating(): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return false
        val powerManager = getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return false
        return powerManager.currentThermalStatus >= PowerManager.THERMAL_STATUS_SEVERE
    }

    private fun isValidWhisperModel(path: String?): Boolean {
        if (path.isNullOrBlank()) return false
        val file = File(path)
        return file.isFile && file.length() > 0L
    }

    private fun isValidVoskModel(path: String?): Boolean {
        if (path.isNullOrBlank()) return false
        val dir = File(path)
        return dir.isDirectory &&
            File(dir, "am/final.mdl").isFile &&
            File(dir, "conf").isDirectory
    }

    override fun onDestroy() {
        cancelRequested = true
        exportCancelRequested = true
        currentWaiter?.complete(StageOutcome.Cancelled)
        val exporter = activeExporter
        activeExporter = null
        if (exporter != null) {
            runCatching { exporter.cancel() }
        }
        processingJob = null
        exportJob = null
        cancelCleanupJob = null
        scope.cancel()
        stopForeground(STOP_FOREGROUND_REMOVE)
        VideoCaptionStateStore.update { state ->
            if (state.phase == VideoCaptionPhase.PROCESSING) VideoCaptionState() else state
        }
        super.onDestroy()
    }

    private sealed interface StageOutcome {
        val transcript: EngineTranscript?

        data class Completed(
            override val transcript: EngineTranscript,
        ) : StageOutcome

        data class Failed(
            val message: String,
            override val transcript: EngineTranscript?,
        ) : StageOutcome

        data class Skipped(
            val message: String,
            override val transcript: EngineTranscript?,
        ) : StageOutcome

        data object Cancelled : StageOutcome {
            override val transcript: EngineTranscript? = null
        }
    }

    companion object {
        const val ACTION_START = "com.captionstudio.speech.action.START_VIDEO"
        const val ACTION_CANCEL = "com.captionstudio.speech.action.CANCEL_VIDEO"
        const val ACTION_CANCEL_EXPORT = "com.captionstudio.speech.action.CANCEL_VIDEO_EXPORT"
        const val ACTION_RETRY_EXPORT = "com.captionstudio.speech.action.RETRY_VIDEO_EXPORT"
        const val EXTRA_VIDEO_URI = "video_uri"
        const val EXTRA_DISPLAY_NAME = "display_name"
        const val EXTRA_LANGUAGE = "language"
        const val EXTRA_WHISPER_MODEL_PATH = "whisper_model_path"
        const val EXTRA_VOSK_MODEL_PATH = "vosk_model_path"
        private const val NOTIFICATION_ID = 4202
    }
}
