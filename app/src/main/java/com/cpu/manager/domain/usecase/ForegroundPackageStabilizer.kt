package com.cpu.manager.domain.usecase

class ForegroundPackageStabilizer(
    private val ignoredPackages: Set<String> = emptySet(),
    private val settleMs: Long = 300L,
) {
    private var candidate: String? = null
    private var candidateSinceMs: Long = 0L

    fun reset() {
        candidate = null
        candidateSinceMs = 0L
    }

    fun onObserved(observed: String?, nowMs: Long, confirmedPackage: String?): String? {
        if (observed.isNullOrBlank() || observed in ignoredPackages) return null
        if (observed == confirmedPackage) {
            candidate = null
            return null
        }
        if (observed != candidate) {
            candidate = observed
            candidateSinceMs = nowMs
            return null
        }
        if (nowMs - candidateSinceMs < settleMs) return null
        candidate = null
        return observed
    }
}
