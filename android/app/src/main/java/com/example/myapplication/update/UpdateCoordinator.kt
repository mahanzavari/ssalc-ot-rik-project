package com.example.myapplication.update

import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import com.example.myapplication.R
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File

internal enum class CheckStatus { IDLE, CHECKING, CURRENT, AVAILABLE, ERROR }

internal sealed interface Transfer {
    data object Idle : Transfer
    data object Cancelling : Transfer
    data class Downloading(val percent: Int?) : Transfer
    data class Ready(val apk: File, val autoInstall: Boolean = true) : Transfer
    data class External(val apk: File) : Transfer
    data class Failed(val message: Int, val apk: File? = null) : Transfer
}

internal data class UpdateState(
    val installedVersion: Long,
    val release: UpdateRelease?,
    val check: CheckStatus = CheckStatus.IDLE,
    val awaitingForegroundCheck: Boolean = false,
    val foreground: Long = 0,
    val dismissedIn: Long? = null,
    val transfer: Transfer = Transfer.Idle
) {
    val requirement get() = release?.requirement(installedVersion)
    val blocksDashboard get() = awaitingForegroundCheck || requirement == UpdateRequirement.REQUIRED
    val showsOptional get() = !awaitingForegroundCheck && requirement == UpdateRequirement.OPTIONAL &&
        dismissedIn != foreground
}

internal class UpdateCoordinator(private val repository: GitHubUpdates) : DefaultLifecycleObserver {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val mutableState = MutableStateFlow(UpdateState(repository.installedVersion, repository.cachedRelease()))
    val state = mutableState.asStateFlow()
    private var checkJob: Job? = null
    private var downloadJob: Job? = null
    private var downloadRelease: UpdateRelease? = null
    private var manualCheckRequested = false

    override fun onStart(owner: LifecycleOwner) {
        mutableState.update { it.copy(foreground = it.foreground + 1, awaitingForegroundCheck = true) }
        check()
    }

    fun check(manual: Boolean = false) {
        manualCheckRequested = manualCheckRequested || manual
        if (checkJob?.isActive == true) return
        mutableState.update { it.copy(check = CheckStatus.CHECKING) }
        checkJob = scope.launch {
            val fetched = withTimeoutOrNull(12_000) {
                try {
                    withContext(Dispatchers.IO) { repository.fetchRelease() }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    null
                }
            }
            val result = fetched?.takeIf { it.versionCode >= (state.value.release?.versionCode ?: 0L) }
            val reopenOptional = manualCheckRequested && result != null
            manualCheckRequested = false
            if (result != null) repository.saveRelease(result)
            if (result != null && !sameApk(result, downloadRelease)) {
                downloadRelease = null
                downloadJob?.cancel()
            }
            mutableState.update {
                it.copy(
                    release = result ?: it.release,
                    check = when {
                        result == null -> CheckStatus.ERROR
                        result.requirement(it.installedVersion) == UpdateRequirement.CURRENT -> CheckStatus.CURRENT
                        else -> CheckStatus.AVAILABLE
                    },
                    awaitingForegroundCheck = false,
                    dismissedIn = if (reopenOptional) null else it.dismissedIn,
                    transfer = if (downloadRelease != null) it.transfer else Transfer.Idle
                )
            }
        }
    }

    fun dismissOptional() {
        cancelDownload()
        mutableState.update { it.copy(dismissedIn = it.foreground) }
    }

    fun download() {
        val current = state.value
        val release = current.release ?: return
        if (current.requirement == UpdateRequirement.CURRENT ||
            current.transfer is Transfer.Downloading || current.transfer == Transfer.Cancelling ||
            current.transfer is Transfer.External
        ) return
        val previous = downloadJob
        downloadRelease = release
        mutableState.update { it.copy(transfer = Transfer.Downloading(null)) }
        downloadJob = scope.launch {
            try {
                previous?.join()
                val file = withContext(Dispatchers.IO) {
                    repository.download(release) { percent ->
                        mutableState.update {
                            if (it.transfer is Transfer.Downloading && sameApk(release, it.release)) {
                                it.copy(transfer = Transfer.Downloading(percent))
                            } else it
                        }
                    }
                }
                mutableState.update { it.copy(transfer = Transfer.Ready(file)) }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: GitHubUpdates.InvalidUpdateException) {
                fail(R.string.update_invalid_apk)
            } catch (_: Exception) {
                fail(R.string.update_download_error)
            } finally {
                mutableState.update {
                    if (sameApk(release, downloadRelease) &&
                        (it.transfer is Transfer.Downloading || it.transfer == Transfer.Cancelling)
                    ) it.copy(transfer = Transfer.Idle) else it
                }
            }
        }
    }

    fun cancelDownload() {
        if (state.value.transfer !is Transfer.Downloading) return
        mutableState.update { it.copy(transfer = Transfer.Cancelling) }
        downloadJob?.cancel()
    }

    fun externalStarted(file: File) {
        mutableState.update { it.copy(transfer = Transfer.External(file)) }
    }

    fun externalReturned(message: Int?, autoInstall: Boolean = false) {
        mutableState.update {
            val external = it.transfer as? Transfer.External ?: return@update it
            it.copy(transfer = if (message == null) Transfer.Ready(external.apk, autoInstall)
                else Transfer.Failed(message, external.apk))
        }
    }

    fun fail(message: Int) {
        mutableState.update {
            val apk = when (val transfer = it.transfer) {
                is Transfer.Ready -> transfer.apk
                is Transfer.External -> transfer.apk
                is Transfer.Failed -> transfer.apk
                else -> null
            }
            it.copy(transfer = Transfer.Failed(message, apk))
        }
    }

    private fun sameApk(first: UpdateRelease, second: UpdateRelease?) =
        first.versionCode == second?.versionCode && first.apkUrl == second.apkUrl
}
