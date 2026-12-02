package com.sakano.ff

import android.Manifest
import android.app.*
import android.content.*
import android.graphics.Color
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.BitmapFactory
import android.widget.ImageView
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.app.DownloadManager
import android.database.Cursor
import android.provider.Settings
import android.content.pm.PackageManager
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import android.os.*
import android.provider.MediaStore
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.*
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import android.os.StatFs

class MainActivity : Activity() {
    private lateinit var prefs: android.content.SharedPreferences
    private lateinit var root: LinearLayout
    private var currentPage = "home"
    private var pendingRecording = false
    private var statusView: TextView? = null
    private var timerView: TextView? = null
    private var recordButton: Button? = null
    private var pauseButton: Button? = null
    private var errorView: TextView? = null
    private var pendingInstallUri: Uri? = null

    private val bg = Color.rgb(10, 12, 16)
    private val cardColor = Color.rgb(22, 26, 33)
    private val white = Color.WHITE
    private val muted = Color.rgb(151, 161, 176)
    private val red = Color.rgb(239, 55, 72)
    private val green = Color.rgb(42, 203, 119)
    private val amber = Color.rgb(255, 177, 66)
    private val handler = Handler(Looper.getMainLooper())
    private val ticker = object : Runnable {
        override fun run() {
            if (!isFinishing && currentPage == "home") refreshHomeStatus()
            handler.postDelayed(this, 1000)
        }
    }

    data class VideoItem(val uri: Uri, val name: String, val size: Long, val date: Long, val duration: Long)

    /** Ícones vetoriais desenhados no próprio app: nítidos em qualquer densidade e sem fontes de símbolos. */
    private inner class SakanoIcon(private val kind: String, private val hamburger: Boolean = false) : View(this@MainActivity) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = if (hamburger) white else red
            style = Paint.Style.STROKE
            strokeWidth = if (hamburger) 4.2f else 2.6f
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val side = minOf(width, height).toFloat()
            val save = canvas.save()
            canvas.translate((width - side) / 2f, (height - side) / 2f)
            canvas.scale(side / 48f, side / 48f)
            if (hamburger) {
                canvas.drawLine(6f, 13f, 42f, 13f, paint)
                canvas.drawLine(6f, 24f, 42f, 24f, paint)
                canvas.drawLine(6f, 35f, 42f, 35f, paint)
            } else when (kind) {
                "home" -> {
                    val path = Path().apply { moveTo(8f, 23f); lineTo(24f, 9f); lineTo(40f, 23f); moveTo(13f, 21f); lineTo(13f, 39f); lineTo(22f, 39f); lineTo(22f, 29f); lineTo(26f, 29f); lineTo(26f, 39f); lineTo(35f, 39f); lineTo(35f, 21f) }
                    canvas.drawPath(path, paint)
                }
                "library" -> {
                    val r = RectF(8f, 12f, 40f, 38f)
                    canvas.drawRoundRect(r, 4f, 4f, paint)
                    canvas.drawLine(8f, 19f, 40f, 19f, paint)
                    canvas.drawLine(18f, 25f, 18f, 32f, paint)
                    canvas.drawLine(30f, 25f, 30f, 32f, paint)
                }
                "settings" -> {
                    canvas.drawCircle(24f, 24f, 8f, paint)
                    for (a in 0..7) {
                        val angle = Math.toRadians((a * 45).toDouble())
                        val x1 = 24f + (11f * kotlin.math.cos(angle)).toFloat()
                        val y1 = 24f + (11f * kotlin.math.sin(angle)).toFloat()
                        val x2 = 24f + (16f * kotlin.math.cos(angle)).toFloat()
                        val y2 = 24f + (16f * kotlin.math.sin(angle)).toFloat()
                        canvas.drawLine(x1, y1, x2, y2, paint)
                    }
                }
                "vip" -> {
                    val star = Path().apply {
                        moveTo(24f, 7f); lineTo(29f, 18f); lineTo(41f, 19f); lineTo(32f, 27f)
                        lineTo(35f, 40f); lineTo(24f, 33f); lineTo(13f, 40f); lineTo(16f, 27f)
                        lineTo(7f, 19f); lineTo(19f, 18f); close()
                    }
                    canvas.drawPath(star, paint)
                }
                "updates" -> {
                    canvas.drawArc(RectF(10f, 10f, 38f, 38f), 205f, 250f, false, paint)
                    val p1 = Path().apply { moveTo(9f, 13f); lineTo(10f, 23f); lineTo(19f, 20f) }
                    val p2 = Path().apply { moveTo(39f, 35f); lineTo(38f, 25f); lineTo(29f, 28f) }
                    canvas.drawPath(p1, paint); canvas.drawPath(p2, paint)
                }
                else -> {
                    canvas.drawCircle(24f, 24f, 15f, paint)
                    canvas.drawCircle(24f, 16f, 1.5f, paint)
                    canvas.drawLine(24f, 22f, 24f, 32f, paint)
                }
            }
            canvas.restoreToCount(save)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = getSharedPreferences("sakano_settings", MODE_PRIVATE)
        // Configuração inicial equilibrada para aparelhos de entrada.
        val savedAudioMode = prefs.getString("audio_mode", if (prefs.getBoolean("audio", false)) "mic" else "none") ?: "none"
        val normalizedAudioMode = if (savedAudioMode == "mix") "none" else savedAudioMode
        prefs.edit()
            .putString("audio_mode", normalizedAudioMode)
            .putBoolean("audio", normalizedAudioMode == "mic")
            .putInt("resolution", prefs.getInt("resolution", 720))
            .putInt("fps", prefs.getInt("fps", 30))
            .putString("quality", prefs.getString("quality", "Normal") ?: "Normal")
            .putString("audio_mode", prefs.getString("audio_mode", if (prefs.getBoolean("audio", false)) "mic" else "none") ?: "none")
            .putBoolean("game_mode", prefs.getBoolean("game_mode", true))
            .apply()
        window.statusBarColor = bg
        window.navigationBarColor = bg
        window.decorView.systemUiVisibility = 0
        checkForRequiredUpdate()
    }

    private fun checkForRequiredUpdate(manual: Boolean = false) {
        showUpdateChecking()
        Thread {
            try {
                val connection = (URL("https://api.github.com/repos/cagocagao3-hub/SakanoFF/releases/latest").openConnection() as HttpURLConnection).apply {
                    connectTimeout = 8000; readTimeout = 8000
                    setRequestProperty("Accept", "application/vnd.github+json")
                    setRequestProperty("User-Agent", "SakanoFF-Android")
                }
                val json = JSONObject(connection.inputStream.bufferedReader().use { it.readText() })
                connection.disconnect()
                val tag = json.optString("tag_name", "")
                val assets = json.optJSONArray("assets")
                var apkUrl: String? = null
                if (assets != null) for (i in 0 until assets.length()) {
                    val item = assets.getJSONObject(i)
                    if (item.optString("name").endsWith(".apk", true)) { apkUrl = item.optString("browser_download_url"); break }
                }
                runOnUiThread {
                    val currentName = packageManager.getPackageInfo(packageName, 0).versionName ?: "0"
                    if (isVersionNewer(tag.removePrefix("v"), currentName) && !apkUrl.isNullOrBlank()) showRequiredUpdate(tag.removePrefix("v"), apkUrl!!)
                    else if (manual) showUpdates("Seu aplicativo já está na versão mais recente.") else showHome()
                }
            } catch (_: Exception) {
                runOnUiThread { if (manual) showUpdates("Não foi possível consultar o GitHub. Verifique sua internet e tente novamente.") else showHome() }
            }
        }.start()
    }

    private fun showUpdates(message: String = "Verifique se existe uma nova versão disponível.") {
        startPage("updates", "Atualizações")
        val panel = card()
        panel.addView(label("SAKANO FF", 11f, red, true))
        space(panel, 8)
        val version = packageManager.getPackageInfo(packageName, 0).versionName ?: "4.1.2"
        panel.addView(label("Versão instalada: $version", 17f, white, true))
        space(panel, 10)
        panel.addView(label(message, 13f, muted))
        space(panel, 18)
        panel.addView(actionButton("VERIFICAR ATUALIZAÇÕES") { checkForRequiredUpdate(manual = true) }, LinearLayout.LayoutParams(-1, -2))
        root.addView(panel, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = 14 })
        root.addView(label("As atualizações são baixadas das Releases oficiais do Sakano FF. A instalação é confirmada pelo Android.", 12f, muted))
    }

    private fun isVersionNewer(remote: String, local: String): Boolean {
        val a = remote.split(".").map { it.toIntOrNull() ?: 0 }
        val b = local.split(".").map { it.toIntOrNull() ?: 0 }
        for (i in 0 until maxOf(a.size, b.size)) {
            val av = a.getOrElse(i) { 0 }; val bv = b.getOrElse(i) { 0 }
            if (av != bv) return av > bv
        }
        return false
    }

    private fun showUpdateChecking() {
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER; setPadding(28, 28, 28, 28); setBackgroundColor(bg) }
        box.addView(label("SAKANO FF", 28f, white, true).apply { gravity = Gravity.CENTER })
        space(box, 14)
        box.addView(label("Verificando atualizações...", 15f, muted).apply { gravity = Gravity.CENTER })
        setContentView(box)
    }

    private fun showRequiredUpdate(version: String, apkUrl: String) {
        val page = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER; setPadding(26, 30, 26, 30); setBackgroundColor(bg) }
        val panel = card().apply { gravity = Gravity.CENTER_HORIZONTAL; setPadding(24, 30, 24, 26) }
        panel.addView(label("SAKANO FF", 13f, red, true).apply { gravity = Gravity.CENTER })
        space(panel, 18)
        panel.addView(label("Uma nova versão está disponível", 25f, white, true).apply { gravity = Gravity.CENTER; textAlignment = android.view.View.TEXT_ALIGNMENT_CENTER })
        space(panel, 12)
        panel.addView(label("Versão $version", 17f, green, true).apply { gravity = Gravity.CENTER })
        space(panel, 12)
        panel.addView(label("Esta atualização é obrigatória para continuar usando o aplicativo. Atualize para receber as melhorias e correções mais recentes.", 15f, muted).apply { gravity = Gravity.CENTER; textAlignment = android.view.View.TEXT_ALIGNMENT_CENTER })
        space(panel, 14)
        panel.addView(actionButton("BAIXAR E ATUALIZAR") { downloadAndInstall(apkUrl) }, LinearLayout.LayoutParams(-1, -2))
        space(panel, 12)
        panel.addView(label("A instalação será confirmada pelo Android.", 11f, muted).apply { gravity = Gravity.CENTER })
        page.addView(panel, LinearLayout.LayoutParams(-1, -2))
        setContentView(page)
    }

    private fun downloadAndInstall(apkUrl: String) {
        try {
            val manager = getSystemService(DOWNLOAD_SERVICE) as DownloadManager
            val request = DownloadManager.Request(Uri.parse(apkUrl))
                .setTitle("Atualização Sakano FF")
                .setDescription("Baixando a versão mais recente...")
                .setMimeType("application/vnd.android.package-archive")
                .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                .setDestinationInExternalFilesDir(this, Environment.DIRECTORY_DOWNLOADS, "SakanoFF-update.apk")
                .setAllowedOverMetered(true).setAllowedOverRoaming(false)

            var downloadId = -1L
            val receiver = object : BroadcastReceiver() {
                override fun onReceive(context: Context?, intent: Intent?) {
                    if (intent?.getLongExtra(DownloadManager.EXTRA_DOWNLOAD_ID, -1L) != downloadId) return
                    try {
                        unregisterReceiver(this)
                        val query = DownloadManager.Query().setFilterById(downloadId)
                        manager.query(query).use { cursor ->
                            if (!cursor.moveToFirst() || cursor.getInt(cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS)) != DownloadManager.STATUS_SUCCESSFUL) {
                                throw Exception("O download não foi concluído. Tente novamente.")
                            }
                        }
                        val uri = manager.getUriForDownloadedFile(downloadId)
                            ?: throw Exception("Não foi possível localizar o APK baixado.")
                        openInstaller(uri)
                    } catch (e: Exception) {
                        Toast.makeText(this@MainActivity, "Falha na atualização: ${e.message}", Toast.LENGTH_LONG).show()
                    }
                }
            }

            // Registra o receptor antes de iniciar o download para não perder o aviso de conclusão.
            if (Build.VERSION.SDK_INT >= 33) {
                registerReceiver(receiver, IntentFilter(DownloadManager.ACTION_DOWNLOAD_COMPLETE), RECEIVER_NOT_EXPORTED)
            } else {
                @Suppress("DEPRECATION")
                registerReceiver(receiver, IntentFilter(DownloadManager.ACTION_DOWNLOAD_COMPLETE))
            }
            downloadId = manager.enqueue(request)
            Toast.makeText(this, "Download iniciado. Acompanhe pela notificação.", Toast.LENGTH_LONG).show()
        } catch (e: Exception) {
            Toast.makeText(this, "Falha ao iniciar atualização: ${e.message}", Toast.LENGTH_LONG).show()
        }
    }

    private fun openInstaller(uri: Uri) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !packageManager.canRequestPackageInstalls()) {
            pendingInstallUri = uri
            val settingsIntent = Intent(
                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:$packageName")
            )
            startActivityForResult(settingsIntent, 4102)
            Toast.makeText(this, "Permita instalar apps pelo Sakano FF e volte ao aplicativo.", Toast.LENGTH_LONG).show()
            return
        }
        val install = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        startActivity(install)
    }

    override fun onResume() {
        super.onResume()
        if (::prefs.isInitialized && currentPage == "home") refreshHomeStatus()
    }

    override fun onDestroy() {
        handler.removeCallbacks(ticker)
        super.onDestroy()
    }

    private fun label(text: String, size: Float, color: Int = white, bold: Boolean = false): TextView =
        TextView(this).apply {
            this.text = text
            textSize = size
            setTextColor(color)
            typeface = Typeface.create(if (bold) "sans-serif-medium" else "sans-serif", if (bold) Typeface.BOLD else Typeface.NORMAL)
            if (Build.VERSION.SDK_INT >= 21) fontFeatureSettings = "tnum"
        }

    private fun space(parent: LinearLayout, height: Int) {
        parent.addView(android.view.View(this), LinearLayout.LayoutParams(1, height))
    }

    private fun card(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(18, 18, 18, 18)
        background = GradientDrawable().apply {
            setColor(cardColor)
            cornerRadius = 22f
            setStroke(1, Color.rgb(42, 49, 60))
        }
        elevation = 3f
    }

    private fun actionButton(title: String, secondary: Boolean = false, action: () -> Unit): Button =
        Button(this).apply {
            text = title
            textSize = 14f
            isAllCaps = false
            setTextColor(white)
            background = GradientDrawable().apply {
                setColor(if (secondary) Color.rgb(43, 51, 63) else red)
                cornerRadius = 16f
            }
            setPadding(12, 8, 12, 8)
            minHeight = 46
            setOnClickListener { action() }
        }

    private fun startPage(key: String, title: String) {
        currentPage = key
        statusView = null
        timerView = null
        recordButton = null
        pauseButton = null
        errorView = null
        val scroll = ScrollView(this).apply {
            setBackgroundColor(bg)
            setFillViewport(true)
            overScrollMode = android.view.View.OVER_SCROLL_NEVER
        }
        root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(16, 14, 16, 22)
            setBackgroundColor(bg)
        }
        scroll.addView(root)
        setContentView(scroll)

        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val menu = SakanoIcon("menu", hamburger = true).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                setColor(Color.rgb(25, 30, 39))
                cornerRadius = 18f
                setStroke(1, Color.rgb(91, 48, 59))
            }
            elevation = 5f
            isClickable = true
            isFocusable = true
            contentDescription = "Abrir menu"
            setOnClickListener { openMenu() }
        }
        header.addView(menu, LinearLayout.LayoutParams(44, 44).apply { rightMargin = 11 })
        val branding = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val brandTitle = label("SAKANO FF", 21f, white, true).apply {
            letterSpacing = 0.035f
        }
        val brandSubtitle = label("CLIP REPLAY • 30 SEGUNDOS", 10f, red, true).apply {
            letterSpacing = 0.055f
        }
        branding.addView(brandTitle)
        branding.addView(brandSubtitle)
        header.addView(branding)
        root.addView(header)
        space(root, if (title.isBlank()) 12 else 18)
        if (title.isNotBlank()) {
            root.addView(label(title, 24f, white, true))
            space(root, 5)
        }
    }

    private fun openMenu() {
        val dialog = Dialog(this)
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(20, 22, 20, 18)
            background = GradientDrawable().apply {
                setColor(Color.rgb(17, 21, 28))
                cornerRadius = 26f
                setStroke(1, Color.rgb(55, 64, 78))
            }
        }
        panel.addView(label("SAKANO FF", 19f, white, true))
        space(panel, 3)
        panel.addView(label("NAVEGAÇÃO", 10f, red, true))
        space(panel, 16)

        fun entry(symbol: String, title: String, subtitle: String, action: () -> Unit) {
            val item = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(13, 12, 13, 12)
                background = GradientDrawable().apply {
                    setColor(Color.rgb(27, 32, 41))
                    cornerRadius = 17f
                    setStroke(1, Color.rgb(43, 51, 63))
                }
                isClickable = true
                isFocusable = true
                setOnClickListener { dialog.dismiss(); action() }
            }
            val iconKind = when (title) {
                "Início" -> "home"
                "Biblioteca" -> "library"
                "Ajustes" -> "settings"
                "Atualizações" -> "updates"
                "VIP" -> "vip"
                else -> "about"
            }
            val glyph = SakanoIcon(iconKind).apply {
                background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    setColor(Color.rgb(48, 29, 37))
                    cornerRadius = 13f
                }
                contentDescription = title
            }
            item.addView(glyph, LinearLayout.LayoutParams(42, 42).apply { rightMargin = 13 })
            val copy = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            copy.addView(label(title, 14f, white, true))
            copy.addView(label(subtitle, 11f, muted))
            item.addView(copy, LinearLayout.LayoutParams(0, -2, 1f))
            item.addView(label("›", 25f, muted, true))
            panel.addView(item, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = 9 })
        }

        entry("", "Início", "Ativar Clip Replay") { showHome() }
        entry("", "Biblioteca", "Clips salvos") { showVideos() }
        entry("", "Ajustes", "Configurações do Clipador") { showSettings() }
        entry("", "VIP", "Recursos premium do Sakano FF") { showVip() }
        entry("", "Atualizações", "Verificar nova versão") { showUpdates() }
        entry("", "Sobre", "Informações e redes sociais") { showAbout() }
        val close = actionButton("FECHAR", true) { dialog.dismiss() }
        panel.addView(close, LinearLayout.LayoutParams(-1, -2).apply { topMargin = 3 })
        dialog.setContentView(panel)
        dialog.window?.apply {
            setBackgroundDrawableResource(android.R.color.transparent)
            val width = (resources.displayMetrics.widthPixels * 0.88f).toInt()
            setLayout(width, WindowManager.LayoutParams.WRAP_CONTENT)
            addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
            attributes = attributes.apply { dimAmount = 0.72f }
        }
        dialog.show()
        dialog.window?.setLayout((resources.displayMetrics.widthPixels * 0.88f).toInt(), WindowManager.LayoutParams.WRAP_CONTENT)
    }

    private fun showHome() {
        startPage("home", "")
        space(root, 10)
        val active = prefs.getString("clip_status", "Desativado") == "Ativo"
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(18, 18, 18, 18)
            background = GradientDrawable(GradientDrawable.Orientation.TL_BR,
                intArrayOf(Color.rgb(29, 33, 42), Color.rgb(16, 19, 25))).apply {
                cornerRadius = 20f
                setStroke(1, Color.rgb(53, 61, 74))
            }
        }
        root.addView(panel, LinearLayout.LayoutParams(-1, -2))
        val top = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val titleCol = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        titleCol.addView(label("CLIP REPLAY", 17f, white, true))
        titleCol.addView(label("Últimos 30 segundos", 12f, muted))
        top.addView(titleCol, LinearLayout.LayoutParams(0, -2, 1f))
        val state = label(if (active) "ATIVO" else "DESATIVADO", 10f, if (active) green else muted, true).apply {
            setPadding(10, 7, 10, 7)
            background = GradientDrawable().apply { setColor(if (active) Color.rgb(24, 65, 49) else Color.rgb(38, 43, 52)); cornerRadius = 30f }
        }
        top.addView(state)
        panel.addView(top)
        space(panel, 18)
        val orbRow = LinearLayout(this).apply { gravity = Gravity.CENTER; orientation = LinearLayout.VERTICAL }
        val orb = TextView(this).apply {
            text = "30"
            textSize = 27f
            setTextColor(white)
            typeface = Typeface.create("sans-serif-black", Typeface.BOLD)
            gravity = Gravity.CENTER
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(red); setStroke(2, Color.rgb(255, 115, 128)) }
            elevation = 6f
        }
        orbRow.addView(orb, LinearLayout.LayoutParams(58, 58))
        space(orbRow, 10)
        statusView = label(if (active) "Clipador ativo" else "Pronto para começar", 16f, if (active) green else white, true).apply { gravity = Gravity.CENTER }
        orbRow.addView(statusView)
        timerView = label(if (active) "Buffer temporário em execução" else "Ative antes de entrar no jogo", 12f, muted).apply { gravity = Gravity.CENTER }
        orbRow.addView(timerView)
        panel.addView(orbRow)
        space(panel, 16)
        errorView = label("", 11f, amber).apply { gravity = Gravity.CENTER; textAlignment = View.TEXT_ALIGNMENT_CENTER }
        panel.addView(errorView)
        recordButton = actionButton(if (active) "Desativar Clipador" else "Ativar Clipador") { onRecordButton() }.apply {
            textSize = 14f
            background = GradientDrawable().apply { setColor(if (active) Color.rgb(48, 54, 65) else red); cornerRadius = 14f }
        }
        panel.addView(recordButton, LinearLayout.LayoutParams(-1, -2))
        space(panel, 10)
        panel.addView(label("720p  ·  30 FPS  ·  Áudio interno", 11f, muted).apply { gravity = Gravity.CENTER })

        space(root, 12)
        val stats = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        fun stat(title: String, value: String): LinearLayout = card().apply {
            setPadding(14, 13, 14, 13)
            addView(label(title, 11f, muted))
            space(this, 5)
            addView(label(value, 17f, white, true))
        }
        val clips = getVideos().size
        stats.addView(stat("CLIPS SALVOS", clips.toString()), LinearLayout.LayoutParams(0, -2, 1f).apply { rightMargin = 6 })
        stats.addView(stat("ARMAZENAMENTO", availableStorage()), LinearLayout.LayoutParams(0, -2, 1f).apply { leftMargin = 6 })
        root.addView(stats)
        space(root, 12)
        val shortcuts = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        shortcuts.addView(actionButton("Biblioteca", true) { showVideos() }, LinearLayout.LayoutParams(0, -2, 1f).apply { rightMargin = 5 })
        shortcuts.addView(actionButton("Ajustes", true) { showSettings() }, LinearLayout.LayoutParams(0, -2, 1f).apply { leftMargin = 5 })
        root.addView(shortcuts)
        space(root, 9)
        root.addView(actionButton("Conhecer o Sakano VIP", true) { showVip() }, LinearLayout.LayoutParams(-1, -2))
        refreshHomeStatus()
        handler.removeCallbacks(ticker)
        handler.post(ticker)
    }

    private fun availableStorage(): String = try {
        val path = android.os.Environment.getExternalStorageDirectory().path
        val stat = StatFs(path)
        val bytes = stat.availableBytes
        val gb = bytes / (1024.0 * 1024.0 * 1024.0)
        String.format(Locale.getDefault(), "%.1f GB livres", gb)
    } catch (_: Exception) { "Não disponível" }

    private fun formatDuration(ms: Long): String {
        val seconds = (ms.coerceAtLeast(0L) / 1000L)
        return String.format(Locale.getDefault(), "%02d:%02d:%02d", seconds / 3600, (seconds % 3600) / 60, seconds % 60)
    }

    private fun refreshHomeStatus() {
        if (currentPage != "home" || statusView == null) return
        val status = prefs.getString("clip_status", "Desativado") ?: "Desativado"
        when (status) {
            "Ativo" -> {
                statusView?.text = "●  CLIPADOR ATIVO"
                statusView?.setTextColor(green)
                timerView?.text = "BUFFER TEMPORÁRIO • ÚLTIMOS 30s"
                recordButton?.text = "DESATIVAR CLIPADOR"
                recordButton?.isEnabled = true
            }
            "Preparando" -> {
                statusView?.text = "PREPARANDO CLIPADOR..."
                statusView?.setTextColor(amber)
                timerView?.text = "INICIALIZANDO CAPTURA E ÁUDIO"
                recordButton?.text = "AGUARDE..."
                recordButton?.isEnabled = false
            }
            "Erro" -> {
                statusView?.text = "NÃO FOI POSSÍVEL INICIAR"
                statusView?.setTextColor(red)
                timerView?.text = "VERIFIQUE AS PERMISSÕES"
                recordButton?.text = "TENTAR NOVAMENTE"
                recordButton?.isEnabled = true
            }
            else -> {
                statusView?.text = "CLIPADOR DESATIVADO"
                statusView?.setTextColor(white)
                timerView?.text = "TOQUE EM ATIVAR PARA COMEÇAR"
                recordButton?.text = "ATIVAR CLIPADOR"
                recordButton?.isEnabled = true
            }
        }
        errorView?.text = prefs.getString("clip_error", "") ?: ""
    }

    private fun onRecordButton() {
        val status = prefs.getString("clip_status", "Desativado") ?: "Desativado"
        if (status == "Ativo") stopRecording()
        else if (status == "Preparando") Toast.makeText(this, "Aguarde a inicialização.", Toast.LENGTH_SHORT).show()
        else checkAudioPermission()
    }

    private fun checkAudioPermission() {
        if (Build.VERSION.SDK_INT >= 23 && checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            pendingRecording = true
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 201)
            return
        }
        checkOverlayAndLaunch()
    }

    private fun checkOverlayAndLaunch() {
        if (Build.VERSION.SDK_INT >= 23 && !Settings.canDrawOverlays(this)) {
            try {
                startActivityForResult(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")), 102)
            } catch (_: Exception) {
                Toast.makeText(this, "Permita a exibição sobre outros apps para usar a bolinha.", Toast.LENGTH_LONG).show()
            }
            return
        }
        launchProjection()
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == 201 && pendingRecording) {
            pendingRecording = false
            if (grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED) checkOverlayAndLaunch()
            else Toast.makeText(this, "Permissão de áudio interno não concedida.", Toast.LENGTH_LONG).show()
        }
    }

    private fun launchProjection() {
        prefs.edit().putString("clip_status", "Preparando").putString("clip_error", "").apply()
        refreshHomeStatus()
        val manager = getSystemService(MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        startActivityForResult(manager.createScreenCaptureIntent(), 101)
    }

    @Deprecated("Activity result compatibility")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == 4102) {
            val uri = pendingInstallUri
            pendingInstallUri = null
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O || packageManager.canRequestPackageInstalls()) {
                if (uri != null) openInstaller(uri)
            } else Toast.makeText(this, "A permissão de instalação não foi concedida.", Toast.LENGTH_LONG).show()
            return
        }
        if (requestCode == 102) {
            if (Build.VERSION.SDK_INT < 23 || Settings.canDrawOverlays(this)) checkAudioPermissionAfterOverlay()
            else { prefs.edit().putString("clip_status", "Desativado").putString("clip_error", "Permissão da bolinha não concedida.").apply(); refreshHomeStatus() }
            return
        }
        if (requestCode != 101) return
        if (resultCode == RESULT_OK && data != null) {
            val serviceIntent = Intent(this, RecordingService::class.java).apply {
                putExtra("code", resultCode)
                putExtra("data", data)
            }
            try {
                if (Build.VERSION.SDK_INT >= 26) startForegroundService(serviceIntent) else startService(serviceIntent)
            } catch (e: Exception) {
                prefs.edit().putString("clip_status", "Erro").putString("clip_error", e.message ?: "Não foi possível iniciar o Clipador.").apply()
            }
        } else prefs.edit().putString("clip_status", "Desativado").putString("clip_error", "Autorização de captura cancelada.").apply()
        refreshHomeStatus()
    }

    private fun checkAudioPermissionAfterOverlay() {
        if (Build.VERSION.SDK_INT >= 23 && checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            pendingRecording = true
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 201)
        } else launchProjection()
    }

    private fun stopRecording() {
        try { startService(Intent(this, RecordingService::class.java).setAction(RecordingService.ACTION_STOP)) }
        catch (e: Exception) { prefs.edit().putString("clip_error", e.message ?: "Não foi possível desativar o Clipador.").apply() }
    }

    private fun showSettings() {
        startPage("settings", "Ajustes")
        val intro = card().apply {
            addView(label("CONFIGURAÇÃO DO CLIP REPLAY", 11f, red, true))
            space(this, 7)
            addView(label("Ajuste o equilíbrio entre qualidade e desempenho.", 13f, muted))
        }
        root.addView(intro, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = 12 })

        setting("Resolução do Clip", "${prefs.getInt("clip_resolution", 720)}p • 30 FPS") {
            choose("Resolução do Clip", arrayOf("720p • recomendado", "540p • mais leve")) { index ->
                prefs.edit().putInt("clip_resolution", if (index == 0) 720 else 540).apply()
                showSettings()
            }
        }
        setting("Qualidade de vídeo", if (prefs.getInt("clip_bitrate", 2_800_000) >= 3_300_000) "Alta · VIP" else "Equilibrada · grátis") {
            if (prefs.getBoolean("vip_verified", false)) {
                choose("Qualidade de vídeo", arrayOf("Equilibrada", "Alta · VIP")) { index ->
                    prefs.edit().putInt("clip_bitrate", if (index == 0) 2_800_000 else 3_600_000).apply()
                    showSettings()
                }
            } else showVip()
        }
        setting("Tamanho da bolinha", "${prefs.getInt("bubble_size", 42)} dp • arraste para mover") {
            choose("Tamanho da bolinha", arrayOf("Pequena • 38 dp", "Compacta • 42 dp", "Média • 48 dp")) { index ->
                val size = when (index) { 0 -> 38; 2 -> 48; else -> 42 }
                prefs.edit().putInt("bubble_size", size).apply()
                Toast.makeText(this, "O novo tamanho será aplicado ao reativar o Clipador.", Toast.LENGTH_LONG).show()
                showSettings()
            }
        }

        val audio = card().apply {
            addView(label("ÁUDIO DO JOGO", 11f, red, true))
            space(this, 6)
            addView(label("Captura interna em AAC. O microfone não é utilizado. Alguns jogos bloqueiam a captura de áudio.", 13f, muted))
        }
        root.addView(audio, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = 12 })
        val buffer = card().apply {
            addView(label("BUFFER TEMPORÁRIO", 11f, red, true))
            space(this, 6)
            addView(label("Últimos 30 segundos em memória, com limite de uso. O MP4 só é criado quando você toca na bolinha.", 13f, muted))
        }
        root.addView(buffer, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = 12 })
        root.addView(actionButton("RESTAURAR POSIÇÃO DA BOLINHA", true) {
            prefs.edit().remove("bubble_x").remove("bubble_y").apply()
            Toast.makeText(this, "A posição padrão será aplicada ao reativar.", Toast.LENGTH_SHORT).show()
        }, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = 9 })
        root.addView(actionButton("PERMISSÃO DE SOBREPOSIÇÃO", true) {
            if (Build.VERSION.SDK_INT >= 23) startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
        }, LinearLayout.LayoutParams(-1, -2))
        space(root, 12)
        root.addView(label("DICA: mantenha a bolinha pressionada e arraste para posicioná-la onde não atrapalhe os controles do jogo.", 11f, muted))
    }

    private fun showVip() {
        startPage("vip", "Sakano VIP")
        val verified = prefs.getBoolean("vip_verified", false)
        val hero = card().apply {
            setPadding(20, 20, 20, 20)
            background = GradientDrawable(GradientDrawable.Orientation.TL_BR,
                intArrayOf(Color.rgb(61, 42, 19), Color.rgb(27, 25, 24))).apply {
                cornerRadius = 20f
                setStroke(1, Color.rgb(133, 99, 48))
            }
            addView(label("SAKANO VIP", 11f, Color.rgb(255, 204, 105), true))
            space(this, 8)
            addView(label(if (verified) "VIP ativado" else "Mais controle. Mais opções.", 21f, white, true))
            space(this, 7)
            addView(label(if (verified) "Sua assinatura VIP foi reconhecida neste dispositivo." else "Um plano opcional para apoiar o projeto e liberar recursos extras.", 13f, Color.rgb(207, 195, 174)))
        }
        root.addView(hero, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = 12 })

        val included = card()
        included.addView(label("RECURSOS VIP", 11f, Color.rgb(255, 204, 105), true))
        space(included, 10)
        fun benefit(name: String, description: String) {
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
            val tick = label("✦", 17f, Color.rgb(255, 204, 105), true)
            row.addView(tick, LinearLayout.LayoutParams(28, -2))
            val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            col.addView(label(name, 14f, white, true))
            col.addView(label(description, 11f, muted))
            row.addView(col, LinearLayout.LayoutParams(0, -2, 1f))
            included.addView(row)
            space(included, 12)
        }
        benefit("Qualidade alta", "Bitrate maior para clips mais nítidos, se o aparelho suportar.")
        benefit("Temas exclusivos", "Personalização visual da interface e da bolinha — em desenvolvimento.")
        benefit("Apoio ao projeto", "Ajude a manter o Sakano FF evoluindo.")
        root.addView(included, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = 12 })

        val free = card()
        free.addView(label("PLANO GRATUITO", 11f, green, true))
        space(free, 7)
        free.addView(label("O Clip Replay de 30 segundos, 720p equilibrado, áudio interno compatível e biblioteca continuam gratuitos.", 13f, muted))
        root.addView(free, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = 12 })

        if (verified) {
            root.addView(actionButton("VIP ATIVO", true) { Toast.makeText(this, "Seu VIP está ativo.", Toast.LENGTH_SHORT).show() }, LinearLayout.LayoutParams(-1, -2))
        } else {
            root.addView(actionButton("COMPRAR VIP", false) {
                AlertDialog.Builder(this, AlertDialog.THEME_DEVICE_DEFAULT_DARK)
                    .setTitle("Compras VIP ainda não ativadas")
                    .setMessage("Para receber pagamentos reais com segurança, o Sakano FF precisa ser publicado no Google Play, ter um produto de assinatura configurado no Play Console e validar cada compra. Não existe cobrança ativa nesta versão.")
                    .setPositiveButton("Entendi", null)
                    .show()
            }, LinearLayout.LayoutParams(-1, -2))
            space(root, 8)
            root.addView(label("A compra ainda não está disponível. Não faça pagamentos por links externos ou transferências nesta versão. O acesso VIP só será liberado após validação oficial da compra.", 11f, muted).apply { textAlignment = View.TEXT_ALIGNMENT_CENTER })
        }
    }

    private fun audioModeLabel(): String = when (prefs.getString("audio_mode", "none")) {
        "mic" -> "Microfone"
        "internal" -> "Áudio interno"
        else -> "Sem áudio"
    }

    private fun setting(title: String, value: String, action: () -> Unit) {
        val panel = card()
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val textCol = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        textCol.addView(label(title, 15f, white, true))
        textCol.addView(label(value, 12f, muted))
        row.addView(textCol, LinearLayout.LayoutParams(0, -2, 1f))
        row.addView(label("›", 28f, red, true))
        panel.addView(row)
        panel.setOnClickListener { action() }
        val lp = LinearLayout.LayoutParams(-1, -2); lp.bottomMargin = 10
        root.addView(panel, lp)
    }

    private fun choose(title: String, options: Array<String>, selected: (Int) -> Unit) {
        AlertDialog.Builder(this, AlertDialog.THEME_DEVICE_DEFAULT_DARK).setTitle(title)
            .setItems(options) { _, index -> selected(index) }.setNegativeButton("Cancelar", null).show()
    }

    private fun getVideos(): List<VideoItem> {
        val result = mutableListOf<VideoItem>()
        if (Build.VERSION.SDK_INT >= 29) {
            val collection = MediaStore.Video.Media.EXTERNAL_CONTENT_URI
            val projection = arrayOf(MediaStore.Video.Media._ID, MediaStore.Video.Media.DISPLAY_NAME, MediaStore.Video.Media.SIZE, MediaStore.Video.Media.DATE_ADDED, MediaStore.Video.Media.DURATION)
            try {
                contentResolver.query(collection, projection, "${MediaStore.Video.Media.RELATIVE_PATH}=?", arrayOf("Movies/Sakano FF/Clips/"), "${MediaStore.Video.Media.DATE_ADDED} DESC")?.use { c ->
                    while (c.moveToNext()) {
                        val uri = Uri.withAppendedPath(collection, c.getLong(0).toString())
                        result.add(VideoItem(uri, c.getString(1) ?: "Vídeo", c.getLong(2), c.getLong(3), c.getLong(4)))
                    }
                }
            } catch (_: Exception) {}
        } else {
            val dir = java.io.File(android.os.Environment.getExternalStoragePublicDirectory(android.os.Environment.DIRECTORY_MOVIES), "Sakano FF/Clips")
            dir.listFiles()?.filter { it.extension.equals("mp4", true) }?.sortedByDescending { it.lastModified() }?.forEach { file ->
                val uri = androidx.core.content.FileProvider.getUriForFile(this, "com.sakano.ff.provider", file)
                result.add(VideoItem(uri, file.name, file.length(), file.lastModified() / 1000, 0))
            }
        }
        return result
    }

    private fun showVideos() {
        startPage("videos", "Biblioteca")
        val videos = getVideos()
        val summary = card().apply {
            addView(label("SEUS VÍDEOS", 11f, red, true))
            space(this, 5)
            addView(label("${videos.size} ${if (videos.size == 1) "Clip salvo" else "Clips salvos"}", 19f, white, true))
            addView(label("Armazenados em Movies/Sakano FF/Clips", 12f, muted))
        }
        root.addView(summary, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = 14 })
        if (videos.isEmpty()) {
            val empty = card().apply {
                gravity = Gravity.CENTER_HORIZONTAL
                setPadding(22, 30, 22, 30)
                addView(label("▣", 42f, red, true).apply { gravity = Gravity.CENTER })
                space(this, 12)
                addView(label("Sua biblioteca está pronta", 18f, white, true).apply { gravity = Gravity.CENTER })
                space(this, 5)
                addView(label("Quando você salvar seu primeiro Clip pela bolinha, ele aparecerá aqui para assistir ou compartilhar.", 13f, muted).apply { gravity = Gravity.CENTER; textAlignment = android.view.View.TEXT_ALIGNMENT_CENTER })
                space(this, 18)
                addView(actionButton("●  ATIVAR CLIPADOR") { showHome() }, LinearLayout.LayoutParams(-1, -2))
            }
            root.addView(empty)
            return
        }
        videos.forEach { video ->
            val panel = card()
            panel.addView(label(video.name, 15f, white, true))
            space(panel, 5)
            val date = SimpleDateFormat("dd/MM/yyyy HH:mm", Locale.getDefault()).format(Date(video.date * 1000))
            panel.addView(label("${video.size / 1024 / 1024} MB  •  $date  •  ${formatDuration(video.duration)}", 11f, muted))
            space(panel, 12)
            panel.addView(actionButton("▶  ASSISTIR") {
                startActivity(Intent(this, PlaybackActivity::class.java).putExtra("uri", video.uri.toString()))
            })
            space(panel, 7)
            panel.addView(actionButton("↗  COMPARTILHAR", true) {
                try {
                    val send = Intent(Intent.ACTION_SEND).apply { type = "video/mp4"; putExtra(Intent.EXTRA_STREAM, video.uri); addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION) }
                    startActivity(Intent.createChooser(send, "Compartilhar vídeo"))
                } catch (_: Exception) { Toast.makeText(this, "Não foi possível compartilhar este vídeo.", Toast.LENGTH_SHORT).show() }
            })
            space(panel, 7)
            panel.addView(actionButton("EXCLUIR VÍDEO", true) {
                AlertDialog.Builder(this, AlertDialog.THEME_DEVICE_DEFAULT_DARK).setTitle("Excluir vídeo?")
                    .setMessage(video.name).setNegativeButton("Cancelar", null)
                    .setPositiveButton("Excluir") { _, _ ->
                        try { contentResolver.delete(video.uri, null, null); Toast.makeText(this, "Vídeo excluído.", Toast.LENGTH_SHORT).show(); showVideos() }
                        catch (_: Exception) { Toast.makeText(this, "Não foi possível excluir.", Toast.LENGTH_LONG).show() }
                    }.show()
            })
            root.addView(panel, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = 12 })
        }
    }

    private fun socialIconButton(drawableId: Int, description: String, url: String, tint: Int) {
        val icon = ImageView(this).apply {
            setImageResource(drawableId)
            contentDescription = description
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            setPadding(9, 9, 9, 9)
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                if (description == "Instagram") {
                    colors = intArrayOf(Color.rgb(131, 58, 180), Color.rgb(225, 48, 108), Color.rgb(252, 175, 69))
                    orientation = GradientDrawable.Orientation.TL_BR
                } else {
                    setColor(tint)
                }
                setStroke(0, Color.TRANSPARENT)
            }
            isClickable = true
            isFocusable = true
            elevation = 5f
            setOnClickListener {
                try { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
                catch (_: Exception) { Toast.makeText(this@MainActivity, "Não foi possível abrir o link.", Toast.LENGTH_SHORT).show() }
            }
        }
        val lp = LinearLayout.LayoutParams(96, 96).apply { leftMargin = 16; rightMargin = 16 }
        socialIconsRow?.addView(icon, lp)
    }

    private var socialIconsRow: LinearLayout? = null

    private fun showAbout() {
        startPage("about", "Sobre o Sakano FF")
        val hero = card().apply {
            setPadding(20, 22, 20, 22)
            addView(label("SAKANO FF 4.1.2", 22f, white, true))
            space(this, 7)
            addView(label("CLIP REPLAY LEVE PARA JOGOS", 10f, red, true))
            space(this, 13)
            addView(label("Um Clip Replay Android que mantém os últimos 30 segundos temporariamente disponíveis e salva um MP4 somente quando você toca na bolinha.", 14f, muted))
        }
        root.addView(hero, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = 12 })

        val mission = card()
        mission.addView(label("NOSSA PROPOSTA", 11f, red, true))
        space(mission, 8)
        mission.addView(label("Clips rápidos, áudio interno do jogo e foco em baixo consumo, sem gravação completa salva.", 13f, muted))
        root.addView(mission, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = 12 })

        val features = card()
        features.addView(label("RECURSOS", 11f, red, true))
        space(features, 8)
        features.addView(label("• Buffer temporário de 30 segundos\n• Bolinha flutuante para salvar o Clip\n• Áudio interno em AAC quando permitido pelo jogo\n• Vídeo H.264 em 720p e 30 FPS", 13f, muted))
        root.addView(features, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = 22 })

        val socialArea = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(0, 12, 0, 18)
        }
        socialArea.addView(label("SIGA O SAKANO FF", 11f, muted, true).apply { gravity = Gravity.CENTER })
        space(socialArea, 16)
        socialIconsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        socialArea.addView(socialIconsRow)
        socialIconButton(R.drawable.ic_youtube_social, "YouTube", "https://youtube.com/@sakanoffz?feature=shared", Color.rgb(210, 35, 48))
        socialIconButton(R.drawable.ic_instagram_social, "Instagram", "https://www.instagram.com/sakanoffz?gwpx=MXU2ZW0yc20zMDUzNw==", Color.rgb(155, 65, 145))
        root.addView(socialArea, LinearLayout.LayoutParams(-1, -2))
        val footer = label("SAKANO FF  •  DESENVOLVIMENTO EM ANDAMENTO", 10f, muted, true).apply { gravity = Gravity.CENTER }
        root.addView(footer, LinearLayout.LayoutParams(-1, -2).apply { topMargin = 4; bottomMargin = 18 })
    }

}
