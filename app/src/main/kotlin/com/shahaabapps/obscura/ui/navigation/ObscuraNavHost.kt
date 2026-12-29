package com.shahaabapps.obscura.ui.navigation

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.navigation
import androidx.navigation.compose.rememberNavController
import com.shahaabapps.obscura.duplicates.DuplicatesScreen
import com.shahaabapps.obscura.media.AudioScreen
import com.shahaabapps.obscura.media.DocumentScreen
import com.shahaabapps.obscura.media.DocumentsScreen
import com.shahaabapps.obscura.media.VideoPlayerScreen
import com.shahaabapps.obscura.ui.backup.BackupScreen
import com.shahaabapps.obscura.ui.backup.RestoreScreen
import com.shahaabapps.obscura.ui.gallery.GalleryFilter
import com.shahaabapps.obscura.ui.gallery.GalleryScreen
import com.shahaabapps.obscura.ui.gallery.GalleryViewModel
import com.shahaabapps.obscura.ui.gallery.ReelScreen
import com.shahaabapps.obscura.ui.gallery.ViewerScreen
import com.shahaabapps.obscura.ui.importer.ImportScreen
import com.shahaabapps.obscura.ui.organize.AlbumScreen
import com.shahaabapps.obscura.ui.organize.AlbumsScreen
import com.shahaabapps.obscura.ui.organize.SearchScreen
import com.shahaabapps.obscura.ui.recovery.NewRecoveryKeyScreen
import com.shahaabapps.obscura.ui.screens.HomeScreen
import com.shahaabapps.obscura.ui.screens.HomeViewModel
import com.shahaabapps.obscura.ui.screens.WelcomeScreen
import com.shahaabapps.obscura.ui.security.LicencesScreen
import com.shahaabapps.obscura.ui.security.SecurityScreen
import com.shahaabapps.obscura.ui.setup.BiometricSetupScreen
import com.shahaabapps.obscura.ui.setup.PassphraseSetupScreen
import com.shahaabapps.obscura.ui.setup.PinSetupScreen
import com.shahaabapps.obscura.ui.setup.RecoveryKeyScreen
import com.shahaabapps.obscura.ui.setup.SetupViewModel
import com.shahaabapps.obscura.ui.theme.Prism
import com.shahaabapps.obscura.ui.unlock.PassphraseUnlockScreen
import com.shahaabapps.obscura.ui.unlock.RecoveryUnlockScreen
import com.shahaabapps.obscura.ui.unlock.UnlockScreen
import com.shahaabapps.obscura.vault.FileKind
import com.shahaabapps.obscura.vault.VaultFile
import com.shahaabapps.obscura.vault.VaultSession
import com.shahaabapps.obscura.vault.VaultState

object Routes {
    const val WELCOME = "welcome"
    const val SETUP = "setup"
    const val SETUP_PASSPHRASE = "setup/passphrase"
    const val SETUP_RECOVERY = "setup/recovery"
    const val SETUP_PIN = "setup/pin"
    const val SETUP_BIOMETRIC = "setup/biometric"
    const val RESTORE = "restore"
    const val UNLOCK = "unlock"
    const val UNLOCK_PASSPHRASE = "unlock/passphrase"
    const val UNLOCK_RECOVERY = "unlock/recovery"
    const val HOME = "home"
    const val GALLERY = "gallery"
    const val VIEWER = "viewer"
    const val SIMILAR = "similar"
    const val REEL = "reel"
    const val VIDEO = "video"
    const val DOCUMENT = "document"
    const val ALBUM = "album"
    const val DUPLICATES = "duplicates"
    const val BEST = "best"
    const val SPLIT = "split"
    const val VIDEOS = "videos"
    const val GIFS = "gifs"
    const val AUDIO = "audio"
    const val DOCS = "docs"
    const val SEARCH = "search"
    const val IMPORT = "import"
    const val ALBUMS = "albums"
    const val SECURITY = "security"
    const val BACKUP = "backup"
    const val LICENCES = "licences"
    const val EXPORT_ALL = "export-all"
    const val GUIDE = "guide"
    const val RECOVERY_KEY = "security/recovery"

    /** Destinations that show the floating bottom bar. */
    val tabs = setOf(HOME, SEARCH, IMPORT, ALBUMS, SECURITY)

    /**
     * Screens every accessibility service may read, so parental control apps work: the lock
     * screen (its PIN pad and secret fields stay closed to all but assistive tools) and Home,
     * which shows totals but no file names. Everywhere else only assistive tools may read.
     */
    val openToAccessibility = setOf(UNLOCK, UNLOCK_PASSPHRASE, UNLOCK_RECOVERY, HOME)

    /** Destinations reachable while the vault is locked. */
    val lockedSafe = setOf(WELCOME, SETUP_PASSPHRASE, RESTORE, UNLOCK, UNLOCK_PASSPHRASE, UNLOCK_RECOVERY)
}

@Composable
fun ObscuraNavHost(
    session: VaultSession,
    navController: NavHostController = rememberNavController(),
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val undo = remember(context) {
        dagger.hilt.android.EntryPointAccessors.fromApplication(
            context.applicationContext, com.shahaabapps.obscura.vault.VaultEntryPoint::class.java,
        ).shredUndo()
    }
    val vaultState by session.state.collectAsStateWithLifecycle()
    // The lock screen is up over a vault that background work still holds open.
    val covered by session.covered.collectAsStateWithLifecycle()
    val backStack by navController.currentBackStackEntryAsState()
    val current = backStack?.destination?.route

    val start = remember {
        when (session.state.value) {
            VaultState.NoVault -> Routes.WELCOME
            VaultState.Locked -> Routes.UNLOCK
            is VaultState.Unlocked -> if (session.covered.value) Routes.UNLOCK else Routes.HOME
        }
    }

    // Open only once navigation confirms nothing but the lock screen or Home is showing. During
    // a slide from Home into the gallery both are visible, and on the first frame after a
    // rotation the screen being restored (perhaps the gallery) isn't reported yet: closed in both.
    val visible by navController.visibleEntries.collectAsStateWithLifecycle()
    val window = androidx.compose.ui.platform.LocalView.current.rootView
    val openBefore = remember { booleanArrayOf(false) }
    // The Undo bar says how many files were shredded, and is over Home too: closed while it shows.
    val shredding by undo.pending.collectAsStateWithLifecycle()
    val undoShowing = shredding != null
    // Read here, not only in the effect, so that a change in what is showing runs it again.
    val collected = visible
    androidx.compose.runtime.SideEffect {
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            // The live list as well as the collected one, which can lag a frame behind NavHost.
            val live = navController.visibleEntries.value
            val showing = (live + collected).filter { it.destination !is androidx.navigation.NavGraph }
            val open = live.isNotEmpty() && showing.isNotEmpty() && !undoShowing &&
                showing.all { it.destination.route in Routes.openToAccessibility }
            val wasOpen = openBefore[0]
            openBefore[0] = open
            window.setAccessibilityDataSensitive(
                if (open) android.view.View.ACCESSIBILITY_DATA_SENSITIVE_NO else android.view.View.ACCESSIBILITY_DATA_SENSITIVE_YES,
            )
            // Opening sends nothing by itself: say the window changed, so a parental control app
            // sees Obscura (just launched, or back on Home from the gallery) without waiting for a tap.
            if (open && !wasOpen) {
                window.post { window.sendAccessibilityEvent(android.view.accessibility.AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) }
            }
        }
    }

    // The screen the user is actually on, with any id filled in, kept up to date so that
    // locking has something to come back to.
    val here = backStack?.let { entry ->
        entry.destination.route?.let { route ->
            // Every argument filled in: the id, and which list it was opened among, if any.
            val filled = Regex("\\{(\\w+)\\}").replace(route) { m -> entry.arguments?.getString(m.groupValues[1]).orEmpty() }
            filled.removeSuffix("?in=")
        }
    }
    LaunchedEffect(here, vaultState, covered) {
        if (covered) return@LaunchedEffect
        (vaultState as? VaultState.Unlocked)?.let { open ->
            LastPlace.remember(here, open.vault.isDecoy)
        }
    }

    // Whenever the vault locks (auto-lock, screen off, lock button), drop every screen that
    // showed vault content and return to the lock screen. Nothing of the vault may sit behind
    // the lock screen, so where the user was is held separately rather than on the back stack.
    // Keyed on the entry, not only its route: Home left and shown again between two frames has the
    // same route, and would otherwise stay up over a locked vault.
    LaunchedEffect(vaultState, backStack?.id, covered) {
        val showsLock = vaultState is VaultState.Locked || (vaultState is VaultState.Unlocked && covered)
        if (showsLock && current != null && current !in Routes.lockedSafe) {
            navController.forgetTabs()
            navController.navigate(Routes.UNLOCK) { popUpTo(0) { inclusive = true } }
        }
        // Wipe-after-10 destroyed the vault: start over from the welcome screen.
        if (vaultState is VaultState.NoVault && current != null && current != Routes.WELCOME && !current.startsWith("setup") && current != Routes.RESTORE) {
            LastPlace.forget()
            Lineup.clear()
            navController.forgetTabs()
            navController.navigate(Routes.WELCOME) { popUpTo(0) { inclusive = true } }
        }
    }

    Box(Modifier.fillMaxSize().background(Prism.Ink)) {
        NavHost(navController = navController, startDestination = start) {
            composable(Routes.WELCOME) {
                WelcomeScreen(
                    onCreate = { navController.navigate(Routes.SETUP) },
                    onRestore = { navController.navigate(Routes.RESTORE) },
                )
            }
            setupGraph(navController)
            unlockScreens(navController, isOpen = { session.openVault != null && !session.covered.value }) { session.openVault?.isDecoy == true }
            composable(Routes.HOME) {
                val home: HomeViewModel = hiltViewModel()
                val gallery: GalleryViewModel = hiltViewModel()
                val state by home.state.collectAsStateWithLifecycle()
                HomeScreen(
                    state = state,
                    onLock = undo::lockNow,
                    onOpen = { route ->
                        // The Photos tile opens the whole gallery, whatever filter was used last.
                        if (route == Routes.GALLERY) gallery.update { it.copy(filter = GalleryFilter.ALL) }
                        navController.navigate(route)
                    },
                )
            }
            composable(Routes.RESTORE) {
                RestoreScreen(
                    onBack = { navController.popBackStack() },
                    onRestored = { navController.navigate(Routes.UNLOCK) { popUpTo(0) { inclusive = true } } },
                )
            }
            composable(Routes.BACKUP) { BackupScreen(onBack = { navController.popBackStack() }) }
            composable(Routes.GALLERY) {
                GalleryScreen(
                    viewModel = hiltViewModel(),
                    onBack = { navController.popBackStack() },
                    onOpen = { id -> navController.navigate("${Routes.VIEWER}/$id") },
                    onPlay = { id -> navController.navigate("${Routes.VIDEO}/$id") },
                    onReel = { id -> navController.navigate("${Routes.REEL}/$id") },
                    onImport = { navController.navigateToTab(Routes.IMPORT) },
                    onDuplicates = { navController.navigate(Routes.DUPLICATES) },
                    onBest = { period -> navController.navigate("${Routes.BEST}?period=${period.key}") },
                    onSplit = { ids -> navController.navigate(Routes.SPLIT + Lineup.query(Lineup.put(ids))) },
                )
            }
            composable("${Routes.SPLIT}?in={in}", arguments = listOf(lineupArgument())) { entry ->
                com.shahaabapps.obscura.media.SplitScreen(
                    ids = heldLineup(entry).orEmpty(),
                    onBack = { if (navController.currentBackStackEntry?.id == entry.id) navController.popBackStack() },
                )
            }
            composable(
                "${Routes.BEST}?period={period}",
                arguments = listOf(androidx.navigation.navArgument("period") { defaultValue = "" }),
            ) {
                val gallery: GalleryViewModel = hiltViewModel()
                com.shahaabapps.obscura.ui.organize.BestOfScreen(
                    onBack = { navController.popBackStack() },
                    onOpen = { file, among -> navController.openFile(file, gallery, among) },
                    onSplit = { ids -> navController.navigate(Routes.SPLIT + Lineup.query(Lineup.put(ids))) },
                )
            }
            composable(Routes.DUPLICATES) { DuplicatesScreen(onBack = { navController.popBackStack() }) }
            composable("${Routes.VIEWER}/{id}?in={in}", arguments = listOf(lineupArgument())) { entry ->
                val within = heldLineup(entry)
                ViewerScreen(
                    viewModel = hiltViewModel(),
                    startId = entry.arguments?.getString("id").orEmpty(),
                    within = within,
                    // Only from the viewer itself: when the vault locks its photos vanish, and a
                    // late "nothing left, go back" must not pop the lock screen that replaced it.
                    onBack = { if (navController.currentBackStackEntry?.id == entry.id) navController.popBackStack() },
                    onReel = { id -> navController.navigate("${Routes.REEL}/$id") },
                    // A video in the same list plays among that list's videos.
                    // Under a fresh key: the one this viewer came in with may have been let go.
                    onPlay = { id -> navController.navigate("${Routes.VIDEO}/$id" + Lineup.query(within?.let(Lineup::put))) },
                    onSimilar = { id -> navController.navigate("${Routes.SIMILAR}/$id") },
                )
            }
            composable("${Routes.VIDEO}/{id}?in={in}", arguments = listOf(lineupArgument())) { entry ->
                val within = heldLineup(entry)
                VideoPlayerScreen(
                    hiltViewModel(),
                    entry.arguments?.getString("id").orEmpty(),
                    within = within,
                    onBack = { if (navController.currentBackStackEntry?.id == entry.id) navController.popBackStack() },
                    onSimilar = { id -> navController.navigate("${Routes.SIMILAR}/$id") },
                )
            }
            composable("${Routes.SIMILAR}/{id}") {
                val gallery: GalleryViewModel = hiltViewModel()
                com.shahaabapps.obscura.similar.SimilarScreen(
                    onBack = { navController.popBackStack() },
                    onOpen = { file, among -> navController.openFile(file, gallery, among) },
                )
            }
            composable(Routes.AUDIO) {
                AudioScreen(hiltViewModel(), onBack = { navController.popBackStack() }, onImport = { navController.navigateToTab(Routes.IMPORT) })
            }
            composable(Routes.DOCS) {
                DocumentsScreen(
                    hiltViewModel(),
                    onBack = { navController.popBackStack() },
                    onOpen = { id -> navController.navigate("${Routes.DOCUMENT}/$id") },
                    onImport = { navController.navigateToTab(Routes.IMPORT) },
                )
            }
            composable("${Routes.DOCUMENT}/{id}") { entry ->
                // Only from this screen itself: when the vault locks its file vanishes, and a late
                // "nothing here, go back" must not pop the lock screen that replaced it.
                DocumentScreen(hiltViewModel(), entry.arguments?.getString("id").orEmpty(), onBack = { if (navController.currentBackStackEntry?.id == entry.id) navController.popBackStack() })
            }
            composable("${Routes.REEL}/{id}") { entry ->
                ReelScreen(
                    viewModel = hiltViewModel(),
                    startId = entry.arguments?.getString("id").orEmpty(),
                    // Guarded like the viewer: emptied by a lock, it must not pop the lock screen.
                    onClose = { if (navController.currentBackStackEntry?.id == entry.id) navController.popBackStack() },
                )
            }
            composable(Routes.VIDEOS) {
                // Opens the gallery filtered to videos.
                val gallery: GalleryViewModel = hiltViewModel()
                LaunchedEffect(Unit) {
                    gallery.update { it.copy(filter = GalleryFilter.VIDEOS) }
                    navController.navigate(Routes.GALLERY) { popUpTo(Routes.VIDEOS) { inclusive = true } }
                }
            }
            composable(Routes.GIFS) {
                val gallery: GalleryViewModel = hiltViewModel()
                LaunchedEffect(Unit) {
                    gallery.update { it.copy(filter = GalleryFilter.GIFS) }
                    navController.navigate(Routes.GALLERY) { popUpTo(Routes.GIFS) { inclusive = true } }
                }
            }
            composable(Routes.SEARCH) {
                val gallery: GalleryViewModel = hiltViewModel()
                SearchScreen(
                    onOpen = { file, among -> navController.openFile(file, gallery, among) },
                    onSplit = { ids -> navController.navigate(Routes.SPLIT + Lineup.query(Lineup.put(ids))) },
                )
            }
            composable(Routes.ALBUMS) {
                AlbumsScreen(onOpenAlbum = { id -> navController.navigate("${Routes.ALBUM}/$id") })
            }
            composable("${Routes.ALBUM}/{id}") { entry ->
                val gallery: GalleryViewModel = hiltViewModel()
                AlbumScreen(
                    id = entry.arguments?.getString("id").orEmpty(),
                    onBack = { navController.popBackStack() },
                    onOpenFile = { file, among -> navController.openFile(file, gallery, among) },
                    onSplit = { ids -> navController.navigate(Routes.SPLIT + Lineup.query(Lineup.put(ids))) },
                )
            }
            composable(Routes.SECURITY) {
                SecurityScreen(
                    onBackup = { navController.navigate(Routes.BACKUP) },
                    onLicences = { navController.navigate(Routes.LICENCES) },
                    onExportAll = { navController.navigate(Routes.EXPORT_ALL) },
                    onGuide = { navController.navigate(Routes.GUIDE) },
                    onRecoveryKey = { navController.navigate(Routes.RECOVERY_KEY) },
                )
            }
            composable(Routes.RECOVERY_KEY) { NewRecoveryKeyScreen(onBack = { navController.popBackStack() }) }
            composable(Routes.LICENCES) { LicencesScreen(onBack = { navController.popBackStack() }) }
            composable(Routes.GUIDE) {
                com.shahaabapps.obscura.ui.guide.GuideScreen(onBack = { navController.popBackStack() })
            }
            composable(Routes.EXPORT_ALL) {
                com.shahaabapps.obscura.ui.export.ExportAllScreen(onBack = { navController.popBackStack() })
            }
            composable(Routes.IMPORT) { ImportScreen() }
        }

        if (current in Routes.tabs) {
            PrismBottomBar(
                current = current,
                onSelect = { navController.navigateToTab(it) },
                modifier = Modifier.align(Alignment.BottomCenter),
            )
        }
        // Over every vault screen, since a shred often closes the one it was asked for on. It
        // names no file, only how many.
        if (vaultState is VaultState.Unlocked && !covered && current != null && current !in Routes.lockedSafe) {
            shredding?.let { pending ->
                com.shahaabapps.obscura.ui.components.UndoBar(
                    pending = pending,
                    onUndo = { undo.undo(pending.id) },
                    // At the top: the bottom belongs to the tab bar, the select bar and the player.
                    modifier = Modifier.align(Alignment.TopCenter),
                )
            }
        }
    }
}

private fun NavGraphBuilder.setupGraph(navController: NavHostController) {
    navigation(startDestination = Routes.SETUP_PASSPHRASE, route = Routes.SETUP) {
        composable(Routes.SETUP_PASSPHRASE) { entry ->
            PassphraseSetupScreen(
                viewModel = setupViewModel(navController, entry),
                onBack = { navController.popBackStack() },
                onCreated = {
                    navController.navigate(Routes.SETUP_RECOVERY) { popUpTo(Routes.SETUP_PASSPHRASE) { inclusive = true } }
                },
            )
        }
        composable(Routes.SETUP_RECOVERY) { entry ->
            RecoveryKeyScreen(setupViewModel(navController, entry)) { navController.navigate(Routes.SETUP_PIN) }
        }
        composable(Routes.SETUP_PIN) { entry ->
            PinSetupScreen(setupViewModel(navController, entry)) { navController.navigate(Routes.SETUP_BIOMETRIC) }
        }
        composable(Routes.SETUP_BIOMETRIC) { entry ->
            BiometricSetupScreen(setupViewModel(navController, entry)) {
                navController.navigate(Routes.HOME) { popUpTo(0) { inclusive = true } }
            }
        }
    }
}

@Composable
private fun setupViewModel(navController: NavHostController, entry: NavBackStackEntry): SetupViewModel {
    val parent = remember(entry) { navController.getBackStackEntry(Routes.SETUP) }
    return hiltViewModel(parent)
}

private fun NavGraphBuilder.unlockScreens(navController: NavHostController, isOpen: () -> Boolean, isDecoy: () -> Boolean) {
    /**
     * Back to where the user was when the vault locked, with home underneath so Back behaves.
     * Anywhere that no longer exists — a file since shredded, say — simply shows home.
     */
    val toHome: () -> Unit = {
        if (isOpen()) {
            navController.navigate(Routes.HOME) { popUpTo(0) { inclusive = true } }
            LastPlace.take(isDecoy())?.let { place ->
                runCatching { navController.navigate(place) }
            }
        } else {
            // Locked again before this ran: a fresh lock screen, never an empty Home.
            navController.navigate(Routes.UNLOCK) { popUpTo(0) { inclusive = true } }
        }
    }
    composable(Routes.UNLOCK) {
        UnlockScreen(
            onUnlocked = toHome,
            onUsePassphrase = { navController.navigate(Routes.UNLOCK_PASSPHRASE) },
            onUseRecovery = { navController.navigate(Routes.UNLOCK_RECOVERY) },
        )
    }
    composable(Routes.UNLOCK_PASSPHRASE) {
        PassphraseUnlockScreen(
            onUnlocked = toHome,
            onBack = { navController.popBackStack() },
            onUseRecovery = { navController.navigate(Routes.UNLOCK_RECOVERY) },
        )
    }
    composable(Routes.UNLOCK_RECOVERY) {
        RecoveryUnlockScreen(onUnlocked = toHome, onBack = { navController.popBackStack() })
    }
}

/**
 * Opens a file in the right screen for its type (from search results, Find similar or an album).
 * Given [among], the list it was opened from, swiping moves through just that list, in its order.
 */
private fun NavHostController.openFile(file: VaultFile, gallery: GalleryViewModel, among: List<VaultFile>? = null) {
    val key = among?.let { list -> Lineup.put(list.map { it.id }) }
    when (file.kind) {
        FileKind.PHOTO, FileKind.GIF -> {
            // The viewer finds its files in the gallery list, so make sure it isn't filtered away.
            gallery.update { it.copy(filter = GalleryFilter.ALL) }
            navigate("${Routes.VIEWER}/${file.id}" + Lineup.query(key))
        }
        FileKind.VIDEO -> navigate("${Routes.VIDEO}/${file.id}" + Lineup.query(key))
        FileKind.AUDIO -> navigate(Routes.AUDIO)
        FileKind.DOCUMENT, FileKind.OTHER -> navigate("${Routes.DOCUMENT}/${file.id}")
    }
}

/**
 * Holds a screen's list for as long as the screen is on the back stack, turning of the phone
 * included, in memory only. Never in saved state: an album of thousands of files would not fit
 * in what Android carries across a stop, and the app would be killed on leaving it.
 */
class LineupHolder : androidx.lifecycle.ViewModel() {
    var resolved = false
    var ids: List<String>? = null
}

@Composable
private fun heldLineup(entry: NavBackStackEntry): List<String>? {
    val holder: LineupHolder = androidx.lifecycle.viewmodel.compose.viewModel(entry)
    if (!holder.resolved) {
        holder.ids = Lineup.get(entry.arguments?.getString("in"))
        holder.resolved = true
    }
    return holder.ids
}

/** The optional key of the list a file was opened among; see [Lineup]. */
private fun lineupArgument() = androidx.navigation.navArgument("in") {
    type = androidx.navigation.NavType.StringType
    nullable = true
    defaultValue = null
}

/**
 * Drops every tab put aside by [navigateToTab], with all its screens remember. Popping what is on
 * show leaves them, and the next vault opened may be the decoy.
 */
private fun NavHostController.forgetTabs() = graph.forEach { clearBackStack(it.id) }

/** Switches tabs without stacking duplicates, keeping Home as the root. */
private fun NavHostController.navigateToTab(route: String) {
    navigate(route) {
        popUpTo(Routes.HOME) { saveState = true }
        launchSingleTop = true
        restoreState = true
    }
}
