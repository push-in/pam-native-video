package dev.pam.video

import android.graphics.SurfaceTexture
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.view.Surface
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.HttpDataSource
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.pam.nativeapp.media.PamBufferedPlayback
import dev.pam.nativeapp.media.PamBufferedPlaybacks
import dev.pam.nativeapp.media.PamForwardBuffer
import dev.pam.nativeapp.media.PamMediaLoadPolicy
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The ExoPlayer this plugin installs behind the core's forward-buffered
 * media (`preloadSeconds`/`startBufferMs`): MP4 and HLS play, the host's
 * retry policy is followed (Retry-After, per-host pause), and failures say
 * whether a later retry may help.
 */
@androidx.annotation.OptIn(markerClass = [UnstableApi::class])
@RunWith(AndroidJUnit4::class)
class ExoBufferedPlaybackInstrumentedTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val main = Handler(Looper.getMainLooper())
    private val buffer = PamForwardBuffer(8_000, 8_000, 1_000, 2_000)
    private lateinit var directory: File
    private val players = CopyOnWriteArrayList<PamBufferedPlayback>()
    private var server: TestServer? = null
    private var texture: SurfaceTexture? = null
    private var surface: Surface? = null

    @Before
    fun files() {
        directory = File(context.cacheDir, "pam-video-${System.nanoTime()}").apply { mkdirs() }
    }

    @After
    fun release() {
        val released = CountDownLatch(players.size)
        main.post { players.forEach { it.release { released.countDown() } } }
        released.await(10, TimeUnit.SECONDS)
        surface?.release()
        texture?.release()
        server?.close()
        directory.deleteRecursively()
        PamBufferedPlaybacks.install(null)
    }

    @Test
    fun theVideoFactoryInstallsThePlayerForTheCoresBufferedMedia() {
        PamBufferedPlaybacks.install(null)

        VideoPlayerFactory(context.applicationContext)

        assertSame(ExoBufferedPlaybacks.provider, PamBufferedPlaybacks.provider)
    }

    @Test
    fun anMp4PlaysThroughTheForwardBufferedPlayer() {
        val events = Events()
        val player = create(Uri.fromFile(asset("pam-video/red-blue.mp4")), events)

        assertTrue("the MP4 prepares", events.prepared.await(10, TimeUnit.SECONDS))
        assertNull(events.error)
        assertEquals(2.0, events.durationMs / 1_000.0, 0.25)
        assertTrue(events.width > 0 && events.height > 0)
        main.post { player.play(1f) }
        assertTrue("it plays", await { player.isPlaying })
        assertTrue("its clock moves", await { player.positionMs > 0 })
    }

    @Test
    fun anHlsPlaylistPlaysThroughTheForwardBufferedPlayer() {
        for (name in listOf("index.m3u8", "segment0.ts", "segment1.ts")) asset("pam-hls/$name")
        val events = Events()
        val player = create(Uri.fromFile(File(directory, "pam-hls/index.m3u8")), events)

        // Without media3-exoplayer-hls, preparing fails with
        // ClassNotFoundException: androidx.media3.exoplayer.hls.HlsMediaSource$Factory.
        assertTrue("the HLS playlist prepares", events.prepared.await(10, TimeUnit.SECONDS))
        assertNull(events.error)
        assertEquals(64, events.width)
        assertEquals(48, events.height)
        assertEquals(2.0, events.durationMs / 1_000.0, 0.25)
        main.post { player.play(1f) }
        assertTrue(await { player.isPlaying })
    }

    /** One fMP4 file addressed by byte range: the core's MediaPlayer fallback rejects it. */
    @Test
    fun anHlsPlaylistOfFragmentedMp4ByteRangesPlaysOverHttp() {
        val playlist = assetBytes("pam-fmp4/index.m3u8")
        val media = assetBytes("pam-fmp4/video.mp4")
        server = TestServer { request ->
            if (request.path.endsWith(".m3u8")) {
                Response(200, mapOf("Content-Type" to "application/vnd.apple.mpegurl"), playlist)
            } else {
                video(request, media)
            }
        }
        val events = Events()
        val player = create(Uri.parse(server!!.url("/index.m3u8")), events)

        assertTrue("the fMP4 playlist prepares", events.prepared.await(20, TimeUnit.SECONDS))
        assertNull(events.error)
        assertEquals(64, events.width)
        assertEquals(48, events.height)
        assertEquals(2.0, events.durationMs / 1_000.0, 0.25)
        main.post { player.play(1f) }
        assertTrue(await { player.isPlaying })
        assertTrue("its clock moves", await { player.positionMs > 0 })
    }

    @Test
    fun aRemotePlaylistCannotOpenAFileOfTheApp() {
        // The same segment plays when a playlist of the app names it.
        val local = Uri.fromFile(asset("pam-hls/segment0.ts"))
        server = TestServer {
            val playlist = "#EXTM3U\n#EXT-X-VERSION:7\n#EXT-X-TARGETDURATION:1\n#EXT-X-PLAYLIST-TYPE:VOD\n" +
                "#EXTINF:1.0,\n$local\n#EXT-X-ENDLIST\n"
            Response(200, mapOf("Content-Type" to "application/vnd.apple.mpegurl"), playlist.toByteArray())
        }
        val events = Events()
        create(Uri.parse(server!!.url("/index.m3u8")), events)

        assertTrue("it fails without retrying", events.failed.await(5, TimeUnit.SECONDS))
        assertEquals("a later retry cannot help", false, events.transient)
        assertEquals("nothing was prepared", 1L, events.prepared.count)
    }

    @Test
    fun clearTextHttpIsAPermanentFailure() {
        val policy = RecordingPolicy()
        val refused = HttpDataSource.CleartextNotPermittedException(
            IOException("Cleartext HTTP traffic not permitted"),
            DataSpec(Uri.parse("http://media.example/clip.mp4")),
        )

        assertEquals(false, isTransientPlaybackError(refused, policy))
    }

    @Test
    fun aRateLimitedVideoWaitsWhatTheHostPolicySaysAndPlays() {
        val clip = assetBytes("pam-video/red-blue.mp4")
        server = TestServer { request ->
            if (request.hit == 1) Response(429, mapOf("Retry-After" to "1")) else video(request, clip)
        }
        val policy = RecordingPolicy()
        val events = Events()
        create(Uri.parse(server!!.url("/clip.mp4")), events, policy)

        assertTrue("the player retries and prepares", events.prepared.await(20, TimeUnit.SECONDS))
        assertNull(events.error)
        assertEquals("the 429 and its Retry-After reach the host's policy", listOf("127.0.0.1 429 1"), policy.http)
        assertTrue(server!!.hits("/clip.mp4") >= 2)
    }

    @Test
    fun aPausedHostIsNotRequestedUntilThePolicyLetsItGo() {
        val clip = assetBytes("pam-video/red-blue.mp4")
        server = TestServer { request -> video(request, clip) }
        val policy = RecordingPolicy(pausedUntilCalls = 2)
        val events = Events()
        create(Uri.parse(server!!.url("/paused.mp4")), events, policy)

        assertTrue(events.prepared.await(20, TimeUnit.SECONDS))
        assertTrue("it asked the host gate before each request", policy.pausedChecks.get() >= 3)
        assertEquals("it waited the pause the policy gave", 2, policy.pausedRetries.get())
    }

    @Test
    fun aMissingVideoFailsAtOnceAndAnOverloadedOneSaysRetryLater() {
        server = TestServer { request ->
            if (request.path == "/missing.mp4") Response(404) else Response(503, mapOf("Retry-After" to "0"))
        }
        val missing = Events()
        create(Uri.parse(server!!.url("/missing.mp4")), missing, RecordingPolicy())
        assertTrue(missing.failed.await(20, TimeUnit.SECONDS))
        assertEquals("a 404 is permanent", false, missing.transient)
        assertEquals("a 404 is not retried", 1, server!!.hits("/missing.mp4"))

        val overloaded = Events()
        create(Uri.parse(server!!.url("/overloaded.mp4")), overloaded, RecordingPolicy(retries = 2))
        assertTrue(overloaded.failed.await(30, TimeUnit.SECONDS))
        assertEquals("a 503 is worth preparing again later", true, overloaded.transient)
        assertTrue("it retried as the policy allows", server!!.hits("/overloaded.mp4") >= 3)
    }

    private fun create(
        uri: Uri,
        events: Events,
        policy: PamMediaLoadPolicy = RecordingPolicy(),
    ): PamBufferedPlayback {
        val created = CountDownLatch(1)
        lateinit var player: PamBufferedPlayback
        main.post {
            player = ExoBufferedPlaybacks.provider.create(context.applicationContext, uri, buffer, policy, events)
            texture = SurfaceTexture(0).also { surface = Surface(it) }
            player.setSurface(surface)
            player.setVolume(0f)
            players += player
            created.countDown()
        }
        assertTrue(created.await(5, TimeUnit.SECONDS))
        return player
    }

    private fun await(condition: () -> Boolean): Boolean {
        val deadline = System.currentTimeMillis() + 5_000
        while (System.currentTimeMillis() < deadline) {
            var met = false
            instrumentation.runOnMainSync { met = condition() }
            if (met) return true
            Thread.sleep(25)
        }
        return false
    }

    private fun assetBytes(name: String): ByteArray =
        instrumentation.context.assets.open(name).use(InputStream::readBytes)

    private fun asset(name: String): File =
        File(directory, name).also { file ->
            file.parentFile?.mkdirs()
            file.writeBytes(assetBytes(name))
        }

    private class Events : PamBufferedPlayback.Listener {
        val prepared = CountDownLatch(1)
        val failed = CountDownLatch(1)
        @Volatile var width = 0
        @Volatile var height = 0
        @Volatile var durationMs = 0L
        @Volatile var error: String? = null
        @Volatile var transient: Boolean? = null

        override fun onPrepared(width: Int, height: Int, durationMs: Long) {
            this.width = width
            this.height = height
            this.durationMs = durationMs
            prepared.countDown()
        }

        override fun onVideoSize(width: Int, height: Int) {
            this.width = width
            this.height = height
        }

        override fun onBuffering(buffering: Boolean) = Unit
        override fun onCompletion() = Unit

        override fun onError(message: String, transient: Boolean) {
            error = message
            this.transient = transient
            failed.countDown()
        }
    }

    /** The host's policy, short delays, and what the player asked it. */
    private class RecordingPolicy(
        private val retries: Int = 8,
        private val pausedUntilCalls: Int = 0,
    ) : PamMediaLoadPolicy {
        val http = CopyOnWriteArrayList<String>()
        val pausedChecks = AtomicInteger()
        val pausedRetries = AtomicInteger()

        override val maxLoadRetries: Int get() = retries

        override fun pausedForMs(host: String?): Long =
            if (pausedChecks.incrementAndGet() <= pausedUntilCalls) 200 else 0

        override fun httpRetryDelayMs(host: String?, status: Int, retryAfter: String?, attempt: Int): Long? {
            http += "$host $status ${retryAfter.orEmpty()}"
            return if (isTransientStatus(status)) 100 else null
        }

        override fun pausedRetryDelayMs(remainingMs: Long): Long {
            pausedRetries.incrementAndGet()
            return remainingMs
        }

        override fun networkRetryDelayMs(attempt: Int): Long = 100

        override fun isTransientStatus(status: Int): Boolean = status in setOf(408, 429, 502, 503, 504)
    }

    private class Response(
        val status: Int,
        val headers: Map<String, String> = emptyMap(),
        val body: ByteArray = ByteArray(0),
    )

    private fun video(request: TestServer.Request, clip: ByteArray): Response {
        val range = request.headers["range"]?.removePrefix("bytes=")?.split('-')
            ?: return Response(200, mapOf("Content-Type" to "video/mp4", "Accept-Ranges" to "bytes"), clip)
        val first = range[0].toInt()
        val last = range.getOrNull(1)?.takeIf(String::isNotEmpty)?.toInt()?.coerceAtMost(clip.size - 1) ?: (clip.size - 1)
        return Response(
            206,
            mapOf("Content-Type" to "video/mp4", "Content-Range" to "bytes $first-$last/${clip.size}"),
            clip.copyOfRange(first, last + 1),
        )
    }

    /** HTTP/1.1 on 127.0.0.1, one canned response per request. */
    private class TestServer(private val handler: (Request) -> Response) : AutoCloseable {
        class Request(val path: String, val headers: Map<String, String>, val hit: Int)

        private val socket = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
        private val pool = Executors.newCachedThreadPool()
        private val requests = CopyOnWriteArrayList<Request>()

        init {
            Thread {
                while (!socket.isClosed) {
                    val client = runCatching { socket.accept() }.getOrNull() ?: break
                    pool.execute { serve(client) }
                }
            }.apply { isDaemon = true }.start()
        }

        fun url(path: String) = "http://127.0.0.1:${socket.localPort}$path"

        fun hits(path: String) = requests.count { it.path == path }

        private fun serve(client: Socket) = runCatching {
            client.use {
                val input = client.getInputStream()
                val line = readLine(input) ?: return@use
                val headers = HashMap<String, String>()
                while (true) {
                    val header = readLine(input) ?: break
                    if (header.isEmpty()) break
                    val colon = header.indexOf(':')
                    if (colon > 0) headers[header.substring(0, colon).trim().lowercase()] = header.substring(colon + 1).trim()
                }
                val path = line.split(' ')[1].substringBefore('?')
                val request = synchronized(requests) {
                    Request(path, headers, requests.count { it.path == path } + 1).also { requests += it }
                }
                val response = handler(request)
                val out = client.getOutputStream()
                val head = buildString {
                    append("HTTP/1.1 ${response.status} Test\r\n")
                    response.headers.forEach { (name, value) -> append("$name: $value\r\n") }
                    append("Content-Length: ${response.body.size}\r\n")
                    append("Connection: close\r\n\r\n")
                }
                out.write(head.toByteArray())
                out.write(response.body)
                out.flush()
            }
        }

        private fun readLine(input: InputStream): String? {
            val bytes = ByteArrayOutputStream()
            while (true) {
                val value = input.read()
                if (value < 0) return if (bytes.size() == 0) null else bytes.toString("ISO-8859-1")
                if (value == '\n'.code) return bytes.toString("ISO-8859-1").trimEnd('\r')
                bytes.write(value)
            }
        }

        override fun close() {
            socket.close()
            pool.shutdownNow()
        }
    }
}
