package com.atvremote.app.data

/**
 * Android key codes used by the remote. Values match
 * `android.view.KeyEvent` constants (kept as plain ints so this file has no
 * Android dependency and the mapping can be unit-tested).
 *
 * Commands are ultimately delivered with `input keyevent <code>` through an
 * ADB shell on the TV box.
 */
object KeyCodes {
    const val UNKNOWN = 0
    const val HOME = 3
    const val BACK = 4
    const val CALL = 5
    const val ENDCALL = 6
    const val DPAD_UP = 19
    const val DPAD_DOWN = 20
    const val DPAD_LEFT = 21
    const val DPAD_RIGHT = 22
    const val DPAD_CENTER = 23
    const val VOLUME_UP = 24
    const val VOLUME_DOWN = 25
    const val POWER = 26
    const val CAMERA = 27
    const val CLEAR = 28

    // Letters KEYCODE_A..Z are contiguous: 29..54. Digits KEYCODE_0..9: 7..16.
    const val SPACE = 62
    const val ENTER = 66
    const val DEL = 67
    const val GRAVE = 68
    const val MINUS = 69
    const val EQUALS = 70
    const val LEFT_BRACKET = 71
    const val RIGHT_BRACKET = 72
    const val BACKSLASH = 73
    const val SEMICOLON = 74
    const val APOSTROPHE = 75
    const val SLASH = 76
    const val PERIOD = 56
    const val COMMA = 55

    const val TAB = 61
    const val ESCAPE = 111

    const val MENU = 82
    const val SEARCH = 84
    const val MEDIA_PLAY_PAUSE = 85
    const val MEDIA_STOP = 86
    const val MEDIA_NEXT = 93
    const val MEDIA_PREVIOUS = 92
    const val MEDIA_FAST_FORWARD = 90
    const val MEDIA_REWIND = 89
    const val MEDIA_PLAY = 126
    const val MEDIA_PAUSE = 127

    const val CHANNEL_UP = 166
    const val CHANNEL_DOWN = 167
    const val INFO = 165
    const val VOLUME_MUTE = 164

    const val APP_SWITCH = 187
    const val ASSIST = 219

    const val SHIFT_LEFT = 59
}

/** Maps a printable ASCII character to its KEYCODE_* value, for keyevent-mode typing. */
fun charToKeyCode(c: Char): Int? {
    return when (c) {
        in 'a'..'z' -> KeyCodes.CALL + 24 + (c - 'a') // CALL(5) + 24 = 29 == KEYCODE_A
        in 'A'..'Z' -> KeyCodes.CALL + 24 + (c - 'A')
        in '0'..'9' -> 7 + (c - '0')                  // KEYCODE_0 == 7
        ' ' -> KeyCodes.SPACE
        '\n' -> KeyCodes.ENTER
        '.' -> KeyCodes.PERIOD
        ',' -> KeyCodes.COMMA
        '-' -> KeyCodes.MINUS
        '=' -> KeyCodes.EQUALS
        '[' -> KeyCodes.LEFT_BRACKET
        ']' -> KeyCodes.RIGHT_BRACKET
        '\\' -> KeyCodes.BACKSLASH
        ';' -> KeyCodes.SEMICOLON
        '\'' -> KeyCodes.APOSTROPHE
        '/' -> KeyCodes.SLASH
        '`' -> KeyCodes.GRAVE
        else -> null
    }
}

/**
 * Minimal, safe shell quoting for commands we build from user input
 * (typed text, package names). Everything is single-quoted and embedded
 * single quotes are escaped the standard POSIX way.
 */
object ShellQuote {
    fun singleQuote(value: String): String =
        "'" + value.replace("'", "'\\''") + "'"

    private val PACKAGE_NAME_REGEX = Regex("^[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z0-9_]+)+$")

    /** True if [value] looks like an Android package name (e.g. com.example.app). */
    fun isValidPackageName(value: String): Boolean = PACKAGE_NAME_REGEX.matches(value.trim())

    /** Strips everything that could break out of a shell command typed into a text field. */
    fun sanitizePackageName(value: String): String = value.trim().filter { it.isLetterOrDigit() || it == '.' || it == '_' }
}
