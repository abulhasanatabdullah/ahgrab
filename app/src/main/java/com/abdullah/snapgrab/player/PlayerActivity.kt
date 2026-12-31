package com.abdullah.snapgrab.player

import android.app.PictureInPictureParams
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import androidx.media3.ui.PlayerView
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.MoreExecutors

/**
 * Full-screen player for a downloaded file.
 *
 * The player itself lives in [PlaybackService]; this screen only borrows it through a
 * MediaController, which is why closing the screen does not stop audio.
 */
@OptIn(UnstableApi::class)
class PlayerActivity : ComponentActivity() {

    companion object {
        private const val EXTRA_TITLE = "extra_title"

        fun start(context: Context, uri: Uri, title: String) {
            context.startActivity(
                Intent(context, PlayerActivity::class.java).apply {
                    data = uri
                    putExtra(EXTRA_TITLE, title)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
            )
        }
    }

    private lateinit var playerView: PlayerView
    private var controllerFuture: ListenableFuture<MediaController>? = null
    private var controller: MediaController? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        playerView = PlayerView(this).apply {
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            )
            setKeepContentOnPlayerReset(true)
        }
        setContentView(playerView)
    }

    override fun onStart() {
        super.onStart()
        val token = SessionToken(this, ComponentName(this, PlaybackService::class.java))
        val future = MediaController.Builder(this, token).buildAsync()
        controllerFuture = future
        future.addListener(
            {
                val mediaController = runCatching { future.get() }.getOrNull() ?: return@addListener
                controller = mediaController
                playerView.player = mediaController
                startRequestedItem(mediaController)
            },
            MoreExecutors.directExecutor(),
        )
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        controller?.let(::startRequestedItem)
    }

    /**
     * Only (re)loads when the requested file differs from what is already loaded, so
     * returning to the screen resumes rather than restarting from zero.
     */
    private fun startRequestedItem(mediaController: MediaController) {
        val uri = intent.data ?: return
        val alreadyPlaying = mediaController.currentMediaItem?.localConfiguration?.uri == uri
        if (alreadyPlaying) return

        val title = intent.getStringExtra(EXTRA_TITLE).orEmpty()
        val item = MediaItem.Builder()
            .setUri(uri)
            .setMediaMetadata(
                MediaMetadata.Builder()
                    .setTitle(title.ifBlank { uri.lastPathSegment.orEmpty() })
                    .build()
            )
            .build()

        mediaController.setMediaItem(item)
        mediaController.prepare()
        mediaController.play()
    }

    override fun onStop() {
        super.onStop()
        // Closed for good (Back, or the floating window swiped away): a video stops with
        // it, since nobody watches a video they cannot see. Audio keeps playing, with
        // its notification to pause it from. Home only shrinks the video (see below),
        // and turning the phone does not finish the screen, so neither stops anything.
        if (isFinishing) controller?.let { if (isVideo(it)) stopAndClear(it) }
        playerView.player = null
        controllerFuture?.let(MediaController::releaseFuture)
        controllerFuture = null
        controller = null
    }

    /**
     * A video track in what is loaded, or, before the tracks are known, a video file
     * type. An MP3's cover picture is not a video track.
     */
    private fun isVideo(mediaController: MediaController): Boolean {
        if (mediaController.currentTracks.containsType(C.TRACK_TYPE_VIDEO)) return true
        val uri = mediaController.currentMediaItem?.localConfiguration?.uri ?: return false
        val type = runCatching { contentResolver.getType(uri) }.getOrNull()
        return type?.startsWith("video/") == true
    }

    /** Stops and empties the player, so the service drops its notification too. */
    private fun stopAndClear(mediaController: MediaController) {
        mediaController.stop()
        mediaController.clearMediaItems()
    }

    /** Pressing home while a video plays shrinks it into a floating window. */
    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        val playing = controller?.isPlaying == true
        if (playing && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !isInPictureInPictureMode) {
            runCatching { enterPictureInPictureMode(PictureInPictureParams.Builder().build()) }
        }
    }

    override fun onPictureInPictureModeChanged(
        isInPictureInPictureMode: Boolean,
        newConfig: Configuration,
    ) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        // Transport controls do not fit in a thumbnail-sized window.
        playerView.useController = !isInPictureInPictureMode
        if (isInPictureInPictureMode) playerView.hideController()
    }
}
