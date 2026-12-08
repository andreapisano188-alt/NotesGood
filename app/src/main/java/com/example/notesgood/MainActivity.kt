package com.example.notesgood

import android.graphics.Paint
import android.graphics.pdf.PdfDocument
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.exponentialDecay
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculateCentroidSize
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.isSpecified
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.Constraints
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.roundToInt
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.OutputStream
import java.util.UUID

// ---------- Modello ----------
const val PW = 1000f   // larghezza logica pagina
const val PH = 1414f   // altezza logica pagina (A4)

enum class Tool(val label: String) {
    PEN("Penna"), FOUNTAIN("Stilo"), MARKER("Pennarello"), PENCIL("Matita"), HIGHLIGHTER("Evid."), ERASER("Gomma"), SHAPE("Forme")
}
enum class Paper(val label: String) {
    BLANK("Bianco"), LINES("Righe"), GRID("Quadretti"), DOTS("Puntinato"),
    CORNELL("Cornell"), MUSIC("Pentagramma"), TODO("To-do")
}

class Tratto(val pts: List<Offset>, val color: Int, val width: Float, val kind: Int)

class PageData(initial: List<Tratto> = emptyList()) {
    val strokes: SnapshotStateList<Tratto> = mutableStateListOf<Tratto>().also { it.addAll(initial) }
    private val history = ArrayDeque<List<Tratto>>()
    fun snapshot() {
        history.addLast(strokes.toList()); if (history.size > 50) history.removeFirst()
    }
    fun undo() {
        if (history.isNotEmpty()) { val s = history.removeLast(); strokes.clear(); strokes.addAll(s) }
    }
}

class Notebook(
    val id: String, val title: String, val cover: Int, val paper: Paper,
    val pages: SnapshotStateList<PageData>
)

class Store(private val file: File) {
    val notebooks = mutableStateListOf<Notebook>()
    init { runCatching { load() } }

    fun save() {
        runCatching {
            val arr = JSONArray()
            notebooks.forEach { nb ->
                val o = JSONObject()
                o.put("id", nb.id); o.put("title", nb.title); o.put("cover", nb.cover); o.put("paper", nb.paper.name)
                val pages = JSONArray()
                nb.pages.forEach { pg ->
                    val strokes = JSONArray()
                    pg.strokes.forEach { s ->
                        val so = JSONObject()
                        so.put("c", s.color); so.put("w", s.width.toDouble()); so.put("k", s.kind)
                        val p = JSONArray()
                        s.pts.forEach { p.put(it.x.toDouble()); p.put(it.y.toDouble()) }
                        so.put("p", p); strokes.put(so)
                    }
                    pages.put(strokes)
                }
                o.put("pages", pages); arr.put(o)
            }
            file.writeText(arr.toString())
        }
    }

    private fun load() {
        if (!file.exists()) return
        val arr = JSONArray(file.readText())
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            val pages = mutableStateListOf<PageData>()
            val pa = o.getJSONArray("pages")
            for (j in 0 until pa.length()) {
                val sa = pa.getJSONArray(j)
                val list = mutableListOf<Tratto>()
                for (k in 0 until sa.length()) {
                    val so = sa.getJSONObject(k)
                    val p = so.getJSONArray("p")
                    val pts = (0 until p.length() / 2).map { Offset(p.getDouble(it * 2).toFloat(), p.getDouble(it * 2 + 1).toFloat()) }
                    list.add(Tratto(pts, so.getInt("c"), so.getDouble("w").toFloat(),
                        so.optInt("k", if (so.optBoolean("h", false)) Tool.HIGHLIGHTER.ordinal else Tool.PEN.ordinal)))
                }
                pages.add(PageData(list))
            }
            if (pages.isEmpty()) pages.add(PageData())
            notebooks.add(Notebook(o.getString("id"), o.getString("title"), o.getInt("cover"), Paper.valueOf(o.getString("paper")), pages))
        }
    }
}

val COVERS = listOf(0xFF1E88E5.toInt(), 0xFFE53935.toInt(), 0xFF43A047.toInt(), 0xFF8E24AA.toInt(), 0xFFFB8C00.toInt(), 0xFF37474F.toInt())
val INKS = listOf(
    Color.Black, Color(0xFF455A64), Color(0xFF1E88E5), Color(0xFF00ACC1), Color(0xFF43A047),
    Color(0xFF9CCC65), Color(0xFFFDD835), Color(0xFFFB8C00), Color(0xFFE53935), Color(0xFFD81B60),
    Color(0xFF8E24AA), Color(0xFF5E35B1), Color(0xFF6D4C41), Color(0xFF9E9E9E)
)

// ---------- Tema ----------
@Composable
fun NotesTheme(content: @Composable () -> Unit) {
    val scheme = if (isSystemInDarkTheme()) darkColorScheme(
        primary = Color(0xFFB8BEFF), onPrimary = Color(0xFF1B1F6B),
        primaryContainer = Color(0xFF343C9B), onPrimaryContainer = Color(0xFFE0E0FF),
        background = Color(0xFF111217), onBackground = Color(0xFFE4E4EA),
        surface = Color(0xFF1B1C22), onSurface = Color(0xFFE4E4EA),
        surfaceVariant = Color(0xFF2A2C36), onSurfaceVariant = Color(0xFFC6C6D0)
    ) else lightColorScheme(
        primary = Color(0xFF4F5BD5), onPrimary = Color.White,
        primaryContainer = Color(0xFFE1E3FF), onPrimaryContainer = Color(0xFF0B1068),
        background = Color(0xFFF4F5FA), onBackground = Color(0xFF1B1B21),
        surface = Color.White, onSurface = Color(0xFF1B1B21),
        surfaceVariant = Color(0xFFE9EAF2), onSurfaceVariant = Color(0xFF45464F)
    )
    MaterialTheme(colorScheme = scheme, content = content)
}

fun Color.darken(f: Float) = Color(red * f, green * f, blue * f, alpha)

// ---------- Activity ----------
class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val store = Store(File(filesDir, "notebooks.json"))
        setContent {
            NotesTheme {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) { App(store) }
            }
        }
    }
}

@Composable
fun App(store: Store) {
    var openId by rememberSaveable { mutableStateOf<String?>(null) }
    val nb = store.notebooks.firstOrNull { it.id == openId }
    BackHandler(enabled = nb != null) { openId = null }
    if (nb == null) Home(store) { openId = it } else Editor(store, nb) { openId = null }
}

// ---------- Componenti ----------
@Composable
fun Pill(label: String, selected: Boolean, hPad: Int = 16, onClick: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    Box(
        Modifier.clip(RoundedCornerShape(50))
            .background(if (selected) cs.primaryContainer else cs.surfaceVariant)
            .clickable(onClick = onClick)
            .padding(horizontal = hPad.dp, vertical = 10.dp)
    ) {
        Text(
            label, fontSize = 14.sp,
            color = if (selected) cs.onPrimaryContainer else cs.onSurfaceVariant,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal
        )
    }
}

@Composable
fun ColorDot(c: Color, selected: Boolean, onClick: () -> Unit) {
    Box(
        Modifier.size(30.dp).clip(CircleShape).background(c)
            .border(
                if (selected) 3.dp else 1.dp,
                if (selected) MaterialTheme.colorScheme.primary else Color.LightGray, CircleShape
            )
            .clickable(onClick = onClick)
    )
}

// ---------- Home ----------
@Composable
fun Home(store: Store, onOpen: (String) -> Unit) {
    var dialog by remember { mutableStateOf(false) }
    var toDelete by remember { mutableStateOf<Notebook?>(null) }
    val cs = MaterialTheme.colorScheme
    Scaffold(
        containerColor = Color.Transparent,
        floatingActionButton = {
            ExtendedFloatingActionButton(
                onClick = { dialog = true },
                shape = RoundedCornerShape(20.dp),
                containerColor = cs.primary, contentColor = cs.onPrimary,
                icon = { Icon(Icons.Default.Add, null) },
                text = { Text("Nuovo", fontWeight = FontWeight.SemiBold) }
            )
        }
    ) { pad ->
        Column(Modifier.padding(pad).padding(horizontal = 20.dp)) {
            Spacer(Modifier.height(24.dp))
            Text("notesgood", fontSize = 34.sp, fontWeight = FontWeight.Bold)
            val n = store.notebooks.size
            Text(
                if (n == 0) "Crea il tuo primo quaderno" else if (n == 1) "1 quaderno" else "$n quaderni",
                color = cs.onSurfaceVariant
            )
            Spacer(Modifier.height(20.dp))
            LazyVerticalGrid(
                GridCells.Adaptive(170.dp),
                horizontalArrangement = Arrangement.spacedBy(18.dp),
                verticalArrangement = Arrangement.spacedBy(18.dp),
                contentPadding = PaddingValues(bottom = 96.dp)
            ) {
                items(store.notebooks.toList(), key = { it.id }) { nb ->
                    NotebookCard(nb, onClick = { onOpen(nb.id) }, onLongClick = { toDelete = nb })
                }
            }
        }
    }
    if (dialog) NewNotebookDialog(
        onDismiss = { dialog = false },
        onCreate = { t, c, p ->
            store.notebooks.add(Notebook(UUID.randomUUID().toString(), t, c, p, mutableStateListOf(PageData())))
            store.save(); dialog = false
        })
    toDelete?.let { nb ->
        AlertDialog(
            onDismissRequest = { toDelete = null },
            title = { Text("Eliminare il quaderno?") },
            text = { Text("\"${nb.title}\" verrà eliminato per sempre.") },
            confirmButton = { TextButton({ store.notebooks.remove(nb); store.save(); toDelete = null }) { Text("Elimina") } },
            dismissButton = { TextButton({ toDelete = null }) { Text("Annulla") } }
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun NotebookCard(nb: Notebook, onClick: () -> Unit, onLongClick: () -> Unit) {
    val base = Color(nb.cover)
    Surface(
        shape = RoundedCornerShape(20.dp), shadowElevation = 6.dp,
        modifier = Modifier.fillMaxWidth().aspectRatio(0.78f)
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
    ) {
        Box(Modifier.background(Brush.linearGradient(listOf(base, base.darken(0.6f))))) {
            Box(
                Modifier.fillMaxHeight().width(14.dp).align(Alignment.CenterStart)
                    .background(Color.Black.copy(alpha = 0.15f))
            )
            Column(
                Modifier.fillMaxSize().padding(start = 30.dp, end = 16.dp, top = 16.dp, bottom = 16.dp),
                verticalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    if (nb.pages.size == 1) "1 pagina" else "${nb.pages.size} pagine",
                    color = Color.White.copy(alpha = 0.8f), fontSize = 12.sp
                )
                Text(
                    nb.title, color = Color.White, fontWeight = FontWeight.Bold, fontSize = 18.sp,
                    maxLines = 3, overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
fun NewNotebookDialog(onDismiss: () -> Unit, onCreate: (String, Int, Paper) -> Unit) {
    var title by remember { mutableStateOf("") }
    var cover by remember { mutableStateOf(COVERS[0]) }
    var paper by remember { mutableStateOf(Paper.LINES) }
    AlertDialog(
        onDismissRequest = onDismiss,
        shape = RoundedCornerShape(28.dp),
        title = { Text("Nuovo quaderno", fontWeight = FontWeight.Bold) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                OutlinedTextField(
                    title, { title = it }, label = { Text("Titolo") }, singleLine = true,
                    shape = RoundedCornerShape(14.dp)
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    COVERS.forEach { c -> ColorDot(Color(c), cover == c) { cover = c } }
                }
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Paper.values().toList().chunked(3).forEach { row ->
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            row.forEach { p -> Pill(p.label, paper == p, 12) { paper = p } }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton({ onCreate(title.ifBlank { "Quaderno" }, cover, paper) }) { Text("Crea") } },
        dismissButton = { TextButton(onDismiss) { Text("Annulla") } }
    )
}

// ---------- Editor ----------
@Composable
fun Editor(store: Store, nb: Notebook, onBack: () -> Unit) {
    var tool by remember { mutableStateOf(Tool.PEN) }
    var ink by remember { mutableStateOf(Color.Black) }
    var width by remember { mutableStateOf(4f) }
    var finger by remember { mutableStateOf(false) }
    var last by remember { mutableStateOf(0) }
    var scale by remember { mutableStateOf(1f) }
    var offset by remember { mutableStateOf(Offset.Zero) }
    var contentH by remember { mutableStateOf(0f) }
    var shape by remember { mutableStateOf(ShapeKind.AXES) }
    var showShapes by remember { mutableStateOf(false) }
    val coroutineScope = rememberCoroutineScope()
    val cs = MaterialTheme.colorScheme
    val ctx = LocalContext.current
    val exporter = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/pdf")) { uri ->
        if (uri != null) ctx.contentResolver.openOutputStream(uri)?.use { exportPdf(nb, it) }
    }

    Column(Modifier.fillMaxSize().systemBarsPadding()) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Pill("‹ Indietro", false, onClick = onBack)
            Text(
                nb.title, Modifier.weight(1f).padding(horizontal = 6.dp),
                fontWeight = FontWeight.Bold, fontSize = 18.sp, maxLines = 1, overflow = TextOverflow.Ellipsis
            )
            Pill("↶", false, 14) { nb.pages.getOrNull(last)?.undo(); store.save() }
            Pill("+ Pag.", false, 14) { nb.pages.add(PageData()); store.save() }
            if (scale > 1.01f) Pill("${(scale * 100).roundToInt()}%", true, 14) { scale = 1f; offset = Offset.Zero }
            Pill("PDF", true, 14) { exporter.launch("${nb.title}.pdf") }
        }
        Box(
            Modifier.weight(1f).fillMaxWidth().clipToBounds()
                .onSizeChanged { scale = 1f; offset = Offset.Zero }
                .pointerInput(Unit) {
                    var flingJob: Job? = null
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = true)
                        if (down.type == PointerType.Stylus || down.type == PointerType.Eraser) return@awaitEachGesture
                        flingJob?.cancel()
                        val vw = size.width.toFloat()
                        val vh = size.height.toFloat()
                        val slop = viewConfiguration.touchSlop
                        val tracker = VelocityTracker()
                        var pastSlop = false
                        var accZoom = 1f
                        var accPan = Offset.Zero
                        do {
                            val ev = awaitPointerEvent()
                            if (ev.changes.any { it.isConsumed }) break
                            val z = ev.calculateZoom()
                            val pan = ev.calculatePan()
                            val cen = ev.calculateCentroid(useCurrent = true)
                            if (!pastSlop) {
                                accZoom *= z
                                accPan += pan
                                val zoomMotion = abs(1f - accZoom) * ev.calculateCentroidSize(useCurrent = false)
                                if (zoomMotion > slop || accPan.getDistance() > slop) pastSlop = true
                            }
                            if (pastSlop && cen.isSpecified) {
                                val ns = (scale * z).coerceIn(1f, 5f)
                                val ratio = ns / scale
                                offset = clampOffset(cen + (offset - cen) * ratio + pan, ns, vw, vh, contentH)
                                scale = ns
                                tracker.addPosition(ev.changes[0].uptimeMillis, cen)
                                ev.changes.forEach { if (it.positionChanged()) it.consume() }
                            }
                        } while (ev.changes.any { it.pressed })
                        if (pastSlop) {
                            val v = tracker.calculateVelocity()
                            flingJob = coroutineScope.launch {
                                Animatable(offset, Offset.VectorConverter)
                                    .animateDecay(Offset(v.x, v.y), exponentialDecay<Offset>()) {
                                        offset = clampOffset(value, scale, vw, vh, contentH)
                                    }
                            }
                        }
                    }
                }
        ) {
            Column(
                Modifier
                    .layout { m, c ->
                        val p = m.measure(Constraints(c.maxWidth, c.maxWidth, 0, Constraints.Infinity))
                        layout(c.maxWidth, c.maxHeight) {
                            p.placeWithLayer(0, 0) {
                                scaleX = scale
                                scaleY = scale
                                translationX = offset.x
                                translationY = offset.y
                                transformOrigin = TransformOrigin(0f, 0f)
                            }
                        }
                    }
                    .onSizeChanged { contentH = it.height.toFloat() }
                    .padding(start = 12.dp, end = 12.dp, bottom = 24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                nb.pages.forEachIndexed { i, pg ->
                    Surface(
                        modifier = Modifier.widthIn(max = 900.dp).fillMaxWidth(),
                        shape = RoundedCornerShape(10.dp), shadowElevation = 4.dp, color = Color.White
                    ) {
                        PageView(nb.paper, pg, tool, ink, width, finger, shape,
                            onEdit = { last = i }, save = { store.save() })
                    }
                    Text("${i + 1} / ${nb.pages.size}", fontSize = 12.sp, color = cs.onSurfaceVariant)
                    Spacer(Modifier.height(8.dp))
                }
            }
        }
        if (showShapes) ShapePickerDialog(
            onPick = { shape = it; tool = Tool.SHAPE; showShapes = false },
            onDismiss = { showShapes = false }
        )
        Box(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp), contentAlignment = Alignment.Center) {
            Surface(
                modifier = Modifier.widthIn(max = 760.dp).fillMaxWidth(),
                shape = RoundedCornerShape(32.dp), shadowElevation = 10.dp, tonalElevation = 2.dp
            ) {
                Row(
                    Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Tool.values().forEach { t ->
                        if (t == Tool.SHAPE) Pill(if (tool == t) shape.label else t.label, tool == t) { showShapes = true }
                        else Pill(t.label, tool == t) { tool = t }
                    }
                    INKS.forEach { c -> ColorDot(c, ink == c) { ink = c; if (tool == Tool.ERASER) tool = Tool.PEN } }
                    Slider(width, { width = it }, valueRange = 1f..20f, modifier = Modifier.width(130.dp))
                    Text("Dito", fontSize = 14.sp, color = cs.onSurfaceVariant)
                    Switch(finger, { finger = it })
                }
            }
        }
    }
}

// ---------- Disegno e gomma ----------
fun distToSeg(p: Offset, a: Offset, b: Offset): Float {
    val abx = b.x - a.x
    val aby = b.y - a.y
    val l2 = abx * abx + aby * aby
    if (l2 < 1e-6f) return (p - a).getDistance()
    val t = (((p.x - a.x) * abx + (p.y - a.y) * aby) / l2).coerceIn(0f, 1f)
    return (p - Offset(a.x + abx * t, a.y + aby * t)).getDistance()
}

fun resample(pts: List<Offset>, step: Float = 4f): List<Offset> {
    if (pts.size < 2) return pts
    val out = ArrayList<Offset>()
    out.add(pts[0])
    for (i in 1 until pts.size) {
        val a = pts[i - 1]
        val b = pts[i]
        val d = (b - a).getDistance()
        val n = (d / step).toInt()
        for (k in 1..n) {
            val t = k * step / d
            out.add(Offset(a.x + (b.x - a.x) * t, a.y + (b.y - a.y) * t))
        }
        out.add(b)
    }
    return out
}

// Gomma a pixel: toglie solo la parte di tratto sotto la gomma e spezza il resto
fun erase(page: PageData, a: Offset, b: Offset, r: Float) {
    val result = mutableListOf<Tratto>()
    var changed = false
    for (s in page.strokes) {
        if (s.pts.none { distToSeg(it, a, b) < r }) { result.add(s); continue }
        changed = true
        var run = mutableListOf<Offset>()
        for (p in s.pts) {
            if (distToSeg(p, a, b) < r) {
                if (run.size >= 2) result.add(Tratto(run, s.color, s.width, s.kind))
                run = mutableListOf()
            } else run.add(p)
        }
        if (run.size >= 2) result.add(Tratto(run, s.color, s.width, s.kind))
    }
    if (changed) { page.strokes.clear(); page.strokes.addAll(result) }
}

fun effWidth(t: Tool, w: Float): Float = when (t) {
    Tool.PEN -> w
    Tool.FOUNTAIN -> w * 1.4f
    Tool.MARKER -> w * 2.5f
    Tool.PENCIL -> w * 0.8f
    Tool.HIGHLIGHTER -> w * 4f
    Tool.ERASER -> w
    Tool.SHAPE -> w
}

fun toolOf(k: Int): Tool = Tool.values()[k.coerceIn(0, Tool.values().size - 1)]

fun alphaOf(k: Int): Float = when (toolOf(k)) {
    Tool.HIGHLIGHTER -> 0.35f
    Tool.PENCIL -> 0.7f
    else -> 1f
}

fun taper(i: Int, n: Int): Float = (0.35f + 0.65f * minOf(i, n - 1 - i) / 10f).coerceAtMost(1f)

@Composable
fun PageView(
    paper: Paper, page: PageData, tool: Tool, ink: Color, width: Float, finger: Boolean, shape: ShapeKind,
    onEdit: () -> Unit, save: () -> Unit
) {
    var live by remember { mutableStateOf<List<Offset>>(emptyList()) }
    var eraserPos by remember { mutableStateOf<Offset?>(null) }
    var preview by remember { mutableStateOf<List<ShapeStroke>>(emptyList()) }
    val w = effWidth(tool, width)
    val er = 10f + width * 2f
    Canvas(
        Modifier.widthIn(max = 900.dp).fillMaxWidth().aspectRatio(PW / PH).background(Color.White)
            .pointerInput(tool, ink, width, finger, shape) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    if (down.type == PointerType.Touch && !finger) return@awaitEachGesture
                    val k = PW / size.width
                    val start = down.position * k
                    var prev = start
                    val pts = mutableListOf(prev)
                    page.snapshot(); onEdit()
                    when (tool) {
                        Tool.ERASER -> { erase(page, prev, prev, er); eraserPos = prev }
                        Tool.SHAPE -> preview = shapeResult(shape, start, prev)
                        else -> live = resample(pts)
                    }
                    down.consume()
                    var cancelled = false
                    while (true) {
                        val ev = awaitPointerEvent()
                        if (down.type == PointerType.Touch && ev.changes.count { it.pressed } > 1) { cancelled = true; break }
                        val c = ev.changes.firstOrNull { it.id == down.id } ?: break
                        if (!c.pressed) break
                        val p = c.position * k
                        when (tool) {
                            Tool.ERASER -> { erase(page, prev, p, er); eraserPos = p }
                            Tool.SHAPE -> preview = shapeResult(shape, start, p)
                            else -> { pts.add(p); live = resample(pts) }
                        }
                        prev = p
                        c.consume()
                    }
                    if (cancelled) { page.undo(); live = emptyList(); preview = emptyList(); eraserPos = null; return@awaitEachGesture }
                    if (tool == Tool.SHAPE) {
                        shapeResult(shape, start, prev).forEach { ss ->
                            page.strokes.add(Tratto(ss.pts, ink.toArgb(), w * ss.wMul, if (ss.light) Tool.PENCIL.ordinal else Tool.PEN.ordinal))
                        }
                    } else if (tool != Tool.ERASER) {
                        page.strokes.add(Tratto(resample(pts), ink.toArgb(), w, tool.ordinal))
                    }
                    live = emptyList(); preview = emptyList(); eraserPos = null
                    save()
                }
            }
    ) {
        val s = size.width / PW
        drawPaper(paper, s)
        page.strokes.forEach { drawTratto(it, s) }
        if (live.isNotEmpty()) drawTratto(Tratto(live, ink.toArgb(), w, tool.ordinal), s)
        preview.forEach {
            drawTratto(Tratto(it.pts, ink.toArgb(), w * it.wMul, if (it.light) Tool.PENCIL.ordinal else Tool.PEN.ordinal), s)
        }
        eraserPos?.let { drawCircle(Color.Gray, er * s, it * s, style = Stroke(width = 2f)) }
    }
}

// ---------- Template ----------
const val PAPER_COLOR = 0xFFBBCCDD.toInt()

fun paperLines(p: Paper): List<List<Float>> {
    val l = mutableListOf<List<Float>>()
    when (p) {
        Paper.BLANK, Paper.DOTS -> {}
        Paper.LINES -> {
            var y = 100f
            while (y < PH) { l.add(listOf(0f, y, PW, y)); y += 45f }
        }
        Paper.GRID -> {
            var y = 45f
            while (y < PH) { l.add(listOf(0f, y, PW, y)); y += 45f }
            var x = 45f
            while (x < PW) { l.add(listOf(x, 0f, x, PH)); x += 45f }
        }
        Paper.CORNELL -> {
            l.add(listOf(0f, 90f, PW, 90f))
            l.add(listOf(300f, 90f, 300f, 1150f))
            l.add(listOf(0f, 1150f, PW, 1150f))
            var y = 135f
            while (y < 1150f) { l.add(listOf(300f, y, PW, y)); y += 45f }
        }
        Paper.MUSIC -> {
            for (g in 0 until 9) {
                val y0 = 120f + g * 140f
                for (k in 0 until 5) l.add(listOf(50f, y0 + k * 14f, 950f, y0 + k * 14f))
            }
        }
        Paper.TODO -> {
            var y = 120f
            while (y < PH - 40f) {
                l.add(listOf(60f, y - 28f, 88f, y - 28f))
                l.add(listOf(88f, y - 28f, 88f, y))
                l.add(listOf(88f, y, 60f, y))
                l.add(listOf(60f, y, 60f, y - 28f))
                l.add(listOf(110f, y, 950f, y))
                y += 60f
            }
        }
    }
    return l
}

fun paperDots(p: Paper): List<Offset> {
    if (p != Paper.DOTS) return emptyList()
    val d = mutableListOf<Offset>()
    var y = 45f
    while (y < PH) {
        var x = 45f
        while (x < PW) { d.add(Offset(x, y)); x += 45f }
        y += 45f
    }
    return d
}

val LINES_CACHE: Map<Paper, List<List<Float>>> = Paper.values().associateWith { paperLines(it) }
val DOTS_CACHE: Map<Paper, List<Offset>> = Paper.values().associateWith { paperDots(it) }

fun DrawScope.drawPaper(p: Paper, s: Float) {
    val col = Color(PAPER_COLOR)
    LINES_CACHE[p]?.forEach { drawLine(col, Offset(it[0] * s, it[1] * s), Offset(it[2] * s, it[3] * s), 1f) }
    val dotCol = Color(0xFF9AA8B8)
    DOTS_CACHE[p]?.forEach { drawCircle(dotCol, 1.8f * s, it * s) }
}

fun DrawScope.drawTratto(t: Tratto, s: Float) {
    val tool = toolOf(t.kind)
    val c = Color(t.color).copy(alpha = alphaOf(t.kind))
    val w = t.width * s
    if (t.pts.size == 1) { drawCircle(c, w / 2, t.pts[0] * s); return }
    if (tool == Tool.FOUNTAIN) {
        val n = t.pts.size
        for (i in 1 until n) {
            drawLine(c, t.pts[i - 1] * s, t.pts[i] * s, strokeWidth = w * taper(i, n), cap = StrokeCap.Round)
        }
        return
    }
    val path = Path()
    val p0 = t.pts[0] * s
    path.moveTo(p0.x, p0.y)
    for (i in 1 until t.pts.size) {
        val a = t.pts[i - 1] * s
        val b = t.pts[i] * s
        path.quadraticBezierTo(a.x, a.y, (a.x + b.x) / 2, (a.y + b.y) / 2)
    }
    val l = t.pts.last() * s
    path.lineTo(l.x, l.y)
    drawPath(
        path, c,
        style = Stroke(
            width = w,
            cap = if (tool == Tool.HIGHLIGHTER) StrokeCap.Square else StrokeCap.Round,
            join = StrokeJoin.Round
        )
    )
}

// ---------- Esportazione PDF ----------
fun exportPdf(nb: Notebook, out: OutputStream) {
    val doc = PdfDocument()
    val scale = 595f / PW
    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND
    }
    val coverPage = doc.startPage(PdfDocument.PageInfo.Builder(595, 842, 1).create())
    drawCover(coverPage.canvas, nb)
    doc.finishPage(coverPage)
    nb.pages.forEachIndexed { i, pg ->
        val page = doc.startPage(PdfDocument.PageInfo.Builder(595, 842, i + 2).create())
        val c = page.canvas
        paint.style = Paint.Style.STROKE
        paint.strokeCap = Paint.Cap.ROUND
        paint.color = PAPER_COLOR; paint.alpha = 255; paint.strokeWidth = 0.6f
        LINES_CACHE[nb.paper]?.forEach { c.drawLine(it[0] * scale, it[1] * scale, it[2] * scale, it[3] * scale, paint) }
        val dots = DOTS_CACHE[nb.paper].orEmpty()
        if (dots.isNotEmpty()) {
            paint.style = Paint.Style.FILL
            paint.color = 0xFF9AA8B8.toInt(); paint.alpha = 255
            dots.forEach { c.drawCircle(it.x * scale, it.y * scale, 1.1f, paint) }
            paint.style = Paint.Style.STROKE
        }
        pg.strokes.forEach { t ->
            val tool = toolOf(t.kind)
            paint.color = t.color
            paint.alpha = (alphaOf(t.kind) * 255).toInt()
            paint.strokeCap = if (tool == Tool.HIGHLIGHTER) Paint.Cap.SQUARE else Paint.Cap.ROUND
            val n = t.pts.size
            if (tool == Tool.FOUNTAIN && n > 1) {
                for (j in 1 until n) {
                    paint.strokeWidth = t.width * scale * taper(j, n)
                    c.drawLine(t.pts[j - 1].x * scale, t.pts[j - 1].y * scale, t.pts[j].x * scale, t.pts[j].y * scale, paint)
                }
            } else {
                paint.strokeWidth = t.width * scale
                val path = android.graphics.Path()
                val p0 = t.pts[0]
                path.moveTo(p0.x * scale, p0.y * scale)
                if (n == 1) path.lineTo(p0.x * scale + 0.1f, p0.y * scale)
                for (j in 1 until n) {
                    val a = t.pts[j - 1]
                    val b = t.pts[j]
                    path.quadTo(a.x * scale, a.y * scale, (a.x + b.x) / 2 * scale, (a.y + b.y) / 2 * scale)
                }
                c.drawPath(path, paint)
            }
        }
        doc.finishPage(page)
    }
    doc.writeTo(out); doc.close()
}

fun clampOffset(o: Offset, s: Float, vw: Float, vh: Float, ch: Float): Offset {
    val minX = vw * (1f - s)
    val minY = minOf(0f, vh - ch * s)
    return Offset(o.x.coerceIn(minX, 0f), o.y.coerceIn(minY, 0f))
}

// Copertina del quaderno (prima pagina del PDF)
fun drawCover(c: android.graphics.Canvas, nb: Notebook) {
    val base = nb.cover
    val dark = Color(base).darken(0.6f).toArgb()
    val p = Paint(Paint.ANTI_ALIAS_FLAG)
    p.shader = android.graphics.LinearGradient(0f, 0f, 595f, 842f, base, dark, android.graphics.Shader.TileMode.CLAMP)
    c.drawRect(0f, 0f, 595f, 842f, p)
    p.shader = null
    p.style = Paint.Style.FILL
    p.color = 0x26000000
    c.drawRect(0f, 0f, 40f, 842f, p)
    val tp = android.text.TextPaint(Paint.ANTI_ALIAS_FLAG)
    tp.color = android.graphics.Color.WHITE
    tp.isFakeBoldText = true
    tp.textSize = 44f
    val layout = android.text.StaticLayout.Builder.obtain(nb.title, 0, nb.title.length, tp, 450).build()
    c.save()
    c.translate(80f, 842f - 80f - layout.height)
    layout.draw(c)
    c.restore()
    tp.isFakeBoldText = false
    tp.textSize = 16f
    tp.alpha = 200
    c.drawText(if (nb.pages.size == 1) "1 pagina" else "${nb.pages.size} pagine", 80f, 90f, tp)
}

// ---------- Forme: geometria, assi cartesiani, elettronica ----------
enum class ShapeKind(val label: String, val group: String) {
    LINE("Linea", "Geometria"), ARROW("Freccia", "Geometria"), DARROW("Freccia doppia", "Geometria"),
    RECT("Rettangolo", "Geometria"), ELLIPSE("Ellisse", "Geometria"), TRIANGLE("Triangolo", "Geometria"),
    RIGHT_TRI("Triangolo rettangolo", "Geometria"), RHOMBUS("Rombo", "Geometria"),
    HEX("Esagono", "Geometria"), STAR("Stella", "Geometria"),
    AXES("Assi cartesiani", "Assi e grafici"), AXES_Q1("Assi 1° quadrante", "Assi e grafici"),
    AXES_TICKS("Assi con tacche", "Assi e grafici"), AXES_GRID("Piano con griglia", "Assi e grafici"),
    NUMLINE("Retta numerica", "Assi e grafici"),
    RESISTOR("Resistore", "Elettronica"), CAPACITOR("Condensatore", "Elettronica"),
    INDUCTOR("Induttore", "Elettronica"), DIODE("Diodo", "Elettronica"), LED("LED", "Elettronica"),
    BATTERY("Batteria", "Elettronica"), ACSOURCE("Generatore AC", "Elettronica"),
    SWITCH("Interruttore", "Elettronica"), LAMP("Lampadina", "Elettronica"), GROUND("Massa", "Elettronica"),
    VOLTMETER("Voltmetro", "Elettronica"), AMMETER("Amperometro", "Elettronica"),
    OPAMP("Op-amp", "Elettronica"), TRANSISTOR("Transistor NPN", "Elettronica"), NODE("Nodo", "Elettronica");

    // true = la forma segue la direzione del trascinamento (da A a B)
    val oriented: Boolean
        get() = when (this) {
            LINE, ARROW, DARROW, RESISTOR, CAPACITOR, INDUCTOR, DIODE, LED, BATTERY,
            ACSOURCE, SWITCH, LAMP, GROUND, VOLTMETER, AMMETER -> true
            else -> false
        }
}

class ShapeStroke(val pts: List<Offset>, val wMul: Float = 1f, val light: Boolean = false)

fun circlePts(c: Offset, rx: Float, ry: Float = rx, n: Int = 48): List<Offset> =
    (0..n).map {
        val t = (it * 2.0 * Math.PI / n).toFloat()
        Offset(c.x + rx * cos(t), c.y + ry * sin(t))
    }

fun headPts(tip: Offset, u: Offset, size: Float): List<Offset> {
    val n = Offset(-u.y, u.x)
    return listOf(tip - u * size + n * (size * 0.5f), tip, tip - u * size - n * (size * 0.5f))
}

fun glyph(ch: Char, c: Offset, s: Float): List<List<Offset>> = when (ch) {
    'V' -> listOf(listOf(c + Offset(-s, -s), c + Offset(0f, s), c + Offset(s, -s)))
    'A' -> listOf(
        listOf(c + Offset(-s, s), c + Offset(0f, -s), c + Offset(s, s)),
        listOf(c + Offset(-s * 0.5f, s * 0.3f), c + Offset(s * 0.5f, s * 0.3f))
    )
    'x' -> listOf(
        listOf(c + Offset(-s, -s), c + Offset(s, s)),
        listOf(c + Offset(-s, s), c + Offset(s, -s))
    )
    'y' -> listOf(
        listOf(c + Offset(-s, -s), c),
        listOf(c + Offset(s, -s), c + Offset(-s * 0.6f, s * 1.8f))
    )
    else -> emptyList()
}

// Un tocco senza trascinare inserisce la forma a dimensione standard; le linee quasi
// orizzontali o verticali vengono raddrizzate.
fun placeShape(k: ShapeKind, a: Offset, b: Offset): Pair<Offset, Offset> {
    if ((b - a).getDistance() < 12f) {
        return if (k.oriented) a to Offset(a.x + 160f, a.y)
        else Offset(a.x - 110f, a.y - 110f) to Offset(a.x + 110f, a.y + 110f)
    }
    if (k.oriented) {
        val dx = b.x - a.x
        val dy = b.y - a.y
        if (kotlin.math.abs(dy) < kotlin.math.abs(dx) * 0.12f) return a to Offset(b.x, a.y)
        if (kotlin.math.abs(dx) < kotlin.math.abs(dy) * 0.12f) return a to Offset(a.x, b.y)
    }
    return a to b
}

fun shapeResult(k: ShapeKind, a: Offset, b: Offset): List<ShapeStroke> {
    val raw = if (k == ShapeKind.NODE) buildShape(k, a, a)
    else { val (pa, pb) = placeShape(k, a, b); buildShape(k, pa, pb) }
    return raw.map { ShapeStroke(resample(it.pts), it.wMul, it.light) }
}

fun buildShape(kind: ShapeKind, a: Offset, b: Offset): List<ShapeStroke> {
    val out = mutableListOf<ShapeStroke>()
    fun add(p0: Offset, p1: Offset) { out.add(ShapeStroke(listOf(p0, p1))) }
    fun addL(p: List<Offset>) { out.add(ShapeStroke(p)) }
    fun light(p: List<Offset>) { out.add(ShapeStroke(p, 0.4f, true)) }

    if (kind == ShapeKind.NODE) { addL(circlePts(a, 4f, 4f, 12)); return out }

    val pi = Math.PI.toFloat()
    val L = (b - a).getDistance()

    if (kind.oriented) {
        if (L < 8f) return out
        val u = (b - a) / L
        val nv = Offset(-u.y, u.x)
        fun pt(x: Float, y: Float) = a + u * x + nv * y
        val bl = if (L < 60f) L * 0.6f else minOf(L * 0.5f, 110f)
        val x0 = (L - bl) / 2f
        val x1 = x0 + bl
        val m = L / 2f
        fun leads(p0: Float, p1: Float) {
            if (p0 > 0.5f) add(a, pt(p0, 0f))
            if (p1 < L - 0.5f) add(pt(p1, 0f), b)
        }
        when (kind) {
            ShapeKind.LINE -> add(a, b)
            ShapeKind.ARROW -> { add(a, b); addL(headPts(b, u, minOf(24f, L * 0.3f))) }
            ShapeKind.DARROW -> {
                add(a, b)
                addL(headPts(b, u, minOf(24f, L * 0.3f)))
                addL(headPts(a, u * -1f, minOf(24f, L * 0.3f)))
            }
            ShapeKind.RESISTOR -> {
                leads(x0, x1)
                val hh = bl * 0.18f
                val zz = mutableListOf(pt(x0, 0f))
                for (k in 0 until 6) {
                    val x = x0 + bl * (k + 0.5f) / 6f
                    zz.add(pt(x, if (k % 2 == 0) -hh else hh))
                }
                zz.add(pt(x1, 0f))
                addL(zz)
            }
            ShapeKind.CAPACITOR -> {
                val g = maxOf(6f, bl * 0.15f)
                val ph = bl * 0.4f
                val p1 = m - g / 2f
                val p2 = m + g / 2f
                leads(p1, p2)
                add(pt(p1, -ph), pt(p1, ph))
                add(pt(p2, -ph), pt(p2, ph))
            }
            ShapeKind.INDUCTOR -> {
                leads(x0, x1)
                val rr = bl / 8f
                val pts = mutableListOf<Offset>()
                for (k in 0 until 4) {
                    val cxk = x0 + rr + k * 2f * rr
                    for (i in 0..12) {
                        val th = pi * (1f - i / 12f)
                        pts.add(pt(cxk + rr * cos(th), -rr * sin(th)))
                    }
                }
                addL(pts)
            }
            ShapeKind.DIODE, ShapeKind.LED -> {
                leads(x0, x1)
                val hgt = bl * 0.28f
                addL(listOf(pt(x0, -hgt), pt(x1, 0f), pt(x0, hgt), pt(x0, -hgt)))
                add(pt(x1, -hgt), pt(x1, hgt))
                if (kind == ShapeKind.LED) {
                    for (d in 0..1) {
                        val sx = x0 + bl * (0.35f + 0.25f * d)
                        val st = pt(sx, -hgt * 1.3f)
                        val en = pt(sx + bl * 0.25f, -hgt * 1.3f - bl * 0.3f)
                        add(st, en)
                        addL(headPts(en, (en - st) / (en - st).getDistance(), 7f))
                    }
                }
            }
            ShapeKind.BATTERY -> {
                val g = maxOf(6f, bl * 0.12f)
                val xs = listOf(-1.5f, -0.5f, 0.5f, 1.5f).map { m + it * g }
                leads(xs[0], xs[3])
                val lg = bl * 0.4f
                val sh = bl * 0.22f
                add(pt(xs[0], -lg), pt(xs[0], lg))
                add(pt(xs[1], -sh), pt(xs[1], sh))
                add(pt(xs[2], -lg), pt(xs[2], lg))
                add(pt(xs[3], -sh), pt(xs[3], sh))
            }
            ShapeKind.ACSOURCE -> {
                val rc = bl * 0.45f
                leads(m - rc, m + rc)
                addL(circlePts(pt(m, 0f), rc, rc, 40))
                addL((0..24).map { i ->
                    val t = i / 24f
                    pt(m - rc * 0.7f + rc * 1.4f * t, -rc * 0.4f * sin(2f * pi * t))
                })
            }
            ShapeKind.SWITCH -> {
                leads(x0, x1)
                addL(circlePts(pt(x0, 0f), 3f, 3f, 10))
                addL(circlePts(pt(x1, 0f), 3f, 3f, 10))
                add(pt(x0, 0f), pt(x1 - bl * 0.1f, -bl * 0.45f))
            }
            ShapeKind.LAMP -> {
                val rc = bl * 0.45f
                leads(m - rc, m + rc)
                addL(circlePts(pt(m, 0f), rc, rc, 40))
                val d = rc * 0.7071f
                add(pt(m - d, -d), pt(m + d, d))
                add(pt(m - d, d), pt(m + d, -d))
            }
            ShapeKind.GROUND -> {
                val sl = minOf(L * 0.5f, 50f)
                val xs0 = L - sl
                add(a, pt(xs0, 0f))
                add(pt(xs0, -sl * 0.5f), pt(xs0, sl * 0.5f))
                add(pt(xs0 + sl * 0.4f, -sl * 0.32f), pt(xs0 + sl * 0.4f, sl * 0.32f))
                add(pt(xs0 + sl * 0.8f, -sl * 0.14f), pt(xs0 + sl * 0.8f, sl * 0.14f))
            }
            ShapeKind.VOLTMETER, ShapeKind.AMMETER -> {
                val rc = bl * 0.5f
                leads(m - rc, m + rc)
                addL(circlePts(pt(m, 0f), rc, rc, 40))
                glyph(if (kind == ShapeKind.VOLTMETER) 'V' else 'A', pt(m, 0f), rc * 0.45f).forEach { addL(it) }
            }
            else -> {}
        }
        return out
    }

    // forme definite dal rettangolo trascinato
    val l = minOf(a.x, b.x)
    val r = maxOf(a.x, b.x)
    val t = minOf(a.y, b.y)
    val bt = maxOf(a.y, b.y)
    val w = r - l
    val h = bt - t
    val cx = (l + r) / 2f
    val cy = (t + bt) / 2f
    if (kind == ShapeKind.NUMLINE) { if (w < 20f) return out } else if (w < 8f || h < 8f) return out

    val hs = (minOf(w, h) * 0.05f).coerceIn(10f, 22f)
    fun xAxis(x0: Float, x1: Float, y: Float) {
        add(Offset(x0, y), Offset(x1, y))
        addL(headPts(Offset(x1, y), Offset(1f, 0f), hs))
        glyph('x', Offset(x1 - hs, y + hs * 2.2f), hs * 0.5f).forEach { addL(it) }
    }
    fun yAxis(y0: Float, y1: Float, x: Float) {
        add(Offset(x, y0), Offset(x, y1))
        addL(headPts(Offset(x, y1), Offset(0f, -1f), hs))
        glyph('y', Offset(x + hs * 2.2f, y1 + hs), hs * 0.5f).forEach { addL(it) }
    }

    when (kind) {
        ShapeKind.RECT -> addL(listOf(Offset(l, t), Offset(r, t), Offset(r, bt), Offset(l, bt), Offset(l, t)))
        ShapeKind.ELLIPSE -> addL(circlePts(Offset(cx, cy), w / 2f, h / 2f, 64))
        ShapeKind.TRIANGLE -> addL(listOf(Offset(cx, t), Offset(r, bt), Offset(l, bt), Offset(cx, t)))
        ShapeKind.RIGHT_TRI -> addL(listOf(Offset(l, t), Offset(l, bt), Offset(r, bt), Offset(l, t)))
        ShapeKind.RHOMBUS -> addL(listOf(Offset(cx, t), Offset(r, cy), Offset(cx, bt), Offset(l, cy), Offset(cx, t)))
        ShapeKind.HEX -> addL((0..6).map {
            val th = it * pi / 3f
            Offset(cx + w / 2f * cos(th), cy + h / 2f * sin(th))
        })
        ShapeKind.STAR -> addL((0..10).map {
            val rad = if (it % 2 == 0) 1f else 0.4f
            val th = -pi / 2f + it * pi / 5f
            Offset(cx + w / 2f * rad * cos(th), cy + h / 2f * rad * sin(th))
        })
        ShapeKind.AXES -> { xAxis(l, r, cy); yAxis(bt, t, cx) }
        ShapeKind.AXES_Q1 -> { xAxis(l, r, bt); yAxis(bt, t, l) }
        ShapeKind.AXES_TICKS -> {
            xAxis(l, r, cy); yAxis(bt, t, cx)
            var x = cx + 40f
            while (x < r - hs * 1.5f) { add(Offset(x, cy - 7f), Offset(x, cy + 7f)); x += 40f }
            x = cx - 40f
            while (x > l + 4f) { add(Offset(x, cy - 7f), Offset(x, cy + 7f)); x -= 40f }
            var y = cy + 40f
            while (y < bt - 4f) { add(Offset(cx - 7f, y), Offset(cx + 7f, y)); y += 40f }
            y = cy - 40f
            while (y > t + hs * 1.5f) { add(Offset(cx - 7f, y), Offset(cx + 7f, y)); y -= 40f }
        }
        ShapeKind.AXES_GRID -> {
            var x = cx
            while (x <= r) { light(listOf(Offset(x, t), Offset(x, bt))); x += 40f }
            x = cx - 40f
            while (x >= l) { light(listOf(Offset(x, t), Offset(x, bt))); x -= 40f }
            var y = cy
            while (y <= bt) { light(listOf(Offset(l, y), Offset(r, y))); y += 40f }
            y = cy - 40f
            while (y >= t) { light(listOf(Offset(l, y), Offset(r, y))); y -= 40f }
            xAxis(l, r, cy); yAxis(bt, t, cx)
        }
        ShapeKind.NUMLINE -> {
            add(Offset(l, cy), Offset(r, cy))
            addL(headPts(Offset(r, cy), Offset(1f, 0f), 12f))
            addL(headPts(Offset(l, cy), Offset(-1f, 0f), 12f))
            add(Offset(cx, cy - 12f), Offset(cx, cy + 12f))
            var x = cx + 40f
            while (x < r - 14f) { add(Offset(x, cy - 8f), Offset(x, cy + 8f)); x += 40f }
            x = cx - 40f
            while (x > l + 14f) { add(Offset(x, cy - 8f), Offset(x, cy + 8f)); x -= 40f }
        }
        ShapeKind.OPAMP -> {
            val lead = w * 0.2f
            val tl = l + lead
            val tr = r - lead
            addL(listOf(Offset(tl, t), Offset(tr, cy), Offset(tl, bt), Offset(tl, t)))
            val y1 = t + h * 0.28f
            val y2 = bt - h * 0.28f
            add(Offset(l, y1), Offset(tl, y1))
            add(Offset(l, y2), Offset(tl, y2))
            add(Offset(tr, cy), Offset(r, cy))
            val sg = minOf(w, h) * 0.07f
            val sx = tl + w * 0.04f
            add(Offset(sx, y1), Offset(sx + sg * 2f, y1))
            add(Offset(sx, y2), Offset(sx + sg * 2f, y2))
            add(Offset(sx + sg, y2 - sg), Offset(sx + sg, y2 + sg))
        }
        ShapeKind.TRANSISTOR -> {
            val bx = l + w * 0.4f
            val ex = l + w * 0.8f
            add(Offset(l, cy), Offset(bx, cy))
            add(Offset(bx, cy - h * 0.3f), Offset(bx, cy + h * 0.3f))
            addL(listOf(Offset(bx, cy - h * 0.18f), Offset(ex, t + h * 0.2f), Offset(ex, t)))
            val es = Offset(bx, cy + h * 0.18f)
            val ee = Offset(ex, bt - h * 0.2f)
            addL(listOf(es, ee, Offset(ex, bt)))
            val dir = (ee - es) / (ee - es).getDistance()
            addL(headPts(es + (ee - es) * 0.75f, dir, 10f))
        }
        else -> {}
    }
    return out
}

@Composable
fun ShapePickerDialog(onPick: (ShapeKind) -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        shape = RoundedCornerShape(28.dp),
        title = { Text("Forme", fontWeight = FontWeight.Bold) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                ShapeKind.values().groupBy { it.group }.forEach { (g, items) ->
                    Text(g, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.primary)
                    items.chunked(2).forEach { row ->
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            row.forEach { sk -> Pill(sk.label, false, 12) { onPick(sk) } }
                        }
                    }
                }
                Text(
                    "Trascina sulla pagina per disegnare la forma. Un tocco la inserisce a dimensione standard.",
                    fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        },
        confirmButton = { TextButton(onDismiss) { Text("Chiudi") } }
    )
}
