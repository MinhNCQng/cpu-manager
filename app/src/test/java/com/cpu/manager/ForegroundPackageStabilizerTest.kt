package com.cpu.manager

import com.cpu.manager.domain.usecase.ForegroundPackageStabilizer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ForegroundPackageStabilizerTest {

    private val ignored = setOf("com.android.systemui")

    @Test
    fun `confirms a package only after two observations spanning the settle window`() {
        val stabilizer = ForegroundPackageStabilizer(ignoredPackages = ignored, settleMs = 300L)

        assertNull(stabilizer.onObserved("com.game", 0L, confirmedPackage = null))
        assertNull(stabilizer.onObserved("com.game", 200L, confirmedPackage = null))
        assertEquals("com.game", stabilizer.onObserved("com.game", 500L, confirmedPackage = null))
    }

    @Test
    fun `ignores transient overlay packages`() {
        val stabilizer = ForegroundPackageStabilizer(ignoredPackages = ignored, settleMs = 300L)

        assertNull(stabilizer.onObserved("com.android.systemui", 0L, confirmedPackage = "com.game"))
        assertNull(stabilizer.onObserved("com.android.systemui", 1000L, confirmedPackage = "com.game"))
    }

    @Test
    fun `unchanged confirmed package is not re-emitted`() {
        val stabilizer = ForegroundPackageStabilizer(ignoredPackages = ignored, settleMs = 300L)

        assertNull(stabilizer.onObserved("com.game", 0L, confirmedPackage = "com.game"))
        assertNull(stabilizer.onObserved("com.game", 1000L, confirmedPackage = "com.game"))
    }

    @Test
    fun `switching apps requires fresh confirmation`() {
        val stabilizer = ForegroundPackageStabilizer(ignoredPackages = ignored, settleMs = 300L)

        assertNull(stabilizer.onObserved("com.second", 0L, confirmedPackage = "com.game"))
        assertNull(stabilizer.onObserved("com.third", 1000L, confirmedPackage = "com.game"))
        assertNull(stabilizer.onObserved("com.third", 1200L, confirmedPackage = "com.game"))
        assertEquals("com.third", stabilizer.onObserved("com.third", 1400L, confirmedPackage = "com.game"))
    }

    @Test
    fun `null observation never confirms`() {
        val stabilizer = ForegroundPackageStabilizer(ignoredPackages = ignored, settleMs = 300L)

        assertNull(stabilizer.onObserved("com.game", 0L, confirmedPackage = null))
        assertNull(stabilizer.onObserved(null, 1000L, confirmedPackage = null))
        assertNull(stabilizer.onObserved(null, 2000L, confirmedPackage = null))
    }
}
