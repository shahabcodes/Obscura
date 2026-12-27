package com.shahaabapps.obscura.ui.components

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.shahaabapps.obscura.ui.theme.Prism
import com.shahaabapps.obscura.ui.theme.PrismType
import com.shahaabapps.obscura.vault.ShredUndo

/** Shown for as long as the last shred can be taken back. Narrow, so Back beside it stays in reach. */
@Composable
fun UndoBar(pending: ShredUndo.Pending, onUndo: () -> Unit, modifier: Modifier = Modifier) {
    Row(
        modifier.safeDrawingPadding().padding(horizontal = 12.dp, vertical = 8.dp)
            .prismBlock(Prism.Mint, 24).padding(start = 18.dp, end = 6.dp, top = 4.dp, bottom = 4.dp)
            .semantics { liveRegion = LiveRegionMode.Polite },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            if (pending.count == 1) "1 file shredded" else "%,d files shredded".format(pending.count),
            style = PrismType.body.copy(fontWeight = PrismType.button.fontWeight),
            color = Prism.Ink,
            modifier = Modifier.weight(1f, fill = false),
        )
        TextButton(onClick = onUndo) { Text("Undo", style = PrismType.button, color = Prism.Ink, maxLines = 1, softWrap = false) }
    }
}
