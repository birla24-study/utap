package dev.utap.ui

import android.content.Intent
import android.webkit.MimeTypeMap
import android.widget.Toast
import android.content.ClipData
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.WrapText
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import dev.utap.data.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.Base64

private enum class DetailTab(val label: String) {
    REQUEST("Request"), RESPONSE("Response"), WEBSOCKET("WS"), COOKIES("Cookies"), RAW("Raw"), INFO("Info")
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable fun PacketDetail(
    packet: Packet, onClose: () -> Unit, onDomain: (String, Boolean) -> Unit = { _, _ -> },
    isFavorited: Boolean = false, onToggleFavorite: (() -> Unit)? = null,
    cryptoRules: List<CryptoRule> = emptyList(),
    onExportSingleHar: ((Packet) -> Unit)? = null,
    onSaveBodyBytes: ((suggestedName: String, mimeType: String, bytes: ByteArray) -> Unit)? = null,
) {
    val isWebSocket = packet.webSocketMessages.isNotEmpty() || packet.protocol.equals("WSS", true)
    val tabs = remember(isWebSocket) { DetailTab.entries.filter { it != DetailTab.WEBSOCKET || isWebSocket } }
    var selection by remember(packet.id) { mutableStateOf<DetailTab?>(null) }
    val tab = selection?.takeIf { it in tabs } ?: when {
        packet.webSocketMessages.isNotEmpty() -> DetailTab.WEBSOCKET
        packet.response.isNotBlank() -> DetailTab.RESPONSE
        else -> DetailTab.REQUEST
    }
    var domainMenu by remember(packet.id) { mutableStateOf(false) }
    var showReplay by remember(packet.id) { mutableStateOf(false) }
    var tools by remember(packet.id) { mutableStateOf<String?>(null) }
    var copied by remember(packet.id, tab) { mutableStateOf("") }
    var codeMenu by remember(packet.id) { mutableStateOf(false) }
    val cookies = remember(packet.id, packet.requestHeaders, packet.responseHeaders) { CookieParser.parse(packet) }
    val context = LocalContext.current
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()
    val colors = MaterialTheme.colorScheme
    LaunchedEffect(copied) {
        if (copied.isNotEmpty()) {
            delay(1800)
            copied = ""
        }
    }
    fun copy(label: String, text: String) {
        scope.launch {
            clipboard.setClipEntry(ClipEntry(ClipData.newPlainText(label, text)))
            copied = label
        }
    }
    fun withCode(language: CodeLanguage, action: (String) -> Unit) {
        scope.launch {
            val code = withContext(Dispatchers.Default) { runCatching { CodeGenerator.generate(packet, language) } }
            code.mapCatching(action).onFailure {
                Toast.makeText(context, it.localizedMessage ?: "Action failed", Toast.LENGTH_SHORT).show()
            }
        }
    }
    if (showReplay) ReplayDialog(packet) { showReplay = false }
    tools?.let { initial ->
        ModalBottomSheet(
            onDismissRequest = { tools = null },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = colors.surface,
        ) {
            Box(Modifier.fillMaxWidth().fillMaxHeight(.9f).padding(horizontal = 16.dp)) {
                ToolsWorkbench(initial, wide = false, onBack = { tools = null })
            }
        }
    }
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically) {
            AppAvatar(packet.app, 32.dp, packet.packageName)
            Column(Modifier.weight(1f).padding(start = 10.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(packet.host, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                SmallLabel("${packet.method} · ${packet.status ?: packet.direction} · ${formatBytes(packet.bytes)}" +
                    packet.durationMs?.let { " · ${it}ms" }.orEmpty(), maxLines = 1)
            }
            if (onToggleFavorite != null) IconButton(onClick = onToggleFavorite) {
                Icon(if (isFavorited) Icons.Filled.Star else Icons.Outlined.StarOutline,
                    if (isFavorited) "Remove favorite" else "Favorite",
                    tint = if (isFavorited) LocalUTapColors.current.warning else colors.onSurfaceVariant)
            }
            Box {
                IconButton(onClick = { domainMenu = true }) { Icon(Icons.Outlined.MoreVert, "More actions", Modifier.size(22.dp)) }
                DropdownMenu(expanded = domainMenu, onDismissRequest = { domainMenu = false }) {
                    DropdownMenuItem(text = { Text("Only this host") }, onClick = { domainMenu = false; onDomain(packet.host, false) })
                    DropdownMenuItem(text = { Text("Exclude this host") }, onClick = { domainMenu = false; onDomain(packet.host, true) })
                    DropdownMenuItem(text = { Text("Copy URL") }, onClick = {
                        domainMenu = false
                        copy("URL", PacketActions.url(packet))
                    })
                    DropdownMenuItem(text = { Text("Share") }, onClick = {
                        domainMenu = false
                        withCode(CodeLanguage.CURL) { curl ->
                            val summary = "${packet.app} · ${packet.method} · ${packet.status ?: packet.direction}"
                            val intent = Intent(Intent.ACTION_SEND).setType("text/plain")
                                .putExtra(Intent.EXTRA_TEXT, "$summary\n${PacketActions.url(packet)}\n\n$curl")
                            context.startActivity(Intent.createChooser(intent, "Share packet"))
                        }
                    })
                    if (onExportSingleHar != null) DropdownMenuItem(text = { Text("Export single HAR") }, onClick = {
                        domainMenu = false
                        onExportSingleHar(packet)
                    })
                }
            }
            IconButton(onClick = onClose) { Icon(Icons.Outlined.Close, "Close details", Modifier.size(22.dp)) }
        }
        val scroll = key(packet.id) { rememberScrollState() }
        Column(Modifier.fillMaxWidth().weight(1f).verticalScroll(scroll)) {
            Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Surface(color = colors.surfaceContainer, shape = RoundedCornerShape(14.dp)) {
                    SelectionContainer {
                        Text(packet.path, Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
                            style = MaterialTheme.typography.bodySmall.copy(fontFamily = Mono), color = colors.onSurfaceVariant,
                            maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    FilledTonalButton(onClick = { showReplay = true }) { Text("Edit & Replay") }
                    Box {
                        OutlinedButton(onClick = { codeMenu = true }) {
                            Text(if (CodeLanguage.entries.any { it.label == copied }) "Code copied" else "Copy code")
                        }
                        DropdownMenu(expanded = codeMenu, onDismissRequest = { codeMenu = false }) {
                            CodeLanguage.entries.forEach { language ->
                                DropdownMenuItem(text = { Text(language.label) }, onClick = {
                                    codeMenu = false
                                    withCode(language) { copy(language.label, it) }
                                })
                            }
                        }
                    }
                }
            }
            PrimaryScrollableTabRow(edgePadding = 0.dp, selectedTabIndex = tabs.indexOf(tab), containerColor = colors.surfaceContainerLow) {
                tabs.forEach { item ->
                    val count = when (item) {
                        DetailTab.WEBSOCKET -> packet.webSocketMessages.size
                        DetailTab.COOKIES -> cookies.totalCount
                        else -> 0
                    }
                    val label = if (count > 0) "${item.label} ($count)" else item.label
                    Tab(selected = tab == item, onClick = { selection = item }, text = { Text(label, maxLines = 1) })
                }
            }
            key(packet.id, tab) {
                when (tab) {
                    DetailTab.INFO -> PacketInfo(packet)
                    DetailTab.COOKIES -> PacketCookiesTab(cookies, ::copy)
                    DetailTab.WEBSOCKET -> PacketWebSocketTab(packet.webSocketMessages, ::copy)
                    DetailTab.REQUEST, DetailTab.RESPONSE, DetailTab.RAW ->
                        PacketBody(packet, tab, copied, cryptoRules, onSaveBodyBytes, onTools = { tools = it }, onCopy = ::copy)
                }
            }
        }
    }
}

@Composable private fun PacketWebSocketTab(messages: List<WebSocketMessage>, onCopy: (String, String) -> Unit) {
    var outgoing by remember { mutableStateOf<Boolean?>(null) }
    var query by remember { mutableStateOf("") }
    val clock = remember { SimpleDateFormat("HH:mm:ss.SSS", Locale.US) }
    val visible = remember(messages, outgoing, query) {
        val needle = query.trim()
        messages.withIndex().filter { (_, msg) ->
            (outgoing == null || outgoing == msg.outgoing) &&
                (msg.textPreview.contains(needle, ignoreCase = true) || msg.opcodeName.contains(needle, ignoreCase = true))
        }.sortedBy { it.value.timestamp }.takeLast(200)
    }
    Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf(null to "All", true to "↑ Out", false to "↓ In").forEach { (direction, label) ->
                FilterChip(selected = outgoing == direction, onClick = { outgoing = direction }, label = { Text(label) })
            }
        }
        OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth(), singleLine = true,
            label = { Text("Search message or opcode") })
        if (messages.isEmpty()) EmptyState(Icons.Outlined.SyncAlt, "No WebSocket frames", "Waiting for bidirectional WebSocket messages")
        else if (visible.isEmpty()) SmallLabel("No matching WebSocket frames")
        visible.forEach { (index, msg) ->
            key(index, msg) { WebSocketCard(msg, remember(msg.timestamp) { clock.format(Date(msg.timestamp)) }, onCopy) }
        }
    }
}

private fun webSocketPayload(msg: WebSocketMessage, hex: Boolean, preview: Boolean = false): String {
    if (!hex && msg.textPreview.isNotEmpty() && preview) return msg.textPreview.take(512)
    val encoded = if (preview) msg.payloadBase64.take(64) else msg.payloadBase64
    val bytes = try {
        Base64.getDecoder().decode(encoded)
    } catch (_: IllegalArgumentException) {
        return "Unable to decode Base64 payload"
    }
    if (hex) {
        val digits = "0123456789abcdef"
        return buildString {
            bytes.forEachIndexed { index, byte ->
                if (index > 0) append(if (index % 16 == 0) '\n' else ' ')
                val value = byte.toInt() and 255
                append(digits[value ushr 4]).append(digits[value and 15])
            }
        }
    }
    val text = if (msg.opcode == 8 || bytes.isEmpty()) msg.textPreview else bytes.toString(Charsets.UTF_8)
    return if (!preview && text.trimStart().firstOrNull() in listOf('{', '['))
        runCatching { BodyInspection.pretty(text) }.getOrDefault(text) else text
}

@OptIn(ExperimentalLayoutApi::class)
@Composable private fun WebSocketCard(msg: WebSocketMessage, time: String, onCopy: (String, String) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    var hex by remember { mutableStateOf(msg.opcode != 1 && msg.textPreview.isEmpty()) }
    val content = remember(msg, expanded, hex) { webSocketPayload(msg, hex, preview = !expanded) }
    Card(onClick = { expanded = !expanded }, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                FlowRow(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Tag(if (msg.outgoing) "↑ Out" else "↓ In", if (msg.outgoing) TagTone.Info else TagTone.Success)
                    Tag(msg.opcodeName, TagTone.Neutral)
                    SmallLabel(time)
                    SmallLabel(formatBytes(msg.byteCount.toLong()))
                    if (msg.truncated) Tag("Truncated", TagTone.Warning)
                }
                IconButton(onClick = { onCopy("WebSocket", if (expanded) content else webSocketPayload(msg, hex)) }) {
                    Icon(Icons.Outlined.ContentCopy, "Copy frame", Modifier.size(18.dp))
                }
            }
            if (expanded) Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                FilterChip(!hex, { hex = false }, label = { Text("Text") })
                FilterChip(hex, { hex = true }, label = { Text("Hex") })
            }
            Text(content.ifEmpty { "(Empty payload)" }, fontFamily = Mono, style = MaterialTheme.typography.bodySmall,
                maxLines = if (expanded) Int.MAX_VALUE else 3, overflow = TextOverflow.Ellipsis)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable private fun PacketCookiesTab(cookies: PacketCookies, onCopy: (String, String) -> Unit) {
    if (cookies.totalCount == 0) {
        EmptyState(Icons.Outlined.Cookie, "No cookies", "Neither request nor response headers contain Cookie or Set-Cookie")
        return
    }
    Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Request Cookies (${cookies.request.size})", Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
                    TextButton(enabled = cookies.request.isNotEmpty(), onClick = {
                        onCopy("Cookie", cookies.request.joinToString("; ") { "${it.name}=${it.value}" })
                    }) { Text("Copy all") }
                }
                cookies.request.forEach { cookie ->
                    CookieRow(cookie.name, cookie.value) { onCopy(cookie.name, "${cookie.name}=${cookie.value}") }
                }
            }
        }
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(12.dp)) {
                Text("Response Set-Cookie (${cookies.response.size})", style = MaterialTheme.typography.titleSmall)
                cookies.response.forEach { cookie ->
                    CookieRow(cookie.name, cookie.value) { onCopy("Set-Cookie", cookie.raw) }
                    val attrs = buildList {
                        listOf("Domain" to cookie.domain, "Path" to cookie.path, "Max-Age" to cookie.maxAge,
                            "Expires" to cookie.expires, "SameSite" to cookie.sameSite).forEach { (key, value) ->
                            if (value.isNotBlank()) add("$key=$value")
                        }
                        if (cookie.httpOnly) add("HttpOnly")
                        if (cookie.secure) add("Secure")
                    }
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        attrs.forEach { attr ->
                            Surface(shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.secondaryContainer) {
                                Text(attr, Modifier.padding(horizontal = 8.dp, vertical = 3.dp), style = MaterialTheme.typography.labelSmall)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable private fun CookieRow(name: String, value: String, copy: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.weight(1f)) {
            SelectionContainer { Text("$name = $value", style = MaterialTheme.typography.bodySmall.copy(fontFamily = Mono)) }
        }
        IconButton(onClick = copy) { Icon(Icons.Outlined.ContentCopy, "Copy $name", Modifier.size(18.dp)) }
    }
}

@Composable private fun PacketInfo(packet: Packet) {
    val colors = MaterialTheme.colorScheme
    val fields = remember(packet) {
        buildList {
            add("App" to packet.app)
            add("Package" to packet.packageName.ifBlank { "Unknown" })
            add("UID / PID" to "${packet.uid ?: "?"} / ${packet.pid}")
            add("Thread" to packet.threadName)
            add("Received" to timeOf(packet.timestamp))
            add("Protocol" to packet.protocol)
            add("TLS Connection" to packet.connectionId.ifBlank { packet.nativeUuid })
            packet.streamId?.let {
                add("HTTP/2 stream" to it.toString())
                add("Stream State" to "Req ${if (packet.requestComplete) "complete" else "open"} · Resp ${if (packet.responseComplete) "complete" else "open"}")
            }
        }
    }
    Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        PacketNotice(packet)
        Surface(color = colors.surfaceContainer, shape = RoundedCornerShape(16.dp)) {
            Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 4.dp)) {
                fields.forEachIndexed { index, (label, value) ->
                    if (index > 0) HorizontalDivider(color = colors.outlineVariant.copy(alpha = 0.5f))
                    Row(Modifier.fillMaxWidth().padding(vertical = 10.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.Top) {
                        SmallLabel(label, Modifier.weight(.36f))
                        Box(Modifier.weight(.64f)) {
                            SelectionContainer { Text(value.ifBlank { "—" }, style = MaterialTheme.typography.bodyMedium) }
                        }
                    }
                }
            }
        }
    }
}

@Composable private fun PacketNotice(packet: Packet) {
    if (!packet.truncated && packet.decodingNote.isBlank()) return
    val colors = MaterialTheme.colorScheme
    Surface(color = colors.errorContainer, contentColor = colors.onErrorContainer, shape = MaterialTheme.shapes.medium) {
        Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            if (packet.truncated) Text("Content truncated · TLS call limit 192 KB, body 512 KB, raw bytes 64 KB.", style = MaterialTheme.typography.bodySmall)
            if (packet.decodingNote.isNotBlank()) Text(packet.decodingNote, style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable private fun PacketBody(packet: Packet, tab: DetailTab, copied: String,
    cryptoRules: List<CryptoRule>, onSaveBodyBytes: ((String, String, ByteArray) -> Unit)?, onTools: (String) -> Unit, onCopy: (String, String) -> Unit) {
    val raw = tab == DetailTab.RAW
    val body64 = when (tab) { DetailTab.REQUEST -> packet.requestBodyBase64; DetailTab.RESPONSE -> packet.responseBodyBase64; else -> packet.payloadBase64 }
    val headers = when (tab) { DetailTab.REQUEST -> packet.requestHeaders; DetailTab.RESPONSE -> packet.responseHeaders; else -> "" }
    val fallback = when (tab) { DetailTab.REQUEST -> packet.request; DetailTab.RESPONSE -> packet.response; else -> "" }
    val bytes = remember(body64) { runCatching { Base64.getDecoder().decode(body64) }.getOrNull() }
    var view by remember { mutableStateOf(if (raw) "Hex" else "Preview") }
    var overrideKind by remember { mutableStateOf<BodyKind?>(null) }
    var menu by remember { mutableStateOf(false) }
    var find by remember { mutableStateOf("") }
    var showFind by remember { mutableStateOf(false) }
    val colors = MaterialTheme.colorScheme

    val alreadyDecoded = if (tab == DetailTab.REQUEST) packet.requestBodyDecoded else packet.responseBodyDecoded
    val prepared = key(bytes, headers, alreadyDecoded) {
        produceState<PreparedBody?>(null) {
            if (!raw && bytes != null && bytes.isNotEmpty()) value = withContext(Dispatchers.Default) { BodyPreview.prepare(bytes, headers, alreadyDecoded) }
        }.value
    }
    val matchedRule = remember(packet, tab, cryptoRules) {
        if (raw) null else RequestCryptoEngine.findMatchingRule(PacketActions.url(packet), isResponse = tab == DetailTab.RESPONSE, rules = cryptoRules)
    }
    val decryptResult = key(prepared, matchedRule, headers) {
        produceState<Result<DecryptedBodyResult>?>(null) {
            if (matchedRule != null && bytes != null && bytes.isNotEmpty() && prepared != null) {
                value = withContext(Dispatchers.Default) { RequestCryptoEngine.decryptPayload(prepared.bytes, headers, matchedRule) }
            }
        }.value
    }
    var showDecrypted by remember(packet.id, tab, matchedRule?.id) { mutableStateOf(true) }
    val decrypted = decryptResult?.getOrNull()
    val plaintext = decrypted?.plaintext?.takeIf { showDecrypted }
    val kind = overrideKind ?: prepared?.kind
    val rendered = plaintext ?: key(bytes, headers, fallback, view, prepared, kind) {
        produceState<String?>(null) {
            value = withContext(Dispatchers.Default) {
                when {
                    view == "Base64" -> body64
                    bytes == null -> "Retained Base64 cannot be decoded; switch to Base64 to inspect."
                    bytes.isEmpty() -> if (headers.isBlank()) fallback.ifBlank { "Not captured yet" } else "(Empty body)"
                    view == "Hex" -> BodyInspection.hex(bytes)
                    prepared == null || kind == null -> null
                    prepared.error.isNotBlank() -> prepared.error + "\n\n" + BodyInspection.hex(bytes)
                    view == "Text" -> prepared.text
                    else -> runCatching { BodyPreview.format(prepared, headers, kind) }
                        .getOrElse { "Unable to parse as ${kind.label}: ${it.message}\n\n${prepared.text}" }
                }
            }
        }.value
    }
    var wordWrap by remember { mutableStateOf(false) }
    var caseSensitive by remember { mutableStateOf(false) }
    var useRegex by remember { mutableStateOf(false) }
    val pattern = remember(find, caseSensitive, useRegex) {
        if (find.isEmpty()) null else compileSearchRegex(if (useRegex) find else Regex.escape(find), caseSensitive)
    }
    val matches = key(pattern, rendered) {
        produceState<List<IntRange>>(emptyList()) {
            val regex = pattern?.getOrNull()
            if (regex != null && rendered != null) value = withContext(Dispatchers.Default) {
                regex.findAll(rendered).take(2000).map { it.range }.toList()
            }
        }.value
    }
    var activeMatchIdx by remember(find, useRegex, caseSensitive, rendered) { mutableIntStateOf(0) }
    var navigated by remember(find, useRegex, caseSensitive, rendered) { mutableStateOf(false) }
    val activeLine = remember(rendered, matches, activeMatchIdx) {
        matches.getOrNull(activeMatchIdx)?.let { match ->
            var line = 1
            if (rendered != null) for (i in 0 until match.first) if (rendered[i] == '\n') line++
            line
        }
    }
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Box {
            FilterChip(selected = false, enabled = plaintext == null, onClick = { menu = true },
                label = { Text(if (plaintext != null) "Decrypted" else if (view == "Preview" && prepared != null && kind != null) "Preview · ${kind.label}" else view,
                    maxLines = 1, overflow = TextOverflow.Ellipsis) },
                trailingIcon = { Icon(Icons.Outlined.ExpandMore, null, Modifier.requiredSize(16.dp)) })
            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                val views = if (raw) listOf("Hex", "Base64") else listOf("Preview", "Text", "Hex", "Base64")
                views.forEach { mode ->
                    DropdownMenuItem(text = { Text(mode) }, onClick = { view = mode; menu = false },
                        trailingIcon = { if (view == mode) Icon(Icons.Outlined.Check, "Selected", Modifier.requiredSize(18.dp)) })
                }
                if (!raw) {
                    HorizontalDivider()
                    DropdownMenuItem(text = { Text("Auto-detect") }, onClick = { view = "Preview"; overrideKind = null; menu = false },
                        trailingIcon = { if (view == "Preview" && overrideKind == null) Icon(Icons.Outlined.Check, "Selected", Modifier.requiredSize(18.dp)) })
                    BodyKind.entries.forEach { choice ->
                        DropdownMenuItem(text = { Text("Preview as ${choice.label}") }, onClick = { view = "Preview"; overrideKind = choice; menu = false },
                            trailingIcon = { if (view == "Preview" && overrideKind == choice) Icon(Icons.Outlined.Check, "Selected", Modifier.requiredSize(18.dp)) })
                    }
                }
            }
        }
        SmallLabel(bytes?.let { formatBytes(it.size.toLong()) } ?: "—", Modifier.padding(horizontal = 4.dp), maxLines = 1)
        if (onSaveBodyBytes != null && bytes != null && bytes.isNotEmpty()) {
            IconButton(enabled = raw || prepared != null, onClick = {
                val mime = prepared?.mime.orEmpty().takeIf { it.isNotBlank() && prepared?.error.isNullOrEmpty() }
                    ?: when (prepared?.takeIf { it.error.isEmpty() }?.kind) {
                        BodyKind.JSON -> "application/json"
                        BodyKind.TEXT -> "text/plain"
                        else -> "application/octet-stream"
                    }
                val ext = when {
                    mime == "image/jpeg" -> "jpg"
                    mime.endsWith("+json") -> "json"
                    else -> MimeTypeMap.getSingleton().getExtensionFromMimeType(mime) ?: "bin"
                }
                onSaveBodyBytes("utap-${packet.id}.$ext", mime, prepared?.bytes ?: bytes)
            }) { Icon(Icons.Outlined.SaveAlt, "Save attachment", Modifier.size(20.dp)) }
        }
        IconToggleButton(checked = wordWrap, onCheckedChange = { wordWrap = it }) {
            Icon(Icons.AutoMirrored.Outlined.WrapText, "Word wrap", Modifier.size(20.dp))
        }
        IconButton(onClick = { showFind = !showFind; if (!showFind) find = "" }) {
            Icon(Icons.Outlined.Search, "Find in body", Modifier.requiredSize(20.dp), tint = if (showFind) colors.primary else colors.onSurfaceVariant)
        }
        IconButton(onClick = { rendered?.let(onTools) }, enabled = !rendered.isNullOrBlank()) {
            Icon(Icons.Outlined.DataObject, "Open in Tools", Modifier.requiredSize(20.dp))
        }
        IconButton(onClick = { rendered?.let { onCopy("Content", if (headers.isBlank()) it else "$headers\n\n$it") } }, enabled = rendered != null) {
            Icon(if (copied == "Content") Icons.Outlined.Check else Icons.Outlined.ContentCopy, "Copy packet", Modifier.requiredSize(20.dp))
        }
    }
    Column(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (showFind) {
            OutlinedTextField(find, { find = it }, Modifier.fillMaxWidth(), singleLine = true, label = { Text("Find in body") },
                isError = pattern?.isFailure == true)
            pattern?.exceptionOrNull()?.let { Text("Invalid regex: ${it.message.orEmpty()}", color = colors.error) }
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                FilterChip(caseSensitive, { caseSensitive = !caseSensitive }, label = { Text("Aa") })
                FilterChip(useRegex, { useRegex = !useRegex }, label = { Text(".*") })
                SmallLabel(if (matches.isEmpty()) "0 matches" else "${activeMatchIdx + 1}/${matches.size} · Line $activeLine")
                IconButton(enabled = matches.isNotEmpty(), onClick = {
                    navigated = true
                    activeMatchIdx = (activeMatchIdx + matches.size - 1) % matches.size
                }) { Icon(Icons.Outlined.KeyboardArrowUp, "Previous match") }
                IconButton(enabled = matches.isNotEmpty(), onClick = {
                    navigated = true
                    activeMatchIdx = (activeMatchIdx + 1) % matches.size
                }) { Icon(Icons.Outlined.KeyboardArrowDown, "Next match") }
            }
        }
        PacketNotice(packet)
        if (headers.isNotBlank()) {
            val fields = remember(headers) { headerRows(headers) }
            val count = remember(fields) { fields.count { it.name.isNotEmpty() } }
            val title = if (tab == DetailTab.REQUEST) "Request Headers" else "Response Headers"
            InspectorSection("$title · $count", onCopy = { onCopy(title, headers) }, copied = copied == title) {
                prepared?.let { body ->
                    val details = listOfNotNull(
                        body.mime.takeIf { it.isNotEmpty() }, body.charset.takeIf { it.isNotEmpty() },
                        if (body.bytes.size != bytes?.size) "Inflated ${formatBytes(body.bytes.size.toLong())}" else null,
                    ).joinToString(" · ")
                    if (details.isNotEmpty()) SmallLabel(details, Modifier.padding(horizontal = 12.dp, vertical = 4.dp))
                }
                FieldRows(fields)
            }
        }
        if (tab == DetailTab.REQUEST && '?' in packet.path) {
            val query = remember(packet.path) { packet.path.substringAfter('?').substringBefore('#') }
            val count = remember(query) { if (query.isBlank()) 0 else 1 + query.count { it == '&' } }
            InspectorSection("Query Params · $count", onCopy = { onCopy("Query Params", query) }, copied = copied == "Query Params") {
                FieldRows(remember(query) { BodyPreview.parameters(query) })
            }
        }
        if (!raw && packet.streamId != null && !(if (tab == DetailTab.REQUEST) packet.requestComplete else packet.responseComplete)) SmallLabel("End of stream not observed yet")
        if (decrypted != null) {
            Surface(color = colors.tertiaryContainer, shape = MaterialTheme.shapes.medium) {
                Column(Modifier.fillMaxWidth().padding(12.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Icon(Icons.Outlined.LockOpen, null)
                        Text("Decrypted with \"${decrypted.rule.name}\"" + decrypted.fieldPath.takeIf { it.isNotBlank() }?.let { " · $it" }.orEmpty())
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(showDecrypted, { showDecrypted = true }, label = { Text("Decrypted") })
                        FilterChip(!showDecrypted, { showDecrypted = false }, label = { Text("Original") })
                    }
                }
            }
        }
        decryptResult?.exceptionOrNull()?.let { err ->
            var dismissed by remember(decryptResult) { mutableStateOf(false) }
            if (!dismissed) Row(verticalAlignment = Alignment.CenterVertically) {
                SmallLabel("Rule \"${matchedRule?.name}\" failed: ${err.message}", Modifier.weight(1f))
                IconButton(onClick = { dismissed = true }) { Icon(Icons.Outlined.Close, "Dismiss decryption notice") }
            }
        }
        when {
            rendered == null -> LinearProgressIndicator(Modifier.fillMaxWidth())
            plaintext == null && view == "Preview" && !wordWrap && !showFind && prepared != null && kind != null && prepared.error.isBlank() && !rendered.startsWith("Unable to parse") ->
                StructuredBody(prepared, headers, kind, rendered)
            else -> CodeBlock(rendered, matches, activeMatchIdx, wordWrap, navigate = navigated)
        }
    }
}

// Keep the HTTP/1 start line visible, and count HTTP/2 pseudo-headers and repeated fields individually.
private fun headerRows(headers: String): List<BodyPreview.Field> = headers.lineSequence().filter(String::isNotBlank).map { line ->
    val separator = line.indexOf(':', startIndex = 1)
    val name = line.take(separator.coerceAtLeast(0))
    if (name.isNotEmpty() && name.none(Char::isWhitespace)) BodyPreview.Field(name, line.substring(separator + 1).trimStart())
    else BodyPreview.Field("", line)
}.toList()

@Composable private fun InspectorSection(
    title: String, onCopy: () -> Unit, copied: Boolean, content: @Composable ColumnScope.() -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    val colors = MaterialTheme.colorScheme
    Surface(color = colors.surfaceContainer, shape = RoundedCornerShape(16.dp)) {
        Column {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Row(Modifier.weight(1f).clickable { expanded = !expanded }.semantics {
                    stateDescription = if (expanded) "Expanded" else "Collapsed"
                }.heightIn(min = 48.dp).padding(horizontal = 12.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(if (expanded) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore, null,
                        Modifier.size(18.dp), tint = colors.onSurfaceVariant)
                    Text(title, style = MaterialTheme.typography.titleSmall)
                }
                if (expanded) IconButton(onClick = onCopy) {
                    Icon(if (copied) Icons.Outlined.Check else Icons.Outlined.ContentCopy,
                        if (copied) "Copied" else "Copy ${title.substringBefore(" · ")}", Modifier.size(18.dp))
                }
            }
            if (expanded) {
                HorizontalDivider(Modifier.padding(horizontal = 12.dp), color = colors.outlineVariant.copy(alpha = 0.5f))
                content()
            }
        }
    }
}

@Composable internal fun CodeBlock(text: String, find: String) {
    val matches = remember(text, find) {
        if (find.isEmpty()) emptyList() else Regex(Regex.escape(find), RegexOption.IGNORE_CASE)
            .findAll(text).take(2000).map { it.range }.toList()
    }
    CodeBlock(text, matches, -1, false)
}

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable private fun CodeBlock(
    text: String, matches: List<IntRange>, activeMatchIndex: Int, wordWrap: Boolean, navigate: Boolean = false,
) {
    val colors = MaterialTheme.colorScheme
    val active = matches.getOrNull(activeMatchIndex)
    val styled = remember(text, matches, active, colors) {
        buildAnnotatedString {
            append(text)
            val highlight = SpanStyle(background = colors.primaryContainer, color = colors.onPrimaryContainer)
            matches.forEach { addStyle(highlight, it.first, it.last + 1) }
            active?.let { addStyle(SpanStyle(background = colors.tertiary, color = colors.onTertiary), it.first, it.last + 1) }
        }
    }
    val requester = remember { BringIntoViewRequester() }
    var layout by remember(styled, wordWrap) { mutableStateOf<TextLayoutResult?>(null) }
    LaunchedEffect(active, layout, navigate) {
        if (navigate && active != null) layout?.let { requester.bringIntoView(it.getCursorRect(active.first)) }
    }
    Surface(color = colors.surfaceContainer, shape = RoundedCornerShape(14.dp)) {
        SelectionContainer {
            val scrolling = if (wordWrap) Modifier else Modifier.horizontalScroll(rememberScrollState())
            Text(styled, Modifier.fillMaxWidth().then(scrolling).padding(12.dp).bringIntoViewRequester(requester),
                style = MaterialTheme.typography.bodySmall.copy(fontFamily = Mono, lineHeight = 20.sp),
                softWrap = wordWrap, onTextLayout = { layout = it })
        }
    }
}
