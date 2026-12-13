package com.onyx.screen

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import kotlinx.coroutines.delay

val Roxo = Color(0xFF8B5CF6)
val RoxoClaro = Color(0xFFC084FC)
val Fundo = Color(0xFF0E0820)
val Superficie = Color(0xFF1A1033)
val SuperficieAlta = Color(0xFF261A4A)
val TextoSuave = Color(0xFFB4A7D6)
val Aviso = Color(0xFFFFC857)

enum class Tela { GRAVAR, AJUSTES }

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme(
                colorScheme = darkColorScheme(
                    primary = Roxo,
                    onPrimary = Color.White,
                    secondary = RoxoClaro,
                    background = Fundo,
                    surface = Superficie,
                    surfaceVariant = SuperficieAlta,
                    onSurface = Color(0xFFF3EEFF),
                    onSurfaceVariant = TextoSuave
                )
            ) {
                Surface(modifier = Modifier.fillMaxSize(), color = Fundo) {
                    App()
                }
            }
        }
    }
}

@Composable
fun App() {
    val ctx = LocalContext.current
    var tela by remember { mutableStateOf(Tela.GRAVAR) }
    var cfg by remember { mutableStateOf(Settings.load(ctx)) }

    fun atualizar(nova: Config) {
        cfg = nova
        Settings.save(ctx, nova)
    }

    Scaffold(
        containerColor = Fundo,
        bottomBar = {
            NavigationBar(containerColor = Superficie) {
                val cores = NavigationBarItemDefaults.colors(
                    indicatorColor = Color(0xFF3B1E7A),
                    selectedIconColor = Color.White,
                    selectedTextColor = RoxoClaro,
                    unselectedIconColor = TextoSuave,
                    unselectedTextColor = TextoSuave
                )
                NavigationBarItem(
                    selected = tela == Tela.GRAVAR,
                    onClick = { tela = Tela.GRAVAR },
                    icon = { Text("●", fontSize = 18.sp) },
                    label = { Text("Gravar") },
                    colors = cores
                )
                NavigationBarItem(
                    selected = tela == Tela.AJUSTES,
                    onClick = { tela = Tela.AJUSTES },
                    icon = { Text("⚙", fontSize = 18.sp) },
                    label = { Text("Ajustes") },
                    colors = cores
                )
            }
        }
    ) { inner ->
        Box(Modifier.padding(inner).fillMaxSize()) {
            when (tela) {
                Tela.GRAVAR -> TelaGravar(cfg) { atualizar(it) }
                Tela.AJUSTES -> TelaAjustes(cfg) { atualizar(it) }
            }
        }
    }
}

// ====================================================================== GRAVAR

@Composable
fun TelaGravar(cfg: Config, onCfg: (Config) -> Unit) {
    val ctx = LocalContext.current
    val recording by RecorderState.recording.collectAsState()
    val paused by RecorderState.paused.collectAsState()
    val countdown by RecorderState.countdown.collectAsState()
    val message by RecorderState.message.collectAsState()
    val lastUri by RecorderState.lastUri.collectAsState()

    val mode = Mode.entries[cfg.mode.coerceIn(0, Mode.entries.size - 1)]
    var seconds by remember { mutableLongStateOf(0L) }
    var aviso by remember { mutableStateOf<String?>(null) }
    val ocupado = recording || countdown > 0

    LaunchedEffect(recording) {
        if (!recording) seconds = 0
    }
    LaunchedEffect(recording, paused) {
        while (recording && !paused) {
            delay(1000)
            seconds++
        }
    }

    fun enviarInicio(extra: Intent.() -> Unit = {}) {
        val i = Intent(ctx, RecorderService::class.java)
            .setAction(RecorderService.ACTION_START)
            .putExtra(RecorderService.EXTRA_MODE, mode.name)
        i.extra()
        ContextCompat.startForegroundService(ctx, i)
    }

    val captureLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { r ->
        val data = r.data
        if (r.resultCode == Activity.RESULT_OK && data != null) {
            enviarInicio {
                putExtra(RecorderService.EXTRA_CODE, r.resultCode)
                putExtra(RecorderService.EXTRA_DATA, data)
            }
        } else {
            aviso = "Permissão de captura de tela negada."
        }
    }

    fun iniciar() {
        if (mode == Mode.AUDIO) {
            enviarInicio()
        } else {
            val mpm = ctx.getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
            captureLauncher.launch(mpm.createScreenCaptureIntent())
        }
    }

    val permLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { res ->
        if (mode != Mode.SCREEN && res[Manifest.permission.RECORD_AUDIO] != true) {
            aviso = "Preciso da permissão do microfone para este modo."
        } else {
            iniciar()
        }
    }

    fun aoClicar() {
        aviso = null
        RecorderState.message.value = null
        if (ocupado) {
            ctx.startService(
                Intent(ctx, RecorderService::class.java).setAction(RecorderService.ACTION_STOP)
            )
            return
        }
        val faltando = mutableListOf<String>()
        if (mode != Mode.SCREEN &&
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED
        ) faltando += Manifest.permission.RECORD_AUDIO
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) faltando += Manifest.permission.POST_NOTIFICATIONS
        if (faltando.isEmpty()) iniciar() else permLauncher.launch(faltando.toTypedArray())
    }

    fun aoPausar() {
        ctx.startService(
            Intent(ctx, RecorderService::class.java).setAction(RecorderService.ACTION_PAUSE)
        )
    }

    // estimativa de tamanho
    val dm = ctx.resources.displayMetrics
    val (vw, vh) = cfg.videoSize(dm.widthPixels, dm.heightPixels)
    val usaHevc = cfg.hevc && remember { hevcSuportado() }
    val comMic = mode != Mode.SCREEN
    val bitsPorSeg = (if (mode == Mode.AUDIO) 0 else cfg.videoBitrate(vw, vh, usaHevc)) +
        (if (comMic) cfg.audioBitrate else 0)
    val mbPorMin = bitsPorSeg * 60.0 / 8.0 / 1_000_000.0
    val resumo = if (mode == Mode.AUDIO) {
        "≈ %.1f MB por minuto · áudio".format(mbPorMin)
    } else {
        "≈ %.0f MB por minuto · %dx%d · %d fps".format(mbPorMin, vw, vh, cfg.fpsValue)
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 20.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Spacer(Modifier.height(20.dp))
        Text(
            "Onyx Screen",
            fontSize = 28.sp,
            fontWeight = FontWeight.Bold,
            color = Color.White
        )
        Text(
            "Escolha o modo e toque para gravar",
            fontSize = 13.sp,
            color = TextoSuave,
            modifier = Modifier.padding(top = 2.dp, bottom = 14.dp)
        )

        Mode.entries.forEach { m ->
            val selecionado = m == mode
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 4.dp)
                    .clip(RoundedCornerShape(16.dp))
                    .clickable(enabled = !ocupado) { onCfg(cfg.copy(mode = m.ordinal)) },
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = SuperficieAlta),
                border = if (selecionado) BorderStroke(2.dp, Roxo) else null
            ) {
                Column(Modifier.padding(horizontal = 16.dp, vertical = 11.dp)) {
                    Text(m.titulo, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                    Text(m.descricao, fontSize = 12.sp, color = TextoSuave)
                }
            }
        }

        Text(
            resumo,
            fontSize = 12.sp,
            color = TextoSuave,
            modifier = Modifier.padding(top = 10.dp)
        )

        if (mode == Mode.AUDIO || mode == Mode.SEPARATE) {
            Text(
                "Dica: o viva-voz é ligado automaticamente (veja em Ajustes). Use o celular em lugar silencioso e avise os participantes que a reunião está sendo gravada.",
                fontSize = 12.sp,
                color = Aviso,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(top = 8.dp)
            )
        }

        Spacer(Modifier.weight(1f))

        if (countdown > 0) {
            Text(
                "$countdown",
                fontSize = 56.sp,
                fontWeight = FontWeight.Bold,
                color = RoxoClaro
            )
            Text("Começando... vá para o Meet", fontSize = 12.sp, color = TextoSuave)
        } else {
            val h = seconds / 3600
            val m = (seconds % 3600) / 60
            val s = seconds % 60
            Text(
                text = if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%02d:%02d".format(m, s),
                fontSize = 46.sp,
                fontWeight = FontWeight.Light,
                color = if (recording && !paused) RoxoClaro else TextoSuave
            )
            if (paused) Text("Em pausa", fontSize = 12.sp, color = Aviso)
        }
        Spacer(Modifier.height(18.dp))

        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(28.dp)
        ) {
            if (recording) {
                Box(
                    modifier = Modifier
                        .size(56.dp)
                        .clip(CircleShape)
                        .background(SuperficieAlta)
                        .clickable { aoPausar() },
                    contentAlignment = Alignment.Center
                ) {
                    Text(if (paused) "▶" else "❚❚", fontSize = 18.sp, color = Color.White)
                }
            } else {
                Spacer(Modifier.size(56.dp))
            }

            Box(
                modifier = Modifier
                    .size(96.dp)
                    .clip(CircleShape)
                    .background(Brush.linearGradient(listOf(Roxo, RoxoClaro)))
                    .clickable { aoClicar() },
                contentAlignment = Alignment.Center
            ) {
                Box(
                    modifier = Modifier
                        .size(if (ocupado) 30.dp else 40.dp)
                        .clip(if (ocupado) RoundedCornerShape(6.dp) else CircleShape)
                        .background(Color.White)
                )
            }
            Spacer(Modifier.size(56.dp))
        }
        Spacer(Modifier.height(8.dp))
        Text(
            if (ocupado) "Toque para parar" else "Toque para gravar",
            fontSize = 13.sp,
            color = Color.White
        )

        val texto = aviso ?: message
        if (texto != null) {
            Text(
                texto,
                fontSize = 13.sp,
                color = Aviso,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(top = 10.dp)
            )
        }

        if (lastUri != null && !ocupado) {
            OutlinedButton(
                onClick = {
                    try {
                        ctx.startActivity(
                            Intent(Intent.ACTION_VIEW)
                                .setDataAndType(lastUri, RecorderState.lastMime.value)
                                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        )
                    } catch (e: Exception) {
                        aviso = "Nenhum app encontrado para abrir o arquivo."
                    }
                },
                border = BorderStroke(1.dp, Roxo),
                modifier = Modifier.padding(top = 8.dp)
            ) {
                Text("Abrir última gravação", color = RoxoClaro)
            }
        }
        Spacer(Modifier.height(14.dp))
    }
}

// ====================================================================== AJUSTES

@Composable
fun Cartao(titulo: String, ajuda: String? = null, conteudo: @Composable ColumnScope.() -> Unit) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 5.dp),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = Superficie)
    ) {
        Column(Modifier.padding(14.dp)) {
            Text(titulo, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
            if (ajuda != null) {
                Text(ajuda, fontSize = 12.sp, color = TextoSuave, modifier = Modifier.padding(top = 2.dp))
            }
            Spacer(Modifier.height(10.dp))
            conteudo()
        }
    }
}

@Composable
fun Opcoes(
    titulo: String,
    ajuda: String? = null,
    opcoes: List<String>,
    selecionado: Int,
    onSelect: (Int) -> Unit
) {
    Cartao(titulo, ajuda) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            opcoes.forEachIndexed { i, texto ->
                val sel = i == selecionado
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(12.dp))
                        .background(if (sel) Roxo else SuperficieAlta)
                        .clickable { onSelect(i) }
                        .padding(vertical = 10.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        texto,
                        fontSize = 12.sp,
                        maxLines = 1,
                        fontWeight = if (sel) FontWeight.SemiBold else FontWeight.Normal,
                        color = if (sel) Color.White else TextoSuave
                    )
                }
            }
        }
    }
}

@Composable
fun Secao(texto: String) {
    Text(
        texto,
        fontSize = 12.sp,
        fontWeight = FontWeight.Bold,
        color = RoxoClaro,
        modifier = Modifier.padding(top = 14.dp, bottom = 2.dp, start = 4.dp)
    )
}

@Composable
fun TelaAjustes(cfg: Config, onCfg: (Config) -> Unit) {
    val hevcOk = remember { hevcSuportado() }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp)
    ) {
        Spacer(Modifier.height(20.dp))
        Text("Ajustes", fontSize = 28.sp, fontWeight = FontWeight.Bold, color = Color.White)
        Text(
            "As mudanças valem a partir da próxima gravação",
            fontSize = 13.sp,
            color = TextoSuave
        )

        Secao("VÍDEO")
        Opcoes(
            "Resolução",
            "Menor resolução deixa o celular mais leve e o arquivo menor",
            listOf("480p", "720p", "1080p", "Nativa"),
            cfg.resolution
        ) { onCfg(cfg.copy(resolution = it)) }
        Opcoes(
            "Taxa de quadros",
            "30 fps é o ideal para reuniões. 60 fps pesa mais",
            listOf("24 fps", "30 fps", "60 fps"),
            cfg.fps
        ) { onCfg(cfg.copy(fps = it)) }
        Opcoes(
            "Qualidade do vídeo",
            "Define a taxa de bits. Maior qualidade, maior arquivo",
            listOf("Econômica", "Equilibrada", "Alta", "Máxima"),
            cfg.quality
        ) { onCfg(cfg.copy(quality = it)) }
        Opcoes(
            "Codec",
            if (hevcOk) "H.265 gera arquivos até 35% menores, mas alguns apps não abrem"
            else "Seu celular não suporta H.265, será usado H.264",
            listOf("H.264", "H.265"),
            if (cfg.hevc) 1 else 0
        ) { onCfg(cfg.copy(hevc = it == 1)) }

        Secao("ÁUDIO")
        Opcoes(
            "Fonte do microfone",
            "Voz reduz ruídos e é boa para reuniões. Câmera usa o mic de vídeo",
            listOf("Padrão", "Voz", "Câmera"),
            cfg.micSource
        ) { onCfg(cfg.copy(micSource = it)) }
        Opcoes(
            "Qualidade do áudio",
            null,
            listOf("64 kbps", "128 kbps", "192 kbps"),
            cfg.audioQuality
        ) { onCfg(cfg.copy(audioQuality = it)) }
        Opcoes(
            "Taxa de amostragem",
            null,
            listOf("44,1 kHz", "48 kHz"),
            cfg.sampleRate
        ) { onCfg(cfg.copy(sampleRate = it)) }

        Secao("GRAVAÇÃO")
        Opcoes(
            "Contagem regressiva",
            "Tempo para abrir o Meet antes de começar",
            listOf("Desligada", "3 s", "5 s", "10 s"),
            cfg.countdown
        ) { onCfg(cfg.copy(countdown = it)) }
        Cartao(
            "Viva-voz automático",
            "Liga o alto-falante ao gravar com microfone, para captar os outros participantes. Desligue se usar fone. Em alguns celulares o Meet ignora esse comando, então ligue o viva-voz pelo próprio Meet também"
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text("Ligar viva-voz ao gravar", fontSize = 13.sp, color = TextoSuave)
                Switch(
                    checked = cfg.autoSpeaker,
                    onCheckedChange = { onCfg(cfg.copy(autoSpeaker = it)) },
                    colors = SwitchDefaults.colors(
                        checkedTrackColor = Roxo,
                        checkedThumbColor = Color.White
                    )
                )
            }
        }
        Cartao("Vibrar ao iniciar e parar") {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text("Vibração curta", fontSize = 13.sp, color = TextoSuave)
                Switch(
                    checked = cfg.vibrate,
                    onCheckedChange = { onCfg(cfg.copy(vibrate = it)) },
                    colors = SwitchDefaults.colors(
                        checkedTrackColor = Roxo,
                        checkedThumbColor = Color.White
                    )
                )
            }
        }
        Cartao("Nome do arquivo", "Só letras, números, _ e -") {
            OutlinedTextField(
                value = cfg.prefix,
                onValueChange = { onCfg(cfg.copy(prefix = it.take(20))) },
                singleLine = true,
                label = { Text("Prefixo") },
                modifier = Modifier.fillMaxWidth()
            )
        }

        Secao("SOBRE")
        Cartao("Onyx Screen 1.0") {
            Text(
                "Vídeos ficam em Filmes/OnyxScreen e áudios em Música/OnyxScreen.\n\n" +
                    "O Android não permite que apps gravem o áudio interno de ligações, Meet ou WhatsApp. " +
                    "Para reuniões, use o modo Reunião com o viva-voz ligado.",
                fontSize = 12.sp,
                color = TextoSuave
            )
        }

        Button(
            onClick = { onCfg(Config(mode = cfg.mode)) },
            colors = ButtonDefaults.buttonColors(containerColor = SuperficieAlta),
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 10.dp)
        ) {
            Text("Restaurar padrões", color = RoxoClaro)
        }
        Spacer(Modifier.height(24.dp))
    }
}
