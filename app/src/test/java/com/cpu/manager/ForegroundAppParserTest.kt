package com.cpu.manager

import com.cpu.manager.data.foreground.ForegroundAppParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ForegroundAppParserTest {

    @Test
    fun `parses android 16 resumed activity line`() {
        val lines = listOf(
            "  ResumedActivity: ActivityRecord{28511827 u0 com.termux/.app.TermuxActivity t6263}",
        )
        assertEquals("com.termux", ForegroundAppParser.parsePackage(lines))
    }

    @Test
    fun `parses legacy mResumedActivity and topResumedActivity lines`() {
        assertEquals(
            "com.foo.bar",
            ForegroundAppParser.parsePackage(
                listOf("  mResumedActivity: ActivityRecord{123 u0 com.foo.bar/com.foo.bar.MainActivity t45}"),
            ),
        )
        assertEquals(
            "com.android.settings",
            ForegroundAppParser.parsePackage(
                listOf("topResumedActivity=ActivityRecord{abc u0 com.android.settings/.Settings t1}"),
            ),
        )
    }

    @Test
    fun `parses window focus lines`() {
        assertEquals(
            "com.example.app",
            ForegroundAppParser.parsePackage(
                listOf("  mCurrentFocus=Window{1a2b u0 com.example.app/com.example.app.Main}"),
            ),
        )
        assertEquals(
            "com.example.game",
            ForegroundAppParser.parsePackage(
                listOf("  mFocusedApp=ActivityRecord{3c4d u0 com.example.game/.GameActivity t9}"),
            ),
        )
    }

    @Test
    fun `ignores noise and null focus lines`() {
        val lines = listOf(
            "  mCurrentFocus=null",
            "  mFocusedApp=null",
            "some unrelated com.other/.Activity line",
        )
        assertNull(ForegroundAppParser.parsePackage(lines))
    }

    @Test
    fun `returns first keyword line containing a component`() {
        val lines = listOf(
            "  mCurrentFocus=null",
            "  mFocusedApp=ActivityRecord{1 u0 com.first/.Main t1}",
            "  mCurrentFocus=Window{2 u0 com.second/.Main}",
        )
        assertEquals("com.first", ForegroundAppParser.parsePackage(lines))
    }
}
