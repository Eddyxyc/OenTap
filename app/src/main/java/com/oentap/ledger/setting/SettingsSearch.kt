package com.oentap.ledger.setting

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.oentap.ledger.ui.PickerPanel
import com.oentap.ledger.ui.PickerSearch
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme
import java.util.Locale

/** 设置搜索点进去后要打开的页面（导入导出另带默认 Tab，备份走 TransferEntry）。 */
internal enum class SettingsDestination {
    THEME, HOME, BOOK, CREATE, CHART, CHART_HOME, NOTIFY,
    IMPORT_EXPORT, EXPORT, BACKUP, LOCK, MORE, ABOUT
}

/** 一条可搜索的设置项：标题 + 所属页面 + 点击后进入的页面 + 额外的中英文关键词。 */
internal data class SettingsSearchItem(
    val title: String,
    val page: String,
    val destination: SettingsDestination,
    val keywords: List<String> = emptyList()
)

internal data class SettingsSearchSection(val title: String?, val items: List<SettingsSearchItem>)

private fun mainItem(title: String, destination: SettingsDestination, vararg keywords: String) =
    SettingsSearchItem(title = title, page = "设置", destination = destination, keywords = keywords.toList())

private fun subItem(title: String, page: String, destination: SettingsDestination, vararg keywords: String) =
    SettingsSearchItem(title = title, page = page, destination = destination, keywords = keywords.toList())

/** 空查询时按设置主页的分组顺序展示全部条目；有查询时只展示命中的条目。 */
internal val settingsSearchSections: List<SettingsSearchSection> = listOf(
    SettingsSearchSection("设置", listOf(
        mainItem("外观模式", SettingsDestination.THEME,
            "跟随系统", "浅色", "深色", "夜间模式", "主题模式", "颜色模式", "暗色模式",
            "dark mode", "light mode", "theme mode", "appearance"),
        mainItem("主题与显示", SettingsDestination.THEME,
            "主题", "显示", "外观", "界面", "主题设置", "显示设置", "theme", "display", "appearance"),
        mainItem("自定义首页", SettingsDestination.HOME,
            "首页", "首页设置", "布局", "三栏", "封面", "卡片", "home", "home page", "home setting"),
        mainItem("账本管理", SettingsDestination.BOOK,
            "账本", "账本设置", "类别", "分类", "标签", "角色", "商家", "币种", "本位币",
            "book", "category", "tag", "member", "shop", "currency"),
        mainItem("记账设置", SettingsDestination.CREATE,
            "记账", "记一笔", "记账偏好", "记账选项", "键盘", "备注", "标签多选", "create", "record"),
        mainItem("报表与统计", SettingsDestination.CHART,
            "报表", "统计", "图表", "卡片顺序", "起始日", "chart", "report", "statistics"),
        mainItem("通知与提醒", SettingsDestination.NOTIFY,
            "通知", "提醒", "每日记账提醒", "还款提醒", "借贷提醒", "notify", "notification", "reminder"),
        mainItem("账单导入与导出", SettingsDestination.IMPORT_EXPORT,
            "账单", "导入", "导出", "导入导出", "数据迁移", "分享",
            "import", "export", "csv", "excel", "xls", "xlsx"),
        mainItem("数据备份与恢复", SettingsDestination.BACKUP,
            "备份", "恢复", "还原", "云盘", "同步", "数据备份", "backup", "restore", "webdav", "sync"),
        mainItem("应用锁", SettingsDestination.LOCK,
            "锁", "隐私", "安全", "密码", "指纹", "手势", "加密",
            "lock", "privacy", "security", "password", "fingerprint", "gesture"),
        mainItem("扩展功能", SettingsDestination.MORE,
            "扩展", "更多", "小组件", "快捷方式", "接口", "more", "extension", "widget", "shortcut",
            "url scheme", "scheme"),
        mainItem("关于一点记", SettingsDestination.ABOUT,
            "关于", "版本", "更新", "帮助", "日志", "about", "version", "update", "help", "log", "oentap")
    )),
    SettingsSearchSection("主题与显示", listOf(
        subItem("动态主题", "主题与显示", SettingsDestination.THEME,
            "壁纸", "取色", "系统壁纸", "自动取色", "莫奈", "dynamic", "dynamic color", "monet",
            "wallpaper", "android 12", "主题色"),
        subItem("主题色", "主题与显示", SettingsDestination.THEME,
            "颜色", "配色", "强调色", "主色", "自定义颜色", "accent", "color", "palette", "theme color"),
        subItem("深色模式", "主题与显示", SettingsDestination.THEME,
            "浅色", "深色", "跟随系统", "夜间", "夜间模式", "暗色", "dark mode", "dark", "light",
            "night", "模式"),
        subItem("收支配色", "主题与显示", SettingsDestination.THEME,
            "金额颜色", "支出红色", "收入绿色", "支出", "收入", "红色", "绿色", "amount color"),
        subItem("金额字体", "主题与显示", SettingsDestination.THEME,
            "字体", "数字字体", "内置字体", "跟随系统字体", "font"),
        subItem("字体大小", "主题与显示", SettingsDestination.THEME,
            "字号", "字体缩放", "缩放", "大小", "字体", "font size", "font scale"),
        subItem("主页导航顺序", "主题与显示", SettingsDestination.THEME,
            "底部栏", "底部栏样式", "底部导航", "导航栏", "导航", "顺序", "底部导航栏", "首页导航",
            "bottom bar", "navigation", "tab", "order"),
        subItem("主页底部导航栏", "主题与显示", SettingsDestination.THEME,
            "底部栏", "导航栏", "底部导航", "显示底部栏", "隐藏底部栏", "show bottom bar", "navigation", "bar"),
        subItem("明细列表样式", "主题与显示", SettingsDestination.THEME,
            "明细列表", "列表样式", "明细样式", "明细", "list style", "detail style", "detail"),
        subItem("隐藏系统明细", "主题与显示", SettingsDestination.THEME,
            "系统明细", "退款", "分期", "隐藏", "system detail", "hide"),
        subItem("记账时间", "主题与显示", SettingsDestination.THEME,
            "显示时间", "具体时间", "时间", "只显示日期", "time"),
        subItem("日期简写", "主题与显示", SettingsDestination.THEME,
            "日期格式", "日期", "今天", "昨天", "date format", "date"),
        subItem("类别 - 圆形图标", "主题与显示", SettingsDestination.THEME,
            "类别图标", "圆形图标", "图标", "圆角", "round icon", "category icon"),
        subItem("账户 - 圆形图标", "主题与显示", SettingsDestination.THEME,
            "账户图标", "圆形图标", "图标", "圆角", "round icon", "account icon"),
        subItem("功能开关", "主题与显示", SettingsDestination.THEME,
            "功能展示", "功能模块", "自定义功能", "开启功能", "移除功能", "feature", "function")
    )),
    SettingsSearchSection("自定义首页", listOf(
        subItem("账本封面", "自定义首页", SettingsDestination.HOME,
            "封面", "封面图", "更换封面", "账本图片", "cover", "book cover"),
        subItem("封面文字", "自定义首页", SettingsDestination.HOME,
            "封面文字颜色", "文字颜色", "浅色", "深色", "cover text"),
        subItem("数据一", "自定义首页", SettingsDestination.HOME,
            "首页三栏", "第一栏", "结余", "口径", "首页数据", "home data", "first column"),
        subItem("数据二", "自定义首页", SettingsDestination.HOME,
            "第二栏", "收入", "口径", "second column"),
        subItem("数据三", "自定义首页", SettingsDestination.HOME,
            "第三栏", "支出", "口径", "third column"),
        subItem("首页下拉操作", "自定义首页", SettingsDestination.HOME,
            "下拉", "刷新", "下拉刷新", "refresh", "pull down"),
        subItem("最近明细数量", "自定义首页", SettingsDestination.HOME,
            "明细数量", "最近明细", "显示条数", "4条", "5条", "6条", "detail count"),
        subItem("显示快捷入口", "自定义首页", SettingsDestination.HOME,
            "快捷入口", "quick entry", "shortcut"),
        subItem("显示预算", "自定义首页", SettingsDestination.HOME,
            "预算", "首页预算", "budget"),
        subItem("隐藏「更多预算」按钮", "自定义首页", SettingsDestination.HOME,
            "更多预算", "隐藏更多预算", "预算按钮", "hide more budget"),
        subItem("点击封面切换账本", "自定义首页", SettingsDestination.HOME,
            "封面切换账本", "切换账本", "点击封面", "switch book"),
        subItem("卡片顺序", "自定义首页", SettingsDestination.HOME,
            "首页卡片", "卡片排序", "排序", "拖动排序", "card order", "home card")
    )),
    SettingsSearchSection("账本管理", listOf(
        subItem("支出", "账本管理", SettingsDestination.BOOK,
            "类别", "类别管理", "分类", "支出类别", "expense", "category"),
        subItem("收入", "账本管理", SettingsDestination.BOOK,
            "类别", "类别管理", "分类", "收入类别", "income", "category"),
        subItem("转账", "账本管理", SettingsDestination.BOOK,
            "类别", "类别管理", "分类", "转账类别", "transfer", "category"),
        subItem("借贷", "账本管理", SettingsDestination.BOOK,
            "类别", "类别管理", "分类", "借贷类别", "loan", "borrow", "category"),
        subItem("系统", "账本管理", SettingsDestination.BOOK,
            "类别", "类别管理", "分类", "系统类别", "system", "category"),
        subItem("标签", "账本管理", SettingsDestination.BOOK, "标签管理", "tag"),
        subItem("角色", "账本管理", SettingsDestination.BOOK, "角色管理", "成员", "成员管理", "member", "role"),
        subItem("商家", "账本管理", SettingsDestination.BOOK, "商家管理", "商户", "shop", "merchant"),
        subItem("本位币", "账本管理", SettingsDestination.BOOK,
            "账本币种", "币种", "货币", "汇率", "currency", "base currency")
    )),
    SettingsSearchSection("记账设置", listOf(
        subItem("初始选中类型", "记账设置", SettingsDestination.CREATE,
            "默认类型", "默认选中", "初始类型", "记账类型", "default tab", "initial type"),
        subItem("常用类别数量", "记账设置", SettingsDestination.CREATE,
            "常用类别", "类别数量", "常用分类", "类别个数", "category count", "frequent category"),
        subItem("备注设置", "记账设置", SettingsDestination.CREATE,
            "备注", "常用备注", "历史备注", "remark", "memo", "note"),
        subItem("记账选项", "记账设置", SettingsDestination.CREATE,
            "底部选项", "选项顺序", "底部两排选项", "选项显示", "action", "option"),
        subItem("再记重置项", "记账设置", SettingsDestination.CREATE,
            "再记", "重置", "重置项", "继续记账", "reset", "again"),
        subItem("复制保留时间", "记账设置", SettingsDestination.CREATE,
            "复制明细", "复制", "保留时间", "copy", "duplicate"),
        subItem("标签默认多选", "记账设置", SettingsDestination.CREATE,
            "标签多选", "标签", "多选", "多选模式", "tag", "multi select"),
        subItem("账单图片质量", "记账设置", SettingsDestination.CREATE,
            "图片质量", "图片", "照片", "image quality", "photo", "picture"),
        subItem("自动删除相册图片", "记账设置", SettingsDestination.CREATE,
            "删除原图", "相册", "图片", "auto delete image", "gallery"),
        subItem("自动记忆账户", "记账设置", SettingsDestination.CREATE,
            "记忆账户", "账户记忆", "自动切换账户", "remember account"),
        subItem("自动记忆角色", "记账设置", SettingsDestination.CREATE,
            "记忆角色", "角色记忆", "自动切换角色", "remember member"),
        subItem("数字键盘触感反馈", "记账设置", SettingsDestination.CREATE,
            "键盘触感", "触感", "震动", "反馈", "键盘", "haptic", "vibrate", "vibration", "keyboard"),
        subItem("默认显示+-×÷按钮", "记账设置", SettingsDestination.CREATE,
            "计算器", "加减乘除", "符号", "键盘", "calculator", "keyboard"),
        subItem("倒序排列数字按键", "记账设置", SettingsDestination.CREATE,
            "倒序", "数字键盘", "键盘", "按键", "keyboard", "reverse"),
        subItem("按键大小", "记账设置", SettingsDestination.CREATE,
            "键盘大小", "按键", "大小", "键盘", "keyboard size", "key size"),
        subItem("保存地理位置信息", "记账设置", SettingsDestination.CREATE,
            "定位", "位置", "地理", "地点", "location", "gps")
    )),
    SettingsSearchSection("报表与统计", listOf(
        subItem("自定义报表首页", "报表与统计", SettingsDestination.CHART,
            "报表首页", "首页卡片", "报表布局", "报表卡片", "custom chart", "report home"),
        subItem("每月起始日", "报表与统计", SettingsDestination.CHART,
            "月起始日", "每月开始", "月起始", "月初", "月结日", "month start", "month start day"),
        subItem("每周起始日", "报表与统计", SettingsDestination.CHART,
            "周起始日", "每周开始", "周起始", "周一", "周日", "week start", "week start day"),
        subItem("报表小结", "报表与统计", SettingsDestination.CHART_HOME,
            "月度总结", "年度总结", "收支总结", "总结", "心得", "报表总结", "summary", "monthly summary"),
        subItem("标签报表中显示「无标签」数据", "报表与统计", SettingsDestination.CHART_HOME,
            "标签报表", "无标签", "标签", "tag report"),
        subItem("商家报表中显示「无商家」数据", "报表与统计", SettingsDestination.CHART_HOME,
            "商家报表", "无商家", "商家", "shop report"),
        subItem("卡片顺序", "报表与统计", SettingsDestination.CHART_HOME,
            "报表卡片", "卡片排序", "报表排序", "拖动排序", "card order", "chart card")
    )),
    SettingsSearchSection("通知与提醒", listOf(
        subItem("自动记账常驻通知设置", "通知与提醒", SettingsDestination.NOTIFY,
            "自动记账", "常驻通知", "通知栏", "常驻", "通知设置", "notification", "ongoing"),
        subItem("每日记账提醒", "通知与提醒", SettingsDestination.NOTIFY,
            "每日记账", "记账提醒", "提醒时间", "定时提醒", "daily reminder", "daily", "reminder"),
        subItem("信用账户还款提醒", "通知与提醒", SettingsDestination.NOTIFY,
            "信用账户", "信用卡", "信用卡还款提醒", "还款提醒", "还款", "credit", "credit card", "repayment"),
        subItem("借贷收还款提醒", "通知与提醒", SettingsDestination.NOTIFY,
            "借贷", "借贷提醒", "收还款", "借还款", "借贷收还款", "loan", "borrow", "repayment")
    )),
    SettingsSearchSection("账单导入与导出", listOf(
        subItem("账单导入", "账单导入与导出", SettingsDestination.IMPORT_EXPORT,
            "导入", "导入账单", "导入文件", "微信", "支付宝", "csv", "excel", "xls", "xlsx",
            "获取模板文件", "导入记录", "import", "bill import"),
        subItem("账单导出", "账单导入与导出", SettingsDestination.EXPORT,
            "导出", "导出账单", "导出为Excel", "excel", "xls", "csv", "时间范围", "高级设置",
            "账单图片", "导出字段", "export", "bill export")
    )),
    SettingsSearchSection("数据备份与恢复", listOf(
        subItem("本地备份", "数据备份与恢复", SettingsDestination.BACKUP,
            "本地", "备份路径", "自动备份", "选择目录", "恢复默认", "local backup", "local"),
        subItem("云盘备份", "数据备份与恢复", SettingsDestination.BACKUP,
            "云盘", "WebDAV", "坚果云", "账号", "自动备份", "快速同步", "仅WiFi", "云备份",
            "cloud", "webdav", "sync"),
        subItem("备份路径", "数据备份与恢复", SettingsDestination.BACKUP,
            "本地备份", "目录", "文件夹", "backup path", "folder", "saf"),
        subItem("自动备份", "数据备份与恢复", SettingsDestination.BACKUP,
            "自动备份", "备份间隔", "时间间隔", "backup", "auto backup"),
        subItem("快速同步", "数据备份与恢复", SettingsDestination.BACKUP,
            "多台设备", "同步", "sync", "webdav", "云盘"),
        subItem("自动备份的时间间隔", "数据备份与恢复", SettingsDestination.BACKUP,
            "备份间隔", "时间间隔", "间隔", "小时", "backup interval", "auto backup"),
        subItem("本机名称", "数据备份与恢复", SettingsDestination.BACKUP,
            "设备名称", "备份文件名", "device name", "device"),
        subItem("自动管理备份文件", "数据备份与恢复", SettingsDestination.BACKUP,
            "备份文件管理", "保留份数", "自动清理", "自动删除备份", "backup manage"),
        subItem("恢复数据", "数据备份与恢复", SettingsDestination.BACKUP,
            "恢复", "还原", "导入备份", "restore", "recover"),
        subItem("立即备份", "数据备份与恢复", SettingsDestination.BACKUP,
            "备份数据", "马上备份", "手动备份", "backup now", "backup")
    )),
    SettingsSearchSection("应用锁", listOf(
        subItem("指纹解锁", "应用锁", SettingsDestination.LOCK,
            "指纹", "指纹识别", "fingerprint", "biometric", "解锁"),
        subItem("手势解锁", "应用锁", SettingsDestination.LOCK,
            "手势", "手势密码", "图案", "pattern", "gesture", "解锁", "密码"),
        subItem("未解锁时允许快捷记账", "应用锁", SettingsDestination.LOCK,
            "快捷记账", "未解锁", "应用锁", "lock", "quick record")
    )),
    SettingsSearchSection("扩展功能", listOf(
        subItem("桌面小组件设置", "扩展功能", SettingsDestination.MORE,
            "桌面小组件", "小组件", "微件", "桌面", "widget", "app widget"),
        subItem("创建「记一笔」桌面快捷方式", "扩展功能", SettingsDestination.MORE,
            "快捷方式", "桌面快捷方式", "记一笔", "shortcut", "pin shortcut"),
        subItem("隐藏后台", "扩展功能", SettingsDestination.MORE,
            "最近任务", "后台", "隐藏", "recents", "hide recent", "background"),
        subItem("开启 URL Scheme", "扩展功能", SettingsDestination.MORE,
            "URL Scheme", "scheme", "接口", "外部应用", "deep link", "url"),
        subItem("URL Scheme 接口文档", "扩展功能", SettingsDestination.MORE,
            "接口文档", "URL Scheme", "文档", "scheme doc", "help")
    )),
    SettingsSearchSection("关于一点记", listOf(
        subItem("检查更新", "关于一点记", SettingsDestination.ABOUT,
            "更新", "升级", "新版本", "update", "upgrade"),
        subItem("使用帮助", "关于一点记", SettingsDestination.ABOUT,
            "帮助", "说明", "教程", "help", "guide"),
        subItem("版本", "关于一点记", SettingsDestination.ABOUT,
            "版本号", "版本信息", "当前版本", "version", "about", "OenTap")
    ))
)

private val settingsSearchItems: List<SettingsSearchItem> = settingsSearchSections.flatMap { it.items }

/**
 * 按空格分词，每个词都必须命中标题或关键词（大小写不敏感的包含匹配）；
 * 标题命中的条目排在仅关键词命中的条目前面，同档保持目录顺序。
 */
internal fun searchSettings(query: String): List<SettingsSearchItem> {
    val tokens = query.trim().lowercase(Locale.ROOT).split(Regex("\\s+")).filter { it.isNotEmpty() }
    if (tokens.isEmpty()) return emptyList()
    return settingsSearchItems.mapNotNull { item ->
        val title = item.title.lowercase(Locale.ROOT)
        val haystack = title + " " + item.keywords.joinToString(" ").lowercase(Locale.ROOT)
        if (!tokens.all { haystack.contains(it) }) return@mapNotNull null
        (if (tokens.all { title.contains(it) }) 0 else 1) to item
    }.sortedBy { it.first }.map { it.second }
}

@Composable
internal fun SettingsSearchPanel(
    onClose: () -> Unit,
    onOpen: (SettingsDestination) -> Unit
) {
    val colors = MiuixTheme.colorScheme
    var query by remember { mutableStateOf("") }
    val sections = remember(query) {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) settingsSearchSections
        else listOf(SettingsSearchSection(null, searchSettings(trimmed)))
    }
    PickerPanel("搜索设置", onClose) {
        PickerSearch("设置", query) { query = it }
        val shape = RoundedCornerShape(20.dp)
        LazyColumn(Modifier.weight(1f, fill = false).fillMaxWidth().heightIn(min = 60.dp, max = 430.dp)
            .clip(shape).background(colors.surfaceContainer), contentPadding = PaddingValues(6.dp)) {
            if (sections.all { it.items.isEmpty() }) {
                item(key = "empty") {
                    Text("没有匹配项", Modifier.padding(15.dp), fontSize = 15.sp,
                        color = colors.onSurfaceVariantSummary)
                }
            }
            sections.forEach { section ->
                val header = section.title
                if (header != null) {
                    item(key = "header:" + header) {
                        Text(header, Modifier.fillMaxWidth().padding(start = 12.dp, top = 10.dp, bottom = 6.dp),
                            fontSize = 13.sp, fontWeight = FontWeight.Medium, color = colors.onSurfaceVariantSummary)
                    }
                }
                items(section.items, key = {
                    (section.title.orEmpty()) + "|" + it.destination.name + "|" + it.title
                }) { item ->
                    SettingsSearchRow(item) { onOpen(item.destination) }
                }
            }
        }
    }
}

/** 结果行沿用 PickerPanel 内的圆角行样式，第一行标题、第二行所属页面。 */
@Composable
private fun SettingsSearchRow(item: SettingsSearchItem, onClick: () -> Unit) {
    val colors = MiuixTheme.colorScheme
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(15.dp)).background(colors.surfaceContainer)
        .clickable(onClick = onClick).heightIn(min = 51.dp).padding(horizontal = 13.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(item.title, fontSize = 16.sp, maxLines = 3, overflow = TextOverflow.Ellipsis,
                color = colors.onSurface)
            Text(item.page, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                color = colors.onSurfaceVariantSummary)
        }
    }
}
