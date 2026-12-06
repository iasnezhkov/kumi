// SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0
package org.mindone.snapcase.kumi

import java.io.File
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.json.JSONObject
import org.mindone.snapcase.transport.CaseKind
import org.mindone.snapcase.transport.CasePort
import org.mindone.snapcase.transport.ReplugException
import org.mindone.snapcase.transport.ServiceMode

enum class FlowKind { INSTALL, UPDATE, RESTORE, RETURN }

enum class FlowStep { PREPARING, ENTERING_SERVICE, BACKING_UP, WRITING, RESTARTING, CONFIRMING, DONE, FAILED }

enum class FlowNotice {
    INSTALL_NOT_ENABLED,
    BACKUP_STALE,
    PRESENCE_REQUIRED;

    companion object {
        fun of(failure: BridgeFailure?): FlowNotice? = when {
            failure == null -> null
            failure.kind.startsWith("GateMissing") -> INSTALL_NOT_ENABLED
            failure.kind == "BackupStale" -> BACKUP_STALE
            failure.kind == "Case" && failure.detail == "PresenceRequired" -> PRESENCE_REQUIRED
            else -> null
        }

        fun of(error: Throwable): FlowNotice? = when {
            error is CaseErrorException && error.error == CaseError.PresenceRequired -> PRESENCE_REQUIRED
            error is BridgeException -> of(error.failure)
            else -> null
        }
    }
}

data class FlowPresenceWait(val tier: Int, val remainingSec: Int, val totalSec: Int)

enum class PresenceOutcome { CONFIRMED, CANCELLED, TIMED_OUT }

data class FlowState(
    val kind: FlowKind,
    val step: FlowStep,
    val progress: Float? = null,
    val label: String? = null,
    val target: KumiVersion? = null,
    val failure: BridgeFailure? = null,
    val error: String? = null,
    val resumable: Boolean = false,
    val replug: Boolean = false,
    val notice: FlowNotice? = null,
    val failedAt: FlowStep? = null,
    val presenceWait: FlowPresenceWait? = null,
) {
    val busy: Boolean get() = step != FlowStep.DONE && step != FlowStep.FAILED
}

interface FlowStore {
    fun stockBackup(): StoredBackup?
    fun stockBackups(): List<StoredBackup> = listOfNotNull(stockBackup())
    suspend fun saveStockBackup(backup: StoredBackup)
    suspend fun tagStockBackupSerial(sha256: String, caseSerial: String, path: String? = null) {}
    suspend fun setKumiSeen(seen: Boolean)
}

interface KumiAccess {
    suspend fun client(): KumiClient?
    fun disconnect()
    suspend fun reload()
    suspend fun ensureAuthenticated() {}
    suspend fun awaitPresence(tier: Int): Boolean = false
    suspend fun awaitFlowPresence(
        tier: Int,
        minRemainingMs: Long = 0L,
        isCancelled: () -> Boolean = { false },
        onTick: (Int, Int) -> Unit = { _, _ -> },
    ): PresenceOutcome = when {
        awaitPresence(tier) -> PresenceOutcome.CONFIRMED
        isCancelled() -> PresenceOutcome.CANCELLED
        else -> PresenceOutcome.TIMED_OUT
    }
}

class BackupStore(private val dir: File, private val now: () -> Long = System::currentTimeMillis) {
    fun newPath(demo: Boolean): String {
        dir.mkdirs()
        val stamp = STAMP.format(Instant.ofEpochMilli(now()))
        var file = File(dir, "${if (demo) DEMO_PREFIX else ""}$PREFIX$stamp$SUFFIX")
        var n = 1
        while (file.exists()) file = File(dir, "${if (demo) DEMO_PREFIX else ""}$PREFIX$stamp-${n++}$SUFFIX")
        return file.path
    }

    fun discard(path: String) {
        File(path).delete()
        File(path + PARTIAL).delete()
    }

    fun prune(keep: Collection<String>, demo: Boolean) {
        val kept = keep.map { File(it).canonicalFile }.toSet()
        dir.listFiles()?.filter { owned(it.name) && it.name.startsWith(DEMO_PREFIX) == demo && it.canonicalFile !in kept }?.forEach { it.delete() }
    }

    fun files(): List<File> = dir.listFiles()?.filter { owned(it.name) }?.sortedBy { it.name } ?: emptyList()

    private fun owned(name: String): Boolean =
        (name.startsWith(PREFIX) || name.startsWith(DEMO_PREFIX + PREFIX)) && (name.endsWith(SUFFIX) || name.endsWith(SUFFIX + PARTIAL))

    companion object {
        private const val PREFIX = "case-flash-"
        private const val DEMO_PREFIX = "demo-"
        private const val SUFFIX = ".bin"
        private const val PARTIAL = ".partial"
        private val STAMP = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss").withZone(ZoneOffset.UTC)
    }
}

class InstallFlow(
    private val scope: CoroutineScope,
    private val dispatcher: CoroutineDispatcher,
    private val bridge: KumiBridge,
    private val port: CasePort,
    private val service: ServiceMode,
    private val kumi: KumiAccess,
    private val store: FlowStore,
    private val backups: BackupStore,
    private val publicKey: () -> String,
    private val onFinished: (FlowKind) -> Unit = {},
    private val onFlashAudioFocus: (Boolean) -> Unit = {},
) {
    private class Pending(
        val kind: FlowKind,
        var lease: ServiceMode.Lease,
        var session: ServiceSession,
        val backup: StoredBackup,
        val pkg: ByteArray?,
        val exact: Boolean,
    ) {
        var from: Int? = null
        var written = false
        val resumable: Boolean get() = written || from != null
    }

    private val _state = MutableStateFlow<FlowState?>(null)
    val state: StateFlow<FlowState?> = _state.asStateFlow()

    @Volatile private var pending: Pending? = null

    val busy: Boolean get() = _state.value?.busy == true

    private val _missingGate = MutableStateFlow<String?>(null)
    val missingGate: StateFlow<String?> = _missingGate.asStateFlow()

    fun refreshGates(): String? {
        val missing = if (port.simulated || !bridge.available) {
            null
        } else {
            runCatching { gateOf(Replies.parse(bridge.installGates()).value) }.getOrElse { UNKNOWN_GATE }
        }
        _missingGate.value = missing
        return missing
    }

    fun install(pkg: FirmwarePackage) {
        if (busy) return
        val missing = refreshGates()
        if (missing != null) {
            pending?.let { stale -> scope.launch(dispatcher) { stale.lease.close() } }
            pending = null
            _state.value = FlowState(
                FlowKind.INSTALL, FlowStep.FAILED, target = pkg.version, failure = BridgeFailure("GateMissing($missing)"),
                error = "Installing Kumi needs the $missing hardware check", notice = FlowNotice.INSTALL_NOT_ENABLED,
            )
            return
        }
        start(FlowKind.INSTALL, pkg.version) { doInstall(pkg.bytes()) }
    }

    fun update(pkg: FirmwarePackage) = start(FlowKind.UPDATE, pkg.version) { doUpdate(pkg) }

    fun restoreStock(exact: Boolean) = start(FlowKind.RESTORE, null) { doRestore(exact) }

    fun returnToNormal() = start(FlowKind.RETURN, null) { doReturn() }

    fun resume() {
        val p = pending ?: return
        if (busy || !p.resumable) return
        _state.update { FlowState(p.kind, FlowStep.ENTERING_SERVICE, target = it?.target) }
        scope.launch(dispatcher) {
            if (!port.simulated) onFlashAudioFocus(true)
            try {
                runCatching {
                    p.lease.close()
                    p.lease = service.enter(SERVICE_WAIT_MS)
                    p.session = ServiceSession(bridge, p.lease)
                    writeAndRestart()
                }.onFailure { failed(p.kind, it) }
            } finally {
                if (!port.simulated) onFlashAudioFocus(false)
            }
        }
    }

    fun close() {
        if (busy) return
        val p = pending
        pending = null
        _state.value = null
        if (p != null) scope.launch(dispatcher) { p.lease.close() }
    }

    private class FlowCancelledException : Exception()

    @Volatile private var presenceCancelled = false

    fun cancelPresence() {
        presenceCancelled = true
    }

    fun closeNow() {
        presenceCancelled = true
        val p = pending
        pending = null
        _state.value = null
        p?.let { runCatching { it.lease.close() } }
    }

    private fun start(kind: FlowKind, target: KumiVersion?, block: suspend () -> Unit) {
        if (busy) return
        val stale = pending
        pending = null
        presenceCancelled = false
        _state.value = FlowState(kind, FlowStep.PREPARING, target = target)
        scope.launch(dispatcher) {
            if (!port.simulated) onFlashAudioFocus(true)
            try {
                stale?.lease?.close()
                runCatching { block() }.onFailure { err ->
                    if (err is FlowCancelledException) {
                        val p = pending
                        pending = null
                        p?.let { runCatching { it.lease.close() } }
                        _state.value = null
                        if (kind == FlowKind.UPDATE) {
                            runCatching { kumi.reload() }
                        }
                    } else {
                        failed(kind, err)
                    }
                }
            } finally {
                if (!port.simulated) onFlashAudioFocus(false)
            }
        }
    }

    private suspend fun waitForPresence(kind: FlowKind, step: FlowStep, tier: Int, minRemainingMs: Long = 0L): Boolean {
        presenceCancelled = false
        val totalSec = FLOW_PRESENCE_TOTAL_SEC
        _state.update { FlowState(kind, step, progress = null, target = it?.target, presenceWait = FlowPresenceWait(tier, totalSec, totalSec)) }
        return try {
            val outcome = kumi.awaitFlowPresence(
                tier = tier,
                minRemainingMs = minRemainingMs,
                isCancelled = { presenceCancelled },
            ) { rem, total ->
                _state.update { s ->
                    s?.takeIf { it.busy }?.copy(presenceWait = FlowPresenceWait(tier, rem, total))
                }
            }
            when (outcome) {
                PresenceOutcome.CONFIRMED -> true
                PresenceOutcome.CANCELLED -> throw FlowCancelledException()
                PresenceOutcome.TIMED_OUT -> false
            }
        } finally {
            _state.update { s -> s?.copy(presenceWait = null) }
        }
    }

    private fun step(kind: FlowKind, step: FlowStep, progress: Float? = null) {
        _state.update { FlowState(kind, step, progress, null, it?.target) }
    }

    private fun progress(kind: FlowKind, step: FlowStep): KumiProgress {
        var last = -1
        return KumiProgress { done, total, label ->
            val permille = if (total > 0) (done * 1000 / total).toInt() else 0
            if (permille != last) {
                last = permille
                _state.update { it?.copy(kind = kind, step = step, progress = permille / 1000f, label = label) }
            }
        }
    }

    private fun failed(kind: FlowKind, error: Throwable) {
        val failure = (error as? BridgeException)?.failure
        val p = pending
        if (p != null && !p.written && failure?.resume != null) p.from = failure.resume
        val resumable = p?.resumable == true
        if (p != null && !resumable) {
            pending = null
            p.lease.close()
        }
        _state.update {
            FlowState(
                kind, FlowStep.FAILED, target = it?.target, failure = failure, error = error.message ?: error.toString(),
                resumable = resumable, replug = error is ReplugException, notice = FlowNotice.of(error),
                failedAt = it?.step?.takeIf { s -> s != FlowStep.FAILED && s != FlowStep.DONE },
            )
        }
    }

    private fun checkIdentity(identity: ServiceIdentity) {
        if (!identity.chipMatches) throw BridgeException(BridgeFailure("Chip", "0x%08x".format(identity.chip)))
        if (!identity.jedec.lowercase().startsWith(FLASH_MANUFACTURER) || identity.capacity != FLASH_BYTES) {
            throw BridgeException(BridgeFailure("Flash", identity.jedec))
        }
    }

    private fun takeBackup(kind: FlowKind, session: ServiceSession): StoredBackup {
        step(kind, FlowStep.BACKING_UP, 0f)
        val path = backups.newPath(port.simulated)
        val info = try {
            session.backup(path, progress(kind, FlowStep.BACKING_UP))
        } catch (error: Exception) {
            backups.discard(path)
            throw error
        }
        return StoredBackup(path, info.sha256, info.stock, System.currentTimeMillis())
    }

    private suspend fun keepBackup(backup: StoredBackup, caseSerial: String? = null) {
        val valid = store.stockBackups().filter { File(it.path).isFile }
        val tagged = if (!caseSerial.isNullOrBlank() && backup.caseSerial == null) backup.copy(caseSerial = caseSerial) else backup
        val alreadyStored = valid.any {
            it.path == tagged.path ||
                (!tagged.caseSerial.isNullOrBlank() && it.caseSerial == tagged.caseSerial) ||
                (tagged.caseSerial.isNullOrBlank() && it.caseSerial.isNullOrBlank() && it.sha256 == tagged.sha256)
        }
        if (!port.simulated && tagged.stock == STOCK_HEAD && !alreadyStored) {
            store.saveStockBackup(tagged)
        }
        val keepPaths = buildList {
            valid.forEach { add(it.path) }
            add(tagged.path)
        }
        backups.prune(keepPaths, demo = port.simulated)
    }

    private suspend fun rebootToBootRom(kind: FlowKind, client: KumiClient) {
        try {
            client.reboot(RebootTarget.BootRom)
        } catch (err: CaseErrorException) {
            if (err.error != CaseError.PresenceRequired || !waitForPresence(kind, FlowStep.ENTERING_SERVICE, tier = 2)) throw err
            step(kind, FlowStep.ENTERING_SERVICE)
            client.reboot(RebootTarget.BootRom)
        }
    }

    private suspend fun leaveRamKumi() {
        val client = kumi.client() ?: throw IllegalStateException("The case is not connected")
        if (client.slots().booted != null) throw IllegalStateException("Kumi is already installed on this case; update it instead")
        rebootToBootRom(FlowKind.INSTALL, client)
        kumi.disconnect()
    }

    private suspend fun doInstall(pkg: ByteArray) {
        step(FlowKind.INSTALL, FlowStep.ENTERING_SERVICE)
        val start = port.kind()
        if (start == CaseKind.KUMI) leaveRamKumi()
        val fromStock = start == CaseKind.STOCK || start == CaseKind.KUMI
        val lease = service.enter(SERVICE_WAIT_MS, sendEntry = start == CaseKind.STOCK)
        try {
            val session = ServiceSession(bridge, lease)
            checkIdentity(session.identify())
            val backup = takeBackup(FlowKind.INSTALL, session)
            keepBackup(backup)
            if (backup.stock != STOCK_HEAD) throw BridgeException(BridgeFailure("NotStock"))
            pending = Pending(FlowKind.INSTALL, lease, session, backup, pkg, exact = false)
        } catch (error: Throwable) {
            lease.close()
            throw error
        }
        try {
            writeAndRestart()
        } catch (refused: BridgeException) {
            val p = pending
            if (p != null && !p.written && p.from == null && refused.failure.step == null) {
                pending = null
                if (FlowNotice.of(refused.failure) == FlowNotice.INSTALL_NOT_ENABLED) refreshGates()
                leaveUntouched(p, fromStock)
            }
            throw refused
        }
    }

    private suspend fun leaveUntouched(p: Pending, fromStock: Boolean) {
        if (!fromStock) {
            p.lease.close()
            return
        }
        step(FlowKind.INSTALL, FlowStep.RESTARTING)
        runCatching { p.session.reboot() }
        p.lease.close()
        service.awaitRuntime(RESTART_WAIT_MS)
    }

    private suspend fun doRestore(exact: Boolean) {
        step(FlowKind.RESTORE, FlowStep.ENTERING_SERVICE)
        var activeSerial: String? = null
        if (port.kind() == CaseKind.KUMI) {
            val client = kumi.client() ?: throw IllegalStateException("The case is not connected")
            activeSerial = runCatching { client.deviceInfo().serialText }.getOrNull()
            rebootToBootRom(FlowKind.RESTORE, client)
            kumi.disconnect()
        }
        val lease = service.enter(SERVICE_WAIT_MS, sendEntry = false)
        val stored: StoredBackup?
        try {
            val session = ServiceSession(bridge, lease)
            checkIdentity(session.identify())
            val valid = if (port.simulated) emptyList() else store.stockBackups().filter { File(it.path).isFile }
            stored = StoredBackup.selectForCase(valid, activeSerial)
            val first = stored ?: takeBackup(FlowKind.RESTORE, session).also { keepBackup(it, activeSerial) }
            pending = Pending(FlowKind.RESTORE, lease, session, first, null, exact = exact && first.stock == STOCK_HEAD)
        } catch (error: Throwable) {
            lease.close()
            throw error
        }
        try {
            writeAndRestart()
        } catch (refused: BridgeException) {
            val p = pending
            if (stored == null || p == null || p.written || p.from != null || refused.failure.kind !in STORED_BACKUP_REFUSALS) throw refused
            val fresh = takeBackup(FlowKind.RESTORE, p.session)
            keepBackup(fresh, activeSerial)
            pending = Pending(FlowKind.RESTORE, p.lease, p.session, fresh, null, exact = exact && fresh.stock == STOCK_HEAD)
            writeAndRestart()
        }
    }

    private suspend fun writeAndRestart() {
        val p = pending ?: return
        if (!p.written) {
            step(p.kind, FlowStep.WRITING, 0f)
            val from = p.from ?: 0
            when (p.kind) {
                FlowKind.INSTALL -> p.session.install(p.backup, requireNotNull(p.pkg), publicKey(), from, progress(p.kind, FlowStep.WRITING), port.simulator)
                FlowKind.RESTORE -> p.session.restoreStock(p.backup, p.exact, from, progress(p.kind, FlowStep.WRITING))
                FlowKind.UPDATE, FlowKind.RETURN -> throw IllegalStateException("${p.kind} does not write through service mode")
            }
            p.written = true
        }
        step(p.kind, FlowStep.RESTARTING)
        val rebootError = runCatching { p.session.reboot() }.exceptionOrNull()
        if (rebootError == null) {
            pending = null
            p.lease.close()
        }
        val expected = if (p.kind == FlowKind.INSTALL) CaseKind.KUMI else CaseKind.STOCK
        val back = service.awaitRuntime(if (rebootError == null) RESTART_WAIT_MS else REBOOT_GRACE_MS)
        if (back == null) throw rebootError ?: ReplugException("The case did not come back after the restart")
        if (rebootError != null) {
            pending = null
            p.lease.close()
        }
        if (back != expected) throw IllegalStateException("The case came back with the ${back.name.lowercase()} firmware")
        arrived(back)
        if (p.kind == FlowKind.INSTALL && !port.simulated) {
            val serial = runCatching { kumi.client()?.deviceInfo()?.serialText }.getOrNull()
            if (!serial.isNullOrBlank()) store.tagStockBackupSerial(p.backup.sha256, serial, p.backup.path)
        }
        step(p.kind, FlowStep.DONE, 1f)
        onFinished(p.kind)
    }

    private suspend fun arrived(kind: CaseKind) {
        store.setKumiSeen(kind == CaseKind.KUMI)
        if (kind == CaseKind.KUMI) kumi.reload()
    }

    private fun Throwable.isPresenceRequired(): Boolean =
        (this is CaseErrorException && error == CaseError.PresenceRequired) ||
            (this is BridgeException && failure.kind == "Case" && failure.detail == "PresenceRequired")

    private suspend fun doUpdate(pkg: FirmwarePackage) {
        kumi.ensureAuthenticated()
        val client = kumi.client() ?: throw IllegalStateException("The case is not connected")
        if (client.slots().running?.state != SlotState.Confirmed) {
            throw IllegalStateException("The running firmware is not confirmed yet; confirm or restart it before updating")
        }
        val currentPresence = runCatching { client.presence() }.getOrNull()
        val readyForWrite = currentPresence == null ||
            currentPresence.tier == 1 ||
            (currentPresence.tier >= 2 && currentPresence.remainingMs >= MIN_UPDATE_PRESENCE_MS)
        if (!readyForWrite && !waitForPresence(FlowKind.UPDATE, FlowStep.WRITING, tier = 1, minRemainingMs = MIN_UPDATE_PRESENCE_MS)) {
            throw CaseErrorException(CaseError.PresenceRequired)
        }
        step(FlowKind.UPDATE, FlowStep.WRITING, 0f)
        val written = try {
            client.update(pkg.bytes(), publicKey(), progress(FlowKind.UPDATE, FlowStep.WRITING))
        } catch (err: Exception) {
            if (err.isPresenceRequired() && waitForPresence(FlowKind.UPDATE, FlowStep.WRITING, tier = 1, minRemainingMs = MIN_UPDATE_PRESENCE_MS)) {
                step(FlowKind.UPDATE, FlowStep.WRITING, 0f)
                client.update(pkg.bytes(), publicKey(), progress(FlowKind.UPDATE, FlowStep.WRITING))
            } else {
                throw err
            }
        }
        step(FlowKind.UPDATE, FlowStep.RESTARTING)
        try {
            client.reboot(RebootTarget.Normal)
        } catch (err: Exception) {
            if (err.isPresenceRequired() && waitForPresence(FlowKind.UPDATE, FlowStep.RESTARTING, tier = 1)) {
                step(FlowKind.UPDATE, FlowStep.RESTARTING)
                client.reboot(RebootTarget.Normal)
            } else {
                throw err
            }
        }
        kumi.disconnect()
        if (!port.simulated) service.waitWhile(CaseKind.KUMI, REENUMERATE_MS)
        if (!service.waitFor(CaseKind.KUMI, RESTART_WAIT_MS)) throw ReplugException("The case did not come back after the update")
        step(FlowKind.UPDATE, FlowStep.CONFIRMING)
        kumi.ensureAuthenticated()
        val fresh = kumi.client() ?: throw IllegalStateException("The case did not reconnect")
        val running = fresh.slots().running
        val device = fresh.deviceInfo()
        val state = running?.state.takeIf { running?.slot == written.slot && device.firmware == pkg.version }
        if (state != SlotState.Trial && state != SlotState.Confirmed) {
            throw IllegalStateException("The case still runs ${device.firmware}; it kept the previous firmware")
        }
        if (state == SlotState.Trial) {
            try {
                fresh.confirmBoot()
            } catch (err: Exception) {
                if (err.isPresenceRequired() && waitForPresence(FlowKind.UPDATE, FlowStep.CONFIRMING, tier = 1)) {
                    step(FlowKind.UPDATE, FlowStep.CONFIRMING)
                    val refreshed = fresh.slots().running
                    if (refreshed?.slot == written.slot && refreshed.state == SlotState.Trial) {
                        fresh.confirmBoot()
                    } else if (refreshed?.slot != written.slot || refreshed.state != SlotState.Confirmed) {
                        throw err
                    }
                } else {
                    throw err
                }
            }
        }
        kumi.reload()
        step(FlowKind.UPDATE, FlowStep.DONE, 1f)
        onFinished(FlowKind.UPDATE)
    }

    private suspend fun doReturn() {
        step(FlowKind.RETURN, FlowStep.RESTARTING)
        val lease = service.enter(0, sendEntry = false)
        val rebootError = try {
            runCatching { ServiceSession(bridge, lease).reboot() }.exceptionOrNull()
        } finally {
            lease.close()
        }
        val back = service.awaitRuntime(if (rebootError == null) RESTART_WAIT_MS else REBOOT_GRACE_MS)
            ?: throw rebootError ?: ReplugException("The case did not leave service mode")
        arrived(back)
        step(FlowKind.RETURN, FlowStep.DONE, 1f)
        onFinished(FlowKind.RETURN)
    }

    companion object {
        const val SERVICE_WAIT_MS = 15_000L
        const val RESTART_WAIT_MS = 20_000L
        const val REENUMERATE_MS = 5_000L
        const val REBOOT_GRACE_MS = 8_000L
        const val FLASH_BYTES = 4L * 1024 * 1024
        const val MIN_UPDATE_PRESENCE_MS = 25_000L
        const val FLOW_PRESENCE_TOTAL_SEC = 60

        const val UNKNOWN_GATE = "Unknown"

        fun gateOf(reply: Any?): String? {
            val value = reply as? JSONObject ?: return UNKNOWN_GATE
            if (!value.has("missing")) return UNKNOWN_GATE
            return if (value.isNull("missing")) null else value.getString("missing")
        }
        private const val FLASH_MANUFACTURER = "c8"
        private const val STOCK_HEAD = "Head"
        private val STORED_BACKUP_REFUSALS = setOf("BackupMissing", "BackupChanged", "BackupSize", "StockMismatch", "NoStockInBackup")
    }
}
