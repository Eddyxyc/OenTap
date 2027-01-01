package com.oentap.ledger.sms

import android.os.Bundle
import android.widget.Toast
import androidx.lifecycle.lifecycleScope
import com.oentap.ledger.R
import com.oentap.ledger.core.base.XxSettingActivity
import com.oentap.ledger.databinding.SmsFilterActivityBinding
import com.oentap.ledger.ui.ledgerFormActions
import kotlinx.coroutines.launch

/**
 * 短信过滤（原版 setting/auto/SmsFilterActivity + sms_filter_activity.xml）。
 *
 * 每行一个过滤项，命中任一行就不再自动识别/提醒（原版只有关键字，这里兼容号码）：
 * - 普通文字 → 短信正文包含该关键字即过滤（原版行为）；
 * - 纯数字（≥5 位，如 95588 / 1069xxxx）→ 按发送方号码包含匹配。
 *
 * 名单存在 ConfigEntity.smsFilter（原版同样存在配置表里）。
 */
class SmsFilterActivity : XxSettingActivity() {

    private lateinit var binding: SmsFilterActivityBinding

    override fun initContentView() {
        binding = SmsFilterActivityBinding.inflate(layoutInflater)
        setContentView(binding.root)
    }

    override fun initView(savedInstanceState: Bundle?) {
        pageTitle = getString(R.string.sms_filter)
        ledgerFormActions(getString(R.string.action_save), save = ::save)
        // 原版只有关键字过滤，这里补一句号码规则说明（界面其余保持原样）
        binding.tvInfo.append("\n号码（5 位以上纯数字）将按发送方号码过滤。")
        lifecycleScope.launch {
            binding.edt.setText(SmsStore.filterText(this@SmsFilterActivity))
            binding.edt.setSelection(binding.edt.length())
        }
        binding.btnSave.setOnClickListener { save() }
    }

    /** 原版 save()：逐行 trim、去空行后拼回，再写配置。 */
    private fun save() {
        val raw = binding.edt.text?.toString().orEmpty()
        lifecycleScope.launch {
            SmsStore.saveFilter(this@SmsFilterActivity, raw)
            Toast.makeText(
                this@SmsFilterActivity,
                getString(R.string.action_save) + "成功",
                Toast.LENGTH_SHORT
            ).show()
            finish()
        }
    }

    companion object {

        /** 短信过滤入口（自动记账页「短信过滤」）。 */
        fun start(context: android.content.Context) {
            val intent = android.content.Intent(context, SmsFilterActivity::class.java)
            if (context !is android.app.Activity) intent.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
        }
    }
}
