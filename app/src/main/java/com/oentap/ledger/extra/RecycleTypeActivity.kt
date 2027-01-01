package com.oentap.ledger.extra

import android.app.Activity
import android.content.Context
import android.content.Intent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.lifecycleScope
import com.oentap.ledger.R
import com.oentap.ledger.core.Settings
import com.oentap.ledger.data.AppDatabase
import com.oentap.ledger.detail.RecycleActivity
import com.oentap.ledger.ui.GlassPage
import com.oentap.ledger.ui.LedgerNotice
import com.oentap.ledger.ui.MenuGlyph
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.theme.MiuixTheme

/** 入口计数与明细页使用同一个账本。 */
internal suspend fun recycleBookId(context: Context): Long =
    Settings.get(context).currentBookId.takeIf { it > 0L }
        ?: AppDatabase.get(context).accountBookDao().all().firstOrNull()?.id ?: 1L

class RecycleTypeActivity : GlassPage() {
    private var counts by mutableStateOf<LongArray?>(null)
    private var bookName by mutableStateOf<String?>(null)

    override fun onResume() {
        super.onResume()
        lifecycleScope.launch {
            val bookId = recycleBookId(this@RecycleTypeActivity)
            bookName = AppDatabase.get(this@RecycleTypeActivity).accountBookDao().find(bookId)?.name
            counts = withContext(Dispatchers.IO) { ExtraRaw.deletedCounts(this@RecycleTypeActivity, bookId) }
        }
    }

    @Composable
    override fun Content() {
        Page(getString(R.string.menu_recycle)) {
            item {
                Card(Modifier.padding(12.dp)) {
                    Entry(R.string.book, R.drawable.ot_book, MiuixTheme.colorScheme.primary, counts?.get(2)) {
                        RecycleForBookActivity.start(this@RecycleTypeActivity)
                    }
                    Entry(R.string.menu_account, R.drawable.ot_wallet, colorResource(R.color.settings_teal), counts?.get(0)) {
                        RecycleForAccountActivity.start(this@RecycleTypeActivity)
                    }
                    Entry(R.string.new_detail_label, R.drawable.ot_receipt, colorResource(R.color.settings_iris), counts?.get(1),
                        summary = bookName?.let { "当前账本 · $it" }) {
                        RecycleActivity.start(this@RecycleTypeActivity)
                    }
                }
                LedgerNotice("可还原已删除的项目。彻底删除后无法恢复。",
                    Modifier.padding(horizontal = 12.dp))
            }
        }
    }

    @Composable
    private fun Entry(title: Int, icon: Int, accent: Color, count: Long?, summary: String? = null, open: () -> Unit) {
        val colors = MiuixTheme.colorScheme
        val tint = if (count != null && count > 0) colors.primary else colors.onSurfaceVariantSummary
        ArrowPreference(title = getString(title), summary = summary, startAction = { MenuGlyph(icon, accent) },
            endActions = {
                if (count != null) Text(count.toString(), Modifier.padding(end = 6.dp)
                    .background(tint.copy(alpha = .10f), CircleShape).padding(horizontal = 10.dp, vertical = 3.dp),
                    color = tint, fontWeight = FontWeight.Medium, fontSize = 14.sp)
            }, onClick = open)
    }

    companion object {
        fun start(context: Context) {
            val intent = Intent(context, RecycleTypeActivity::class.java)
            if (context !is Activity) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
        }
    }
}
