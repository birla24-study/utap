package dev.utap.ui

import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ManageSearch
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import dev.utap.*
import dev.utap.data.*

import kotlinx.coroutines.launch

enum class ExportFormat { HAR, JSON }

internal class CaptureDomainGroup(val domain: String, val rows: List<Packet>) {
    val bytes = rows.sumOf { it.bytes }
    val latest = rows.maxOf { it.timestamp }
    val hasIssues = rows.any(RequestFilter::hasIssue)
}

internal fun groupCapturePackets(filtered: List<Packet>, order: RequestOrder): List<CaptureDomainGroup> {
    val groups = filtered.groupBy { RequestFilter.domain(it.host) }.map { (domain, rows) ->
        CaptureDomainGroup(domain, rows)
    }
    val byLatest = compareByDescending<CaptureDomainGroup> { it.latest }.thenBy { it.domain }
    val comparator = if (order == RequestOrder.SIZE) compareByDescending<CaptureDomainGroup> { it.bytes }.then(byLatest) else byLatest
    return groups.sortedWith(comparator)
}

private val ExpandedDomainsSaver = listSaver<Set<String>, String>(save = { it.toList() }, restore = { it.toSet() })

private val SelectedIdsSaver = listSaver<Set<Long>, Long>(save = { it.toList() }, restore = { it.toSet() })

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable fun CaptureScreen(
    source: List<Packet>,
    filtered: List<Packet>,
    captureActive: Boolean,
    paused: Boolean,
    onTogglePause: () -> Unit,
    wide: Boolean,
    selected: Long?,
    onPacket: (Packet) -> Unit,
    onReplay: (Packet) -> Unit,
    onCopyUrl: (Packet) -> Unit,
    onCopyCurl: (Packet) -> Unit,
    onDomain: (String, Boolean) -> Unit,
    onExport: (ExportFormat) -> Unit,
    preparingExport: Boolean,
    onClear: () -> Unit,
    criteria: RequestFilter,
    onCriteria: (RequestFilter) -> Unit,
    activeHistorySession: CaptureSessionMeta? = null,
    onExitHistory: () -> Unit = {},
    favorites: List<FavoriteItem> = emptyList(),
    onToggleFavorite: (Packet) -> Unit = {},
    highlightRules: List<HighlightRule> = emptyList(),
    manualHighlights: Map<Long, HighlightColor> = emptyMap(),
    autoMarkRead: Boolean = false,
    readPacketIds: Set<Long> = emptySet(),
    onSetManualHighlight: (Long, HighlightColor?) -> Unit = { _, _ -> },
    onDeletePackets: (Set<Long>) -> Unit = {},
    onExportPackets: (List<Packet>, ExportFormat) -> Unit = { _, format -> onExport(format) },
    multiSelectTrigger: Int = 0,
    onComparePackets: ((Packet, Packet) -> Unit)? = null,
    onBlockDomain: ((String) -> Unit)? = null,
) {
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    var multiSelectMode by rememberSaveable { mutableStateOf(false) }
    var selectedIds by rememberSaveable(stateSaver = SelectedIdsSaver) { mutableStateOf(emptySet<Long>()) }
    fun finishSelection() {
        multiSelectMode = false
        selectedIds = emptySet()
    }
    LaunchedEffect(multiSelectTrigger) {
        if (multiSelectTrigger > 0) {
            multiSelectMode = !multiSelectMode
            if (!multiSelectMode) selectedIds = emptySet()
        }
    }
    LaunchedEffect(activeHistorySession?.id, source.isEmpty()) { finishSelection() }
    val visibleIds = remember(multiSelectMode, filtered) {
        if (multiSelectMode) filtered.mapTo(mutableSetOf()) { it.id } else emptySet<Long>()
    }
    LaunchedEffect(visibleIds) {
        if (multiSelectMode) selectedIds = selectedIds.intersect(visibleIds)
    }
    val favoriteIds = remember(favorites) {
        buildSet { favorites.forEach { add(it.packetId); add(it.packet.id) } }
    }
    val favoriteUuids = remember(favorites) {
        favorites.mapNotNullTo(mutableSetOf()) { it.packet.nativeUuid.takeIf(String::isNotBlank) }
    }
    var domainPicker by remember { mutableStateOf(false) }
    var advanced by remember { mutableStateOf(false) }
    var exportMenu by remember { mutableStateOf(false) }
    var groupByDomain by rememberSaveable { mutableStateOf(false) }
    var expandedDomains by rememberSaveable(stateSaver = ExpandedDomainsSaver) { mutableStateOf(emptySet<String>()) }
    val groups = remember(filtered, criteria.order, groupByDomain) {
        if (groupByDomain) groupCapturePackets(filtered, criteria.order) else emptyList()
    }
    val totalBytes = remember(filtered) { filtered.sumOf { it.bytes } }
    val margin = if (wide) 20.dp else 16.dp
    val colors = MaterialTheme.colorScheme
    if (domainPicker) DomainPicker(source, criteria, onCriteria) { domainPicker = false }
    if (advanced) AdvancedFilters(criteria, onCriteria) { advanced = false }
    val requestRow: @Composable (Packet) -> Unit = { packet ->
        PacketRow(packet, wide, selected == packet.id,
            onClick = { onPacket(packet) }, onReplay = { onReplay(packet) },
            onCopyUrl = { onCopyUrl(packet) }, onCopyCurl = { onCopyCurl(packet) },
            onOnlyDomain = { onDomain(packet.host, false) }, onExcludeDomain = { onDomain(packet.host, true) },
            onBlockDomain = onBlockDomain?.let { cb -> { cb(packet.host) } },
            highlight = HighlightEngine.resolve(packet, manualHighlights, highlightRules),
            dimmedAsRead = autoMarkRead && packet.id in readPacketIds,
            isFavorited = packet.id in favoriteIds || packet.nativeUuid in favoriteUuids,
            multiSelectMode = multiSelectMode, checked = packet.id in selectedIds,
            onToggleCheck = { selectedIds = if (packet.id in selectedIds) selectedIds - packet.id else selectedIds + packet.id },
            onToggleFavorite = { onToggleFavorite(packet) },
            onSetHighlight = { onSetManualHighlight(packet.id, it) },
            onEnterMultiSelect = { multiSelectMode = true; selectedIds = setOf(packet.id) },
            onDelete = { onDeletePackets(setOf(packet.id)) },
        )
    }
    LazyColumn(Modifier.fillMaxSize(), state = listState, contentPadding = PaddingValues(bottom = 96.dp)) {
        stickyHeader {
            Surface(color = colors.surface) {
                Column(
                    Modifier.fillMaxWidth().padding(start = margin, end = margin, top = 4.dp, bottom = 4.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    if (activeHistorySession != null) {
                        Surface(color = colors.secondaryContainer, shape = RoundedCornerShape(14.dp)) {
                            Row(Modifier.fillMaxWidth().padding(horizontal = 10.dp), verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Icon(Icons.Outlined.History, null, Modifier.size(18.dp))
                                Text("History · ${activeHistorySession.name}", Modifier.weight(1f),
                                    style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                TextButton(onClick = onExitHistory) { Text("Back to live") }
                            }
                        }
                    }
                    CaptureSearch(criteria, onCriteria, onAdvanced = { advanced = true })
                    if (criteria.useRegex && criteria.query.isNotBlank() && criteria.regexError.isNotBlank()) {
                        Text("Invalid regex: ${criteria.regexError}", color = colors.error, style = MaterialTheme.typography.labelSmall,
                            maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                        listOf("All Requests", "Hosts").forEachIndexed { index, label ->
                            val grouped = index == 1
                            SegmentedButton(selected = groupByDomain == grouped, onClick = {
                                if (groupByDomain == grouped) scope.launch { listState.animateScrollToItem(0) }
                                else groupByDomain = grouped
                            }, shape = SegmentedButtonDefaults.itemShape(index, 2)) { Text(label) }
                        }
                    }
                    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (criteria.app.isNotBlank()) {
                            val label = remember(source, criteria.app) {
                                source.firstOrNull { it.packageName == criteria.app }?.app?.takeIf { it.isNotBlank() } ?: criteria.app
                            }
                            InputChip(
                                selected = true, onClick = { onCriteria(criteria.copy(app = "")) },
                                modifier = Modifier.widthIn(max = 200.dp),
                                label = { Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                                trailingIcon = { Icon(Icons.Outlined.Close, "Clear app filter", Modifier.requiredSize(16.dp)) },
                            )
                        }
                        val domainCount = criteria.domains.size + criteria.excluded.size
                        FilterChip(domainCount > 0, { domainPicker = true },
                            label = { Text(if (domainCount > 0) "Hosts · $domainCount" else "Hosts") })
                        FilterChip(criteria.protocol == "HTTP/2",
                            { onCriteria(criteria.copy(protocol = if (criteria.protocol == "HTTP/2") "" else "HTTP/2")) },
                            label = { Text("HTTP/2") })
                        FilterChip(BodyKind.JSON in criteria.kinds,
                            { onCriteria(criteria.copy(kinds = if (BodyKind.JSON in criteria.kinds) criteria.kinds - BodyKind.JSON else criteria.kinds + BodyKind.JSON)) },
                            label = { Text("JSON") })
                        FilterChip(criteria.onlyIssues, { onCriteria(criteria.copy(onlyIssues = !criteria.onlyIssues)) }, label = { Text("Issues") })
                        if (criteria != RequestFilter()) TextButton(onClick = { onCriteria(RequestFilter()) }) { Text("Reset") }
                    }
                    if (multiSelectMode) {
                        Surface(color = colors.secondaryContainer, shape = RoundedCornerShape(14.dp)) {
                            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 8.dp),
                                verticalAlignment = Alignment.CenterVertically) {
                                Text("${selectedIds.size} selected", style = MaterialTheme.typography.labelLarge)
                                val allSelected = visibleIds.isNotEmpty() && selectedIds == visibleIds
                                TextButton(onClick = { selectedIds = if (allSelected) emptySet() else visibleIds }) {
                                    Text(if (allSelected) "Clear" else "Select all")
                                }
                                if (onComparePackets != null && selectedIds.size == 2) {
                                    FilledTonalButton(onClick = {
                                        val pair = filtered.filter { it.id in selectedIds }.sortedBy { it.timestamp }
                                        if (pair.size == 2) {
                                            onComparePackets(pair[0], pair[1])
                                            finishSelection()
                                        }
                                    }) { Text("Diff") }
                                }
                                IconButton(enabled = selectedIds.isNotEmpty() && !preparingExport, onClick = {
                                    onExportPackets(filtered.filter { it.id in selectedIds }, ExportFormat.HAR)
                                }) { Icon(Icons.Outlined.FileDownload, "Export selected HAR") }
                                IconButton(enabled = selectedIds.isNotEmpty(), onClick = {
                                    onDeletePackets(selectedIds)
                                    finishSelection()
                                }) { Icon(Icons.Outlined.DeleteOutline, "Delete selected requests") }
                                TextButton(onClick = ::finishSelection) { Text("Done") }
                            }
                        }
                    } else Row(Modifier.fillMaxWidth().heightIn(min = 32.dp), verticalAlignment = Alignment.CenterVertically) {
                        SmallLabel("${filtered.size} req · ${formatBytes(totalBytes)}${if (paused) " · Paused" else ""}", Modifier.weight(1f), maxLines = 1)
                        val action = Modifier.size(width = 48.dp, height = 32.dp)
                        IconButton(onClick = onTogglePause, enabled = activeHistorySession == null, modifier = action) {
                            Icon(if (paused) Icons.Outlined.PlayArrow else Icons.Outlined.Pause,
                                if (paused) "Resume live feed" else "Pause live feed", Modifier.requiredSize(20.dp))
                        }
                        Box {
                            IconButton(onClick = { exportMenu = true }, enabled = filtered.isNotEmpty() && !preparingExport, modifier = action) {
                                if (preparingExport) CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                                else Icon(Icons.Outlined.FileDownload, "Export filtered", Modifier.requiredSize(20.dp))
                            }
                            DropdownMenu(expanded = exportMenu, onDismissRequest = { exportMenu = false }) {
                                DropdownMenuItem(text = { Text("Export HAR 1.2") }, onClick = { exportMenu = false; onExport(ExportFormat.HAR) })
                                DropdownMenuItem(text = { Text("Export JSON") }, onClick = { exportMenu = false; onExport(ExportFormat.JSON) })
                            }
                        }
                        IconButton(onClick = onClear, enabled = activeHistorySession == null && source.isNotEmpty(), modifier = action) {
                            Icon(Icons.Outlined.DeleteOutline, "Clear records", Modifier.requiredSize(20.dp))
                        }
                    }
                }
            }
        }
        if (filtered.isEmpty()) item {
            EmptyState(
                Icons.AutoMirrored.Outlined.ManageSearch,
                if (source.isEmpty()) "No captured requests" else "No matching requests",
                when {
                    source.isNotEmpty() -> "Try different keywords or reset filters"
                    activeHistorySession != null -> "This history session has no requests"
                    paused -> "Resume live feed to see new requests"
                    captureActive -> "Use the target app to generate traffic"
                    else -> "Tap \"Start Capture\" below"
                },
            )
        }
        if (groupByDomain) {
            groups.forEach { group ->
                val expanded = group.domain in expandedDomains
                item(key = "domain:${group.domain}", contentType = "domain") {
                    DomainGroupRow(group, expanded, margin, Modifier.animateItem()) {
                        expandedDomains = if (expanded) expandedDomains - group.domain else expandedDomains + group.domain
                    }
                }
                if (expanded) packetRows(group.rows, indented = true, requestRow)
            }
        } else packetRows(filtered, indented = false, requestRow)
    }
}

@Composable private fun DomainGroupRow(
    group: CaptureDomainGroup, expanded: Boolean, margin: Dp, modifier: Modifier, onClick: () -> Unit,
) {
    val first = group.rows.first()
    val colors = MaterialTheme.colorScheme
    Row(
        modifier.fillMaxWidth().clickable(role = Role.Button, onClickLabel = if (expanded) "Collapse host" else "Expand host", onClick = onClick)
            .semantics { stateDescription = if (expanded) "Expanded" else "Collapsed" }
            .padding(horizontal = margin, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        AppAvatar(first.app, 32.dp, first.packageName)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(first.host.ifBlank { "Unknown host" }, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                SmallLabel("${group.rows.size} req · ${formatBytes(group.bytes)}", maxLines = 1)
                if (group.hasIssues) Icon(Icons.Outlined.WarningAmber, "Has issues", Modifier.size(16.dp), tint = LocalUTapColors.current.warning)
            }
        }
        Icon(if (expanded) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore, null,
            Modifier.size(20.dp), tint = colors.onSurfaceVariant)
    }
}

private fun LazyListScope.packetRows(rows: List<Packet>, indented: Boolean, content: @Composable (Packet) -> Unit) {
    itemsIndexed(rows, key = { _, packet -> packet.id }, contentType = { _, _ -> "request" }) { index, packet ->
        val colors = MaterialTheme.colorScheme
        val indent = if (indented) Modifier.background(colors.surfaceContainerLow.copy(alpha = .45f)).padding(start = 16.dp) else Modifier
        Column(Modifier.animateItem().then(indent)) {
            content(packet)
            if (index < rows.lastIndex) HorizontalDivider(
                Modifier.padding(start = 64.dp, end = 16.dp), color = colors.outlineVariant.copy(alpha = .5f), thickness = .5.dp,
            )
        }
    }
}

@Composable private fun CaptureSearch(criteria: RequestFilter, onCriteria: (RequestFilter) -> Unit, onAdvanced: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val placeholder = if (criteria.area == SearchArea.URL) "Search host, path, or app" else "Search ${criteria.area.label}"
    Surface(color = colors.surfaceContainerHigh, shape = CircleShape) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 46.dp).padding(start = 14.dp, end = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            BasicTextField(
                value = criteria.query, onValueChange = { onCriteria(criteria.copy(query = it)) },
                modifier = Modifier.weight(1f).semantics { contentDescription = placeholder },
                singleLine = true,
                textStyle = MaterialTheme.typography.bodyMedium.copy(color = colors.onSurface),
                cursorBrush = SolidColor(colors.primary),
                decorationBox = { inner ->
                    Row(Modifier.heightIn(min = 46.dp), verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Icon(Icons.Outlined.Search, null, Modifier.requiredSize(20.dp), tint = colors.onSurfaceVariant)
                        Box(Modifier.weight(1f)) {
                            if (criteria.query.isEmpty()) Text(placeholder, style = MaterialTheme.typography.bodyMedium,
                                color = colors.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            inner()
                        }
                    }
                },
            )
            if (criteria.query.isNotEmpty()) IconButton(onClick = { onCriteria(criteria.copy(query = "")) }, modifier = Modifier.size(44.dp)) {
                Icon(Icons.Outlined.Close, "Clear search", Modifier.requiredSize(18.dp))
            }
            IconButton(onClick = onAdvanced, modifier = Modifier.size(44.dp)) {
                BadgedBox(badge = { if (criteria.count > 0) Badge() }) {
                    Icon(Icons.Outlined.Tune, if (criteria.count > 0) "Filters, ${criteria.count} active" else "Filters",
                        Modifier.requiredSize(20.dp))
                }
            }
        }
    }
}

@Composable private fun SettingsCard(content: @Composable ColumnScope.() -> Unit) {
    Surface(color = MaterialTheme.colorScheme.surfaceContainerLow, shape = RoundedCornerShape(20.dp)) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp), content = content)
    }
}

@Composable private fun AppearanceSettings(state: UiState, vm: CaptureViewModel) {
    val colors = MaterialTheme.colorScheme
    val supported = supportsDynamicColor()
    SettingsCard {
        Text("Appearance", style = MaterialTheme.typography.titleMedium)
        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
            ThemeMode.entries.forEachIndexed { index, mode ->
                SegmentedButton(
                    selected = state.themeMode == mode, onClick = { vm.setThemeMode(mode) },
                    shape = SegmentedButtonDefaults.itemShape(index, ThemeMode.entries.size),
                    contentPadding = PaddingValues(horizontal = 4.dp),
                ) { Text(mode.label, maxLines = 1) }
            }
        }
        HorizontalDivider(color = colors.outlineVariant)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("Dynamic Color (Monet)", style = MaterialTheme.typography.titleSmall)
                SmallLabel(if (supported) "Match system wallpaper palette" else "Requires Android 12+")
            }
            Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                listOf(colors.primary, colors.secondary, colors.tertiary, colors.primaryContainer).forEach { swatch ->
                    Spacer(Modifier.requiredSize(8.dp).background(swatch, CircleShape))
                }
            }
            Switch(
                checked = state.dynamicColor && supported, onCheckedChange = vm::setDynamicColor, enabled = supported,
                modifier = Modifier.semantics { contentDescription = "Dynamic Color (Monet)" },
            )
        }
        HorizontalDivider(color = colors.outlineVariant)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("AMOLED True Black", style = MaterialTheme.typography.titleSmall)
                SmallLabel("Use pure black background in dark mode")
            }
            Switch(checked = state.amoledBlack, onCheckedChange = vm::setAmoledBlack,
                modifier = Modifier.semantics { contentDescription = "AMOLED True Black" })
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable fun SettingsScreen(
    state: UiState,
    vm: CaptureViewModel,
    wide: Boolean = false,
    onOpenCryptoRules: (() -> Unit)? = null,
    onOpenBlockRules: (() -> Unit)? = null,
    onOpenWebInspector: () -> Unit,
) {
    var help by rememberSaveable { mutableStateOf(false) }
    val colors = MaterialTheme.colorScheme
    AdaptiveColumns(wide, Modifier.fillMaxSize(), spacing = 16.dp, primary = {
        PageHeading("Settings", compact = true)
        AppearanceSettings(state, vm)
        SettingsCard {
            Text("History Retention", style = MaterialTheme.typography.titleSmall)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                HistoryRetention.entries.forEach { retention ->
                    FilterChip(state.historyRetention == retention, { vm.setHistoryRetention(retention) }, { Text(retention.label) })
                }
            }
            HorizontalDivider(color = colors.outlineVariant)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Mark read after viewing", Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
                Switch(checked = state.autoMarkRead, onCheckedChange = vm::setAutoMarkRead,
                    modifier = Modifier.semantics { contentDescription = "Mark read after viewing" })
            }
            if (onOpenCryptoRules != null) {
                HorizontalDivider(color = colors.outlineVariant)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Auto-Decrypt Rules (AES)", style = MaterialTheme.typography.titleSmall)
                        SmallLabel("${state.cryptoRules.count { it.enabled }} / ${state.cryptoRules.size} enabled")
                    }
                    FilledTonalButton(onClick = onOpenCryptoRules) { Text("Manage") }
                }
            }
            if (onOpenBlockRules != null) {
                HorizontalDivider(color = colors.outlineVariant)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Domain Blocking (Root)", style = MaterialTheme.typography.titleSmall)
                        SmallLabel("${if (state.blockEnabled) "Active" else "Disabled"} · ${state.blockRules.count { it.enabled }} rules")
                    }
                    FilledTonalButton(onClick = onOpenBlockRules) { Text("Manage") }
                }
            }
        }
        SettingsCard {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("Auto cold-restart target app", style = MaterialTheme.typography.titleSmall)
                    SmallLabel("Off by default · manual restart available during capture", maxLines = 1)
                }
                Switch(state.autoLaunchTarget, vm::setAutoLaunchTarget,
                    modifier = Modifier.semantics { contentDescription = "Auto cold-restart target app" })
            }
            HorizontalDivider(color = colors.outlineVariant)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("Auto PiP in background", style = MaterialTheme.typography.titleSmall)
                    SmallLabel("Monitor latest requests in a floating window when switching apps")
                }
                Switch(state.autoPipWhileCapturing, vm::setAutoPipWhileCapturing,
                    modifier = Modifier.semantics { contentDescription = "Auto PiP in background" })
            }
            HorizontalDivider(color = colors.outlineVariant)
            LiveNotificationSettings()
            HorizontalDivider(color = colors.outlineVariant)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("Desktop Inspector", style = MaterialTheme.typography.titleSmall)
                    SmallLabel(if (state.webInspectorRunning) "Running · port ${state.webInspectorPort}" else "Stopped")
                }
                FilledTonalButton(onClick = onOpenWebInspector) { Text(if (state.webInspectorRunning) "View" else "Start") }
            }
        }
    }) {
        EngineSettings(state, vm)
        SettingsCard {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("uTap v${BuildConfig.VERSION_NAME}", style = MaterialTheme.typography.titleMedium)
                    SmallLabel("Root eBPF TLS Capture · Material 3")
                }
                TextButton(onClick = { help = true }) { Text("Help") }
            }
        }
        Spacer(Modifier.height(8.dp))
    }
    if (help) AlertDialog(
        onDismissRequest = { help = false },
        title = { Text("Help") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("Pick an app on the Capture tab and tap Start. Auto cold-restart is off by default; use the restart button during capture or enable it in Settings.")
                Text("Tap a request to inspect headers, body, and raw bytes. Use the top-right actions to compose an OkHttp request or start Desktop Inspector.")
                SmallLabel("Supports HTTP/1 and HTTP/2. QUIC / HTTP/3 and stripped static TLS libraries are not covered yet.")
            }
        },
        confirmButton = { TextButton(onClick = { help = false }) { Text("Got it") } },
    )
}

@Composable private fun LiveNotificationSettings() {
    val context = LocalContext.current
    var canPostPromoted by remember(context) { mutableStateOf<Boolean?>(null) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        canPostPromoted = CaptureLiveIsland.canPostPromoted(context)
    }
    val subtitle = when (canPostPromoted) {
        true -> "Promoted live notifications allowed · shows automatically while capturing"
        false -> "Enable \"Live Updates\" permission in System Settings"
        null -> if (Build.VERSION.SDK_INT < 36) "Live notification extras configured (depends on launcher support)" else "Unable to read live notification permission"
    }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("Live Notification / Island", style = MaterialTheme.typography.titleSmall)
            SmallLabel(subtitle, maxLines = 1)
        }
        OutlinedButton(onClick = { CaptureLiveIsland.openLiveNotificationSettings(context) }) { Text("Settings") }
    }
}

@Composable private fun EngineSettings(state: UiState, vm: CaptureViewModel) {
    var config by remember(state.config) { mutableStateOf(state.config) }
    var saved by remember { mutableStateOf(false) }
    val needsAttention = state.status == CaptureState.ERROR || state.diagnostic.isNotBlank()
    var expanded by rememberSaveable { mutableStateOf(needsAttention) }
    var logs by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(state.status, state.diagnostic) { if (needsAttention) expanded = true }
    val locked = state.status == CaptureState.RUNNING || state.status == CaptureState.STARTING
    val colors = MaterialTheme.colorScheme
    Surface(color = colors.surfaceContainerLow, shape = RoundedCornerShape(20.dp)) {
        Column {
            Row(
                Modifier.fillMaxWidth().clickable { expanded = !expanded }.padding(16.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("Advanced Engine Settings", style = MaterialTheme.typography.titleMedium)
                    SmallLabel("eCapture v2.11.0 · Root")
                }
                Icon(if (expanded) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore,
                    if (expanded) "Collapse engine settings" else "Expand engine settings", Modifier.requiredSize(20.dp))
            }
            if (expanded) Column(
                Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                val update: (CaptureConfig) -> Unit = { config = it; saved = false }
                EngineField("Binary path", config.binary, !locked, { update(config.copy(binary = it)) })
                EngineField("TLS library path", config.library, !locked, { update(config.copy(library = it)) })
                EngineField("SSL version tag (optional)", config.sslVersion, !locked, { update(config.copy(sslVersion = it)) })
                EngineField("Target PID (optional)", config.pid, !locked, { update(config.copy(pid = it)) }, KeyboardType.Number)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { vm.saveConfig(config); saved = true }, enabled = !locked) { Text(if (saved) "Saved" else "Save") }
                    OutlinedButton(onClick = { vm.saveConfig(config); vm.inspect() }, enabled = !locked) { Text("Check device") }
                }
                if (state.diagnostic.isNotBlank()) SelectionContainer {
                    Text(state.diagnostic,
                        Modifier.fillMaxWidth().background(colors.surfaceContainer, RoundedCornerShape(12.dp)).padding(12.dp),
                        style = MaterialTheme.typography.bodySmall.copy(fontFamily = Mono))
                }
                if (state.logTail.isNotBlank()) {
                    HorizontalDivider(color = colors.outlineVariant)
                    Row(Modifier.fillMaxWidth().clickable { logs = !logs }.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text("Engine logs", Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
                        Icon(if (logs) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore,
                            if (logs) "Collapse logs" else "Expand logs", Modifier.requiredSize(20.dp))
                    }
                    if (logs) SelectionContainer { Text(state.logTail.takeLast(10000), style = MaterialTheme.typography.bodySmall.copy(fontFamily = Mono)) }
                }
            }
        }
    }
}

@Composable private fun EngineField(
    label: String, value: String, enabled: Boolean, onChange: (String) -> Unit, keyboard: KeyboardType = KeyboardType.Text,
) {
    OutlinedTextField(value, onChange, Modifier.fillMaxWidth(), enabled = enabled, singleLine = true,
        label = { Text(label) }, shape = RoundedCornerShape(12.dp), textStyle = MaterialTheme.typography.bodyMedium.copy(fontFamily = Mono),
        keyboardOptions = KeyboardOptions(keyboardType = keyboard))
}
