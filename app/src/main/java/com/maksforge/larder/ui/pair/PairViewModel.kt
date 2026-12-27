package com.maksforge.larder.ui.pair

import android.app.Application
import android.os.Build
import android.provider.Settings
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.maksforge.larder.MainApplication
import com.maksforge.larder.server.PairedServer
import com.maksforge.larder.server.PairingLink
import com.maksforge.larder.server.PairingState
import com.maksforge.larder.server.ServerApi
import com.maksforge.larder.server.ServerRefusal
import com.maksforge.larder.server.Servers
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException
import java.util.UUID

sealed interface PairStep {
    /** Nothing has been sent, not even to look for the server. */
    data object Confirm : PairStep

    data object Finding : PairStep

    data class Waiting(
        val number: String,
    ) : PairStep

    data object Paired : PairStep

    data class Failed(
        val why: PairFailure,
    ) : PairStep
}

enum class PairFailure { BadCode, Refused, Unreachable }

data class PairUiState(
    val serverName: String,
    val addresses: List<String>,
    val phoneName: String,
    val step: PairStep = PairStep.Confirm,
)

class PairViewModel(
    private val link: PairingLink,
    phoneName: String,
    private val servers: Servers,
    askFirst: Boolean,
) : ViewModel() {
    private val _state = MutableStateFlow(PairUiState(link.serverName, link.addresses, phoneName))
    val state: StateFlow<PairUiState> = _state.asStateFlow()

    private var attempt: Pair<String, ServerApi>? = null

    init {
        if (!askFirst) start()
    }

    fun start() {
        abandon()
        show(PairStep.Finding)
        viewModelScope.launch {
            val id = UUID.randomUUID().toString()
            val api = withContext(Dispatchers.IO) { servers.startPairing(id, link) }
            attempt = id to api
            val failure = pair(id, api) ?: return@launch
            abandon()
            show(PairStep.Failed(failure))
        }
    }

    private suspend fun pair(
        id: String,
        api: ServerApi,
    ): PairFailure? {
        val phoneName = _state.value.phoneName
        try {
            show(PairStep.Waiting(api.askToPair(link.code, phoneName)))
        } catch (e: ServerRefusal) {
            return PairFailure.BadCode
        } catch (e: IOException) {
            return PairFailure.Unreachable
        }
        while (true) {
            delay(POLL_MS)
            val state =
                try {
                    api.pairingState()
                } catch (e: IOException) {
                    // The owner may take minutes to approve, and one lost request must not end the wait.
                    continue
                }
            when (state) {
                PairingState.Waiting -> Unit
                PairingState.None -> return PairFailure.Refused
                PairingState.Paired -> {
                    val now = System.currentTimeMillis()
                    attempt = null
                    servers.finishPairing(
                        PairedServer(id, link.serverName, link.serverKeyHash, link.addresses, phoneName, now, now),
                        api,
                    )
                    show(PairStep.Paired)
                    return null
                }
            }
        }
    }

    private fun show(step: PairStep) {
        _state.value = _state.value.copy(step = step)
    }

    private fun abandon() {
        attempt?.let { (id, api) -> servers.abandonPairing(id, api) }
        attempt = null
    }

    override fun onCleared() = abandon()

    companion object {
        private const val POLL_MS = 1_500L

        fun factory(
            link: String,
            askFirst: Boolean,
        ): ViewModelProvider.Factory =
            viewModelFactory {
                initializer {
                    val app = this[APPLICATION_KEY] as MainApplication
                    val parsed = checkNotNull(PairingLink.parse(link))
                    PairViewModel(parsed, app.phoneName(), app.container.servers, askFirst)
                }
            }

        private fun Application.phoneName(): String =
            Settings.Global.getString(contentResolver, Settings.Global.DEVICE_NAME)?.takeIf { it.isNotBlank() }
                ?: Build.MODEL
    }
}
