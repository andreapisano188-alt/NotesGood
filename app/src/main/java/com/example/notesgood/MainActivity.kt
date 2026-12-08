package com.example.notesgood

import android.graphics.Paint
import android.graphics.pdf.PdfDocument
import android.os.Bundle
import androidx.activity.ComponentActivity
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

enum class Tool { PEN, HIGHLIGHTER, ERASER }
enum class Paper(val label: String) { BLANK("Bianco"), LINES("Righe"), GRID("Quadretti") }

class Tratto(val pts: List<Offset>, val color: Int, val width: Float, val hl: Boolean)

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
                        so.put("c", s.color); so.put("w", s.width.toDouble()); so.put("h", s.hl)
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
                    list.add(Tratto(pts, so.getInt("c"), so.getDouble("w").toFloat(), so.getBoolean("h")))
                }
                pages.add(PageData(list))
            }
            if (pages.isEmpty()) pages.add(PageData())
            notebooks.add(Notebook(o.getString("id"), o.getString("title"), o.getInt("cover"), Paper.valueOf(o.getString("paper")), pages))
        }
    }
}

val COVERS = listOf(0xFF1E88E5.toInt(), 0xFFE53935.toInt(), 0xFF43A047.toInt(), 0xFF8E24AA.toInt(), 0xFFFB8C00.toInt(), 0xFF37474F.toInt())
val INKS = listOf(Color.Black, Color(0xFF1E88E5), Color(0xFFE53935), Color(0xFF43A047), Color(0xFFFB8C00), Color(0xFF8E24AA))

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
            Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                OutlinedTextField(
                    title, { title = it }, label = { Text("Titolo") }, singleLine = true,
                    shape = RoundedCornerShape(14.dp)
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    COVERS.forEach { c -> ColorDot(Color(c), cover == c) { cover = c } }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Paper.values().forEach { p -> Pill(p.label, paper == p, 12) { paper = p } }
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
            Pill("PDF", true, 14) { exporter.launch("${nb.title}.pdf") }
        }
        Column(
            Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            nb.pages.forEachIndexed { i, pg ->
                Surface(
                    modifier = Modifier.widthIn(max = 900.dp).fillMaxWidth(),
                    shape = RoundedCornerShape(10.dp), shadowElevation = 4.dp, color = Color.White
                ) {
                    PageView(nb.paper, pg, tool, ink, width, finger,
                        onEdit = { last = i }, save = { store.save() })
                }
                Text("${i + 1} / ${nb.pages.size}", fontSize = 12.sp, color = cs.onSurfaceVariant)
                Spacer(Modifier.height(8.dp))
            }
        }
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
                    listOf(Tool.PEN to "Penna", Tool.HIGHLIGHTER to "Evid.", Tool.ERASER to "Gomma").forEach { (t, l) ->
                        Pill(l, tool == t) { tool = t }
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

fun erase(page: PageData, p: Offset) {
    page.strokes.removeAll { s -> s.pts.any { (it - p).getDistance() < 20f } }
}

@Composable
fun PageView(
    paper: Paper, page: PageData, tool: Tool, ink: Color, width: Float, finger: Boolean,
    onEdit: () -> Unit, save: () -> Unit
) {
    var live by remember { mutableStateOf<List<Offset>>(emptyList()) }
    val hl = tool == Tool.HIGHLIGHTER
    val w = if (hl) width * 4f else width
    Canvas(
        Modifier.widthIn(max = 900.dp).fillMaxWidth().aspectRatio(PW / PH).background(Color.White)
            .pointerInput(tool, ink, width, finger) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    if (down.type == PointerType.Touch && !finger) return@awaitEachGesture
                    val k = PW / size.width
                    val pts = mutableListOf(down.position * k)
                    page.snapshot(); onEdit()
                    if (tool == Tool.ERASER) erase(page, pts.last()) else live = pts.toList()
                    down.consume()
                    while (true) {
                        val ev = awaitPointerEvent()
                        val c = ev.changes.firstOrNull { it.id == down.id } ?: break
                        if (!c.pressed) break
                        val p = c.position * k
                        pts.add(p)
                        if (tool == Tool.ERASER) erase(page, p) else live = pts.toList()
                        c.consume()
                    }
                    if (tool != Tool.ERASER) page.strokes.add(Tratto(pts, ink.toArgb(), w, hl))
                    live = emptyList()
                    save()
                }
            }
    ) {
        val s = size.width / PW
        drawPaper(paper, s)
        page.strokes.forEach { drawTratto(it, s) }
        if (live.isNotEmpty()) drawTratto(Tratto(live, ink.toArgb(), w, hl), s)
    }
}

fun DrawScope.drawPaper(p: Paper, s: Float) {
    val col = Color(0xFFBBCCDD)
    if (p == Paper.BLANK) return
    var y = 100f
    while (y < PH) { drawLine(col, Offset(0f, y * s), Offset(size.width, y * s), 1f); y += 45f }
    if (p == Paper.GRID) {
        var x = 45f
        while (x < PW) { drawLine(col, Offset(x * s, 0f), Offset(x * s, size.height), 1f); x += 45f }
    }
}

fun DrawScope.drawTratto(t: Tratto, s: Float) {
    var c = Color(t.color)
    if (t.hl) c = c.copy(alpha = 0.35f)
    val w = t.width * s
    if (t.pts.size == 1) { drawCircle(c, w / 2, t.pts[0] * s); return }
    val path = Path()
    val p0 = t.pts[0] * s
    path.moveTo(p0.x, p0.y)
    for (i in 1 until t.pts.size) {
        val a = t.pts[i - 1] * s; val b = t.pts[i] * s
        path.quadraticBezierTo(a.x, a.y, (a.x + b.x) / 2, (a.y + b.y) / 2)
    }
    val l = t.pts.last() * s
    path.lineTo(l.x, l.y)
    drawPath(path, c, style = Stroke(width = w, cap = StrokeCap.Round, join = StrokeJoin.Round))
}

// ---------- Esportazione PDF ----------
fun exportPdf(nb: Notebook, out: OutputStream) {
    val doc = PdfDocument()
    val scale = 595f / PW
    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND
    }
    nb.pages.forEachIndexed { i, pg ->
        val page = doc.startPage(PdfDocument.PageInfo.Builder(595, 842, i + 1).create())
        val c = page.canvas
        if (nb.paper != Paper.BLANK) {
            paint.color = 0xFFBBCCDD.toInt(); paint.alpha = 255; paint.strokeWidth = 0.6f
            var y = 100f
            while (y < PH) { c.drawLine(0f, y * scale, 595f, y * scale, paint); y += 45f }
            if (nb.paper == Paper.GRID) {
                var x = 45f
                while (x < PW) { c.drawLine(x * scale, 0f, x * scale, 842f, paint); x += 45f }
            }
        }
        pg.strokes.forEach { t ->
            paint.color = t.color
            paint.alpha = if (t.hl) 90 else 255
            paint.strokeWidth = t.width * scale
            val path = android.graphics.Path()
            val p0 = t.pts[0]
            path.moveTo(p0.x * scale, p0.y * scale)
            if (t.pts.size == 1) path.lineTo(p0.x * scale + 0.1f, p0.y * scale)
            for (j in 1 until t.pts.size) {
                val a = t.pts[j - 1]; val b = t.pts[j]
                path.quadTo(a.x * scale, a.y * scale, (a.x + b.x) / 2 * scale, (a.y + b.y) / 2 * scale)
            }
            c.drawPath(path, paint)
        }
        doc.finishPage(page)
    }
    doc.writeTo(out); doc.close()
}
