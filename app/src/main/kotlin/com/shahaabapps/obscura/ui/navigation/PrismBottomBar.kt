package com.shahaabapps.obscura.ui.navigation

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Dashboard
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.min
import com.shahaabapps.obscura.ui.theme.Prism
import com.shahaabapps.obscura.ui.theme.PrismType

private data class Tab(val route: String, val label: String, val icon: ImageVector, val short: String = label)

private val tabs = listOf(
    Tab(Routes.HOME, "Home", Icons.Outlined.Dashboard),
    Tab(Routes.SEARCH, "Search", Icons.Outlined.Search),
    Tab(Routes.IMPORT, "Import files", Icons.Outlined.Add, "Import"),
    Tab(Routes.ALBUMS, "Albums", Icons.Outlined.Folder),
    Tab(Routes.SECURITY, "Settings", Icons.Outlined.Tune),
)

/** The floating paper-white pill from the Prism prototype; the active tab is a black pill with its name in it. */
@Composable
fun PrismBottomBar(current: String?, onSelect: (String) -> Unit, modifier: Modifier = Modifier) {
    // Fixed, whatever the phone's text size: the bar has no room to grow.
    val density = LocalDensity.current
    val size = with(density) { 14.dp.toSp() }
    val name = PrismType.button.copy(fontSize = size, lineHeight = size)
    val measurer = rememberTextMeasurer()
    val named = remember(density, name) {
        with(density) { tabs.maxOf { measurer.measure(it.short, name, softWrap = false, maxLines = 1).size.width }.toDp() } +
            ICON + NAME_GAP + SIDES * 2
    }
    BoxWithConstraints(
        modifier = modifier
            .navigationBarsPadding()
            .padding(start = 16.dp, end = 16.dp, bottom = 16.dp)
            .fillMaxWidth()
            .height(72.dp)
            .shadow(16.dp, CircleShape)
            .clip(CircleShape)
            .background(Prism.Paper)
            .padding(horizontal = 6.dp),
    ) {
        // The name shows only where the longest one leaves every other tab big enough to tap.
        // On anything narrower the tabs are icons, and share the width evenly if they have to.
        val showName = maxWidth >= named + SMALLEST * (tabs.size - 1)
        val slot = min(WIDEST, if (showName) (maxWidth - named) / (tabs.size - 1) else maxWidth / tabs.size)
        Row(
            Modifier.fillMaxSize().selectableGroup(),
            horizontalArrangement = Arrangement.SpaceAround,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            tabs.forEach { tab ->
                val selected = tab.route == current
                Row(
                    modifier = Modifier
                        .height(54.dp)
                        .widthIn(min = slot)
                        .animateContentSize()
                        .clip(CircleShape)
                        .background(if (selected) Prism.Ink else Color.Transparent)
                        .selectable(selected = selected, role = Role.Tab, onClick = { onSelect(tab.route) })
                        .padding(horizontal = if (selected && showName) SIDES else 0.dp),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        tab.icon,
                        contentDescription = tab.label,
                        tint = if (selected) Prism.Sun else Prism.Ink,
                        modifier = Modifier.size(ICON),
                    )
                    // The icon already says it to a screen reader.
                    if (selected && showName) {
                        Text(
                            tab.short,
                            style = name,
                            color = Prism.Paper,
                            maxLines = 1,
                            softWrap = false,
                            modifier = Modifier.padding(start = NAME_GAP).clearAndSetSemantics { },
                        )
                    }
                }
            }
        }
    }
}

private val ICON = 24.dp
private val NAME_GAP = 8.dp
private val SIDES = 14.dp
private val WIDEST = 54.dp

/** Android's smallest comfortable touch target. */
private val SMALLEST = 48.dp
