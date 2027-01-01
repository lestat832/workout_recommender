package com.workoutapp.presentation.ui.workout

import com.workoutapp.domain.usecase.parseLoad

/**
 * A number while it is being typed. [saved] is what the set, or the fix of a finished set, holds now
 * and [start] is what it held when the field was opened, which comes back when the field is emptied again.
 */
data class NumberEntry(val text: String, val saved: Float, val start: Float) {
    /** Anything refused leaves the text as it was, so the screen always shows what is saved. */
    fun type(typed: String, decimals: Boolean): NumberEntry {
        // A lone dot or comma is the start of a number like .5, and no number yet.
        if (typed.isEmpty() || decimals && (typed == "." || typed == ",")) return copy(text = typed, saved = start)
        val allowed = typed.length <= MAX_LENGTH && typed.all { it in '0'..'9' || decimals && (it == '.' || it == ',') }
        val number = parseLoad(typed)?.takeIf { allowed } ?: return this
        return copy(text = typed, saved = number)
    }

    companion object {
        private const val MAX_LENGTH = 6

        /** Opens the field empty, so that typing replaces the number. */
        fun open(value: Float) = NumberEntry("", value, value)
    }
}
