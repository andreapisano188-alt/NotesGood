package com.example.notesgood

import android.graphics.Paint
import android.graphics.pdf.PdfDocument
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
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
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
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

// ---------- Activity ----------
class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val store = Store(File(filesDir, "notebooks.json"))
        setContent { MaterialTheme { Surface(Modifier.fillMaxSize()) { App(store) } } }
    }
}

@Composable
fun App(store: Store) {
    var openId by remember { mutableStateOf<String?>(null) }
    val nb = store.notebooks.firstOrNull { it.id == openId }
    BackHandler(enabled = nb != null) { openId = null }
    if (nb == null) Home(store) { openId = it } else Editor(store, nb) { openId = null }
}

// ---------- Home ----------
@Composable
fun Home(store: Store, onOpen: (String) -> Unit) {
    var dialog by remember { mutableStateOf(false) }
    Scaffold(floatingActionButton = {
        FloatingActionButton(onClick = { dialog = true }) { Icon(Icons.Default.Add, "Nuovo quaderno") }
    }) { pad ->
        Column(Modifier.padding(pad).padding(16.dp)) {
            Text("I miei quaderni", fontSize = 28.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(12.dp))
            LazyVerticalGrid(
                GridCells.Adaptive(160.dp),
                horizontalArrangement = Arrangement.spacedBy(16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(store.notebooks.toList(), key = { it.id }) { nb ->
                    Column {
                        Box(
                            Modifier.fillMaxWidth().aspectRatio(0.75f).clip(RoundedCornerShape(10.dp))
                                .background(Color(nb.cover)).clickable { onOpen(nb.id) },
                            contentAlignment = Alignment.BottomStart
                        ) {
                            Text(nb.title, color = Color.White, fontWeight = FontWeight.Bold, modifier = Modifier.padding(12.dp))
                        }
                        TextButton({ store.notebooks.remove(nb); store.save() }) { Text("Elimina") }
                    }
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
}

@Composable
fun NewNotebookDialog(onDismiss: () -> Unit, onCreate: (String, Int, Paper) -> Unit) {
    var title by remember { mutableStateOf("") }
    var cover by remember { mutableStateOf(COVERS[0]) }
    var paper by remember { mutableStateOf(Paper.LINES) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Nuovo quaderno") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(title, { title = it }, label = { Text("Titolo") }, singleLine = true)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    COVERS.forEach { c -> ColorDot(Color(c), cover == c) { cover = c } }
                }
                Paper.values().forEach { p ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(paper == p, { paper = p }); Text(p.label)
                    }
                }
            }
        },
        confirmButton = { TextButton({ onCreate(title.ifBlank { "Quaderno" }, cover, paper) }) { Text("Crea") } },
        dismissButton = { TextButton(onDismiss) { Text("Annulla") } }
    )
}

@Composable
fun ColorDot(c: Color, selected: Boolean, onClick: () -> Unit) {
    Box(
        Modifier.size(34.dp).clip(CircleShape).background(c)
            .border(if (selected) 3.dp else 1.dp, if (selected) MaterialTheme.colorScheme.primary else Color.LightGray, CircleShape)
            .clickable(onClick = onClick)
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
    val ctx = LocalContext.current
    val exporter = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/pdf")) { uri ->
        if (uri != null) ctx.contentResolver.openOutputStream(uri)?.use { exportPdf(nb, it) }
    }

    Column(Modifier.fillMaxSize().background(Color(0xFFE0E0E0))) {
        Row(
            Modifier.fillMaxWidth().background(Color.White).padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            TextButton(onBack) { Text("Indietro") }
            Text(nb.title, Modifier.weight(1f), fontWeight = FontWeight.Bold)
            TextButton({ nb.pages.getOrNull(last)?.undo(); store.save() }) { Text("Annulla") }
            TextButton({ nb.pages.add(PageData()); store.save() }) { Text("+ Pagina") }
            TextButton({ exporter.launch("${nb.title}.pdf") }) { Text("PDF") }
        }
        Column(
            Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            nb.pages.forEachIndexed { i, pg ->
                PageView(nb.paper, pg, tool, ink, width, finger,
                    onEdit = { last = i }, save = { store.save() })
            }
        }
        Row(
            Modifier.fillMaxWidth().background(Color.White).horizontalScroll(rememberScrollState()).padding(8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            listOf(Tool.PEN to "Penna", Tool.HIGHLIGHTER to "Evidenz.", Tool.ERASER to "Gomma").forEach { (t, l) ->
                if (tool == t) Button({ tool = t }) { Text(l) } else OutlinedButton({ tool = t }) { Text(l) }
            }
            INKS.forEach { c -> ColorDot(c, ink == c) { ink = c; if (tool == Tool.ERASER) tool = Tool.PEN } }
            Slider(width, { width = it }, valueRange = 1f..20f, modifier = Modifier.width(140.dp))
            Text("Dito")
            Switch(finger, { finger = it })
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
