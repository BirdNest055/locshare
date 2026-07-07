package io.locshare.network

import android.util.Log
import io.locshare.crypto.Crypto
import okhttp3.*
import okio.ByteString
import org.json.JSONObject

/**
 * Manages the WebSocket connection to the relay server.
 * Handles: subscribe, publish (encrypt + send), receive (decrypt).
 */
class RelayClient(
    private val relayUrl: String,
) {
    private val client = OkHttpClient.Builder()
        .pingInterval(java.time.Duration.ofSeconds(30))
        .build()
    private var webSocket: WebSocket? = null
    private var sessionKey: ByteArray? = null
    private var channel: String? = null
    private var listener: Listener? = null
    private var connected = false

    interface Listener {
        fun onConnected()
        fun onLocationReceived(lat: Double, lng: Double, accuracy: Float, speed: Float, timestamp: Long)
        fun onError(message: String)
        fun onDisconnected()
    }

    fun setListener(l: Listener) { listener = l }

    /**
     * Connect to the relay and subscribe to a channel.
     * [key] is the shared session key (from ECDH or invite).
     */
    fun connect(channelId: String, key: ByteArray) {
        this.channel = channelId
        this.sessionKey = key
        val req = Request.Builder().url(relayUrl).build()
        webSocket = client.newWebSocket(req, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                Log.i(TAG, "WebSocket connected")
                connected = true
                // Send subscribe message
                val sub = JSONObject().apply {
                    put("action", "subscribe")
                    put("channel", channelId)
                }
                webSocket.send(sub.toString())
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                handleMessage(text)
            }

            override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
                handleMessage(bytes.utf8())
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                Log.i(TAG, "WebSocket closed: $code $reason")
                connected = false
                listener?.onDisconnected()
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                Log.e(TAG, "WebSocket failure", t)
                connected = false
                listener?.onError(t.message ?: "connection failed")
            }
        })
    }

    private fun handleMessage(text: String) {
        // Try to parse as JSON (status/error) first
        if (text.startsWith("{")) {
            try {
                val json = JSONObject(text)
                when (json.optString("status")) {
                    "subscribed" -> {
                        Log.i(TAG, "Subscribed to channel")
                        listener?.onConnected()
                        return
                    }
                }
                if (json.has("error")) {
                    listener?.onError(json.getString("error"))
                    return
                }
            } catch (e: Exception) { /* not JSON, fall through */ }
        }

        // Otherwise, treat as encrypted location payload (base64)
        try {
            val key = sessionKey ?: return
            val combined = android.util.Base64.decode(text, android.util.Base64.NO_WRAP)
            val plaintext = Crypto.decrypt(key, combined)
            val json = JSONObject(String(plaintext, Charsets.UTF_8))
            // Advance ratchet after decrypt
            sessionKey = Crypto.ratchet(key)
            key.fill(0)

            listener?.onLocationReceived(
                json.getDouble("lat"),
                json.getDouble("lng"),
                json.getDouble("accuracy").toFloat(),
                json.getDouble("speed").toFloat(),
                json.getLong("timestamp"),
            )
            plaintext.fill(0)
        } catch (e: Exception) {
            Log.e(TAG, "Failed to decrypt message", e)
        }
    }

    /**
     * Encrypt and send a location update.
     * Advances the ratchet after send.
     */
    fun sendLocation(lat: Double, lng: Double, accuracy: Float, speed: Float) {
        val key = sessionKey ?: return
        val ws = webSocket ?: return
        if (!connected) return

        val json = JSONObject().apply {
            put("lat", lat)
            put("lng", lng)
            put("accuracy", accuracy.toDouble())
            put("speed", speed.toDouble())
            put("timestamp", System.currentTimeMillis())
        }
        val plaintext = json.toString().toByteArray(Charsets.UTF_8)
        val encrypted = Crypto.encrypt(key, plaintext)
        val b64 = android.util.Base64.encodeToString(encrypted, android.util.Base64.NO_WRAP)
        ws.send(b64)

        // Advance ratchet
        sessionKey = Crypto.ratchet(key)
        key.fill(0)
        plaintext.fill(0)
    }

    fun disconnect() {
        webSocket?.close(1000, "normal closure")
        webSocket = null
        connected = false
        sessionKey?.fill(0)
        sessionKey = null
        channel = null
    }

    companion object {
        private const val TAG = "RelayClient"
    }
}
