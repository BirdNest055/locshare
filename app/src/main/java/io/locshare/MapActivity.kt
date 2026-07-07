package io.locshare

import android.os.Bundle
import android.widget.Button
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import io.locshare.network.RelayClient
import org.osmdroid.config.Configuration
import org.osmdroid.tileprovider.tilesource.TileSourceFactory
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.MapView
import org.osmdroid.views.overlay.Marker

class MapActivity : AppCompatActivity() {

    private var relay: RelayClient? = null
    private var mapView: MapView? = null
    private var marker: Marker? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Configuration.getInstance().userAgentValue = packageName
        setContentView(R.layout.activity_map)

        mapView = findViewById(R.id.mapView)
        val statusText = findViewById<TextView>(R.id.statusText)
        val backButton = findViewById<Button>(R.id.backButton)

        mapView?.setTileSource(TileSourceFactory.MAPNIK)
        mapView?.setMultiTouchControls(true)
        mapView?.controller?.setZoom(15.0)

        val channel = intent.getStringExtra("channel") ?: return finish()
        val key = intent.getByteArrayExtra("session_key") ?: return finish()
        val relayUrl = intent.getStringExtra("relay_url") ?: "ws://10.0.2.2:8766"

        statusText.text = "Connecting to channel $channel..."

        relay = RelayClient(relayUrl).also { rc ->
            rc.setListener(object : RelayClient.Listener {
                override fun onConnected() {
                    runOnUiThread { statusText.text = "Connected. Waiting for location..." }
                }

                override fun onLocationReceived(lat: Double, lng: Double, accuracy: Float, speed: Float, timestamp: Long) {
                    runOnUiThread {
                        val point = GeoPoint(lat, lng)
                        if (marker == null) {
                            marker = Marker(mapView).apply {
                                title = "Friend"
                                setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_BOTTOM)
                            }
                            mapView?.overlays?.add(marker)
                            mapView?.controller?.setCenter(point)
                        }
                        marker?.position = point
                        mapView?.invalidate()
                        val ago = (System.currentTimeMillis() - timestamp) / 1000
                        statusText.text = "Updated ${ago}s ago\n(${String.format("%.5f", lat)}, ${String.format("%.5f", lng)})"
                    }
                }

                override fun onError(message: String) {
                    runOnUiThread { statusText.text = "Error: $message" }
                }

                override fun onDisconnected() {
                    runOnUiThread { statusText.text = "Disconnected" }
                }
            })
            rc.connect(channel, key)
        }

        backButton.setOnClickListener {
            relay?.disconnect()
            finish()
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        relay?.disconnect()
        mapView?.onDetach()
    }
}
