package com.lostf1sh.pixelplayeross.presentation.mpd.dashboard

import android.content.Intent
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.RadioButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLocale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.lostf1sh.pixelplayeross.R
import com.lostf1sh.pixelplayeross.data.mpd.MpdRepository
import com.lostf1sh.pixelplayeross.data.mpd.model.MpdPlayDestination
import com.lostf1sh.pixelplayeross.presentation.viewmodel.PlayerViewModel
import com.lostf1sh.pixelplayeross.presentation.mpd.auth.MpdLoginActivity
import com.lostf1sh.pixelplayeross.ui.theme.RoundedSans
import racra.compose.smooth_corner_rect_library.AbsoluteSmoothCornerShape
import java.text.DateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MpdDashboardScreen(
    onBack: () -> Unit,
    playerViewModel: PlayerViewModel,
    viewModel: MpdDashboardViewModel = hiltViewModel()
) {
    val playlists by viewModel.playlists.collectAsStateWithLifecycle()
    val isSyncing by viewModel.isSyncing.collectAsStateWithLifecycle()
    val syncProgress by viewModel.syncProgress.collectAsStateWithLifecycle()
    val syncMessage by viewModel.syncMessage.collectAsStateWithLifecycle()
    val selectedSongs by viewModel.selectedPlaylistSongs.collectAsStateWithLifecycle()
    val selectedName by viewModel.selectedPlaylistName.collectAsStateWithLifecycle()
    val isLoggedIn by viewModel.isLoggedIn.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val playDestination by viewModel.playDestination.collectAsStateWithLifecycle()
    val nowPlayingSong by viewModel.nowPlayingSong.collectAsStateWithLifecycle()
    val nowPlayingStatus by viewModel.nowPlayingStatus.collectAsStateWithLifecycle()
    val locale = LocalLocale.current.platformLocale

    LaunchedEffect(isLoggedIn) {
        if (!isLoggedIn) onBack()
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = stringResource(R.string.auth_mpd_title),
                        fontFamily = RoundedSans,
                        fontWeight = FontWeight.SemiBold
                    )
                },
                navigationIcon = {
                    FilledIconButton(
                        modifier = Modifier.padding(start = 6.dp),
                        onClick = onBack,
                        colors = IconButtonDefaults.filledIconButtonColors(
                            containerColor = MaterialTheme.colorScheme.surfaceContainerLowest,
                            contentColor = MaterialTheme.colorScheme.onSurface
                        )
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                            contentDescription = stringResource(R.string.auth_cd_back)
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surfaceContainerHigh
                )
            )
        }
    ) { paddingValues ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(paddingValues)
                .padding(horizontal = 20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item {
                Card(
                    shape = AbsoluteSmoothCornerShape(20.dp, 60),
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh
                    ),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Text(
                            text = "${viewModel.serverHost ?: ""}:${viewModel.serverPort}",
                            style = MaterialTheme.typography.titleMedium,
                            fontFamily = RoundedSans,
                            fontWeight = FontWeight.Bold
                        )
                        viewModel.streamUrl?.let { streamUrl ->
                            Text(
                                text = streamUrl,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                fontFamily = RoundedSans
                            )
                        }
                        if (viewModel.lastSyncTime > 0L) {
                            Text(
                                text = stringResource(
                                    R.string.dash_last_synced_format,
                                    DateFormat.getDateTimeInstance(
                                        DateFormat.MEDIUM, DateFormat.SHORT, locale
                                    ).format(Date(viewModel.lastSyncTime))
                                ),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                fontFamily = RoundedSans
                            )
                        }
                        if (isSyncing) {
                            LinearProgressIndicator(
                                progress = { syncProgress ?: 0f },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(top = 12.dp)
                            )
                            syncMessage?.let { message ->
                                Text(
                                    text = message,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    fontFamily = RoundedSans,
                                    modifier = Modifier.padding(top = 6.dp)
                                )
                            }
                        }
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 12.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Button(
                                onClick = { viewModel.syncAllPlaylistsAndSongs() },
                                enabled = !isSyncing,
                                shape = AbsoluteSmoothCornerShape(14.dp, 60)
                            ) {
                                Text(
                                    stringResource(R.string.dash_action_sync),
                                    fontFamily = RoundedSans
                                )
                            }
                            TextButton(
                                onClick = { viewModel.logout() },
                                enabled = !isSyncing
                            ) {
                                Text(
                                    stringResource(R.string.dash_action_disconnect),
                                    fontFamily = RoundedSans
                                )
                            }
                            TextButton(
                                onClick = {
                                    context.startActivity(
                                        Intent(context, MpdLoginActivity::class.java)
                                    )
                                },
                                enabled = !isSyncing
                            ) {
                                Text(
                                    stringResource(R.string.auth_mpd_edit_connection),
                                    fontFamily = RoundedSans
                                )
                            }
                        }

                        Spacer(Modifier.height(16.dp))
                        HorizontalDivider()
                        Text(
                            text = stringResource(R.string.auth_mpd_destination_title),
                            style = MaterialTheme.typography.titleSmall,
                            fontFamily = RoundedSans,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(top = 12.dp)
                        )
                        MpdPlayDestinationOption(
                            label = stringResource(R.string.auth_mpd_destination_phone),
                            selected = playDestination == MpdPlayDestination.PHONE,
                            onClick = { playerViewModel.setMpdPlayDestination(MpdPlayDestination.PHONE) }
                        )
                        MpdPlayDestinationOption(
                            label = stringResource(R.string.auth_mpd_destination_both),
                            selected = playDestination == MpdPlayDestination.BOTH,
                            onClick = { playerViewModel.setMpdPlayDestination(MpdPlayDestination.BOTH) }
                        )
                        MpdPlayDestinationOption(
                            label = stringResource(R.string.auth_mpd_destination_server),
                            selected = playDestination == MpdPlayDestination.SERVER,
                            onClick = { playerViewModel.setMpdPlayDestination(MpdPlayDestination.SERVER) }
                        )
                        Text(
                            text = stringResource(R.string.auth_mpd_destination_hint),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            fontFamily = RoundedSans
                        )
                    }
                }
            }

            nowPlayingSong?.let { song ->
                item {
                    Card(
                        shape = AbsoluteSmoothCornerShape(20.dp, 60),
                        colors = CardDefaults.cardColors(
                            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh
                        ),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.padding(16.dp)) {
                            Text(
                                text = song.title,
                                style = MaterialTheme.typography.titleSmall,
                                fontFamily = RoundedSans,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = listOf(song.artist, song.album)
                                    .filter { it.isNotBlank() }
                                    .joinToString(" · "),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                fontFamily = RoundedSans,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            nowPlayingStatus?.let { status ->
                                Text(
                                    text = status.state,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    fontFamily = RoundedSans
                                )
                            }
                        }
                    }
                }
            }

            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = stringResource(R.string.dash_title_playlists),
                        style = MaterialTheme.typography.titleMedium,
                        fontFamily = RoundedSans,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = stringResource(R.string.dash_playlists_synced_count, playlists.size),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontFamily = RoundedSans
                    )
                }
            }

            if (playlists.isEmpty()) {
                item {
                    Text(
                        text = stringResource(R.string.dash_playlists_empty_title),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontFamily = RoundedSans,
                        modifier = Modifier.padding(vertical = 24.dp)
                    )
                }
            } else {
                items(playlists, key = { it.id }) { playlist ->
                    Card(
                        shape = AbsoluteSmoothCornerShape(18.dp, 60),
                        colors = CardDefaults.cardColors(
                            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh
                        ),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    viewModel.loadPlaylistSongs(playlist.id, playlist.name)
                                }
                                .padding(horizontal = 16.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = playlist.name,
                                    style = MaterialTheme.typography.titleSmall,
                                    fontFamily = RoundedSans,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = stringResource(R.string.dash_song_count, playlist.songCount),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    fontFamily = RoundedSans
                                )
                            }
                            IconButton(
                                onClick = { viewModel.syncPlaylistSongs(playlist.id) },
                                enabled = !isSyncing
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Sync,
                                    contentDescription = stringResource(R.string.cd_sync)
                                )
                            }
                            if (playlist.id != MpdRepository.LIBRARY_PLAYLIST_ID) {
                                IconButton(
                                    onClick = { viewModel.deletePlaylist(playlist.id) },
                                    enabled = !isSyncing
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Delete,
                                        contentDescription = stringResource(R.string.cd_remove)
                                    )
                                }
                            }
                        }
                    }
                }
            }

            selectedName?.let { name ->
                item {
                    Column {
                        HorizontalDivider()
                        Text(
                            text = name,
                            style = MaterialTheme.typography.titleMedium,
                            fontFamily = RoundedSans,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(top = 12.dp, bottom = 4.dp)
                        )
                    }
                }
                items(selectedSongs, key = { it.id }) { song ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 4.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = song.title,
                                style = MaterialTheme.typography.bodyMedium,
                                fontFamily = RoundedSans,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = listOf(song.artist, song.album)
                                    .filter { it.isNotBlank() }
                                    .joinToString(" · "),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                fontFamily = RoundedSans,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Text(
                            text = formatDurationMs(song.duration),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            fontFamily = RoundedSans
                        )
                    }
                }
            }

            item {
                Column(modifier = Modifier.padding(bottom = 24.dp)) {}
            }
        }
    }
}

@Composable
private fun MpdPlayDestinationOption(
    label: String,
    selected: Boolean,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        RadioButton(selected = selected, onClick = onClick)
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            fontFamily = RoundedSans,
            modifier = Modifier.padding(start = 8.dp)
        )
    }
}

private fun formatDurationMs(durationMs: Long): String {
    if (durationMs <= 0L) return ""
    val totalSeconds = durationMs / 1000L
    val minutes = totalSeconds / 60L
    val seconds = totalSeconds % 60L
    return "%d:%02d".format(minutes, seconds)
}
