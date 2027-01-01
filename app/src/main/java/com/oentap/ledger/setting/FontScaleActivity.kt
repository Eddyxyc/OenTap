package com.oentap.ledger.setting

import android.os.Bundle
import com.oentap.ledger.R
import com.oentap.ledger.core.Settings
import com.oentap.ledger.core.base.GlassViewActivity
import com.oentap.ledger.databinding.SettingFontScaleActivityBinding

/**
 * 字体大小。
 *
 * 滑块 9 ~ 13 对应 0.9f ~ 1.3f；示例文字按比例缩放并显示档位名（小号/标准/大号/超大/特大）。
 * 原版在 onBackPressedCompat / onStop 里落库，这里同样两处都保存，拖动时也实时保存，
 * 未返回就退出应用也不会丢。
 */
class FontScaleActivity : GlassViewActivity() {

    private lateinit var binding: SettingFontScaleActivityBinding
    private val settings by lazy { Settings.get(this) }

    override fun initContentView() {
        binding = SettingFontScaleActivityBinding.inflate(layoutInflater)
        setContentView(binding.root)
    }

    override fun initView(savedInstanceState: Bundle?) {
        pageTitle = getString(R.string.setting_font_scale)

        binding.slider.valueFrom = 9f
        binding.slider.valueTo = 13f
        binding.slider.stepSize = 1f
        binding.slider.value = SettingOptions.fontScaleSlider(settings.fontScale).toFloat()
        updateView(settings.fontScale)

        binding.slider.addOnChangeListener { _, value, fromUser ->
            if (fromUser) {
                val scale = SettingOptions.fontScaleValue(value.toInt())
                updateView(scale)
                settings.fontScale = scale
            }
        }
    }

    private fun updateView(scale: Float) {
        binding.tv1.textSize = 16f * scale
        binding.tv2.textSize = 14f * scale
        binding.tv3.textSize = 11f * scale
        binding.tvValue.textSize = 18f * scale
        binding.tvValue.text = SettingOptions.fontScaleName(scale)
    }

    override fun onBackPressedCompat(): Boolean {
        save()
        return false
    }

    override fun onStop() {
        super.onStop()
        save()
    }

    private fun save() {
        if (::binding.isInitialized) {
            settings.fontScale = SettingOptions.fontScaleValue(binding.slider.value.toInt())
        }
    }
}
