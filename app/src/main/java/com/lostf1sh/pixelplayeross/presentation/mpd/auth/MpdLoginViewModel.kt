package com.lostf1sh.pixelplayeross.presentation.mpd.auth

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.work.ExistingWorkPolicy
import androidx.work.WorkManager
import com.lostf1sh.pixelplayeross.data.mpd.MpdRepository
import com.lostf1sh.pixelplayeross.data.mpd.model.MpdCredentials
import com.lostf1sh.pixelplayeross.data.worker.MpdSyncWorker
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject

sealed interface MpdLoginState {
    data object Idle : MpdLoginState
    data object Loading : MpdLoginState
    data class Success(val host: String) : MpdLoginState
    data class Error(val message: String) : MpdLoginState
}

@HiltViewModel
class MpdLoginViewModel @Inject constructor(
    private val repository: MpdRepository,
    private val workManager: WorkManager
) : ViewModel() {

    /** Settings from the last successful login, used to pre-fill the edit form. */
    val savedCredentials: MpdCredentials?
        get() = repository.savedCredentials

    private val _state = MutableStateFlow<MpdLoginState>(MpdLoginState.Idle)
    val state: StateFlow<MpdLoginState> = _state.asStateFlow()

    fun login(
        host: String,
        port: Int,
        password: String,
        streamPort: Int,
        streamPath: String
    ) {
        if (_state.value is MpdLoginState.Loading) return

        viewModelScope.launch {
            _state.value = MpdLoginState.Loading

            val result = repository.login(host, port, password, streamPort, streamPath)

            _state.value = result.fold(
                onSuccess = { loggedInHost ->
                    enqueueInitialSync()
                    MpdLoginState.Success(loggedInHost)
                },
                onFailure = { MpdLoginState.Error(it.message ?: "Login failed") }
            )
        }
    }

    private fun enqueueInitialSync() {
        workManager.enqueueUniqueWork(
            MpdSyncWorker.WORK_NAME_ALL,
            ExistingWorkPolicy.KEEP,
            MpdSyncWorker.startAllSync()
        )
    }

    fun clearError() {
        if (_state.value is MpdLoginState.Error) {
            _state.value = MpdLoginState.Idle
        }
    }
}
