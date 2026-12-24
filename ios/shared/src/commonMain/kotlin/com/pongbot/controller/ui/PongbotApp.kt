package com.pongbot.controller.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.pongbot.controller.robot.BluetoothPermission
import com.pongbot.controller.robot.FeedingMode
import com.pongbot.controller.robot.RobotDevice
import com.pongbot.controller.ui.components.InfoRow
import com.pongbot.controller.ui.components.SectionLabel
import com.pongbot.controller.ui.components.StatusDot
import com.pongbot.controller.ui.screens.AimScreen
import com.pongbot.controller.ui.screens.ConsoleScreen
import com.pongbot.controller.ui.screens.DrillScreen
import com.pongbot.controller.ui.screens.RobotScreen
import com.pongbot.controller.ui.screens.ShotsScreen
import com.pongbot.controller.ui.theme.Pong
import com.pongbot.controller.ui.theme.PongIcons

enum class Tab(val label: String, val subtitle: String) {
    DRILL("Drill", "What the robot plays"),
    SPIN("Spin", "Wheels and shot height"),
    AIM("Aim", "Pan, tilt and feeding"),
    ROBOT("Robot", "Settings and status"),
    CONSOLE("Console", "Serial commands"),
    ;

    val icon: ImageVector
        get() = when (this) {
            DRILL -> PongIcons.Table
            SPIN -> PongIcons.Spin
            AIM -> PongIcons.Aim
            ROBOT -> Icons.Default.Settings
            CONSOLE -> PongIcons.Terminal
        }
}

/** What the app asks of the phone itself, outside Compose. */
interface PlatformServices {
    /** Keeps the screen from dimming and locking while balls are flying. */
    fun keepScreenOn(on: Boolean)

    /** Opens this app's page in the Settings app, where Bluetooth can be allowed. */
    fun openSettings()
}

/** The app, wired to its view model and to the phone (screen on, Settings). */
@Composable
fun PongbotRoute(viewModel: PongbotViewModel, platform: PlatformServices, openConnectionSheet: Boolean = false) {
    val state by viewModel.state.collectAsState()
    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(Unit) {
        viewModel.messages.collect { snackbar.showSnackbar(it) }
    }

    // Keep the screen on while balls are flying
    val busy = state.robot.run.mode != FeedingMode.OFF || state.spinningUp
    DisposableEffect(busy) {
        platform.keepScreenOn(busy)
        onDispose { platform.keepScreenOn(false) }
    }

    PongbotScreen(
        state = state,
        actions = viewModel,
        snackbarHostState = snackbar,
        onOpenSettings = platform::openSettings,
        initialSheetOpen = openConnectionSheet,
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PongbotScreen(
    state: UiState,
    actions: PongbotActions,
    snackbarHostState: SnackbarHostState,
    onOpenSettings: () -> Unit,
    initialTab: Tab = Tab.DRILL,
    initialSheetOpen: Boolean = false,
) {
    var tab by rememberSaveable { mutableStateOf(initialTab) }
    var sheetOpen by rememberSaveable { mutableStateOf(initialSheetOpen) }
    LaunchedEffect(state.link.status) {
        if (state.link.status == LinkStatus.CONNECTED) sheetOpen = false
    }
    // Look for the robot only while the sheet is open
    LaunchedEffect(sheetOpen) {
        if (sheetOpen) actions.startScan() else actions.stopScan()
    }
    val openSheet = { sheetOpen = true }

    Scaffold(
        topBar = {
            Column {
                TopAppBar(
                    title = {
                        Column {
                            Text("Pongbot", style = MaterialTheme.typography.titleLarge)
                            val subtitle = if (tab == Tab.DRILL) state.drillMode.subtitle else tab.subtitle
                            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = Pong.TextMuted)
                        }
                    },
                    actions = {
                        ConnectionChip(state.link, onClick = openSheet)
                        Spacer(Modifier.width(12.dp))
                    },
                    colors = TopAppBarDefaults.topAppBarColors(containerColor = Pong.Background),
                )
                if (state.needsCalibration) CalibrationBanner(state, actions)
            }
        },
        bottomBar = {
            NavigationBar(containerColor = Pong.Card) {
                Tab.entries.forEach { item ->
                    NavigationBarItem(
                        selected = item == tab,
                        onClick = { tab = item },
                        icon = { Icon(item.icon, contentDescription = null) },
                        label = { Text(item.label) },
                        colors = NavigationBarItemDefaults.colors(
                            selectedIconColor = Pong.Orange,
                            selectedTextColor = Pong.Orange,
                            indicatorColor = Pong.Orange.copy(alpha = 0.16f),
                            unselectedIconColor = Pong.TextMuted,
                            unselectedTextColor = Pong.TextMuted,
                        ),
                    )
                }
            }
        },
        snackbarHost = { SnackbarHost(snackbarHostState) },
        containerColor = Pong.Background,
    ) { padding ->
        when (tab) {
            Tab.DRILL -> DrillScreen(state, actions, padding, onConnect = openSheet)
            Tab.SPIN -> ShotsScreen(state, actions, padding)
            Tab.AIM -> AimScreen(state, actions, padding)
            Tab.ROBOT -> RobotScreen(state, actions, padding)
            Tab.CONSOLE -> ConsoleScreen(state, actions, padding)
        }
    }

    if (sheetOpen) {
        ModalBottomSheet(
            onDismissRequest = { sheetOpen = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = Pong.Card,
        ) {
            ConnectionSheetContent(
                state = state,
                actions = actions,
                onOpenSettings = onOpenSettings,
                onClose = { sheetOpen = false },
            )
        }
    }

    if (state.robot.outOfBalls) {
        AlertDialog(
            onDismissRequest = actions::dismissOutOfBalls,
            icon = { Icon(PongIcons.Table, contentDescription = null, tint = Pong.Orange) },
            title = { Text("Out of balls") },
            text = {
                Text(
                    "No ball reached the switch, so the robot stopped feeding. Refill the turret and press Start again. " +
                        "If the turret still has balls, check the ball switch in the Robot tab.",
                )
            },
            confirmButton = { TextButton(onClick = actions::dismissOutOfBalls) { Text("OK") } },
        )
    }
}

/** Until the robot is calibrated at home nothing moves: says how, next to the button that does it. On every tab. */
@Composable
private fun CalibrationBanner(state: UiState, actions: PongbotActions) {
    Surface(
        color = Pong.CardHigh,
        shape = RoundedCornerShape(16.dp),
        border = BorderStroke(1.dp, Pong.Orange.copy(alpha = 0.6f)),
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
    ) {
        Row(Modifier.padding(horizontal = 14.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(PongIcons.Home, contentDescription = null, tint = Pong.Orange)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text("Calibrate to start", style = MaterialTheme.typography.titleSmall)
                Text(
                    "Put the robot at home by hand: the gun resting on its stop, pointing straight down the middle of the " +
                        "table. Nothing moves until you press Calibrate." +
                        if (state.robot.status.driversEnabled == true) " To turn it by hand, switch the motors off in the Robot tab first." else "",
                    style = MaterialTheme.typography.bodySmall,
                    color = Pong.TextMuted,
                )
            }
            Spacer(Modifier.width(10.dp))
            Button(onClick = actions::calibrate, colors = ButtonDefaults.buttonColors(containerColor = Pong.Orange)) {
                Text("Calibrate")
            }
        }
    }
}

@Composable
private fun ConnectionChip(link: LinkState, onClick: () -> Unit) {
    val color = when (link.status) {
        LinkStatus.CONNECTED -> Pong.Green
        LinkStatus.CONNECTING -> Pong.Amber
        LinkStatus.DISCONNECTED -> Pong.TextMuted
    }
    val text = when (link.status) {
        LinkStatus.CONNECTED -> link.name ?: "Connected"
        LinkStatus.CONNECTING -> "Connecting"
        LinkStatus.DISCONNECTED -> "Connect"
    }
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(50),
        color = Pong.CardHigh,
        border = BorderStroke(1.dp, color.copy(alpha = 0.5f)),
    ) {
        Row(Modifier.padding(horizontal = 14.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            StatusDot(color, pulsing = link.status == LinkStatus.CONNECTING)
            Spacer(Modifier.width(8.dp))
            Text(text, style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

/**
 * Choosing the robot: Bluetooth permission, Bluetooth on, the robot's BLE module found nearby, and the demo robot.
 * An iPhone connects over Bluetooth Low Energy, so there's nothing to pair in Settings first.
 */
@Composable
fun ConnectionSheetContent(
    state: UiState,
    actions: PongbotActions,
    onOpenSettings: () -> Unit,
    onClose: () -> Unit,
) {
    val bluetooth = state.bluetooth
    Column(
        Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).padding(bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text("Connect to Pongbot", style = MaterialTheme.typography.headlineSmall)
        Text(
            "The app talks to the robot's Bluetooth module over Bluetooth Low Energy. An iPhone needs the dual-mode " +
                "JDY-33 (the JDY-31 is Bluetooth Classic only). Switch the robot on and pick it below: there's no pairing in Settings.",
            style = MaterialTheme.typography.bodyMedium,
            color = Pong.TextMuted,
        )

        if (state.link.status == LinkStatus.CONNECTED) {
            Surface(shape = RoundedCornerShape(16.dp), color = Pong.CardHigh) {
                Row(Modifier.fillMaxWidth().padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                    StatusDot(Pong.Green)
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text("Connected", style = MaterialTheme.typography.titleSmall)
                        Text(state.link.name ?: "", style = MaterialTheme.typography.bodySmall, color = Pong.TextMuted)
                    }
                    OutlinedButton(onClick = {
                        actions.disconnect()
                        onClose()
                    }) { Text("Disconnect") }
                }
            }
        }
        state.link.error?.let { error ->
            if (state.link.status == LinkStatus.DISCONNECTED) InfoRow(error, color = Pong.Amber)
        }

        when {
            !bluetooth.supported -> InfoRow("This device has no Bluetooth Low Energy. You can still try the demo robot.")
            bluetooth.permission == BluetoothPermission.NOT_ASKED -> {
                InfoRow("The app needs Bluetooth to reach the robot. Your iPhone will ask you to allow it.")
                Button(onClick = actions::startScan, colors = ButtonDefaults.buttonColors(containerColor = Pong.Orange)) {
                    Text("Allow Bluetooth")
                }
            }
            bluetooth.permission == BluetoothPermission.DENIED -> {
                InfoRow("Bluetooth is turned off for Pongbot. Allow it in Settings, then come back here.", color = Pong.Amber)
                Button(onClick = onOpenSettings, colors = ButtonDefaults.buttonColors(containerColor = Pong.Orange)) {
                    Text("Open Settings")
                }
            }
            bluetooth.permission == BluetoothPermission.RESTRICTED ->
                InfoRow("Bluetooth isn't allowed on this iPhone, for example by Screen Time or a device profile.", color = Pong.Amber)
            bluetooth.starting -> Row(verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp, color = Pong.Orange)
                Spacer(Modifier.width(10.dp))
                Text("Starting Bluetooth", style = MaterialTheme.typography.bodyMedium, color = Pong.TextMuted)
            }
            !bluetooth.enabled -> InfoRow("Bluetooth is off. Turn it on in Control Center or in Settings > Bluetooth.", color = Pong.Amber)
            else -> NearbyDevices(state, actions)
        }

        HorizontalDivider(color = Pong.CardHighest)
        Surface(
            onClick = {
                actions.connectDemo()
                onClose()
            },
            shape = RoundedCornerShape(16.dp),
            color = Pong.CardHigh,
        ) {
            Row(Modifier.fillMaxWidth().padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Default.PlayArrow, contentDescription = null, tint = Pong.OrangeSoft)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text("Try the demo robot", style = MaterialTheme.typography.titleSmall)
                    Text("A pretend robot that answers like the real one", style = MaterialTheme.typography.bodySmall, color = Pong.TextMuted)
                }
            }
        }
    }
}

/** The devices seen nearby, the robot-like ones first, with the last robot on top even before it's seen again. */
@Composable
private fun NearbyDevices(state: UiState, actions: PongbotActions) {
    val bluetooth = state.bluetooth
    val last = state.link.lastDevice?.takeIf { previous -> bluetooth.devices.none { it.id == previous.id } }
    val devices = listOfNotNull(last) + bluetooth.devices
    Row(verticalAlignment = Alignment.CenterVertically) {
        SectionLabel("Nearby devices", Modifier.weight(1f))
        if (bluetooth.scanning) {
            CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp, color = Pong.Orange)
        } else {
            TextButton(onClick = actions::startScan) { Text("Look again") }
        }
    }
    devices.forEach { device ->
        DeviceRow(
            device = device,
            remembered = device === last,
            connecting = state.link.status == LinkStatus.CONNECTING && state.link.lastDevice?.id == device.id,
            connected = state.link.status == LinkStatus.CONNECTED && !state.link.isDemo && state.link.lastDevice?.id == device.id,
            onConnect = { actions.connect(device) },
        )
    }
    if (bluetooth.devices.none { it.looksLikeRobot }) FindingHelp(searching = bluetooth.scanning)
}

@Composable
private fun DeviceRow(device: RobotDevice, remembered: Boolean, connecting: Boolean, connected: Boolean, onConnect: () -> Unit) {
    val robotLike = device.looksLikeRobot || remembered
    Surface(
        onClick = onConnect,
        enabled = !connecting && !connected,
        shape = RoundedCornerShape(16.dp),
        color = if (robotLike) Pong.Orange.copy(alpha = 0.12f) else Pong.CardHigh,
        border = if (robotLike) BorderStroke(1.dp, Pong.Orange.copy(alpha = 0.5f)) else null,
    ) {
        Row(Modifier.fillMaxWidth().padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(PongIcons.Bluetooth, contentDescription = null, tint = if (robotLike) Pong.Orange else Pong.TextMuted)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(device.name, style = MaterialTheme.typography.titleSmall)
                val signal = device.rssi?.let { "signal $it dBm" }
                val note = when {
                    remembered -> "The robot you used last"
                    device.looksLikeRobot -> listOfNotNull("Looks like the robot", signal).joinToString(" · ")
                    else -> signal?.replaceFirstChar { it.uppercase() } ?: ""
                }
                if (note.isNotEmpty()) Text(note, style = MaterialTheme.typography.bodySmall, color = Pong.TextMuted)
            }
            when {
                connecting -> CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.5.dp, color = Pong.Orange)
                connected -> Text("Connected", style = MaterialTheme.typography.labelLarge, color = Pong.Green)
                else -> Text("Connect", style = MaterialTheme.typography.labelLarge, color = Pong.OrangeSoft)
            }
        }
    }
}

@Composable
private fun FindingHelp(searching: Boolean) {
    Surface(shape = RoundedCornerShape(16.dp), color = Pong.CardHigh) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(if (searching) "Looking for the robot" else "Robot not found", style = MaterialTheme.typography.titleSmall)
            Text("1. Switch the robot on and keep the phone close to it.", style = MaterialTheme.typography.bodyMedium, color = Pong.TextMuted)
            Text(
                "2. Its JDY-33 shows up here as \"JDY-33-BLE\" (the \"JDY-33-SPP\" name in Settings is its Classic side, for Android).",
                style = MaterialTheme.typography.bodyMedium,
                color = Pong.TextMuted,
            )
            Text(
                "3. If another phone is connected to the robot, disconnect it first: the module takes one connection at a time.",
                style = MaterialTheme.typography.bodyMedium,
                color = Pong.TextMuted,
            )
        }
    }
}
