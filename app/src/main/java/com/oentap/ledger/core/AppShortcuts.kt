package com.oentap.ledger.core

import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat
import com.oentap.ledger.R
import com.oentap.ledger.app.LegacyNames
import com.oentap.ledger.detail.search.SearchActivity
import com.oentap.ledger.main.entry.DetailCreateActivity

/**
 * 桌面长按图标快捷方式（对齐原版 4.0.8 动态快捷方式）。
 *
 * 原版 `main/vm/MainViewModel.java:79-143 setupShortcuts` 在 `MainActivity.onCreate`（:226）
 * 通过 ShortcutManager.setDynamicShortcuts 设置三个动态快捷方式：
 * - `create`   记一笔 → DetailCreateActivity（ACTION_VIEW）
 * - `template` 模板   → DetailCreateActivity + INIT_TEMPLATE=true（ACTION_VIEW）
 * - `search`   搜索   → detail/search/SearchActivity（ACTION_VIEW）
 * 非华为设备（原版 `f1.b.p()` 为 false）intent 追加 FLAG_ACTIVITY_NEW_TASK。
 */
object AppShortcuts {

    const val PINNED_ID = "oentap_detail_create"
    const val EXTRA_INIT_TEMPLATE = "INIT_TEMPLATE"

    /** 原版 `f1.b.p()`：华为设备不加 NEW_TASK。 */
    private fun isHuawei(): Boolean = try {
        val m = Build.MANUFACTURER.lowercase()
        val b = Build.BRAND.lowercase()
        m.contains("huawei") || b.contains("huawei")
    } catch (e: Exception) {
        false
    }

    private fun detailCreateIntent(context: Context, template: Boolean = false): Intent {
        val intent = Intent(context, DetailCreateActivity::class.java).setAction(Intent.ACTION_VIEW)
        if (template) intent.putExtra(EXTRA_INIT_TEMPLATE, true)
        if (!isHuawei()) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return intent
    }

    /** 原版 `MainViewModel.setupShortcuts`；API >= 25 才生效（原版 `b.s(25)`）。 */
    fun setupDynamic(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N_MR1) return
        try {
            val list = listOf(
                ShortcutInfoCompat.Builder(context, "create")
                    .setShortLabel(context.getString(R.string.shortcut_create))
                    .setLongLabel(context.getString(R.string.shortcut_create))
                    .setIcon(IconCompat.createWithResource(context, R.drawable.ic_shortcut_create))
                    .setIntent(detailCreateIntent(context, template = false))
                    .build(),
                ShortcutInfoCompat.Builder(context, "template")
                    .setShortLabel(context.getString(R.string.template_title))
                    .setLongLabel(context.getString(R.string.template_title))
                    .setIcon(IconCompat.createWithResource(context, R.drawable.ic_shortcut_template))
                    .setIntent(detailCreateIntent(context, template = true))
                    .build(),
                ShortcutInfoCompat.Builder(context, "search")
                    .setShortLabel(context.getString(R.string.action_search))
                    .setLongLabel(context.getString(R.string.action_search))
                    .setIcon(IconCompat.createWithResource(context, R.drawable.ic_shortcut_search))
                    .setIntent(
                        Intent(context, SearchActivity::class.java).setAction(Intent.ACTION_VIEW).apply {
                            if (!isHuawei()) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        }
                    )
                    .build()
            )
            ShortcutManagerCompat.setDynamicShortcuts(context, list)
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }

    /** 系统按固定 ID 更新桌面入口。升级前添加的图标也沿用各自的 ID。 */
    fun refreshPinned(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N_MR1) return
        try {
            val previousId = LegacyNames.previous(PINNED_ID)
            val pinned = ShortcutManagerCompat.getShortcuts(context, ShortcutManagerCompat.FLAG_MATCH_PINNED)
            val updates = pinned.filter { it.id == PINNED_ID || it.id == previousId }
                .map { pinnedDetailCreate(context, it.id) }
            if (updates.isNotEmpty()) {
                ShortcutManagerCompat.updateShortcuts(context, updates)
            }
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }

    /** 原版 `detail/widget/c.java`：设置页固定「记一笔」桌面快捷方式。 */
    fun pinnedDetailCreate(context: Context): ShortcutInfoCompat =
        pinnedDetailCreate(context, PINNED_ID)

    private fun pinnedDetailCreate(context: Context, id: String): ShortcutInfoCompat =
        ShortcutInfoCompat.Builder(context, id)
            .setShortLabel(context.getString(R.string.shortcut_create))
            .setIcon(IconCompat.createWithResource(context, R.mipmap.ic_detail_create_shortcut))
            .setIntent(detailCreateIntent(context))
            .build()
}
