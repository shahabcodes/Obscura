package com.shahaabapps.obscura.media

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.GridView
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.shahaabapps.obscura.ui.components.RoundIconButton
import com.shahaabapps.obscura.ui.theme.Prism
import com.shahaabapps.obscura.ui.theme.PrismType
import com.shahaabapps.obscura.ui.components.prismBlock
import com.shahaabapps.obscura.vault.VaultFile

/**
 * Picking photos and videos for split view on screens that have no selection of their own, like
 * an album, Favourites or search results. Hold one to start; tap others to add or remove them.
 */
@Stable
class SplitPick(initial: List<String> = emptyList()) {
    var ids: List<String> by mutableStateOf(initial)
        private set

    val picking: Boolean get() = ids.isNotEmpty()

    /** Adds or removes [file]; refuses a fifth, and anything split view can't show. */
    fun toggle(file: VaultFile) {
        ids = when {
            file.id in ids -> ids - file.id
            !SplitLogic.canShow(listOf(file.kind, file.kind)) || ids.size >= SplitLogic.MAX_ITEMS -> ids
            else -> ids + file.id
        }
    }

    fun clear() { ids = emptyList() }

    /** The picked files still on screen, in the order the screen shows them. */
    fun picked(among: List<VaultFile>): List<VaultFile> = among.filter { it.id in ids }

    companion object {
        fun canPick(file: VaultFile) = SplitLogic.canShow(listOf(file.kind, file.kind))

        val Saver = listSaver<SplitPick, String>(save = { it.ids }, restore = { SplitPick(it) })
    }
}

@Composable
fun rememberSplitPick(): SplitPick = rememberSaveable(saver = SplitPick.Saver) { SplitPick() }

/** Tap opens [file], or while picking adds or removes it; holding starts picking. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun Modifier.pickForSplit(file: VaultFile, pick: SplitPick, onOpen: () -> Unit): Modifier {
    val haptics = LocalHapticFeedback.current
    val pickable = SplitPick.canPick(file)
    return combinedClickable(
        role = Role.Button,
        onLongClickLabel = if (pickable) "Select for split view" else null,
        onLongClick = if (pickable) {
            {
                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                pick.toggle(file)
            }
        } else null,
        onClick = { if (pick.picking) pick.toggle(file) else onOpen() },
    )
}

/** What's picked and the Split button. Back stops picking. */
@Composable
fun SplitPickBar(pick: SplitPick, among: List<VaultFile>, onSplit: (List<String>) -> Unit, modifier: Modifier = Modifier) {
    BackHandler(enabled = pick.picking) { pick.clear() }
    if (!pick.picking) return
    val picked = pick.picked(among)
    val ready = SplitLogic.canShow(picked.map { it.kind })
    Row(
        modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp).prismBlock(Prism.Paper, 30).padding(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RoundIconButton(Icons.Outlined.Close, "Stop selecting", { pick.clear() }, content = Prism.Ink)
        Spacer(Modifier.width(8.dp))
        Column(Modifier.weight(1f)) {
            Text("${picked.size} selected", style = PrismType.body.copy(fontWeight = PrismType.button.fontWeight), color = Prism.Ink)
            Text(
                when {
                    picked.size < SplitLogic.MIN_ITEMS -> "Tap one more to watch them together"
                    picked.size >= SplitLogic.MAX_ITEMS -> "Split view shows up to four"
                    else -> "Tap more, up to four"
                },
                style = PrismType.label,
                color = Prism.Ink.copy(alpha = 0.7f),
            )
        }
        Row(
            Modifier.clip(CircleShape).background(if (ready) Prism.Ink else Prism.Ink.copy(alpha = 0.25f))
                .clickable(enabled = ready, role = Role.Button) {
                    val ids = picked.map { it.id }
                    pick.clear()
                    onSplit(ids)
                }
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Icon(Icons.Outlined.GridView, contentDescription = null, tint = Prism.Paper)
            Text("Split", style = PrismType.button, color = Prism.Paper)
        }
    }
}
