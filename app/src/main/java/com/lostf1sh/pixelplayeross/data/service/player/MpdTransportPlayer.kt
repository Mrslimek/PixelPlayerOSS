package com.lostf1sh.pixelplayeross.data.service.player

import androidx.annotation.OptIn
import androidx.media3.common.ForwardingPlayer
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.Timeline
import androidx.media3.common.util.UnstableApi
import com.lostf1sh.pixelplayeross.data.mpd.MpdRepository
import com.lostf1sh.pixelplayeross.data.mpd.MpdSongUri
import com.lostf1sh.pixelplayeross.utils.MediaItemBuilder
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import timber.log.Timber

/**
 * Forwards session transport commands to the MPD server while an MPD song is
 * the current item, so every control surface that talks to the session player
 * (Bluetooth/headphone buttons, lock screen, notification, Android Auto)
 * drives the server instead of only the local stream player:
 * - play/pause: resume/pause the server (plus the local stream)
 * - next/previous: server-side skip (the local live item stays put)
 * - seek: `seekcur` on the server (plus local seek for indexed jumps)
 * - repeat/shuffle mode changes: forwarded to the server options
 *
 * The app's own UI transport already forwards via PlayerViewModel /
 * PlaybackStateHolder; those paths do not call the local controller's
 * next/previous/seek for MPD songs, so there is no double-forwarding there.
 * Play/pause forwarding is idempotent, so the overlap is harmless.
 * The sleep timer also benefits: its expiry pauses through this player.
 */
@OptIn(UnstableApi::class)
class MpdTransportPlayer(
    val innerPlayer: Player,
    private val scope: CoroutineScope,
    private val mpdRepository: MpdRepository
) : ForwardingPlayer(innerPlayer) {

    private fun mpdPathOf(item: MediaItem?): String? {
        val mediaItem = item ?: return null
        mediaItem.mediaMetadata.extras
            ?.getString(MediaItemBuilder.EXTERNAL_EXTRA_MPD_PATH)
            ?.let { return it }
        val uri = mediaItem.localConfiguration?.uri ?: return null
        if (uri.scheme != "mpd") return null
        val tail = uri.toString().removePrefix("mpd://")
        return MpdSongUri.decodePath(tail) ?: tail
    }

    private fun isMpdActive(): Boolean = mpdPathOf(currentMediaItem) != null

    override fun play() {
        if (isMpdActive()) {
            scope.launch { mpdRepository.setServerPaused(false) }
        }
        super.play()
    }

    override fun pause() {
        if (isMpdActive()) {
            scope.launch { mpdRepository.setServerPaused(true) }
        }
        super.pause()
    }

    override fun seekToNextMediaItem() {
        if (isMpdActive()) {
            scope.launch { mpdRepository.nextOnServer() }
            return
        }
        super.seekToNextMediaItem()
    }

    // Media3's session/BT path calls seekToNext()/seekToPrevious() (abstract
    // in Player), which ForwardingPlayer delegates straight to the wrapped
    // player — override both so external next/previous keys forward too.
    override fun seekToNext() {
        if (isMpdActive()) {
            scope.launch { mpdRepository.nextOnServer() }
            return
        }
        super.seekToNext()
    }

    override fun seekToPreviousMediaItem() {
        if (isMpdActive()) {
            scope.launch { mpdRepository.previousOnServer() }
            return
        }
        super.seekToPreviousMediaItem()
    }

    override fun seekToPrevious() {
        if (isMpdActive()) {
            scope.launch { mpdRepository.previousOnServer() }
            return
        }
        super.seekToPrevious()
    }

    override fun seekTo(positionMs: Long) {
        if (isMpdActive()) {
            scope.launch { mpdRepository.seekOnServer(positionMs) }
            return
        }
        super.seekTo(positionMs)
    }

    override fun seekTo(mediaItemIndex: Int, positionMs: Long) {
        val timeline = currentTimeline
        val target = if (mediaItemIndex in 0 until timeline.windowCount) {
            timeline.getWindow(mediaItemIndex, Timeline.Window()).mediaItem
        } else {
            null
        }
        val path = mpdPathOf(target)
        if (path != null) {
            scope.launch {
                mpdRepository.playOnServerAt(path)
                    .onFailure { error ->
                        Timber.w(error, "Playing MPD queue position failed")
                    }
            }
        }
        super.seekTo(mediaItemIndex, positionMs)
    }

    override fun setRepeatMode(mode: Int) {
        if (isMpdActive()) {
            scope.launch { mpdRepository.setServerRepeatMode(mode) }
        }
        super.setRepeatMode(mode)
    }

    override fun setShuffleModeEnabled(enabled: Boolean) {
        if (isMpdActive()) {
            scope.launch { mpdRepository.setShuffleOnServer(enabled) }
        }
        super.setShuffleModeEnabled(enabled)
    }
}
