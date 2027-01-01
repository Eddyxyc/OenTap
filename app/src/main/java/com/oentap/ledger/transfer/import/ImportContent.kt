package com.oentap.ledger.transfer.import

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.oentap.ledger.R
import com.oentap.ledger.ui.MenuGlyph
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.preference.SwitchPreference
import top.yukonga.miuix.kmp.theme.MiuixTheme

private val sources = listOf(ImportSource.WECHAT, ImportSource.ALIPAY, ImportSource.LCH,
    ImportSource.XIAOXING_XLS, ImportSource.OTHER, ImportSource.CUSTOM)

@Composable
internal fun ImportContent(
    source: ImportSource,
    onSource: (ImportSource) -> Unit,
    bookName: String,
    onlyIncomeExpense: Boolean,
    onFilter: (Boolean) -> Unit,
    externalName: String?,
    parsing: Boolean,
    onBook: () -> Unit,
    onImport: () -> Unit,
    onTemplate: () -> Unit,
    onManage: () -> Unit
) {
    val colors = MiuixTheme.colorScheme
    val isBackup = source == ImportSource.LCH
    val group = Modifier.padding(horizontal = 12.dp).fillMaxWidth()
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 28.dp)) {
        item {
            SmallTitle("账单来源")
            Card(group) {
                Column(Modifier.selectableGroup().padding(6.dp)) {
                    for (item in sources) {
                        SourceRow(item, item == source, !parsing) { onSource(item) }
                    }
                }
            }
        }
        item {
            Text(stringResource(source.tipRes), group.padding(horizontal = 7.dp, vertical = 13.dp),
                color = colors.onSurfaceVariantSummary, fontSize = 14.sp, lineHeight = 20.sp)
            if (!isBackup) {
                if (externalName != null) {
                    Text(stringResource(R.string.import_uri_tip, externalName), group.padding(bottom = 10.dp),
                        color = colors.primary, fontSize = 15.sp)
                }
                Card(group) {
                    ArrowPreference(title = "导入至", summary = bookName, enabled = !parsing, onClick = onBook)
                    if (source == ImportSource.WECHAT || source == ImportSource.ALIPAY) {
                        SwitchPreference(title = stringResource(R.string.import_only_type), checked = onlyIncomeExpense,
                            enabled = !parsing, onCheckedChange = onFilter)
                    }
                    if (source == ImportSource.CUSTOM) {
                        ArrowPreference(title = stringResource(R.string.import_get_file), enabled = !parsing,
                            onClick = onTemplate)
                    }
                }
                Spacer(Modifier.height(14.dp))
            }
            TextButton(text = if (parsing) "正在读取账单…" else stringResource(source.buttonRes), modifier = group,
                colors = ButtonDefaults.textButtonColorsPrimary(), enabled = !parsing, onClick = onImport)
            Card(group.padding(top = 14.dp)) {
                ArrowPreference(title = stringResource(R.string.import_manage_title), enabled = !parsing, onClick = onManage)
            }
        }
    }
}

@Composable
internal fun SourceGlyph(source: ImportSource) {
    val (icon, tint) = when (source) {
        ImportSource.WECHAT -> R.drawable.ot_chat to Color(0xFF15AA68)
        ImportSource.ALIPAY -> R.drawable.ot_wallet to Color(0xFF2889FC)
        ImportSource.LCH -> R.drawable.ot_archive to Color(0xFF5968EA)
        ImportSource.XIAOXING_XLS -> R.drawable.ot_sheet to Color(0xFF13A49D)
        ImportSource.OTHER -> R.drawable.ot_book to Color(0xFFF08B32)
        ImportSource.CUSTOM -> R.drawable.ot_template to Color(0xFF8F6ADE)
    }
    MenuGlyph(icon, tint)
}

@Composable
private fun SourceRow(source: ImportSource, selected: Boolean, enabled: Boolean, onClick: () -> Unit) {
    val colors = MiuixTheme.colorScheme
    val accent = MiuixTheme.colorScheme.primary
    val shape = RoundedCornerShape(13.dp)
    val highlight = if (selected) Modifier.background(accent.copy(alpha = .15f))
        .border(1.5.dp, accent, shape) else Modifier
    Row(Modifier.fillMaxWidth().clip(shape).then(highlight)
        .selectable(selected, enabled = enabled, role = Role.RadioButton, onClick = onClick)
        .padding(horizontal = 12.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        SourceGlyph(source)
        Text(stringResource(source.titleRes), Modifier.weight(1f), fontSize = 16.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            color = colors.onSurface)
        if (selected) {
            Icon(painterResource(R.drawable.ot_check), null,
                Modifier.size(23.dp).background(accent, CircleShape).padding(3.dp),
                tint = MiuixTheme.colorScheme.onPrimary)
        }
    }
}
