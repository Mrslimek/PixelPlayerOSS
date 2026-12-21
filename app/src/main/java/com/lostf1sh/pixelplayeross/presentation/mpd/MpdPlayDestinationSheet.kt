package com.lostf1sh.pixelplayeross.presentation.mpd

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Devices
import androidx.compose.material.icons.rounded.PhoneAndroid
import androidx.compose.material.icons.rounded.Speaker
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SheetState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.lostf1sh.pixelplayeross.R
import com.lostf1sh.pixelplayeross.data.mpd.model.MpdPlayDestination
import com.lostf1sh.pixelplayeross.ui.theme.RoundedSans

/**
 * Lets the user pick where MPD audio is heard: this phone's stream, the
 * server's speakers, or both. Selection applies immediately (server outputs
 * are switched over on the MPD server).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun MpdPlayDestinationSheet(
    destination: MpdPlayDestination,
    onSelectDestination: (MpdPlayDestination) -> Unit,
    onDismiss: () -> Unit,
    sheetState: SheetState
) {
    val colorScheme = MaterialTheme.colorScheme
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        dragHandle = {
            BottomSheetDefaults.DragHandle(
                color = colorScheme.onSurfaceVariant.copy(alpha = 0.4f)
            )
        },
        containerColor = colorScheme.surfaceContainerHigh,
        tonalElevation = 8.dp
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp, vertical = 16.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_mpd),
                    contentDescription = null,
                    tint = androidx.compose.ui.graphics.Color.Unspecified,
                    modifier = Modifier.size(28.dp)
                )
                Text(
                    text = stringResource(R.string.auth_mpd_destination_title),
                    style = MaterialTheme.typography.headlineMedium,
                    fontFamily = RoundedSans,
                    fontWeight = FontWeight.Bold,
                    color = colorScheme.onSurface,
                    modifier = Modifier.semantics { heading() }
                )
            }

            MpdDestinationOptions(
                destination = destination,
                onSelectDestination = onSelectDestination
            )

            Text(
                text = stringResource(R.string.auth_mpd_destination_hint),
                style = MaterialTheme.typography.bodySmall,
                color = colorScheme.onSurfaceVariant,
                fontFamily = RoundedSans
            )

            Spacer(modifier = Modifier.height(12.dp))
        }
    }
}

@Composable
private fun MpdDestinationOptions(
    destination: MpdPlayDestination,
    onSelectDestination: (MpdPlayDestination) -> Unit
) {
    val colors = MaterialTheme.colorScheme
    val options = listOf(
        Triple(
            MpdPlayDestination.PHONE,
            Icons.Rounded.PhoneAndroid,
            stringResource(R.string.auth_mpd_destination_phone)
        ),
        Triple(
            MpdPlayDestination.BOTH,
            Icons.Rounded.Devices,
            stringResource(R.string.auth_mpd_destination_both)
        ),
        Triple(
            MpdPlayDestination.SERVER,
            Icons.Rounded.Speaker,
            stringResource(R.string.auth_mpd_destination_server)
        )
    )

    Column(
        modifier = Modifier.clip(RoundedCornerShape(24.dp)),
        verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        options.forEach { (option, icon, label) ->
            val isActive = option == destination
            val containerColor by animateColorAsState(
                targetValue = if (isActive) colors.secondaryContainer else colors.surfaceContainer,
                label = "mpdDestinationRowContainer"
            )
            val contentColor = if (isActive) colors.onSecondaryContainer else colors.onSurface
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(6.dp))
                    .background(containerColor)
                    .selectable(
                        selected = isActive,
                        role = Role.RadioButton,
                        onClick = { onSelectDestination(option) }
                    )
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = if (isActive) colors.onSecondaryContainer else colors.primary
                )
                Text(
                    text = label,
                    style = MaterialTheme.typography.bodyLarge.copy(
                        fontWeight = if (isActive) FontWeight.SemiBold else FontWeight.Normal
                    ),
                    color = contentColor,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                if (isActive) {
                    Icon(
                        imageVector = Icons.Rounded.Check,
                        contentDescription = stringResource(R.string.presentation_batch_g_cd_selected),
                        tint = contentColor,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
        }
    }
}
