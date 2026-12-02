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
import android.util.Log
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
        if (work != null) return START_NOT_STICKY

        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL, "Generazione audio", NotificationManager.IMPORTANCE_LOW)
        )
        val foregroundType = when {
            Build.VERSION.SDK_INT >= 35 -> ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROCESSING
            Build.VERSION.SDK_INT == 34 -> ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            else -> 0
        }
        try {
            startForeground(NOTIFICATION, notification(0), foregroundType)
        } catch (error: RuntimeException) {
            Log.w(TAG, "Offline generation could not start: ${error.javaClass.simpleName}")
            radio.generation.value = GenerationState(
                message = "Android ha sospeso l’avvio della generazione. Riprova con l’app aperta."
            )
            stopSelf()
            return START_NOT_STICKY
        }
        radio.generation.value = GenerationState(episodeId)
        work = scope.launch {
            var message: String? = null
            try {
                radio.generationLock.withLock {
                    withContext(Dispatchers.IO) { generate(episodeId) }
                }
            } catch (cancelled: CancellationException) {
                message = "Generazione in pausa. Puoi riprendere dalla libreria."
                throw cancelled
            } catch (error: Exception) {
                Log.w(TAG, "Offline generation stopped: ${error.javaClass.simpleName}")
                message = error.localizedMessage ?: "La generazione si è interrotta."
            } finally {
                radio.generation.value = GenerationState(message = message)
                stopSelf()
            }
        }
        return START_NOT_STICKY
    }

    private suspend fun generate(episodeId: String) {
        check(radio.models.isInstalled) { "Installa il modello Kokoro nelle impostazioni audio." }
        val repo = radio.repository
        repo.recoverInterrupted()
        repo.pruneInterruptedAudio()
        val directory = File(filesDir, "audio").apply { mkdirs() }
        val power = getSystemService(PowerManager::class.java)
        val battery = getSystemService(BatteryManager::class.java)
        var finished = 0
        KokoroSpeechEngine(radio.models).use { engine ->
            while (true) {
                currentCoroutineContext().ensureActive()
                check(power.currentThermalStatus < PowerManager.THERMAL_STATUS_SEVERE) {
                    "Generazione sospesa per temperatura elevata. Riprova a telefono freddo."
                }
                val charge = battery.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
                check(battery.isCharging || charge !in 0..10) {
                    "Generazione sospesa. Collega il caricatore per riprendere."
                }
                check(directory.usableSpace >= 32L * 1024 * 1024) { "Spazio insufficiente per la generazione audio." }
                val job = repo.claimNext(episodeId) ?: break
                val temp = File(directory, "${job.attempt}.partial.m4a")
                val asset = File(directory, "${job.attempt}.m4a")
                val wakeLock = power.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "PersonalRadio:Generation")
                var published = false
                try {
                    wakeLock.acquire(600_000L)
                    val duration = engine.synthesize(job.text, job.voiceId, temp, job.speed, job.pauseAfterMs)
                    currentCoroutineContext().ensureActive()
                    check(duration > 0 && temp.length() > 0) { "Il motore ha restituito audio vuoto." }
                    check(temp.renameTo(asset)) { "Impossibile salvare il file audio." }
                    withContext(NonCancellable) {
                        published = repo.complete(job, asset.absolutePath, duration)
                    }
                    if (published) {
                        finished++
                        getSystemService(NotificationManager::class.java).notify(NOTIFICATION, notification(finished))
                    }
                } catch (cancelled: CancellationException) {
                    withContext(NonCancellable) { repo.release(job) }
                    throw cancelled
                } catch (error: Exception) {
                    repo.fail(job, error.localizedMessage ?: "Sintesi non riuscita")
                    throw error
                } finally {
                    if (wakeLock.isHeld) wakeLock.release()
                    temp.delete()
                    if (!published) asset.delete()
                }
            }
        }
    }

    private fun notification(finished: Int): Notification {
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE
        )
        val pause = PendingIntent.getService(
            this, 1, Intent(this, GenerationService::class.java).setAction(ACTION_PAUSE),
            PendingIntent.FLAG_IMMUTABLE
        )
        return Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_generation)
            .setContentTitle("Kokoro sta preparando l'audio")
            .setContentText(if (finished == 0) "Preparazione del prossimo segmento" else "Segmenti completati in questa sessione · $finished")
            .setContentIntent(open)
            .setOnlyAlertOnce(true)
            .setOngoing(true)
            .addAction(Notification.Action.Builder(null, "Pausa", pause).build())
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
        private const val CHANNEL = "generation"
        private const val NOTIFICATION = 11
        private const val TAG = "PersonalRadio"

        fun start(context: Context, episodeId: String) {
            context.startForegroundService(Intent(context, GenerationService::class.java).putExtra(EPISODE, episodeId))
        }

        fun pause(context: Context) {
            context.startService(Intent(context, GenerationService::class.java).setAction(ACTION_PAUSE))
        }
    }
}
