package com.shahaabapps.obscura.ui.screens

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowForward
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Gif
import androidx.compose.material.icons.outlined.GraphicEq
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.shahaabapps.obscura.ui.components.RoundIconButton
import com.shahaabapps.obscura.ui.components.StatusChip
import com.shahaabapps.obscura.ui.components.prismBlock
import com.shahaabapps.obscura.ui.navigation.Routes
import com.shahaabapps.obscura.ui.theme.Prism
import com.shahaabapps.obscura.ui.theme.PrismType
import com.shahaabapps.obscura.vault.FileKind

/** The bento home screen, with live totals from the encrypted index. */
@Composable
fun HomeScreen(state: HomeUiState, onLock: () -> Unit, onOpen: (String) -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Prism.Ink)
            .safeDrawingPadding()
            .verticalScroll(rememberScrollState())
            .padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 120.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(horizontal = 4.dp)) {
            Text("Vault", style = PrismType.title.copy(fontSize = PrismType.hero.fontSize), color = Prism.Paper)
            Text(".", style = PrismType.title.copy(fontSize = PrismType.hero.fontSize), color = Prism.Sun)
            Spacer(Modifier.weight(1f))
            StatusChip("OFFLINE", dot = Prism.Mint)
            Spacer(Modifier.width(8.dp))
            RoundIconButton(Icons.Outlined.Lock, "Lock now", onLock, container = Prism.Paper, content = Prism.Ink)
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(52.dp)
                .clip(CircleShape)
                .background(Prism.Surface)
                .clickable(role = Role.Button, onClick = { onOpen(Routes.SEARCH) })
                .padding(horizontal = 18.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Outlined.Search, contentDescription = null, tint = Prism.Muted)
            Spacer(Modifier.width(10.dp))
            PrivateText(
                if (state.totalFiles > 0) "Search %,d sealed files".format(state.totalFiles) else "Search sealed files",
                style = PrismType.body,
                color = Prism.Muted,
            )
        }

        StorageCard(state)

        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            PhotosTile(Modifier.weight(1f).height(258.dp), summary(state.of(FileKind.PHOTO), "photos")) { onOpen(Routes.GALLERY) }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                ColorTile("Videos", summary(state.of(FileKind.VIDEO), "videos"), Icons.Outlined.PlayArrow, Prism.Pink, Modifier.height(124.dp)) { onOpen(Routes.VIDEOS) }
                ColorTile("Audio", summary(state.of(FileKind.AUDIO), "audio"), Icons.Outlined.GraphicEq, Prism.Mint, Modifier.height(124.dp)) { onOpen(Routes.AUDIO) }
            }
        }

        // GIFs are their own thing: only shown once there are some to look at.
        if (state.of(FileKind.GIF).count > 0) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 84.dp)
                    .prismBlock(Prism.Cobalt)
                    .clickable(role = Role.Button, onClick = { onOpen(Routes.GIFS) })
                    .padding(horizontal = 18.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.size(48.dp).prismBlock(Prism.Sun, 16), contentAlignment = Alignment.Center) {
                    Icon(Icons.Outlined.Gif, contentDescription = null, tint = Prism.Ink)
                }
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    Text("GIFs", style = PrismType.heading, color = Prism.Paper)
                    PrivateText(summary(state.of(FileKind.GIF), "GIFs").uppercase(), style = PrismType.label, color = Prism.Paper)
                }
                Icon(Icons.AutoMirrored.Outlined.ArrowForward, contentDescription = null, tint = Prism.Paper)
            }
        }

        // Always here, full or empty, so Home gives nothing away about which vault is open.
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 84.dp)
                .prismBlock(Prism.Surface)
                .clickable(role = Role.Button, onClick = { onOpen(Routes.BEST) })
                .padding(horizontal = 18.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.size(48.dp).prismBlock(Prism.Sun, 16), contentAlignment = Alignment.Center) {
                Icon(Icons.Outlined.AutoAwesome, contentDescription = null, tint = Prism.Ink)
            }
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text("Best of", style = PrismType.heading, color = Prism.Paper)
                Text("A MONTH OR A YEAR", style = PrismType.label, color = Prism.Muted)
            }
            Icon(Icons.AutoMirrored.Outlined.ArrowForward, contentDescription = null, tint = Prism.Paper)
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 84.dp)
                .prismBlock(Prism.Paper)
                .clickable(role = Role.Button, onClick = { onOpen(Routes.DOCS) })
                .padding(horizontal = 18.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.size(48.dp).prismBlock(Prism.Orange, 16), contentAlignment = Alignment.Center) {
                Icon(Icons.Outlined.Description, contentDescription = null, tint = Prism.Ink)
            }
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text("Documents", style = PrismType.heading, color = Prism.Ink)
                PrivateText(summary(state.documents(), "documents").uppercase(), style = PrismType.label, color = Prism.Ink)
            }
            Icon(Icons.AutoMirrored.Outlined.ArrowForward, contentDescription = null, tint = Prism.Ink)
        }
    }
}

/**
 * Home is open to every accessibility service (parental control apps), but its totals are only
 * for assistive tools: the real vault's and the decoy's differ, and a watching app could tell
 * from that that there are two.
 */
@Composable
private fun PrivateText(text: String, style: androidx.compose.ui.text.TextStyle, color: Color) {
    com.shahaabapps.obscura.ui.components.SensitiveRegion { Text(text, style = style, color = color) }
}

private fun summary(kind: KindSummary, noun: String): String =
    if (kind.count == 0) "No $noun yet" else "%,d · %s".format(kind.count, formatBytes(kind.bytes))

@Composable
private fun StorageCard(state: HomeUiState) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .prismBlock(Prism.Sun)
            .padding(horizontal = 20.dp, vertical = 18.dp),
    ) {
        Canvas(Modifier.size(120.dp).align(Alignment.TopEnd).padding(start = 20.dp)) {
            val stroke = androidx.compose.ui.graphics.drawscope.Stroke(2.dp.toPx())
            drawCircle(Prism.Ink, radius = size.minDimension / 2, style = stroke)
            drawCircle(Prism.Ink, radius = size.minDimension / 3, style = stroke)
            drawCircle(Prism.Ink, radius = size.minDimension / 6)
        }
        Column {
            Text("SEALED ON THIS PHONE", style = PrismType.label, color = Prism.Ink)
            Spacer(Modifier.height(8.dp))
            PrivateText(formatBytes(state.totalBytes), style = PrismType.stat, color = Prism.Ink)
            Spacer(Modifier.height(10.dp))
            Row(Modifier.fillMaxWidth().height(8.dp), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                val segments = listOf(
                    FileKind.PHOTO to Prism.Cobalt,
                    FileKind.GIF to Prism.Sun,
                    FileKind.VIDEO to Prism.Pink,
                    FileKind.AUDIO to Prism.Ink,
                    FileKind.DOCUMENT to Prism.Orange,
                ).filter { state.of(it.first).bytes > 0 }
                if (segments.isEmpty()) {
                    Box(Modifier.fillMaxWidth().height(8.dp).clip(CircleShape).background(Prism.Ink.copy(alpha = 0.18f)))
                } else {
                    segments.forEach { (kind, color) ->
                        Box(Modifier.weight(state.of(kind).bytes.toFloat()).height(8.dp).clip(CircleShape).background(color))
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
            PrivateText(
                if (state.totalFiles == 0) "Vault is empty · import files to begin" else "%,d files sealed".format(state.totalFiles),
                style = PrismType.body.copy(fontSize = PrismType.label.fontSize),
                color = Prism.Ink,
            )
        }
    }
}

@Composable
private fun PhotosTile(modifier: Modifier, subtitle: String, onClick: () -> Unit) {
    Box(
        modifier = modifier
            .prismBlock(Prism.Cobalt)
            .clickable(role = Role.Button, onClick = onClick),
    ) {
        Canvas(Modifier.fillMaxSize()) {
            val w = size.width
            val h = size.height
            drawCircle(Prism.Sun, radius = w * 0.22f, center = Offset(w * 0.69f, h * 0.24f))
            val hills = Path().apply {
                moveTo(0f, h * 0.66f)
                lineTo(w * 0.33f, h * 0.46f)
                lineTo(w * 0.58f, h * 0.58f)
                lineTo(w, h * 0.37f)
                lineTo(w, h)
                lineTo(0f, h)
                close()
            }
            drawPath(hills, Color(0xFF2440D6))
        }
        Column(Modifier.align(Alignment.BottomStart).padding(16.dp)) {
            Text("Photos", style = PrismType.heading.copy(fontSize = PrismType.title.fontSize), color = Prism.Paper)
            PrivateText(subtitle.uppercase(), style = PrismType.label, color = Prism.Paper)
        }
    }
}

@Composable
private fun ColorTile(
    title: String,
    subtitle: String,
    icon: ImageVector,
    color: Color,
    modifier: Modifier,
    onClick: () -> Unit,
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .prismBlock(color)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(16.dp),
        verticalArrangement = Arrangement.SpaceBetween,
    ) {
        Icon(icon, contentDescription = null, tint = Prism.Ink, modifier = Modifier.size(28.dp))
        Column {
            Text(title, style = PrismType.heading, color = Prism.Ink)
            PrivateText(subtitle.uppercase(), style = PrismType.label, color = Prism.Ink)
        }
    }
}
