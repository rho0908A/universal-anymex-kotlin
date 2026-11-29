package com.universalruntime.sync

import com.universalruntime.core.contract.UpstreamApi

object ContractDiffCalculator {

    fun diff(baseline: ContractFile?, surface: ApiSurface): ContractDiff {
        val required = UpstreamApi.requiredCalls.filter { it.required }.map {
            SdkRequirement(it.method, it.parameterCount, it.required, it.purpose)
        }
        val optional = UpstreamApi.optionalCalls.map {
            SdkRequirement(it.method, it.parameterCount, it.required, it.purpose)
        }
        val newMethods = surface.hostMethods

        if (baseline == null) {
            return ContractDiff(
                severity = ChangeSeverity.COMPATIBLE,
                added = newMethods.sorted(),
                removed = emptyList(),
                missingRequired = required.filter { !exists(newMethods, it.method, it.parameterCount) }
                    .map { "${it.method}/${it.parameterCount}" },
                changedRequired = emptyList(),
                newlyAvailableOptionalCalls = optional.filter { exists(newMethods, it.method, it.parameterCount) }
                    .map { "${it.method}/${it.parameterCount}" },
                removedOptionalCalls = emptyList(),
                notes = listOf("No baseline contract existed; this run creates it."),
            ).normalise(required)
        }

        val oldMethods = baseline.methods.toSet()
        val added = (newMethods - oldMethods).sorted()
        val removed = (oldMethods - newMethods).sorted()

        val missingRequired = mutableListOf<String>()
        val changedRequired = mutableListOf<String>()
        for (requirement in required) {
            val oldSignatures = signaturesFor(oldMethods, requirement.method, requirement.parameterCount)
            val newSignatures = signaturesFor(newMethods, requirement.method, requirement.parameterCount)
            if (newSignatures.isEmpty()) {
                missingRequired += "${requirement.method}/${requirement.parameterCount}"
            } else if (oldSignatures.isNotEmpty() && oldSignatures != newSignatures) {
                changedRequired +=
                    "${requirement.method}/${requirement.parameterCount}: " +
                    "was ${oldSignatures.joinToString()} now ${newSignatures.joinToString()}"
            }
        }

        val newlyAvailableOptional = optional
            .filter { exists(newMethods, it.method, it.parameterCount) && !exists(oldMethods, it.method, it.parameterCount) }
            .map { "${it.method}/${it.parameterCount} (${it.purpose})" }

        val removedOptional = optional
            .filter { !exists(newMethods, it.method, it.parameterCount) && exists(oldMethods, it.method, it.parameterCount) }
            .map { "${it.method}/${it.parameterCount} (${it.purpose})" }

        val severity = when {
            missingRequired.isNotEmpty() || changedRequired.isNotEmpty() -> ChangeSeverity.BREAKING
            removed.isNotEmpty() || removedOptional.isNotEmpty() -> ChangeSeverity.REVIEW
            else -> ChangeSeverity.COMPATIBLE
        }

        val notes = buildList {
            if (removed.isNotEmpty()) {
                add("${removed.size} upstream method(s) disappeared; they are not required by the SDK but the change needs a look.")
            }
            if (newlyAvailableOptional.isNotEmpty()) {
                add("New SDK capabilities are available upstream: ${newlyAvailableOptional.joinToString()}.")
            }
        }

        return ContractDiff(
            severity = severity,
            added = added,
            removed = removed,
            missingRequired = missingRequired,
            changedRequired = changedRequired,
            newlyAvailableOptionalCalls = newlyAvailableOptional,
            removedOptionalCalls = removedOptional,
            notes = notes,
        )
    }

    /** Fails loudly if a baseline itself lacks calls the SDK requires. */
    fun validateBaseline(contract: ContractFile) {
        val missing = UpstreamApi.requiredCalls
            .filter { it.required }
            .filter { !exists(contract.methods.toSet(), it.method, it.parameterCount) }
        check(missing.isEmpty()) {
            "Baseline contract already lacks required calls: ${missing.joinToString { "${it.method}/${it.parameterCount}" }}"
        }
    }

    private fun ContractDiff.normalise(required: List<SdkRequirement>): ContractDiff = this.copy(
        severity = when {
            missingRequired.isNotEmpty() -> ChangeSeverity.BREAKING
            else -> severity
        },
    )

    private fun signaturesFor(methods: Set<String>, name: String, parameterCount: Int): Set<String> =
        methods.filter { signature ->
            val parsed = MethodSignature.parse(signature) ?: return@filter false
            parsed.name == name && parsed.parameterCount == parameterCount
        }.toSet()

    private fun exists(methods: Set<String>, name: String, parameterCount: Int): Boolean =
        signaturesFor(methods, name, parameterCount).isNotEmpty()
}
