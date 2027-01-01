package com.oentap.ledger.extra

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.text.TextUtils
import android.view.MenuItem
import android.view.View
import android.webkit.URLUtil
import com.oentap.ledger.R
import com.oentap.ledger.core.base.XxActivity
import com.oentap.ledger.core.webview.CommonWebView
import com.oentap.ledger.databinding.CommonWebviewActivityBinding

/**
 * 通用网页（原版 widget/CommonWebViewActivity，布局 common_webview_activity.xml）。
 *
 * 入参：标题（"init"）+ 地址（"init2"，支持 file:///android_asset/... 本地页面）。
 * 菜单 activity_menu_webview：「关闭」「用系统浏览器打开」。
 * 返回键：网页可后退时优先后退（原版 onBackPressedCompat）。
 */
open class CommonWebViewActivity : XxActivity(), CommonWebView.WebViewListener {

    protected lateinit var binding: CommonWebviewActivityBinding

    protected var titleText: String = ""
    protected var url: String = ""
    protected var menuClose: MenuItem? = null
    protected var menuBrowser: MenuItem? = null
    protected var pageError: Boolean = false

    override fun getAppBarLiftTargetView(view: View?): View? = null

    override fun initContentView() {
        binding = CommonWebviewActivityBinding.inflate(layoutInflater)
        setContentView(binding.root)
    }

    override fun initView(savedInstanceState: Bundle?) {
        titleText = intent.getStringExtra(EXTRA_TITLE).orEmpty()
        url = intent.getStringExtra(EXTRA_URL).orEmpty()

        if (titleText.isNotEmpty()) {
            toolbar.title = displayTitle(titleText)
        }

        toolbar.inflateMenu(R.menu.activity_menu_webview)
        menuClose = toolbar.menu.findItem(R.id.action_close)
        menuBrowser = toolbar.menu.findItem(R.id.action_browser)
        menuBrowser?.isVisible = URLUtil.isNetworkUrl(url)
        toolbar.setOnMenuItemClickListener { item -> onMenuItem(item) }

        binding.webView.webViewListener = this

        showLoadingDialog(R.string.doing)
        loadWeb(url)
    }

    /** 标题清洗（原版 HelpActivity 去掉「 · 一点记」后缀）。 */
    protected open fun displayTitle(raw: String): String = raw

    /** 「用系统浏览器打开」时用的地址，子类可改写。 */
    protected open fun browserUrl(current: String): String = current

    private fun onMenuItem(item: MenuItem): Boolean = when (item.itemId) {
        R.id.action_close -> {
            finish()
            true
        }
        R.id.action_browser -> {
            openInBrowser(browserUrl(currentUrl()))
            true
        }
        else -> false
    }

    protected fun loadWeb(target: String) {
        if (TextUtils.isEmpty(target)) {
            pageError = true
            dismissLoadingDialog()
            extraToast(this, LOAD_FAILED)
            return
        }
        url = target
        pageError = false
        try {
            binding.webView.loadUrl(target)
        } catch (e: Exception) {
            pageError = true
            dismissLoadingDialog()
            extraToast(this, LOAD_FAILED)
        }
    }

    protected fun currentUrl(): String = binding.webView.url ?: url

    protected fun openInBrowser(target: String?) {
        if (target.isNullOrEmpty()) return
        try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(target)))
        } catch (e: ActivityNotFoundException) {
            extraToast(this, NO_BROWSER)
        } catch (e: Exception) {
            // 打开外部浏览器失败时保持页面不动
        }
    }

    // ---------------- WebView 回调 ----------------

    override fun onPageError(errorCode: Int) {
        pageError = true
        dismissLoadingDialog()
        menuClose?.isVisible = false
        extraToast(this, LOAD_FAILED + "（" + errorCode + "）")
    }

    override fun onHistoryChanged() {
        if (!pageError) dismissLoadingDialog()
        val canBack = binding.webView.canGoBack()
        menuClose?.isVisible = canBack
        menuBrowser?.isVisible = URLUtil.isNetworkUrl(currentUrl())
        // 标题未指定时用网页标题（原版通过 WebChromeClient.onReceivedTitle 做同样的事）
        if (titleText.isEmpty()) {
            val pageTitle = binding.webView.title
            if (!pageTitle.isNullOrEmpty()) toolbar.title = displayTitle(pageTitle)
        }
    }

    override fun onBackPressedCompat(): Boolean {
        if (binding.webView.canGoBack()) {
            binding.webView.goBack()
            return true
        }
        return false
    }

    override fun onResume() {
        super.onResume()
        if (::binding.isInitialized) binding.webView.onResume()
    }

    override fun onPause() {
        super.onPause()
        if (::binding.isInitialized) binding.webView.onPause()
    }

    override fun onDestroy() {
        if (::binding.isInitialized) {
            binding.webView.webViewListener = null
            binding.webView.destroy()
        }
        super.onDestroy()
    }

    companion object {
        private const val LOAD_FAILED = "网页加载失败"
        private const val NO_BROWSER = "没有可用的浏览器"

        /** 入参：标题。 */
        const val EXTRA_TITLE = "init"

        /** 入参：地址（支持 file:///android_asset/...）。 */
        const val EXTRA_URL = "init2"

        fun create(context: Context, title: String?, url: String?): Intent =
            Intent(context, CommonWebViewActivity::class.java)
                .putExtra(EXTRA_TITLE, title.orEmpty())
                .putExtra(EXTRA_URL, url.orEmpty())

        fun start(context: Context, title: String?, url: String?) {
            val intent = create(context, title, url)
            if (context !is Activity) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
        }
    }
}
