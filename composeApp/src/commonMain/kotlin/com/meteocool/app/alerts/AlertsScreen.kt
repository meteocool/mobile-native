package com.meteocool.app.alerts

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
import com.meteocool.app.resources.alerts_empty
import com.meteocool.app.resources.alerts_title
import org.jetbrains.compose.resources.stringResource

/** The Alerts tab. A placeholder until the alerts feature lands. */
@Composable
fun AlertsScreen(modifier: Modifier = Modifier) {
    Column(modifier.fillMaxSize().padding(24.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(stringResource(Res.string.alerts_title), style = MaterialTheme.typography.headlineMedium)
        Text(stringResource(Res.string.alerts_empty), color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
