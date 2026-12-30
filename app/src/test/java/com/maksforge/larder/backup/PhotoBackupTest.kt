package com.maksforge.larder.backup

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import com.maksforge.larder.demo.DEMO_ID
import com.maksforge.larder.server.PairedServer
import com.maksforge.larder.server.PhoneIdentity
import com.maksforge.larder.server.ServerApi
import com.maksforge.larder.server.keyHash
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import mockwebserver3.SocketEffect
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.FileNotFoundException
import java.io.InputStream
import java.time.Instant
import java.time.ZoneOffset

class PhotoBackupTest {
    @get:Rule val temporary = TemporaryFolder()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val serverKey = HeldCertificate.Builder().build()
    private val phoneKey = HeldCertificate.Builder().build()
    private val server = MockWebServer()
    private val library = FakeLibrary()
    private val computer = mutableMapOf<String, Saved>()
    private val folders = mutableSetOf("")
    private val uploads = mutableListOf<String>()
    private val abandoned = mutableListOf<String>()
    private var refuse: (String) -> MockResponse? = { null }
    private var busy = false
    private var scheduled = 0
    private var nudged = 0
    private var clock = 77L
    private lateinit var list: File
    private lateinit var backup: PhotoBackup

    private class Saved(
        val content: String,
        val modified: Long,
    )

    @Before
    fun start() {
        val tls =
            HandshakeCertificates
                .Builder()
                .heldCertificate(serverKey)
                .addTrustedCertificate(phoneKey.certificate)
                .build()
        server.useHttps(tls.sslSocketFactory())
        server.requireClientAuth()
        server.dispatcher =
            object : Dispatcher() {
                override fun dispatch(request: RecordedRequest) = answer(request)
            }
        server.start()
        val identity = PhoneIdentity(phoneKey.keyPair.private, phoneKey.certificate)
        val api = ServerApi(listOf("127.0.0.1:${server.port}"), serverKey.certificate.keyHash(), identity)
        val gone = ServerApi(listOf("127.0.0.1:1"), serverKey.certificate.keyHash(), identity)
        list = File(temporary.root, "backed-up/one")
        val store =
            PreferenceDataStoreFactory.create(scope = scope) { File(temporary.root, "backup.preferences_pb") }
        backup =
            PhotoBackup(
                book = BackupBook(store),
                library = library,
                backedUp = { BackedUp(list) },
                connect = { if (it == "away") gone else api },
                transfersRunning = { busy },
                abandon = { _, id -> abandoned += id },
                network = flowOf(NetworkKind.Unmetered),
                schedule = { scheduled++ },
                unschedule = { scheduled = 0 },
                nudge = { nudged++ },
                zone = { ZoneOffset.UTC },
                now = { clock },
            )
    }

    @After
    fun stop() {
        server.close()
        scope.cancel()
    }

    private fun answer(request: RecordedRequest): MockResponse {
        val path =
            request.url.pathSegments
                .drop(2)
                .joinToString("/")
        return when (request.url.pathSegments[1] to request.method) {
            "pair" to "GET" -> response(200)
            "server" to "GET" -> response(200, """{"name":"Home PC","freeBytes":1,"totalBytes":2}""")
            "uploads" to "GET" -> refusal(404, "not-found")
            "folders" to "GET" -> if (path in folders) response(200, listing(path)) else refusal(404, "not-found")
            "folders" to "POST" -> if (folders.add(path)) response(201) else refusal(409, "exists")
            else -> refuse(path) ?: save(path, request)
        }
    }

    private fun save(
        path: String,
        request: RecordedRequest,
    ): MockResponse {
        if (path in computer) return refusal(409, "exists")
        if (path.substringBeforeLast('/') !in folders) return refusal(404, "not-found")
        val saved = Saved(request.body!!.utf8(), request.headers["Larder-Modified"]!!.toLong())
        computer[path] = saved
        uploads += path
        return response(201, entry(path, saved))
    }

    private fun listing(folder: String) =
        computer
            .filterKeys { it.substringBeforeLast('/') == folder }
            .map { (path, saved) -> entry(path, saved) }
            .joinToString(",", """{"entries":[""", "]}")

    private fun entry(
        path: String,
        saved: Saved,
    ) = """{"name":"${path.substringAfterLast('/')}","folder":false,""" +
        """"size":${saved.content.length},"modified":${saved.modified}}"""

    private fun response(
        code: Int,
        body: String = "",
    ) = MockResponse
        .Builder()
        .code(code)
        .body(body)
        .build()

    private fun refusal(
        code: Int,
        error: String,
    ) = response(code, """{"error":"$error","message":""}""")

    private fun photo(
        name: String,
        at: String,
        content: String = name,
        album: String = "camera",
        size: Int = content.length,
        added: String = at,
        modified: String = at,
    ) = library.add(
        Photo(
            "",
            name,
            size.toLong(),
            Instant.parse(modified).epochSecond,
            Instant.parse(at).toEpochMilli(),
            Instant.parse(added).epochSecond,
        ),
        content,
        album,
    )

    private fun on(server: String = "s") = runBlocking { backup.turnOn(paired(server)) }

    private fun paired(id: String) = PairedServer(id, "Home PC", "", emptyList(), phoneName = "My phone")

    private fun status() =
        runBlocking {
            backup.look()
            backup.status.first()!!
        }

    private fun run() = runBlocking { withTimeout(20_000) { backup.run() } }

    private fun setup() = runBlocking { backup.book.now() }

    private val july = "Photos/My phone/2026/07"

    @Test
    fun `nothing leaves the phone until it is switched on`() {
        photo("a.jpg", "2026-07-01T10:00:00Z")
        assertEquals(null, run())
        assertEquals(emptyList<String>(), uploads)
    }

    @Test
    fun `newest first, each in its month, with the time it was taken`() {
        photo("old.jpg", "2025-12-31T23:59:59Z")
        photo("new.jpg", "2026-07-02T10:00:00Z")
        photo("chat.jpg", "2026-07-03T10:00:00Z", album = "chat")
        on()
        assertEquals(null, run())
        assertEquals(listOf("$july/new.jpg", "Photos/My phone/2025/12/old.jpg"), uploads)
        assertEquals(Instant.parse("2026-07-02T10:00:00Z").toEpochMilli(), computer["$july/new.jpg"]!!.modified)
        assertEquals("new.jpg", computer["$july/new.jpg"]!!.content)
        assertEquals(77, setup().completedAt)
        assertEquals(Triple(BackupState.Done, 2, 0), status().run { Triple(state, total, left) })
    }

    @Test
    fun `a photo moved away on the computer does not come back`() {
        photo("a.jpg", "2026-07-01T10:00:00Z")
        on()
        run()
        computer.clear()
        run()
        assertEquals(1, uploads.size)
    }

    @Test
    fun `without its list it finds its photos on the computer and copies nothing twice`() {
        photo("a.jpg", "2026-07-01T10:00:00Z", "one")
        photo("a.jpg", "2026-07-05T10:00:00Z", "two")
        on()
        run()
        assertEquals(setOf("$july/a.jpg", "$july/a (2).jpg"), computer.keys)
        list.delete()
        assertEquals(null, run())
        assertEquals(2, uploads.size)
    }

    @Test
    fun `another file with the same name stays, and the photo gets the next one`() {
        folders += listOf("Photos", "Photos/My phone", "Photos/My phone/2026", july)
        computer["$july/A.JPG"] = Saved("something else", 1)
        photo("a.jpg", "2026-07-01T10:00:00Z")
        on()
        assertEquals(null, run())
        assertEquals("something else", computer["$july/A.JPG"]!!.content)
        assertEquals("a.jpg", computer["$july/a (2).jpg"]!!.content)
    }

    @Test
    fun `a name taken after the folder was read is not replaced`() {
        photo("a.jpg", "2026-07-01T10:00:00Z")
        refuse = { path ->
            refuse = { null }
            computer[path] = Saved("faster", 1)
            refusal(409, "exists")
        }
        on()
        assertEquals(null, run())
        assertEquals("faster", computer["$july/a.jpg"]!!.content)
        assertEquals("a.jpg", computer["$july/a (2).jpg"]!!.content)
    }

    @Test
    fun `a photo that cannot be read does not hold up the rest, and is tried again`() {
        photo("bad.jpg", "2026-07-02T10:00:00Z")
        photo("good.jpg", "2026-07-01T10:00:00Z")
        library.unreadable += "bad.jpg"
        on()
        assertEquals(null, run())
        assertEquals(listOf("$july/good.jpg"), uploads)
        assertEquals(1, setup().leftOut)
        library.unreadable.clear()
        run()
        assertEquals(2, uploads.size)
        assertEquals(0, setup().leftOut)
    }

    @Test
    fun `a refused photo is left out, but a server that refuses all ends the pass`() {
        repeat(9) { photo("$it.jpg", "2026-07-01T10:00:0${it}Z") }
        refuse = { if (it.endsWith("8.jpg")) refusal(400, "bad-path") else null }
        on()
        assertEquals(null, run())
        assertEquals(8, uploads.size)
        assertEquals(1, setup().leftOut)
        computer.clear()
        list.delete()
        var asked = 0
        refuse = {
            asked++
            refusal(500, "failed")
        }
        assertEquals(BackupTrouble.Refused, run())
        assertEquals(5, asked)
    }

    @Test
    fun `a full server and a revoked phone end the pass at once`() {
        photo("a.jpg", "2026-07-01T10:00:00Z")
        photo("b.jpg", "2026-07-01T10:00:00Z")
        on()
        refuse = { refusal(507, "disk-full") }
        assertEquals(BackupTrouble.ServerFull, run())
        refuse = { refusal(401, "not-paired") }
        assertEquals(BackupTrouble.Revoked, run())
        assertEquals(BackupTrouble.Revoked, setup().trouble)
        assertEquals(0, setup().completedAt)
        refuse = { null }
        assertEquals(null, run())
        assertEquals(null, setup().trouble)
    }

    @Test
    fun `a server that stores none of a few photos is no finished backup`() {
        photo("a.jpg", "2026-07-01T10:00:00Z")
        refuse = { refusal(500, "failed") }
        on()
        assertEquals(BackupTrouble.Refused, run())
        assertEquals(0, setup().completedAt)
    }

    @Test
    fun `one photo the server always refuses does not pass for a server that stores nothing`() {
        photo("a.jpg", "2026-07-01T10:00:00Z")
        photo("bad.jpg", "2026-07-02T10:00:00Z")
        refuse = { if ("bad" in it) refusal(400, "bad-path") else null }
        on()
        repeat(2) { assertEquals(null, run()) }
        assertEquals(BackupState.SomeLeftOut, status().state)
    }

    @Test
    fun `an answer that makes no sense ends the pass too`() {
        photo("a.jpg", "2026-07-01T10:00:00Z")
        refuse = { response(201, "hello") }
        on()
        assertEquals(BackupTrouble.Refused, run())
    }

    @Test
    fun `a server out of reach and a library out of sight are told apart`() {
        photo("a.jpg", "2026-07-01T10:00:00Z")
        on("away")
        assertEquals(BackupTrouble.LostServer, run())
        library.access = LibraryAccess.None
        assertEquals(BackupTrouble.NoAccess, run())
        assertEquals(BackupState.NoAccess, status().state)
    }

    @Test
    fun `a photo cut off halfway goes first the next time, under the same id`() {
        photo("video.mp4", "2026-07-01T10:00:00Z")
        val ids = mutableListOf<String?>()
        server.dispatcher =
            object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    if (request.method != "PUT") return answer(request)
                    ids += request.headers["Larder-Upload"]
                    return if (ids.size > 2) {
                        answer(request)
                    } else {
                        response(201, "cut off here").newBuilder().onResponseBody(SocketEffect.CloseSocket()).build()
                    }
                }
            }
        on()
        assertEquals(BackupTrouble.LostServer, run())
        assertEquals(ids.last(), setup().begun)
        photo("newer.jpg", "2026-07-09T10:00:00Z")
        assertEquals(null, run())
        assertEquals(listOf("$july/video.mp4", "$july/newer.jpg"), uploads)
        assertEquals(1, ids.take(3).distinct().size)
        assertEquals(null, setup().begun)
    }

    @Test
    fun `a server that is back is noticed, and one that is not is left alone`() =
        runBlocking {
            on("away")
            backup.askWaitedFor()
            assertEquals(0, nudged)
            photo("a.jpg", "2026-07-01T10:00:00Z")
            backup.run()
            backup.askWaitedFor()
            assertEquals(0, nudged)
            backup.book.update { it.copy(serverId = "s") }
            backup.askWaitedFor()
            assertEquals(1, nudged)
        }

    @Test
    fun `it lets transfers the user started go first`() =
        runBlocking {
            photo("a.jpg", "2026-07-01T10:00:00Z")
            on()
            busy = true
            val pass = async(Dispatchers.IO) { backup.run() }
            withTimeout(5_000) { backup.progress.first { it?.giveWay == true } }
            assertEquals(0, uploads.size)
            busy = false
            withTimeout(5_000) { pass.await() }
            assertEquals(1, uploads.size)
            assertEquals(null, backup.progress.value)
        }

    @Test
    fun `removing another server does not wait for a running pass`() =
        runBlocking {
            photo("a.jpg", "2026-07-01T10:00:00Z")
            on()
            busy = true
            val pass = async(Dispatchers.IO) { backup.run() }
            withTimeout(5_000) { backup.progress.first { it?.giveWay == true } }
            withTimeout(2_000) { backup.forgetServer("other") }
            assertTrue(setup().on)
            busy = false
            withTimeout(5_000) { pass.await() }
            assertEquals(1, uploads.size)
        }

    @Test
    fun `switching off ends the pass and lets the server drop the part`() =
        runBlocking {
            photo("a.jpg", "2026-07-01T10:00:00Z")
            on()
            refuse = { refusal(507, "disk-full") }
            backup.run()
            val begun = setup().begun
            backup.turnOff()
            assertEquals(listOf(begun), abandoned)
            refuse = { null }
            assertEquals(null, backup.run())
            assertEquals(0, uploads.size)
            assertFalse(setup().on)
        }

    @Test
    fun `it follows a server that was paired again, and ends with one that was removed`() =
        runBlocking {
            on("old")
            BackedUp(list).add(Photo("u", "a.jpg", 1, 1, 1))
            backup.moveToServer(listOf("old"), "new")
            assertEquals("new", setup().serverId)
            backup.forgetServer("other")
            assertTrue(setup().on)
            backup.turnOff()
            backup.turnOn(paired("new"))
            backup.forgetServer("new")
            assertFalse(setup().on)
            assertEquals(0, scheduled)
            assertFalse(list.exists())
        }

    @Test
    fun `another server starts from nothing, and coming back keeps the choices`() =
        runBlocking {
            on("one")
            backup.setAlbum("chat", true)
            backup.setMobileData(true)
            backup.book.update { it.copy(completedAt = 5, begun = "part") }
            backup.turnOn(paired("two"))
            assertEquals(listOf("part"), abandoned)
            assertEquals(0, setup().completedAt)
            backup.turnOff()
            backup.turnOn(paired("two"))
            assertEquals(setOf("camera", "chat"), setup().albums)
            assertTrue(setup().onMobileData)
            assertEquals(1, nudged)
        }

    @Test
    fun `an album added during a pass is uploaded by the same pass`() =
        runBlocking {
            photo("a.jpg", "2026-07-02T10:00:00Z")
            photo("b.jpg", "2026-07-01T10:00:00Z")
            photo("chat.jpg", "2026-07-03T10:00:00Z", album = "chat")
            on()
            refuse = {
                refuse = { null }
                runBlocking { backup.setAlbum("chat", true) }
                null
            }
            backup.run()
            assertEquals(listOf("a.jpg", "chat.jpg", "b.jpg"), uploads.map { it.substringAfterLast('/') })
        }

    @Test
    fun `the demo's limit counts copies from another album and of photos deleted since`() {
        BackedUp(list).add(photo("chat.jpg", "2026-07-01T10:00:00Z", album = "chat", size = 30_000_000))
        BackedUp(list).add(Photo("gone", "deleted.jpg", 15_000_000, 1, 1))
        photo("large.jpg", "2026-07-03T10:00:00Z", size = 10_000_000)
        photo("small.jpg", "2026-07-02T10:00:00Z")
        on(DEMO_ID)
        assertEquals(null, run())
        assertEquals(listOf("$july/small.jpg"), uploads)
        assertEquals(0, setup().leftOut)
        assertEquals(Triple(BackupState.Done, 1, 0), status().run { Triple(state, total, left) })
    }

    private fun at(time: String) {
        clock = Instant.parse(time).toEpochMilli()
    }

    @Test
    fun `only new photos leaves out what was there, and takes an old one that was edited since`() {
        photo("old.jpg", "2026-07-01T10:00:00Z")
        at("2026-07-02T10:00:00.700Z")
        runBlocking { backup.turnOn(paired("s"), onlyNew = true) }
        assertEquals(BackupState.NothingNew, status().state)
        photo("same-second.jpg", "2026-07-02T10:00:00Z")
        photo("new.jpg", "2026-07-03T10:00:00Z")
        photo("edited.jpg", "2026-07-01T10:00:00Z", added = "2026-07-03T11:00:00Z")
        assertEquals(null, run())
        assertEquals(setOf("$july/same-second.jpg", "$july/new.jpg", "$july/edited.jpg"), computer.keys)
        assertEquals(BackupState.Done, status().state)
        assertEquals(3, status().total)
    }

    @Test
    fun `an old photo saved over its own file counts as new`() {
        val taken = "2026-07-01T10:00:00Z"
        at("2026-07-02T10:00:00Z")
        runBlocking { backup.turnOn(paired("s"), onlyNew = true) }
        photo("edited.jpg", taken, added = taken, modified = "2026-07-03T10:00:00Z")
        run()
        assertEquals(listOf("$july/edited.jpg"), uploads)
    }

    @Test
    fun `taking older photos in again keeps the part of one that was cut off`() =
        runBlocking {
            on()
            backup.book.update { it.copy(since = 5, begun = "part") }
            backup.setOlder(true)
            assertEquals("part", setup().begun)
            assertEquals(emptyList<String>(), abandoned)
        }

    @Test
    fun `a photo stored without the phone hearing so does not go up again into another folder`() {
        val photo = photo("a.jpg", "2026-07-01T10:00:00Z")
        on()
        run()
        list.delete()
        runBlocking {
            val month = july.split('/')
            backup.book.update { it.copy(begun = PhotoBackup.uploadId(photo), begunIn = month) }
            backup.setFolder(paired("s"), listOf("New"))
        }
        run()
        assertEquals(listOf("$july/a.jpg"), uploads)
        assertEquals(BackupState.Done, status().state)
    }

    @Test
    fun `older photos can be left out later, and taken in again`() {
        photo("old.jpg", "2026-07-01T10:00:00Z")
        on()
        at("2026-07-02T10:00:00Z")
        runBlocking { backup.setOlder(false) }
        run()
        assertEquals(emptyList<String>(), uploads)
        runBlocking { backup.setOlder(true) }
        run()
        assertEquals(listOf("$july/old.jpg"), uploads)
    }

    @Test
    fun `leaving older photos out during a pass ends it at the next photo, and drops the part`() =
        runBlocking {
            repeat(3) { photo("$it.jpg", "2026-07-0${it + 1}T10:00:00Z") }
            on()
            at("2026-07-09T10:00:00Z")
            refuse = {
                if (uploads.size == 1) runBlocking { backup.setOlder(false) }
                null
            }
            withTimeout(20_000) { backup.run() }
            assertEquals(2, uploads.size)
            assertEquals(1, abandoned.size)
        }

    @Test
    fun `it asks about older photos only when some are not on that server yet`() =
        runBlocking {
            assertEquals(null, backup.olderFor(paired("s")))
            photo("a.jpg", "2026-07-01T10:00:00Z", size = 5, content = "12345")
            photo("b.jpg", "2026-07-02T10:00:00Z", size = 3, content = "123")
            photo("c.jpg", "2026-07-02T10:00:00Z", album = "other")
            assertEquals(OlderPhotos(2, 8), backup.olderFor(paired("s")))
            assertEquals(null, backup.olderFor(paired(DEMO_ID)))
            on()
            withTimeout(20_000) { backup.run() }
            backup.turnOff()
            assertEquals(null, backup.olderFor(paired("s")))
            photo("d.jpg", "2026-07-03T10:00:00Z")
            assertEquals(1, backup.olderFor(paired("s"))?.count)
            backup.turnOn(paired("s"), onlyNew = true)
            backup.turnOff()
            assertEquals(null, backup.olderFor(paired("s")))
        }

    @Test
    fun `another folder is for the next photos, and nothing goes up twice`() {
        photo("a.jpg", "2026-07-01T10:00:00Z")
        runBlocking { backup.setFolder(paired("s"), listOf("Family", "Phone")) }
        on()
        run()
        runBlocking { backup.setFolder(paired("s"), listOf("Pictures")) }
        photo("b.jpg", "2026-07-02T10:00:00Z")
        run()
        assertEquals(listOf("Family/Phone/2026/07/a.jpg", "Pictures/2026/07/b.jpg"), uploads)
    }

    @Test
    fun `another folder during a pass waits for the photo on its way`() {
        repeat(3) { photo("$it.jpg", "2026-07-0${it + 1}T10:00:00Z") }
        on()
        val asked = scheduled
        refuse = {
            if (uploads.isEmpty()) runBlocking { backup.setFolder(paired("s"), listOf("New")) }
            null
        }
        run()
        assertEquals(listOf("$july/2.jpg", "New/2026/07/1.jpg", "New/2026/07/0.jpg"), uploads)
        assertEquals(asked, scheduled)
    }

    @Test
    fun `a folder's name is taken as typed or not at all`() {
        assertEquals(listOf("Photos", "My phone"), PhotoBackup.folderNamed(" /Photos / My phone/ "))
        for (bad in listOf("", "/", "a//b", "a/..", ".", "a:b", "a\\b", "a.", "x/.Larder-1")) {
            assertEquals(bad, null, PhotoBackup.folderNamed(bad))
        }
    }

    @Test
    fun `a list cut off in the middle of a line keeps the rest`() {
        val photos = List(3) { Photo("u$it", "$it.jpg", 5, 1, 1) }
        BackedUp(list).add(photos[0])
        list.appendText("5 1 1.j")
        BackedUp(list).add(photos[2])
        val had = BackedUp(list)
        assertEquals(listOf(true, false, true), photos.map { it in had })
    }

    @Test
    fun `albums with the same name or none are told apart by where they are`() {
        val albums = listOf("Camera", "Camera", "", "Chat").mapIndexed { i, name -> Album("$i", name, 1, false) }
        val told = AndroidPhotoLibrary.told(albums, mapOf("0" to "/a/Camera", "1" to "/b/Camera", "2" to "/a"))
        assertEquals(listOf("Camera (/a/Camera)", "Camera (/b/Camera)", "/a", "Chat"), told.map { it.name })
    }

    @Test
    fun `names are made fit for every kind of computer`() {
        assertEquals("a_b_c", PhotoBackup.safeName("a/b:c. "))
        assertEquals("_", PhotoBackup.safeName(".."))
    }

    private class FakeLibrary : PhotoLibrary {
        private val photos = mutableListOf<Pair<String, Photo>>()
        private val contents = mutableMapOf<String, String>()
        val unreadable = mutableSetOf<String>()
        var access = LibraryAccess.Full

        fun add(
            unnumbered: Photo,
            content: String,
            album: String,
        ): Photo {
            val photo = unnumbered.copy(uri = "photo-${photos.size}")
            photos += album to photo
            contents[photo.uri] = content
            return photo
        }

        override fun access() = access

        override fun albums() = emptyList<Album>()

        override fun cameraAlbums() = setOf("camera")

        override fun photos(albums: Set<String>) =
            photos.filter { it.first in albums }.map { it.second }.sortedByDescending { it.taken }

        override fun open(uri: String): InputStream {
            val photo = photos.first { it.second.uri == uri }.second
            if (photo.name in unreadable) throw FileNotFoundException()
            return contents.getValue(uri).byteInputStream()
        }
    }

    @Test
    fun `the list remembers how much was uploaded, whatever the phone still has`() {
        BackedUp(list).add(Photo("u", "a.jpg", 40, 1, 1))
        BackedUp(list).add(Photo("v", "b b.jpg", 2, 1, 1))
        assertEquals(42L, BackedUp(list).bytes())
    }
}
