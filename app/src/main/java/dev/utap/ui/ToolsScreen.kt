package dev.utap.ui

import android.content.ClipData
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.automirrored.outlined.CompareArrows
import androidx.compose.material.icons.automirrored.outlined.ManageSearch
import androidx.compose.material.icons.automirrored.outlined.Send
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.utap.data.ReplayTaskManager
import dev.utap.data.ReplayTaskStatus
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.utap.data.BodyInspection
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val MaxToolInputChars = 262144

@Composable fun ToolsScreen(initial: String = "", wide: Boolean = false) {
    if (initial.isNotBlank()) {
        ToolsWorkbench(initial, wide, onBack = null)
        return
    }
    var activeTool by rememberSaveable { mutableStateOf<String?>(null) }
    var composeRequest by remember { mutableStateOf(false) }
    val back = { activeTool = null }
    BackHandler(enabled = activeTool != null, onBack = back)
    if (composeRequest) ReplayDialog(packet = null) { composeRequest = false }
    when (activeTool) {
        "codec" -> ToolsWorkbench("", wide, onBack = back)
        "ws" -> WebSocketClientTool(back)
        "tasks" -> ReplayTasksTool(back)
        "diff" -> TextDiffTool(back)
        "aes" -> AesManualTool(back)
        "hash" -> HashTool(back)
        "jwt" -> JwtTool(back)
        "time" -> TimestampTool(back)
        "regex" -> RegexTesterTool(back)
        "qr" -> QrGeneratorTool(back)
        "unicode" -> UnicodeTool(back)
        else -> ToolboxGrid(wide) { if (it == "http") composeRequest = true else activeTool = it }
    }
}

private data class ToolTile(val id: String, val title: String, val icon: ImageVector, val subtitle: String = "")

private val toolboxGroups = listOf(
    "Requests & Debugging" to listOf(
        ToolTile("http", "HTTP Builder", Icons.AutoMirrored.Outlined.Send),
        ToolTile("ws", "WebSocket Client", Icons.Outlined.SyncAlt),
        ToolTile("tasks", "Scheduled Replay", Icons.Outlined.Repeat),
    ),
    "Inspect & Convert" to listOf(
        ToolTile("codec", "Codec Pipeline", Icons.Outlined.DataObject, "JSON / Base64 / Gzip / Brotli / PB"),
        ToolTile("diff", "Text Diff", Icons.AutoMirrored.Outlined.CompareArrows),
    ),
    "Crypto & Auth" to listOf(
        ToolTile("aes", "AES Cipher", Icons.Outlined.Lock),
        ToolTile("hash", "Hash / HMAC", Icons.Outlined.Tag),
        ToolTile("jwt", "JWT Decoder", Icons.Outlined.Key),
    ),
    "Utilities" to listOf(
        ToolTile("qr", "QR Generator", Icons.Outlined.QrCode2),
        ToolTile("time", "Timestamp", Icons.Outlined.Schedule),
        ToolTile("regex", "Regex Tester", Icons.AutoMirrored.Outlined.ManageSearch),
        ToolTile("unicode", "Unicode Escape", Icons.Outlined.Translate),
    ),
)

@Composable
private fun ToolboxGrid(wide: Boolean, open: (String) -> Unit) {
    val tasks by ReplayTaskManager.shared.tasks.collectAsStateWithLifecycle()
    val running = tasks.count { it.status == ReplayTaskStatus.RUNNING }
    val colors = MaterialTheme.colorScheme
    val semantic = LocalUTapColors.current
    val tints = listOf(semantic.info to semantic.infoContainer, colors.primary to colors.primaryContainer,
        semantic.accent to semantic.accentContainer, semantic.success to semantic.successContainer)
    LazyVerticalGrid(GridCells.Fixed(if (wide) 3 else 2), modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = 20.dp), horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item(span = { GridItemSpan(maxLineSpan) }) { PageHeading("Toolbox") }
        toolboxGroups.forEachIndexed { index, (group, tiles) ->
            item(key = group, span = { GridItemSpan(maxLineSpan) }) {
                Text(group, Modifier.padding(top = 8.dp), style = MaterialTheme.typography.titleMedium)
            }
            tiles.forEach { tile ->
                item(key = tile.id) {
                    Surface(onClick = { open(tile.id) }, shape = MaterialTheme.shapes.large,
                        color = colors.surfaceContainerLow, modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                Surface(shape = CircleShape, color = tints[index].second) {
                                    Icon(tile.icon, null, Modifier.padding(9.dp).size(22.dp), tint = tints[index].first)
                                }
                                if (tile.id == "tasks" && running > 0) Badge { Text("$running") }
                            }
                            Text(tile.title, style = MaterialTheme.typography.titleSmall)
                            if (tile.subtitle.isNotEmpty()) SmallLabel(tile.subtitle)
                        }
                    }
                }
            }
        }
    }
}

@Composable internal fun ToolsWorkbench(initial: String, wide: Boolean, onBack: (() -> Unit)?) {
    var composeRequest by remember { mutableStateOf(false) }
    var input by remember(initial) { mutableStateOf(initial) }
    var menu by remember { mutableStateOf(false) }
    var tool by remember { mutableStateOf(BodyInspection.tools.first()) }
    var result by remember(initial) { mutableStateOf<Result<String>?>(null) }
    var busy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val clipboard = LocalClipboard.current
    val context = LocalContext.current
    val focus = LocalFocusManager.current
    val colors = MaterialTheme.colorScheme

    if (composeRequest) ReplayDialog(packet = null) { composeRequest = false }
    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            if (onBack != null) IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Outlined.ArrowBack, "Back to traffic")
            }
            Text("Tools", Modifier.weight(1f), style = MaterialTheme.typography.headlineSmall)
            FilledTonalButton(onClick = { composeRequest = true }) { Text("OkHttp Request") }
        }
        AdaptiveColumns(wide, Modifier.weight(1f).fillMaxWidth(), spacing = 12.dp, primary = {
            Surface(color = colors.surfaceContainerLow, shape = RoundedCornerShape(20.dp)) {
                Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.weight(1f)) {
                            FilterChip(
                                selected = false, enabled = !busy, onClick = { menu = true },
                                label = { Text(tool, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                                trailingIcon = { Icon(Icons.Outlined.ExpandMore, null, Modifier.size(16.dp)) },
                            )
                            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                                BodyInspection.tools.forEach { name ->
                                    DropdownMenuItem(text = { Text(name) },
                                        onClick = { tool = name; menu = false },
                                        trailingIcon = { if (tool == name) Icon(Icons.Outlined.Check, "Selected", Modifier.size(18.dp)) })
                                }
                            }
                        }
                        IconButton(onClick = {
                            scope.launch {
                                val pasted = clipboard.getClipEntry()?.clipData?.getItemAt(0)?.text
                                when {
                                    pasted.isNullOrEmpty() -> Toast.makeText(context, "Clipboard has no text", Toast.LENGTH_SHORT).show()
                                    pasted.length > MaxToolInputChars -> Toast.makeText(context, "Input exceeds $MaxToolInputChars characters", Toast.LENGTH_SHORT).show()
                                    else -> input = pasted.toString()
                                }
                            }
                        }, enabled = !busy) { Icon(Icons.Outlined.ContentPaste, "Paste to input", Modifier.size(20.dp)) }
                        TextButton(
                            onClick = { input = ""; result = null; focus.clearFocus() },
                            enabled = !busy && (input.isNotEmpty() || result != null),
                        ) { Text("Clear") }
                    }
                    val inputLabel = when (tool) {
                        "Gzip Decompress", "Brotli Decompress", "Protobuf", "Base64 Decode" -> "Base64 input"
                        "Hex → Text" -> "Hex input"
                        else -> "Input"
                    }
                    val editorStyle = MaterialTheme.typography.bodyMedium.copy(fontFamily = Mono, color = colors.onSurface)
                    Surface(color = colors.surfaceContainer, shape = RoundedCornerShape(14.dp)) {
                        BasicTextField(
                            value = input, onValueChange = { input = it.take(MaxToolInputChars) },
                            modifier = Modifier.fillMaxWidth().semantics { contentDescription = inputLabel },
                            readOnly = busy, minLines = 4, maxLines = 9,
                            textStyle = editorStyle, cursorBrush = SolidColor(colors.primary),
                            decorationBox = { inner ->
                                Box(Modifier.fillMaxWidth().padding(12.dp)) {
                                    if (input.isEmpty()) Text("Paste content to transform…", style = editorStyle, color = colors.onSurfaceVariant)
                                    inner()
                                }
                            },
                        )
                    }
                    Button(onClick = {
                        focus.clearFocus()
                        val selectedTool = tool
                        val source = input
                        busy = true
                        scope.launch {
                            try {
                                result = withContext(Dispatchers.Default) { runCatching { BodyInspection.transform(selectedTool, source) } }
                            } finally {
                                busy = false
                            }
                        }
                    }, modifier = Modifier.fillMaxWidth(), enabled = input.isNotEmpty() && !busy) {
                        Text(if (busy) "Converting…" else "Convert")
                    }
                }
            }
        }) {
            result?.let { conversion ->
                val output = conversion.getOrElse { "Conversion failed: ${it.message}" }
                Surface(color = colors.surfaceContainerLow, shape = RoundedCornerShape(20.dp)) {
                    Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Text("Result", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                            if (conversion.isSuccess && output.isNotEmpty()) {
                                TextButton(onClick = { input = output; result = null }, enabled = !busy) { Text("Use as input") }
                            }
                            IconButton(onClick = {
                                scope.launch { clipboard.setClipEntry(ClipEntry(ClipData.newPlainText("Transform result", output))) }
                            }, enabled = output.isNotEmpty()) { Icon(Icons.Outlined.ContentCopy, "Copy result", Modifier.size(20.dp)) }
                        }
                        SelectionContainer {
                            Text(output.ifEmpty { "(Empty result)" }, style = MaterialTheme.typography.bodySmall.copy(fontFamily = Mono),
                                color = if (conversion.isFailure) colors.error else colors.onSurface)
                        }
                    }
                }
            }
            Spacer(Modifier.height(4.dp))
        }
    }
}
