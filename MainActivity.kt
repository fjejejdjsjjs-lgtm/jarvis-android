package com.jarvis.assistant

import android.Manifest
import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.util.Base64
import android.view.LayoutInflater
import android.view.View
import android.view.animation.LinearInterpolator
import android.view.inputmethod.EditorInfo
import android.widget.Button
import android.widget.EditText
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.camera.core.CameraSelector
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.util.Locale

class MainActivity : AppCompatActivity(), TextToSpeech.OnInitListener {

    private lateinit var settings: SettingsStore
    private lateinit var aiEngine: HybridAiEngine

    private lateinit var cameraPreview: PreviewView
    private lateinit var tvStatus: TextView
    private lateinit var tvChatLog: TextView
    private lateinit var chatScroll: ScrollView
    private lateinit var orbCore: TextView
    private lateinit var ringOuter: View
    private lateinit var ringMid: View
    private lateinit var btnLiveMode: Button
    private lateinit var btnCamera: Button
    private lateinit var btnFlipCam: Button
    private lateinit var btnVisionScan: Button
    private lateinit var btnSettings: Button
    private lateinit var btnBubble: Button
    private lateinit var etCommand: EditText
    private lateinit var btnSend: Button

    private var speechRecognizer: SpeechRecognizer? = null
    private var tts: TextToSpeech? = null
    private var ttsReady = false

    private var isListening = false
    private var isLiveMode = false
    private var isCameraOn = false
    private var useFrontCamera = true
    private var cameraProvider: ProcessCameraProvider? = null
    private var bubbleRunning = false

    private val mainHandler = Handler(Looper.getMainLooper())

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { results ->
        val micGranted = results[Manifest.permission.RECORD_AUDIO] == true
        val camGranted = results[Manifest.permission.CAMERA] == true
        if (micGranted) {
            appendLog("Sistema", "Micrófono listo.")
        }
        if (camGranted && isCameraOn) {
            bindCamera()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        settings = SettingsStore(this)
        aiEngine = HybridAiEngine(settings)

        bindViews()
        setupReactorAnimations()
        setupSpeechRecognizer()
        tts = TextToSpeech(this, this)

        requestBasePermissions()
        setupClickListeners()

        if (!settings.hasAnyApiKey()) {
            mainHandler.postDelayed({ showSettingsDialog() }, 600)
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (intent.getBooleanExtra("AUTO_LISTEN", false)) {
            mainHandler.postDelayed({ startListening() }, 300)
        }
    }

    private fun bindViews() {
        cameraPreview = findViewById(R.id.cameraPreview)
        tvStatus = findViewById(R.id.tvStatus)
        tvChatLog = findViewById(R.id.tvChatLog)
        chatScroll = findViewById(R.id.chatScroll)
        orbCore = findViewById(R.id.orbCore)
        ringOuter = findViewById(R.id.ringOuter)
        ringMid = findViewById(R.id.ringMid)
        btnLiveMode = findViewById(R.id.btnLiveMode)
        btnCamera = findViewById(R.id.btnCamera)
        btnFlipCam = findViewById(R.id.btnFlipCam)
        btnVisionScan = findViewById(R.id.btnVisionScan)
        btnSettings = findViewById(R.id.btnSettings)
        btnBubble = findViewById(R.id.btnBubble)
        etCommand = findViewById(R.id.etCommand)
        btnSend = findViewById(R.id.btnSend)
    }

    private fun setupReactorAnimations() {
        ObjectAnimator.ofFloat(ringOuter, View.SCALE_X, 0.96f, 1.05f).apply {
            duration = 1800
            repeatMode = ValueAnimator.REVERSE
            repeatCount = ValueAnimator.INFINITE
            interpolator = LinearInterpolator()
            start()
        }
        ObjectAnimator.ofFloat(ringOuter, View.SCALE_Y, 0.96f, 1.05f).apply {
            duration = 1800
            repeatMode = ValueAnimator.REVERSE
            repeatCount = ValueAnimator.INFINITE
            interpolator = LinearInterpolator()
            start()
        }
    }

    private fun requestBasePermissions() {
        val needed = mutableListOf<String>()
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            needed.add(Manifest.permission.RECORD_AUDIO)
        }
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            needed.add(Manifest.permission.CAMERA)
        }
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED) {
            needed.add(Manifest.permission.READ_CONTACTS)
        }
        if (needed.isNotEmpty()) {
            permissionLauncher.launch(needed.toTypedArray())
        }
    }

    private fun setupClickListeners() {
        orbCore.setOnClickListener {
            if (isListening) {
                stopListening()
            } else {
                tts?.stop()
                startListening()
            }
        }

        btnLiveMode.setOnClickListener {
            isLiveMode = !isLiveMode
            btnLiveMode.text = if (isLiveMode) "VIVO: ON" else "VIVO: OFF"
            btnLiveMode.setBackgroundResource(
                if (isLiveMode) R.drawable.bg_hud_btn_active else R.drawable.bg_hud_btn
            )
            if (isLiveMode) {
                tvStatus.text = "MODO VIVO ACTIVO • CONVERSACIÓN CONTINUA"
                startListening()
            } else {
                stopListening()
                tvStatus.text = "LISTO • MODO HÍBRIDO"
            }
        }

        btnCamera.setOnClickListener {
            isCameraOn = !isCameraOn
            if (isCameraOn) {
                if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
                    bindCamera()
                } else {
                    permissionLauncher.launch(arrayOf(Manifest.permission.CAMERA))
                }
            } else {
                stopCamera()
            }
        }

        btnFlipCam.setOnClickListener {
            useFrontCamera = !useFrontCamera
            if (isCameraOn) {
                bindCamera()
            } else {
                Toast.makeText(this, "Activa primero la cámara", Toast.LENGTH_SHORT).show()
            }
        }

        btnVisionScan.setOnClickListener {
            if (!isCameraOn) {
                isCameraOn = true
                if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
                    bindCamera()
                    mainHandler.postDelayed({
                        processUserPrompt("Describe qué ves en mi cámara ahora mismo.", forceVision = true)
                    }, 900)
                } else {
                    permissionLauncher.launch(arrayOf(Manifest.permission.CAMERA))
                }
            } else {
                processUserPrompt("Describe qué ves en mi cámara ahora mismo.", forceVision = true)
            }
        }

        btnSettings.setOnClickListener { showSettingsDialog() }

        btnBubble.setOnClickListener { toggleFloatingBubble() }

        btnSend.setOnClickListener { sendTextCommand() }
        etCommand.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_SEND) {
                sendTextCommand()
                true
            } else {
                false
            }
        }
    }

    private fun sendTextCommand() {
        val text = etCommand.text.toString().trim()
        if (text.isEmpty()) return
        etCommand.setText("")
        processUserPrompt(text, forceVision = false)
    }

    /* ===================== CÁMARA EN TIEMPO REAL ===================== */
    private fun bindCamera() {
        cameraPreview.visibility = View.VISIBLE
        btnCamera.setBackgroundResource(R.drawable.bg_hud_btn_active)
        btnCamera.text = "CAM: ON"
        tvStatus.text = "VISIÓN EN VIVO ACTIVA"

        val providerFuture = ProcessCameraProvider.getInstance(this)
        providerFuture.addListener({
            try {
                cameraProvider = providerFuture.get()
                val preview = Preview.Builder().build().also {
                    it.setSurfaceProvider(cameraPreview.surfaceProvider)
                }
                val selector = if (useFrontCamera) {
                    CameraSelector.DEFAULT_FRONT_CAMERA
                } else {
                    CameraSelector.DEFAULT_BACK_CAMERA
                }
                cameraProvider?.unbindAll()
                cameraProvider?.bindToLifecycle(this, selector, preview)
            } catch (e: Exception) {
                appendLog("Sistema", "No se pudo abrir la cámara: ${e.message}")
            }
        }, ContextCompat.getMainExecutor(this))
    }

    private fun stopCamera() {
        cameraProvider?.unbindAll()
        cameraPreview.visibility = View.GONE
        btnCamera.setBackgroundResource(R.drawable.bg_hud_btn)
        btnCamera.text = "CÁMARA"
        tvStatus.text = "LISTO • MODO HÍBRIDO"
    }

    private fun captureCameraBase64(): String? {
        if (!isCameraOn || cameraPreview.visibility != View.VISIBLE) return null
        val bmp = cameraPreview.bitmap ?: return null
        val maxSide = 640f
        val scale = minOf(maxSide / bmp.width, maxSide / bmp.height, 1f)
        val resized = Bitmap.createScaledBitmap(
            bmp,
            (bmp.width * scale).toInt().coerceAtLeast(1),
            (bmp.height * scale).toInt().coerceAtLeast(1),
            true
        )
        val out = ByteArrayOutputStream()
        resized.compress(Bitmap.CompressFormat.JPEG, 70, out)
        return Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
    }

    /* ===================== VOZ (RECONOCIMIENTO + SÍNTESIS GRATIS) ===================== */
    private fun setupSpeechRecognizer() {
        if (!SpeechRecognizer.isRecognitionAvailable(this)) {
            appendLog("Sistema", "Reconocimiento de voz no disponible en este dispositivo.")
            return
        }
        speechRecognizer = SpeechRecognizer.createSpeechRecognizer(this).apply {
            setRecognitionListener(object : RecognitionListener {
                override fun onReadyForSpeech(params: Bundle?) {
                    isListening = true
                    orbCore.text = "ESCUCHO"
                    tvStatus.text = "ESCUCHANDO TU VOZ..."
                }

                override fun onBeginningOfSpeech() {}

                override fun onRmsChanged(rmsdB: Float) {
                    val norm = ((rmsdB + 2f) / 14f).coerceIn(0f, 1f)
                    val s = 1f + norm * 0.25f
                    orbCore.scaleX = s
                    orbCore.scaleY = s
                }

                override fun onBufferReceived(buffer: ByteArray?) {}

                override fun onEndOfSpeech() {
                    isListening = false
                    orbCore.scaleX = 1f
                    orbCore.scaleY = 1f
                    orbCore.text = "PENSANDO"
                }

                override fun onError(error: Int) {
                    isListening = false
                    orbCore.scaleX = 1f
                    orbCore.scaleY = 1f
                    orbCore.text = "HABLAR"
                    if (isLiveMode && (error == SpeechRecognizer.ERROR_NO_MATCH || error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT)) {
                        mainHandler.postDelayed({ if (isLiveMode) startListening() }, 700)
                    } else {
                        tvStatus.text = "LISTO • TOCA HABLAR"
                    }
                }

                override fun onResults(results: Bundle?) {
                    isListening = false
                    val spoken = results
                        ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                        ?.firstOrNull()
                        .orEmpty()
                    if (spoken.isNotBlank()) {
                        processUserPrompt(spoken, forceVision = false)
                    } else if (isLiveMode) {
                        mainHandler.postDelayed({ startListening() }, 600)
                    } else {
                        orbCore.text = "HABLAR"
                    }
                }

                override fun onPartialResults(partialResults: Bundle?) {}
                override fun onEvent(eventType: Int, params: Bundle?) {}
            })
        }
    }

    private fun startListening() {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            permissionLauncher.launch(arrayOf(Manifest.permission.RECORD_AUDIO))
            return
        }
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, "es-MX")
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, false)
        }
        try {
            speechRecognizer?.startListening(intent)
        } catch (_: Exception) {
            orbCore.text = "HABLAR"
        }
    }

    private fun stopListening() {
        isListening = false
        try {
            speechRecognizer?.stopListening()
        } catch (_: Exception) {
        }
        orbCore.scaleX = 1f
        orbCore.scaleY = 1f
        orbCore.text = "HABLAR"
    }

    override fun onInit(status: Int) {
        if (status == TextToSpeech.SUCCESS) {
            tts?.language = Locale("es", "MX")
            tts?.setPitch(0.95f)
            tts?.setSpeechRate(1.04f)
            tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(utteranceId: String?) {
                    mainHandler.post {
                        orbCore.text = "HABLANDO"
                        tvStatus.text = "J.A.R.V.I.S. HABLANDO..."
                    }
                }

                override fun onDone(utteranceId: String?) {
                    mainHandler.post {
                        orbCore.text = "HABLAR"
                        if (isLiveMode) {
                            tvStatus.text = "MODO VIVO • ESCUCHANDO..."
                            mainHandler.postDelayed({ if (isLiveMode) startListening() }, 450)
                        } else {
                            tvStatus.text = "LISTO • MODO HÍBRIDO"
                        }
                    }
                }

                @Deprecated("Deprecated in Java")
                override fun onError(utteranceId: String?) {
                    mainHandler.post { orbCore.text = "HABLAR" }
                }
            })
            ttsReady = true
        }
    }

    private fun speak(text: String) {
        if (!ttsReady || text.isBlank()) return
        tts?.speak(text, TextToSpeech.QUEUE_FLUSH, null, "jarvis_${System.currentTimeMillis()}")
    }

    /* ===================== CEREBRO HÍBRIDO + ACCIONES ===================== */
    private fun shouldAttachVision(prompt: String, forceVision: Boolean): Boolean {
        if (!isCameraOn) return false
        if (forceVision) return true
        val lower = prompt.lowercase()
        val keywords = listOf(
            "ves", "mira", "observa", "cámara", "camara", "enfrente",
            "tengo en la mano", "qué es esto", "que es esto", "lee esto",
            "color", "objeto", "cómo me veo", "como me veo", "identifica"
        )
        return keywords.any { lower.contains(it) }
    }

    private fun processUserPrompt(prompt: String, forceVision: Boolean) {
        appendLog(settings.userName, prompt)
        orbCore.text = "PROCESO"
        tvStatus.text = "CONECTANDO CON IA HÍBRIDA..."

        val imageBase64 = if (shouldAttachVision(prompt, forceVision)) captureCameraBase64() else null
        val screenSummary = JarvisAccessibilityService.instance?.readScreenSummary()

        lifecycleScope.launch {
            val firstReply = withContext(Dispatchers.IO) {
                aiEngine.ask(prompt, imageBase64 = imageBase64, screenSummary = screenSummary)
            }

            var activeReply = firstReply
            var activeParsed = ActionExecutor.parseResponse(activeReply.text)

            // Si la IA pidió búsqueda web en tiempo real, la ejecutamos y devolvemos los datos vivos
            if (activeParsed.actionType == "BUSCAR_WEB") {
                val query = activeParsed.args.getOrNull(0) ?: prompt
                tvStatus.text = "BUSCANDO EN INTERNET: $query"
                val webData = withContext(Dispatchers.IO) {
                    WebSearchTool.searchLive(query)
                }
                val webReply = withContext(Dispatchers.IO) {
                    aiEngine.ask(prompt, imageBase64 = null, screenSummary = null, extraWebContext = webData)
                }
                activeReply = webReply
                activeParsed = ActionExecutor.parseResponse(webReply.text)
            }

            val finalReply = activeReply
            val finalParsed = activeParsed
            val resolvedAction = finalParsed.actionType

            tvStatus.text = "MOTOR ACTIVO: ${finalReply.providerUsed}"

            val finalSpeech = finalParsed.spokenText.ifBlank { "Listo, ejecutando orden." }
            appendLog("J.A.R.V.I.S. [${finalReply.providerUsed}]", finalSpeech)
            speak(finalSpeech)

            if (resolvedAction != null && resolvedAction != "BUSCAR_WEB") {
                val actionNote = ActionExecutor.execute(this@MainActivity, resolvedAction, finalParsed.args)
                if (actionNote.isNotBlank()) {
                    appendLog("Acción", actionNote)
                }
            }
        }
    }

    private fun toggleFloatingBubble() {
        if (!Settings.canDrawOverlays(this)) {
            Toast.makeText(this, "Permite mostrar J.A.R.V.I.S. sobre otras apps", Toast.LENGTH_LONG).show()
            val intent = Intent(
                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                Uri.parse("package:$packageName")
            )
            startActivity(intent)
            return
        }
        val svcIntent = Intent(this, JarvisOverlayService::class.java)
        if (bubbleRunning) {
            stopService(svcIntent)
            bubbleRunning = false
            btnBubble.text = "FLOTAR"
            appendLog("Sistema", "Burbuja flotante desactivada.")
        } else {
            startService(svcIntent)
            bubbleRunning = true
            btnBubble.text = "OCULTAR"
            appendLog("Sistema", "Burbuja flotante activa. Ya puedes salir a otras apps y tocar el núcleo flotante.")
        }
    }

    private fun showSettingsDialog() {
        val view = LayoutInflater.from(this).inflate(R.layout.dialog_settings, null)
        val etGroq = view.findViewById<EditText>(R.id.etGroqKey)
        val etGemini = view.findViewById<EditText>(R.id.etGeminiKey)
        val etOpenRouter = view.findViewById<EditText>(R.id.etOpenRouterKey)
        val etName = view.findViewById<EditText>(R.id.etUserName)
        val btnAcc = view.findViewById<Button>(R.id.btnOpenAccessibility)
        val btnOverlay = view.findViewById<Button>(R.id.btnOpenOverlay)

        etGroq.setText(settings.groqKey)
        etGemini.setText(settings.geminiKey)
        etOpenRouter.setText(settings.openRouterKey)
        etName.setText(settings.userName)

        btnAcc.setOnClickListener {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        }
        btnOverlay.setOnClickListener {
            startActivity(
                Intent(
                    Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:$packageName")
                )
            )
        }

        AlertDialog.Builder(this)
            .setTitle("Ajustes de J.A.R.V.I.S.")
            .setView(view)
            .setPositiveButton("Guardar") { _, _ ->
                settings.groqKey = etGroq.text.toString()
                settings.geminiKey = etGemini.text.toString()
                settings.openRouterKey = etOpenRouter.text.toString()
                settings.userName = etName.text.toString()
                Toast.makeText(this, "Configuración guardada", Toast.LENGTH_SHORT).show()
                tvStatus.text = if (settings.hasAnyApiKey()) "CEREBRO HÍBRIDO LISTO" else "FALTA API KEY"
            }
            .setNegativeButton("Cerrar", null)
            .show()
    }

    private fun appendLog(sender: String, message: String) {
        val current = tvChatLog.text.toString()
        val updated = "$current\n\n$sender: $message"
        tvChatLog.text = updated
        chatScroll.post { chatScroll.fullScroll(View.FOCUS_DOWN) }
    }

    override fun onDestroy() {
        speechRecognizer?.destroy()
        tts?.stop()
        tts?.shutdown()
        super.onDestroy()
    }
}
