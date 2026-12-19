package com.artem.noting

import android.content.Intent
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.runtime.*
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.artem.noting.ui.*

class MainActivity : ComponentActivity() {
    private val app get() = application as NotingApp
    private val model by viewModels<NotebookModel> {
        viewModelFactory { initializer { NotebookModel(app.notes, app.cipher, app.sync, app.scope) } }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (savedInstanceState == null) handle(intent)
        setContent {
            val mode by app.theme.collectAsStateWithLifecycle()
            val page by model.page.collectAsStateWithLifecycle()
            val secure = (page as? Page.Editor)?.original?.locked == true
            SideEffect {
                if (secure) window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
                else window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
            }
            NotingTheme(mode) {
                Notebook(page, model, mode, app::selectTheme)
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handle(intent)
    }

    private fun handle(intent: Intent) {
        when (intent.action) {
            NEW -> model.newNote()
            SEARCH -> model.home(search = true)
            OPEN -> intent.data?.lastPathSegment?.let(model::open)
            HOME -> model.home()
        }
    }

    override fun onStart() {
        super.onStart()
        model.sync.schedule()
    }

    override fun onStop() {
        if (!isChangingConfigurations) model.onBackground()
        super.onStop()
    }

    companion object {
        const val NEW = "com.artem.noting.NEW"
        const val SEARCH = "com.artem.noting.SEARCH"
        const val OPEN = "com.artem.noting.OPEN"
        const val HOME = "com.artem.noting.HOME"
    }
}
