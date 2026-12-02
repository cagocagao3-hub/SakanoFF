package com.sakano.ff

import android.app.*
import android.content.*
import android.content.pm.ServiceInfo
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.*
import android.provider.MediaStore
import android.view.Gravity
import android.view.MotionEvent
import android.view.ViewConfiguration
import android.view.WindowManager
import kotlin.math.abs
import android.widget.TextView

class RecordingService : Service() {
    companion object {
        const val ACTION_SAVE = "com.sakano.ff.CLIP_SAVE"
        const val ACTION_STOP = "com.sakano.ff.CLIP_STOP"
        private const val CHANNEL = "sakano_clip_replay"
        private const val NOTIFICATION_ID = 1040
    }

    private var capture: ClipReplayCapture? = null
    private var projection: MediaProjection? = null
    private var display: VirtualDisplay? = null
    private var windowManager: WindowManager? = null
    private var bubble: TextView? = null
    private var saving = false
    private val prefs by lazy { getSharedPreferences("sakano_settings", MODE_PRIVATE) }

    override fun onBind(intent: Intent?) = null

    override fun onCreate() {
        super.onCreate()
        val channel = NotificationChannel(CHANNEL, "Sakano Clip Replay", NotificationManager.IMPORTANCE_LOW)
        getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
    }

    private fun notification(message: String): Notification {
        val stopIntent = Intent(this, RecordingService::class.java).setAction(ACTION_STOP)
        val stopPending = PendingIntent.getService(this, 42, stopIntent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        return Notification.Builder(this, CHANNEL)
            .setContentTitle("SAKANO FF • CLIP REPLAY")
            .setContentText(message)
            .setSmallIcon(android.R.drawable.presence_video_online)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .addAction(Notification.Action.Builder(null, "Desativar", stopPending).build())
            .build()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_SAVE -> { saveClip(); return START_NOT_STICKY }
            ACTION_STOP -> { stopClipper(); return START_NOT_STICKY }
        }
        if (capture != null) return START_NOT_STICKY
        if (intent == null) { stopSelf(); return START_NOT_STICKY }
        try {
            val fgsType = if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION else 0
            if (Build.VERSION.SDK_INT >= 29) startForeground(NOTIFICATION_ID, notification("Iniciando buffer temporário..."), fgsType)
            else startForeground(NOTIFICATION_ID, notification("Iniciando buffer temporário..."))

            val code = intent.getIntExtra("code", Activity.RESULT_CANCELED)
            @Suppress("DEPRECATION")
            val data = if (Build.VERSION.SDK_INT >= 33) intent.getParcelableExtra("data", Intent::class.java) else intent.getParcelableExtra("data")
            if (code != Activity.RESULT_OK || data == null) throw IllegalStateException("A autorização de captura de tela não foi recebida.")
            val manager = getSystemService(MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
            projection = manager.getMediaProjection(code, data) ?: throw IllegalStateException("O Android não iniciou a captura.")
            val dm = resources.displayMetrics
            val realWidth = dm.widthPixels
            val realHeight = dm.heightPixels
            val targetLongEdge = if (prefs.getInt("clip_resolution", 720) <= 540) 960f else 1280f
            val scale = minOf(1f, targetLongEdge / maxOf(realWidth, realHeight).toFloat())
            val width = ((realWidth * scale).toInt() / 2 * 2).coerceAtLeast(2)
            val height = ((realHeight * scale).toInt() / 2 * 2).coerceAtLeast(2)
            projection?.registerCallback(object : MediaProjection.Callback() {
                override fun onStop() { if (capture != null) stopClipper() }
            }, Handler(Looper.getMainLooper()))
            val targetBitrate = prefs.getInt("clip_bitrate", 2_800_000).coerceIn(1_500_000, 3_800_000)
            val engine = ClipReplayCapture(projection!!, width, height, 30, targetBitrate)
            capture = engine
            val surface = engine.prepare()
            display = projection!!.createVirtualDisplay(
                "SakanoFF-ClipReplay", width, height, dm.densityDpi,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, surface, null, null
            ) ?: throw IllegalStateException("Não foi possível iniciar a captura da tela.")
            engine.start()
            showBubble()
            prefs.edit().putString("clip_status", "Ativo").putString("clip_error", "").apply()
            getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, notification("Buffer temporário ativo • toque na bolinha para salvar."))
        } catch (e: Exception) {
            prefs.edit().putString("clip_status", "Erro").putString("clip_error", e.message ?: "Não foi possível iniciar o Clipador.").apply()
            stopClipper()
            prefs.edit().putString("clip_status", "Erro").apply()
        }
        return START_NOT_STICKY
    }

    private fun showBubble() {
        if (!android.provider.Settings.canDrawOverlays(this)) return
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
        val density = resources.displayMetrics.density
        val sizeDp = prefs.getInt("bubble_size", 42).coerceIn(38, 48)
        val size = (sizeDp * density).toInt()
        val view = TextView(this).apply {
            text = "30"
            textSize = if (sizeDp <= 42) 13f else 15f
            setTextColor(Color.WHITE)
            typeface = Typeface.create("sans-serif-black", Typeface.BOLD)
            gravity = Gravity.CENTER
            elevation = 8f * density
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.rgb(232, 35, 55))
                setStroke((1.5f * density).toInt().coerceAtLeast(1), Color.WHITE)
            }
            contentDescription = "Arraste para mover. Toque para salvar os últimos 30 segundos."
            isClickable = true
            isFocusable = false
        }
        val metrics = resources.displayMetrics
        val maxX = (metrics.widthPixels - size).coerceAtLeast(0)
        val maxY = (metrics.heightPixels - size).coerceAtLeast(0)
        val savedX = prefs.getInt("bubble_x", -1)
        val savedY = prefs.getInt("bubble_y", -1)
        val params = WindowManager.LayoutParams(
            size, size,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            android.graphics.PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = if (savedX >= 0) savedX.coerceIn(0, maxX) else (maxX - (12 * density).toInt()).coerceAtLeast(0)
            y = if (savedY >= 0) savedY.coerceIn(0, maxY) else (metrics.heightPixels * 0.42f).toInt().coerceIn(0, maxY)
        }
        val touchSlop = ViewConfiguration.get(this).scaledTouchSlop
        view.setOnTouchListener(object : android.view.View.OnTouchListener {
            private var downX = 0f
            private var downY = 0f
            private var startX = 0
            private var startY = 0
            private var dragging = false
            override fun onTouch(v: android.view.View, event: MotionEvent): Boolean {
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        downX = event.rawX; downY = event.rawY
                        startX = params.x; startY = params.y
                        dragging = false
                        return true
                    }
                    MotionEvent.ACTION_MOVE -> {
                        val dx = (event.rawX - downX).toInt()
                        val dy = (event.rawY - downY).toInt()
                        if (!dragging && (abs(dx) > touchSlop || abs(dy) > touchSlop)) dragging = true
                        if (dragging) {
                            params.x = (startX + dx).coerceIn(0, maxX)
                            params.y = (startY + dy).coerceIn(0, maxY)
                            try { windowManager?.updateViewLayout(view, params) } catch (_: Exception) {}
                        }
                        return true
                    }
                    MotionEvent.ACTION_UP -> {
                        if (dragging) {
                            prefs.edit().putInt("bubble_x", params.x).putInt("bubble_y", params.y).apply()
                        } else {
                            v.performClick()
                        }
                        return true
                    }
                    MotionEvent.ACTION_CANCEL -> return true
                }
                return true
            }
        })
        view.setOnClickListener {
            it.performHapticFeedback(android.view.HapticFeedbackConstants.KEYBOARD_TAP)
            startService(Intent(this@RecordingService, RecordingService::class.java).setAction(ACTION_SAVE))
        }
        try { windowManager?.addView(view, params); bubble = view }
        catch (_: Exception) { bubble = null; throw IllegalStateException("Não foi possível exibir a bolinha flutuante.") }
    }

    private fun saveClip() {
        val engine = capture ?: return
        if (saving) return
        saving = true
        Thread {
            var uri: android.net.Uri? = null
            var pfd: android.os.ParcelFileDescriptor? = null
            try {
                val name = "Sakano_Clip_${System.currentTimeMillis()}.mp4"
                val values = android.content.ContentValues().apply {
                    put(MediaStore.Video.Media.DISPLAY_NAME, name)
                    put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
                    put(MediaStore.Video.Media.RELATIVE_PATH, "Movies/Sakano FF/Clips")
                    put(MediaStore.Video.Media.IS_PENDING, 1)
                }
                uri = contentResolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values)
                    ?: throw IllegalStateException("Não foi possível criar o arquivo do Clip.")
                pfd = contentResolver.openFileDescriptor(uri, "w")
                    ?: throw IllegalStateException("Não foi possível abrir o arquivo do Clip.")
                val duration = engine.saveClip(pfd.fileDescriptor)
                pfd.close(); pfd = null
                contentResolver.update(uri, android.content.ContentValues().apply { put(MediaStore.Video.Media.IS_PENDING, 0) }, null, null)
                prefs.edit().putString("clip_status", "Ativo").putString("clip_error", "").putLong("last_clip_saved", System.currentTimeMillis()).apply()
                Handler(Looper.getMainLooper()).post {
                    android.widget.Toast.makeText(this, "Clip salvo! ${duration / 1000}s • Movies/Sakano FF/Clips", android.widget.Toast.LENGTH_LONG).show()
                    getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, notification("Clip salvo • buffer continua ativo."))
                }
            } catch (e: Exception) {
                try { pfd?.close() } catch (_: Exception) {}
                try { if (uri != null) contentResolver.delete(uri!!, null, null) } catch (_: Exception) {}
                prefs.edit().putString("clip_error", e.message ?: "Não foi possível salvar o Clip.").apply()
                Handler(Looper.getMainLooper()).post { android.widget.Toast.makeText(this, e.message ?: "Falha ao salvar Clip.", android.widget.Toast.LENGTH_LONG).show() }
            } finally { saving = false }
        }.start()
    }

    private fun stopClipper() {
        try { bubble?.let { windowManager?.removeView(it) } } catch (_: Exception) {}
        bubble = null; windowManager = null
        try { display?.release() } catch (_: Exception) {}; display = null
        try { capture?.stop() } catch (_: Exception) {}; capture = null
        try { projection?.stop() } catch (_: Exception) {}; projection = null
        if (prefs.getString("clip_status", "") != "Erro") prefs.edit().putString("clip_status", "Desativado").apply()
        try { stopForeground(STOP_FOREGROUND_REMOVE) } catch (_: Exception) {}
        stopSelf()
    }

    override fun onDestroy() {
        if (capture != null || projection != null) stopClipper()
        super.onDestroy()
    }
}
