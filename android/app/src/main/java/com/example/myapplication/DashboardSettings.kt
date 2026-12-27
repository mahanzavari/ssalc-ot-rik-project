package com.example.myapplication

import android.view.View
import android.widget.RadioGroup
import android.widget.TextView
import androidx.activity.OnBackPressedCallback
import androidx.core.view.GravityCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.isVisible
import androidx.core.view.updateLayoutParams
import androidx.drawerlayout.widget.DrawerLayout
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.example.myapplication.update.CheckStatus
import com.google.android.material.button.MaterialButton
import kotlinx.coroutines.launch

internal fun MainActivity.bindSettingsDrawer() {
    val drawer = findViewById<DrawerLayout>(R.id.dashboardDrawer)
    val panel = findViewById<View>(R.id.settingsDrawer)
    drawer.setDrawerTitle(GravityCompat.START, getString(R.string.settings_title))
    ViewCompat.setAccessibilityHeading(findViewById(R.id.settingsTitle), true)
    val closeOnBack = object : OnBackPressedCallback(false) {
        override fun handleOnBackPressed() {
            drawer.closeDrawer(panel)
        }
    }
    onBackPressedDispatcher.addCallback(this, closeOnBack)
    drawer.addDrawerListener(object : DrawerLayout.SimpleDrawerListener() {
        override fun onDrawerSlide(drawerView: View, slideOffset: Float) {
            closeOnBack.isEnabled = slideOffset > 0f
        }

        override fun onDrawerOpened(drawerView: View) {
            closeOnBack.isEnabled = true
        }

        override fun onDrawerClosed(drawerView: View) {
            closeOnBack.isEnabled = false
        }
    })
    val preferredWidth = panel.layoutParams.width
    val peek = (56 * resources.displayMetrics.density).toInt()
    drawer.addOnLayoutChangeListener { _, left, _, right, _, _, _, _, _ ->
        closeOnBack.isEnabled = drawer.isDrawerVisible(panel)
        val width = minOf(preferredWidth, right - left - peek).coerceAtLeast(1)
        if (panel.layoutParams.width != width) {
            panel.updateLayoutParams<DrawerLayout.LayoutParams> { this.width = width }
        }
    }
    findViewById<View>(R.id.openSettingsDrawer).setOnClickListener { drawer.openDrawer(panel) }
    ViewCompat.setOnApplyWindowInsetsListener(panel) { view, insets ->
        val bars = insets.getInsets(
            WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
        )
        view.setPadding(bars.left, bars.top, bars.right, bars.bottom)
        insets
    }

    val themes = findViewById<RadioGroup>(R.id.themeOptions)
    val choices = mapOf(
        R.id.themeAuto to ThemeChoice.AUTO,
        R.id.themeLight to ThemeChoice.LIGHT,
        R.id.themeDark to ThemeChoice.DARK
    )
    themes.check(choices.entries.single { it.value == ThemeChoice.read(this) }.key)
    themes.setOnCheckedChangeListener { _, checkedId -> choices[checkedId]?.apply(this) }

    val button = findViewById<MaterialButton>(R.id.checkUpdates)
    val progress = findViewById<View>(R.id.checkUpdatesProgress)
    val status = findViewById<TextView>(R.id.checkUpdatesStatus)
    button.setOnClickListener { updates.check(manual = true) }
    lifecycleScope.launch {
        repeatOnLifecycle(Lifecycle.State.STARTED) {
            updates.state.collect {
                val checking = it.check == CheckStatus.CHECKING
                button.isEnabled = !checking
                progress.isVisible = checking
                status.text = when (it.check) {
                    CheckStatus.IDLE -> ""
                    CheckStatus.CHECKING -> getString(R.string.update_checking)
                    CheckStatus.CURRENT -> getString(R.string.update_current)
                    CheckStatus.AVAILABLE -> getString(R.string.update_available)
                    CheckStatus.ERROR -> getString(R.string.update_check_error)
                }
                status.isVisible = status.text.isNotEmpty()
            }
        }
    }
}
