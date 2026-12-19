package com.artem.noting.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.artem.noting.R

@Composable
fun Notebook(page: Page, model: NotebookModel, theme: ThemeMode, select: (ThemeMode) -> Unit) {
    val query = model.query.text
    BackHandler(enabled = page != Page.Library || query.isNotEmpty()) {
        if (page == Page.Library) model.query.clearText() else model.home()
    }
    Surface(Modifier.fillMaxSize(), color = colors.background) {
        Box(
            Modifier.fillMaxSize().safeDrawingPadding(),
            contentAlignment = Alignment.TopCenter,
        ) {
            Box(Modifier.widthIn(max = 760.dp).fillMaxSize()) {
                when (page) {
                    Page.Library -> LibraryScreen(model)
                    Page.Settings -> SettingsScreen(theme, select, model.sync) { model.home() }
                    is Page.Editor -> key(page.original.id) { EditorScreen(page, model) }
                }
            }
        }
    }
}

@Composable
internal fun Illustration(icon: Int, title: String, hint: Int) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.size(112.dp), contentAlignment = Alignment.Center) {
            Surface(Modifier.fillMaxSize(), shape = CircleShape, color = colors.primaryContainer) {}
            if (icon == R.drawable.brand) {
                androidx.compose.foundation.Image(painterResource(icon), null, Modifier.size(58.dp))
            } else Icon(painterResource(icon), null, Modifier.size(46.dp), tint = colors.primary)
            Text("✦", Modifier.align(Alignment.TopEnd), color = colors.primary, fontSize = 25.sp)
            Text("✦", Modifier.align(Alignment.BottomStart), color = colors.primary, fontSize = 18.sp)
        }
        Spacer(Modifier.height(20.dp))
        Text(title, fontSize = 26.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
        Spacer(Modifier.height(8.dp))
        Text(
            stringResource(hint), Modifier.widthIn(max = 290.dp), color = colors.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
    }
}
