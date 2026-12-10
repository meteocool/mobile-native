package com.meteocool.app.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.meteocool.app.resources.Res
import com.meteocool.app.resources.settings_empty
import com.meteocool.app.resources.settings_title
import org.jetbrains.compose.resources.stringResource

/** The Settings tab. A placeholder until the settings feature lands. */
@Composable
fun SettingsScreen(modifier: Modifier = Modifier) {
    Column(modifier.fillMaxSize().padding(24.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(stringResource(Res.string.settings_title), style = MaterialTheme.typography.headlineMedium)
        Text(stringResource(Res.string.settings_empty), color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
