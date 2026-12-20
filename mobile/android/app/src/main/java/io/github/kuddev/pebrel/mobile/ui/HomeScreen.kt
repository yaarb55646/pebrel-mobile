package io.github.kuddev.pebrel.mobile.ui

import android.database.ContentObserver
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.kuddev.pebrel.mobile.PebrelApplication
import io.github.kuddev.pebrel.mobile.R
import io.github.kuddev.pebrel.mobile.connection.HostProfile
import io.github.kuddev.pebrel.mobile.connection.endpointLabel
import io.github.kuddev.pebrel.mobile.connection.RelayProfile
import io.github.kuddev.pebrel.mobile.connection.DesktopPane
import io.github.kuddev.pebrel.mobile.connection.DesktopTab
import io.github.kuddev.pebrel.mobile.session.DesktopWorkspace
import io.github.kuddev.pebrel.mobile.session.LocalSession

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    sessions: List<LocalSession>,
    desktops: List<DesktopWorkspace>,
    relays: List<RelayProfile>,
    onSession: (String) -> Unit,
    onDesktop: (String) -> Unit,
    onRelay: (RelayProfile) -> Unit,
    onAddRelay: () -> Unit,
    onPane: (String, DesktopPane) -> Unit,
    onTab: (String, DesktopTab) -> Unit,
    onNewAgent: () -> Unit,
    onSettings: () -> Unit = {},
    onNotices: () -> Unit = {},
    onTailnet: () -> Unit = {},
    onComputers: () -> Unit = {},
    onHosts: () -> Unit = {},
    onLocal: () -> Unit = {},
    onDeployRelay: () -> Unit = {},
    sheetOpen: Boolean = false,
) {
    val cards = sessionCards(sessions, desktops).filter { it.local != null || it.pane != null || it.tab != null }
    val computers = computerSummaries(desktops, relays)
    val reconnecting = computers.any { it.status in setOf("connecting", "reconnecting") }
    val offline = computers.singleOrNull()?.takeIf {
        it.relay != null && it.status !in setOf("ready", "connecting", "reconnecting", "approval")
    }
    var details by rememberSaveable { mutableStateOf(false) }
    var tools by rememberSaveable { mutableStateOf(false) }
    GlassPage(topBar = {
        HomeHeader(computers.any { it.status == "ready" }, reconnecting, { details = true },
            onSettings, onNotices, { tools = true }, showNotices = cards.isNotEmpty() || computers.isNotEmpty())
    }, floatingActionButton = {
        if (!sheetOpen && !details && !tools) {
            val label = stringResource(R.string.agent_create)
            ExtendedFloatingActionButton(
                onClick = onNewAgent,
                modifier = Modifier.semantics { contentDescription = label },
                icon = { Glyph(R.drawable.ic_plus, color = MaterialTheme.colorScheme.onPrimaryContainer) },
                text = { Text(label) },
            )
        }
    }) { padding, source ->
        val top = padding.calculateTopPadding()
        if (cards.isEmpty() && computers.isEmpty()) {
            Box(Modifier.fillMaxSize().then(source).padding(top = top)) { EmptyHomeScreen(onAddRelay) }
        } else {
            val list = rememberLazyListState()
            val visibleKeys = remember(list) {
                derivedStateOf { list.layoutInfo.visibleItemsInfo.mapTo(mutableSetOf()) { it.key } }
            }
            val animateTitles = rememberHomeTitleMotion() && !sheetOpen && !details && !tools
            LazyColumn(
                Modifier.fillMaxSize().then(source).testTag("home-session-list"),
                state = list,
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = top + 8.dp, bottom = 100.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (reconnecting) item("reconnecting") {
                    HelperText(stringResource(R.string.home_reconnecting), Modifier.padding(vertical = 6.dp))
                }
                if (offline != null) item("offline-computer") {
                    NavigationRow(R.drawable.ic_monitor, offline.title, stringResource(R.string.home_reconnect)) {
                        offline.relay?.let(onRelay)
                    }
                }
                if (cards.isEmpty()) item("no-sessions") {
                    HelperText(stringResource(R.string.no_sessions), Modifier.padding(vertical = 12.dp))
                }
                items(cards, key = { it.key }) { card ->
                    HomeSessionRow(card, animateTitle = animateTitles && card.key in visibleKeys.value) {
                        val computer = card.desktop
                        when {
                            card.local != null -> onSession(card.local.id)
                            computer != null && card.pane != null -> onPane(computer.id, card.pane)
                            computer != null && card.tab != null -> onTab(computer.id, card.tab)
                        }
                    }
                }
            }
        }
    }
    if (details) {
        val sheet = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        GlassSheet({ details = false }, sheet) {
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).padding(bottom = 16.dp)) {
                Text(stringResource(R.string.computers), style = MaterialTheme.typography.titleMedium)
                if (computers.isEmpty()) HelperText(stringResource(R.string.no_computers))
                computers.forEach { computer ->
                    NavigationRow(R.drawable.ic_monitor, computer.title, statusLabel(computer.status)) {
                        details = false
                        val profile = computer.relay
                        if (profile == null) onDesktop(computer.id) else onRelay(profile)
                    }
                }
                TextButton({ details = false; onComputers() }) { Text(stringResource(R.string.computers)) }
                val app = LocalContext.current.applicationContext as? PebrelApplication
                val tailnet = app?.tailnet?.state?.collectAsStateWithLifecycle()?.value
                val tailnetStatus = when (tailnet?.phase) {
                    "running" -> R.string.tailnet_short_ready
                    "starting" -> R.string.tailnet_short_starting
                    "login" -> R.string.tailnet_login_needed
                    "error", "network" -> R.string.tailnet_short_error
                    else -> R.string.tailnet_short_off
                }
                NavigationRow(R.drawable.ic_cloud, stringResource(tailnetStatus)) { details = false; onTailnet() }
            }
        }
    }
    if (tools) {
        val sheet = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        GlassSheet({ tools = false }, sheet) {
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).padding(bottom = 16.dp)) {
                Text(stringResource(R.string.home_advanced_tools), style = MaterialTheme.typography.titleMedium)
                NavigationRow(R.drawable.ic_phone, stringResource(R.string.local_terminal)) { tools = false; onLocal() }
                NavigationRow(R.drawable.ic_server, stringResource(R.string.ssh_hosts)) { tools = false; onHosts() }
                NavigationRow(R.drawable.ic_sliders, stringResource(R.string.new_deploy_relay)) { tools = false; onDeployRelay() }
            }
        }
    }
}

@Composable
private fun HomeHeader(
    connected: Boolean,
    reconnecting: Boolean,
    onConnection: () -> Unit,
    onSettings: () -> Unit,
    onNotices: () -> Unit,
    onAdvanced: () -> Unit,
    showNotices: Boolean,
) {
    var menu by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().glassBar().height(60.dp).padding(start = 14.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Image(painterResource(R.drawable.ic_pebrel), null, Modifier.size(24.dp))
        Text("Pebrel", style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f).padding(start = 8.dp))
        val status = stringResource(when {
            connected -> R.string.home_connected
            reconnecting -> R.string.state_connecting
            else -> R.string.state_disconnected
        })
        SuggestionChip(onClick = onConnection, modifier = Modifier.widthIn(max = 126.dp), label = {
            Text(status, style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }, icon = { HomeStatusDot(if (connected) "running" else "unknown") })
        GlyphButton(R.drawable.ic_settings, stringResource(R.string.settings), onSettings)
        Box {
            GlyphButton(R.drawable.ic_more, stringResource(R.string.more_actions), { menu = true })
            DropdownMenu(menu, { menu = false }) {
                if (showNotices) DropdownMenuItem(text = { Text(stringResource(R.string.notifications)) },
                    onClick = { menu = false; onNotices() })
                DropdownMenuItem(text = { Text(stringResource(R.string.home_advanced_tools)) },
                    onClick = { menu = false; onAdvanced() })
            }
        }
    }
}

internal data class SessionCard(val key: String, val local: LocalSession? = null,
                                val desktop: DesktopWorkspace? = null, val pane: DesktopPane? = null, val tab: DesktopTab? = null)

internal fun sessionCards(sessions: List<LocalSession>, desktops: List<DesktopWorkspace>): List<SessionCard> = buildList {
    sessions.forEach { add(SessionCard("local:${it.id}", local = it)) }
    desktops.filter { it.hasConnected }.forEach { computer ->
        if (computer.tabs.isNotEmpty()) computer.tabs.forEach { tab ->
            if (tab.panes.isEmpty()) add(SessionCard("pc:${computer.id}:${tab.key}", desktop = computer, tab = tab))
            else tab.panes.forEach { pane ->
                add(SessionCard("pc:${computer.id}:${tab.key}:${pane.id}", desktop = computer, pane = pane, tab = tab))
            }
        }
        else if (computer.panes.isEmpty()) add(SessionCard("pc:${computer.id}", desktop = computer))
        else computer.panes.forEach { pane ->
            add(SessionCard("pc:${computer.id}:${pane.window}:${pane.id}", desktop = computer, pane = pane))
        }
    }
}

@Composable
private fun rememberHomeTitleMotion(): Boolean {
    val resolver = LocalContext.current.contentResolver
    val animatorScale = Settings.Global.ANIMATOR_DURATION_SCALE
    val animationsEnabled by produceState(true, resolver) {
        fun refresh() { value = Settings.Global.getFloat(resolver, animatorScale, 1f) != 0f }
        val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) = refresh()
        }
        resolver.registerContentObserver(Settings.Global.getUriFor(animatorScale), false, observer)
        refresh()
        awaitDispose { resolver.unregisterContentObserver(observer) }
    }
    val lifecycle by LocalLifecycleOwner.current.lifecycle.currentStateFlow.collectAsState()
    return animationsEnabled && lifecycle.isAtLeast(Lifecycle.State.RESUMED) && LocalWindowInfo.current.isWindowFocused
}

@Composable
private fun HomeSessionRow(card: SessionCard, animateTitle: Boolean, onClick: () -> Unit) {
    val local = card.local
    val desktop = card.desktop
    val pane = card.pane
    val kind = pane?.agent?.kind
    val rawTitle = local?.title ?: pane?.displayTitle ?: card.tab?.displayTitle.orEmpty()
    val title = remember(rawTitle) { rawTitle.lineSequence().joinToString(" ") }
    val subtitle = when {
        kind != null -> agentLabel(kind)
        local != null && local.source == "Local" -> stringResource(R.string.local_device)
        local != null -> local.source
        else -> desktop?.host?.name.orEmpty()
    }
    val path = card.tab?.file?.path ?: pane?.cwd.orEmpty()
    val status = local?.status ?: if (desktop?.status == "ready") pane?.state ?: "unknown" else desktop?.status ?: "unknown"
    val statusText = if (status == "waiting_input") stringResource(R.string.home_waiting_input) else statusLabel(status)
    Row(
        Modifier.fillMaxWidth().pressFeedbackFrame(onClick).semantics { stateDescription = statusText }
            .heightIn(min = 70.dp).padding(horizontal = 13.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(Modifier.size(39.dp)) {
            AgentAvatar(kind, Modifier.size(36.dp))
            Box(Modifier.align(Alignment.BottomEnd).background(MaterialTheme.colorScheme.surface, CircleShape).padding(2.dp)) {
                HomeStatusDot(status)
            }
        }
        Column(Modifier.weight(1f)) {
            val titleStyle = MaterialTheme.typography.bodyLarge
            val detailStyle = MaterialTheme.typography.bodySmall
            val density = LocalDensity.current
            val titleHeight = with(density) { titleStyle.lineHeight.toDp() }
            val detailHeight = with(density) { detailStyle.lineHeight.toDp() }
            val marquee = if (animateTitle) Modifier.basicMarquee(
                iterations = 3, initialDelayMillis = 1_200, repeatDelayMillis = 1_400, velocity = 36.dp,
            ) else Modifier
            Text(
                title, Modifier.fillMaxWidth().height(titleHeight).then(marquee),
                style = titleStyle, fontWeight = FontWeight.Medium, softWrap = false,
                maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            val colors = MaterialTheme.colorScheme
            Text(subtitle, Modifier.height(detailHeight), style = detailStyle, color = colors.onSurfaceVariant,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (path.isBlank()) {
                Spacer(Modifier.height(detailHeight))
            } else {
                Text(path, Modifier.height(detailHeight), style = detailStyle, color = colors.onSurfaceVariant,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        Glyph(R.drawable.ic_chevron, Modifier.size(14.dp))
    }
}

@Composable
private fun HomeStatusDot(status: String) {
    val colors = MaterialTheme.colorScheme
    val dark = colors.background.luminance() < .5f
    val fill = when (status) {
        "running" -> if (dark) Color(0xff69cc98) else Color(0xff198654)
        "waiting_input", "attention" -> if (dark) Color(0xffefc058) else Color(0xff996300)
        "failed" -> colors.error
        "idle", "finished", "ready", "ended" -> colors.outline
        else -> null
    }
    val dot = Modifier.size(9.dp)
    Box(if (fill == null) dot.border(1.5.dp, colors.outline, CircleShape) else dot.background(fill, CircleShape))
}

@Composable
fun HostRow(host: HostProfile, onLogin: () -> Unit, onEdit: () -> Unit, onDelete: () -> Unit) {
    var menu by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().padding(bottom = 10.dp).workspaceFrame().heightIn(min = 83.dp).padding(start = 13.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Row(Modifier.weight(1f).pressClickable(onClick = onLogin).padding(vertical = 15.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            WorkspaceSymbol { HostSymbol(host.icon, Modifier.size(23.dp)) }
            Column(Modifier.weight(1f)) {
                Text(host.name, fontSize = 16.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(host.endpointLabel, fontFamily = LocalTerminalFont.current, fontSize = 12.sp, lineHeight = 18.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 5.dp))
            }
        }
        Box {
            GlyphButton(R.drawable.ic_more, "${stringResource(R.string.host_actions)} · ${host.name}", { menu = true })
            DropdownMenu(menu, { menu = false }) {
                DropdownMenuItem(text = { Text(stringResource(R.string.edit_host)) }, onClick = { menu = false; onEdit() })
                DropdownMenuItem(text = { Text(stringResource(R.string.delete_host)) }, onClick = { menu = false; onDelete() })
            }
        }
    }
}

@Composable
fun ComputerRows(desktops: List<DesktopWorkspace>, relays: List<RelayProfile>, onDesktop: (String) -> Unit,
                 onRelay: (RelayProfile) -> Unit, onAddRelay: () -> Unit, onForget: ((RelayProfile) -> Unit)? = null) {
    var removing by remember { mutableStateOf<RelayProfile?>(null) }
    val computers = computerSummaries(desktops, relays)
    val motion = rememberPebrelMotion()
    Column(Modifier.fillMaxWidth().animateContentSize(motion.contentSizeSpec())) {
        if (computers.isEmpty()) HelperText(stringResource(R.string.no_computers), Modifier.padding(bottom = 8.dp))
        Column(Modifier.fillMaxWidth().workspaceFrame()) {
            computers.forEach { computer ->
                key(computer.id) {
                    val relay = computer.relay
                    val profileId = desktops.find { it.id == computer.id }?.host?.id ?: computer.id
                    val saved = relays.find { it.id == profileId }
                    val transport = if (saved?.alternate != null && computer.status !in setOf("ready", "connecting", "approval"))
                        stringResource(R.string.computer_lan_relay) else computer.transport
                    ComputerRow(computer.title, computer.status, transport, computer.address, computer.icon,
                        onForget = if (saved != null && onForget != null) ({ removing = saved }) else null) {
                        if (relay == null) onDesktop(computer.id) else onRelay(relay)
                    }
                    HorizontalDivider(Modifier.padding(start = 56.dp), color = MaterialTheme.colorScheme.outlineVariant)
                }
            }
            ComputerRow(stringResource(R.string.relay_connect), onClick = onAddRelay)
        }
    }
    removing?.let { profile ->
        AlertDialog(onDismissRequest = { removing = null },
            title = { Text(stringResource(R.string.computer_remove_title)) },
            text = { Text(stringResource(R.string.computer_remove_hint, profile.name)) },
            confirmButton = { TextButton({ removing = null; onForget?.invoke(profile) }) {
                Text(stringResource(R.string.computer_remove_title))
            } },
            dismissButton = { TextButton({ removing = null }) { Text(stringResource(R.string.cancel)) } })
    }
}

private data class ComputerSummary(
    val id: String,
    val title: String,
    val status: String,
    val transport: String,
    val address: String,
    val relay: RelayProfile? = null,
    val icon: String = "term",
)

private fun computerSummaries(desktops: List<DesktopWorkspace>, relays: List<RelayProfile>): List<ComputerSummary> = buildList {
    // A failed first attempt lives only on its connection page, not in the
    // user's computer library. Existing, previously connected PCs remain.
    desktops.filter { it.hasConnected || relays.any { profile -> profile.id == it.host.id } }.forEach { desktop ->
        val retryProfile = if (desktop.status in setOf("ready", "connecting", "reconnecting", "approval")) null
            else relays.find { it.id == desktop.host.id }
        add(ComputerSummary(desktop.id, desktop.host.name, desktop.status, desktop.transport, desktop.host.address, retryProfile, desktop.host.icon))
    }
    relays.filter { profile -> desktops.none { it.host.id == profile.id } }.forEach { profile ->
        add(ComputerSummary(profile.id, profile.name, "disconnected", if (profile.mode == "lan") "LAN" else "Relay", profile.url, profile, profile.hostOs))
    }
}

@Composable
private fun ComputerRow(title: String, status: String? = null, transport: String = "", address: String = "", icon: String = "term",
                        onForget: (() -> Unit)? = null, onClick: () -> Unit) {
    // 电脑和添加入口属于同一级；共用图标列与行高，点击留白也有完整的按压反馈。
    Row(Modifier.fillMaxWidth().pressClickable(role = Role.Button, onClick = onClick)
        .heightIn(min = 72.dp).padding(start = 16.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        if (status == null) Glyph(R.drawable.ic_plus, Modifier.size(24.dp)) else HostSymbol(icon, Modifier.size(24.dp))
        Column(Modifier.weight(1f)) {
            Text(title, fontSize = 14.sp, lineHeight = 20.sp, fontWeight = FontWeight.Medium, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (status != null) Box(Modifier.padding(top = 4.dp)) {
                val endpoint = address.removePrefix("wss://").trimEnd('/')
                StatusCaption(status, listOf(transport, endpoint).filter(String::isNotBlank).joinToString(" · ", postfix = " · "))
            }
        }
        Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) {
            if (onForget != null) {
                var menu by remember { mutableStateOf(false) }
                GlyphButton(R.drawable.ic_more, stringResource(R.string.more_actions), { menu = true })
                DropdownMenu(menu, { menu = false }) {
                    DropdownMenuItem(text = { Text(stringResource(R.string.computer_remove_title)) },
                        onClick = { menu = false; onForget() })
                }
            } else Glyph(R.drawable.ic_chevron, Modifier.size(14.dp))
        }
    }
}

@Composable
fun HostsScreen(hosts: List<HostProfile>, onLogin: (HostProfile) -> Unit, onEdit: (HostProfile) -> Unit, onDelete: (HostProfile) -> Unit,
                modifier: Modifier = Modifier, top: Dp = 0.dp) {
    var query by remember { mutableStateOf("") }
    var group by remember { mutableStateOf("all") }
    val found = hosts.filter { (group == "all" || it.group == group) && "${it.name} ${it.address} ${it.user}".contains(query, ignoreCase = true) }
    LazyColumn(modifier, contentPadding = PaddingValues(start = 22.dp, end = 22.dp, top = top + 12.dp, bottom = 12.dp)) {
        item {
            ConnectionSearchField(query, { query = it }, Modifier.fillMaxWidth().padding(bottom = 10.dp))
        }
        item {
            ConnectionSegments(listOf("all" to stringResource(R.string.all), "production" to stringResource(R.string.group_production),
                "development" to stringResource(R.string.group_development)), group, { group = it }, Modifier.fillMaxWidth().padding(bottom = 14.dp))
        }
        items(found, key = { it.id }) { host -> HostRow(host, { onLogin(host) }, { onEdit(host) }, { onDelete(host) }) }
        item { HelperText(stringResource(if (found.isEmpty() && query.isNotBlank()) R.string.no_search_results else R.string.host_hint), Modifier.padding(top = 20.dp)) }
    }
}
