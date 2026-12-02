package io.noetone.radio

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.BatteryManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.os.SystemClock
import android.text.format.DateUtils
import android.util.Log
import io.noetone.radio.data.GenerationJob
import io.noetone.radio.data.KOKORO_ENGINE
import io.noetone.radio.openrouter.OpenRouterSpeechEngine
import io.noetone.radio.speech.KokoroSpeechEngine
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

class GenerationService : Service() {
    private val radio get() = application as RadioApplication
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var work: Job? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_PAUSE) {
            work?.cancel()
            if (work == null) stopSelf()
            return START_NOT_STICKY
        }
        val episodeId = intent?.getStringExtra(EPISODE) ?: return START_NOT_STICKY.also { stopSelf() }
        val cloudRecipe = intent.getStringExtra(CLOUD_RECIPE)
        val cloud = cloudRecipe != null
        val retry = intent.getBooleanExtra(RETRY, false)
        if (work != null) return START_NOT_STICKY

        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL, runtimeString(R.string.audio_generation_channel), NotificationManager.IMPORTANCE_LOW)
        )
        val foregroundType = when {
            Build.VERSION.SDK_INT >= 35 -> ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROCESSING
            Build.VERSION.SDK_INT == 34 -> ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            else -> 0
        }
        try {
            startForeground(NOTIFICATION, notification(0, cloud), foregroundType)
        } catch (error: RuntimeException) {
            Log.w(TAG, "Offline generation could not start: ${error.javaClass.simpleName}")
            radio.generation.value = GenerationState(
                message = runtimeString(R.string.generation_start_blocked)
            )
            stopSelf()
            return START_NOT_STICKY
        }
        radio.generation.value = GenerationState(episodeId, progressMessage = runtimeString(R.string.generation_next_segment))
        work = scope.launch {
            var message: String? = null
            try {
                radio.recoverQueueOnce()
                radio.generationLock.withLock {
                    withContext(Dispatchers.IO) { generate(episodeId, cloudRecipe, retry) }
                }
            } catch (cancelled: CancellationException) {
                message = runtimeString(R.string.generation_paused)
                throw cancelled
            } catch (error: Exception) {
                Log.w(TAG, "Generation stopped: ${error.javaClass.simpleName}")
                message = error.localizedMessage ?: runtimeString(R.string.generation_interrupted)
            } finally {
                radio.generation.value = GenerationState(message = message)
                stopSelf()
            }
        }
        return START_NOT_STICKY
    }

    private suspend fun generate(episodeId: String, cloudRecipe: String?, retry: Boolean) {
        val authorization = cloudRecipe?.let { radio.openRouter.authorization(it) }
        val cloud = authorization != null
        if (authorization == null) {
            check(radio.models.isInstalled) { runtimeString(R.string.generation_requires_model) }
        }
        val repo = radio.repository
        val engineKey = authorization?.recipeKey ?: KOKORO_ENGINE
        val remote = if (authorization != null) OpenRouterSpeechEngine(this) else null
        val extension = authorization?.extension ?: "m4a"
        repo.prepareSpeech(episodeId, engineKey)
        if (retry) repo.retryFailed(episodeId, engineKey)
        val directory = File(filesDir, "audio").apply { mkdirs() }
        val power = getSystemService(PowerManager::class.java)
        val battery = getSystemService(BatteryManager::class.java)
        val notifications = getSystemService(NotificationManager::class.java)
        var finished = 0
        fun showProgress(message: String) {
            radio.generation.value = GenerationState(episodeId, progressMessage = message)
            notifications.notify(NOTIFICATION, notification(finished, cloud, message))
        }
        KokoroSpeechEngine(radio.models).use { engine ->
            while (true) {
                currentCoroutineContext().ensureActive()
                check(power.currentThermalStatus < PowerManager.THERMAL_STATUS_SEVERE) {
                    runtimeString(R.string.generation_device_hot)
                }
                val charge = battery.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
                check(battery.isCharging || charge !in 0..10) {
                    runtimeString(R.string.generation_charger_needed)
                }
                check(directory.usableSpace >= 32L * 1024 * 1024) { runtimeString(R.string.generation_storage_low) }
                val job = repo.claimNext(episodeId, engineKey) ?: break
                val temp = File(directory, "${job.attempt}.partial.$extension")
                val asset = File(directory, "${job.attempt}.$extension")
                val wakeLock = power.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "PersonalRadio:Generation").apply {
                    setReferenceCounted(false)
                }
                var published = false
                try {
                    wakeLock.acquire(WAKE_LOCK_TIMEOUT_MS)
                    val duration = if (authorization != null && remote != null) {
                        val role = if (job.host) KokoroSpeechEngine.HOST_VOICE_ID else KokoroSpeechEngine.DEFAULT_VOICE_ID
                        remote.synthesize(authorization, job.text, role, job.speed, temp)
                    } else {
                        synthesizeKokoro(engine, job, temp, wakeLock, ::showProgress)
                    }
                    currentCoroutineContext().ensureActive()
                    check(duration > 0 && temp.length() > 0) { runtimeString(R.string.generation_empty_audio) }
                    check(temp.renameTo(asset)) { runtimeString(R.string.generation_save_failed) }
                    withContext(NonCancellable) {
                        published = repo.complete(job, asset.absolutePath, duration)
                    }
                    if (published) {
                        finished++
                        showProgress(runtimeString(R.string.generation_next_segment))
                    }
                } catch (cancelled: CancellationException) {
                    withContext(NonCancellable) {
                        if (authorization == null) repo.release(job)
                        else repo.fail(job, runtimeString(R.string.generation_cloud_outcome_unknown))
                    }
                    throw cancelled
                } catch (error: Exception) {
                    repo.fail(job, error.localizedMessage ?: runtimeString(R.string.generation_failed))
                    throw error
                } finally {
                    if (wakeLock.isHeld) wakeLock.release()
                    temp.delete()
                    if (!published) asset.delete()
                }
            }
        }
    }

    private suspend fun synthesizeKokoro(
        engine: KokoroSpeechEngine,
        job: GenerationJob,
        destination: File,
        wakeLock: PowerManager.WakeLock,
        showProgress: (String) -> Unit,
    ): Long {
        val startedAt = SystemClock.elapsedRealtime()
        var nextWakeRenewal = startedAt + WAKE_LOCK_RENEWAL_MS
        var nextAudioUpdate = 0L
        val duration = engine.synthesize(job.text, job.voiceId, destination, job.speed, job.pauseAfterMs) { progress ->
            val now = SystemClock.elapsedRealtime()
            if (now >= nextWakeRenewal) {
                wakeLock.acquire(WAKE_LOCK_TIMEOUT_MS)
                nextWakeRenewal = now + WAKE_LOCK_RENEWAL_MS
            }
            when (progress) {
                KokoroSpeechEngine.Progress.LoadingModel -> showProgress(runtimeString(R.string.generation_loading_model))
                KokoroSpeechEngine.Progress.Synthesizing -> {
                    Log.d(TAG, "Kokoro stream starting after ${now - startedAt}ms")
                    showProgress(runtimeString(R.string.generation_synthesizing))
                }
                is KokoroSpeechEngine.Progress.RenderedAudio -> if (now >= nextAudioUpdate) {
                    if (nextAudioUpdate == 0L) Log.d(TAG, "Kokoro emitted its first chunk after ${now - startedAt}ms")
                    val audioTime = DateUtils.formatElapsedTime(progress.durationMs / 1000)
                    showProgress(runtimeString(R.string.generation_rendered_audio, audioTime))
                    nextAudioUpdate = now + AUDIO_UPDATE_INTERVAL_MS
                }
                KokoroSpeechEngine.Progress.Encoding -> {
                    Log.d(TAG, "Kokoro encoding starting after ${now - startedAt}ms")
                    showProgress(runtimeString(R.string.generation_saving_audio))
                }
            }
        }
        Log.d(TAG, "Kokoro produced ${duration}ms of audio in ${SystemClock.elapsedRealtime() - startedAt}ms")
        return duration
    }

    private fun notification(finished: Int, cloud: Boolean, progress: String? = null): Notification {
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE
        )
        val pause = PendingIntent.getService(
            this, 1, Intent(this, GenerationService::class.java).setAction(ACTION_PAUSE),
            PendingIntent.FLAG_IMMUTABLE
        )
        return Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_generation)
            .setContentTitle(if (cloud) runtimeString(R.string.generation_openrouter_notification) else runtimeString(R.string.generation_kokoro_notification))
            .setContentText(progress ?: runtimeString(R.string.generation_next_segment))
            .apply {
                if (finished > 0) setSubText(runtimeString(R.string.generation_completed_count, finished))
            }
            .setContentIntent(open)
            .setOnlyAlertOnce(true)
            .setOngoing(true)
            .addAction(Notification.Action.Builder(null, runtimeString(R.string.generation_pause_action), pause).build())
            .build()
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        work?.cancel()
        stopSelf()
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        private const val ACTION_PAUSE = "io.noetone.radio.PAUSE_GENERATION"
        private const val EPISODE = "episode"
        private const val CLOUD_RECIPE = "cloud_recipe"
        private const val RETRY = "retry"
        private const val CHANNEL = "generation"
        private const val NOTIFICATION = 11
        private const val TAG = "PersonalRadio"
        private const val WAKE_LOCK_TIMEOUT_MS = 600_000L
        private const val WAKE_LOCK_RENEWAL_MS = 60_000L
        private const val AUDIO_UPDATE_INTERVAL_MS = 1_000L

        fun start(context: Context, episodeId: String, cloudRecipe: String? = null, retry: Boolean = false) {
            context.startForegroundService(Intent(context, GenerationService::class.java)
                .putExtra(EPISODE, episodeId).putExtra(CLOUD_RECIPE, cloudRecipe).putExtra(RETRY, retry))
        }

        fun pause(context: Context) {
            context.startService(Intent(context, GenerationService::class.java).setAction(ACTION_PAUSE))
        }
    }
}
