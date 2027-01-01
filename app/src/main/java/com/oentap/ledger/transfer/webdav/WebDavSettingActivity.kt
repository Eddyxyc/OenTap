package com.oentap.ledger.transfer.webdav

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.layout.height
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.lifecycleScope
import com.oentap.ledger.R
import com.oentap.ledger.ui.FormButtons
import com.oentap.ledger.ui.GlassPage
import com.oentap.ledger.ui.LedgerNotice
import com.oentap.ledger.ui.showLedgerMessage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

/**
 * 配置云盘。表单使用和账户编辑页相同的圆角输入、卡片和底部操作区，
 * 避免旧 Material 输入框与新 Miuix 页面混用。
 */
class WebDavSettingActivity : GlassPage() {

    private var jgy by mutableStateOf(false)
    private var url by mutableStateOf("")
    private var path by mutableStateOf(WebDavConfig.DEFAULT_PATH)
    private var username by mutableStateOf("")
    private var password by mutableStateOf("")
    private var busy by mutableStateOf(false)
    private var error by mutableStateOf<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        jgy = intent?.getBooleanExtra(EXTRA_JGY, false) ?: false
        val config = WebDavConfig.load(this)
        url = config.url
        path = config.path
        username = config.username
        password = config.password
        super.onCreate(savedInstanceState)
    }

    @Composable
    override fun Content() {
        val title = if (jgy) getString(R.string.backup_login_btn_jgy)
        else getString(R.string.backup_web_login_label)
        Page(title, bottomBar = {
            FormButtons(
                label = if (busy) "验证中…" else getString(R.string.backup_web_login_save),
                save = { if (!busy) save() }
            )
        }) {
            item {
                Column(
                    Modifier.fillMaxWidth().padding(horizontal = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Column(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp))
                            .background(MiuixTheme.colorScheme.surface)
                            .padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                            CloudInput("服务器地址", url, KeyboardType.Uri) { url = it; error = null }
                            CloudInput("远端目录", path, KeyboardType.Uri) { path = it; error = null }
                            CloudInput("账号", username, KeyboardType.Text) { username = it; error = null }
                            CloudInput(
                                if (jgy) "应用密码（非登录密码）" else "密码",
                                password,
                                KeyboardType.Password,
                                password = true
                            ) { password = it; error = null }
                    }
                    if (jgy) {
                        Row(
                            Modifier.fillMaxWidth().padding(horizontal = 4.dp),
                            horizontalArrangement = Arrangement.spacedBy(16.dp)
                        ) {
                            Text("坚果云需要使用应用密码", Modifier.weight(1f),
                                color = MiuixTheme.colorScheme.onSurfaceVariantSummary, fontSize = 14.sp)
                            CloudLink("如何生成", JGY_HELP_URL)
                        }
                        CloudLink("注册坚果云", JGY_REGISTER_URL,
                            Modifier.padding(horizontal = 4.dp))
                    }
                    error?.let { LedgerNotice(it, error = true) }
                    LedgerNotice(
                        getString(if (jgy) R.string.backup_web_tip else R.string.backup_webdav_tip),
                        icon = R.drawable.ot_cloud
                    )
                    if (busy) {
                        Text("正在验证云盘连接…", Modifier.padding(horizontal = 4.dp),
                            color = MiuixTheme.colorScheme.onSurfaceVariantSummary, fontSize = 14.sp)
                    }
                }
            }
        }
    }

    private fun readConfig(): WebDavConfig {
        val current = WebDavConfig.load(this)
        return current.copy(
            url = url.trim(),
            username = username.trim(),
            password = password,
            path = WebDavConfig.normalizePath(path)
        )
    }

    private fun validate(config: WebDavConfig): String? = when {
        config.url.isBlank() -> getString(R.string.backup_web_url_hint)
        !config.hasValidScheme() -> getString(R.string.backup_web_url_hint)
        !config.hasValidPath() -> getString(R.string.backup_web_path_invalid)
        config.username.isBlank() -> getString(R.string.backup_web_username_hint)
        config.password.isBlank() -> getString(R.string.backup_web_password_hint)
        else -> null
    }

    private fun save() {
        val config = readConfig()
        val validationError = validate(config)
        if (validationError != null) {
            error = validationError
            return
        }
        if (!config.isHttps) {
            showLedgerMessage(
                getText(R.string.tip),
                "自建 WebDAV 常用 http:// 地址，本应用支持直接连接。\n但 http 不会加密传输，账号密码将以 Basic Auth 明文发送，请仅在可信局域网中使用；如服务器支持 https://，建议优先使用。"
            ) { verify(config) }
            return
        }
        verify(config)
    }

    private fun verify(config: WebDavConfig) {
        if (busy) return
        busy = true
        error = null
        lifecycleScope.launch {
            val connectionError = withContext(Dispatchers.IO) { tryConnect(config) }
            if (isFinishing || isDestroyed) return@launch
            if (connectionError != null) {
                busy = false
                error = connectionError
                return@launch
            }
            val saved = withContext(Dispatchers.IO) { WebDavConfig.save(this@WebDavSettingActivity, config) }
            busy = false
            if (isFinishing || isDestroyed) return@launch
            if (!saved) {
                error = "云盘配置保存失败，请稍后重试。"
                return@launch
            }
            Toast.makeText(this@WebDavSettingActivity,
                getString(R.string.backup_web_login_save_success), Toast.LENGTH_SHORT).show()
            setResult(RESULT_OK)
            finish()
        }
    }

    /** 连接测试：目录不存在时先 MKCOL 再验证。返回 null 表示成功，否则为错误信息。 */
    private fun tryConnect(config: WebDavConfig): String? {
        val client = WebDavClient(config)
        return try {
            client.testConnection()
            null
        } catch (first: Exception) {
            val unauthorized = first.message?.contains("401") == true
            if (unauthorized) {
                return getString(R.string.setting_backup_web_login_failure1)
            }
            try {
                client.ensureDirectory()
                client.testConnection()
                null
            } catch (second: Exception) {
                val message = second.message
                if (message.isNullOrBlank()) {
                    getString(R.string.setting_backup_web_login_failure)
                } else {
                    getString(R.string.setting_backup_web_login_failure2, message)
                }
            }
        }
    }

    @Composable
    private fun CloudInput(
        label: String,
        value: String,
        keyboardType: KeyboardType,
        password: Boolean = false,
        onValueChange: (String) -> Unit
    ) {
        val colors = MiuixTheme.colorScheme
        Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Text(label, color = colors.onSurfaceVariantSummary, fontSize = 13.sp)
            BasicTextField(
                value = value,
                onValueChange = onValueChange,
                modifier = Modifier.fillMaxWidth()
                    .height(52.dp)
                    .background(colors.surfaceContainer, RoundedCornerShape(16.dp))
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                singleLine = true,
                textStyle = TextStyle(color = colors.onSurface, fontSize = 17.sp),
                cursorBrush = SolidColor(colors.primary),
                visualTransformation = if (password) PasswordVisualTransformation() else
                    androidx.compose.ui.text.input.VisualTransformation.None,
                keyboardOptions = KeyboardOptions(keyboardType = keyboardType),
                decorationBox = { field ->
                    androidx.compose.foundation.layout.Box {
                        if (value.isEmpty()) {
                            Text(
                                when (label) {
                                    "服务器地址" -> "https://example.com/dav/"
                                    "账号" -> "请输入账号"
                                    else -> "请输入$label"
                                },
                                color = colors.onSurfaceVariantSummary.copy(alpha = .72f),
                                fontSize = 16.sp
                            )
                        }
                        field()
                    }
                }
            )
        }
    }

    @Composable
    private fun CloudLink(label: String, url: String, modifier: Modifier = Modifier) {
        Text(label, color = MiuixTheme.colorScheme.primary, fontSize = 14.sp,
            modifier = modifier.clickable { openUrl(url) }.padding(vertical = 2.dp))
    }

    private fun openUrl(url: String) {
        try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        } catch (_: Exception) {
            // 没有可用浏览器时保持页面不动。
        }
    }

    companion object {
        private const val EXTRA_JGY = "init"
        private const val JGY_REGISTER_URL = "https://www.jianguoyun.com/s/downloads"
        private const val JGY_HELP_URL = "https://help.jianguoyun.com/?p=2064"

        /** 入口：[jgy] = true 时按坚果云场景展示注册/帮助入口。 */
        fun start(context: Context, jgy: Boolean) {
            val intent = Intent(context, WebDavSettingActivity::class.java)
            intent.putExtra(EXTRA_JGY, jgy)
            if (context !is android.app.Activity) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
        }
    }
}
