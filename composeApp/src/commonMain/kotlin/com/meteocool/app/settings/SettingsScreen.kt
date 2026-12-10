package com.meteocool.app.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.backhandler.BackHandler
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.meteocool.app.alerts.AlertsSettings
import com.meteocool.app.map.MapSettings
import com.meteocool.app.resources.Res
import com.meteocool.app.resources.ic_settings_back
import com.meteocool.app.resources.ic_settings_chevron
import com.meteocool.app.resources.rain_monitor
import com.meteocool.app.resources.settings_about
import com.meteocool.app.resources.settings_about_meteocool
import com.meteocool.app.resources.settings_alerts
import com.meteocool.app.resources.settings_alerts_summary
import com.meteocool.app.resources.settings_back
import com.meteocool.app.resources.settings_backend
import com.meteocool.app.resources.settings_backend_experimental
import com.meteocool.app.resources.settings_backend_production
import com.meteocool.app.resources.settings_backend_restart
import com.meteocool.app.resources.settings_backend_summary
import com.meteocool.app.resources.settings_cancel
import com.meteocool.app.resources.settings_experimental
import com.meteocool.app.resources.settings_feedback
import com.meteocool.app.resources.settings_general
import com.meteocool.app.resources.settings_github
import com.meteocool.app.resources.settings_licence_app
import com.meteocool.app.resources.settings_licences
import com.meteocool.app.resources.settings_licences_footer
import com.meteocool.app.resources.settings_map
import com.meteocool.app.resources.settings_palette
import com.meteocool.app.resources.settings_palette_classic
import com.meteocool.app.resources.settings_palette_homeyer
import com.meteocool.app.resources.settings_palette_lang
import com.meteocool.app.resources.settings_palette_nws
import com.meteocool.app.resources.settings_palette_pyart_stepseq
import com.meteocool.app.resources.settings_privacy
import com.meteocool.app.resources.settings_rotate
import com.meteocool.app.resources.settings_rotate_summary
import com.meteocool.app.resources.settings_sources
import com.meteocool.app.resources.settings_sources_footer
import com.meteocool.app.resources.settings_theme
import com.meteocool.app.resources.settings_theme_dark
import com.meteocool.app.resources.settings_theme_light
import com.meteocool.app.resources.settings_theme_system
import com.meteocool.app.resources.settings_title
import com.meteocool.app.resources.settings_units
import com.meteocool.app.resources.settings_units_imperial
import com.meteocool.app.resources.settings_units_metric
import com.meteocool.app.resources.settings_version
import com.meteocool.app.resources.weather_tools
import com.meteocool.app.weather.RainStatus
import com.meteocool.shared.api.Backend
import com.meteocool.shared.api.BackendEnvironment
import com.meteocool.shared.settings.AppSettings
import com.meteocool.shared.settings.GeneralSettings
import com.meteocool.shared.settings.SettingKey
import com.meteocool.shared.settings.ThemeMode
import com.meteocool.shared.settings.UnitSystem
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.koinInject

private enum class Page { MAIN, ALERTS, RAIN_STATUS, SOURCES, LICENCES }

private val THEMES = mapOf(
    ThemeMode.SYSTEM to Res.string.settings_theme_system,
    ThemeMode.LIGHT to Res.string.settings_theme_light,
    ThemeMode.DARK to Res.string.settings_theme_dark,
)

private val UNITS = mapOf(
    UnitSystem.METRIC to Res.string.settings_units_metric,
    UnitSystem.IMPERIAL to Res.string.settings_units_imperial,
)

private val PALETTES = mapOf(
    "classic" to Res.string.settings_palette_classic,
    "nws" to Res.string.settings_palette_nws,
    "pyart_stepseq" to Res.string.settings_palette_pyart_stepseq,
    "homeyer" to Res.string.settings_palette_homeyer,
    "lang" to Res.string.settings_palette_lang,
).filterKeys { it in MapSettings.RADAR_PALETTES }

/** The Settings tab: general, map and alert options, and the about pages. */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun SettingsScreen(modifier: Modifier = Modifier, settings: AppSettings = koinInject()) {
    var page by rememberSaveable { mutableStateOf(Page.MAIN) }
    BackHandler(enabled = page != Page.MAIN) { page = Page.MAIN }
    val back = { page = Page.MAIN }
    Column(modifier.fillMaxSize()) {
        when (page) {
            Page.MAIN -> MainPage(settings) { page = it }
            Page.ALERTS -> AlertsSettings(onBack = back)
            Page.RAIN_STATUS -> SettingsSubPage(Res.string.rain_monitor, back) { RainStatus() }
            Page.SOURCES -> SettingsSubPage(Res.string.settings_sources, back) { SourcesList() }
            Page.LICENCES -> SettingsSubPage(Res.string.settings_licences, back) { LicencesList() }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun MainPage(settings: AppSettings, open: (Page) -> Unit) {
    val uri = LocalUriHandler.current
    val rotate by settings.observe(MapSettings.ROTATE).collectAsState()
    Column {
        TopAppBar(
            title = { Text(stringResource(Res.string.settings_title)) },
            windowInsets = WindowInsets(0),
        )
        LazyColumn(Modifier.fillMaxSize()) {
            section(Res.string.settings_general)
            item { ChoiceRow(Res.string.settings_theme, settings, GeneralSettings.THEME, THEMES) }
            item { ChoiceRow(Res.string.settings_units, settings, GeneralSettings.UNITS, UNITS) }

            section(Res.string.settings_map)
            item { ChoiceRow(Res.string.settings_palette, settings, MapSettings.RADAR_PALETTE, PALETTES) }
            item {
                ListItem(
                    headlineContent = { Text(stringResource(Res.string.settings_rotate)) },
                    supportingContent = { Text(stringResource(Res.string.settings_rotate_summary)) },
                    trailingContent = { Switch(checked = rotate, onCheckedChange = null, colors = switchColours()) },
                    modifier = Modifier.clickable(role = Role.Switch) { settings[MapSettings.ROTATE] = !rotate },
                )
            }

            section(Res.string.settings_alerts)
            item {
                LinkRow(Res.string.settings_alerts, stringResource(Res.string.settings_alerts_summary), chevron = true) {
                    open(Page.ALERTS)
                }
            }

            section(Res.string.weather_tools)
            item { LinkRow(Res.string.rain_monitor, chevron = true) { open(Page.RAIN_STATUS) } }

            section(Res.string.settings_experimental)
            item { ChoiceRow(Res.string.settings_backend, settings, Backend.SETTING, BACKENDS) }
            item { BackendNote(settings) }

            section(Res.string.settings_about)
            item { LinkRow(Res.string.settings_sources, chevron = true) { open(Page.SOURCES) } }
            item { LinkRow(Res.string.settings_licences, chevron = true) { open(Page.LICENCES) } }
            item { LinkRow(Res.string.settings_github, GITHUB_URL.removePrefix("https://")) { uri.openUri(GITHUB_URL) } }
            item { LinkRow(Res.string.settings_feedback, FEEDBACK_URL.removePrefix("mailto:")) { uri.openUri(FEEDBACK_URL) } }
            item { LinkRow(Res.string.settings_about_meteocool, ABOUT_URL.removePrefix("https://")) { uri.openUri(ABOUT_URL) } }
            item { LinkRow(Res.string.settings_privacy) { uri.openUri(PRIVACY_URL) } }
            item {
                Text(
                    stringResource(Res.string.settings_version, appVersion()),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 20.dp),
                )
            }
        }
    }
}

/** A sub-page with a back arrow; also used by features that hang their settings off this tab. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsSubPage(title: StringResource, onBack: () -> Unit, content: @Composable () -> Unit) {
    Column(Modifier.fillMaxSize()) {
        TopAppBar(
            title = { Text(stringResource(title)) },
            navigationIcon = {
                IconButton(onClick = onBack) {
                    Icon(painterResource(Res.drawable.ic_settings_back), stringResource(Res.string.settings_back))
                }
            },
            windowInsets = WindowInsets(0),
        )
        content()
    }
}

@Composable
private fun SourcesList() {
    val uri = LocalUriHandler.current
    LazyColumn(Modifier.fillMaxSize()) {
        items(DATA_SOURCES) { source ->
            ListItem(
                headlineContent = { Text(source.name) },
                supportingContent = { Text(stringResource(source.detail)) },
                modifier = Modifier.clickable { uri.openUri(source.url) },
            )
        }
        footer(Res.string.settings_sources_footer)
    }
}

@Composable
private fun LicencesList() {
    val uri = LocalUriHandler.current
    LazyColumn(Modifier.fillMaxSize()) {
        item {
            ListItem(
                headlineContent = { Text(stringResource(Res.string.settings_licence_app)) },
                supportingContent = { Text("GNU Affero General Public License 3.0") },
                modifier = Modifier.clickable { uri.openUri(APP_LICENCE_URL) },
            )
        }
        items(LICENCES) { licence ->
            ListItem(
                headlineContent = { Text(licence.name) },
                supportingContent = { Text(licence.licence) },
                modifier = Modifier.clickable { uri.openUri(licence.url) },
            )
        }
        footer(Res.string.settings_licences_footer)
    }
}

private fun LazyListScope.section(title: StringResource) {
    item {
        Text(
            stringResource(title),
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 20.dp, bottom = 4.dp),
        )
    }
}

/** What the backend choice does, and that it waits for a restart while it differs from the running one. */
@Composable
private fun BackendNote(settings: AppSettings) {
    val chosen by settings.observe(Backend.SETTING).collectAsState()
    Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
        Text(
            stringResource(Res.string.settings_backend_summary),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (chosen != Backend.current) {
            Text(
                stringResource(Res.string.settings_backend_restart),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier.padding(top = 4.dp),
            )
        }
    }
}

private fun LazyListScope.footer(text: StringResource) {
    item {
        HorizontalDivider()
        Text(
            stringResource(text),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(16.dp),
        )
    }
}

@Composable
private fun LinkRow(title: StringResource, summary: String? = null, chevron: Boolean = false, onClick: () -> Unit) {
    ListItem(
        headlineContent = { Text(stringResource(title)) },
        supportingContent = summary?.let { { Text(it) } },
        trailingContent = if (chevron) {
            { Icon(painterResource(Res.drawable.ic_settings_chevron), null) }
        } else {
            null
        },
        modifier = Modifier.clickable(onClick = onClick),
    )
}

/** A row showing the current choice; tapping it opens a single-choice dialog. */
@Composable
private fun <T> ChoiceRow(title: StringResource, settings: AppSettings, key: SettingKey<T>, options: Map<T, StringResource>) {
    val current by settings.observe(key).collectAsState()
    var open by rememberSaveable { mutableStateOf(false) }
    ListItem(
        headlineContent = { Text(stringResource(title)) },
        supportingContent = { options[current]?.let { Text(stringResource(it)) } },
        modifier = Modifier.clickable { open = true },
    )
    if (!open) return
    AlertDialog(
        onDismissRequest = { open = false },
        title = { Text(stringResource(title)) },
        text = {
            Column {
                options.forEach { (value, label) ->
                    Row(
                        Modifier.fillMaxWidth()
                            .selectable(selected = value == current, role = Role.RadioButton) {
                                settings[key] = value
                                open = false
                            }
                            .padding(vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(selected = value == current, onClick = null)
                        Text(stringResource(label), Modifier.padding(start = 16.dp))
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = { open = false }) { Text(stringResource(Res.string.settings_cancel)) } },
    )
}

/**
 * The theme's `outline` is the light divider grey, the same as the switch track, which
 * made the unchecked thumb invisible in the light theme. Draw it in the secondary text
 * colour instead, on both themes.
 */
@Composable
private fun switchColours() = SwitchDefaults.colors(
    uncheckedThumbColor = MaterialTheme.colorScheme.onSurfaceVariant,
    uncheckedBorderColor = MaterialTheme.colorScheme.onSurfaceVariant,
    uncheckedTrackColor = MaterialTheme.colorScheme.surfaceVariant,
)

private val BACKENDS = mapOf(
    BackendEnvironment.PRODUCTION to Res.string.settings_backend_production,
    BackendEnvironment.EXPERIMENTAL to Res.string.settings_backend_experimental,
)
