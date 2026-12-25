package com.cpu.manager

import com.cpu.manager.domain.model.AppRule
import com.cpu.manager.ui.AppListItem
import com.cpu.manager.ui.screens.filterAndSortApps
import org.junit.Assert.assertEquals
import org.junit.Test

class AppsSortingTest {

    private val apps = listOf(
        AppListItem("com.alpha", "Alpha"),
        AppListItem("com.grab", "Grab"),
        AppListItem("com.beta", "Beta"),
        AppListItem("com.zeta", "Zeta"),
    )

    @Test
    fun `assigned apps are moved to the top and sorted by label`() {
        val rules = listOf(
            AppRule("com.grab", "Grab", "preset_battery_saver"),
            AppRule("com.zeta", "Zeta", "preset_performance"),
        )

        val result = filterAndSortApps(apps, rules, query = "")

        assertEquals(
            listOf("Grab", "Zeta", "Alpha", "Beta"),
            result.map { it.label },
        )
    }

    @Test
    fun `query filters within both groups keeping assigned apps first`() {
        val rules = listOf(
            AppRule("com.grab", "Grab", "preset_battery_saver"),
            AppRule("com.zeta", "Zeta", "preset_performance"),
        )

        assertEquals(
            listOf("Grab"),
            filterAndSortApps(apps, rules, query = "gra").map { it.label },
        )
        assertEquals(
            listOf("Zeta", "Beta"),
            filterAndSortApps(apps, rules, query = "eta").map { it.label },
        )
    }

    @Test
    fun `without rules apps stay alphabetical`() {
        val result = filterAndSortApps(apps, emptyList(), query = "")

        assertEquals(
            listOf("Alpha", "Beta", "Grab", "Zeta"),
            result.map { it.label },
        )
    }
}
