package com.onyx.screen

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.ContentValues
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.drawable.Icon
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.AudioManager
import android.media.MediaRecorder
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.os.StatFs
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.provider.MediaStore
import kotlinx.coroutines.flow.MutableStateFlow
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

enum class Mode(val titulo: String, val descricao: String) {
    SCREEN("Só tela", "Vídeo da tela, sem áudio"),
    SCREEN_MIC("Tela + microfone", "Vídeo da tela e a sua voz no mesmo arquivo"),
    AUDIO("Reunião (só áudio)", "Só áudio, ideal para o Google Meet no viva-voz"),
    SEPARATE("Tela + áudio separados", "Dois arquivos: vídeo sem som e áudio, para juntar depois")
}

object RecorderState {
    val recording = MutableStateFlow(false)
    val paused = MutableStateFlow(false)
    val countdown = MutableStateFlow(0)
    val message = MutableStateFlow<String?>(null)
    val lastUri = MutableStateFlow<Uri?>(null)
    val lastMime = MutableStateFlow("video/mp4")
}

class RecorderService : Service() {

    private val handler = Handler(Looper.getMainLooper())
    private var cfg = Config()

    private var recorder: MediaRecorder? = null
    private var audioRecorder: MediaRecorder? = null
    private var projection: MediaProjection? = null
    private var display: VirtualDisplay? = null
    private var pfd: ParcelFileDescriptor? = null
    private var audioPfd: ParcelFileDescriptor? = null
    private var uri: Uri? = null
    private var audioUri: Uri? = null
    private var mimeAtual = "video/mp4"
    private var pastaSalva = ""
    private var pendingIntent: Intent? = null
    private var speakerAntes: Boolean? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> iniciar(intent)
            ACTION_STOP -> parar()
            ACTION_PAUSE -> alternarPausa()
        }
        return START_NOT_STICKY
    }

    // ---------------------------------------------------------------- início

    private fun iniciar(intent: Intent) {
        if (recorder != null || pendingIntent != null) return
        cfg = Settings.load(this)
        val mode = Mode.valueOf(intent.getStringExtra(EXTRA_MODE) ?: Mode.SCREEN.name)
        val audioOnly = mode == Mode.AUDIO
        val comMic = mode != Mode.SCREEN

        var tipo = 0
        if (!audioOnly) tipo = tipo or ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
        if (comMic) tipo = tipo or ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE

        try {
            startForeground(NOTIF_ID, montarNotificacao("Preparando...", false, false), tipo)
        } catch (e: Exception) {
            falhar("Não foi possível iniciar: ${e.message}")
            return
        }

        try {
            val livre = StatFs(Environment.getExternalStorageDirectory().path).availableBytes
            if (livre < 200L * 1024 * 1024) {
                falhar("Pouco espaço livre no celular (menos de 200 MB).")
                return
            }
        } catch (_: Exception) {
        }

        val segundos = cfg.countdownSeconds
        if (segundos > 0) {
            pendingIntent = intent
            RecorderState.message.value = null
            RecorderState.countdown.value = segundos
            atualizarNotificacao("Começa em $segundos...", false, false)
            handler.postDelayed(object : Runnable {
                var restante = segundos
                override fun run() {
                    restante--
                    if (restante <= 0) {
                        RecorderState.countdown.value = 0
                        val i = pendingIntent
                        pendingIntent = null
                        if (i != null) comecar(i, mode)
                    } else {
                        RecorderState.countdown.value = restante
                        atualizarNotificacao("Começa em $restante...", false, false)
                        handler.postDelayed(this, 1000)
                    }
                }
            }, 1000)
        } else {
            comecar(intent, mode)
        }
    }

    private fun prefixo(): String =
        cfg.prefix.trim().replace(Regex("[^A-Za-z0-9_-]"), "_").ifBlank { "Onyx" }

    private fun criarSaida(nome: String, audio: Boolean): Pair<Uri, ParcelFileDescriptor> {
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, nome + if (audio) ".m4a" else ".mp4")
            put(MediaStore.MediaColumns.MIME_TYPE, if (audio) "audio/mp4" else "video/mp4")
            put(
                MediaStore.MediaColumns.RELATIVE_PATH,
                if (audio) "Music/OnyxScreen" else "Movies/OnyxScreen"
            )
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val colecao = if (audio) MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
        else MediaStore.Video.Media.EXTERNAL_CONTENT_URI
        val u = contentResolver.insert(colecao, values) ?: error("Não foi possível criar o arquivo")
        val p = contentResolver.openFileDescriptor(u, "w") ?: error("Não foi possível abrir o arquivo")
        return u to p
    }

    private fun novoRecorder(): MediaRecorder =
        if (Build.VERSION.SDK_INT >= 31) MediaRecorder(this)
        else @Suppress("DEPRECATION") MediaRecorder()

    private fun configurarAudio(r: MediaRecorder) {
        r.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
        r.setAudioChannels(1)
        r.setAudioEncodingBitRate(cfg.audioBitrate)
        r.setAudioSamplingRate(cfg.sampleRateHz)
    }

    private fun comecar(intent: Intent, mode: Mode) {
        val audioOnly = mode == Mode.AUDIO
        val separado = mode == Mode.SEPARATE
        val comMic = mode != Mode.SCREEN
        val micNoVideo = mode == Mode.SCREEN_MIC
        try {
            val nome = prefixo() + "_" +
                SimpleDateFormat("yyyyMMdd_HHmmss", Locale.getDefault()).format(Date())
            pastaSalva = when {
                audioOnly -> "Music/OnyxScreen"
                separado -> "Movies/OnyxScreen (vídeo) e Music/OnyxScreen (áudio)"
                else -> "Movies/OnyxScreen"
            }
            mimeAtual = if (audioOnly) "audio/mp4" else "video/mp4"

            val principal = criarSaida(if (separado) nome + "_video" else nome, audioOnly)
            uri = principal.first
            pfd = principal.second
            if (separado) {
                val a = criarSaida(nome + "_audio", true)
                audioUri = a.first
                audioPfd = a.second
            }

            val r = novoRecorder()
            if (audioOnly || micNoVideo) r.setAudioSource(cfg.audioSource())
            if (!audioOnly) r.setVideoSource(MediaRecorder.VideoSource.SURFACE)
            r.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            r.setOutputFile(pfd!!.fileDescriptor)
            if (audioOnly || micNoVideo) configurarAudio(r)

            var w = 0
            var h = 0
            var dpi = 0
            if (!audioOnly) {
                val dm = resources.displayMetrics
                val (vw, vh) = cfg.videoSize(dm.widthPixels, dm.heightPixels)
                w = vw
                h = vh
                dpi = dm.densityDpi
                val usaHevc = cfg.hevc && hevcSuportado()
                r.setVideoEncoder(
                    if (usaHevc) MediaRecorder.VideoEncoder.HEVC else MediaRecorder.VideoEncoder.H264
                )
                r.setVideoSize(w, h)
                r.setVideoFrameRate(cfg.fpsValue)
                r.setVideoEncodingBitRate(cfg.videoBitrate(w, h, usaHevc))
            }
            r.prepare()
            recorder = r

            if (separado) {
                val ar = novoRecorder()
                ar.setAudioSource(cfg.audioSource())
                ar.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
                ar.setOutputFile(audioPfd!!.fileDescriptor)
                configurarAudio(ar)
                ar.prepare()
                audioRecorder = ar
            }

            if (!audioOnly) {
                val code = intent.getIntExtra(EXTRA_CODE, 0)
                val data: Intent? = if (Build.VERSION.SDK_INT >= 33)
                    intent.getParcelableExtra(EXTRA_DATA, Intent::class.java)
                else @Suppress("DEPRECATION") intent.getParcelableExtra(EXTRA_DATA)
                val mpm = getSystemService(MediaProjectionManager::class.java)
                val p = mpm.getMediaProjection(code, data!!)
                p.registerCallback(object : MediaProjection.Callback() {
                    override fun onStop() {
                        parar()
                    }
                }, handler)
                projection = p
                display = p.createVirtualDisplay(
                    "onyx", w, h, dpi,
                    DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                    r.surface, null, null
                )
            }

            if (comMic) forcarVivaVoz()
            vibrar()
            audioRecorder?.start()
            r.start()
            RecorderState.message.value = null
            RecorderState.paused.value = false
            RecorderState.recording.value = true
            atualizarNotificacao("Gravando...", true, false)
        } catch (e: Exception) {
            encerrar(sucesso = false)
            RecorderState.message.value = "Erro ao gravar: ${e.message}"
        }
    }

    // ---------------------------------------------------------------- viva-voz

    @Suppress("DEPRECATION")
    private fun forcarVivaVoz() {
        if (!cfg.autoSpeaker) return
        try {
            val am = getSystemService(AudioManager::class.java)
            speakerAntes = am.isSpeakerphoneOn
            am.isSpeakerphoneOn = true
        } catch (_: Exception) {
        }
    }

    @Suppress("DEPRECATION")
    private fun restaurarVivaVoz() {
        val antes = speakerAntes ?: return
        speakerAntes = null
        try {
            getSystemService(AudioManager::class.java).isSpeakerphoneOn = antes
        } catch (_: Exception) {
        }
    }

    // ---------------------------------------------------------------- pausa / parar

    private fun alternarPausa() {
        val r = recorder ?: return
        try {
            if (RecorderState.paused.value) {
                r.resume()
                audioRecorder?.resume()
                RecorderState.paused.value = false
                atualizarNotificacao("Gravando...", true, false)
            } else {
                r.pause()
                audioRecorder?.pause()
                RecorderState.paused.value = true
                atualizarNotificacao("Em pausa", true, true)
            }
        } catch (_: Exception) {
        }
    }

    private fun parar() {
        if (pendingIntent != null) {
            handler.removeCallbacksAndMessages(null)
            pendingIntent = null
            RecorderState.countdown.value = 0
            RecorderState.message.value = "Gravação cancelada."
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return
        }
        if (recorder == null) {
            stopSelf()
            return
        }
        val ok = encerrar(sucesso = true)
        vibrar()
        RecorderState.message.value =
            if (ok) "Gravação salva em $pastaSalva" else "Gravação muito curta, não foi salva."
    }

    private fun finalizarArquivo(u: Uri?, salvo: Boolean) {
        if (u == null) return
        try {
            if (salvo) {
                val v = ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }
                contentResolver.update(u, v, null, null)
            } else {
                contentResolver.delete(u, null, null)
            }
        } catch (_: Exception) {
        }
    }

    /** Libera tudo. Retorna true se o arquivo principal foi salvo. */
    private fun encerrar(sucesso: Boolean): Boolean {
        val r = recorder
        val ar = audioRecorder
        val d = display
        val p = projection
        val f = pfd
        val af = audioPfd
        val u = uri
        val au = audioUri
        recorder = null
        audioRecorder = null
        display = null
        projection = null
        pfd = null
        audioPfd = null
        uri = null
        audioUri = null

        var salvo = sucesso
        var audioSalvo = sucesso
        try { r?.stop() } catch (e: Exception) { salvo = false }
        try { ar?.stop() } catch (e: Exception) { audioSalvo = false }
        try { r?.release() } catch (_: Exception) {}
        try { ar?.release() } catch (_: Exception) {}
        try { d?.release() } catch (_: Exception) {}
        try { p?.stop() } catch (_: Exception) {}
        try { f?.close() } catch (_: Exception) {}
        try { af?.close() } catch (_: Exception) {}

        finalizarArquivo(u, salvo)
        finalizarArquivo(au, audioSalvo)
        if (salvo && u != null) {
            RecorderState.lastMime.value = mimeAtual
            RecorderState.lastUri.value = u
        }

        restaurarVivaVoz()
        RecorderState.recording.value = false
        RecorderState.paused.value = false
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
        return salvo
    }

    private fun falhar(msg: String) {
        RecorderState.message.value = msg
        RecorderState.recording.value = false
        RecorderState.countdown.value = 0
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        if (recorder != null) encerrar(sucesso = true)
        super.onDestroy()
    }

    // ---------------------------------------------------------------- extras

    private fun vibrar() {
        if (!cfg.vibrate) return
        try {
            val v: Vibrator = if (Build.VERSION.SDK_INT >= 31)
                getSystemService(VibratorManager::class.java).defaultVibrator
            else @Suppress("DEPRECATION") (getSystemService(VIBRATOR_SERVICE) as Vibrator)
            v.vibrate(VibrationEffect.createOneShot(70, VibrationEffect.DEFAULT_AMPLITUDE))
        } catch (_: Exception) {
        }
    }

    private fun atualizarNotificacao(texto: String, mostrarPausa: Boolean, pausado: Boolean) {
        getSystemService(NotificationManager::class.java)
            .notify(NOTIF_ID, montarNotificacao(texto, mostrarPausa, pausado))
    }

    private fun montarNotificacao(texto: String, mostrarPausa: Boolean, pausado: Boolean): Notification {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "Gravação", NotificationManager.IMPORTANCE_LOW)
        )
        val flags = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        val parar = PendingIntent.getService(
            this, 0,
            Intent(this, RecorderService::class.java).setAction(ACTION_STOP), flags
        )
        val pausar = PendingIntent.getService(
            this, 2,
            Intent(this, RecorderService::class.java).setAction(ACTION_PAUSE), flags
        )
        val abrir = PendingIntent.getActivity(
            this, 1, Intent(this, MainActivity::class.java), flags
        )
        val icone = Icon.createWithResource(this, R.drawable.ic_stat)
        val b = Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat)
            .setContentTitle("Onyx Screen")
            .setContentText(texto)
            .setContentIntent(abrir)
            .setOngoing(true)
        if (mostrarPausa) {
            b.addAction(
                Notification.Action.Builder(icone, if (pausado) "Retomar" else "Pausar", pausar).build()
            )
        }
        b.addAction(Notification.Action.Builder(icone, "Parar", parar).build())
        return b.build()
    }

    companion object {
        const val ACTION_START = "com.onyx.screen.START"
        const val ACTION_STOP = "com.onyx.screen.STOP"
        const val ACTION_PAUSE = "com.onyx.screen.PAUSE"
        const val EXTRA_MODE = "mode"
        const val EXTRA_CODE = "code"
        const val EXTRA_DATA = "data"
        private const val CHANNEL_ID = "gravacao"
        private const val NOTIF_ID = 42
    }
}
