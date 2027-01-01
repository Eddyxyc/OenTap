package com.oentap.ledger.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.blur.layerBackdrop
import top.yukonga.miuix.kmp.blur.rememberLayerBackdrop
import top.yukonga.miuix.kmp.glass.GlassSegmentedTabRow

@Composable
internal fun LedgerSegments(
    tabs: List<String>,
    selectedMode: Int,
    modifier: Modifier = Modifier,
    icons: List<Int>? = null,
    onSelect: (Int) -> Unit
) {
    val colors = MiuixTheme.colorScheme
    val track = colors.surfaceContainerHigh
    val surface = colors.surfaceContainer
    val backdrop = rememberLayerBackdrop(backgroundColor = colors.background)

    Box(modifier.fillMaxWidth()) {
        // Sample just the rail so the moving indicator never feeds back into the glass.
        Box(
            Modifier.matchParentSize()
                .clip(CircleShape)
                .layerBackdrop(backdrop)
                .background(Brush.verticalGradient(listOf(surface, track)))
        )
        GlassSegmentedTabRow(
            tabs = tabs,
            selectedIndex = selectedMode,
            onSelect = onSelect,
            backdrop = backdrop,
            modifier = Modifier.fillMaxWidth(),
            height = if (icons == null) 44.dp else 48.dp,
            trackColor = track,
            indicatorColor = colors.primary,
            selectedContentColor = Color.Transparent,
            contentColor = Color.Transparent
        )
        // Miuix 0.9.5-rc06 的分段栏只接受字符串。手势和无障碍标签由原栏处理。
        Row(Modifier.matchParentSize().padding(horizontal = 3.dp).clearAndSetSemantics {},
            verticalAlignment = Alignment.CenterVertically) {
            tabs.forEachIndexed { index, label ->
                val selected = index == selectedMode
                val tint = if (selected) colors.onPrimary else colors.onSurfaceVariantSummary
                Row(Modifier.weight(1f).padding(horizontal = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(5.dp, Alignment.CenterHorizontally),
                    verticalAlignment = Alignment.CenterVertically) {
                    if (icons != null) Icon(painterResource(icons[index]), null, Modifier.size(18.dp), tint = tint)
                    BasicText(label, maxLines = 1,
                        style = TextStyle(color = tint, fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium),
                        autoSize = TextAutoSize.StepBased(minFontSize = 11.sp, maxFontSize = 15.sp))
                }
            }
        }
    }
}
