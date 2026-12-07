package com.blissinterface.frame

import android.content.Context
import android.graphics.drawable.GradientDrawable
import android.media.MediaFormat
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.MotionEvent
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import com.sidescreen.app.StreamClient
import com.sidescreen.app.VideoDecoder
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/** Frame's in-app receiver for a SideScreen-compatible Mac virtual display stream. */
internal class FrameDisplayPanel(context: Context) : FrameLayout(context), SurfaceHolder.Callback {
    var onImmersiveModeChanged: ((Boolean) -> Unit)? = null
    val isConnected: Boolean get() = started

    private val prefs = context.getSharedPreferences("frame", Context.MODE_PRIVATE)
    private val main = Handler(Looper.getMainLooper())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val status = TextView(context).apply {
        text = "Connect Frame to your Mac companion in Settings first. The companion will create the virtual display and provide a secure stream to this tablet."
        textSize = 16f
        setTextColor(0xFFE6E0E9.toInt())
    }
    private val connectButton = Button(context).apply {
        text = "Connect to Mac"
        setOnClickListener { connect() }
    }
    private val setupCard: LinearLayout
    private val surfaceView = SurfaceView(context).apply { holder.addCallback(this@FrameDisplayPanel) }
    private var client: StreamClient? = null
    private var decoder: VideoDecoder? = null
    private var codecMime = MediaFormat.MIMETYPE_VIDEO_HEVC
    private var streamWidth = 1920
    private var streamHeight = 1200
    private var surface: android.view.Surface? = null
    private var started = false

    init {
        setBackgroundColor(0xFF141218.toInt())
        surfaceView.visibility = GONE
        addView(surfaceView, LayoutParams(-1, -1))
        val body = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp(28), dp(100), dp(28), dp(28))
        }
        val heading = TextView(context).apply {
            text = "Mac display"
            textSize = 32f
            setTextColor(0xFFE6E0E9.toInt())
            gravity = Gravity.CENTER
        }
        val description = TextView(context).apply {
            text = "Use this tablet as an extended Mac screen. Frame uses the Mac connection already saved in Settings."
            textSize = 16f
            setTextColor(0xFFCAC4D0.toInt())
            gravity = Gravity.CENTER
            setPadding(0, dp(10), 0, dp(20))
        }
        setupCard = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            background = rounded(0xFF211F26.toInt(), 24)
            setPadding(dp(22), dp(22), dp(22), dp(22))
            addView(heading)
            addView(description)
            addView(connectButton, LinearLayout.LayoutParams(-1, dp(56)).apply { topMargin = dp(14) })
            addView(status.apply { setPadding(0, dp(14), 0, 0) })
        }
        body.addView(setupCard, LinearLayout.LayoutParams(-1, -2))
        addView(body, LayoutParams(-1, -1))
        surfaceView.setOnTouchListener { _, event -> forwardTouch(event) }
    }

    fun onShown() {
        if (started) return
    }

    fun onHidden() {
        disconnect("Display disconnected")
    }

    fun dispose() {
        disconnect("Disconnected")
        scope.cancel()
    }

    private fun connect() {
        val configured = prefs.getString("mac_host", null)?.trim().orEmpty()
        val bridgeToken = prefs.getString("mac_token", null)?.trim().orEmpty()
        if (configured.isBlank() || bridgeToken.isBlank()) {
            status.text = "Connect the Frame Mac companion from Settings first."
            return
        }
        disconnect("Connecting…")
        val host = configured.removePrefix("http://").removePrefix("https://").substringBefore('/').removeSuffix(":49780")
        if (host.isBlank() || host.any { it.isWhitespace() || it == ':' }) {
            status.text = "The saved Mac address doesn’t look valid. Update it in Settings."
            return
        }
        status.text = "Starting the Mac virtual display…"
        scope.launch(Dispatchers.IO) {
            try {
                bridgeRequest(host, bridgeToken, "/display/start")
                var display: org.json.JSONObject? = null
                for (attempt in 0 until 20) {
                    Thread.sleep(750)
                    val response = bridgeRequest(host, bridgeToken, "/display/status")
                    if (response.optString("status") == "ready") {
                        display = response
                        break
                    }
                    val message = response.optString("message")
                    if (message.startsWith("Could not start display:")) throw IllegalStateException(message)
                }
                val info = display ?: throw IllegalStateException("The Mac did not finish creating the virtual display. Check the Mac companion status and Screen Recording permission.")
                val token = info.getString("token")
                if (token.length != 64 || token.any { it.digitToIntOrNull(16) == null }) throw IllegalStateException("The Mac returned an invalid stream pairing token.")
                main.post { connectStream(info.getString("host"), info.getInt("port"), token) }
            } catch (error: Exception) {
                main.post { status.text = error.message ?: "Could not start the Mac display." }
            }
        }
    }

    private fun bridgeRequest(host: String, token: String, path: String): org.json.JSONObject {
        val connection = java.net.URL("http://$host:49780$path").openConnection() as java.net.HttpURLConnection
        try {
            connection.connectTimeout = 3_000
            connection.readTimeout = 3_000
            connection.requestMethod = "GET"
            connection.setRequestProperty("Authorization", "Bearer $token")
            val code = connection.responseCode
            val stream = if (code in 200..299) connection.inputStream else connection.errorStream
            val body = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
            if (code !in 200..299) throw IllegalStateException("Mac companion returned HTTP $code: $body")
            return org.json.JSONObject(body)
        } finally {
            connection.disconnect()
        }
    }

    private fun connectStream(host: String, port: Int, token: String) {
        val auth = ByteArray(32) { i -> token.substring(i * 2, i * 2 + 2).toInt(16).toByte() }
        val stream = StreamClient(host, port, context.applicationContext)
        client = stream
        stream.onConnectionStatus = { connected -> main.post { onConnected(connected) } }
        stream.onCodecSelected = { hevc ->
            codecMime = if (hevc) MediaFormat.MIMETYPE_VIDEO_HEVC else MediaFormat.MIMETYPE_VIDEO_AVC
            main.post { configureDecoder() }
        }
        stream.onDisplaySize = { width, height, _, _, _ ->
            streamWidth = width
            streamHeight = height
            main.post { configureDecoder() }
        }
        stream.onFrameReceived = { bytes, size, timestamp, keyframe -> decoder?.decode(bytes, size, timestamp, keyframe) }
        status.text = "Connecting to $host:$port…"
        scope.launch(Dispatchers.IO) {
            try {
                stream.connectWireless(auth, android.os.Build.MODEL.take(48))
            } catch (error: Exception) {
                main.post { status.text = error.message ?: "Could not connect. Check the address and token." }
            }
        }
    }

    private fun onConnected(connected: Boolean) {
        started = connected
        if (connected) {
            onImmersiveModeChanged?.invoke(true)
            status.text = "Connected · extended Mac display"
            setupCard.visibility = GONE
            surfaceView.visibility = VISIBLE
            configureDecoder()
        } else {
            onImmersiveModeChanged?.invoke(false)
            if (setupCard.visibility != VISIBLE) {
                surfaceView.visibility = GONE
                setupCard.visibility = VISIBLE
                status.text = "Connection ended. Reconnect to the Mac display."
                releaseDecoder()
            }
        }
    }

    private fun configureDecoder() {
        val targetSurface = surface ?: return
        if (!targetSurface.isValid) return
        if (decoder != null && started) {
            if (decoder?.mime == codecMime) {
                decoder?.updateResolution(streamWidth, streamHeight)
                return
            }
        }
        releaseDecoder()
        val next = VideoDecoder(targetSurface, null, streamWidth, streamHeight, codecMime)
        decoder = next
        next.onFrameDecoded = { frame -> client?.releaseBuffer(frame) }
        next.onKeyframeRequired = { force, reason -> client?.requestKeyframe(force, reason) }
        if (started) client?.requestKeyframe(true, "Frame decoder initialized")
    }

    private fun forwardTouch(event: MotionEvent): Boolean {
        val stream = client ?: return false
        val action = when (event.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> 0
            MotionEvent.ACTION_MOVE -> 1
            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP, MotionEvent.ACTION_CANCEL -> 2
            else -> return true
        }
        val w = surfaceView.width.coerceAtLeast(1).toFloat()
        val h = surfaceView.height.coerceAtLeast(1).toFloat()
        val count = minOf(event.pointerCount, 2)
        stream.sendTouch(
            (event.getX(0) / w).coerceIn(0f, 1f),
            (event.getY(0) / h).coerceIn(0f, 1f),
            action,
            count,
            if (count > 1) (event.getX(1) / w).coerceIn(0f, 1f) else 0f,
            if (count > 1) (event.getY(1) / h).coerceIn(0f, 1f) else 0f,
        )
        return true
    }

    private fun disconnect(message: String) {
        started = false
        onImmersiveModeChanged?.invoke(false)
        client?.disconnect()
        client = null
        releaseDecoder()
        status.text = message
        setupCard.visibility = VISIBLE
        surfaceView.visibility = GONE
    }

    private fun releaseDecoder() {
        decoder?.release()
        decoder = null
    }

    override fun surfaceCreated(holder: SurfaceHolder) {
        surface = holder.surface
        if (started) configureDecoder()
    }

    override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
        surface = holder.surface
        if (started) configureDecoder()
    }

    override fun surfaceDestroyed(holder: SurfaceHolder) {
        surface = null
        releaseDecoder()
    }

    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()
    private fun rounded(color: Int, radius: Int) = GradientDrawable().apply { setColor(color); cornerRadius = dp(radius).toFloat() }

    companion object {
    }
}
