// SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0
package org.mindone.snapcase.kumi

import org.json.JSONObject

object Requests {
    fun body(request: Any?): String = when (request) {
        null -> "null"
        is JSONObject -> request.toString()
        is String -> JSONObject.quote(request)
        else -> request.toString()
    }

    fun eqSlot(slot: Int): Int = slot

    fun eqUpdate(slot: Int, profile: EqProfile): JSONObject = JSONObject().put("slot", slot).put("profile", profile.toJson())

    fun eqSelection(slot: Int?): Int? = slot

    fun macroUpdate(slot: Int, program: MacroProgram): JSONObject = JSONObject().put("slot", slot).put("program", program.toJson())

    fun comboUpdate(slot: Int, combo: KeyCombo?): JSONObject = JSONObject().put("slot", slot).put("combo", combo?.toJson() ?: JSONObject.NULL)

    fun keymapPage(layer: Int, start: Int): JSONObject = JSONObject().put("layer", layer).put("start", start)

    fun peek(address: Long, words: Int): JSONObject = JSONObject().put("address", address).put("words", words)

    fun unlock(seconds: Int): JSONObject = JSONObject().put("seconds", seconds)

    fun poke(address: Long, value: Long, mask: Long): JSONObject = JSONObject().put("address", address).put("value", value).put("mask", mask)

    fun i2c(bus: Int, address: Int, write: List<Int>, read: Int): JSONObject =
        JSONObject().put("bus", bus).put("address", address).put("write", org.json.JSONArray(write)).put("read", read)

    fun pairHost(pubkey: List<Int>, label: String): JSONObject =
        JSONObject().put("pubkey", org.json.JSONArray(pubkey)).put("label", label)

    fun authVerify(signature: List<List<Int>>): JSONObject =
        JSONObject().put("signature", org.json.JSONArray(signature.map { org.json.JSONArray(it) }))
}

class KumiClient(private val bridge: KumiBridge, private val link: KumiLink, private val onTopic: (TopicMessage) -> Unit = {}) {

    private fun call(path: String, request: Any? = null): Any? {
        val reply = Replies.parse(bridge.call(link, path, Requests.body(request)))
        reply.topics.forEach(onTopic)
        return reply.value
    }

    private fun obj(value: Any?): JSONObject = value as? JSONObject ?: throw BridgeException(BridgeFailure("Malformed", value.toString()))

    private fun ack(path: String, request: Any? = null) {
        Replies.caseResult(call(path, request))
    }

    fun deviceInfo(): DeviceInfo = DeviceInfo.from(obj(call("device/info")))

    fun diagnostics(): Diagnostics = Diagnostics.from(obj(Replies.caseResult(call("system/diagnostics"))))

    fun telemetry(): SystemTelemetry = SystemTelemetry.from(obj(Replies.caseResult(call("system/telemetry"))))

    fun presence(): PresenceStatus = PresenceStatus.from(obj(call("system/presence")))

    fun authStatus(): AuthStatus = AuthStatus.from(obj(call("auth/status")))

    fun authPair(pubkey: List<Int>, label: String): Int =
        (Replies.caseResult(call("auth/pair", Requests.pairHost(pubkey, label))) as? Number)?.toInt()
            ?: throw BridgeException(BridgeFailure("Malformed", "auth/pair"))

    fun authChallenge(): AuthChallenge = AuthChallenge.from(obj(Replies.caseResult(call("auth/challenge"))))

    fun authVerify(signature: List<List<Int>>): Int =
        (Replies.caseResult(call("auth/verify", Requests.authVerify(signature))) as? Number)?.toInt()
            ?: throw BridgeException(BridgeFailure("Malformed", "auth/verify"))

    fun authRevoke(slot: Int) = ack("auth/revoke", slot)

    fun authUnpair() = ack("auth/unpair")

    fun rotateSerial(): List<Int>? = (Replies.caseResult(call("device/rotate-serial")) as? org.json.JSONArray)?.ints()

    fun subscribe(events: EventMask): EventMask = EventMask.from(obj(Replies.caseResult(call("events/subscribe", events.toJson()))))

    fun audioStatus(): AudioStatus = AudioStatus.from(obj(call("audio/status")))

    fun output(): OutputSettings = OutputSettings.from(obj(call("audio/output/get")))

    fun setOutput(value: OutputSettings) = ack("audio/output/set", value.toJson())

    fun dsp(): DspSettings = DspSettings.from(obj(call("audio/dsp/get")))

    fun setDsp(value: DspSettings) = ack("audio/dsp/set", value.toJson())

    fun dacExtras(): DacExtras = DacExtras.from(obj(call("audio/dac-extras/get")))

    fun setDacExtras(value: DacExtras) = ack("audio/dac-extras/set", value.toJson())

    fun measureImpedance(): ImpedanceReport = ImpedanceReport.from(obj(Replies.caseResult(call("audio/impedance"))))

    fun audioMeters(): AudioMeters = AudioMeters.from(obj(call("audio/meters")))

    fun audioSpectrum(): AudioSpectrum = AudioSpectrum.from(obj(call("audio/spectrum")))

    fun dspExtras(): DspExtras = DspExtras.from(obj(call("audio/dsp-extras/get")))

    fun setDspExtras(value: DspExtras) = ack("audio/dsp-extras/set", value.toJson())

    fun eqBase(): EqBaseSettings = EqBaseSettings.from(obj(call("audio/eq/base/get")))

    fun setEqBase(value: EqBaseSettings) = ack("audio/eq/base/set", value.toJson())

    fun toneEq(): ToneEqSettings = ToneEqSettings.from(obj(call("audio/eq/tone/get")))

    fun setToneEq(value: ToneEqSettings) = ack("audio/eq/tone/set", value.toJson())

    fun playTestTone(request: TestToneRequest) = ack("audio/test-tone", request.toJson())

    fun eq(slot: Int): EqProfile? = Replies.caseResult(call("audio/eq/get", Requests.eqSlot(slot)))?.let { EqProfile.from(obj(it)) }

    fun setEq(slot: Int, profile: EqProfile) = ack("audio/eq/set", Requests.eqUpdate(slot, profile))

    fun selectEq(slot: Int?) = ack("audio/eq/select", Requests.eqSelection(slot))

    fun mic(): MicSettings = MicSettings.from(obj(Replies.caseResult(call("audio/mic/get"))))

    fun setMic(value: MicSettings) = ack("audio/mic/set", value.toJson())

    fun jackSettings(): JackSettings = JackSettings.from(obj(call("audio/jack/get")))

    fun setJackSettings(value: JackSettings) = ack("audio/jack/set", value.toJson())

    fun jackAutoStatus(): JackAutoStatus = JackAutoStatus.from(obj(call("audio/jack/status")))

    fun hwVolume(): HwVolumeSettings = HwVolumeSettings.from(obj(call("audio/volume/get")))

    fun setHwVolume(value: HwVolumeSettings) = ack("audio/volume/set", value.toJson())

    fun soundEngine(): SoundEngineSettings = SoundEngineSettings.from(obj(call("audio/engine/get")))

    fun setSoundEngine(value: SoundEngineSettings) = ack("audio/engine/set", value.toJson())

    fun keymap(layer: Int): List<KeymapEntry> {
        val out = mutableListOf<KeymapEntry>()
        var start = 0
        var pages = 0
        while (start <= 0xFF && pages < 64 && out.size < 512) {
            pages += 1
            val chunk = KeymapChunk.from(obj(Replies.caseResult(call("keys/map/get", Requests.keymapPage(layer, start)))))
            out += chunk.entries.take(512 - out.size)
            if (!chunk.more || chunk.entries.isEmpty()) break
            val next = chunk.entries.last().source + 1
            if (next <= start) break
            start = next
        }
        return out
    }

    fun setKey(entry: KeymapEntry) = ack("keys/map/set", entry.toJson())

    fun clearKeymap() = ack("keys/map/clear")

    fun macroSlot(slot: Int): MacroProgram? = Replies.caseResult(call("keys/macro/get", slot))?.let { MacroProgram.from(obj(it)) }

    fun setMacro(slot: Int, program: MacroProgram) = ack("keys/macro/set", Requests.macroUpdate(slot, program))

    fun comboSlot(slot: Int): KeyCombo? = Replies.caseResult(call("keys/combo/get", slot))?.let { KeyCombo.from(obj(it)) }

    fun setCombo(slot: Int, combo: KeyCombo?) = ack("keys/combo/set", Requests.comboUpdate(slot, combo))

    fun keyConfig(): KeyConfig = KeyConfig.from(obj(call("keys/config/get")))

    fun setKeyConfig(value: KeyConfig) = ack("keys/config/set", value.toJson())

    fun mediaGestures(): MediaGestures = MediaGestures.from(obj(call("keys/media/get")))

    fun setMediaGestures(value: MediaGestures) = ack("keys/media/set", value.toJson())

    fun holdSettings(): HoldSettings = HoldSettings.from(obj(call("keys/hold/get")))

    fun setHoldSettings(value: HoldSettings) = ack("keys/hold/set", value.toJson())

    fun holdStatus(): HoldStatus = HoldStatus.from(obj(call("keys/hold/status")))

    fun setHoldMode(mode: HoldMode) = ack("keys/hold/mode", mode.name)

    fun keyboardStatus(): KeyboardStatus = KeyboardStatus.from(obj(call("keys/status")))

    fun resetSettings(scope: SettingsScope) = ack("settings/reset", scope.name)

    fun slots(): SlotTable = SlotTable.from(obj(call("system/slots")))

    fun reboot(target: RebootTarget) = ack("system/reboot", target.name)

    fun confirmBoot() = ack("system/confirm")

    fun devUnlock(seconds: Int) = ack("dev/unlock", Requests.unlock(seconds))

    fun devPeek(address: Long, words: Int): WordBlock = WordBlock.from(obj(Replies.caseResult(call("dev/peek", Requests.peek(address, words)))))

    fun devPoke(address: Long, value: Long, mask: Long): Long =
        (Replies.caseResult(call("dev/poke", Requests.poke(address, value, mask))) as? Number)?.toLong()
            ?: throw BridgeException(BridgeFailure("Malformed", "dev/poke"))

    fun devI2c(bus: Int, address: Int, write: List<Int>, read: Int): I2cReply =
        I2cReply.from(obj(Replies.caseResult(call("dev/i2c", Requests.i2c(bus, address, write, read)))))

    fun audioBench(request: AudioBenchRequest): AudioBench = AudioBench.from(obj(Replies.caseResult(call("dev/audio", request.toJson()))))

    fun pollTopics(maxFrames: Int = 8): List<TopicMessage> {
        val value = Replies.parse(bridge.pollTopics(link, maxFrames)).value
        val array = value as? org.json.JSONArray ?: return emptyList()
        return array.objects().mapNotNull { runCatching { TopicMessage.from(it) }.getOrNull() }.onEach(onTopic)
    }

    fun update(pkg: ByteArray, key: String, progress: KumiProgress?): SlotInfo =
        SlotInfo.from(obj(Replies.parse(bridge.update(link, pkg, key, progress)).value))

    companion object {
        const val PROTOCOL = 1

        fun speaks(caseProtocol: Int): Boolean = caseProtocol >= PROTOCOL
    }
}

class ServiceSession(private val bridge: KumiBridge, private val link: KumiLink) {
    fun identify(): ServiceIdentity = ServiceIdentity.from(obj(Replies.parse(bridge.identify(link)).value))

    fun backup(path: String, progress: KumiProgress?): BackupInfo = BackupInfo.from(obj(Replies.parse(bridge.backup(link, path, progress)).value))

    fun install(backup: StoredBackup, pkg: ByteArray, key: String, from: Int, progress: KumiProgress?, simulator: Long? = null) {
        val reply = if (simulator != null) {
            bridge.simInstall(simulator, backup.path, backup.sha256, pkg, key, from, progress)
        } else {
            bridge.install(link, backup.path, backup.sha256, pkg, key, from, progress)
        }
        Replies.parse(reply)
    }

    fun restoreStock(backup: StoredBackup, exact: Boolean, from: Int, progress: KumiProgress?) {
        Replies.parse(bridge.restoreStock(link, backup.path, backup.sha256, exact, from, progress))
    }

    fun reboot() {
        Replies.parse(bridge.rebootFromService(link))
    }

    private fun obj(value: Any?): JSONObject = value as? JSONObject ?: throw BridgeException(BridgeFailure("Malformed", value.toString()))
}

data class StoredBackup(
    val path: String,
    val sha256: String,
    val stock: String,
    val takenAt: Long,
    val caseSerial: String? = null,
) {
    fun serialize(): String = JSONObject()
        .put("path", path)
        .put("sha256", sha256)
        .put("stock", stock)
        .put("takenAt", takenAt)
        .apply { if (!caseSerial.isNullOrBlank()) put("caseSerial", caseSerial) }
        .toString()

    companion object {
        fun parse(text: String?): StoredBackup? = text?.let {
            runCatching {
                val j = JSONObject(it)
                StoredBackup(
                    path = j.getString("path"),
                    sha256 = j.getString("sha256"),
                    stock = j.getString("stock"),
                    takenAt = j.getLong("takenAt"),
                    caseSerial = j.optString("caseSerial", "").ifBlank { null },
                )
            }.getOrNull()
        }

        fun parseList(text: String?): List<StoredBackup> {
            if (text.isNullOrBlank()) return emptyList()
            return runCatching {
                val trimmed = text.trim()
                if (trimmed.startsWith("[")) {
                    val arr = org.json.JSONArray(trimmed)
                    buildList {
                        for (i in 0 until arr.length()) {
                            parse(arr.optJSONObject(i)?.toString())?.let(::add)
                        }
                    }
                } else {
                    listOfNotNull(parse(trimmed))
                }
            }.getOrDefault(emptyList())
        }

        fun serializeList(backups: List<StoredBackup>): String {
            val arr = org.json.JSONArray()
            backups.forEach { arr.put(JSONObject(it.serialize())) }
            return arr.toString()
        }

        fun selectForCase(backups: List<StoredBackup>, caseSerial: String?): StoredBackup? {
            if (backups.isEmpty()) return null
            if (!caseSerial.isNullOrBlank()) {
                return backups.firstOrNull { it.caseSerial == caseSerial }
                    ?: backups.singleOrNull { it.caseSerial == null }
            }
            return backups.singleOrNull()
        }
    }
}
