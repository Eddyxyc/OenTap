package com.oentap.ledger.main

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Bundle
import android.view.View
import com.oentap.ledger.core.base.ThemedActivity
import androidx.core.content.ContextCompat
import androidx.core.view.GravityCompat
import androidx.fragment.app.Fragment
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.flowWithLifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import androidx.viewpager2.adapter.FragmentStateAdapter
import androidx.viewpager2.widget.ViewPager2
import androidx.activity.addCallback
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.oentap.ledger.ui.LedgerAction
import com.oentap.ledger.ui.showLedgerActions
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import com.oentap.ledger.R
import com.oentap.ledger.ui.glass.GlassBottomTab
import com.oentap.ledger.ui.glass.GlassBottomTabs
import com.oentap.ledger.ui.LedgerAddButton
import com.oentap.ledger.ui.LedgerMenu
import com.oentap.ledger.ui.ledgerContent
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme
import com.oentap.ledger.core.Settings
import com.oentap.ledger.account.AccountFragment
import com.oentap.ledger.auto.AutoConfirmHost
import com.oentap.ledger.auto.AutoStarter
import com.oentap.ledger.chart.ChartFragment
import com.oentap.ledger.core.base.XxFragment
import com.oentap.ledger.core.util.DateUtils
import com.oentap.ledger.core.util.applyRecentsSetting
import com.oentap.ledger.data.AppDatabase
import com.oentap.ledger.databinding.MainActivityBinding

/**
 * 主框架：ViewPager 三页（明细/账户/报表）+ 底部导航 + 左侧抽屉。
 */
class MainActivity : ThemedActivity() {

    companion object {
        const val EXTRA_IMPORTED_BOOK = "com.oentap.ledger.IMPORTED_BOOK"
    }

    override fun attachBaseContext(newBase: android.content.Context) {
        super.attachBaseContext(com.oentap.ledger.core.util.FontScaleHelper.wrap(newBase))
    }

    private lateinit var binding: MainActivityBinding

    private lateinit var pager: ViewPager2
    private var tabOrder by mutableStateOf(listOf(0, 1, 2))
    private var currentPage by mutableIntStateOf(0)
    private var showNavigation by mutableStateOf(true)
    private var addPosition by mutableIntStateOf(0)
    private var checkAutoOnLaunch = false
    private val pageChanges = MutableStateFlow(0L)
    private var lastDay = DateUtils.dayStart(System.currentTimeMillis())

    /** 每个视图只消费一次同一版本。隐藏时的多次更新在下次显示时合并。 */
    internal fun observePage(page: XxFragment<*>) {
        val owner = page.viewLifecycleOwner
        owner.lifecycleScope.launch {
            pageChanges.flowWithLifecycle(owner.lifecycle, Lifecycle.State.RESUMED)
                .distinctUntilChanged()
                .collect { page.onShow() }
        }
    }

    /** 数据恢复后重建页面，让首页/账户/报表立刻读到新数据（原版 g4/c.java:22-25 的全局刷新）。 */
    private val restoredReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (isFinishing || isDestroyed) return
            android.util.Log.i("XxRestore", "数据恢复完成，重建首页")
            recreate()
        }
    }

    /** 系统时间变化时刷新桌面小组件（原版 main/MainActivity.java:70-76 的运行期注册；ACTION_TIME_TICK 只能动态注册）。 */
    private val timeReceiver = object : BroadcastReceiver() {
        private val widgets = com.oentap.ledger.appwidget.SystemTimeReceiver()

        override fun onReceive(context: Context, intent: Intent) {
            widgets.onReceive(context, intent)
            val today = DateUtils.dayStart(System.currentTimeMillis())
            if (today != lastDay || intent.action != Intent.ACTION_TIME_TICK) {
                lastDay = today
                pageChanges.value++
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        checkAutoOnLaunch = savedInstanceState == null && !intent.getBooleanExtra(EXTRA_IMPORTED_BOOK, false)
        enableEdgeToEdge()
        binding = MainActivityBinding.inflate(layoutInflater)
        setContentView(binding.root)
        com.oentap.ledger.core.util.SystemBars.apply(this)
        binding.layoutLock.visibility = View.GONE

        applyBottomBarSettings()
        currentPage = savedInstanceState?.getInt("page")
            ?: if (intent.getBooleanExtra(EXTRA_IMPORTED_BOOK, false)) 0 else tabOrder.first()
        binding.ledgerShell.ledgerContent { LedgerShell() }
        onBackPressedDispatcher.addCallback(this) {
            when {
                binding.drawerLayout.isDrawerOpen(GravityCompat.START) -> binding.drawerLayout.closeDrawer(GravityCompat.START)
                currentPage != 0 && ::pager.isInitialized -> pager.setCurrentItem(0, false)
                else -> finishAfterTransition()
            }
        }
        setupDrawer()
        // 悬浮窗在主页上直接入账时，底下的页面始终处于 RESUMED，不会再收到 onResume。
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.RESUMED) {
                AppDatabase.get(this@MainActivity).invalidationTracker
                    .createFlow("detail", "auto_draft", emitInitialState = false)
                    .collect { pageChanges.value++ }
            }
        }
        ContextCompat.registerReceiver(
            this,
            restoredReceiver,
            IntentFilter(com.oentap.ledger.transfer.backup.BackupManager.ACTION_DATA_RESTORED),
            ContextCompat.RECEIVER_NOT_EXPORTED
        )
        val timeFilter = IntentFilter().apply {
            addAction(Intent.ACTION_TIME_TICK)
            addAction(Intent.ACTION_TIME_CHANGED)
            addAction(Intent.ACTION_TIMEZONE_CHANGED)
        }
        try {
            ContextCompat.registerReceiver(this, timeReceiver, timeFilter, ContextCompat.RECEIVER_NOT_EXPORTED)
        } catch (t: Throwable) {
            // 注册失败不影响主流程
        }
        // 原版 MainActivity.java:226 → MainViewModel.setupShortcuts(this)：桌面长按动态快捷方式（记一笔/模板/搜索）
        lifecycleScope.launch(Dispatchers.IO) { com.oentap.ledger.core.AppShortcuts.setupDynamic(applicationContext) }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (intent.getBooleanExtra(EXTRA_IMPORTED_BOOK, false)) {
            // Rebind all three pages after the import transaction changes the active book.
            currentPage = 0
            recreate()
        }
    }

    override fun onDestroy() {
        try {
            unregisterReceiver(restoredReceiver)
        } catch (t: Throwable) {
            // 未注册或重复注销时忽略
        }
        try {
            unregisterReceiver(timeReceiver)
        } catch (t: Throwable) {
            // 未注册或重复注销时忽略
        }
        super.onDestroy()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putInt("page", currentPage)
        super.onSaveInstanceState(outState)
    }

    // AndroidView attaches after Activity state restoration. Let the adapter bind
    // restored fragment views to their page containers when they become available.
    private fun newPager(context: Context): ViewPager2 {
        pager = ViewPager2(context).apply {
            id = R.id.viewpager
            offscreenPageLimit = 2
        }
        pager.adapter = object : FragmentStateAdapter(this) {
            override fun getItemCount() = 3
            override fun createFragment(position: Int): Fragment = when (position) {
                0 -> HomeFragment()
                1 -> AccountFragment()
                else -> ChartFragment()
            }
        }
        pager.setCurrentItem(currentPage, false)
        pager.registerOnPageChangeCallback(object : ViewPager2.OnPageChangeCallback() {
            override fun onPageSelected(position: Int) { currentPage = position }
        })
        return pager
    }

    private fun applyBottomBarSettings() {
        val settings = Settings.get(this)
        showNavigation = settings.showBottomBar
        addPosition = settings.fabPosition.coerceIn(0, 2)
        tabOrder = when (settings.bottomBarStyle) {
            1 -> listOf(0, 2, 1)
            2 -> listOf(1, 0, 2)
            else -> listOf(0, 1, 2)
        }
    }

    @Composable
    private fun LedgerShell() {
        val backdrop = rememberLayerBackdrop()
        Box(Modifier.fillMaxSize()) {
            val centered = addPosition == 1
            val extraSpace = if (centered && showNavigation) 74.dp else 0.dp
            Box(Modifier.fillMaxSize().layerBackdrop(backdrop).background(MiuixTheme.colorScheme.surface)) {
                // Keep the status inset on the shell when ViewPager2 recycles a page.
                AndroidView(factory = ::newPager,
                    modifier = Modifier.fillMaxSize().statusBarsPadding().padding(bottom = extraSpace))
            }
            @Composable fun AddButton() {
                LedgerAddButton(
                    backdrop = backdrop,
                    onClick = { com.oentap.ledger.main.entry.DetailCreateActivity.start(this@MainActivity) },
                    onLongClick = ::longPressAdd
                )
            }
            if (centered) {
                Box(Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = 12.dp + extraSpace)) {
                    AddButton()
                }
            }
            Row(Modifier.align(Alignment.BottomCenter).navigationBarsPadding()
                .padding(horizontal = 16.dp, vertical = 12.dp).widthIn(max = 480.dp).fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                if (addPosition == 2) AddButton()
                if (showNavigation) {
                    val labels = listOf("首页", "账户", "报表")
                    val icons = listOf(R.drawable.ot_home, R.drawable.ot_wallet, R.drawable.ot_stats)
                    key(tabOrder) {
                        GlassBottomTabs(
                            selectedTabIndex = { tabOrder.indexOf(currentPage) },
                            onTabSelected = { pager.setCurrentItem(tabOrder[it], false) },
                            backdrop = backdrop, tabsCount = tabOrder.size, modifier = Modifier.weight(1f)
                        ) {
                            tabOrder.forEach { page ->
                                GlassBottomTab(onClick = { pager.setCurrentItem(page, false) },
                                    modifier = Modifier.semantics { selected = currentPage == page }) {
                                    val tint = MiuixTheme.colorScheme.onSurface
                                    Icon(painterResource(icons[page]), null, Modifier.size(24.dp), tint = tint)
                                    Text(labels[page], color = tint, fontSize = 12.sp)
                                }
                            }
                        }
                    }
                } else Spacer(Modifier.weight(1f))
                if (addPosition == 0) AddButton()
            }
        }
    }

    private fun longPressAdd() {
        val settings = Settings.get(this)
        fun voice() = com.oentap.ledger.voice.VoiceEntryActivity.start(this)
        fun template() = startActivity(Intent(this, com.oentap.ledger.main.entry.DetailCreateActivity::class.java)
            .putExtra(com.oentap.ledger.core.AppShortcuts.EXTRA_INIT_TEMPLATE, true))
        when (settings.longClickAction) {
            0 -> voice()
            1 -> template()
            else -> showLedgerActions(
                title = "长按加号",
                subtitle = "选择今后长按时打开的功能，可在记账设置中更改。",
                actions = listOf(
                    LedgerAction(getString(R.string.home_voice), R.drawable.ic_action_voice) {
                        settings.longClickAction = 0
                        voice()
                    },
                    LedgerAction(getString(R.string.template_label), R.drawable.ot_template) {
                        settings.longClickAction = 1
                        template()
                    }
                )
            )
        }
    }

    private fun setupDrawer() {
        val settings = Settings.get(this)
        val now = System.currentTimeMillis()
        if (settings.firstStart == 0L) settings.firstStart = now
        val days = kotlin.math.ceil((now - settings.firstStart) / 86400000.0).toInt().coerceAtLeast(1)
        binding.leftNavView.ledgerContent { LedgerMenu(days, ::openMenuItem) }
    }

    private fun openMenuItem(id: Int) {
        binding.drawerLayout.closeDrawer(GravityCompat.START)
        when (id) {
            R.id.navigation_auto -> com.oentap.ledger.auto.AutoSettingActivity.start(this)
            R.id.navigation_cycle -> com.oentap.ledger.budget.CycleListActivity.start(this)
            R.id.navigation_bx -> startActivity(android.content.Intent(this, com.oentap.ledger.bx.BxActivity::class.java))
            R.id.navigation_pre -> com.oentap.ledger.bx.PreActivity.start(this, 1)
            R.id.navigation_setting -> startActivity(android.content.Intent(this, com.oentap.ledger.setting.SettingActivity::class.java))
            R.id.navigation_backup -> com.oentap.ledger.transfer.TransferEntry.openBackup(this)
            R.id.navigation_export -> com.oentap.ledger.transfer.TransferEntry.openImportExport(this)
            R.id.navigation_recycle -> startActivity(
                android.content.Intent(this, com.oentap.ledger.extra.RecycleTypeActivity::class.java)
            )
            R.id.navigation_help -> com.oentap.ledger.extra.HelpActivity.start(this)
            R.id.navigation_vip -> com.oentap.ledger.setting.SettingNav.open(this, "com.oentap.ledger.setting.AboutActivity")
        }
    }

    override fun onResume() {
        super.onResume()
        // 从其他 Activity 返回时账本、设置和数据都可能已变；底栏切页不会经过这里。
        lastDay = DateUtils.dayStart(System.currentTimeMillis())
        pageChanges.value++
        applyRecentsSetting()
        applyBottomBarSettings()
        runCatching { com.oentap.ledger.appwidget.AppWidget.refresh(this) }
        // 自动记账识别结果在后台没能弹面板（无悬浮窗权限 + 后台启动限制）时，回到前台补弹确认
        val showedBill = runCatching { AutoConfirmHost.showPending(this) }.getOrDefault(false)
        if (checkAutoOnLaunch) {
            checkAutoOnLaunch = false
            if (!showedBill && !AutoConfirmHost.isShowing) AutoStarter.checkOnLaunch(this)
        }
    }

    fun openDrawer() {
        if (!binding.drawerLayout.isDrawerOpen(GravityCompat.START)) {
            binding.drawerLayout.openDrawer(GravityCompat.START)
        }
    }
}
