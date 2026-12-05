package com.cosmy.resolucao

import android.content.ContentValues
import android.content.Context
import android.graphics.Matrix
import android.net.Uri
import android.opengl.GLES20
import android.os.Bundle
import android.os.Environment
import android.provider.MediaStore
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.Effect
import androidx.media3.common.GlEffect
import androidx.media3.common.GlShaderProgram
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.Player
import androidx.media3.common.util.GlProgram
import androidx.media3.common.util.GlUtil
import androidx.media3.common.util.Size
import androidx.media3.effect.BaseGlShaderProgram
import androidx.media3.effect.Brightness
import androidx.media3.effect.Contrast
import androidx.media3.effect.HslAdjustment
import androidx.media3.effect.MatrixTransformation
import androidx.media3.effect.Presentation
import androidx.media3.effect.RgbAdjustment
import androidx.media3.effect.RgbFilter
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.transformer.Composition
import androidx.media3.transformer.DefaultEncoderFactory
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.Effects
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.ProgressHolder
import androidx.media3.transformer.Transformer
import androidx.media3.transformer.VideoEncoderSettings
import androidx.media3.ui.PlayerView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.max
import kotlin.math.roundToInt

val BG = Color(0xFF0D0614)
val PANEL = Color(0xFF160A24)
val VIOLET = Color(0xFFA855F7)
val LILAC = Color(0xFFD8B4FE)
val MUTED = Color(0xFF9B86B8)

val FILTERS = listOf("Original", "Vívido", "Noturno", "Roxo", "P&B", "Quente", "Frio")
val FX = listOf("Nenhum", "Vinheta", "Cinema")
val RATIOS = listOf("Original" to 0f, "1:1" to 1f, "4:5" to 0.8f, "9:16" to 9f / 16f, "16:9" to 16f / 9f, "3:4" to 0.75f, "4:3" to 4f / 3f)
val ADJ = listOf("Exposição", "Contraste", "Saturação", "Nitidez", "Estrutura")
val TABS = listOf("Filtros", "Efeitos", "Tela", "Ajustar")

class EditState {
    var tab by mutableIntStateOf(3)
    var sub by mutableIntStateOf(0)
    var cur by mutableIntStateOf(0)
    var filter by mutableIntStateOf(0)
    var fx by mutableIntStateOf(0)
    var ratio by mutableIntStateOf(0)
    var zoom by mutableFloatStateOf(1f)
    var px by mutableFloatStateOf(0f)
    var py by mutableFloatStateOf(0f)
    val adj = mutableStateListOf(0, 0, 0, 0, 0)
}

/** Lista de efeitos usada igualmente na prévia e na exportação. */
fun buildEffects(s: EditState, outH: Int?): List<Effect> {
    val l = mutableListOf<Effect>()
    val ratio = RATIOS[s.ratio].second
    if (ratio > 0f) l += Presentation.createForAspectRatio(ratio, Presentation.LAYOUT_SCALE_TO_FIT)
    if (s.zoom != 1f || s.px != 0f || s.py != 0f) {
        val z = s.zoom; val x = s.px; val y = s.py
        l += MatrixTransformation { _ -> Matrix().apply { postScale(z, z); postTranslate(x, y) } }
    }
    when (s.filter) {
        1 -> { l += HslAdjustment.Builder().adjustSaturation(30f).build(); l += Contrast(0.1f) }
        2 -> { l += RgbAdjustment.Builder().setRedScale(0.8f).setGreenScale(0.85f).setBlueScale(1.15f).build(); l += Brightness(-0.05f) }
        3 -> l += RgbAdjustment.Builder().setRedScale(1.1f).setGreenScale(0.75f).setBlueScale(1.3f).build()
        4 -> l += RgbFilter.createGrayscaleFilter()
        5 -> l += RgbAdjustment.Builder().setRedScale(1.1f).setGreenScale(1.0f).setBlueScale(0.88f).build()
        6 -> l += RgbAdjustment.Builder().setRedScale(0.9f).setGreenScale(1.0f).setBlueScale(1.12f).build()
    }
    val a = s.adj
    if (a[0] != 0) l += Brightness(a[0] / 100f * 0.35f)
    if (a[1] != 0) l += Contrast(a[1] / 100f)
    if (a[2] != 0) l += HslAdjustment.Builder().adjustSaturation(a[2].toFloat()).build()
    val sharp = max(0, a[3]) / 100f * 1.2f
    val struct = max(0, a[4]) / 100f
    val vig = when (s.fx) { 1 -> 0.6f; 2 -> 0.8f; else -> 0f }
    if (s.fx == 2) l += Contrast(0.15f)
    if (sharp > 0f || struct > 0f || vig > 0f) l += CosmyEffect(sharp, struct, vig)
    if (outH != null) l += Presentation.createForHeight(outH)
    return l
}

// ---------- Efeito próprio: nitidez, estrutura e vinheta (GLSL) ----------
private const val VERT = """
attribute vec4 aFramePosition;
varying vec2 vTexSamplingCoord;
void main() {
  gl_Position = aFramePosition;
  vTexSamplingCoord = aFramePosition.xy * 0.5 + 0.5;
}
"""
private const val FRAG = """
precision mediump float;
uniform sampler2D uTexSampler;
uniform vec2 uTexel;
uniform float uSharp;
uniform float uStruct;
uniform float uVig;
varying vec2 vTexSamplingCoord;
void main() {
  vec2 c = vTexSamplingCoord;
  vec4 o = texture2D(uTexSampler, c);
  vec3 col = o.rgb;
  vec3 n = texture2D(uTexSampler, c + vec2(0.0, uTexel.y)).rgb + texture2D(uTexSampler, c - vec2(0.0, uTexel.y)).rgb
         + texture2D(uTexSampler, c + vec2(uTexel.x, 0.0)).rgb + texture2D(uTexSampler, c - vec2(uTexel.x, 0.0)).rgb;
  col += uSharp * (col - n * 0.25);
  vec2 t = uTexel * 4.0;
  vec3 m = texture2D(uTexSampler, c + vec2(0.0, t.y)).rgb + texture2D(uTexSampler, c - vec2(0.0, t.y)).rgb
         + texture2D(uTexSampler, c + vec2(t.x, 0.0)).rgb + texture2D(uTexSampler, c - vec2(t.x, 0.0)).rgb;
  col += uStruct * (col - m * 0.25);
  float d = distance(c, vec2(0.5));
  col *= 1.0 - uVig * smoothstep(0.3, 0.85, d);
  gl_FragColor = vec4(col, o.a);
}
"""

class CosmyEffect(private val sharp: Float, private val struct: Float, private val vig: Float) : GlEffect {
    override fun toGlShaderProgram(context: Context, useHdr: Boolean): GlShaderProgram =
        CosmyProgram(useHdr, sharp, struct, vig)
}

class CosmyProgram(useHdr: Boolean, private val sharp: Float, private val struct: Float, private val vig: Float) :
    BaseGlShaderProgram(useHdr, 1) {
    private val gl = GlProgram(VERT, FRAG)
    private var w = 1f
    private var h = 1f

    override fun configure(inputWidth: Int, inputHeight: Int): Size {
        w = inputWidth.toFloat(); h = inputHeight.toFloat()
        return Size(inputWidth, inputHeight)
    }

    override fun drawFrame(inputTexId: Int, presentationTimeUs: Long) {
        gl.use()
        gl.setSamplerTexIdUniform("uTexSampler", inputTexId, 0)
        gl.setFloatsUniform("uTexel", floatArrayOf(1f / w, 1f / h))
        gl.setFloatUniform("uSharp", sharp)
        gl.setFloatUniform("uStruct", struct)
        gl.setFloatUniform("uVig", vig)
        gl.setBufferAttribute("aFramePosition", GlUtil.getNormalizedCoordinateBounds(), GlUtil.HOMOGENEOUS_COORDINATE_VECTOR_SIZE)
        gl.bindAttributesAndUniforms()
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
    }

    override fun release() {
        super.release()
        gl.delete()
    }
}

// ---------- App ----------
class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val crashFile = File(filesDir, "crash.txt")
        Thread.setDefaultUncaughtExceptionHandler { _, e ->
            try { crashFile.writeText(e.stackTraceToString()) } catch (ex: Throwable) {}
            android.os.Process.killProcess(android.os.Process.myPid())
        }
        setContent {
            MaterialTheme(colorScheme = darkColorScheme(primary = VIOLET, background = BG, surface = PANEL)) {
                var uri by remember { mutableStateOf<Uri?>(null) }
                var crash by remember { mutableStateOf(if (crashFile.exists()) crashFile.readText() else null) }
                val u = uri
                if (u == null) Home { uri = it } else Editor(u) { uri = null }
                crash?.let { ReportDialog(it) { crashFile.delete(); crash = null } }
            }
        }
    }
}

@Composable
fun ReportDialog(text: String, onClose: () -> Unit) {
    val clip = LocalClipboardManager.current
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("Relatório de erro") },
        text = {
            Text(
                text.take(2500), fontSize = 10.sp, fontFamily = FontFamily.Monospace,
                modifier = Modifier.heightIn(max = 380.dp).verticalScroll(rememberScrollState())
            )
        },
        confirmButton = { TextButton(onClick = { clip.setText(AnnotatedString(text)); onClose() }) { Text("Copiar e fechar") } },
        dismissButton = { TextButton(onClick = onClose) { Text("Fechar") } }
    )
}

@Composable
fun Home(onPick: (Uri) -> Unit) {
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { it?.let(onPick) }
    Box(Modifier.fillMaxSize().background(BG)) {
        Image(painterResource(R.drawable.banner), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color.Transparent, BG), startY = 600f)))
        Column(Modifier.align(Alignment.BottomCenter).systemBarsPadding().padding(28.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Image(painterResource(R.drawable.avatar), null, Modifier.size(96.dp).clip(CircleShape), contentScale = ContentScale.Crop)
            Spacer(Modifier.height(14.dp))
            Text("Resolução Cosmy", fontSize = 28.sp, fontWeight = FontWeight.Bold, color = Color.White)
            Text("Edite seus vídeos de gameplay", color = MUTED)
            Spacer(Modifier.height(26.dp))
            Button(onClick = { pick.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.VideoOnly)) }) {
                Text("Importar vídeo", Modifier.padding(horizontal = 18.dp, vertical = 6.dp), fontSize = 17.sp)
            }
        }
    }
}

@Composable
fun PlayIcon(playing: Boolean) {
    Canvas(Modifier.size(24.dp)) {
        if (playing) {
            val bw = size.width * 0.28f
            drawRect(Color.White, Offset(size.width * 0.12f, 0f), androidx.compose.ui.geometry.Size(bw, size.height))
            drawRect(Color.White, Offset(size.width * 0.6f, 0f), androidx.compose.ui.geometry.Size(bw, size.height))
        } else {
            val p = Path().apply {
                moveTo(size.width * 0.2f, 0f); lineTo(size.width, size.height / 2f); lineTo(size.width * 0.2f, size.height); close()
            }
            drawPath(p, Color.White)
        }
    }
}

@Composable
fun ItemRow(names: List<String>, sel: Int, onSel: (Int) -> Unit) {
    LazyRow(contentPadding = PaddingValues(horizontal = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        itemsIndexed(names) { i, n ->
            Box(
                Modifier.clip(RoundedCornerShape(12.dp))
                    .background(if (i == sel) Color(0x33A855F7) else Color.Transparent)
                    .clickable { onSel(i) }.padding(horizontal = 16.dp, vertical = 14.dp)
            ) { Text(n, color = if (i == sel) LILAC else MUTED, fontSize = 14.sp) }
        }
    }
}

@Composable
fun Opt(label: String, on: Boolean, onClick: () -> Unit) {
    Box(
        Modifier.clip(RoundedCornerShape(10.dp)).background(if (on) Color(0x66A855F7) else Color(0x22FFFFFF))
            .clickable { onClick() }.padding(horizontal = 14.dp, vertical = 10.dp)
    ) { Text(label, color = Color.White) }
}

@Composable
fun Editor(uri: Uri, onBack: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val s = remember { EditState() }
    val player = remember {
        ExoPlayer.Builder(ctx).build().apply {
            setMediaItem(MediaItem.fromUri(uri)); repeatMode = Player.REPEAT_MODE_ALL; prepare(); playWhenReady = true
        }
    }
    var playing by remember { mutableStateOf(true) }
    var pos by remember { mutableLongStateOf(0L) }
    var dur by remember { mutableLongStateOf(1L) }
    var dragging by remember { mutableStateOf(false) }
    var resume by remember { mutableStateOf(false) }
    var sheet by remember { mutableStateOf(false) }
    var res by remember { mutableIntStateOf(1080) }
    var mbps by remember { mutableIntStateOf(16) }
    var exporting by remember { mutableStateOf(false) }
    var prog by remember { mutableIntStateOf(0) }
    var tr by remember { mutableStateOf<Transformer?>(null) }
    var report by remember { mutableStateOf<String?>(null) }
    BackHandler { onBack() }

    DisposableEffect(player) {
        val l = object : Player.Listener {
            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) { playing = playWhenReady }
        }
        player.addListener(l)
        onDispose { player.removeListener(l); player.release() }
    }
    LaunchedEffect(player) {
        while (true) {
            if (!dragging) { pos = player.currentPosition; dur = player.duration.takeIf { it > 0 } ?: 1L }
            delay(100)
        }
    }
    LaunchedEffect(s.filter, s.fx, s.ratio, s.zoom, s.px, s.py, s.adj.toList()) {
        delay(200)
        try {
            val p = player.currentPosition
            player.setVideoEffects(buildEffects(s, null))
            player.setMediaItem(MediaItem.fromUri(uri), p)
            player.prepare()
        } catch (e: Throwable) { report = e.stackTraceToString() }
    }

    fun restorePlayer() {
        try { player.setMediaItem(MediaItem.fromUri(uri), 0L); player.prepare() } catch (ex: Throwable) {}
    }

    fun doExport() {
        player.playWhenReady = false
        player.stop()
        exporting = true; prog = 0
        val out = File(ctx.cacheDir, "cosmy_${System.currentTimeMillis()}.mp4")
        val item = EditedMediaItem.Builder(MediaItem.fromUri(uri))
            .setEffects(Effects(emptyList(), buildEffects(s, if (res > 0) res else null))).build()
        val enc = DefaultEncoderFactory.Builder(ctx)
            .setRequestedVideoEncoderSettings(VideoEncoderSettings.Builder().setBitrate(mbps * 1_000_000).build()).build()
        val t = Transformer.Builder(ctx)
            .setVideoMimeType(MimeTypes.VIDEO_H264)
            .setEncoderFactory(enc)
            .addListener(object : Transformer.Listener {
                override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                    scope.launch {
                        withContext(Dispatchers.IO) { saveToGallery(ctx, out) }
                        exporting = false; tr = null; restorePlayer()
                        Toast.makeText(ctx, "Vídeo salvo em Movies/ResolucaoCosmy", Toast.LENGTH_LONG).show()
                    }
                }
                override fun onError(composition: Composition, exportResult: ExportResult, exportException: ExportException) {
                    exporting = false; tr = null; restorePlayer()
                    report = exportException.stackTraceToString()
                }
            }).build()
        tr = t
        try { t.start(item, out.absolutePath) } catch (e: Throwable) {
            exporting = false; tr = null; restorePlayer(); report = e.stackTraceToString()
        }
        scope.launch {
            val h = ProgressHolder()
            while (tr != null) {
                if (t.getProgress(h) != Transformer.PROGRESS_STATE_NOT_STARTED) prog = h.progress
                delay(300)
            }
        }
    }

    Column(Modifier.fillMaxSize().background(BG).systemBarsPadding()) {
        Row(Modifier.fillMaxWidth().padding(12.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
            Box(Modifier.size(42.dp).clip(CircleShape).background(PANEL).clickable { onBack() }, Alignment.Center) {
                Text("‹", fontSize = 26.sp, color = Color.White)
            }
            Button(onClick = { sheet = true }) { Text("SALVAR", fontWeight = FontWeight.Bold) }
        }
        Box(
            Modifier.weight(1f).fillMaxWidth().background(Color(0xFF08030E)).pointerInput(Unit) {
                detectTransformGestures { _, pan, zoom, _ ->
                    s.zoom = (s.zoom * zoom).coerceIn(0.5f, 5f)
                    s.px += pan.x / size.width * 2f
                    s.py -= pan.y / size.height * 2f
                }
            }
        ) {
            AndroidView(
                factory = { c -> PlayerView(c).also { pv -> pv.useController = false; pv.player = player } },
                modifier = Modifier.fillMaxSize()
            )
        }
        Row(Modifier.fillMaxWidth().background(PANEL).padding(end = 14.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(52.dp).clickable { player.playWhenReady = !player.playWhenReady }, Alignment.Center) { PlayIcon(playing) }
            Slider(
                value = (pos.toFloat() / dur).coerceIn(0f, 1f),
                onValueChange = { v ->
                    if (!dragging) { dragging = true; resume = player.playWhenReady; player.playWhenReady = false }
                    pos = (v * dur).toLong(); player.seekTo(pos)
                },
                onValueChangeFinished = { dragging = false; player.playWhenReady = resume },
                modifier = Modifier.weight(1f)
            )
            Text("${fmt(pos)}/${fmt(dur)}", color = MUTED, fontSize = 12.sp, modifier = Modifier.padding(start = 8.dp))
        }
        Column(Modifier.fillMaxWidth().background(PANEL).heightIn(min = 150.dp).padding(top = 6.dp)) {
            when (s.tab) {
                0 -> ItemRow(FILTERS, s.filter) { s.filter = it }
                1 -> ItemRow(FX, s.fx) { s.fx = it }
                2 -> {
                    ItemRow(listOf("Proporção", "Zoom"), s.sub) { s.sub = it }
                    if (s.sub == 0) ItemRow(RATIOS.map { it.first }, s.ratio) { s.ratio = it }
                    else Column(Modifier.padding(horizontal = 22.dp)) {
                        Text("Pince a tela do vídeo para dar zoom e arraste para mover.", color = MUTED, fontSize = 12.sp)
                        Slider(value = s.zoom, onValueChange = { s.zoom = it }, valueRange = 0.5f..3f)
                        TextButton(onClick = { s.zoom = 1f; s.px = 0f; s.py = 0f }) { Text("Redefinir") }
                    }
                }
                else -> {
                    Row(Modifier.fillMaxWidth().padding(horizontal = 22.dp), Arrangement.SpaceBetween) {
                        Text(ADJ[s.cur], color = LILAC, fontSize = 13.sp); Text("${s.adj[s.cur]}", color = LILAC, fontSize = 13.sp)
                    }
                    Slider(
                        value = s.adj[s.cur].toFloat(), onValueChange = { s.adj[s.cur] = it.roundToInt() },
                        valueRange = -100f..100f, modifier = Modifier.padding(horizontal = 14.dp)
                    )
                    ItemRow(ADJ, s.cur) { s.cur = it }
                }
            }
        }
        Row(Modifier.fillMaxWidth().background(PANEL).padding(bottom = 6.dp)) {
            TABS.forEachIndexed { i, n ->
                Box(Modifier.weight(1f).clickable { s.tab = i }.padding(vertical = 12.dp), Alignment.Center) {
                    Text(n, color = if (i == s.tab) LILAC else MUTED, fontWeight = if (i == s.tab) FontWeight.Bold else FontWeight.Normal)
                }
            }
        }
    }

    if (sheet) AlertDialog(
        onDismissRequest = { sheet = false },
        title = { Text("Exportar vídeo") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Resolução", color = MUTED)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("Original" to 0, "720p" to 720, "1080p" to 1080, "1440p" to 1440).forEach { (n, v) -> Opt(n, res == v) { res = v } }
                }
                Text("Qualidade", color = MUTED)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("Normal" to 8, "Alta" to 16, "Máxima" to 30).forEach { (n, v) -> Opt(n, mbps == v) { mbps = v } }
                }
            }
        },
        confirmButton = { TextButton(onClick = { sheet = false; doExport() }) { Text("Exportar") } },
        dismissButton = { TextButton(onClick = { sheet = false }) { Text("Cancelar") } }
    )
    if (exporting) AlertDialog(
        onDismissRequest = {},
        title = { Text("Exportando… $prog%") },
        text = { LinearProgressIndicator(progress = { prog / 100f }, modifier = Modifier.fillMaxWidth()) },
        confirmButton = { TextButton(onClick = { tr?.cancel(); tr = null; exporting = false; restorePlayer() }) { Text("Cancelar") } }
    )
    report?.let { ReportDialog(it) { report = null } }
}

fun fmt(ms: Long): String {
    val t = (ms / 1000).toInt()
    return "%02d:%02d".format(t / 60, t % 60)
}

fun saveToGallery(ctx: Context, f: File) {
    val v = ContentValues().apply {
        put(MediaStore.Video.Media.DISPLAY_NAME, f.name)
        put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
        put(MediaStore.Video.Media.RELATIVE_PATH, Environment.DIRECTORY_MOVIES + "/ResolucaoCosmy")
    }
    val dst = ctx.contentResolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, v) ?: return
    ctx.contentResolver.openOutputStream(dst)?.use { o -> f.inputStream().use { it.copyTo(o) } }
    f.delete()
}
