package com.workoutapp.presentation.ui.workout

import org.junit.Assert.assertEquals
import org.junit.Test

class NumberEntryTest {
    private fun enter(value: Float, vararg typed: String, decimals: Boolean = true, accepts: (Float) -> Boolean = { true }) =
        typed.fold(NumberEntry.open(value)) { entry, text -> entry.type(text, decimals, accepts) }

    private fun assertEntry(text: String, saved: Float, entry: NumberEntry) {
        assertEquals("text", text, entry.text)
        assertEquals("saved", saved, entry.saved)
    }

    @Test fun `typing replaces the number`() {
        assertEntry("6", 6f, enter(155f, "6"))
        assertEntry("60", 60f, enter(155f, "6", "60"))
    }

    @Test fun `deleting one digit keeps the rest`() = assertEntry("6", 6f, enter(155f, "6", "60", "6"))

    @Test fun `emptying the field brings the old number back`() {
        assertEntry("", 155f, enter(155f, "6", ""))
        assertEntry("", 155f, enter(155f, "6", "60", "6", ""))
        assertEntry("7", 7f, enter(155f, "6", "", "7"))
        assertEntry("", 155f, enter(155f, "6", "", "7", ""))
        assertEntry("", 8f, enter(8f, "1", "", decimals = false))
    }

    @Test fun `leaving the field empty keeps the number`() = assertEntry("", 155f, enter(155f))

    @Test fun `a weight may have one dot or comma`() {
        assertEntry("52.5", 52.5f, enter(155f, "5", "52", "52.", "52.5"))
        assertEntry("52,5", 52.5f, enter(155f, "5", "52", "52,", "52,5"))
        assertEntry("52.5", 52.5f, enter(155f, "52.5", "52.5."))
        assertEntry("52,5", 52.5f, enter(155f, "52,5", "52,5."))
    }

    @Test fun `reps are whole numbers`() {
        assertEntry("8", 8f, enter(10f, "8", "8.", decimals = false))
        assertEntry("8", 8f, enter(10f, "8", "8,", decimals = false))
    }

    @Test fun `anything too long or not a number is refused`() {
        assertEntry("123456", 123456f, enter(155f, "123456", "1234567"))
        assertEntry("5", 5f, enter(155f, "5", "5f", "-5", "1e5"))
    }

    @Test fun `a refused number is neither shown nor saved`() {
        val notZero: (Float) -> Boolean = { it > 0f }
        assertEntry("", 155f, enter(155f, "0", accepts = notZero))
        assertEntry("10", 10f, enter(155f, "10", "0", accepts = notZero))
    }
}
