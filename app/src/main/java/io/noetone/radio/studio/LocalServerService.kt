package io.noetone.radio.studio

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.IBinder
import io.noetone.radio.MainActivity
import io.noetone.radio.R
import io.noetone.radio.RadioApplication
import io.noetone.radio.runtimeString
import java.io.IOException
import java.net.Inet4Address
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class LocalServerService : Service() {
    private val app get() = application as RadioApplication
    private val life = SupervisorJob()
    private val scope = CoroutineScope(life + Dispatchers.Main.immediate)
    private val connectivity by lazy { getSystemService(ConnectivityManager::class.java) }
    private var server: StudioHttpServer? = null
    private var networkCallback: ConnectivityManager.NetworkCallback? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action != ACTION_START) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (server != null || state.value.starting) return START_NOT_STICKY
        try {
            startForeground(NOTIFICATION_ID, notification(runtimeString(R.string.studio_connection_preparing)),
                ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE)
        } catch (_: RuntimeException) {
            mutableState.value = StudioState(message = runtimeString(R.string.studio_start_activity_required))
            stopSelf()
            return START_NOT_STICKY
        }
        mutableState.value = StudioState(starting = true)
        scope.launch {
            try {
                val lan = selectedLan() ?: error(runtimeString(R.string.studio_wifi_required))
                app.recoverQueueOnce()
                watchNetwork(lan)
                val instance = StudioHttpServer(app, lan.address, STUDIO_PORT)
                server = instance
                withContext(Dispatchers.IO) { instance.start() }
                mutableState.value = StudioState(instance.address, instance.pairingCode)
                getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, notification(instance.address))
                while (isActive) {
                    delay(5_000)
                    instance.expireLeases()
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                val message = if (error is IOException) {
                    runtimeString(R.string.studio_start_lan_failed)
                } else error.localizedMessage ?: runtimeString(R.string.studio_unavailable)
                mutableState.value = StudioState(message = message)
                stopSelf()
            }
        }
        return START_NOT_STICKY
    }

    private data class Lan(val network: Network, val address: String)

    @Suppress("DEPRECATION") // Inspect Wi-Fi even if Android selected mobile data as its default route.
    private fun selectedLan(): Lan? {
        for (network in connectivity.allNetworks) {
            val caps = connectivity.getNetworkCapabilities(network) ?: continue
            if (!caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) &&
                !caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)) continue
            val address = connectivity.getLinkProperties(network)?.linkAddresses.orEmpty()
                .map { it.address }.filterIsInstance<Inet4Address>()
                .firstOrNull { !it.isLoopbackAddress && !it.isLinkLocalAddress }?.hostAddress ?: continue
            return Lan(network, address)
        }
        return null
    }

    private fun watchNetwork(lan: Lan) {
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onLost(network: Network) {
                if (network == lan.network) networkChanged()
            }

            override fun onLinkPropertiesChanged(network: Network, properties: LinkProperties) {
                if (network == lan.network && properties.linkAddresses.none { it.address.hostAddress == lan.address }) {
                    networkChanged()
                }
            }
        }
        connectivity.registerNetworkCallback(
            NetworkRequest.Builder().addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
                .addTransportType(NetworkCapabilities.TRANSPORT_ETHERNET).build(), callback,
        )
        networkCallback = callback
    }

    private fun networkChanged() {
        scope.launch {
            mutableState.value = StudioState(message = runtimeString(R.string.studio_network_changed))
            stopSelf()
        }
    }

    private fun notification(message: String): Notification {
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL_ID, runtimeString(R.string.studio_channel), NotificationManager.IMPORTANCE_LOW)
        )
        val open = PendingIntent.getActivity(this, 20, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val stop = PendingIntent.getService(this, 21, Intent(this, LocalServerService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE)
        return Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_generation)
            .setContentTitle("Personal Radio Studio")
            .setContentText(message)
            .setContentIntent(open)
            .setOnlyAlertOnce(true)
            .setOngoing(true)
            .addAction(Notification.Action.Builder(null, runtimeString(R.string.studio_stop_action), stop).build())
            .build()
    }

    override fun onDestroy() {
        networkCallback?.let { connectivity.unregisterNetworkCallback(it) }
        scope.cancel()
        server?.let { instance ->
            instance.cancelRequests()
            // Socket and lease teardown may block. Do it off the main thread even after service cancellation.
            CoroutineScope(Dispatchers.IO + NonCancellable).launch { instance.shutdown() }
        }
        server = null
        if (state.value.address != null || state.value.starting) mutableState.value = StudioState()
        super.onDestroy()
    }

    companion object {
        private const val ACTION_START = "io.noetone.radio.studio.START"
        private const val ACTION_STOP = "io.noetone.radio.studio.STOP"
        private const val CHANNEL_ID = "studio"
        private const val NOTIFICATION_ID = 12
        private const val STUDIO_PORT = 8765
        private val mutableState = MutableStateFlow(StudioState())
        val state = mutableState.asStateFlow()

        fun start(context: Context) {
            context.startForegroundService(Intent(context, LocalServerService::class.java).setAction(ACTION_START))
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, LocalServerService::class.java))
        }
    }
}

data class StudioState(
    val address: String? = null,
    val code: String? = null,
    val message: String? = null,
    val starting: Boolean = false,
)
