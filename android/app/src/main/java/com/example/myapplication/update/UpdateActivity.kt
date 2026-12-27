package com.example.myapplication.update

import android.app.Activity
import android.app.Dialog
import android.content.ActivityNotFoundException
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AppCompatDialog
import androidx.core.content.FileProvider
import androidx.core.net.toUri
import androidx.core.text.BidiFormatter
import androidx.core.text.TextDirectionHeuristicsCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.core.view.isVisible
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.example.myapplication.LmsApplication
import com.example.myapplication.R
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.progressindicator.LinearProgressIndicator
import kotlinx.coroutines.launch
import java.io.File

abstract class UpdateActivity : AppCompatActivity() {
    internal val updates get() = (application as LmsApplication).updates
    private var updateDialog: UpdateDialog? = null

    private val sourceSettings = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        val allowed = canInstall()
        updates.externalReturned(if (allowed) null else R.string.update_permission_denied, autoInstall = allowed)
    }

    private val installer = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        updates.externalReturned(when (result.resultCode) {
            Activity.RESULT_OK -> null
            Activity.RESULT_CANCELED -> R.string.update_install_cancelled
            else -> R.string.update_install_error
        })
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.RESUMED) {
                updates.state.collect(::renderUpdate)
            }
        }
    }

    override fun onPostResume() {
        super.onPostResume()
        renderUpdate(updates.state.value)
    }

    override fun onPause() {
        updateDialog?.dialog?.dismiss()
        updateDialog = null
        super.onPause()
    }

    protected open fun onUpdateScreenClear() = Unit

    private fun renderUpdate(state: UpdateState) {
        if (isFinishing || isDestroyed) return
        val blocking = state.blocksDashboard
        if (!blocking && !state.showsOptional) {
            updateDialog?.dialog?.dismiss()
            updateDialog = null
            onUpdateScreenClear()
            return
        }
        val screen = updateDialog?.takeIf { it.fullScreen == blocking } ?: run {
            updateDialog?.dialog?.dismiss()
            createUpdateDialog(blocking).also { updateDialog = it }
        }
        screen.render(state)
        val ready = state.transfer as? Transfer.Ready
        if (!state.awaitingForegroundCheck && ready?.autoInstall == true) {
            launchInstall(ready.apk)
        }
    }

    private fun createUpdateDialog(fullScreen: Boolean): UpdateDialog {
        val dialog = if (fullScreen) {
            AppCompatDialog(this, R.style.Theme_MyApplication_UpdateScreen).apply {
                setContentView(R.layout.update_screen)
                setCancelable(false)
                setCanceledOnTouchOutside(false)
            }
        } else {
            MaterialAlertDialogBuilder(this).setView(R.layout.update_screen).create().apply {
                setOnCancelListener { updates.dismissOptional() }
            }
        }
        dialog.show()
        val content = checkNotNull(dialog.findViewById<View>(R.id.updateScreen))
        if (fullScreen) {
            ViewCompat.setOnApplyWindowInsetsListener(content) { view, insets ->
                val bars = insets.getInsets(
                    WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
                )
                view.setPadding(bars.left, bars.top, bars.right, bars.bottom)
                insets
            }
            ViewCompat.requestApplyInsets(content)
        }
        dialog.window?.let { window ->
            window.decorView.layoutDirection = View.LAYOUT_DIRECTION_RTL
            if (fullScreen) {
                window.setLayout(MATCH_PARENT, MATCH_PARENT)
                val light = resources.getBoolean(R.bool.ui_light_bars)
                WindowInsetsControllerCompat(window, content).apply {
                    isAppearanceLightStatusBars = light
                    isAppearanceLightNavigationBars = light
                }
            }
        }
        return UpdateDialog(dialog, content, fullScreen)
    }

    private fun canInstall() =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.O || packageManager.canRequestPackageInstalls()

    @Suppress("DEPRECATION")
    private fun launchInstall(apk: File) {
        if (!apk.isFile) {
            updates.fail(R.string.update_download_error)
            return
        }
        updates.externalStarted(apk)
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !canInstall()) {
                sourceSettings.launch(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, "package:$packageName".toUri()))
            } else {
                val uri = FileProvider.getUriForFile(this, "$packageName.updates", apk)
                installer.launch(Intent(Intent.ACTION_INSTALL_PACKAGE, uri).apply {
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    putExtra(Intent.EXTRA_RETURN_RESULT, true)
                })
            }
        } catch (_: ActivityNotFoundException) {
            updates.externalReturned(R.string.update_install_error)
        } catch (_: SecurityException) {
            updates.externalReturned(R.string.update_install_error)
        }
    }

    private inner class UpdateDialog(
        val dialog: Dialog,
        content: View,
        val fullScreen: Boolean
    ) {
        private val title = content.findViewById<TextView>(R.id.updateTitle)
        private val version = content.findViewById<TextView>(R.id.updateVersion)
        private val description = content.findViewById<TextView>(R.id.updateDescription)
        private val notes = content.findViewById<TextView>(R.id.updateNotes)
        private val notesHeading = content.findViewById<View>(R.id.updateNotesHeading)
        private val progress = content.findViewById<LinearProgressIndicator>(R.id.updateProgress)
        private val status = content.findViewById<TextView>(R.id.updateTransferStatus)
        private val primary = content.findViewById<MaterialButton>(R.id.updatePrimary)
        private val cancel = content.findViewById<MaterialButton>(R.id.updateCancel)
        private val later = content.findViewById<MaterialButton>(R.id.updateLater)
        private val retry = content.findViewById<MaterialButton>(R.id.updateRetryCheck)

        init {
            ViewCompat.setAccessibilityHeading(title, true)
            ViewCompat.setAccessibilityHeading(notesHeading, true)
            cancel.setOnClickListener { updates.cancelDownload() }
            later.setOnClickListener { updates.dismissOptional() }
            retry.setOnClickListener { updates.check() }
        }

        fun render(state: UpdateState) {
            val required = state.requirement == UpdateRequirement.REQUIRED
            val release = state.release?.takeIf { required || state.showsOptional }
            val transfer = state.transfer
            val downloading = transfer as? Transfer.Downloading
            val ready = transfer as? Transfer.Ready
            val error = transfer as? Transfer.Failed
            val checking = state.check == CheckStatus.CHECKING
            val file = (ready?.apk ?: error?.apk)?.takeIf(File::isFile)

            title.setText(when {
                required -> R.string.update_required_title
                release != null -> R.string.update_optional_title
                else -> R.string.update_checking
            })
            description.isVisible = required
            version.isVisible = release != null
            if (release != null) {
                val displayVersion = BidiFormatter.getInstance(true).unicodeWrap(
                    release.versionName, TextDirectionHeuristicsCompat.LTR
                )
                version.text = getString(R.string.update_version, displayVersion)
            }
            notesHeading.isVisible = !release?.notes.isNullOrBlank()
            notes.isVisible = notesHeading.isVisible
            if (notes.text.toString() != release?.notes.orEmpty()) notes.text = release?.notes.orEmpty()

            val percent = downloading?.percent
            if (progress.isIndeterminate != (percent == null)) {
                progress.isVisible = false
                progress.isIndeterminate = percent == null
            }
            progress.isVisible = downloading != null || (checking && fullScreen)
            if (percent != null) progress.setProgressCompat(percent, true)
            status.accessibilityLiveRegion = if (downloading != null) View.ACCESSIBILITY_LIVE_REGION_NONE
                else View.ACCESSIBILITY_LIVE_REGION_POLITE
            status.text = when {
                transfer == Transfer.Cancelling -> getString(R.string.update_cancelling)
                downloading != null -> if (percent == null) getString(R.string.update_downloading)
                    else getString(R.string.update_download_percent, percent)
                error != null -> getString(error.message)
                transfer is Transfer.External -> getString(R.string.update_installer_wait)
                required && state.check == CheckStatus.ERROR -> getString(R.string.update_check_error)
                else -> ""
            }
            status.isVisible = status.text.isNotEmpty()
            primary.isVisible = release != null && downloading == null &&
                transfer != Transfer.Cancelling && transfer !is Transfer.External
            primary.setText(when {
                file != null -> R.string.update_install
                error != null -> R.string.update_retry_download
                else -> R.string.update_now
            })
            primary.setOnClickListener { if (file != null) launchInstall(file) else updates.download() }
            cancel.isVisible = downloading != null
            later.isVisible = !fullScreen
            retry.isVisible = required && state.check == CheckStatus.ERROR
        }
    }
}
