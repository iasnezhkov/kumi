// SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0
package org.mindone.snapcase.ime

data class ImeSystemSnapshot(
    val kumiImeId: String?,
    val enabledImeIds: List<String>,
    val currentImeId: String?,
    val canWriteSecureSettings: Boolean,
    val auxiliaryImeIds: Set<String> = emptySet(),
    val otherHardwareKeyboardAttached: Boolean = false,
)

data class ImeAutoSwitchState(
    val enabled: Boolean,
    val savedPreviousImeId: String?,
    val lastAppliedAttached: Boolean?,
)

sealed interface ImeSwitchDecision {
    data object NoOp : ImeSwitchDecision

    data class UpdateTracking(
        val savedPreviousImeId: String?,
        val lastAppliedAttached: Boolean?,
    ) : ImeSwitchDecision

    data class SwitchToKumi(
        val kumiImeId: String,
        val savedPreviousImeId: String?,
    ) : ImeSwitchDecision

    data class RestorePrevious(
        val targetImeId: String?,
        val preferPrevious: Boolean,
        val useSecureSettings: Boolean,
        val useImeServiceFallback: Boolean,
    ) : ImeSwitchDecision
}

data class ImeSubtypeRef(
    val imeId: String,
    val index: Int,
    val isAuxiliary: Boolean = false,
    val mode: String? = "keyboard",
)

data class DetachedPassThroughTarget(
    val imeId: String,
    val subtypeIndex: Int?,
)

class DetachedPassThroughGuard(
    private val windowMs: Long = 2_000L,
    private val maxArmsInWindow: Int = 4,
    private val cooldownMs: Long = 2_500L,
) {
    private val armTimestamps = ArrayDeque<Long>()
    private var cooldownUntilMs: Long = 0L

    @Synchronized
    fun canArm(nowMs: Long): Boolean {
        if (cooldownUntilMs > 0L && nowMs < cooldownUntilMs) return false
        prune(nowMs)
        return armTimestamps.size < maxArmsInWindow
    }

    @Synchronized
    fun recordArm(nowMs: Long): Boolean {
        if (cooldownUntilMs > 0L && nowMs < cooldownUntilMs) return false
        prune(nowMs)
        if (armTimestamps.size >= maxArmsInWindow) {
            cooldownUntilMs = nowMs + cooldownMs
            return false
        }
        armTimestamps.addLast(nowMs)
        if (armTimestamps.size >= maxArmsInWindow) {
            cooldownUntilMs = nowMs + cooldownMs
        }
        return true
    }

    @Synchronized
    fun recordFailure(nowMs: Long) {
        cooldownUntilMs = nowMs + cooldownMs
    }

    @Synchronized
    fun reset() {
        armTimestamps.clear()
        cooldownUntilMs = 0L
    }

    private fun prune(nowMs: Long) {
        while (armTimestamps.isNotEmpty() && nowMs - armTimestamps.first() > windowMs) {
            armTimestamps.removeFirst()
        }
    }
}

object ImeAutoSwitchController {
    fun canonicalImeId(id: String?): String? {
        val trimmed = id?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val slash = trimmed.indexOf('/')
        if (slash <= 0 || slash == trimmed.lastIndex) return trimmed
        val pkg = trimmed.substring(0, slash)
        val cls = trimmed.substring(slash + 1)
        val fullCls = if (cls.startsWith(".")) "$pkg$cls" else cls
        return "$pkg/$fullCls"
    }

    fun sameIme(a: String?, b: String?): Boolean {
        val ca = canonicalImeId(a) ?: return false
        val cb = canonicalImeId(b) ?: return false
        return ca == cb
    }

    fun resolveEnabledImeId(targetId: String?, enabledIds: List<String>): String? {
        val canonical = canonicalImeId(targetId) ?: return null
        return enabledIds.firstOrNull { canonicalImeId(it) == canonical }
    }

    fun isAuxiliaryIme(id: String?, auxiliaryIds: Set<String>): Boolean {
        val canonical = canonicalImeId(id) ?: return false
        return auxiliaryIds.any { canonicalImeId(it) == canonical }
    }

    fun decide(
        attached: Boolean,
        state: ImeAutoSwitchState,
        system: ImeSystemSnapshot,
        forceSync: Boolean = false,
        liveDetach: Boolean = false,
    ): ImeSwitchDecision {
        if (!state.enabled) return ImeSwitchDecision.NoOp
        val onKumi = sameIme(system.currentImeId, system.kumiImeId)
        if (!forceSync && attached == state.lastAppliedAttached && !(liveDetach && !attached && onKumi)) {
            return ImeSwitchDecision.NoOp
        }

        val sanitizedSaved = state.savedPreviousImeId
            ?.takeUnless { sameIme(it, system.kumiImeId) || isAuxiliaryIme(it, system.auxiliaryImeIds) }

        if (attached) {
            val kumiId = resolveEnabledImeId(system.kumiImeId, system.enabledImeIds)
                ?: return ImeSwitchDecision.UpdateTracking(sanitizedSaved, true)

            if (sameIme(system.currentImeId, kumiId)) {
                return ImeSwitchDecision.UpdateTracking(sanitizedSaved, true)
            }

            val currentNonKumi = resolveEnabledImeId(system.currentImeId, system.enabledImeIds)
                ?.takeUnless { sameIme(it, kumiId) || isAuxiliaryIme(it, system.auxiliaryImeIds) }
            val previousToSave = currentNonKumi ?: sanitizedSaved

            return if (system.canWriteSecureSettings) {
                ImeSwitchDecision.SwitchToKumi(
                    kumiImeId = kumiId,
                    savedPreviousImeId = previousToSave,
                )
            } else {
                ImeSwitchDecision.UpdateTracking(
                    savedPreviousImeId = previousToSave,
                    lastAppliedAttached = true,
                )
            }
        }

        if (!onKumi) {
            return ImeSwitchDecision.UpdateTracking(
                savedPreviousImeId = null,
                lastAppliedAttached = false,
            )
        }

        if (system.otherHardwareKeyboardAttached) {
            return ImeSwitchDecision.UpdateTracking(
                savedPreviousImeId = sanitizedSaved,
                lastAppliedAttached = false,
            )
        }

        if (!liveDetach && state.lastAppliedAttached != true && sanitizedSaved == null) {
            return ImeSwitchDecision.UpdateTracking(
                savedPreviousImeId = null,
                lastAppliedAttached = false,
            )
        }

        val resolvedSaved = resolveEnabledImeId(sanitizedSaved, system.enabledImeIds)
        val nonKumiEnabled = system.enabledImeIds.filter { !sameIme(it, system.kumiImeId) }
        val fallbackOther = nonKumiEnabled.firstOrNull { !isAuxiliaryIme(it, system.auxiliaryImeIds) }
            ?: nonKumiEnabled.firstOrNull()
        val target = resolvedSaved ?: fallbackOther

        if (system.enabledImeIds.isNotEmpty() && target == null) {
            return ImeSwitchDecision.UpdateTracking(
                savedPreviousImeId = null,
                lastAppliedAttached = false,
            )
        }

        return when {
            resolvedSaved != null && system.canWriteSecureSettings -> ImeSwitchDecision.RestorePrevious(
                targetImeId = resolvedSaved,
                preferPrevious = false,
                useSecureSettings = true,
                useImeServiceFallback = false,
            )
            system.canWriteSecureSettings -> ImeSwitchDecision.RestorePrevious(
                targetImeId = fallbackOther,
                preferPrevious = true,
                useSecureSettings = true,
                useImeServiceFallback = true,
            )
            else -> ImeSwitchDecision.RestorePrevious(
                targetImeId = target,
                preferPrevious = resolvedSaved == null,
                useSecureSettings = false,
                useImeServiceFallback = true,
            )
        }
    }

    suspend fun executeRestore(
        targetImeId: String?,
        preferPrevious: Boolean,
        switchById: (String) -> Unit,
        switchToPrevious: () -> Boolean,
        switchToNext: () -> Boolean,
        leftKumi: () -> Boolean,
        awaitChange: suspend () -> Boolean,
    ): Boolean {
        if (leftKumi()) return true
        val target = targetImeId?.takeIf { it.isNotBlank() }
        if (!preferPrevious && target != null) {
            runCatching { switchById(target) }
            if (awaitChange()) return true
        }
        val switchedPrev = runCatching { switchToPrevious() }.getOrDefault(false)
        if (switchedPrev && (leftKumi() || awaitChange())) return true
        if (preferPrevious && target != null) {
            runCatching { switchById(target) }
            if (awaitChange()) return true
        }
        repeat(2) {
            val switchedNext = runCatching { switchToNext() }.getOrDefault(false)
            if (switchedNext && (leftKumi() || awaitChange())) return true
        }
        return leftKumi()
    }

    fun shouldPassThroughDetached(
        autoSwitchEnabled: Boolean?,
        editableInput: Boolean,
        restarting: Boolean,
        caseAttached: Boolean,
        otherHardwareKeyboardAttached: Boolean,
        anyCaseUsbPresent: Boolean,
        detachPending: Boolean,
        guardAllowsArm: Boolean,
        hasNonAuxVirtualIme: () -> Boolean,
    ): Boolean {
        if (autoSwitchEnabled != true || !editableInput || restarting) return false
        if (caseAttached || otherHardwareKeyboardAttached || anyCaseUsbPresent || detachPending) return false
        if (!guardAllowsArm) return false
        return hasNonAuxVirtualIme()
    }

    fun pickDetachedPassThroughTarget(
        kumiImeId: String?,
        enabledImeIds: List<String>,
        auxiliaryImeIds: Set<String> = emptySet(),
        subtypesByIme: Map<String, List<ImeSubtypeRef>> = emptyMap(),
        lastSubtypeImeId: String? = null,
        lastSubtypeIndex: Int? = null,
        savedPreviousImeId: String? = null,
    ): DetachedPassThroughTarget? {
        val nonAuxNonKumi = enabledImeIds.filter {
            !sameIme(it, kumiImeId) && !isAuxiliaryIme(it, auxiliaryImeIds)
        }
        if (nonAuxNonKumi.isEmpty()) return null

        fun keyboardSubtypesFor(imeId: String): List<ImeSubtypeRef> {
            val canonical = canonicalImeId(imeId) ?: return emptyList()
            val raw = subtypesByIme.entries
                .firstOrNull { canonicalImeId(it.key) == canonical }
                ?.value
                .orEmpty()
                .filter { !it.isAuxiliary }
            val keyboardOnly = raw.filter { it.mode == null || it.mode.equals("keyboard", ignoreCase = true) }
            return keyboardOnly.ifEmpty { raw }
        }

        val originIme = resolveEnabledImeId(lastSubtypeImeId, nonAuxNonKumi)
        if (originIme != null) {
            val subtypes = keyboardSubtypesFor(originIme)
            if (subtypes.size >= 2 && lastSubtypeIndex != null) {
                val pos = subtypes.indexOfFirst { it.index == lastSubtypeIndex }
                if (pos >= 0) {
                    val next = subtypes[(pos + 1) % subtypes.size]
                    return DetachedPassThroughTarget(imeId = originIme, subtypeIndex = next.index)
                }
            }
            if (nonAuxNonKumi.size >= 2) {
                val originIdx = nonAuxNonKumi.indexOfFirst { sameIme(it, originIme) }
                if (originIdx >= 0) {
                    val nextIme = nonAuxNonKumi[(originIdx + 1) % nonAuxNonKumi.size]
                    val nextSub = keyboardSubtypesFor(nextIme).firstOrNull()?.index
                    return DetachedPassThroughTarget(imeId = nextIme, subtypeIndex = nextSub)
                }
            }
            return DetachedPassThroughTarget(
                imeId = originIme,
                subtypeIndex = subtypes.firstOrNull()?.index,
            )
        }

        val preferred = resolveEnabledImeId(savedPreviousImeId, nonAuxNonKumi) ?: nonAuxNonKumi.first()
        val subtypes = keyboardSubtypesFor(preferred)
        if (subtypes.size >= 2 && lastSubtypeIndex != null) {
            val pos = subtypes.indexOfFirst { it.index == lastSubtypeIndex }
            if (pos >= 0) {
                val next = subtypes[(pos + 1) % subtypes.size]
                return DetachedPassThroughTarget(imeId = preferred, subtypeIndex = next.index)
            }
        }
        return DetachedPassThroughTarget(imeId = preferred, subtypeIndex = null)
    }

    suspend fun executeDetachedPassThrough(
        targetImeId: String,
        hasTargetSubtype: Boolean,
        switchByIdAndSubtype: () -> Unit,
        switchById: (String) -> Unit,
        switchToPrevious: () -> Boolean,
        leftKumi: () -> Boolean,
        awaitChange: suspend () -> Boolean,
    ): Boolean {
        if (leftKumi()) return true
        if (hasTargetSubtype) {
            runCatching { switchByIdAndSubtype() }
            if (awaitChange()) return true
        }
        if (targetImeId.isNotBlank()) {
            runCatching { switchById(targetImeId) }
            if (awaitChange()) return true
        }
        val switchedPrev = runCatching { switchToPrevious() }.getOrDefault(false)
        if (switchedPrev && (leftKumi() || awaitChange())) return true
        return leftKumi()
    }
}
