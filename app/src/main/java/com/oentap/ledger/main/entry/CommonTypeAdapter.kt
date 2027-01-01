package com.oentap.ledger.main.entry

import android.content.res.ColorStateList
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import com.oentap.ledger.core.ThemeAccent
import com.oentap.ledger.core.util.CategoryIcon
import com.oentap.ledger.core.util.CategoryIconBinder
import com.oentap.ledger.core.widget.WidgetUtils
import com.oentap.ledger.databinding.DetialTypeGridItemBinding

internal fun categoryColumns(context: android.content.Context): Int {
    val config = context.resources.configuration
    return if (config.screenWidthDp / config.fontScale < 318f) 3 else 4
}

private fun DetialTypeGridItemBinding.showCategory(item: CommonTypeItem, selected: Boolean) {
    val context = root.context
    root.isActivated = selected
    root.isSelected = selected
    tvName.text = item.displayName
    val textColor = if (selected) ThemeAccent.onPrimary(context) else WidgetUtils.colorOnSurface(context)
    tvName.setTextColor(textColor)
    val icon = CategoryIcon.ofOrNull(item.icon) ?: CategoryIcon.ofSubItem(item.displayName)
    if (!CategoryIconBinder.bind(imgIcon, item.icon, icon)) {
        val tint = if (selected) textColor else ThemeAccent.primary(context)
        imgIcon.imageTintList = ColorStateList.valueOf(tint)
    }
}

class CommonTypeAdapter(
    private val onClick: (CommonTypeItem) -> Unit
) : BaseAdapter() {
    private var items = emptyList<CommonTypeItem>()
    private var selectedTypeId = 0L
    private var selectedItemId = 0L

    fun submit(list: List<CommonTypeItem>, typeId: Long, itemTypeId: Long) {
        items = list
        setSelected(typeId, itemTypeId)
    }

    fun setSelected(typeId: Long, itemTypeId: Long) {
        selectedTypeId = typeId
        selectedItemId = itemTypeId
        notifyDataSetChanged()
    }

    override fun getCount(): Int = items.size
    override fun getItem(position: Int): CommonTypeItem = items[position]
    override fun getItemId(position: Int): Long = items[position].itemTypeId

    override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
        val binding = if (convertView == null) {
            DetialTypeGridItemBinding.inflate(LayoutInflater.from(parent.context), parent, false)
        } else DetialTypeGridItemBinding.bind(convertView)
        val item = items[position]
        binding.showCategory(item, item.typeId == selectedTypeId && item.itemTypeId == selectedItemId)
        binding.root.setOnClickListener { onClick(item) }
        return binding.root
    }
}
