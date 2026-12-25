package com.cpu.manager.domain.usecase

/**
 * Debounces observed foreground packages so transient overlays (SystemUI, IME, launcher,
 * permission dialogs) never trigger profile switches. A new package must be observed on two
 * consecutive polls spanning at least [settleMs] before it is confirmed.
 */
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

    /**
     * Returns a newly confirmed foreground package that differs from [confirmedPackage],
     * or null while transitioning / when the package is ignored or unchanged.
     */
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
