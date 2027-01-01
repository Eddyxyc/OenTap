package com.oentap.ledger.setting

import android.app.Activity
import android.content.Intent
import android.graphics.Rect
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import androidx.room.withTransaction
import com.oentap.ledger.R
import com.oentap.ledger.core.Settings
import com.oentap.ledger.core.base.XxSettingActivity
import com.oentap.ledger.core.util.AmountUtils
import com.oentap.ledger.core.util.UiUtils
import com.oentap.ledger.data.AppDatabase
import com.oentap.ledger.databinding.HomeOrderItemBinding
import com.oentap.ledger.databinding.SettingHomeDataActivityBinding
import com.oentap.ledger.extra.BookCoverActivity
import com.oentap.ledger.extra.ExtraBookCover
import com.oentap.ledger.main.home.BookDataConfig
import com.oentap.ledger.widget.CommonSettingTextView
import kotlinx.coroutines.launch
import kotlin.reflect.KMutableProperty0

/**
 * 自定义首页。
 *
 * 原版 initView：
 * - 封面（点封面进 BookCoverActivity 选图，回传 result 写入账本 icon）、封面文字浅/深（写账本 useCount 0/1）；
 * - 三栏口径（layout1/2/3 点开条目列表选，标题同步 tvTitle1..3）；
 * - 最近明细数量 4/5/6 条、首页下拉操作、显示快捷入口、显示预算 / 隐藏「更多预算」、点击封面切换账本；
 * - 卡片顺序：长按拖动排序，退出时保存；
 * - 预算功能关闭时隐藏两个预算开关，账本功能关闭时隐藏「点击封面切换账本」。
 */
class HomeSettingActivity : XxSettingActivity() {

    private lateinit var binding: SettingHomeDataActivityBinding
    private lateinit var adapter: OrderAdapter
    private val settings by lazy { Settings.get(this) }
    private val database by lazy { AppDatabase.get(this) }
    private val bookId by lazy { settings.currentBookId }

    override fun initContentView() {
        binding = SettingHomeDataActivityBinding.inflate(layoutInflater)
        setContentView(binding.root)
    }

    override fun initView(savedInstanceState: Bundle?) {
        pageTitle = getString(R.string.setting_home_data)

        setupPreview()
        setupList()

        binding.tvDetailCount.bindChoice(listOf("4条", "5条", "6条"), settings.homeDetailCount - 4) { which ->
            settings.homeDetailCount = which + 4
        }

        binding.switchQuickEntry.setCheckedWithoutAnim(settings.homeShowQuickEntry)
        binding.switchQuickEntry.setOnCheckedChangeListener { _, checked ->
            settings.homeShowQuickEntry = checked
        }

        // 预算功能关闭时整行隐藏（原版 x9.d.v()）
        if (!settings.showBudget) {
            binding.switchBudgetItem.visibility = View.GONE
            binding.switchBudgetHideMore.visibility = View.GONE
        } else {
            binding.switchBudgetItem.setCheckedWithoutAnim(settings.homeBudgetItem)
            binding.switchBudgetItem.setOnCheckedChangeListener { _, checked ->
                settings.homeBudgetItem = checked
                binding.switchBudgetHideMore.visibility = if (checked) View.VISIBLE else View.GONE
            }
            binding.switchBudgetHideMore.visibility =
                if (settings.homeBudgetItem) View.VISIBLE else View.GONE
            binding.switchBudgetHideMore.setCheckedWithoutAnim(settings.homeBudgetHideMore)
            binding.switchBudgetHideMore.setOnCheckedChangeListener { _, checked ->
                settings.homeBudgetHideMore = checked
            }
        }

        // 账本功能关闭时隐藏（原版 x9.d.I）
        if (settings.hideBookBar) {
            binding.switchEnterBook.visibility = View.GONE
        } else {
            binding.switchEnterBook.setCheckedWithoutAnim(settings.clickCoverToBook)
            binding.switchEnterBook.setOnCheckedChangeListener { _, checked ->
                settings.clickCoverToBook = checked
            }
        }

        val refreshNames = resources.getStringArray(R.array.setting_refresh).toList()
        binding.tvRefresh.bindChoice(refreshNames, settings.homeRefresh) { which ->
            settings.homeRefresh = which
        }
    }

    override fun onBackPressedCompat(): Boolean {
        if (::adapter.isInitialized) adapter.persist()
        return false
    }

    // ---------------- 封面 ----------------

    private fun showCover(key: String?) {
        ExtraBookCover.load(this, key, binding.imgCover)
        ExtraBookCover.load(this, key, binding.imgTop)
        binding.layoutCover.setOnClickListener {
            BookCoverActivity.start(this, REQ_COVER, key)
        }
    }

    private fun setupCoverText(initialDark: Boolean) {
        applyCoverTextColor(initialDark)
        val names = resources.getStringArray(R.array.book_cover_text).toList()
        binding.layoutCoverText.bindChoice(names, if (initialDark) 1 else 0) { which ->
            val dark = which == 1
            applyCoverTextColor(dark)
            lifecycleScope.launch {
                database.withTransaction {
                    val dao = database.accountBookDao()
                    val book = dao.find(bookId) ?: return@withTransaction
                    dao.update(book.copy(useCount = which.toLong()))
                }
                settings.coverTextDark = dark
            }
        }
    }

    private fun applyCoverTextColor(dark: Boolean) {
        val contentColor = getColor(
            if (dark) R.color.main_app_bar_text_content2 else R.color.main_app_bar_text_content
        )
        val titleColor = getColor(
            if (dark) R.color.main_app_bar_text_title2 else R.color.main_app_bar_text_title
        )
        binding.tvMonthBalance1.setTextColor(contentColor)
        binding.tvMonthBalance2.setTextColor(contentColor)
        binding.tvMonthIncome.setTextColor(contentColor)
        binding.tvMonthSpeeding.setTextColor(contentColor)
        binding.tvTitle1.setTextColor(titleColor)
        binding.tvTitle2.setTextColor(titleColor)
        binding.tvTitle3.setTextColor(titleColor)
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != REQ_COVER || resultCode != Activity.RESULT_OK || data == null) return
        val key = data.getStringExtra(BookCoverActivity.EXTRA_RESULT) ?: return
        lifecycleScope.launch {
            database.withTransaction {
                val dao = database.accountBookDao()
                val book = dao.find(bookId) ?: return@withTransaction
                dao.update(book.copy(icon = key))
            }
            showCover(key)
        }
    }

    // ---------------- 三栏口径 ----------------

    private fun setupPreview() {
        renderPreview(
            intent.getDoubleExtra("init", 0.0),
            intent.getDoubleExtra("init2", 0.0),
            intent.getDoubleExtra("init3", 0.0)
        )
        // 读完当前账本并完成旧配置迁移后再绑定选项，避免用默认值覆盖已有配置。
        lifecycleScope.launch {
            val (book, config) = database.withTransaction {
                val current = database.accountBookDao().find(bookId)
                current to BookDataConfig.load(database, current, settings)
            }
            showCover(book?.icon)
            setupCoverText(if (book != null) book.useCount == 1L else settings.coverTextDark)
            setupColumns(config)
        }
    }

    private fun renderPreview(balance: Double, income: Double, expense: Double) {
        // 原版 HomeDataSettingActivity.updateView 用 utils.b.e：结余/收入/支出全部千分位
        val text = AmountUtils.grouped(balance)
        val dot = text.lastIndexOf('.')
        binding.tvMonthBalance1.text = text.substring(0, dot)
        binding.tvMonthBalance2.text = text.substring(dot)
        binding.tvMonthIncome.text = AmountUtils.grouped(income)
        binding.tvMonthSpeeding.text = AmountUtils.grouped(expense)
    }

    private fun setupColumns(config: BookDataConfig) {
        val names = SettingOptions.HOME_COLUMNS.toList()
        fun bindColumn(row: CommonSettingTextView, preview: TextView, column: KMutableProperty0<Int>) {
            val current = SettingOptions.homeColumnIndex(column.get())
            preview.text = names[current]
            row.bindChoice(names, current) { which ->
                preview.text = names[which]
                column.set(SettingOptions.homeColumnKey(which))
                val snapshot = config.copy()
                lifecycleScope.launch {
                    database.withTransaction { BookDataConfig.save(database, bookId, snapshot) }
                    // 同步旧全局值，供首次迁移与老版本兼容。
                    settings.homeColumn1 = snapshot.h1
                    settings.homeColumn2 = snapshot.h2
                    settings.homeColumn3 = snapshot.h3
                }
            }
        }
        bindColumn(binding.layout1, binding.tvTitle1, config::h1)
        bindColumn(binding.layout2, binding.tvTitle2, config::h2)
        bindColumn(binding.layout3, binding.tvTitle3, config::h3)
    }

    // ---------------- 卡片顺序 ----------------

    private fun setupList() {
        adapter = OrderAdapter(this)
        binding.rvList.layoutManager = LinearLayoutManager(this)
        binding.rvList.isNestedScrollingEnabled = false
        binding.rvList.addItemDecoration(object : RecyclerView.ItemDecoration() {
            override fun getItemOffsets(
                outRect: Rect,
                view: View,
                parent: RecyclerView,
                state: RecyclerView.State
            ) {
                outRect.bottom = UiUtils.dp(this@HomeSettingActivity, 8f)
            }
        })
        binding.rvList.adapter = adapter
        binding.rvList.setLongPressDragEnabled(
            true,
            object : com.yanzhenjie.recyclerview.touch.a {
                override fun a(viewHolder: RecyclerView.ViewHolder, target: RecyclerView.ViewHolder): Boolean {
                    val from = viewHolder.bindingAdapterPosition
                    val to = target.bindingAdapterPosition
                    if (from == RecyclerView.NO_POSITION || to == RecyclerView.NO_POSITION) return false
                    adapter.move(from, to)
                    return true
                }

                override fun b(viewHolder: RecyclerView.ViewHolder, i: Int) {
                    adapter.persist()
                }
            }
        )
    }

    private class OrderAdapter(private val host: HomeSettingActivity) :
        RecyclerView.Adapter<OrderAdapter.Holder>() {

        val items: MutableList<Int> = SettingOptions.parseHomeOrder(Settings.get(host).homeOrder)

        class Holder(val itemBinding: HomeOrderItemBinding) :
            RecyclerView.ViewHolder(itemBinding.root)

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder =
            Holder(HomeOrderItemBinding.inflate(LayoutInflater.from(parent.context), parent, false))

        override fun getItemCount(): Int = items.size

        override fun onBindViewHolder(holder: Holder, position: Int) {
            holder.itemBinding.tvName.text =
                SettingOptions.homeOrderName(host, items[position])
        }

        fun move(from: Int, to: Int) {
            if (from == to) return
            if (from < 0 || to < 0 || from >= items.size || to >= items.size) return
            val value = items.removeAt(from)
            items.add(to, value)
            notifyItemMoved(from, to)
        }

        fun persist() {
            Settings.get(host).homeOrder = SettingOptions.joinHomeOrder(items)
        }
    }

    companion object {
        private const val REQ_COVER = 0
    }
}
