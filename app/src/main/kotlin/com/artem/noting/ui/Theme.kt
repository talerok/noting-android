package com.artem.noting.ui

import androidx.activity.compose.LocalActivity
import android.content.res.Configuration
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import com.artem.noting.R

enum class ThemeMode(val title: Int, val icon: Int) {
    System(R.string.system, R.drawable.ic_system),
    Light(R.string.light, R.drawable.ic_sun),
    Dark(R.string.dark, R.drawable.ic_moon),
}

@Composable
fun NotingTheme(mode: ThemeMode, content: @Composable () -> Unit) {
    val activity = checkNotNull(LocalActivity.current)
    val dark = mode == ThemeMode.Dark || mode == ThemeMode.System && isSystemInDarkTheme()
    SideEffect {
        WindowCompat.getInsetsController(activity.window, activity.window.decorView).apply {
            isAppearanceLightStatusBars = !dark
            isAppearanceLightNavigationBars = !dark
        }
    }
    val scheme = remember(dark, activity) {
        val configuration = Configuration(activity.resources.configuration)
        val night = if (dark) Configuration.UI_MODE_NIGHT_YES else Configuration.UI_MODE_NIGHT_NO
        configuration.uiMode = (configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or night
        val context = activity.createConfigurationContext(configuration)
        fun color(id: Int) = Color(context.getColor(id))
        (if (dark) darkColorScheme() else lightColorScheme()).copy(
            primary = color(R.color.primary),
            onPrimary = color(R.color.on_primary),
            primaryContainer = color(R.color.pinned),
            onPrimaryContainer = color(R.color.on_pinned),
            tertiaryContainer = color(R.color.fold),
            background = color(R.color.paper),
            onBackground = color(R.color.ink),
            surface = color(R.color.surface),
            surfaceContainer = color(R.color.field),
            surfaceContainerHigh = color(R.color.surface),
            onSurface = color(R.color.ink),
            onSurfaceVariant = color(R.color.secondary),
            outlineVariant = color(R.color.outline),
        )
    }
    MaterialTheme(colorScheme = scheme, content = content)
}

internal val colors @Composable get() = MaterialTheme.colorScheme

@Composable
internal fun Action(icon: Int, label: Int, tint: Color = colors.onSurface, click: () -> Unit) {
    IconButton(onClick = click, modifier = Modifier.size(48.dp)) {
        Icon(painterResource(icon), stringResource(label), tint = tint)
    }
}
