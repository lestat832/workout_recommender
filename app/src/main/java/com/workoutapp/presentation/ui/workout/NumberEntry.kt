package com.workoutapp.presentation.ui.workout

import com.workoutapp.domain.usecase.parseLoad

/**
 * A number while it is being typed. [saved] is what the set holds now and [start] is what it held
 * when the field was opened, which comes back when the field is emptied again.
 */
data class NumberEntry(val text: String, val saved: Float, val start: Float) {
    /** Anything refused leaves the text as it was, so the screen always shows what is saved. */
    fun type(typed: String, decimals: Boolean, accepts: (Float) -> Boolean): NumberEntry {
        if (typed.isEmpty()) return copy(text = "", saved = start)
        val allowed = typed.length <= MAX_LENGTH && typed.all { it in '0'..'9' || decimals && (it == '.' || it == ',') }
        val number = parseLoad(typed)?.takeIf { allowed && accepts(it) } ?: return this
        return copy(text = typed, saved = number)
    }

    companion object {
        private const val MAX_LENGTH = 6

        /** Opens the field empty, so that typing replaces the number. */
        fun open(value: Float) = NumberEntry("", value, value)
    }
}
