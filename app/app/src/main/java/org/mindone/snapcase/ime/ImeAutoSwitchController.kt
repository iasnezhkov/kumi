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
}
