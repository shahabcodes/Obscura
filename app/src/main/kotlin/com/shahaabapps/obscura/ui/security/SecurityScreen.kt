package com.shahaabapps.obscura.ui.security

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.DriveFileMove
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.Backup
import androidx.compose.material.icons.outlined.DeleteForever
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Lightbulb
import androidx.compose.material.icons.outlined.Password
import androidx.compose.material.icons.outlined.TheaterComedy
import androidx.compose.material.icons.outlined.VpnKey
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.fragment.app.FragmentActivity
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.shahaabapps.obscura.ui.components.PIN_KEY_HEIGHT
import com.shahaabapps.obscura.ui.components.PillButton
import com.shahaabapps.obscura.ui.components.PinDots
import com.shahaabapps.obscura.ui.components.PinPad
import com.shahaabapps.obscura.ui.components.SecretField
import com.shahaabapps.obscura.ui.components.SensitiveWindow
import com.shahaabapps.obscura.ui.components.prismBlock
import com.shahaabapps.obscura.ui.components.showBiometricPrompt
import com.shahaabapps.obscura.ui.setup.PassphraseStrength
import com.shahaabapps.obscura.ui.setup.SealingIndicator
import com.shahaabapps.obscura.ui.theme.Prism
import com.shahaabapps.obscura.ui.theme.PrismType

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SecurityScreen(onBackup: () -> Unit = {}, onLicences: () -> Unit = {}, onRecoveryKey: () -> Unit = {}, onExportAll: () -> Unit = {}, onGuide: () -> Unit = {}, viewModel: SecurityViewModel = hiltViewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var changingPassphrase by remember { mutableStateOf(false) }
    var settingPin by remember { mutableStateOf(false) }
    var settingUpDecoy by remember { mutableStateOf(false) }
    var confirmWipe by remember { mutableStateOf(false) }
    var confirmRemoveDecoy by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { viewModel.refresh() }

    Column(
        Modifier.fillMaxSize().background(Prism.Ink).safeDrawingPadding().verticalScroll(rememberScrollState())
            .padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 120.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text("Settings", style = PrismType.title, color = Prism.Paper, modifier = Modifier.padding(horizontal = 4.dp))

        HealthCard(state) { step ->
            when (step) {
                SecurityState.NextStep.BACK_UP -> onBackup()
                SecurityState.NextStep.LOCK_SOONER -> viewModel.setAutoLock(30_000L)
                SecurityState.NextStep.PANIC_LOCK -> viewModel.setPanicLock(true)
                SecurityState.NextStep.QUICK_UNLOCK -> settingPin = true
            }
        }

        state.message?.let {
            Text(it, style = PrismType.body, color = Prism.Mint, modifier = Modifier.padding(horizontal = 4.dp))
        }

        Section("Locking") {
            SwitchRow(
                title = "Fingerprint unlock",
                subtitle = when {
                    !state.fingerprintAvailable -> "No fingerprint is set up on this phone"
                    state.fingerprintOn -> "Key sealed in this phone's secure hardware"
                    else -> "Unlock with a touch instead of typing"
                },
                checked = state.fingerprintOn,
                enabled = state.fingerprintAvailable,
            ) { on ->
                if (!on) {
                    viewModel.disableFingerprint()
                } else {
                    val activity = context as? FragmentActivity ?: return@SwitchRow
                    val cipher = runCatching { viewModel.enrollCipher() }.getOrElse {
                        viewModel.showMessage("Fingerprint isn't available: ${it.message}")
                        return@SwitchRow
                    }
                    showBiometricPrompt(
                        activity, "Enable fingerprint unlock", "Touch the sensor to link it to your vault", "Cancel", cipher,
                        onSuccess = { viewModel.completeEnroll(it) },
                        onFailure = { msg -> if (msg != null) viewModel.showMessage(msg) },
                    )
                }
            }
            Divider()
            Row(Modifier.fillMaxWidth().padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("6-digit PIN", style = PrismType.body.copy(fontWeight = PrismType.button.fontWeight), color = Prism.Paper)
                    Text(if (state.pinOn) "Only works on this phone" else "Off: unlock with your passphrase", style = PrismType.label, color = Prism.Muted)
                }
                if (state.pinOn) {
                    TextButton(onClick = { settingPin = true }) { Text("Change", color = Prism.Sun, style = PrismType.body) }
                    TextButton(onClick = viewModel::removePin) { Text("Remove", color = Prism.Orange, style = PrismType.body) }
                } else {
                    TextButton(onClick = { settingPin = true }) { Text("Set a PIN", color = Prism.Sun, style = PrismType.body) }
                }
            }
            Divider()
            Spacer(Modifier.height(10.dp))
            Text("Lock after leaving the app", style = PrismType.body.copy(fontWeight = PrismType.button.fontWeight), color = Prism.Paper)
            Text("The vault always locks the moment the screen turns off.", style = PrismType.label, color = Prism.Muted)
            Spacer(Modifier.height(10.dp))
            Row(Modifier.clip(CircleShape).background(Prism.Ink).padding(4.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                listOf(0L to "Instantly", 30_000L to "30 s", 60_000L to "1 min", 300_000L to "5 min").forEach { (ms, label) ->
                    val on = state.autoLockMs == ms
                    Text(
                        label,
                        style = PrismType.label,
                        color = if (on) Prism.Ink else Prism.Paper,
                        modifier = Modifier.clip(CircleShape).background(if (on) Prism.Sun else Color.Transparent)
                            .selectable(selected = on, role = Role.RadioButton) { viewModel.setAutoLock(ms) }
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                    )
                }
            }
            Spacer(Modifier.height(10.dp))
            Divider()
            SwitchRow(
                title = "Panic lock",
                subtitle = if (state.panicAvailable) "Lay the phone face-down to lock instantly" else "This phone has no motion sensor",
                checked = state.panicLock && state.panicAvailable,
                enabled = state.panicAvailable,
                onChange = viewModel::setPanicLock,
            )
            Spacer(Modifier.height(8.dp))
            PillButton("Lock now", onClick = viewModel::lockNow, container = Prism.Orange)
        }

        if (!state.isDecoy) {
            Section("Privacy") {
                if (state.hasDecoy) {
                    ActionRow(Icons.Outlined.TheaterComedy, "Delete decoy vault", "A decoy vault is on", Prism.Orange) { confirmRemoveDecoy = true }
                } else {
                    ActionRow(
                        Icons.Outlined.TheaterComedy, "Set up decoy vault",
                        "A second passphrase and PIN that open a separate, harmless vault, for anyone made to watch you unlock",
                    ) {
                        viewModel.resetDecoy()
                        settingUpDecoy = true
                    }
                }
                Divider()
                SwitchRow(
                    title = "Wipe after 10 wrong attempts",
                    subtitle = "Destroys the vault for good. Off by default.",
                    checked = state.wipeAfterTen,
                    enabled = true,
                ) { on -> if (on) confirmWipe = true else viewModel.setWipeAfterTen(false) }
            }
        }

        Section("Watching") { VolumeRow(viewModel) }

        Section("Your vault") {
            ActionRow(
                Icons.Outlined.Backup, "Back up to a USB drive or folder",
                "Encrypted. Last backup: " + (state.lastBackupAt?.let { android.text.format.DateUtils.getRelativeTimeSpanString(it).toString() } ?: "never"),
                onClick = onBackup,
            )
            // Not in the decoy: offering it there would show that another vault had set up an
            // export, which is the opposite of what the decoy is for.
            if (!state.isDecoy) {
                Divider()
                ActionRow(Icons.AutoMirrored.Outlined.DriveFileMove, "Export everything to a folder", "Readable copies, outside the vault", onClick = onExportAll)
            }
            Divider()
            ActionRow(Icons.Outlined.Password, "Change passphrase", "Your recovery key keeps working") {
                viewModel.resetChange()
                changingPassphrase = true
            }
            Divider()
            ActionRow(Icons.Outlined.VpnKey, "Create a new recovery key", "Saved as a protected PDF. The old key stops working.", onClick = onRecoveryKey)
            if (!state.isDecoy) {
                Divider()
                ActionRow(Icons.Outlined.DeleteForever, "Delete this vault", "Erases every file and key. Nothing can bring them back.", Prism.Orange) {
                    viewModel.resetDelete()
                    deleting = true
                }
            }
        }

        Section("About") {
            AboutRow("Version", state.version)
            AboutRow("Network", "None: no internet permission")
            AboutRow("Files", "AES-256-GCM, a separate key for each")
            AboutRow("Passphrase", "Argon2id, 64 MB, 3 passes")
            AboutRow("Index", "SQLCipher, key derived from the vault")
            Spacer(Modifier.height(6.dp))
            Divider()
            ActionRow(Icons.Outlined.Lightbulb, "How Obscura works — a tour", null, onClick = onGuide)
            Divider()
            ActionRow(Icons.Outlined.Description, "Open-source licences", null, onClick = onLicences)
        }
    }

    if (deleting) {
        ModalBottomSheet(
            onDismissRequest = {
                deleting = false
                viewModel.resetDelete() // don't leave the passphrase sitting in memory
            },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = Prism.Surface,
        ) {
            SensitiveWindow()
            DeleteVaultSheet(viewModel) {
                deleting = false
                viewModel.resetDelete()
            }
        }
    }

    if (changingPassphrase) {
        ModalBottomSheet(
            onDismissRequest = { changingPassphrase = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = Prism.Surface,
        ) {
            SensitiveWindow()
            ChangePassphraseSheet(viewModel) { changingPassphrase = false }
        }
    }
    if (settingUpDecoy) {
        ModalBottomSheet(
            onDismissRequest = { settingUpDecoy = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = Prism.Surface,
        ) {
            SensitiveWindow()
            DecoySheet(viewModel, pinAvailable = state.pinOn) { settingUpDecoy = false }
        }
    }
    if (confirmWipe) {
        AlertDialog(
            onDismissRequest = { confirmWipe = false },
            containerColor = Prism.Surface,
            title = { Text("Turn on wipe after 10 attempts?", style = PrismType.heading, color = Prism.Paper) },
            text = {
                SensitiveWindow()
                Text(
                    "After 10 wrong passphrases or PINs in a row, every file, key and setting is destroyed for good. Nobody, including you, can get it back. Only turn this on if you're sure you won't forget your passphrase, and keep an offline backup.",
                    style = PrismType.body,
                    color = Prism.Muted,
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    confirmWipe = false
                    viewModel.setWipeAfterTen(true)
                }) { Text("Turn on", color = Prism.Orange, style = PrismType.button) }
            },
            dismissButton = { TextButton(onClick = { confirmWipe = false }) { Text("Cancel", color = Prism.Paper, style = PrismType.button) } },
        )
    }
    if (confirmRemoveDecoy) {
        AlertDialog(
            onDismissRequest = { confirmRemoveDecoy = false },
            containerColor = Prism.Surface,
            title = {
                SensitiveWindow()
                Text("Delete the decoy vault?", style = PrismType.heading, color = Prism.Paper)
            },
            text = { Text("The decoy vault and everything in it are deleted. Your real vault is not touched.", style = PrismType.body, color = Prism.Muted) },
            confirmButton = {
                TextButton(onClick = {
                    confirmRemoveDecoy = false
                    viewModel.removeDecoy()
                }) { Text("Delete", color = Prism.Orange, style = PrismType.button) }
            },
            dismissButton = { TextButton(onClick = { confirmRemoveDecoy = false }) { Text("Keep", color = Prism.Paper, style = PrismType.button) } },
        )
    }
    if (settingPin) {
        ModalBottomSheet(
            onDismissRequest = { settingPin = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = Prism.Surface,
        ) {
            SensitiveWindow()
            PinSheet(onDone = { pin -> viewModel.setPin(pin) { settingPin = false } })
        }
    }
}

/** Deleting everything asks for the passphrase, so a borrowed unlocked phone can't do it. */
@Composable
private fun DeleteVaultSheet(viewModel: SecurityViewModel, onClose: () -> Unit) {
    val delete by viewModel.delete.collectAsStateWithLifecycle()
    LaunchedEffect(delete.done) { if (delete.done) onClose() }
    Column(
        Modifier.imePadding().verticalScroll(rememberScrollState()).padding(horizontal = 18.dp).padding(bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Text("Delete this vault", style = PrismType.heading, color = Prism.Paper)
        Text(
            "Every sealed file, the decoy vault and every key are destroyed. The files cannot be recovered afterwards by anyone, including you. Backups already on a drive are not touched.",
            style = PrismType.body,
            color = Prism.Muted,
        )
        SecretField("Your passphrase", delete.passphrase, viewModel::onDeletePassphrase, accent = if (delete.error != null) Prism.Orange else Prism.Line)
        delete.error?.let { Text(it, style = PrismType.body, color = Prism.Orange) }
        if (delete.busy) {
            SealingIndicator("Destroying the keys…")
        } else {
            PillButton(
                "Delete everything for good",
                onClick = viewModel::deleteVault,
                container = if (delete.passphrase.isNotEmpty()) Prism.Orange else Prism.SurfaceHigh,
                content = if (delete.passphrase.isNotEmpty()) Prism.Ink else Prism.Muted,
            )
        }
    }
}

@Composable
private fun ChangePassphraseSheet(viewModel: SecurityViewModel, onClose: () -> Unit) {
    val change by viewModel.change.collectAsStateWithLifecycle()
    LaunchedEffect(change.done) { if (change.done) onClose() }
    Column(Modifier.imePadding().verticalScroll(rememberScrollState()).padding(horizontal = 18.dp).padding(bottom = 28.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Text("Change passphrase", style = PrismType.heading, color = Prism.Paper)
        SecretField("Current passphrase", change.current, viewModel::onCurrent)
        SecretField("New passphrase", change.replacement, viewModel::onReplacement, accent = if (change.strength.score >= PassphraseStrength.MIN_SCORE) Prism.Mint else Prism.Line)
        Text("${change.strength.label} · ${change.strength.crackTime}", style = PrismType.label, color = Prism.Muted)
        SecretField("Repeat new passphrase", change.confirm, viewModel::onConfirm, accent = if (change.confirm.isNotEmpty() && change.confirm == change.replacement) Prism.Mint else Prism.Line, onImeAction = viewModel::submitChange)
        change.error?.let { Text(it, style = PrismType.body, color = Prism.Orange) }
        if (change.busy) SealingIndicator("Re-sealing your master key…")
        else PillButton(
            "Change passphrase",
            onClick = viewModel::submitChange,
            container = if (change.canSubmit) Prism.Sun else Prism.SurfaceHigh,
            content = if (change.canSubmit) Prism.Ink else Prism.Muted,
        )
    }
}

@Composable
private fun DecoySheet(viewModel: SecurityViewModel, pinAvailable: Boolean, onClose: () -> Unit) {
    val setup by viewModel.decoy.collectAsStateWithLifecycle()
    LaunchedEffect(setup.done) { if (setup.done) onClose() }
    Column(Modifier.imePadding().verticalScroll(rememberScrollState()).padding(horizontal = 18.dp).padding(bottom = 28.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Text("Set up a decoy vault", style = PrismType.heading, color = Prism.Paper)
        Text("Choose secrets that are different from your real ones. Afterwards, unlock with them and import harmless files so the decoy looks lived-in.", style = PrismType.body, color = Prism.Muted)
        SecretField("Decoy passphrase", setup.passphrase, viewModel::onDecoyPassphrase)
        SecretField("Repeat decoy passphrase", setup.confirm, viewModel::onDecoyConfirm, accent = if (setup.confirm.isNotEmpty() && setup.confirm == setup.passphrase) Prism.Mint else Prism.Line)
        if (pinAvailable) {
            SecretField(
                "Decoy PIN (optional)",
                setup.pin,
                viewModel::onDecoyPin,
                placeholder = "6 digits",
                keyboardType = androidx.compose.ui.text.input.KeyboardType.NumberPassword,
                accent = if (setup.pinValid) Prism.Line else Prism.Orange,
            )
            Text("Typed on the normal PIN pad, it opens the decoy instead of your vault.", style = PrismType.label, color = Prism.Muted)
        }
        setup.error?.let { Text(it, style = PrismType.body, color = Prism.Orange) }
        if (setup.busy) SealingIndicator("Creating the decoy vault…")
        else PillButton(
            "Create decoy vault",
            onClick = viewModel::createDecoy,
            container = if (setup.canSubmit) Prism.Mint else Prism.SurfaceHigh,
            content = if (setup.canSubmit) Prism.Ink else Prism.Muted,
        )
    }
}

/** Enter a new PIN twice. */
@Composable
private fun PinSheet(onDone: (String) -> Unit) {
    var first by remember { mutableStateOf("") }
    var second by remember { mutableStateOf("") }
    var mismatch by remember { mutableStateOf(false) }
    val confirming = first.length == 6
    val prompt: @Composable () -> Unit = {
        Text(if (confirming) "Repeat the new PIN" else "Choose a new 6-digit PIN", style = PrismType.heading, color = Prism.Paper)
        Spacer(Modifier.height(18.dp))
        PinDots(filled = if (confirming) second.length else first.length, error = mismatch)
        Spacer(Modifier.height(8.dp))
        Text(if (mismatch) "PINs didn't match. Start again." else " ", style = PrismType.body, color = Prism.Orange)
    }
    val pad: @Composable (Dp) -> Unit = { keyHeight ->
        PinPad(
            onDigit = { d ->
                mismatch = false
                if (!confirming) first += d
                else if (second.length < 6) {
                    second += d
                    if (second.length == 6) {
                        if (second == first) onDone(first) else {
                            mismatch = true
                            first = ""
                            second = ""
                        }
                    }
                }
            },
            onDelete = { if (confirming && second.isNotEmpty()) second = second.dropLast(1) else if (!confirming) first = first.dropLast(1) },
            keyHeight = keyHeight,
        )
    }
    BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal = 24.dp)) {
        if (maxWidth > maxHeight) {
            // Held sideways: the pad beside the words, or its last rows would be off the screen.
            Row(horizontalArrangement = Arrangement.spacedBy(24.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), horizontalAlignment = Alignment.CenterHorizontally) { prompt() }
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(bottom = 12.dp)) {
                    pad(((this@BoxWithConstraints.maxHeight - 48.dp) / 4).coerceIn(40.dp, PIN_KEY_HEIGHT))
                }
            }
        } else {
            Column(Modifier.verticalScroll(rememberScrollState()).padding(bottom = 28.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                prompt()
                Spacer(Modifier.height(12.dp))
                pad(PIN_KEY_HEIGHT)
            }
        }
    }
}

@Composable
private fun HealthCard(state: SecurityState, onDo: (SecurityState.NextStep) -> Unit) {
    val score = state.score
    val step = state.nextStep
    Column(Modifier.fillMaxWidth().prismBlock(Prism.Sun).padding(18.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(78.dp).semantics { contentDescription = "Vault health $score out of 100" }, contentAlignment = Alignment.Center) {
                Canvas(Modifier.fillMaxSize()) {
                    val stroke = 8.dp.toPx()
                    val inset = stroke / 2
                    drawArc(Prism.Ink.copy(alpha = 0.2f), 0f, 360f, false, Offset(inset, inset), Size(size.width - stroke, size.height - stroke), style = Stroke(stroke))
                    drawArc(Prism.Ink, -90f, 360f * score / 100, false, Offset(inset, inset), Size(size.width - stroke, size.height - stroke), style = Stroke(stroke, cap = StrokeCap.Round))
                }
                Text("$score", style = PrismType.heading, color = Prism.Ink)
            }
            Spacer(Modifier.width(16.dp))
            Column {
                Text(if (step == null) "Well protected" else "Do this next", style = PrismType.heading, color = Prism.Ink)
                Text(
                    when (step) {
                        SecurityState.NextStep.BACK_UP -> state.daysSinceBackup?.let { "Your last backup is $it days old." } ?: "This vault has never been backed up. If the phone is lost, so are its files."
                        SecurityState.NextStep.LOCK_SOONER -> "The vault stays open for a while after you leave the app."
                        SecurityState.NextStep.PANIC_LOCK -> "Panic lock is off. It locks when you lay the phone face-down."
                        SecurityState.NextStep.QUICK_UNLOCK -> "A PIN is quicker to type, and nobody watching sees your passphrase."
                        null -> "Nothing to do. No internet permission, keys in secure hardware."
                    },
                    style = PrismType.body,
                    color = Prism.Ink,
                )
            }
        }
        if (step != null) {
            PillButton(
                when (step) {
                    SecurityState.NextStep.BACK_UP -> "Back up now"
                    SecurityState.NextStep.LOCK_SOONER -> "Lock after 30 seconds"
                    SecurityState.NextStep.PANIC_LOCK -> "Turn on panic lock"
                    SecurityState.NextStep.QUICK_UNLOCK -> "Set up a PIN"
                },
                onClick = { onDo(step) },
                container = Prism.Ink,
                content = Prism.Paper,
            )
        }
    }
}

/** One thing that opens something else: its icon, what it is, and a line about it. */
@Composable
private fun ActionRow(icon: ImageVector, title: String, subtitle: String?, tint: Color = Prism.Paper, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onClick).padding(vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, tint = tint, modifier = Modifier.size(22.dp))
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = PrismType.body.copy(fontWeight = PrismType.button.fontWeight), color = tint)
            subtitle?.let { Text(it, style = PrismType.label, color = Prism.Muted) }
        }
        Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, null, tint = Prism.Muted)
    }
}

@Composable
private fun Section(title: String, content: @Composable () -> Unit) {
    Column(Modifier.fillMaxWidth().prismBlock(Prism.Surface, 24).padding(16.dp)) {
        Text(title, style = PrismType.heading, color = Prism.Paper, modifier = Modifier.semantics { heading() })
        Spacer(Modifier.height(6.dp))
        content()
    }
}

@Composable
private fun SwitchRow(title: String, subtitle: String, checked: Boolean, enabled: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().toggleable(value = checked, enabled = enabled, role = Role.Switch, onValueChange = onChange).padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f).padding(end = 12.dp)) {
            Text(title, style = PrismType.body.copy(fontWeight = PrismType.button.fontWeight), color = if (enabled) Prism.Paper else Prism.Muted)
            Text(subtitle, style = PrismType.label, color = Prism.Muted)
        }
        Switch(
            checked = checked,
            onCheckedChange = null,
            enabled = enabled,
            colors = SwitchDefaults.colors(checkedThumbColor = Prism.Ink, checkedTrackColor = Prism.Sun, uncheckedTrackColor = Prism.SurfaceHigh),
        )
    }
}

@Composable
private fun VolumeRow(viewModel: SecurityViewModel) {
    val saved by viewModel.volume.collectAsStateWithLifecycle()
    var dragging by remember { mutableStateOf<Float?>(null) }
    val level = dragging ?: saved
    val percent = com.shahaabapps.obscura.media.VolumeCurve.percent(level)
    Row(Modifier.fillMaxWidth().padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text("App volume", style = PrismType.body.copy(fontWeight = PrismType.button.fontWeight), color = Prism.Paper)
            Text(
                if (percent == 0) "Silent: videos and audio here make no sound" else "Of the phone's media volume. The app can't play louder than the phone.",
                style = PrismType.label,
                color = Prism.Muted,
            )
        }
        Text("$percent%", style = PrismType.body, color = Prism.Paper)
    }
    Slider(
        value = level,
        onValueChange = { dragging = it },
        onValueChangeFinished = {
            dragging?.let(viewModel::setVolume)
            dragging = null
        },
        steps = 19,
        colors = SliderDefaults.colors(thumbColor = Prism.Paper, activeTrackColor = Prism.Sun, inactiveTrackColor = Prism.SurfaceHigh),
        modifier = Modifier.semantics {
            contentDescription = "App volume"
            stateDescription = "$percent percent"
        },
    )
}

@Composable
private fun Divider() = Box(Modifier.fillMaxWidth().height(1.dp).background(Prism.Line))

@Composable
private fun AboutRow(label: String, value: String) {
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
        Text(label, style = PrismType.label, color = Prism.Muted, modifier = Modifier.width(110.dp))
        Text(value, style = PrismType.body, color = Prism.Paper)
    }
}
