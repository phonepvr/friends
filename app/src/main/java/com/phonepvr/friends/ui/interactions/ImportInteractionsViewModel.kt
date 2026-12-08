package com.phonepvr.friends.ui.interactions

import android.net.Uri
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.phonepvr.friends.data.interactions.InteractionImportFile
import com.phonepvr.friends.data.interactions.InteractionImporter
import com.phonepvr.friends.domain.interactions.InteractionImportSummary
import com.phonepvr.friends.ui.navigation.Routes
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject

sealed interface ImportInteractionsState {
    data object Loading : ImportInteractionsState
    data class Preview(val source: String?, val summary: InteractionImportSummary) : ImportInteractionsState
    data object Importing : ImportInteractionsState
    data class Done(val summary: InteractionImportSummary) : ImportInteractionsState
    data class Error(val message: String) : ImportInteractionsState
}

/**
 * Drives the review screen for an interactions file, whether it was picked on
 * the Backup screen or opened/shared from another app. Nothing is written until
 * the user confirms, so another app can't add entries behind their back.
 */
@HiltViewModel
class ImportInteractionsViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    private val importer: InteractionImporter,
) : ViewModel() {

    private val sourceUri: Uri? =
        savedStateHandle.get<String>(Routes.IMPORT_INTERACTIONS_URI_ARG)
            ?.let { runCatching { Uri.parse(Uri.decode(it)) }.getOrNull() }

    private val _state = MutableStateFlow<ImportInteractionsState>(ImportInteractionsState.Loading)
    val state: StateFlow<ImportInteractionsState> = _state.asStateFlow()

    /** Kept between preview and confirm so the file is read only once. */
    private var file: InteractionImportFile? = null

    init {
        load()
    }

    private fun load() {
        val uri = sourceUri
        if (uri == null) {
            _state.value = ImportInteractionsState.Error("No file to open.")
            return
        }
        viewModelScope.launch {
            _state.value = runCatching {
                val parsed = importer.read(uri)
                file = parsed
                ImportInteractionsState.Preview(
                    source = parsed.source?.trim()?.takeIf { it.isNotEmpty() },
                    summary = importer.preview(parsed),
                )
            }.getOrElse { ImportInteractionsState.Error(it.message ?: "Couldn't read the file.") }
        }
    }

    fun confirmImport() {
        val parsed = file ?: return
        if (_state.value !is ImportInteractionsState.Preview) return
        _state.value = ImportInteractionsState.Importing
        viewModelScope.launch {
            _state.value = runCatching { importer.import(parsed) }.fold(
                onSuccess = { ImportInteractionsState.Done(it) },
                onFailure = { ImportInteractionsState.Error(it.message ?: "Import failed.") },
            )
        }
    }
}
