package com.oentap.ledger.core.base

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Bundle
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.oentap.ledger.R
import com.oentap.ledger.core.ThemeAccent

/** 在还原 Fragment、创建 XML 控件之前应用主题，返回已有页面时同步新配色。 */
abstract class ThemedActivity : AppCompatActivity() {
    private var appliedOverlay = 0
    private var appliedPrimary = 0
    private var appliedContainer = 0
    private var watchingWallpaper = false

    override fun onCreate(savedInstanceState: Bundle?) {
        applyAccentOverlay()
        super.onCreate(savedInstanceState)
    }

    protected fun applyAccentOverlay() {
        // 自定义主题色：先把自定义色写进资源覆盖，再应用 OenTapAccent.Custom。
        ThemeAccent.applyCustomOverrides(this)
        appliedOverlay = ThemeAccent.overlay(this)
        appliedPrimary = ThemeAccent.primary(this)
        appliedContainer = ThemeAccent.primaryContainer(this)
        theme.applyStyle(appliedOverlay, true)
        theme.applyStyle(R.style.OenTapAccentControls, true)
    }

    private val refreshColors = Runnable {
        if (isFinishing || isDestroyed || isChangingConfigurations) return@Runnable
        if (appliedOverlay != ThemeAccent.overlay(this) || appliedPrimary != ThemeAccent.primary(this) ||
            appliedContainer != ThemeAccent.primaryContainer(this)) {
            recreate()
        }
    }

    private val wallpaperChanged = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            // 壁纸广播可能先于系统色板更新，等系统写入新资源后再核对。
            window.decorView.removeCallbacks(refreshColors)
            window.decorView.postDelayed(refreshColors, 500L)
        }
    }

    override fun onResume() {
        super.onResume()
        refreshColors.run()
        if (ThemeAccent.dynamic(this)) {
            ContextCompat.registerReceiver(this, wallpaperChanged, IntentFilter(Intent.ACTION_WALLPAPER_CHANGED),
                ContextCompat.RECEIVER_NOT_EXPORTED)
            watchingWallpaper = true
        }
    }

    override fun onPause() {
        if (watchingWallpaper) {
            unregisterReceiver(wallpaperChanged)
            watchingWallpaper = false
        }
        window.decorView.removeCallbacks(refreshColors)
        super.onPause()
    }
}
