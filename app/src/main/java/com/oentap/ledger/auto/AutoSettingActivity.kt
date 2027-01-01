package com.oentap.ledger.auto

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringArrayResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.lifecycleScope
import com.oentap.ledger.R
import com.oentap.ledger.auto.AutoPermissionState.Step
import com.oentap.ledger.auto.data.AutoSettings
import com.oentap.ledger.core.Settings
import com.oentap.ledger.core.util.applyRecentsSetting
import com.oentap.ledger.data.AppDatabase
import com.oentap.ledger.data.entity.DetailEntity
import com.oentap.ledger.detail.DetailListActivity
import com.oentap.ledger.extra.HelpActivity
import com.oentap.ledger.sms.SmsActivity
import com.oentap.ledger.sms.SmsFilterActivity
import com.oentap.ledger.sms.SmsPermission
import com.oentap.ledger.ui.GlassPage
import com.oentap.ledger.ui.PickerConfirm
import com.oentap.ledger.ui.PickerPanel
import com.oentap.ledger.ui.chooseOne
import com.oentap.ledger.ui.showLedgerMessage
import com.oentap.ledger.ui.showLedgerPicker
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.glass.GlassIconButton
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.preference.SwitchPreference
import top.yukonga.miuix.kmp.preference.WindowDropdownPreference
import top.yukonga.miuix.kmp.theme.MiuixTheme
import kotlin.reflect.KMutableProperty0

class AutoSettingActivity : GlassPage() {
    private val settings by lazy { AutoSettings.get(this) }
    private var autoEnabled by mutableStateOf(false)
    private var permissions by mutableStateOf(AutoPermissionState())
    private var checkingPermissions = false
    private var checkingSms = false
    private var receiveSms by mutableStateOf(false)
    private var smsEnabled by mutableStateOf(false)
    private var bookName by mutableStateOf("")
    private var drafts by mutableIntStateOf(0)
    private val requestNotifications = registerForActivityResult(ActivityResultContracts.RequestPermission()) {
        refreshPermissions()
    }
    private val requestSms = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        refreshPermissions()
        if (!granted && !shouldShowRequestPermissionRationale(Manifest.permission.RECEIVE_SMS)) {
            showLedgerMessage(getText(R.string.permission_tip_title), getText(R.string.sms_permission_denied_never),
                getText(R.string.auto_permission_overlay_go), onConfirm = ::openAppSettings)
        } else if (!granted) {
            AutoStarter.toast(this, getString(R.string.sms_permission_request_failure))
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState?.getBoolean(STATE_CHECKING) == true) {
            refreshPermissions()
            showPermissionCheck(savedInstanceState.getBoolean(STATE_CHECKING_SMS))
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putBoolean(STATE_CHECKING, checkingPermissions)
        outState.putBoolean(STATE_CHECKING_SMS, checkingSms)
        super.onSaveInstanceState(outState)
    }

    @Composable
    override fun Content() {
        val group = Modifier.padding(horizontal = 12.dp).padding(bottom = 12.dp)
        Page("自动记账", actions = {
            GlassIconButton(onClick = { openHelp("index") }) {
                Icon(painterResource(R.drawable.ot_help), "使用手册", Modifier.size(24.dp))
            }
        }) {
            item {
                Card(group.padding(top = 10.dp)) {
                    SwitchPreference(title = getString(R.string.notify_channel_auto_create2),
                        summary = when {
                            !autoEnabled -> "识别所选应用中的收支账单"
                            !permissions.hasSources -> "请先选择要识别的应用"
                            !permissions.accessibility -> "无障碍服务已关闭，无法识别账单页面"
                            permissions.needsOverlay -> "悬浮窗未开启，将使用应用内确认页"
                            else -> "无障碍服务已开启"
                        },
                        startAction = { Image(painterResource(R.drawable.oentap_logo), null,
                            Modifier.padding(end = 6.dp).size(42.dp)) },
                        checked = autoEnabled, onCheckedChange = { onAutoRowClick() })
                    ArrowPreference(title = getString(R.string.auto_config_label),
                        summary = "选择需要识别的支付和购物应用",
                        onClick = { AutoConfigActivity.start(this@AutoSettingActivity) })
                    Toggle(getString(R.string.auto_confirm_switch_title), settings::confirmPanel,
                        getString(R.string.auto_confirm_switch_sub_title), ::onConfirmPanelChanged)
                }
                if (!isSimplifiedChinese()) SmallTitle(getString(R.string.auto_no_simple_chinese))
            }
            item {
                Card(group) {
                    ArrowPreference(title = getString(R.string.auto_draft),
                        summary = if (drafts > 0) getString(R.string.auto_draft_home_tip, drafts) else null,
                        startAction = { EntryIcon(R.drawable.ot_archive) },
                        onClick = { AutoDraftActivity.start(this@AutoSettingActivity) })
                    ArrowPreference(title = getString(R.string.auto_detail_list),
                        startAction = { EntryIcon(R.drawable.ot_receipt) }, onClick = ::openDetails)
                }
            }
            item {
                SmallTitle("权限与通知")
                PermissionCards(group)
                Card(group) {
                    ArrowPreference(title = getString(R.string.auto_wiki2), onClick = { openHelp("16") })
                    ArrowPreference(title = getString(R.string.auto_wiki), onClick = { openHelp("index") })
                }
                Card(modifier = group, showIndication = true,
                    onClick = { AutoNotifySettingActivity.start(this@AutoSettingActivity) },
                    onLongPress = ::openNotificationAccess) {
                    BasicComponent(title = getString(R.string.auto_notify_label2),
                        summary = "设置通知内容和快捷操作", startAction = { EntryIcon(R.drawable.ot_bell) },
                        endActions = { Icon(painterResource(R.drawable.ot_arrow), null, Modifier.size(18.dp),
                            tint = MiuixTheme.colorScheme.onSurfaceVariantSummary) })
                }
            }
            item {
                SmallTitle("短信识别")
                Card(group) {
                    SwitchPreference(title = getString(R.string.sms_title), checked = smsEnabled,
                        summary = when {
                            !receiveSms -> "需要接收短信权限，在本机识别新收到的交易短信"
                            !smsEnabled -> "在本机识别新收到的交易短信"
                            permissions.needsOverlay -> "悬浮窗未开启，请回到一点记确认账单"
                            !permissions.notifications -> "通知已关闭，可在短信列表查看待处理记录"
                            else -> "已开启交易短信识别"
                        },
                        onCheckedChange = { onSmsRowClick() })
                    ArrowPreference(title = getString(R.string.sms_list_title),
                        onClick = { SmsActivity.start(this@AutoSettingActivity) })
                    ArrowPreference(title = getString(R.string.sms_filter), summary = getString(R.string.sms_filter_sub),
                        onClick = { SmsFilterActivity.start(this@AutoSettingActivity) })
                    Toggle(getString(R.string.auto_sms_clip), settings::smsClip, getString(R.string.auto_sms_clip_sub))
                }
            }
            item {
                SmallTitle("默认填写")
                Card(group) {
                    ArrowPreference(title = getString(R.string.auto_account_book_setting), summary = bookName,
                        onClick = ::pickBook)
                    ArrowPreference(title = getString(R.string.auto_type_setting),
                        summary = getString(R.string.auto_type_setting_sub),
                        onClick = { AutoDefaultTypeActivity.start(this@AutoSettingActivity) })
                    ArrowPreference(title = getString(R.string.auto_account_setting),
                        summary = getString(R.string.auto_account_setting_sub),
                        onClick = { AutoAccountSettingActivity.start(this@AutoSettingActivity) })
                    Choice(R.string.auto_remark_setting, settings::remarkMode, stringArrayResource(R.array.auto_remark))
                    Choice(R.string.auto_member_setting, settings::memberMode,
                        arrayOf(getString(R.string.auto_book_default), getString(R.string.auto_book_default2)))
                    Choice(R.string.auto_shop_setting, settings::shopMode, stringArrayResource(R.array.auto_tag))
                    Choice(R.string.auto_tag_setting, settings::tagMode, stringArrayResource(R.array.auto_tag))
                    Toggle(getString(R.string.auto_channel_tag), settings::channelTag, "将支付渠道作为标签保存")
                }
            }
            item {
                SmallTitle("显示与提醒")
                Card(group) {
                    Toggle("显示常用类别", settings::commonType)
                    Toggle("余额不足提示", settings::balanceTip, "当账户余额不足以覆盖交易金额时显示提示")
                    Toggle(getString(R.string.auto_switch_setting), settings::checkOnLaunch,
                        getString(R.string.auto_switch_setting_sub))
                    Toggle(getString(R.string.auto_show_repeat), settings::showRepeat, getString(R.string.auto_show_repeat_sub))
                    Toggle(getString(R.string.auto_remove_recent), Settings.get(this@AutoSettingActivity)::removeRecent,
                        getString(R.string.auto_remove_recent_sub)) { applyRecentsSetting() }
                }
            }
        }
    }

    @Composable
    private fun EntryIcon(icon: Int) {
        Icon(painterResource(icon), null, Modifier.padding(end = 6.dp).size(23.dp), tint = MiuixTheme.colorScheme.primary)
    }

    @Composable
    private fun PermissionCards(modifier: Modifier, setup: Boolean = false, sms: Boolean = false) {
        Card(modifier) {
            if (sms) {
                PermissionRow("接收短信", "在本机识别新收到的交易短信，关闭后将停止接收新账单", receiveSms) {
                    if (receiveSms) openAppSettings() else requestSms.launch(Manifest.permission.RECEIVE_SMS)
                }
            } else {
                if (setup && !permissions.hasSources) {
                    ArrowPreference(title = getString(R.string.auto_config_label), summary = "至少选择一个要识别的应用",
                        onClick = { AutoConfigActivity.start(this@AutoSettingActivity) })
                }
                PermissionRow("无障碍服务", "开启「一点记-自动记账」以识别账单页面", permissions.accessibility,
                    ::openAccessibility)
            }
        }
        if (setup) SmallTitle("可选权限")
        Card(modifier) {
            if (permissions.confirmPanel) {
                PermissionRow("悬浮窗权限", "在其他应用上方确认账单，未开启时使用应用内确认页", permissions.overlay) {
                    AutoStarter.openOverlaySettings(this@AutoSettingActivity)
                }
            }
            if (!sms) {
                PermissionRow("通知使用权", "开启后可识别所选应用的支付、收款和银行动账通知", permissions.notificationAccess,
                    ::openNotificationAccess)
            }
            PermissionRow("发送通知", "关闭后收不到待确认提醒，可回到一点记处理", permissions.notifications, ::openNotifications)
        }
    }

    @Composable
    private fun PermissionRow(title: String, summary: String, granted: Boolean, onClick: () -> Unit) {
        ArrowPreference(title = title, summary = summary, endActions = {
            val colors = MiuixTheme.colorScheme
            Text(if (granted) "已开启" else "未开启", Modifier.padding(end = 5.dp), fontSize = 14.sp,
                color = if (granted) colors.onSurfaceVariantSummary else colors.primary)
        }, onClick = onClick)
    }

    @Composable
    private fun Toggle(
        title: String,
        property: KMutableProperty0<Boolean>,
        summary: String? = null,
        onChanged: (() -> Unit)? = null
    ) {
        var checked by remember { mutableStateOf(property.get()) }
        SwitchPreference(title = title, summary = summary, checked = checked, onCheckedChange = {
            property.set(it)
            checked = it
            onChanged?.invoke()
        })
    }

    @Composable
    private fun Choice(title: Int, property: KMutableProperty0<Int>, labels: Array<String>) {
        var selected by remember { mutableIntStateOf(property.get().coerceIn(labels.indices)) }
        WindowDropdownPreference(title = getString(title), items = labels.toList(), selectedIndex = selected,
            onSelectedIndexChange = {
                property.set(it)
                selected = it
            })
    }

    private fun openDetails() {
        DetailListActivity.startFiltered(
            context = this, from = DetailEntity.FROM_AUTO, title = getString(R.string.auto_detail_list_title),
            crossBook = true, limit = 500, emptyTipRes = R.string.auto_detail_empty_tip, allTime = true
        )
    }

    private fun openAccessibility() {
        settings.prepareServiceAuthorization()
        AutoStarter.openAccessibilitySettings(this)
    }

    private fun openAppSettings() {
        val intent = Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + packageName))
        runCatching { startActivity(intent) }.onFailure { AutoStarter.toast(this, "请在系统设置中授予一点记短信接收权限") }
    }

    private fun openNotificationAccess() {
        if (!permissions.notificationAccess) AutoStarter.toast(this, "请开启「一点记」的通知使用权")
        AutoStarter.openNotificationListenerSettings(this)
    }

    private fun openNotifications() {
        val permission = Manifest.permission.POST_NOTIFICATIONS
        if (AutoStarter.needsNotificationPermission(this) &&
            (!settings.requestedNotifications || shouldShowRequestPermissionRationale(permission))
        ) {
            settings.requestedNotifications = true
            requestNotifications.launch(permission)
        } else {
            AutoStarter.openAppNotificationSettings(this)
        }
    }

    private fun onConfirmPanelChanged() {
        refreshPermissions()
        if (!permissions.needsOverlay) return
        showLedgerMessage("尚未开启悬浮窗权限", "开启后可在付款页面直接确认账单。暂不授权时，将使用应用内确认页。",
            getString(R.string.auto_permission_overlay_go)) { AutoStarter.openOverlaySettings(this) }
    }

    private fun refreshPermissions() {
        permissions = AutoStarter.permissions(this)
        autoEnabled = settings.enabled
        receiveSms = SmsPermission.granted(this)
        smsEnabled = settings.smsEnabled && receiveSms
    }

    override fun onResume() {
        super.onResume()
        refreshPermissions()
        refreshBookName()
        lifecycleScope.launch { drafts = AppDatabase.get(this@AutoSettingActivity).autoDao().unreadCount() }
    }

    private fun onAutoRowClick() {
        if (autoEnabled) {
            settings.enabled = false
            AutoAccessibilityService.refreshForegroundState()
            autoEnabled = false
            return
        }
        refreshPermissions()
        if (permissions.nextStep == Step.ENABLE) enableAutoService() else showPermissionCheck()
    }

    private fun showPermissionCheck(sms: Boolean = false) {
        fun currentStep() = if (sms) permissions.smsStep(receiveSms) else permissions.nextStep
        checkingPermissions = true
        checkingSms = sms
        showLedgerPicker(onCancel = { checkingPermissions = false }) { close ->
            val dismiss = {
                checkingPermissions = false
                close()
            }
            PickerPanel(if (sms) "短信识别权限检查" else "自动记账权限检查", dismiss) {
                Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
                    PermissionCards(Modifier, setup = true, sms = sms)
                }
                val step = currentStep()
                PickerConfirm(step.label) {
                    refreshPermissions()
                    if (currentStep() != step) return@PickerConfirm
                    when (step) {
                        Step.SOURCES -> AutoConfigActivity.start(this@AutoSettingActivity)
                        Step.ACCESSIBILITY -> openAccessibility()
                        Step.RECEIVE_SMS -> requestSms.launch(Manifest.permission.RECEIVE_SMS)
                        Step.SKIP_OPTIONAL, Step.ENABLE, Step.ENABLE_SMS -> {
                            dismiss()
                            if (sms) enableSms() else enableAutoService()
                        }
                    }
                }
            }
        }
    }

    private fun onSmsRowClick() {
        refreshPermissions()
        if (smsEnabled) {
            settings.smsEnabled = false
            smsEnabled = false
            return
        }
        if (!receiveSms) settings.smsEnabled = false
        if (permissions.smsStep(receiveSms) == Step.ENABLE_SMS) enableSms() else showPermissionCheck(sms = true)
    }

    private fun enableSms() {
        settings.smsEnabled = true
        smsEnabled = true
        AutoStarter.toast(this, "已开启短信识别")
    }

    private fun enableAutoService() {
        AutoAccessibilityService.paused = false
        settings.enabled = true
        autoEnabled = true
        AutoAccessibilityService.refreshForegroundState()
        AutoStarter.toast(this, "已开启自动记账")
    }

    private fun pickBook() {
        lifecycleScope.launch {
            val books = AppDatabase.get(this@AutoSettingActivity).accountBookDao().all()
            val labels = ArrayList<String>()
            labels.add(getString(R.string.auto_book_default_cur))
            labels.add(getString(R.string.auto_book_default))
            books.forEach { labels.add(it.name) }
            val checked = when {
                settings.bookMode > 0L -> {
                    val index = books.indexOfFirst { it.id == settings.bookMode }
                    if (index >= 0) index + 2 else 0
                }
                settings.bookMode == 0L -> 0
                else -> 1
            }
            chooseOne(getString(R.string.auto_account_book_setting), labels, checked.coerceIn(0, labels.size - 1)) { which ->
                settings.bookMode = when {
                    which == 0 -> 0L
                    which == 1 -> -1L
                    else -> books[which - 2].id
                }
                refreshBookName()
            }
        }
    }

    private fun refreshBookName() {
        lifecycleScope.launch {
            val mode = settings.bookMode
            val text = when {
                mode > 0L -> AppDatabase.get(this@AutoSettingActivity).accountBookDao().find(mode)?.name
                    ?: getString(R.string.auto_book_default_cur)
                mode == 0L -> getString(R.string.auto_book_default_cur)
                else -> getString(R.string.auto_book_default)
            }
            bookName = text
        }
    }

    private fun openHelp(page: String) {
        HelpActivity.start(this, "file:///android_asset/support/auto/" + page + ".html")
    }

    private fun isSimplifiedChinese(): Boolean =
        java.util.Locale.getDefault().language.equals("zh", true)

    companion object {
        private const val STATE_CHECKING = "checking_auto_permissions"
        private const val STATE_CHECKING_SMS = "checking_sms_permissions"

        fun start(context: android.content.Context) = AutoStarter.start(context)

        /** 原版 AutoSettingActivity.canUse()。 */
        fun canUse(context: android.content.Context): Boolean = AutoStarter.canUse(context)
    }
}
