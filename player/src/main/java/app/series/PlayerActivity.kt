package app.series

import android.app.UiModeManager
import android.content.res.Configuration
import android.media.AudioManager
import android.net.Uri
import android.os.Bundle
import android.view.*
import android.widget.*
import androidx.activity.ComponentActivity
import androidx.lifecycle.lifecycleScope
import androidx.media3.common.*
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.HttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.PlayerView
import androidx.media3.ui.TrackSelectionDialogBuilder
import app.series.core.*
import kotlinx.coroutines.*

class PlayerActivity : ComponentActivity() {
    private var player: ExoPlayer? = null
    private lateinit var view: PlayerView
    private lateinit var bar: LinearLayout
    private lateinit var next: Button
    private lateinit var list: PlaylistManager
    private val http = DefaultHttpDataSource.Factory().setAllowCrossProtocolRedirects(true)
    private val cache = mutableMapOf<String, Stream>()
    private var loading: Job? = null
    private var retried = false
    private var offered = false
    private var prefetched = false
    private var ready = false
    private val tv by lazy {
        (getSystemService(UI_MODE_SERVICE) as UiModeManager).currentModeType == Configuration.UI_MODE_TYPE_TELEVISION
    }

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        list = Session.playlist ?: return finish()
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        val p = ExoPlayer.Builder(this)
            .setMediaSourceFactory(DefaultMediaSourceFactory(this).setDataSourceFactory(http)).build()
        player = p
        p.trackSelectionParameters = p.trackSelectionParameters.buildUpon()
            .setPreferredAudioLanguage(prefs().getString("audio", "es"))
            .setPreferredTextLanguage(prefs().getString("text", "es")).build()
        view = PlayerView(this).apply { player = p; useController = !tv; keepScreenOn = true }
        next = button("Siguiente capítulo") { playNext() }
        bar = LinearLayout(this).apply {
            addView(next)
            addView(button("Saltar intro +85 s") { p.seekTo(p.currentPosition + 85_000) })
            addView(button("Audio") { tracks(C.TRACK_TYPE_AUDIO) })
            addView(button("Subtítulos") { tracks(C.TRACK_TYPE_TEXT) })
            if (tv) visibility = View.GONE
        }
        setContentView(FrameLayout(this).apply {
            addView(view)
            addView(bar, FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.END).apply { setMargins(32, 32, 32, 32) })
        })
        if (!tv) gestures(p)
        p.addListener(object : Player.Listener {
            override fun onPlaybackStateChanged(s: Int) {
                if (s == Player.STATE_READY) ready = true
                if (s == Player.STATE_ENDED) playNext()
            }
            override fun onTracksChanged(t: Tracks) {
                for (g in t.groups) if (g.isSelected) {
                    val lang = g.getTrackFormat(0).language ?: continue
                    val key = when (g.type) { C.TRACK_TYPE_AUDIO -> "audio"; C.TRACK_TYPE_TEXT -> "text"; else -> continue }
                    prefs().edit().putString(key, lang).apply()
                }
            }
            override fun onPlayerError(e: PlaybackException) {
                val code = (e.cause as? HttpDataSource.InvalidResponseCodeException)?.responseCode
                if ((code == 403 || code == 410) && !retried) {
                    retried = true; save(); cache.remove(list.actual.url); play()
                } else message("No se pudo reproducir: ${e.errorCodeName}")
            }
        })
        play()
        lifecycleScope.launch {
            var ticks = 0
            while (isActive) {
                delay(1000)
                val d = p.duration
                if (!ready || d <= 0) continue
                if (++ticks % 10 == 0) save()
                val following = list.siguiente ?: continue
                if (!prefetched && p.currentPosition > d * 0.8) {
                    prefetched = true
                    launch(Dispatchers.IO) { runCatching { StreamResolver.resolve(following.url) }
                        .onSuccess { withContext(Dispatchers.Main) { cache[following.url] = it } } }
                }
                if (tv && !offered && d - p.currentPosition < 75_000) { offered = true; showBar() }
            }
        }
    }

    private fun play() {
        val episode = list.actual
        val p = player ?: return
        loading?.cancel()
        ready = false
        title = episode.titulo
        loading = lifecycleScope.launch {
            try {
                val s = cache[episode.url] ?: withContext(Dispatchers.IO) { StreamResolver.resolve(episode.url) }
                cache.keys.retainAll(setOfNotNull(episode.url, list.siguiente?.url))
                http.setDefaultRequestProperties(s.headers)
                val subs = s.subtitulos.map { (lang, url) ->
                    MediaItem.SubtitleConfiguration.Builder(Uri.parse(url)).setLanguage(lang)
                        .setMimeType(if (url.contains(".srt")) MimeTypes.APPLICATION_SUBRIP else MimeTypes.TEXT_VTT)
                        .build()
                }
                p.trackSelectionParameters = p.trackSelectionParameters.buildUpon().clearOverrides().build()
                p.setMediaItem(MediaItem.Builder().setUri(s.url).setSubtitleConfigurations(subs).build(),
                    prefs().getLong("pos:${episode.url}", 0))
                p.prepare(); p.play()
                message(episode.titulo)
            } catch (e: CancellationException) { throw e
            } catch (e: Exception) { message("Error: ${e.message}") }
        }
    }

    private fun save() {
        val p = player ?: return
        if (!ready) return
        val pos = if (p.duration > 0 && p.currentPosition > p.duration * 0.95) 0 else p.currentPosition
        prefs().edit().putLong("pos:${list.actual.url}", pos).putInt("last:${list.serie.url}", list.index).apply()
    }

    private fun playNext() {
        save()
        if (!list.avanzar()) return message("Es el último capítulo")
        retried = false; offered = false; prefetched = false
        player?.stop(); player?.clearMediaItems()
        play()
    }

    private fun message(t: String) = Toast.makeText(this, t, Toast.LENGTH_SHORT).show()

    private fun tracks(type: Int) {
        val p = player ?: return
        TrackSelectionDialogBuilder(this, if (type == C.TRACK_TYPE_AUDIO) "Audio" else "Subtítulos", p, type)
            .setShowDisableOption(type == C.TRACK_TYPE_TEXT).build().show()
    }

    private fun showBar() { bar.visibility = View.VISIBLE; next.requestFocus() }

    override fun dispatchKeyEvent(e: KeyEvent): Boolean {
        val p = player
        if (!tv || p == null) return super.dispatchKeyEvent(e)
        val down = e.action == KeyEvent.ACTION_DOWN
        if (bar.visibility == View.VISIBLE) {
            if (e.keyCode != KeyEvent.KEYCODE_BACK) return super.dispatchKeyEvent(e)
            if (!down) bar.visibility = View.GONE
            return true
        }
        val action: () -> Unit = when (e.keyCode) {
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE ->
                ({ if (p.isPlaying) p.pause() else p.play() })
            KeyEvent.KEYCODE_DPAD_LEFT -> ({ p.seekTo(p.currentPosition - 10_000) })
            KeyEvent.KEYCODE_DPAD_RIGHT -> ({ p.seekTo(p.currentPosition + 10_000) })
            KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_DPAD_UP -> ({ showBar() })
            else -> return super.dispatchKeyEvent(e)
        }
        // Actúa al soltar para que la pulsación no active además un botón.
        if (!down) action()
        return true
    }

    private fun gestures(p: ExoPlayer) {
        val audio = getSystemService(AUDIO_SERVICE) as AudioManager
        var travel = 0f
        val detector = GestureDetector(this, object : GestureDetector.SimpleOnGestureListener() {
            override fun onDown(e: MotionEvent): Boolean { travel = 0f; return true }
            override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
                view.performClick()
                bar.visibility = if (bar.visibility == View.VISIBLE) View.GONE else View.VISIBLE
                return true
            }
            override fun onDoubleTap(e: MotionEvent): Boolean {
                p.seekTo(p.currentPosition + if (e.x > view.width / 2) 10_000 else -10_000); return true
            }
            override fun onScroll(a: MotionEvent?, b: MotionEvent, dx: Float, dy: Float): Boolean {
                travel += dy
                if (kotlin.math.abs(travel) < 60) return true
                val step = if (travel > 0) 1 else -1
                travel = 0f
                if (b.x > view.width / 2) {
                    audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, step, AudioManager.FLAG_SHOW_UI)
                } else {
                    val a2 = window.attributes
                    val current = if (a2.screenBrightness < 0) 0.5f else a2.screenBrightness
                    a2.screenBrightness = (current + step * 0.07f).coerceIn(0.02f, 1f)
                    window.attributes = a2
                }
                return true
            }
        })
        view.setOnTouchListener { _, e -> detector.onTouchEvent(e) }
    }

    override fun onStop() { super.onStop(); save(); player?.pause() }
    override fun onDestroy() { player?.release(); player = null; super.onDestroy() }
}
