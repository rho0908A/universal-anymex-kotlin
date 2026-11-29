package com.universalruntime.demo

import android.graphics.Color
import android.os.Bundle
import android.text.method.ScrollingMovementMethod
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import androidx.media3.common.MediaItem as ExoMediaItem
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.PlayerView
import com.universalruntime.core.error.RuntimeFailure
import com.universalruntime.core.model.Episode
import com.universalruntime.core.model.ExtensionInfo
import com.universalruntime.core.model.MediaDetails
import com.universalruntime.core.model.MediaItem as CoreMediaItem
import com.universalruntime.core.model.VideoSource
import com.universalruntime.sdk.RuntimeConfig
import com.universalruntime.sdk.RuntimeState
import com.universalruntime.sdk.UniversalExtensionRuntime
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Demonstration app: connects to the unmodified upstream runtime, lists extensions, executes real
 * operations and plays the extracted URL directly with Media3.
 *
 * Every number shown here is measured on the device (no synthetic values).
 */
class MainActivity : AppCompatActivity() {

    private lateinit var runtime: UniversalExtensionRuntime
    private var player: ExoPlayer? = null

    private lateinit var status: TextView
    private lateinit var log: TextView
    private lateinit var progress: ProgressBar
    private lateinit var query: EditText
    private lateinit var playerView: PlayerView
    private lateinit var playbackInfo: TextView

    private var animeSource: ExtensionInfo? = null
    private var mangaSource: ExtensionInfo? = null
    private var results: List<CoreMediaItem> = emptyList()
    private var details: MediaDetails? = null
    private var videos: List<VideoSource> = emptyList()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        runtime = UniversalExtensionRuntime.shared(this, RuntimeConfig())
        buildUi()

        lifecycleScope.launch {
            runtime.state.collect { state ->
                status.text = when (state) {
                    is RuntimeState.Disconnected -> "Disconnected"
                    is RuntimeState.Preparing ->
                        "Preparing: ${state.stage}" + (state.progress?.let { " ${(it * 100).toInt()}%" } ?: "")
                    is RuntimeState.LoadingHost -> "Loading upstream host…"
                    is RuntimeState.Ready -> buildString {
                        append("Ready — upstream ${state.info.artifact.tag}")
                        state.info.artifact.versionName?.let { append(" (host $it)") }
                        append("\nmethods=${state.info.hostMethodCount} sha256=${state.info.artifact.sha256?.take(12)}…")
                    }
                    is RuntimeState.Failed -> "Failed: ${state.failure.message}"
                }
            }
        }
    }

    private fun buildUi() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(32, 32, 32, 32)
        }

        status = TextView(this).apply {
            textSize = 13f
            setTextColor(Color.DKGRAY)
            text = "Disconnected"
        }
        root.addView(status)

        query = EditText(this).apply {
            hint = "Search query"
            setText("one piece")
        }
        root.addView(query)

        root.addView(button("1. Connect to upstream runtime") { connect() })
        root.addView(button("2. List installed extensions") { listExtensions() })
        root.addView(button("3. Search with first anime source") { search() })
        root.addView(button("4. Load details of first result") { loadDetails() })
        root.addView(button("5. Extract video sources (blocking)") { extractVideos() })
        root.addView(button("6. Extract video sources (upstream stream)") { extractVideosStreaming() })
        root.addView(button("7. Play first source directly with Media3") { playFirst() })
        root.addView(button("Manga: pages of first chapter") { mangaPages() })

        progress = ProgressBar(this).apply {
            visibility = ProgressBar.GONE
        }
        root.addView(progress)

        log = TextView(this).apply {
            textSize = 12f
            typeface = android.graphics.Typeface.MONOSPACE
            movementMethod = ScrollingMovementMethod()
            setTextColor(Color.BLACK)
            text = "Logs appear here.\n"
        }
        root.addView(log, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 700))

        playbackInfo = TextView(this).apply {
            textSize = 12f
            text = "Playback: nothing yet."
        }
        root.addView(playbackInfo)

        playerView = PlayerView(this).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 600)
        }
        root.addView(playerView)

        setContentView(ScrollView(this).apply { addView(root) })
    }

    private fun button(label: String, action: () -> Unit): Button =
        Button(this).apply {
            text = label
            setOnClickListener { action() }
        }

    private fun append(line: String) {
        log.append(line + "\n")
        log.post { (log.parent as? ScrollView)?.fullScroll(ScrollView.FOCUS_DOWN) }
    }

    private fun runTask(label: String, block: suspend () -> Unit) {
        progress.visibility = ProgressBar.VISIBLE
        val started = System.nanoTime()
        lifecycleScope.launch {
            try {
                block()
                val ms = (System.nanoTime() - started) / 1_000_000.0
                append("[ok] $label — ${"%.1f".format(ms)} ms")
            } catch (f: RuntimeFailure) {
                append("[error] $label — ${f::class.simpleName}: ${f.message}")
            } catch (t: Throwable) {
                append("[error] $label — ${t::class.simpleName}: ${t.message}")
            } finally {
                progress.visibility = ProgressBar.GONE
            }
        }
    }

    private fun connect() = runTask("connect") {
        val info = runtime.connect()
        append("upstream artifact: tag=${info.artifact.tag} origin=${info.artifact.source}")
        append("host class=${info.hostClass} methods=${info.hostMethodCount}")
        append("capabilities=${info.capabilities}")
        append("sdk version=${UniversalExtensionRuntime.VERSION} (adapter overhead only, upstream work excluded)")
    }

    private fun listExtensions() = runTask("list extensions") {
        val anime = runtime.extensions.installed(com.universalruntime.core.model.ExtensionKind.ANIME)
        val manga = runtime.extensions.installed(com.universalruntime.core.model.ExtensionKind.MANGA)
        animeSource = anime.firstOrNull()
        mangaSource = manga.firstOrNull()
        append("anime sources=${anime.size}, manga/novel sources=${manga.size}")
        anime.take(10).forEach { append("  anime: ${it.name} [${it.sourceId}] ${it.version ?: ""} ${it.language}") }
        manga.take(10).forEach { append("  manga: ${it.name} [${it.sourceId}] ${it.language}") }
        if (anime.isEmpty() && manga.isEmpty()) {
            append("No extensions installed. Put Aniyomi/Tachiyomi extension APKs into ./gradlew :upstream-sync … or use runtime.extensions.install(apk).")
        }
    }

    private fun search() = runTask("search") {
        val source = animeSource ?: error("List extensions first")
        val page = runtime.anime.search(source, query.text.toString(), page = 1)
        results = page.items
        append("source=${source.name} results=${page.items.size} hasNext=${page.hasNextPage}")
        page.items.take(10).forEach { append("  ${it.title} — ${it.url}") }
    }

    private fun loadDetails() = runTask("details") {
        val source = animeSource ?: error("List extensions first")
        val item = results.firstOrNull() ?: error("Search first")
        val d = runtime.anime.details(source, item)
        details = d
        append("details: ${d.title} episodes=${d.episodes.size} genres=${d.genres}")
        d.episodes.take(5).forEach { append("  ep ${it.number ?: "?"} — ${it.name} (${it.url})") }
    }

    private fun extractVideos() = runTask("videoList") {
        val source = animeSource ?: error("List extensions first")
        val episode: Episode = details?.episodes?.firstOrNull() ?: error("Load details first")
        videos = runtime.anime.videoList(source, episode)
        videos.forEach { v ->
            append("  ${v.quality} ${v.url}")
            append("     headers=${v.headers.keys} subtitles=${v.subtitles.size}")
        }
        append("URLs returned directly by upstream; the SDK did not fetch or rewrite video bytes.")
    }

    private fun extractVideosStreaming() = runTask("videoStream") {
        val source = animeSource ?: error("List extensions first")
        val episode = details?.episodes?.firstOrNull() ?: error("Load details first")
        if (!runtime.capabilities.aniyomiStreaming) {
            append("Upstream artifact has no aniyomiGetVideoListStream; use the blocking button.")
            return@runTask
        }
        var count = 0
        runtime.anime.videoStream(source, episode).collect { v ->
            count++
            append("  [stream] ${v.quality} ${v.url}")
        }
        append("streamed $count link(s) as the upstream extractors emitted them")
    }

    private fun playFirst() = runTask("play") {
        val video = videos.firstOrNull() ?: error("Extract video sources first")
        withContext(Dispatchers.Main) {
            player?.release()
            val headers = video.headers
            val dataSource = DefaultHttpDataSource.Factory().apply {
                if (headers.isNotEmpty()) setDefaultRequestProperties(headers)
                setUserAgent(headers["User-Agent"] ?: "ExoPlayer")
            }
            player = ExoPlayer.Builder(this@MainActivity)
                .setMediaSourceFactory(DefaultMediaSourceFactory(dataSource))
                .build()
                .also { exo ->
                    playerView.player = exo
                    exo.setMediaItem(ExoMediaItem.fromUri(video.url))
                    exo.prepare()
                    exo.playWhenReady = true
                }
            playbackInfo.text = buildString {
                append("Playing: ${video.url}\n")
                append("headers applied: ${headers.keys}\n")
                append("SDK proxy involved: no (player -> origin)")
            }
        }
    }

    private fun mangaPages() = runTask("manga pages") {
        val source = mangaSource ?: error("List extensions first (no manga source found)")
        val popular = runtime.manga.popular(source, 1)
        val item = popular.items.firstOrNull() ?: error("Source returned no items")
        val d = runtime.manga.details(source, item)
        val chapter = d.episodes.firstOrNull() ?: error("No chapters")
        val pages = runtime.manga.pageList(source, chapter)
        append("${d.title}: chapter '${chapter.name}' pages=${pages.size}")
        pages.take(5).forEach { append("  ${it.url} headers=${it.headers.keys}") }
    }

    override fun onStop() {
        player?.pause()
        super.onStop()
    }

    override fun onDestroy() {
        player?.release()
        player = null
        super.onDestroy()
    }
}
