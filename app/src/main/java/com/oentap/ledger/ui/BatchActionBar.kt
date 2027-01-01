package com.oentap.ledger.ui

import android.view.View
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.triStateToggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import com.oentap.ledger.R
import com.oentap.ledger.ui.glass.GlassButton
import top.yukonga.miuix.kmp.basic.Checkbox
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

/** 点击勾选框与点击整行共用同一操作。使用 RecyclerView 的默认组合回收策略。 */
internal fun ComposeView.bindBatchCheck(state: ToggleableState?, row: View) {
    visibility = if (state == null) View.GONE else View.VISIBLE
    if (state == null) return
    setContent {
        LedgerTheme {
            Box(Modifier.fillMaxSize().triStateToggleable(state, role = Role.Checkbox) { row.performClick() },
                contentAlignment = Alignment.Center) {
                Checkbox(state = state, onClick = null)
            }
        }
    }
}

internal class BatchAction(
    val label: String,
    val icon: Int,
    val minCount: Int = 1,
    val destructive: Boolean = false,
    val run: () -> Unit
)

/** 管理页允许跨组选中，只有全选框按当前分组或搜索范围计算。 */
@Composable
internal fun BatchActionBar(
    count: Int,
    total: Int,
    countLabel: String,
    actions: List<BatchAction>,
    onSelectAll: (Boolean) -> Unit,
    onCancel: () -> Unit,
    summary: String = "",
    selectedInScope: Int = count
) {
    val colors = MiuixTheme.colorScheme
    val backdrop = rememberLayerBackdrop()
    val state = when {
        selectedInScope == 0 -> ToggleableState.Off
        selectedInScope == total -> ToggleableState.On
        else -> ToggleableState.Indeterminate
    }
    Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(26.dp))) {
        Box(Modifier.matchParentSize().layerBackdrop(backdrop).background(colorResource(R.color.settings_card)))
        Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Row(Modifier.clip(CircleShape).triStateToggleable(state, enabled = total > 0, role = Role.Checkbox) {
                    onSelectAll(state != ToggleableState.On)
                }.heightIn(min = 48.dp).padding(horizontal = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(state = state, onClick = null)
                    Text(stringResource(R.string.action_select_all), fontSize = 15.sp)
                }
                Column(Modifier.weight(1f).padding(horizontal = 6.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    AmountLabel(countLabel, size = 17.sp, align = TextAlign.Center)
                    if (summary.isNotEmpty()) {
                        Text(summary, fontSize = 13.sp, lineHeight = 17.sp, textAlign = TextAlign.Center,
                            color = colors.onSurfaceVariantSummary)
                    }
                }
                GlassButton(onClick = onCancel, backdrop = backdrop, surfaceColor = colors.primary.copy(alpha = .09f)) {
                    Text(stringResource(R.string.action_cancel), fontSize = 15.sp, color = colors.primary,
                        fontWeight = FontWeight.Medium)
                }
            }
            actions.chunked(4).forEach { group ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    group.forEach { action ->
                        val enabled = count >= action.minCount
                        val tint = when {
                            !enabled -> colors.onSurface.copy(alpha = .38f)
                            action.destructive -> colors.error
                            else -> MiuixTheme.colorScheme.primary
                        }
                        Row(Modifier.weight(1f).clip(RoundedCornerShape(16.dp))
                            .background(tint.copy(alpha = if (enabled) .10f else .05f))
                            .clickable(enabled = enabled, role = Role.Button, onClick = action.run)
                            .heightIn(min = 48.dp).padding(horizontal = 4.dp),
                            horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterHorizontally),
                            verticalAlignment = Alignment.CenterVertically) {
                            Icon(painterResource(action.icon), null, Modifier.size(19.dp), tint = tint)
                            AmountLabel(action.label, size = 14.sp, color = tint, align = TextAlign.Center)
                        }
                    }
                }
            }
        }
    }
}
