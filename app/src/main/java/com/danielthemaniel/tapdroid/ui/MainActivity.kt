package com.danielthemaniel.tapdroid.ui

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.material3.Surface
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import com.danielthemaniel.tapdroid.shell.Shell
import kotlinx.coroutines.flow.MutableStateFlow

sealed class Screen {
    data object Home : Screen()
    data class Editor(val macroId: String) : Screen()
    data object Settings : Screen()
    /** macroId null = global variables only */
    data class Variables(val macroId: String?) : Screen()
    /** [macroId] = editor to return to, or null for home. */
    data class Log(val macroId: String?) : Screen()
}

enum class HomeTab { MACROS, RUNNING }

object Nav {
    val screen = MutableStateFlow<Screen>(Screen.Home)
    /** Which page of the home screen is showing; kept when coming back from other screens. */
    val tab = MutableStateFlow(HomeTab.MACROS)
    /** The Macros page lists action blocks instead of macros. */
    val showBlocks = MutableStateFlow(false)
    fun go(s: Screen) { screen.value = s }

    /** Editor to return to from an editor (opening a block from a macro's step); absent = home. */
    private val editorParent = HashMap<String, String>()

    fun openEditor(id: String, from: String? = null) {
        if (from != null && from != id) editorParent[id] = from else editorParent.remove(id)
        go(Screen.Editor(id))
    }

    fun editorBack(id: String) {
        val p = editorParent.remove(id)
        if (p != null && com.danielthemaniel.tapdroid.model.MacroStore.get(p) != null) go(Screen.Editor(p)) else go(Screen.Home)
    }
}

/** Bumped on resume so permission cards recheck. */
val resumeTick = mutableIntStateOf(0)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            TapDroidTheme {
                Surface(color = MaterialTheme.colorScheme.background) {
                    androidx.compose.runtime.LaunchedEffect(Unit) {
                        if (com.danielthemaniel.tapdroid.model.Settings.value.autoUpdateCheck) {
                            com.danielthemaniel.tapdroid.update.UpdateChecker.check(applicationContext, force = false)
                        }
                    }
                    UpdateDialogHost()
                    val screen by Nav.screen.collectAsState()
                    when (val s = screen) {
                        is Screen.Home -> {
                            val tab by Nav.tab.collectAsState()
                            BackHandler(enabled = tab != HomeTab.MACROS) { Nav.tab.value = HomeTab.MACROS }
                            HomeScreen()
                        }
                        is Screen.Editor -> {
                            BackHandler { Nav.editorBack(s.macroId) }
                            EditorScreen(s.macroId)
                        }
                        is Screen.Variables -> {
                            BackHandler { Nav.go(if (s.macroId != null) Screen.Editor(s.macroId) else Screen.Home) }
                            VariablesScreen(s.macroId)
                        }
                        is Screen.Log -> {
                            val back = if (s.macroId != null) Screen.Editor(s.macroId) else Screen.Home
                            BackHandler { Nav.go(back) }
                            LogScreen(back)
                        }
                        is Screen.Settings -> {
                            BackHandler { Nav.go(Screen.Home) }
                            SettingsScreen()
                        }
                    }
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        Shell.refresh()
        resumeTick.intValue++
    }
}
