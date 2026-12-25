@file:OptIn(ExperimentalLayoutApi::class)

package dev.utap.ui

import android.content.ClipData
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Repeat
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.utap.data.AesMode
import dev.utap.data.CryptoEncoding
import dev.utap.data.DiffResult
import dev.utap.data.HashAlgorithm
import dev.utap.data.RegexTestResult
import dev.utap.data.ReplayTaskManager
import dev.utap.data.ReplayTaskStatus
import dev.utap.data.TextDiff
import dev.utap.data.ToolboxEngine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString

@Composable
private fun ToolPage(title: String, onBack: () -> Unit, content: LazyListScope.() -> Unit) {
    Column(Modifier.fillMaxSize()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, "Back to Toolbox") }
            Text(title, style = MaterialTheme.typography.headlineSmall)
        }
        LazyColumn(modifier = Modifier.fillMaxWidth().weight(1f).imePadding(),
            contentPadding = PaddingValues(horizontal = 4.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp), content = content)
    }
}

@Composable
private fun ToolField(label: String, value: String, change: (String) -> Unit, lines: Int = 1,
    hint: String? = null, enabled: Boolean = true) {
    OutlinedTextField(value, change, Modifier.fillMaxWidth(), label = { Text(label) },
        placeholder = { if (hint != null) Text(hint) }, enabled = enabled, singleLine = lines == 1,
        minLines = lines, maxLines = if (lines == 1) 1 else 8,
        textStyle = MaterialTheme.typography.bodyMedium.copy(fontFamily = Mono))
}

@Composable
private fun Actions(content: @Composable FlowRowScope.() -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), content = content)
}

@Composable
private fun ToolCard(content: @Composable ColumnScope.() -> Unit) {
    Surface(shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surfaceContainerLow) {
        Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp), content = content)
    }
}

@Composable
private fun CopyValue(label: String, value: String) {
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()
    IconButton(onClick = { scope.launch { clipboard.setClipEntry(ClipEntry(ClipData.newPlainText(label, value))) } }) {
        Icon(Icons.Outlined.ContentCopy, "Copy $label")
    }
}

@Composable
private fun OutputCard(label: String, value: String, reuseLabel: String = "", reuse: (() -> Unit)? = null) {
    ToolCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(label, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
            if (reuse != null) TextButton(onClick = reuse) { Text(reuseLabel) }
            CopyValue(label, value)
        }
        SelectionContainer { Text(value.ifEmpty { "(Empty)" }, fontFamily = Mono) }
    }
}

@Composable
private fun <T> Choice(title: String, selected: T, options: List<T>, label: (T) -> String, change: (T) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        OutlinedButton(onClick = { expanded = true }) { Text("$title · ${label(selected)}") }
        DropdownMenu(expanded, { expanded = false }) {
            options.forEach { option ->
                DropdownMenuItem(text = { Text(label(option)) }, onClick = {
                    change(option)
                    expanded = false
                })
            }
        }
    }
}

// Key the computation to its inputs so an edit also clears any obsolete result.
private class ToolJob<T>(private val scope: CoroutineScope) {
    var result by mutableStateOf<Result<T>?>(null)
        private set
    var busy by mutableStateOf(false)
        private set

    fun clear() {
        result = null
    }

    fun run(operation: () -> T) {
        if (busy) return
        busy = true
        scope.launch {
            try {
                result = withContext(Dispatchers.Default) { runCatching(operation) }
            } finally {
                busy = false
            }
        }
    }
}

@Composable
private fun <T> toolJob(vararg inputs: Any?): ToolJob<T> = key(inputs.toList()) {
    val scope = rememberCoroutineScope()
    remember { ToolJob(scope) }
}

@Composable
private fun JobFeedback(busy: Boolean, error: Throwable?) {
    if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
    if (error != null) Text(error.localizedMessage ?: "Action failed", color = MaterialTheme.colorScheme.error)
}

private data class SocketEntry(val direction: String, val timestamp: Long, val payload: String)
private val websocketClient by lazy { OkHttpClient() }

@Composable
internal fun WebSocketClientTool(onBack: () -> Unit) {
    var url by remember { mutableStateOf("") }
    var headers by remember { mutableStateOf("") }
    var message by remember { mutableStateOf("") }
    var socket by remember { mutableStateOf<WebSocket?>(null) }
    var connected by remember { mutableStateOf(false) }
    var closing by remember { mutableStateOf(false) }
    val entries = remember { mutableStateListOf<SocketEntry>() }
    var omitted by remember { mutableIntStateOf(0) }
    val scope = rememberCoroutineScope()
    fun log(direction: String, text: String) {
        if (entries.size == 200) {
            entries.removeAt(0)
            omitted++
        }
        val preview = if (text.length > 8192) text.take(8192) + "… (truncated)" else text
        entries.add(SocketEntry(direction, System.currentTimeMillis(), preview))
    }
    fun disconnect() {
        val previous = socket
        socket = null
        closing = false
        if (connected) previous?.close(1000, null) else previous?.cancel()
        connected = false
    }
    DisposableEffect(Unit) { onDispose { disconnect() } }
    fun connect() {
        try {
            val address = url.trim()
            require(address.startsWith("ws://", true) || address.startsWith("wss://", true)) { "Enter a ws:// or wss:// URL" }
            val builder = Request.Builder().url(address)
            headers.lineSequence().filter { it.isNotBlank() }.forEachIndexed { index, line ->
                require(line.indexOf(':') > 0) { "Header line ${index + 1} is missing name or colon" }
                builder.addHeader(line.substringBefore(':').trim(), line.substringAfter(':').trim())
            }
            socket = websocketClient.newWebSocket(builder.build(), object : WebSocketListener() {
                // Dispatch to the UI and ignore callbacks from an earlier connection.
                private fun update(source: WebSocket, action: () -> Unit) {
                    scope.launch(Dispatchers.Main) { if (source === socket) action() }
                }
                override fun onOpen(webSocket: WebSocket, response: Response) = update(webSocket) {
                    connected = true
                    log("System", "Connected · HTTP ${response.code}")
                }
                override fun onMessage(webSocket: WebSocket, text: String) = update(webSocket) { log("In", text) }
                override fun onMessage(webSocket: WebSocket, bytes: ByteString) = update(webSocket) {
                    val preview = bytes.substring(0, minOf(bytes.size, 4096)).hex()
                    log("In", "Binary · ${bytes.size} bytes\n$preview")
                }
                override fun onClosing(webSocket: WebSocket, code: Int, reason: String) = update(webSocket) {
                    connected = false
                    closing = true
                    webSocket.close(1000, null)
                    log("System", "Peer closed · $code $reason")
                }
                override fun onClosed(webSocket: WebSocket, code: Int, reason: String) = update(webSocket) {
                    connected = false
                    socket = null
                    closing = false
                    log("System", "Disconnected · $code $reason")
                }
                override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) = update(webSocket) {
                    connected = false
                    socket = null
                    closing = false
                    log("System", "Connection failed · ${t.localizedMessage ?: response?.code ?: "Network error"}")
                }
            })
            log("System", "Connecting")
        } catch (e: IllegalArgumentException) {
            log("System", e.localizedMessage ?: "Invalid connection parameters")
        }
    }
    ToolPage("WebSocket Client", onBack) {
        item { ToolField("URL", url, { url = it }, hint = "wss://echo.websocket.events", enabled = socket == null) }
        item { ToolField("Headers (optional)", headers, { headers = it }, 2, "One Name: Value per line", socket == null) }
        item {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Button(onClick = {
                    if (socket == null) connect() else {
                        disconnect()
                        log("System", "Disconnected")
                    }
                }, enabled = socket != null || url.isNotBlank()) { Text(if (socket == null) "Connect" else "Disconnect") }
                Tag(if (connected) "Connected" else if (closing) "Closing" else if (socket != null) "Connecting" else "Disconnected",
                    if (connected) TagTone.Success else TagTone.Neutral)
            }
        }
        item { ToolField("Message", message, { message = it }, 2) }
        item {
            Actions {
                Button(onClick = {
                    if (socket?.send(message) == true) {
                        log("Out", message)
                        message = ""
                    } else log("System", "Failed to enqueue message")
                }, enabled = connected) { Text("Send") }
                TextButton(onClick = { entries.clear(); omitted = 0 }, enabled = entries.isNotEmpty()) { Text("Clear log") }
            }
        }
        if (omitted > 0) item { SmallLabel("Keeping last 200 entries; $omitted omitted") }
        items(entries) { entry ->
            ToolCard {
                SmallLabel("${entry.direction} · ${timeOf(entry.timestamp)}")
                SelectionContainer { Text(entry.payload, fontFamily = Mono) }
            }
        }
    }
}

@Composable
internal fun ReplayTasksTool(onBack: () -> Unit) {
    val manager = ReplayTaskManager.shared
    val tasks by manager.tasks.collectAsStateWithLifecycle()
    ToolPage("Scheduled Replay", onBack) {
        if (tasks.isEmpty()) item {
            EmptyState(Icons.Outlined.Repeat, "No scheduled tasks", "Open \"Advanced / Scheduled Replay\" from the HTTP Builder menu to start a task.")
        }
        if (tasks.any { it.status == ReplayTaskStatus.COMPLETED || it.status == ReplayTaskStatus.CANCELLED }) item {
            TextButton(onClick = { manager.clearFinished() }) { Text("Clear finished") }
        }
        items(tasks, key = { it.id }) { task ->
            ToolCard {
                Text(task.title, style = MaterialTheme.typography.titleMedium)
                val tone = when (task.status) {
                    ReplayTaskStatus.RUNNING -> TagTone.Info
                    ReplayTaskStatus.PAUSED -> TagTone.Warning
                    ReplayTaskStatus.COMPLETED -> TagTone.Success
                    ReplayTaskStatus.CANCELLED -> TagTone.Neutral
                }
                Tag(task.status.label, tone)
                LinearProgressIndicator(progress = { task.completed.toFloat() / task.config.count },
                    modifier = Modifier.fillMaxWidth())
                Text("${task.completed} / ${task.config.count} · OK ${task.succeeded} · Failed ${task.failed}")
                SmallLabel("Last status ${task.lastStatusCode ?: "—"} · ${task.lastDurationMs?.let { "$it ms" } ?: "—"}")
                if (task.lastError.isNotBlank()) Text(task.lastError, color = MaterialTheme.colorScheme.error)
                Actions {
                    val running = task.status == ReplayTaskStatus.RUNNING
                    if (running || task.status == ReplayTaskStatus.PAUSED) {
                        TextButton(onClick = { if (running) manager.pause(task.id) else manager.resume(task.id) }) {
                            Text(if (running) "Pause" else "Resume")
                        }
                        TextButton(onClick = { manager.cancel(task.id) }) { Text("Cancel") }
                    }
                    TextButton(onClick = { manager.remove(task.id) }) { Text("Delete") }
                }
            }
        }
    }
}

@Composable
internal fun TextDiffTool(onBack: () -> Unit) {
    var a by remember { mutableStateOf("") }
    var b by remember { mutableStateOf("") }
    var onlyChanges by remember { mutableStateOf(false) }
    val job = toolJob<DiffResult>(a, b)
    ToolPage("Text Diff", onBack) {
        item { ToolField("Original A", a, { a = it }, 4) }
        item { ToolField("Compare B", b, { b = it }, 4) }
        item {
            Actions {
                Button(onClick = { job.run { TextDiff.diffLines(a, b) } }, enabled = !job.busy) { Text("Compare") }
                TextButton(onClick = { val original = a; a = b; b = original }) { Text("Swap") }
                TextButton(onClick = { a = ""; b = ""; job.clear() }, enabled = !job.busy) { Text("Clear") }
            }
        }
        item {
            FilterChip(onlyChanges, { onlyChanges = !onlyChanges }, label = { Text("Changes only") })
        }
        item { JobFeedback(job.busy, job.result?.exceptionOrNull()) }
        job.result?.getOrNull()?.let { result -> item { DiffLinesView(result, onlyChanges) } }
    }
}

@Composable
internal fun AesManualTool(onBack: () -> Unit) {
    var mode by remember { mutableStateOf(AesMode.CBC_PKCS7) }
    var keyText by remember { mutableStateOf("") }
    var iv by remember { mutableStateOf("") }
    var keyEncoding by remember { mutableStateOf(CryptoEncoding.UTF8) }
    var ivEncoding by remember { mutableStateOf(CryptoEncoding.UTF8) }
    var encoding by remember { mutableStateOf(CryptoEncoding.BASE64) }
    var prefix by remember { mutableStateOf(false) }
    var input by remember { mutableStateOf("") }
    val job = toolJob<String>(input, mode, keyText, keyEncoding, iv, ivEncoding, encoding, prefix)
    ToolPage("AES Cipher", onBack) {
        item { Choice("Mode", mode, AesMode.entries, AesMode::label) { mode = it } }
        item { ToolField("Secret key", keyText, { keyText = it }) }
        item { Choice("Key encoding", keyEncoding, CryptoEncoding.entries, CryptoEncoding::label) { keyEncoding = it } }
        if (mode.needsIv) {
            item { ToolField("IV", iv, { iv = it }) }
            item { Choice("IV encoding", ivEncoding, CryptoEncoding.entries, CryptoEncoding::label) { ivEncoding = it } }
            item {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("IV prefixed to ciphertext (decrypt)", Modifier.weight(1f))
                    Switch(prefix, { prefix = it })
                }
            }
        }
        item {
            Choice("Ciphertext encoding", encoding, listOf(CryptoEncoding.BASE64, CryptoEncoding.HEX),
                CryptoEncoding::label) { encoding = it }
        }
        item { ToolField("Input", input, { input = it }, 4) }
        item {
            Actions {
                Button(onClick = {
                    job.run { ToolboxEngine.aesEncrypt(input, mode, keyText, keyEncoding, iv, ivEncoding, encoding).getOrThrow() }
                }, enabled = !job.busy) { Text("Encrypt") }
                FilledTonalButton(onClick = {
                    job.run {
                        ToolboxEngine.aesDecrypt(input, mode, keyText, keyEncoding, iv, ivEncoding,
                            encoding, mode.needsIv && prefix).getOrThrow()
                    }
                }, enabled = !job.busy) { Text("Decrypt") }
            }
        }
        item { JobFeedback(job.busy, job.result?.exceptionOrNull()) }
        job.result?.getOrNull()?.let { value -> item { OutputCard("Result", value, "Use as input") { input = value } } }
    }
}

@Composable
internal fun HashTool(onBack: () -> Unit) {
    var algorithm by remember { mutableStateOf(HashAlgorithm.SHA256) }
    var input by remember { mutableStateOf("") }
    var hmacKey by remember { mutableStateOf("") }
    var uppercase by remember { mutableStateOf(false) }
    val job = toolJob<String>(input, algorithm, hmacKey)
    ToolPage("Hash / HMAC", onBack) {
        item { Choice("Algorithm", algorithm, HashAlgorithm.entries, HashAlgorithm::label) { algorithm = it } }
        if (algorithm == HashAlgorithm.HMAC_SHA256) item { ToolField("HMAC key", hmacKey, { hmacKey = it }) }
        item { ToolField("Input", input, { input = it }, 4) }
        item {
            Actions {
                Button(onClick = { job.run { ToolboxEngine.digest(input, algorithm, hmacKey).getOrThrow() } },
                    enabled = !job.busy) { Text("Compute") }
                FilterChip(uppercase, { uppercase = !uppercase }, label = { Text("Uppercase") })
            }
        }
        item { JobFeedback(job.busy, job.result?.exceptionOrNull()) }
        job.result?.getOrNull()?.let { value -> item { OutputCard("Digest", if (uppercase) value.uppercase() else value) } }
    }
}

@Composable
internal fun JwtTool(onBack: () -> Unit) {
    var input by remember { mutableStateOf("") }
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()
    val decoded = remember(input) { input.takeIf { it.isNotBlank() }?.let { ToolboxEngine.decodeJwt(it) } }
    ToolPage("JWT Decoder", onBack) {
        item { ToolField("Token", input, { input = it }, 3) }
        item {
            Actions {
                TextButton(onClick = { scope.launch {
                    clipboard.getClipEntry()?.clipData?.getItemAt(0)?.text?.let { input = it.toString() }
                } }) { Text("Paste") }
                TextButton(onClick = { input = "" }) { Text("Clear") }
            }
        }
        decoded?.exceptionOrNull()?.let { item { JobFeedback(false, it) } }
        decoded?.getOrNull()?.let { jwt ->
            item {
                ToolCard {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        SmallLabel("Expiration")
                        when (jwt.expired) {
                            true -> Tag("Expired", TagTone.Warning)
                            false -> Tag("Valid", TagTone.Success)
                            null -> Tag("No exp")
                        }
                    }
                    SmallLabel("Signature not verified")
                    Text("iat  ${jwt.issuedAt ?: "—"}", fontFamily = Mono)
                    Text("exp  ${jwt.expiresAt ?: "—"}", fontFamily = Mono)
                }
            }
            item { OutputCard("Header", jwt.headerJson) }
            item { OutputCard("Payload", jwt.payloadJson) }
            item { OutputCard("Signature", jwt.signature) }
        }
    }
}

@Composable
private fun CurrentTimestamp() {
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        while (true) {
            now = System.currentTimeMillis()
            delay(1000L - now % 1000L)
        }
    }
    ToolCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Current Timestamp", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
            TextButton(onClick = { now = System.currentTimeMillis() }) { Text("Refresh") }
        }
        listOf("Seconds" to now / 1000, "Milliseconds" to now).forEach { (unit, value) ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("$value $unit", Modifier.weight(1f), fontFamily = Mono)
                CopyValue("$unit timestamp", value.toString())
            }
        }
    }
}

@Composable
internal fun TimestampTool(onBack: () -> Unit) {
    var epoch by remember { mutableStateOf("") }
    var date by remember { mutableStateOf("") }
    val dateResult = remember(epoch) { epoch.takeIf { it.isNotBlank() }?.let(ToolboxEngine::timestampToDate) }
    val epochResult = remember(date) { date.takeIf { it.isNotBlank() }?.let(ToolboxEngine::dateToTimestamp) }
    ToolPage("Timestamp", onBack) {
        item { CurrentTimestamp() }
        item { ToolField("Epoch (s or ms)", epoch, { epoch = it }) }
        dateResult?.let { result -> item {
            result.getOrNull()?.let { OutputCard("Local / UTC", it) }
            JobFeedback(false, result.exceptionOrNull())
        } }
        item { ToolField("Date & time", date, { date = it }, hint = "2026-01-01 12:00:00") }
        epochResult?.let { result -> item {
            result.getOrNull()?.let { (seconds, millis) ->
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutputCard("Seconds", seconds.toString())
                    OutputCard("Milliseconds", millis.toString())
                }
            }
            JobFeedback(false, result.exceptionOrNull())
        } }
    }
}

@Composable
internal fun RegexTesterTool(onBack: () -> Unit) {
    var pattern by remember { mutableStateOf("") }
    var input by remember { mutableStateOf("") }
    var replacement by remember { mutableStateOf("") }
    var ignoreCase by remember { mutableStateOf(false) }
    var multiline by remember { mutableStateOf(false) }
    var dotAll by remember { mutableStateOf(false) }
    val job = toolJob<RegexTestResult>(pattern, input, replacement, ignoreCase, multiline, dotAll)
    ToolPage("Regex Tester", onBack) {
        item { ToolField("Regex pattern", pattern, { pattern = it }) }
        item {
            Actions {
                FilterChip(ignoreCase, { ignoreCase = !ignoreCase }, label = { Text("Ignore case") })
                FilterChip(multiline, { multiline = !multiline }, label = { Text("Multiline") })
                FilterChip(dotAll, { dotAll = !dotAll }, label = { Text("DotAll") })
            }
        }
        item { ToolField("Test text", input, { input = it }, 4) }
        item { ToolField("Replacement (optional)", replacement, { replacement = it }, 2) }
        item {
            Button(onClick = { job.run {
                ToolboxEngine.testRegex(pattern, input, ignoreCase, multiline, dotAll,
                    replacement.takeIf { it.isNotEmpty() }).getOrThrow()
            } }, enabled = !job.busy) { Text("Run") }
        }
        item { JobFeedback(job.busy, job.result?.exceptionOrNull()) }
        job.result?.getOrNull()?.let { result ->
            item { Text("${result.matches.size} matches" + if (result.matches.size == 500) " (limit 500)" else "") }
            result.replaced?.let { item { OutputCard("Replacement preview", it) } }
            items(result.matches) { match ->
                ToolCard {
                    SmallLabel("#${match.index + 1} · [${match.range.first}, ${match.range.last + 1})")
                    SelectionContainer { Text(match.value.ifEmpty { "(Empty match)" }, fontFamily = Mono) }
                    match.groups.forEachIndexed { i, group ->
                        SelectionContainer { Text("Group ${i + 1} · $group", fontFamily = Mono) }
                    }
                }
            }
        }
    }
}

@Composable
internal fun UnicodeTool(onBack: () -> Unit) {
    var input by remember { mutableStateOf("") }
    val job = toolJob<String>(input)
    ToolPage("Unicode Escape", onBack) {
        item { ToolField("Input", input, { input = it }, 4) }
        item {
            Actions {
                Button(onClick = { job.run { ToolboxEngine.unicodeEscape(input) } }, enabled = !job.busy) {
                    Text("Encode to \\uXXXX")
                }
                FilledTonalButton(onClick = { job.run { ToolboxEngine.unicodeUnescape(input) } }, enabled = !job.busy) {
                    Text("Decode to text")
                }
            }
        }
        item { JobFeedback(job.busy, job.result?.exceptionOrNull()) }
        job.result?.getOrNull()?.let { output -> item { OutputCard("Result", output, "Use as input") { input = output } } }
    }
}

@Composable
internal fun QrGeneratorTool(onBack: () -> Unit) {
    var input by remember { mutableStateOf("") }
    val bytes = remember(input) { input.toByteArray(Charsets.UTF_8).size }
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()
    ToolPage("QR Generator", onBack) {
        item {
            ToolCard {
                ToolField("Text or URL", input, { input = it }, lines = 3)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    SmallLabel("${bytes}/213 bytes", Modifier.weight(1f))
                    TextButton(onClick = {
                        scope.launch {
                            val data = clipboard.getClipEntry()?.clipData
                            if (data != null && data.itemCount > 0) {
                                data.getItemAt(0).text?.let { input = it.toString() }
                            }
                        }
                    }) { Text("Paste") }
                    TextButton(onClick = { input = "" }, enabled = input.isNotEmpty()) { Text("Clear") }
                }
            }
        }
        if (input.isNotBlank()) item {
            ToolCard {
                QrCodeView(input, Modifier.align(Alignment.CenterHorizontally), size = 220.dp)
            }
        }
    }
}
