package com.oentap.ledger.extra

import android.content.Context
import android.content.Intent
import android.os.Bundle

/** 内置使用手册的文章详情。 */
class HelpActivity : CommonWebViewActivity() {

    override fun initView(savedInstanceState: Bundle?) {
        super.initView(savedInstanceState)
        // 让手册中的搜索框能获取输入焦点，避免键盘事件停留在工具栏上。
        binding.webView.isFocusableInTouchMode = true
        binding.webView.requestFocus()
    }

    override fun displayTitle(raw: String): String = raw.substringBeforeLast(" · ")

    companion object {
        /** 从侧栏和关于页打开一点记的使用帮助。 */
        fun start(context: Context) {
            val intent = Intent(context, LedgerHelpActivity::class.java)
            if (context !is android.app.Activity) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
        }

        /** 指定帮助页（原版 HelpActivity.start(ctx, url)，url 形如 file:///android_asset/support/common/14.html）。 */
        fun start(context: Context, url: String) {
            val intent = Intent(context, HelpActivity::class.java)
                .putExtra(EXTRA_URL, url)
            if (context !is android.app.Activity) {
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
        }

        fun create(context: Context, url: String): Intent =
            Intent(context, HelpActivity::class.java).putExtra(EXTRA_URL, url)
    }
}
