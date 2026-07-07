package io.locshare.location

import android.app.*
import android.content.Intent
import android.location.Location
import android.os.Build
import android.os.IBinder
import android.os.Looper
import android.util.Log
import androidx.core.app.NotificationCompat
import com.google.android.gms.location.*
import io.locshare.MainActivity
import io.locshare.network.RelayClient

/**
 * Foreground service that tracks GPS location and sends it via the relay.
 */
class LocationService : Service() {

    private lateinit var fusedClient: FusedLocationProviderClient
    private lateinit var locationCallback: LocationCallback
    private var relay: RelayClient? = null

    companion object {
        const val EXTRA_CHANNEL = "channel"
        const val EXTRA_SESSION_KEY = "session_key"
        const val EXTRA_RELAY_URL = "relay_url"
        const val ACTION_START = "START"
        const val ACTION_STOP = "STOP"
        private const val CHANNEL_ID = "locshare_tracking"
        private const val NOTIF_ID = 58250
        private const val TAG = "LocationService"
    }

    override fun onCreate() {
        super.onCreate()
        fusedClient = LocationServices.getFusedLocationProviderClient(this)
        createNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopTracking()
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_START -> {
                val channel = intent.getStringExtra(EXTRA_CHANNEL) ?: return START_NOT_STICKY
                val key = intent.getByteArrayExtra(EXTRA_SESSION_KEY) ?: return START_NOT_STICKY
                val relayUrl = intent.getStringExtra(EXTRA_RELAY_URL) ?: "ws://10.0.2.2:8766"
                startTracking(channel, key, relayUrl)
            }
        }
        return START_STICKY
    }

    private fun startTracking(channel: String, key: ByteArray, relayUrl: String) {
        val notif = NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("LocShare")
            .setContentText("Sharing your location...")
            .setSmallIcon(android.R.drawable.ic_menu_mylocation)
            .setOngoing(true)
            .build()
        startForeground(NOTIF_ID, notif)

        relay = RelayClient(relayUrl).also { rc ->
            rc.setListener(object : RelayClient.Listener {
                override fun onConnected() { Log.i(TAG, "Relay connected") }
                override fun onLocationReceived(lat: Double, lng: Double, accuracy: Float, speed: Float, timestamp: Long) {}
                override fun onError(message: String) { Log.e(TAG, "Relay error: $message") }
                override fun onDisconnected() { Log.i(TAG, "Relay disconnected") }
            })
            rc.connect(channel, key)
        }

        val request = LocationRequest.Builder(Priority.PRIORITY_HIGH_ACCURACY, 10_000L)
            .setMinUpdateIntervalMillis(5_000L)
            .build()

        locationCallback = object : LocationCallback() {
            override fun onLocationResult(result: LocationResult) {
                val loc: Location = result.lastLocation ?: return
                Log.i(TAG, "GPS: ${loc.latitude}, ${loc.longitude}")
                relay?.sendLocation(loc.latitude, loc.longitude, loc.accuracy, loc.speed)
            }
        }

        try {
            fusedClient.requestLocationUpdates(request, locationCallback, Looper.getMainLooper())
        } catch (e: SecurityException) {
            Log.e(TAG, "No location permission", e)
            stopSelf()
        }
    }

    private fun stopTracking() {
        if (::locationCallback.isInitialized) {
            fusedClient.removeLocationUpdates(locationCallback)
        }
        relay?.disconnect()
        relay = null
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(CHANNEL_ID, "Location Sharing", NotificationManager.IMPORTANCE_LOW)
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
