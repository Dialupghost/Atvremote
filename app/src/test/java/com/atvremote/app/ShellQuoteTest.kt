package com.atvremote.app

import com.atvremote.app.data.KeyCodes
import com.atvremote.app.data.ShellQuote
import com.atvremote.app.data.charToKeyCode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ShellQuoteTest {

    @Test
    fun singleQuoteWrapsAndEscapes() {
        assertEquals("'hello world'", ShellQuote.singleQuote("hello world"))
        assertEquals("'it'\\''s'", ShellQuote.singleQuote("it's"))
        assertEquals("''", ShellQuote.singleQuote(""))
    }

    @Test
    fun packageValidation() {
        assertTrue(ShellQuote.isValidPackageName("com.google.android.youtube.tv"))
        assertTrue(ShellQuote.isValidPackageName("tv.plex"))
        assertFalse(ShellQuote.isValidPackageName("nodots"))
        assertFalse(ShellQuote.isValidPackageName("com.example.app; rm -rf /"))
        assertFalse(ShellQuote.isValidPackageName("com.example.app`id`"))
        assertFalse(ShellQuote.isValidPackageName(""))
    }

    @Test
    fun keyCodeMapping() {
        assertEquals(29, charToKeyCode('a'))
        assertEquals(54, charToKeyCode('z'))
        assertEquals(29, charToKeyCode('A'))
        assertEquals(7, charToKeyCode('0'))
        assertEquals(16, charToKeyCode('9'))
        assertEquals(KeyCodes.SPACE, charToKeyCode(' '))
        assertEquals(KeyCodes.ENTER, charToKeyCode('\n'))
        assertEquals(KeyCodes.PERIOD, charToKeyCode('.'))
        assertNull(charToKeyCode('€'))
    }
}
