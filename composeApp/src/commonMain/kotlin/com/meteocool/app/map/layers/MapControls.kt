package com.meteocool.app.map.layers

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.meteocool.app.map.MapStyle
import com.meteocool.app.resources.Res
import com.meteocool.app.resources.map_archive_open
import com.meteocool.app.resources.map_archive_open_description
import com.meteocool.app.resources.map_layers
import com.meteocool.app.resources.map_share
import com.meteocool.app.resources.map_share_title
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

/** The map's buttons, top right: layers, the archive (when it is known) and share. */
@Composable
fun MapButtons(
    onLayers: () -> Unit,
    onArchive: (() -> Unit)?,
    onShare: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp), horizontalAlignment = Alignment.End) {
        MapButton(Res.string.map_layers, onLayers)
        if (onArchive != null) MapButton(Res.string.map_archive_open, onArchive, Res.string.map_archive_open_description)
        MapButton(Res.string.map_share, onShare, Res.string.map_share_title)
    }
}

/** A button with a short [label]; [description], when given, is what a screen reader says instead. */
@Composable
private fun MapButton(label: StringResource, onClick: () -> Unit, description: StringResource? = null) {
    val spoken = description?.let { stringResource(it) }
    FilledTonalButton(
        onClick = onClick,
        modifier = if (spoken != null) Modifier.semantics { contentDescription = spoken } else Modifier,
    ) { Text(stringResource(label)) }
}

/** The radar product on show, top left; a tap opens the layers. */
@Composable
fun ProductChip(product: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Surface(
        onClick = onClick,
        modifier = modifier.widthIn(max = 220.dp),
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        shadowElevation = 2.dp,
    ) {
        Text(
            stringResource(productName(product)),
            style = MaterialTheme.typography.labelLarge,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
        )
    }
}

/** Who the map's data comes from, as the licences ask, in small print on the map. */
@Composable
fun Attribution(modifier: Modifier = Modifier) {
    // One line by default, the full credits on a tap.
    var open by remember { mutableStateOf(false) }
    Surface(
        onClick = { open = !open },
        modifier = modifier,
        color = Color.White.copy(alpha = 0.7f),
        shape = RoundedCornerShape(4.dp),
    ) {
        Text(
            MapStyle.ATTRIBUTION,
            style = MaterialTheme.typography.labelSmall.copy(fontSize = 9.sp, lineHeight = 11.sp),
            color = Color(0xFF1B1E23),
            maxLines = if (open) 6 else 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 4.dp, vertical = 1.dp),
        )
    }
}
