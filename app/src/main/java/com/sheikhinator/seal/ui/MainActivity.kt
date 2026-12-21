package com.sheikhinator.seal.ui

import android.graphics.Color as AColor
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.fragment.app.FragmentActivity
import com.sheikhinator.seal.SealApp
import com.sheikhinator.seal.data.ThemeMode

enum class Tab { COLLECTIONS, IMPORT, SETTINGS }

/** What to show in the viewer: a collection, its filter (0 all, 1 videos, 2 photos) and the item tapped. */
data class ViewerState(val colId: String, val filter: Int, val startId: String)

class Nav {
    var tab by mutableStateOf(Tab.COLLECTIONS)
    var openCol by mutableStateOf<String?>(null)
    var viewer by mutableStateOf<ViewerState?>(null)
    var colFilter by mutableStateOf(0)
}

class MainActivity : FragmentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val app = application as SealApp
        if (app.prefs.blockScreenshots) window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        enableEdgeToEdge()
        setContent {
            val prefs = app.prefs
            LaunchedEffect(prefs.blockScreenshots) {
                if (prefs.blockScreenshots) window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
                else window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
            }
            LaunchedEffect(prefs.theme) {
                val style = if (prefs.theme == ThemeMode.DARK) SystemBarStyle.dark(AColor.TRANSPARENT)
                else SystemBarStyle.light(AColor.TRANSPARENT, AColor.TRANSPARENT)
                enableEdgeToEdge(statusBarStyle = style, navigationBarStyle = style)
            }
            SealTheme(prefs.theme) {
                CompositionLocalProvider(LocalApp provides app) {
                    val nav = remember { Nav() }
                    Box(
                        Modifier
                            .fillMaxSize()
                            .background(LocalPal.current.bg)
                            .systemBarsPadding()
                            .imePadding()
                    ) {
                        if (app.locked) LockScreen(this@MainActivity) else AppRoot(nav, this@MainActivity)
                    }
                }
            }
        }
    }
}

@Composable
fun AppRoot(nav: Nav, act: FragmentActivity) {
    val app = LocalApp.current
    val importer = app.importer

    // The system's own "delete these originals?" prompt, after an import.
    val deleteLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { r ->
        app.holdLock = false
        if (r.resultCode == android.app.Activity.RESULT_OK) {
            importer.message = (importer.message ?: "") + " Originals removed."
        }
    }
    val pending = importer.pendingDelete
    LaunchedEffect(pending) {
        if (pending != null) {
            importer.pendingDelete = null
            app.holdLock = true
            deleteLauncher.launch(IntentSenderRequest.Builder(pending).build())
        }
    }

    BackHandler(nav.viewer == null && nav.openCol == null && nav.tab != Tab.COLLECTIONS) { nav.tab = Tab.COLLECTIONS }

    val v = nav.viewer
    if (v != null) {
        ViewerScreen(nav, v)
        return
    }
    Column(Modifier.fillMaxSize()) {
        Box(Modifier.weight(1f)) {
            when (nav.tab) {
                Tab.COLLECTIONS -> {
                    val c = nav.openCol
                    if (c != null) CollectionScreen(nav, c) else CollectionsScreen(nav)
                }
                Tab.IMPORT -> ImportScreen(nav)
                Tab.SETTINGS -> SettingsScreen(act)
            }
        }
        if (nav.openCol == null || nav.tab != Tab.COLLECTIONS) BottomBar(nav)
    }
}

@Composable
private fun BottomBar(nav: Nav) {
    val p = LocalPal.current
    Row(
        Modifier
            .fillMaxWidth()
            .background(p.bg)
            .padding(horizontal = 28.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        NavItem("Collections", Ic.Grid, nav.tab == Tab.COLLECTIONS) { nav.tab = Tab.COLLECTIONS; nav.openCol = null }
        Box(
            Modifier
                .size(56.dp)
                .clip(CircleShape)
                .background(p.accent)
                .clickable { nav.tab = Tab.IMPORT },
            contentAlignment = Alignment.Center,
        ) {
            Icon(Ic.Import, "Import", tint = p.onAccent, modifier = Modifier.size(24.dp))
        }
        NavItem("Settings", Ic.Settings, nav.tab == Tab.SETTINGS) { nav.tab = Tab.SETTINGS }
    }
}

@Composable
private fun NavItem(label: String, icon: ImageVector, on: Boolean, onClick: () -> Unit) {
    val p = LocalPal.current
    Column(
        Modifier
            .clip(androidx.compose.foundation.shape.RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(icon, null, tint = if (on) p.text else p.sub, modifier = Modifier.size(22.dp))
        Spacer(Modifier.height(3.dp))
        Text(label, fontSize = 12.sp, fontWeight = if (on) FontWeight.SemiBold else FontWeight.Medium, color = if (on) p.text else p.sub)
    }
}
