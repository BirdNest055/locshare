package io.locshare

import android.app.Activity
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.os.Bundle
import android.util.Base64
import android.widget.Button
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter
import com.journeyapps.barcodescanner.ScanContract
import com.journeyapps.barcodescanner.ScanOptions
import io.locshare.crypto.Crypto
import io.locshare.crypto.IdentityManager
import io.locshare.location.LocationService
import java.security.SecureRandom

class MainActivity : AppCompatActivity() {

    private val scanLauncher = registerForActivityResult(ScanContract()) { result ->
        if (result.contents != null) {
            handleScannedInvite(result.contents)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        val startButton = findViewById<Button>(R.id.startButton)
        val scanButton = findViewById<Button>(R.id.scanButton)
        val showQrButton = findViewById<Button>(R.id.showQrButton)
        val statusText = findViewById<TextView>(R.id.statusText)
        val infoText = findViewById<TextView>(R.id.infoText)

        // Generate or load identity (for dev: generate fresh each time)
        val (identity, phrase) = IdentityManager.generate()
        infoText.text = "Recovery phrase (dev):\n$phrase\n\nYour ID: ${identity.safetyNumber}"

        // Handle incoming invite (via locshare:// URI)
        intent?.data?.let { uri ->
            if (uri.scheme == "locshare" && uri.host == "invite") {
                handleInviteUri(uri.toString())
            }
        }

        // Start sharing (dev: share with ourselves = generate invite, subscribe as receiver)
        startButton.setOnClickListener {
            startSharing()
        }

        scanButton.setOnClickListener {
            val options = ScanOptions().apply {
                setDesiredBarcodeFormats(ScanOptions.QR_CODE)
                setPrompt("Scan a friend's LocShare invite QR code")
                setBeepEnabled(true)
                setOrientationLocked(false)
            }
            scanLauncher.launch(options)
        }

        showQrButton.setOnClickListener {
            // Show our own invite QR (for dev: just show the safety number)
            val invite = "locshare://invite?ch=DEVCHANNEL&k=DEVKEY&p=${identity.publicKey}"
            showQrDialog(invite)
        }
    }

    private fun startSharing() {
        // Dev mode: generate a random channel + session key, start the service
        val channel = SecureRandom().let {
            ByteArray(8).also(it::nextBytes).joinToString("") { "%02x".format(it) }
        }
        val sessionKey = Crypto.generateSessionKey()

        val intent = Intent(this, LocationService::class.java).apply {
            action = LocationService.ACTION_START
            putExtra(LocationService.EXTRA_CHANNEL, channel)
            putExtra(LocationService.EXTRA_SESSION_KEY, sessionKey)
            putExtra(LocationService.EXTRA_RELAY_URL, "ws://10.0.2.2:8766")
        }
        startForegroundService(intent)
        Toast.makeText(this, "Sharing started on channel $channel", Toast.LENGTH_SHORT).show()

        // Show invite link
        val invite = "locshare://invite?ch=$channel&k=${Base64.encodeToString(sessionKey, Base64.NO_WRAP)}"
        showQrDialog(invite)
    }

    private fun handleScannedInvite(content: String) {
        if (content.startsWith("locshare://invite")) {
            handleInviteUri(content)
        } else {
            Toast.makeText(this, "Not a LocShare invite", Toast.LENGTH_SHORT).show()
        }
    }

    private fun handleInviteUri(uri: String) {
        val parsed = android.net.Uri.parse(uri)
        val channel = parsed.getQueryParameter("ch") ?: return
        val keyB64 = parsed.getQueryParameter("k") ?: return
        val key = Base64.decode(keyB64, Base64.NO_WRAP)

        // Launch map activity as receiver
        val intent = Intent(this, MapActivity::class.java).apply {
            putExtra("channel", channel)
            putExtra("session_key", key)
            putExtra("relay_url", "ws://10.0.2.2:8766")
        }
        startActivity(intent)
    }

    private fun showQrDialog(content: String) {
        val bitmap = generateQr(content, 600)
        val dialog = androidx.appcompat.app.AlertDialog.Builder(this)
            .setTitle("Scan to connect")
            .setView(android.widget.ImageView(this).apply {
                setImageBitmap(bitmap)
                setPadding(32, 32, 32, 32)
            })
            .setPositiveButton("Close", null)
            .create()
        dialog.show()
    }

    private fun generateQr(text: String, size: Int): Bitmap {
        val writer = QRCodeWriter()
        val matrix = writer.encode(text, BarcodeFormat.QR_CODE, size, size)
        val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.RGB_565)
        for (x in 0 until size) {
            for (y in 0 until size) {
                bitmap.setPixel(x, y, if (matrix[x, y]) Color.BLACK else Color.WHITE)
            }
        }
        return bitmap
    }
}
