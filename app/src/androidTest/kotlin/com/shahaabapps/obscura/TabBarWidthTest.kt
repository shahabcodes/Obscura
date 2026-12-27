package com.shahaabapps.obscura

import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.isSelected
import androidx.compose.ui.test.isSelectable
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.width
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.shahaabapps.obscura.ui.navigation.PrismBottomBar
import com.shahaabapps.obscura.ui.navigation.Routes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Every tab stays big enough to tap on narrow screens, and the name shows only where it fits whole. */
@RunWith(AndroidJUnit4::class)
class TabBarWidthTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun everyTabFitsAtEveryWidth() {
        var width by mutableStateOf(411)
        var at by mutableStateOf(Routes.HOME)
        compose.setContent { PrismBottomBar(at, {}, Modifier.requiredWidth(width.dp)) }
        for (w in listOf(411, 384, 360, 336, 320, 299)) {
            for (route in listOf(Routes.HOME, Routes.IMPORT, Routes.ALBUMS, Routes.SECURITY)) {
                compose.runOnIdle {
                    width = w
                    at = route
                }
                compose.waitForIdle()
                val tabs = compose.onAllNodes(isSelectable())
                val bounds = (0 until tabs.fetchSemanticsNodes().size).map { tabs[it].getBoundsInRoot() }.sortedBy { it.left }
                assertEquals(5, bounds.size)
                val smallest = bounds.minOf { it.width }
                assertTrue("$w $route: smallest tab is $smallest", smallest >= if (w >= 320) 47.5.dp else 44.dp)
                bounds.zipWithNext { a, b -> assertTrue("$w $route: tabs overlap", b.left >= a.right - 0.5.dp) }
                assertTrue("$w $route: past the edge", bounds.last().right - bounds.first().left <= (w - 44).dp + 0.5.dp)
                val active = compose.onNode(isSelected()).getBoundsInRoot().width
                if (w >= 360) assertTrue("$w $route: named ($active)", active > 80.dp) else assertTrue("$w $route: icon only ($active)", active <= 54.5.dp)
            }
        }
    }
}
