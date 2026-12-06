// SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0
package org.mindone.snapcase.kumi

import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.mindone.snapcase.transport.CaseChannel
import org.mindone.snapcase.transport.CaseKind
import org.mindone.snapcase.transport.CasePort
import org.mindone.snapcase.transport.PermissionDeniedException

data class PresencePrompt(val tier: Int)

data class KumiState(
    val connected: Boolean = false,
    val device: DeviceInfo? = null,
    val audio: AudioStatus? = null,
    val output: OutputSettings? = null,
    val dsp: DspSettings? = null,
    val dspExtras: DspExtras? = null,
    val dacExtras: DacExtras? = null,
    val jackSettings: JackSettings? = null,
    val jackAutoStatus: JackAutoStatus? = null,
    val hwVolume: HwVolumeSettings? = null,
    val soundEngine: SoundEngineSettings? = null,
    val meters: AudioMeters? = null,
    val eqBase: EqBaseSettings? = null,
    val toneEq: ToneEqSettings? = null,
    val impedance: ImpedanceReport? = null,
    val measuringImpedance: Boolean = false,
    val testTonePlaying: Boolean = false,
    val mic: MicSettings? = null,
    val eqSlots: List<EqProfile?> = List(EqProfile.SLOTS) { null },
    val keymap: List<KeymapEntry> = emptyList(),
    val keyConfig: KeyConfig? = null,
    val mediaGestures: MediaGestures? = null,
    val holdSettings: HoldSettings? = null,
    val holdStatus: HoldStatus? = null,
    val macros: List<MacroProgram?> = List(KumiLimits.MACRO_SLOTS) { null },
    val combos: List<KeyCombo?> = List(KumiLimits.COMBO_SLOTS) { null },
    val keyboard: KeyboardStatus? = null,
    val slots: SlotTable? = null,
    val diagnostics: Diagnostics? = null,
    val telemetry: SystemTelemetry? = null,
    val events: EventMask? = null,
    val log: List<LogLine> = emptyList(),
    val keyEvents: List<KeyEvent> = emptyList(),
    val loading: Boolean = false,
    val error: String? = null,
    val errorKind: CaseError? = null,
    val errorBridgeKind: String? = null,
    val permissionDenied: Boolean = false,
    val presencePrompt: PresencePrompt? = null,
    val authStatus: AuthStatus? = null,
    val localHostFingerprint: String? = null,
    val unlockedUntil: Long = 0,
    val peek: WordBlock? = null,
    val developer: DeveloperResult? = null,
    val directRestore: DirectRestoreState? = null,
) {
    val ramOnly: Boolean
        get() = device?.capabilities?.let { !it.firmwareUpdate && !it.persistentSettings } == true && slots?.booted == null

    val keepsSettings: Boolean get() = device?.capabilities?.persistentSettings == true
}

sealed interface DeveloperResult {
    data class Poked(val address: Long, val value: Long) : DeveloperResult
    data class I2c(val bus: Int, val address: Int, val reply: I2cReply) : DeveloperResult
    data class Bench(val bench: AudioBench) : DeveloperResult
    data class Refused(val action: String, val error: CaseError, val raw: String) : DeveloperResult
}

data class ConfirmedLineOut(val simulated: Boolean, val lineOut: Boolean)

class KumiSession(
    private val scope: CoroutineScope,
    private val dispatcher: CoroutineDispatcher,
    private val bridge: KumiBridge,
    private val port: CasePort,
    private val flowBusy: () -> Boolean,
    private val onConnected: suspend () -> Unit = {},
    private val now: () -> Long = System::currentTimeMillis,
    private val hostKey: HostKeyProvider? = null,
    private val hostLabel: String = DEFAULT_HOST_LABEL,
    private val onSerialRotated: suspend (String, String) -> Unit = { _, _ -> },
    private val onDirectRestoreChanged: (DirectRestoreState?) -> Unit = {},
) : KumiAccess {
    private val _kind = MutableStateFlow(CaseKind.NONE)
    val kind: StateFlow<CaseKind> = _kind.asStateFlow()

    private val _state = MutableStateFlow(KumiState())
    val state: StateFlow<KumiState> = _state.asStateFlow()

    private val _liveMeters = MutableStateFlow<AudioMeters?>(null)
    val liveMeters: StateFlow<AudioMeters?> = _liveMeters.asStateFlow()

    private val _liveSpectrum = MutableStateFlow<AudioSpectrum?>(null)
    val liveSpectrum: StateFlow<AudioSpectrum?> = _liveSpectrum.asStateFlow()

    private val _confirmedLineOut = MutableStateFlow<ConfirmedLineOut?>(null)
    val confirmedLineOut: StateFlow<ConfirmedLineOut?> = _confirmedLineOut.asStateFlow()

    @Volatile private var spectrumSupported: Boolean = false

    private class EqSnapshot(val profile: EqProfile?)

    @Volatile private var client: KumiClient? = null
    @Volatile private var channel: CaseChannel? = null
    @Volatile private var connectedDeviceKey: String? = null
    @Volatile private var backgroundPaused: Boolean = false
    private val connecting = Mutex()
    private val eqJobs = ConcurrentHashMap<Int, Job>()
    private val eqBefore = ConcurrentHashMap<Int, EqSnapshot>()
    private val pendingMutations = AtomicInteger(0)
    private val audioMutationGen = AtomicLong(0)
    @Volatile private var toneJob: Job? = null
    @Volatile private var presenceJob: Job? = null

    val simulated: Boolean get() = port.simulated

    val isFlowBusy: Boolean get() = flowBusy()

    val isLiveConnected: Boolean get() = client != null && _state.value.connected && !flowBusy()

    fun dismissPresencePrompt() {
        presenceJob?.cancel()
        presenceJob = null
        _state.update { it.copy(presencePrompt = null) }
    }

    private fun requestPresence(tier: Int, retry: () -> Unit) {
        presenceJob?.cancel()
        _state.update { it.copy(loading = false, error = null, errorKind = null, errorBridgeKind = null, presencePrompt = PresencePrompt(tier)) }
        presenceJob = scope.launch(dispatcher) {
            repeat(PRESENCE_POLL_ATTEMPTS) {
                delay(PRESENCE_POLL_MS)
                val c = client ?: run {
                    _state.update { it.copy(presencePrompt = null) }
                    return@launch
                }
                val status = runCatching { c.presence() }.getOrNull()
                if (status != null && status.tier >= tier) {
                    _state.update { it.copy(presencePrompt = null) }
                    presenceJob = null
                    retry()
                    return@launch
                }
            }
            _state.update { it.copy(presencePrompt = null) }
            presenceJob = null
        }
    }

    fun setKeyEventsSubscribed(enabled: Boolean, allowReauth: Boolean = true): Job = scope.launch(dispatcher) {
        if (!enabled) {
            dismissPresencePrompt()
            _state.update { it.copy(keyEvents = emptyList()) }
        }
        val c = client ?: return@launch
        val mask = EventMask(keys = enabled, log = true, audio = false, uart = false)
        val result = runCatching { c.subscribe(mask) }
        result.onSuccess { granted -> _state.update { it.copy(events = granted) } }
        result.onFailure { error ->
            if (enabled && error is CaseErrorException && error.error == CaseError.PresenceRequired) {
                if (allowReauth && trySilentReauth(c)) {
                    setKeyEventsSubscribed(true, allowReauth = false)
                } else {
                    requestPresence(1) { setKeyEventsSubscribed(true, allowReauth = false) }
                }
            }
        }
    }

    fun enqueueBridgeCommand(command: String, value: Int): Boolean = synchronized(BRIDGE_STATE_LOCK) {
        if (!isLiveConnected) return false
        val st = _state.value
        when (command) {
            "toggle_eq" -> {
                val active = st.audio?.eqActive
                if (active != null) {
                    selectEq(null)
                } else {
                    val slot = st.eqSlots.indexOfFirst { it != null && it.bands.isNotEmpty() }.takeIf { it >= 0 } ?: 0
                    selectEq(slot)
                }
            }
            "select_eq" -> selectEq(value.takeIf { it in 0 until EqProfile.SLOTS })
            "cycle_crossfeed" -> {
                val cur = st.dsp ?: DspSettings()
                val modes = CrossfeedMode.entries
                val next = modes[(modes.indexOf(cur.crossfeed) + 1) % modes.size]
                setDsp(cur.copy(crossfeed = next))
            }
            "toggle_stay_awake" -> {
                val cur = st.dacExtras ?: DacExtras()
                setDacExtras(cur.copy(stayAwakeWhileActive = !cur.stayAwakeWhileActive))
            }
            "refresh" -> refresh()
            else -> return false
        }
        return true
    }

    fun refresh(): Job = scope.launch(dispatcher) { refreshNow() }

    suspend fun refreshOnDispatcher() = withContext(dispatcher) { refreshNow() }

    suspend fun refreshNow() {
        val kind = port.kind()
        _kind.value = kind
        if (flowBusy()) return
        if (kind != CaseKind.KUMI) {
            if (client != null || _state.value.connected) disconnect()
            if (_state.value.permissionDenied) _state.update { it.copy(permissionDenied = false, error = null, errorKind = null, errorBridgeKind = null) }
            return
        }
        val activeKey = port.deviceKey()
        if (client != null && connectedDeviceKey != null && activeKey != null && activeKey != connectedDeviceKey) {
            disconnect()
        }
        if (_state.value.permissionDenied) return
        val current = client ?: connect() ?: return
        if (backgroundPaused) {
            backgroundPaused = false
            loadAll(current)
        } else if (!_state.value.connected || _state.value.device == null) {
            loadAll(current)
        } else {
            poll(current)
        }
    }

    fun retry() {
        _state.update { it.copy(permissionDenied = false, error = null, errorKind = null, errorBridgeKind = null) }
        refresh()
    }

    override suspend fun client(): KumiClient? = client ?: connect(wait = true)

    override suspend fun reload() {
        client()?.let { loadAll(it) }
    }

    override suspend fun ensureAuthenticated() {
        val c = client() ?: return
        val status = authenticateSession(c)
        if (status != null) {
            _state.update { it.copy(authStatus = status, localHostFingerprint = hostKey?.identity()?.fingerprint) }
        }
    }

    override suspend fun awaitPresence(tier: Int): Boolean {
        presenceJob?.cancel()
        presenceJob = null
        _state.update { it.copy(loading = false, error = null, errorKind = null, errorBridgeKind = null, presencePrompt = PresencePrompt(tier)) }
        try {
            repeat(PRESENCE_POLL_ATTEMPTS) {
                delay(PRESENCE_POLL_MS)
                if (_state.value.presencePrompt == null) return false
                val c = client ?: return false
                val status = runCatching { c.presence() }.getOrNull()
                if (status != null && status.tier >= tier) {
                    return true
                }
            }
            return false
        } finally {
            _state.update { it.copy(presencePrompt = null) }
        }
    }

    override suspend fun awaitFlowPresence(
        tier: Int,
        minRemainingMs: Long,
        isCancelled: () -> Boolean,
        onTick: (Int, Int) -> Unit,
    ): PresenceOutcome {
        presenceJob?.cancel()
        presenceJob = null
        _state.update { it.copy(loading = false, error = null, errorKind = null, errorBridgeKind = null, presencePrompt = null) }
        val totalSec = ((FLOW_PRESENCE_ATTEMPTS * PRESENCE_POLL_MS) / 1000L).toInt().coerceAtLeast(1)
        var lastSec = -1
        for (attempt in 0 until FLOW_PRESENCE_ATTEMPTS) {
            if (isCancelled()) return PresenceOutcome.CANCELLED
            val remainingMs = (FLOW_PRESENCE_ATTEMPTS - attempt) * PRESENCE_POLL_MS
            val remainingSec = ((remainingMs + 999L) / 1000L).toInt().coerceIn(1, totalSec)
            if (remainingSec != lastSec) {
                lastSec = remainingSec
                onTick(remainingSec, totalSec)
            }
            val c = client ?: return PresenceOutcome.TIMED_OUT
            val status = runCatching { c.presence() }.getOrNull()
            val satisfied = status != null && status.tier >= tier &&
                (minRemainingMs <= 0L || status.tier != 2 || status.remainingMs >= minRemainingMs)
            if (satisfied) return PresenceOutcome.CONFIRMED
            delay(PRESENCE_POLL_MS)
        }
        return if (isCancelled()) PresenceOutcome.CANCELLED else PresenceOutcome.TIMED_OUT
    }

    private fun authenticateSession(c: KumiClient): AuthStatus? {
        val initial = runCatching { c.authStatus() }.getOrNull() ?: return null
        if (initial.sessionPaired || initial.hosts.isEmpty() || hostKey == null) return initial
        val challenge = runCatching { c.authChallenge() }.getOrNull() ?: return initial
        val signature = hostKey.signChallenge(challenge.nonceBytes) ?: return initial
        if (runCatching { c.authVerify(signature) }.isFailure) return initial
        return runCatching { c.authStatus() }.getOrNull() ?: initial
    }

    private fun trySilentReauth(c: KumiClient): Boolean {
        val status = authenticateSession(c) ?: return false
        _state.update { it.copy(authStatus = status, localHostFingerprint = hostKey?.identity()?.fingerprint) }
        return status.sessionPaired
    }

    fun pairThisPhone(): Job = scope.launch(dispatcher) {
        val c = client ?: return@launch
        val provider = hostKey ?: run {
            fail(IllegalStateException("Host key store is unavailable"))
            return@launch
        }
        val identity = provider.identity() ?: run {
            fail(IllegalStateException("Unable to derive host pairing key"))
            return@launch
        }
        val label = hostLabel.filter { it.code in 0x20..0x7E }.take(KumiLimits.HOST_LABEL_LEN).ifBlank { DEFAULT_HOST_LABEL }
        _state.update { it.copy(error = null, errorKind = null, errorBridgeKind = null) }
        runCatching {
            c.authPair(identity.pubkey, label)
            val status = c.authStatus()
            _state.update { it.copy(authStatus = status, localHostFingerprint = identity.fingerprint) }
        }.onFailure { error ->
            if (error is CaseErrorException && error.error == CaseError.PresenceRequired) {
                requestPresence(2) { pairThisPhone() }
            } else {
                fail(error)
            }
        }
    }

    fun revokeHost(slot: Int, allowReauth: Boolean = true): Job = scope.launch(dispatcher) {
        val c = client ?: return@launch
        _state.update { it.copy(error = null, errorKind = null, errorBridgeKind = null) }
        runCatching {
            c.authRevoke(slot)
            val status = c.authStatus()
            _state.update { it.copy(authStatus = status) }
        }.onFailure { error ->
            if (error is CaseErrorException && error.error == CaseError.PresenceRequired) {
                if (allowReauth && trySilentReauth(c)) {
                    revokeHost(slot, allowReauth = false)
                } else {
                    requestPresence(1) { revokeHost(slot, allowReauth = false) }
                }
            } else {
                fail(error)
            }
        }
    }

    fun unpairAllHosts(): Job = scope.launch(dispatcher) {
        val c = client ?: return@launch
        _state.update { it.copy(error = null, errorKind = null, errorBridgeKind = null) }
        runCatching {
            c.authUnpair()
            val status = c.authStatus()
            _state.update { it.copy(authStatus = status) }
        }.onFailure { error ->
            if (error is CaseErrorException && error.error == CaseError.PresenceRequired) {
                requestPresence(2) { unpairAllHosts() }
            } else {
                fail(error)
            }
        }
    }

    fun rotateSerial(allowReauth: Boolean = true): Job = scope.launch(dispatcher) {
        val c = client ?: return@launch
        val oldSerial = _state.value.device?.serialText
        _state.update { it.copy(error = null, errorKind = null, errorBridgeKind = null) }
        runCatching {
            c.rotateSerial()
            val device = c.deviceInfo()
            _state.update { it.copy(device = device) }
            val newSerial = device.serialText
            if (!oldSerial.isNullOrBlank() && !newSerial.isNullOrBlank() && oldSerial != newSerial) {
                onSerialRotated(oldSerial, newSerial)
            }
        }.onFailure { error ->
            if (error is CaseErrorException && error.error == CaseError.PresenceRequired) {
                if (allowReauth && trySilentReauth(c)) {
                    rotateSerial(allowReauth = false)
                } else {
                    requestPresence(1) { rotateSerial(allowReauth = false) }
                }
            } else {
                fail(error)
            }
        }
    }

    fun releaseForBackground() = runBlocking {
        USB_SESSION_MUTEX.withLock {
            synchronized(BRIDGE_STATE_LOCK) {
                if (flowBusy()) return@withLock
                eqJobs.values.forEach { it.cancel() }
                eqJobs.clear()
                eqBefore.clear()
                toneJob?.cancel()
                toneJob = null
                presenceJob?.cancel()
                presenceJob = null
                client = null
                connectedDeviceKey = null
                channel?.let { runCatching { it.close() } }
                channel = null
                runCatching { bridge.resetSession() }
                SnapLiveMirror.markBackground()
                spectrumSupported = false
                _liveMeters.value = null
                _liveSpectrum.value = null
                _confirmedLineOut.value = null
                backgroundPaused = true
                _state.update {
                    it.copy(
                        loading = false,
                        presencePrompt = null,
                        testTonePlaying = false,
                        measuringImpedance = false,
                    )
                }
            }
        }
    }

    override fun disconnect() = runBlocking {
        USB_SESSION_MUTEX.withLock {
            synchronized(BRIDGE_STATE_LOCK) {
                backgroundPaused = false
                eqJobs.values.forEach { it.cancel() }
                eqJobs.clear()
                eqBefore.clear()
                toneJob?.cancel()
                toneJob = null
                presenceJob?.cancel()
                presenceJob = null
                client = null
                connectedDeviceKey = null
                channel?.let { runCatching { it.close() } }
                channel = null
                runCatching { bridge.resetSession() }
                SnapLiveMirror.clear()
                spectrumSupported = false
                _liveMeters.value = null
                _liveSpectrum.value = null
                _confirmedLineOut.value = null
                _state.update {
                    KumiState(
                        log = it.log,
                        permissionDenied = it.permissionDenied,
                        error = it.error.takeIf { _ -> it.permissionDenied },
                        directRestore = it.directRestore,
                    )
                }
            }
        }
    }

    private suspend fun connect(wait: Boolean = false): KumiClient? {
        if (wait) connecting.lock() else if (!connecting.tryLock()) return null
        try {
            return USB_SESSION_MUTEX.withLock {
                client?.let { return@withLock it }
                val key = port.deviceKey()
                val opened = try {
                    port.openKumi()
                } catch (denied: PermissionDeniedException) {
                    backgroundPaused = false
                    _state.update {
                        it.copy(
                            connected = false,
                            device = null,
                            loading = false,
                            permissionDenied = true,
                            error = denied.message,
                            errorKind = null,
                        )
                    }
                    return@withLock null
                } catch (error: Exception) {
                    if (backgroundPaused) {
                        backgroundPaused = false
                        _state.update { it.copy(connected = false, device = null) }
                    }
                    fail(error)
                    return@withLock null
                }
                synchronized(BRIDGE_STATE_LOCK) {
                    channel = opened
                    connectedDeviceKey = key
                    KumiClient(bridge, opened, ::onTopic).also { client = it }
                }
            }
        } finally {
            connecting.unlock()
        }
    }

    private fun onTopic(message: TopicMessage) {
        when (message) {
            is TopicMessage.Audio -> _state.update { it.copy(audio = message.status) }
            is TopicMessage.Key -> _state.update { it.copy(keyEvents = (listOf(message.event) + it.keyEvents).take(KEY_EVENTS)) }
            is TopicMessage.Log -> _state.update { it.copy(log = (it.log + message.line).takeLast(LOG_LINES)) }
            is TopicMessage.Uart -> Unit
        }
    }

    private suspend fun loadAll(c: KumiClient) {
        _state.update { it.copy(loading = true, error = null, errorKind = null) }
        runCatching {
            val device = c.deviceInfo()
            if (!KumiClient.speaks(device.protocol)) {
                throw IllegalStateException("The case speaks protocol ${device.protocol}; this app needs protocol ${KumiClient.PROTOCOL} or newer")
            }
            val authStatus = authenticateSession(c)
            val localFingerprint = hostKey?.identity()?.fingerprint
            val caps = device.capabilities
            val readAudio = caps.audioOut || caps.persistentSettings
            val readEq = caps.parametricEq || caps.persistentSettings
            val slots = runCatching { c.slots() }.getOrNull()
            _state.update {
                it.copy(
                    connected = true,
                    device = device,
                    slots = slots,
                    authStatus = authStatus,
                    localHostFingerprint = localFingerprint,
                    loading = true,
                )
            }
            val output = if (readAudio) runCatching { c.output() }.getOrNull() else null
            val dsp = if (readAudio) runCatching { c.dsp() }.getOrNull() else null
            val dspExtras = if (readAudio) runCatching { c.dspExtras() }.getOrNull() else null
            val dacExtras = if (readAudio) runCatching { c.dacExtras() }.getOrNull() else null
            val jackSettings = if (readAudio) runCatching { c.jackSettings() }.getOrNull() else null
            val jackAutoStatus = if (readAudio) runCatching { c.jackAutoStatus() }.getOrNull() else null
            val hwVolume = if (readAudio) runCatching { c.hwVolume() }.getOrNull() else null
            val soundEngine = if (readAudio) runCatching { c.soundEngine() }.getOrNull() else null
            val mic = if (caps.audioIn) runCatching { c.mic() }.getOrNull() else null
            val eq = if (readEq) (0 until EqProfile.SLOTS).map { runCatching { c.eq(it) }.getOrNull() } else List(EqProfile.SLOTS) { null }
            val eqBase = if (readEq) runCatching { c.eqBase() }.getOrNull() else null
            val toneEq = if (readEq) runCatching { c.toneEq() }.getOrNull() else null
            val keymap = if (caps.keymap) (0 until KeymapEntry.LAYERS).flatMap { runCatching { c.keymap(it) }.getOrDefault(emptyList()) } else emptyList()
            val keyConfig = if (caps.keymap) runCatching { c.keyConfig() }.getOrNull() else null
            val mediaGestures = if (caps.keymap) runCatching { c.mediaGestures() }.getOrNull() else null
            val holdSettings = if (caps.keymap) runCatching { c.holdSettings() }.getOrNull() else null
            val holdStatus = if (caps.keymap) runCatching { c.holdStatus() }.getOrNull() else null
            val macros = if (caps.keymap) (0 until KumiLimits.MACRO_SLOTS).map { runCatching { c.macroSlot(it) }.getOrNull() } else List(KumiLimits.MACRO_SLOTS) { null }
            val combos = if (caps.keymap) (0 until KumiLimits.COMBO_SLOTS).map { runCatching { c.comboSlot(it) }.getOrNull() } else List(KumiLimits.COMBO_SLOTS) { null }
            val events = runCatching { c.subscribe(EventMask.APP) }.getOrNull()
            val audio = runCatching { c.audioStatus() }.getOrNull()
            val meters = if (caps.audioOut && audio?.stream != null) runCatching { c.audioMeters() }.getOrNull() else null
            val initialSpectrum = if (caps.audioOut) runCatching { c.audioSpectrum() }.getOrNull() else null
            spectrumSupported = initialSpectrum != null
            val keyboard = runCatching { c.keyboardStatus() }.getOrNull()
            val diagnostics = runCatching { c.diagnostics() }.getOrNull()
            val telemetry = runCatching { c.telemetry() }.getOrNull()
            _liveMeters.value = meters
            _liveSpectrum.value = initialSpectrum?.takeIf { audio?.stream != null }
            _state.update {
                it.copy(
                    connected = true, device = device, slots = slots, output = output, dsp = dsp, dspExtras = dspExtras,
                    dacExtras = dacExtras, jackSettings = jackSettings, jackAutoStatus = jackAutoStatus, hwVolume = hwVolume,
                    soundEngine = soundEngine, meters = meters, mic = mic, eqSlots = eq, eqBase = eqBase, toneEq = toneEq,
                    keymap = keymap, keyConfig = keyConfig, mediaGestures = mediaGestures, holdSettings = holdSettings,
                    holdStatus = holdStatus, macros = macros, combos = combos,
                    audio = audio, keyboard = keyboard, diagnostics = diagnostics, telemetry = telemetry, events = events,
                    authStatus = authStatus, localHostFingerprint = localFingerprint,
                    loading = false,
                )
            }
            SnapLiveMirror.update(_state.value)
            dacExtras?.let { _confirmedLineOut.value = ConfirmedLineOut(port.simulated, it.lineOut) }
            onConnected()
        }.onFailure(::fail)
    }

    private fun poll(c: KumiClient) {
        runCatching {
            val audioGenBefore = audioMutationGen.get()
            val audio = c.audioStatus()
            val keyboard = c.keyboardStatus()
            if (audio.stream == null) {
                _liveMeters.value = null
                _liveSpectrum.value = null
            }
            val subscribed = _state.value.events
            if (subscribed != null && (subscribed.keys || subscribed.uart)) {
                c.pollTopics()
            }
            val prev = _state.value
            val jackAutoStatus = if (prev.jackAutoStatus != null) runCatching { c.jackAutoStatus() }.getOrNull() else null
            val holdStatus = if (prev.holdStatus != null) runCatching { c.holdStatus() }.getOrNull() else null
            val dacExtras = if (prev.dacExtras != null && pendingMutations.get() == 0) runCatching { c.dacExtras() }.getOrNull() else null
            val preserveEq = audioMutationGen.get() != audioGenBefore || pendingMutations.get() > 0
            val mergedAudio = if (preserveEq && prev.audio != null) audio.copy(eqActive = prev.audio.eqActive) else audio
            val clearTransient = prev.error != null && prev.errorKind == null
            val applyDacExtras = dacExtras != null && pendingMutations.get() == 0
            if (prev.audio != mergedAudio || prev.keyboard != keyboard ||
                (jackAutoStatus != null && prev.jackAutoStatus != jackAutoStatus) ||
                (holdStatus != null && prev.holdStatus != holdStatus) ||
                (applyDacExtras && prev.dacExtras != dacExtras) ||
                clearTransient
            ) {
                _state.update {
                    val keepEq = audioMutationGen.get() != audioGenBefore || pendingMutations.get() > 0
                    val nextAudio = if (keepEq && it.audio != null) audio.copy(eqActive = it.audio.eqActive) else audio
                    val nextDacExtras = if (dacExtras != null && pendingMutations.get() == 0) dacExtras else it.dacExtras
                    it.copy(
                        audio = nextAudio,
                        keyboard = keyboard,
                        jackAutoStatus = jackAutoStatus ?: it.jackAutoStatus,
                        holdStatus = holdStatus ?: it.holdStatus,
                        dacExtras = nextDacExtras,
                        error = if (clearTransient) null else it.error,
                        errorBridgeKind = if (clearTransient) null else it.errorBridgeKind,
                    )
                }
                SnapLiveMirror.update(_state.value)
            }
            if (dacExtras != null && pendingMutations.get() == 0) {
                _confirmedLineOut.value = ConfirmedLineOut(port.simulated, dacExtras.lineOut)
            }
        }.onFailure(::fail)
    }

    fun pollMeters(): Job = scope.launch(dispatcher) { pollMetersNow() }

    suspend fun pollMetersNow() = withContext(dispatcher) {
        if (pendingMutations.get() > 0) return@withContext
        val c = client ?: return@withContext
        if (_state.value.audio?.stream == null) return@withContext
        runCatching { c.audioMeters() }.getOrNull()?.let { m -> _liveMeters.value = m }
        if (pendingMutations.get() > 0) return@withContext
        if (spectrumSupported) {
            runCatching { c.audioSpectrum() }.getOrNull()?.let { s -> _liveSpectrum.value = s }
        }
    }

    private fun fail(error: Throwable) {
        val bridgeKind = if (error is BridgeException) {
            if (error.failure.kind == "Link") {
                disconnect()
            } else if (error.failure.kind == "NoReply" || error.failure.kind == "Transport") {
                runCatching { bridge.resetSession() }
            }
            error.failure.kind
        } else {
            null
        }
        val kind = (error as? CaseErrorException)?.error
        _state.update {
            it.copy(
                loading = false,
                error = error.message ?: error.toString(),
                errorKind = kind,
                errorBridgeKind = bridgeKind,
            )
        }
    }

    private fun change(
        optimistic: (KumiState) -> KumiState,
        send: (KumiClient) -> Unit,
        retry: (() -> Unit)? = null,
        onSuccess: () -> Unit = {},
        recover: (KumiClient?) -> (KumiState) -> KumiState,
    ): Job {
        _state.update { optimistic(it).copy(error = null, errorKind = null, errorBridgeKind = null) }
        SnapLiveMirror.update(_state.value, _kind.value)
        pendingMutations.incrementAndGet()
        return scope.launch(dispatcher) {
            try {
                perform(send, retry, onSuccess, recover)
            } finally {
                pendingMutations.decrementAndGet()
            }
        }
    }

    private fun perform(
        send: (KumiClient) -> Unit,
        retry: (() -> Unit)? = null,
        onSuccess: () -> Unit = {},
        recover: (KumiClient?) -> (KumiState) -> KumiState,
    ) {
        val c = client
        var error = if (c == null) IllegalStateException("The case is not connected") else runCatching { send(c) }.exceptionOrNull()
        if (c != null && error is CaseErrorException && error.error == CaseError.PresenceRequired && trySilentReauth(c)) {
            error = runCatching { send(c) }.exceptionOrNull()
        }
        if (error != null) {
            _state.update(recover(c))
            SnapLiveMirror.update(_state.value, _kind.value)
            if (retry != null && error is CaseErrorException && error.error == CaseError.PresenceRequired) {
                requestPresence(1, retry)
            } else {
                fail(error)
            }
        } else {
            SnapLiveMirror.update(_state.value, _kind.value)
            onSuccess()
        }
    }

    private fun <T> reread(c: KumiClient?, read: (KumiClient) -> T, fallback: T): T =
        c?.let { runCatching { read(it) }.getOrNull() } ?: fallback

    fun setOutput(value: OutputSettings): Job {
        val before = _state.value.output
        return change({ it.copy(output = value) }, { it.setOutput(value) }, retry = { setOutput(value) }) { c ->
            val output = reread(c, KumiClient::output, before)
            return@change { s -> s.copy(output = output) }
        }
    }

    fun setDsp(value: DspSettings): Job {
        val before = _state.value.dsp
        return change({ it.copy(dsp = value) }, { it.setDsp(value) }) { c ->
            val dsp = reread(c, KumiClient::dsp, before)
            return@change { s -> s.copy(dsp = dsp) }
        }
    }

    fun setDspExtras(value: DspExtras): Job {
        val before = _state.value.dspExtras
        return change({ it.copy(dspExtras = value) }, { it.setDspExtras(value) }) { c ->
            val extras = reread(c, KumiClient::dspExtras, before)
            return@change { s -> s.copy(dspExtras = extras) }
        }
    }

    fun setEqBase(value: EqBaseSettings): Job {
        val before = _state.value.eqBase
        return change({ it.copy(eqBase = value) }, { it.setEqBase(value) }) { c ->
            val base = reread(c, KumiClient::eqBase, before)
            return@change { s -> s.copy(eqBase = base) }
        }
    }

    fun setToneEq(value: ToneEqSettings): Job {
        val before = _state.value.toneEq
        return change({ it.copy(toneEq = value) }, { it.setToneEq(value) }) { c ->
            val tone = reread(c, KumiClient::toneEq, before)
            return@change { s -> s.copy(toneEq = tone) }
        }
    }

    fun setMediaGestures(value: MediaGestures, onSuccess: () -> Unit = {}): Job {
        val before = _state.value.mediaGestures
        return change(
            { it.copy(mediaGestures = value) },
            { it.setMediaGestures(value) },
            retry = { setMediaGestures(value, onSuccess) },
            onSuccess = onSuccess,
        ) { c ->
            val gestures = reread(c, KumiClient::mediaGestures, before)
            return@change { s -> s.copy(mediaGestures = gestures) }
        }
    }

    fun setJackSettings(value: JackSettings): Job {
        val before = _state.value.jackSettings
        return change(
            { it.copy(jackSettings = value) },
            { c ->
                c.setJackSettings(value)
                runCatching { c.jackAutoStatus() }.getOrNull()?.let { st -> _state.update { it.copy(jackAutoStatus = st) } }
            },
            retry = { setJackSettings(value) },
        ) { c ->
            val jack = reread(c, KumiClient::jackSettings, before)
            return@change { s -> s.copy(jackSettings = jack) }
        }
    }

    fun setHwVolume(value: HwVolumeSettings): Job {
        val before = _state.value.hwVolume
        return change(
            { s ->
                s.copy(
                    hwVolume = value,
                    jackAutoStatus = s.jackAutoStatus?.copy(
                        effectiveHwVolumeCentiDb = minOf(value.hwVolumeCentiDb, s.jackAutoStatus.effectiveLimitCentiDb),
                    ),
                )
            },
            { c ->
                c.setHwVolume(value)
                runCatching { c.jackAutoStatus() }.getOrNull()?.let { st -> _state.update { it.copy(jackAutoStatus = st) } }
            },
            retry = { setHwVolume(value) },
        ) { c ->
            val vol = reread(c, KumiClient::hwVolume, before)
            return@change { s -> s.copy(hwVolume = vol) }
        }
    }

    fun setSoundEngine(value: SoundEngineSettings): Job {
        val before = _state.value.soundEngine
        return change({ it.copy(soundEngine = value) }, { it.setSoundEngine(value) }) { c ->
            val engine = reread(c, KumiClient::soundEngine, before)
            return@change { s -> s.copy(soundEngine = engine) }
        }
    }

    fun seedDirectRestore(value: DirectRestoreState?) {
        _state.update { if (it.directRestore == null) it.copy(directRestore = value) else it }
    }

    fun toggleDirectSource(): Job {
        val cur = _state.value
        val restore = cur.directRestore
        return if (KumiSoundPresets.DIRECT.config.matches(cur) && restore != null) {
            applySoundPresetInternal(
                config = restore.config,
                eqTarget = restore.eqActive,
                changeEq = true,
                toneEnabled = restore.toneEqEnabled,
                eqBaseEnabled = restore.eqBaseEnabled,
                nextDirectRestore = null,
            )
        } else {
            val captured = if (KumiSoundPresets.DIRECT.config.matches(cur)) restore else DirectRestoreState.capture(cur)
            applySoundPresetInternal(
                config = KumiSoundPresets.DIRECT.config,
                eqTarget = null,
                changeEq = true,
                toneEnabled = false,
                eqBaseEnabled = false,
                nextDirectRestore = captured,
            )
        }
    }

    fun applySoundPreset(config: SoundPresetConfig): Job {
        val cur = _state.value
        val restore = cur.directRestore
        return if (config.bypassEq) {
            toggleDirectSource()
        } else if (restore != null && KumiSoundPresets.DIRECT.config.matches(cur)) {
            applySoundPresetInternal(
                config = config,
                eqTarget = restore.eqActive,
                changeEq = true,
                toneEnabled = restore.toneEqEnabled,
                eqBaseEnabled = restore.eqBaseEnabled,
                nextDirectRestore = null,
            )
        } else {
            applySoundPresetInternal(
                config = config,
                eqTarget = null,
                changeEq = false,
                toneEnabled = null,
                eqBaseEnabled = null,
                nextDirectRestore = null,
            )
        }
    }

    private fun applySoundPresetInternal(
        config: SoundPresetConfig,
        eqTarget: Int?,
        changeEq: Boolean,
        toneEnabled: Boolean?,
        eqBaseEnabled: Boolean?,
        nextDirectRestore: DirectRestoreState?,
    ): Job {
        val before = _state.value
        val nextDsp = before.dsp?.copy(
            crossfeed = config.crossfeed,
            loudness = config.loudness,
            limiter = config.limiter,
        )
        val nextExtras = before.dspExtras?.copy(autoLevel = config.autoLevel)
        val nextEngine = before.soundEngine?.copy(
            dcPhase = config.dcPhase,
            vinyl = config.vinyl,
            vinylArmResonance = if (config.vinyl == VinylMode.Off) before.soundEngine.vinylArmResonance else config.vinylArmResonance,
            dsee = config.dsee,
            oversampling = config.oversampling,
        )
        val nextOutput = if (config.filter != null) before.output?.copy(filter = config.filter) else before.output
        val nextTone = if (toneEnabled != null) before.toneEq?.copy(enabled = toneEnabled) else before.toneEq
        val nextBase = if (eqBaseEnabled != null) before.eqBase?.copy(enabled = eqBaseEnabled) else before.eqBase
        val validEqTarget = if (changeEq) eqTarget?.takeIf { before.eqSlots.getOrNull(it) != null } else before.audio?.eqActive
        val eqNeedsWrite = changeEq && before.audio != null && before.audio.eqActive != validEqTarget
        if (eqNeedsWrite) audioMutationGen.incrementAndGet()
        return change(
            optimistic = { s ->
                s.copy(
                    dsp = nextDsp ?: s.dsp,
                    dspExtras = nextExtras ?: s.dspExtras,
                    soundEngine = nextEngine ?: s.soundEngine,
                    output = nextOutput ?: s.output,
                    toneEq = nextTone ?: s.toneEq,
                    eqBase = nextBase ?: s.eqBase,
                    audio = if (eqNeedsWrite) s.audio?.copy(eqActive = validEqTarget) else s.audio,
                    directRestore = nextDirectRestore,
                )
            },
            send = { c ->
                if (nextDsp != null && nextDsp != before.dsp) c.setDsp(nextDsp)
                if (nextExtras != null && nextExtras != before.dspExtras) c.setDspExtras(nextExtras)
                if (nextEngine != null && nextEngine != before.soundEngine) c.setSoundEngine(nextEngine)
                if (nextOutput != null && nextOutput != before.output) c.setOutput(nextOutput)
                if (nextTone != null && nextTone != before.toneEq) c.setToneEq(nextTone)
                if (nextBase != null && nextBase != before.eqBase) c.setEqBase(nextBase)
                if (eqNeedsWrite) c.selectEq(validEqTarget)
            },
            onSuccess = {
                onDirectRestoreChanged(nextDirectRestore)
            },
        ) { c ->
            val dsp = if (nextDsp != null) reread(c, KumiClient::dsp, before.dsp) else before.dsp
            val extras = if (nextExtras != null) reread(c, KumiClient::dspExtras, before.dspExtras) else before.dspExtras
            val engine = if (nextEngine != null) reread(c, KumiClient::soundEngine, before.soundEngine) else before.soundEngine
            val output = if (nextOutput != null) reread(c, KumiClient::output, before.output) else before.output
            val tone = if (nextTone != null) reread(c, KumiClient::toneEq, before.toneEq) else before.toneEq
            val base = if (nextBase != null) reread(c, KumiClient::eqBase, before.eqBase) else before.eqBase
            val audio = if (eqNeedsWrite) reread(c, KumiClient::audioStatus, before.audio) else before.audio
            return@change { s ->
                s.copy(
                    dsp = dsp,
                    dspExtras = extras,
                    soundEngine = engine,
                    output = output,
                    toneEq = tone,
                    eqBase = base,
                    audio = audio,
                    directRestore = before.directRestore,
                )
            }
        }
    }

    fun setHoldSettings(value: HoldSettings): Job {
        val before = _state.value.holdSettings
        return change({ it.copy(holdSettings = value) }, { it.setHoldSettings(value) }, retry = { setHoldSettings(value) }) { c ->
            val hold = reread(c, KumiClient::holdSettings, before)
            return@change { s -> s.copy(holdSettings = hold) }
        }
    }

    fun setHoldMode(mode: HoldMode): Job {
        val before = _state.value.holdStatus
        return change(
            { s -> s.copy(holdStatus = (s.holdStatus ?: HoldStatus()).copy(mode = mode)) },
            { c ->
                c.setHoldMode(mode)
                runCatching { c.holdStatus() }.getOrNull()?.let { st -> _state.update { it.copy(holdStatus = st) } }
            },
            retry = { setHoldMode(mode) },
        ) { c ->
            val status = reread(c, KumiClient::holdStatus, before)
            return@change { s -> s.copy(holdStatus = status) }
        }
    }

    suspend fun trySetHoldModeQuiet(mode: HoldMode, expectAutoHold: Boolean): QuietHoldResult = withContext(dispatcher) {
        if (flowBusy()) return@withContext QuietHoldResult.Failed
        val c = client ?: return@withContext QuietHoldResult.NoLiveSession
        val auth = runCatching { c.authStatus() }.getOrNull() ?: _state.value.authStatus
        if (auth != null && !auth.sessionPaired) {
            if (auth.hosts.isEmpty() || !trySilentReauth(c)) {
                return@withContext QuietHoldResult.Failed
            }
        }
        val current = runCatching { c.holdStatus().mode }.getOrNull() ?: _state.value.holdStatus?.mode
        if (mode == HoldMode.TransportOnly) {
            if (current == HoldMode.FullLock) return@withContext QuietHoldResult.SkippedManual
            if (current == HoldMode.TransportOnly) {
                return@withContext if (expectAutoHold) QuietHoldResult.Applied else QuietHoldResult.SkippedManual
            }
        } else if (mode == HoldMode.Off) {
            if (current == HoldMode.Off) return@withContext QuietHoldResult.Applied
            if (current != null && current != HoldMode.TransportOnly) return@withContext QuietHoldResult.SkippedManual
        }
        return@withContext try {
            c.setHoldMode(mode)
            val updated = runCatching { c.holdStatus() }.getOrNull() ?: (_state.value.holdStatus ?: HoldStatus()).copy(mode = mode)
            _state.update { it.copy(holdStatus = updated) }
            SnapLiveMirror.update(_state.value)
            QuietHoldResult.Applied
        } catch (error: BridgeException) {
            if (error.failure.kind == "Link") {
                disconnect()
                QuietHoldResult.NoLiveSession
            } else {
                if (error.failure.kind == "NoReply" || error.failure.kind == "Transport") {
                    runCatching { bridge.resetSession() }
                }
                QuietHoldResult.Failed
            }
        } catch (_: Exception) {
            QuietHoldResult.Failed
        }
    }

    fun setDacExtras(value: DacExtras, onSuccess: () -> Unit = {}): Job {
        val before = _state.value.dacExtras
        return change(
            { it.copy(dacExtras = value) },
            { c ->
                c.setDacExtras(value)
                runCatching { c.jackAutoStatus() }.getOrNull()?.let { st -> _state.update { it.copy(jackAutoStatus = st) } }
            },
            retry = { setDacExtras(value, onSuccess) },
            onSuccess = {
                onSuccess()
                _confirmedLineOut.value = ConfirmedLineOut(port.simulated, value.lineOut)
            },
        ) { c ->
            val extras = reread(c, KumiClient::dacExtras, before)
            return@change { s -> s.copy(dacExtras = extras) }
        }
    }

    fun measureImpedance(): Job = scope.launch(dispatcher) {
        val c = client ?: return@launch
        _state.update { it.copy(measuringImpedance = true, error = null, errorKind = null) }
        runCatching { c.measureImpedance() }
            .onSuccess { report ->
                val auto = runCatching { c.jackAutoStatus() }.getOrNull()
                _state.update { it.copy(impedance = report, jackAutoStatus = auto ?: it.jackAutoStatus, measuringImpedance = false) }
            }
            .onFailure { error ->
                _state.update { it.copy(measuringImpedance = false) }
                fail(error)
            }
    }

    fun playTestTone(request: TestToneRequest): Job {
        toneJob?.cancel()
        return scope.launch(dispatcher) {
            val c = client ?: return@launch
            val playing = request.frequencyHz > 0
            _state.update { it.copy(testTonePlaying = playing, error = null, errorKind = null) }
            runCatching { c.playTestTone(request) }
                .onSuccess {
                    if (playing) {
                        delay(request.durationMs.toLong() + 250L)
                        _state.update { it.copy(testTonePlaying = false) }
                    }
                }
                .onFailure { error ->
                    _state.update { it.copy(testTonePlaying = false) }
                    if (error is CaseErrorException && error.error == CaseError.PresenceRequired) {
                        requestPresence(1) { playTestTone(request) }
                    } else {
                        fail(error)
                    }
                }
        }.also { toneJob = it }
    }

    fun setKeyConfig(value: KeyConfig): Job {
        val before = _state.value.keyConfig
        return change({ it.copy(keyConfig = value) }, { it.setKeyConfig(value) }, retry = { setKeyConfig(value) }) { c ->
            val config = reread(c, KumiClient::keyConfig, before)
            return@change { s -> s.copy(keyConfig = config) }
        }
    }

    fun setMacro(slot: Int, program: MacroProgram): Job {
        val before = _state.value.macros
        val stored = program.takeIf { it.steps.isNotEmpty() }
        return change(
            { s -> s.copy(macros = s.macros.mapIndexed { i, p -> if (i == slot) stored else p }) },
            { it.setMacro(slot, program) },
            retry = { setMacro(slot, program) },
        ) { c ->
            val restored = reread(c, { it.macroSlot(slot) }, before.getOrNull(slot))
            return@change { s -> s.copy(macros = s.macros.mapIndexed { i, p -> if (i == slot) restored else p }) }
        }
    }

    fun setCombo(slot: Int, combo: KeyCombo?): Job {
        val before = _state.value.combos
        return change(
            { s -> s.copy(combos = s.combos.mapIndexed { i, item -> if (i == slot) combo else item }) },
            { it.setCombo(slot, combo) },
            retry = { setCombo(slot, combo) },
        ) { c ->
            val restored = reread(c, { it.comboSlot(slot) }, before.getOrNull(slot))
            return@change { s -> s.copy(combos = s.combos.mapIndexed { i, item -> if (i == slot) restored else item }) }
        }
    }

    fun confirmBoot(): Job = commandWithPresence(tier = 1) {
        it.confirmBoot()
        val slots = it.slots()
        _state.update { s -> s.copy(slots = slots) }
    }

    fun switchSlot(): Job = commandWithPresence(tier = 1) {
        it.reboot(RebootTarget.OtherSlot)
        disconnect()
    }

    fun refreshTelemetry(): Job = command {
        val telemetry = it.telemetry()
        _state.update { s -> s.copy(telemetry = telemetry) }
    }

    fun setMic(value: MicSettings): Job {
        val before = _state.value.mic
        return change({ it.copy(mic = value) }, { it.setMic(value) }) { c ->
            val mic = reread(c, KumiClient::mic, before)
            return@change { s -> s.copy(mic = mic) }
        }
    }

    fun editEq(slot: Int, profile: EqProfile, immediate: Boolean = false, activate: Boolean = false): Job {
        eqBefore.putIfAbsent(slot, EqSnapshot(_state.value.eqSlots.getOrNull(slot)))
        val audioBefore = if (activate) _state.value.audio else null
        if (activate) audioMutationGen.incrementAndGet()
        _state.update { s ->
            s.copy(
                eqSlots = s.eqSlots.replaced(slot, profile),
                audio = if (activate) s.audio?.copy(eqActive = slot) else s.audio,
                error = null,
                errorKind = null,
            )
        }
        SnapLiveMirror.update(_state.value, _kind.value)
        eqJobs[slot]?.cancel()
        val eager = immediate || activate
        if (eager) pendingMutations.incrementAndGet()
        return scope.launch(dispatcher) {
            var counted = eager
            try {
                if (!eager) {
                    delay(EQ_SETTLE_MS)
                    pendingMutations.incrementAndGet()
                    counted = true
                }
                val before = eqBefore.remove(slot)?.profile
                perform({ c ->
                    c.setEq(slot, profile)
                    if (activate) {
                        c.selectEq(slot)
                    }
                }) { c ->
                    val restored = reread(c, { it.eq(slot) }, before)
                    val restoredAudio = if (activate) reread(c, KumiClient::audioStatus, audioBefore) else null
                    return@perform { s ->
                        s.copy(
                            eqSlots = s.eqSlots.replaced(slot, restored),
                            audio = if (activate) restoredAudio else s.audio,
                        )
                    }
                }
            } finally {
                if (counted) {
                    pendingMutations.decrementAndGet()
                }
            }
        }.also { eqJobs[slot] = it }
    }

    fun selectEq(slot: Int?): Job {
        val before = _state.value.audio
        audioMutationGen.incrementAndGet()
        return change({ s -> s.copy(audio = s.audio?.copy(eqActive = slot)) }, { c ->
            c.selectEq(slot)
        }) { c ->
            val audio = reread(c, KumiClient::audioStatus, before)
            return@change { s -> s.copy(audio = audio) }
        }
    }

    fun setKey(entry: KeymapEntry): Job {
        val before = _state.value.keymap
        return change({ s -> s.copy(keymap = s.keymap.withEntry(entry)) }, { it.setKey(entry) }, retry = { setKey(entry) }) { c ->
            val layer = c?.let { runCatching { it.keymap(entry.layer) }.getOrNull() }
            return@change { s ->
                s.copy(keymap = if (layer != null) (s.keymap.filterNot { it.layer == entry.layer } + layer).sortedWith(KEY_ORDER) else before)
            }
        }
    }

    fun clearKeymap(): Job {
        val before = _state.value.keymap
        return change({ it.copy(keymap = emptyList()) }, { it.clearKeymap() }, retry = { clearKeymap() }) { c ->
            val keymap = reread(c, { client -> (0 until KeymapEntry.LAYERS).flatMap { client.keymap(it) } }, before)
            return@change { s -> s.copy(keymap = keymap) }
        }
    }

    fun applyKeymapPreset(preset: KumiKeymapPreset, replaceExisting: Boolean, allowReauth: Boolean = true): Job = scope.launch(dispatcher) {
        val c = client ?: return@launch
        if (!preset.valid) return@launch
        _state.update { it.copy(loading = true, error = null, errorKind = null) }
        runCatching {
            if (replaceExisting) {
                c.clearKeymap()
                for (slot in 0 until KumiLimits.COMBO_SLOTS) {
                    if (_state.value.combos.getOrNull(slot) != null) c.setCombo(slot, null)
                }
            }
            preset.entries.forEach { c.setKey(it) }
            val workingCombos = if (replaceExisting) {
                MutableList<KeyCombo?>(KumiLimits.COMBO_SLOTS) { null }
            } else {
                _state.value.combos.toMutableList()
            }
            preset.combos.forEach { combo ->
                val target = workingCombos.indexOfFirst {
                    it != null && ((it.keyA == combo.keyA && it.keyB == combo.keyB) || (it.keyA == combo.keyB && it.keyB == combo.keyA))
                }.takeIf { it >= 0 } ?: workingCombos.indexOfFirst { it == null }
                if (target in 0 until KumiLimits.COMBO_SLOTS) {
                    c.setCombo(target, combo)
                    workingCombos[target] = combo
                }
            }
            preset.config?.let { c.setKeyConfig(it) }
            val keymap = (0 until KeymapEntry.LAYERS).flatMap { runCatching { c.keymap(it) }.getOrDefault(emptyList()) }
            val combos = (0 until KumiLimits.COMBO_SLOTS).map { runCatching { c.comboSlot(it) }.getOrNull() }
            val config = runCatching { c.keyConfig() }.getOrNull()
            _state.update {
                it.copy(
                    keymap = keymap,
                    combos = combos,
                    keyConfig = config ?: it.keyConfig,
                    loading = false,
                )
            }
        }.onFailure { error ->
            if (error is CaseErrorException && error.error == CaseError.PresenceRequired) {
                if (allowReauth && trySilentReauth(c)) {
                    applyKeymapPreset(preset, replaceExisting, allowReauth = false)
                } else {
                    requestPresence(1) { applyKeymapPreset(preset, replaceExisting, allowReauth = false) }
                }
            } else {
                fail(error)
            }
        }
    }

    private fun command(action: (KumiClient) -> Unit): Job = scope.launch(dispatcher) {
        val c = client ?: return@launch
        runCatching { action(c) }.onFailure(::fail)
    }

    private fun commandWithPresence(
        tier: Int = 1,
        allowReauth: Boolean = true,
        action: (KumiClient) -> Unit,
    ): Job = scope.launch(dispatcher) {
        val c = client ?: return@launch
        runCatching { action(c) }.onFailure { error ->
            if (error is CaseErrorException && error.error == CaseError.PresenceRequired) {
                if (allowReauth && trySilentReauth(c)) {
                    commandWithPresence(tier, allowReauth = false, action = action)
                } else {
                    requestPresence(tier) { commandWithPresence(tier, allowReauth = false, action = action) }
                }
            } else {
                fail(error)
            }
        }
    }

    fun resetSettings(settingsScope: SettingsScope, allowReauth: Boolean = true): Job = scope.launch(dispatcher) {
        val c = client ?: return@launch
        runCatching {
            c.resetSettings(settingsScope)
            loadAll(c)
        }.onFailure { error ->
            if (error is CaseErrorException && error.error == CaseError.PresenceRequired) {
                if (allowReauth && trySilentReauth(c)) {
                    resetSettings(settingsScope, allowReauth = false)
                } else {
                    requestPresence(1) { resetSettings(settingsScope, allowReauth = false) }
                }
            } else {
                fail(error)
            }
        }
    }

    fun unlockDeveloper(seconds: Int): Job = command {
        it.devUnlock(seconds)
        _state.update { s -> s.copy(unlockedUntil = now() + seconds * 1000L) }
    }

    fun peek(address: Long, words: Int): Job = command {
        val block = it.devPeek(address, words)
        _state.update { s -> s.copy(peek = block) }
    }

    fun refreshDiagnostics(): Job = command {
        val diagnostics = it.diagnostics()
        _state.update { s -> s.copy(diagnostics = diagnostics) }
    }

    fun poke(address: Long, value: Long, mask: Long): Job = developer("dev/poke") { DeveloperResult.Poked(address, it.devPoke(address, value, mask)) }

    fun i2c(bus: Int, address: Int, write: List<Int>, read: Int): Job =
        developer("dev/i2c") { DeveloperResult.I2c(bus, address, it.devI2c(bus, address, write, read)) }

    fun audioBench(request: AudioBenchRequest): Job = developer("dev/audio") { DeveloperResult.Bench(it.audioBench(request)) }

    fun restartCase(): Job = commandWithPresence(tier = 1) {
        it.reboot(RebootTarget.Normal)
        disconnect()
    }

    private fun developer(action: String, run: (KumiClient) -> DeveloperResult): Job = scope.launch(dispatcher) {
        val c = client ?: return@launch
        try {
            val result = run(c)
            _state.update { s -> s.copy(developer = result) }
        } catch (refused: CaseErrorException) {
            _state.update { s -> s.copy(developer = DeveloperResult.Refused(action, refused.error, refused.raw)) }
        } catch (error: Exception) {
            fail(error)
        }
    }

    fun clearError() = _state.update { it.copy(error = null, errorKind = null, errorBridgeKind = null) }

    fun close() {
        disconnect()
    }

    companion object {
        internal val USB_SESSION_MUTEX = Mutex()
        private val BRIDGE_STATE_LOCK = Any()
        const val EQ_SETTLE_MS = 250L
        const val PRESENCE_POLL_MS = 350L
        private const val PRESENCE_POLL_ATTEMPTS = 180
        private const val FLOW_PRESENCE_ATTEMPTS = 172
        private const val KEY_EVENTS = 32
        private const val LOG_LINES = 200
        private const val DEFAULT_HOST_LABEL = "MindOne"
        private val KEY_ORDER = compareBy<KeymapEntry>({ it.layer }, { it.source })

        private fun List<EqProfile?>.replaced(slot: Int, profile: EqProfile?): List<EqProfile?> =
            mapIndexed { i, p -> if (i == slot) profile else p }

        private fun List<KeymapEntry>.withEntry(entry: KeymapEntry): List<KeymapEntry> {
            val rest = filterNot { it.layer == entry.layer && it.source == entry.source }
            return if (entry.action == KeyAction.Transparent) rest else (rest + entry).sortedWith(KEY_ORDER)
        }
    }
}
