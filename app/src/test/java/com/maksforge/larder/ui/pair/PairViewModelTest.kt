package com.maksforge.larder.ui.pair

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import com.maksforge.larder.demo.DemoServer
import com.maksforge.larder.server.FakeIdentities
import com.maksforge.larder.server.PairingLink
import com.maksforge.larder.server.ServerBook
import com.maksforge.larder.server.Servers
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.net.InetAddress
import java.net.ServerSocket
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread

@OptIn(ExperimentalCoroutinesApi::class)
class PairViewModelTest {
    @get:Rule val folder = TemporaryFolder()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val stranger = ServerSocket(0, 5, InetAddress.getByName("127.0.0.1"))
    private val visits = AtomicInteger()
    private val identities = FakeIdentities()

    @Before
    fun start() {
        Dispatchers.setMain(Dispatchers.Unconfined)
        thread(isDaemon = true) {
            runCatching {
                while (true) {
                    stranger.accept().close()
                    visits.incrementAndGet()
                }
            }
        }
    }

    @After
    fun stop() {
        stranger.close()
        scope.cancel()
        Dispatchers.resetMain()
    }

    private fun viewModel(askFirst: Boolean): PairViewModel {
        val file = folder.newFile("servers.preferences_pb").also { it.delete() }
        val book = ServerBook(PreferenceDataStoreFactory.create(scope = scope) { file })
        val link = PairingLink("PC", "k".repeat(43), "code", listOf("127.0.0.1:${stranger.localPort}"))
        return PairViewModel(
            link,
            "Phone",
            Servers(
                book,
                identities,
                scope,
                { _, _ -> },
                DemoServer(
                    File("unused"),
                    "Demo",
                ) {
                },
                endDemo = { },
            ),
            askFirst,
        )
    }

    @Test
    fun `a link from outside contacts nothing until the user agrees`() =
        runBlocking {
            val viewModel = viewModel(askFirst = true)
            Thread.sleep(300)
            assertEquals(PairStep.Confirm, viewModel.state.value.step)
            assertEquals(0, visits.get())
            assertEquals(emptySet<String>(), identities.known.keys)
            viewModel.start()
            viewModel.state.first { it.step == PairStep.Failed(PairFailure.Unreachable) }
            assertEquals(true, visits.get() > 0)
        }

    @Test
    fun `a link scanned in the app starts at once`() =
        runBlocking {
            val viewModel = viewModel(askFirst = false)
            viewModel.state.first { it.step == PairStep.Failed(PairFailure.Unreachable) }
            assertEquals(true, visits.get() > 0)
        }
}
