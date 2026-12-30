package com.workoutapp.presentation.viewmodel

import android.content.Context
import android.net.Uri
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.workoutapp.data.utils.HevyFormatException
import com.workoutapp.domain.usecase.HevyImportPlan
import com.workoutapp.domain.usecase.HevyImportResult
import com.workoutapp.domain.usecase.ImportFromHevyUseCase
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.io.IOException
import javax.inject.Inject

sealed interface HevyImportState {
    object Idle : HevyImportState
    data class Working(val message: String) : HevyImportState
    data class Preview(val plan: HevyImportPlan, val chosen: List<String> = emptyList()) : HevyImportState
    data class Done(val result: HevyImportResult) : HevyImportState
    data class Failed(val message: String) : HevyImportState
}

@HiltViewModel
class HevyImportViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val importFromHevy: ImportFromHevyUseCase
) : ViewModel() {
    private val _state = MutableStateFlow<HevyImportState>(HevyImportState.Idle)
    val state: StateFlow<HevyImportState> = _state.asStateFlow()

    fun open(uri: Uri) = run("Reading your workouts", "Something went wrong, so nothing was added.") {
        HevyImportState.Preview(importFromHevy.preview(read(uri)))
    }

    fun toggle(id: String) {
        val preview = _state.value as? HevyImportState.Preview ?: return
        _state.value = preview.copy(chosen = if (id in preview.chosen) preview.chosen - id else preview.chosen + id)
    }

    fun confirm() {
        val preview = _state.value as? HevyImportState.Preview ?: return
        run("Adding your workouts", "Something went wrong, so nothing was added.") {
            HevyImportState.Done(importFromHevy.save(preview.plan, preview.chosen))
        }
    }

    fun dismiss() {
        if (_state.value !is HevyImportState.Working) _state.value = HevyImportState.Idle
    }

    private fun run(working: String, failed: String, block: suspend () -> HevyImportState) {
        if (_state.value is HevyImportState.Working) return
        _state.value = HevyImportState.Working(working)
        viewModelScope.launch(Dispatchers.IO) {
            _state.value = try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: HevyFormatException) {
                HevyImportState.Failed(e.message ?: failed)
            } catch (e: Exception) {
                Log.e("FortisLupus", "Hevy import failed", e)
                HevyImportState.Failed(failed)
            }
        }
    }

    private fun read(uri: Uri): String = try {
        readText(uri)
    } catch (e: IOException) {
        throw HevyFormatException(UNREADABLE)
    } catch (e: SecurityException) {
        throw HevyFormatException(UNREADABLE)
    }

    private fun readText(uri: Uri): String {
        val stream = context.contentResolver.openInputStream(uri) ?: throw HevyFormatException(UNREADABLE)
        return stream.use {
            val text = StringBuilder()
            val buffer = CharArray(16 * 1024)
            val reader = it.reader()
            while (true) {
                val count = reader.read(buffer)
                if (count < 0) break
                text.append(buffer, 0, count)
                if (text.length > MAX_CHARS) throw HevyFormatException("This file is too big to be a Hevy export.")
            }
            text.toString()
        }
    }

    private companion object {
        const val UNREADABLE = "The file couldn't be read."

        // About ten times the size of three years of workouts.
        const val MAX_CHARS = 10_000_000
    }
}
