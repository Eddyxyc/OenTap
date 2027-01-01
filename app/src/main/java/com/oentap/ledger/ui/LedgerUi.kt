package com.oentap.ledger.ui

import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.ui.text.TextStyle
import android.content.Context
import android.os.Build
import android.view.ContextThemeWrapper
import android.widget.ImageView
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import com.bumptech.glide.Glide
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.kyant.backdrop.Backdrop
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import com.kyant.backdrop.drawBackdrop
import com.kyant.backdrop.effects.blur
import com.kyant.backdrop.effects.lens
import com.kyant.backdrop.effects.vibrancy
import com.google.android.material.R.attr as MaterialAttr
import com.google.android.material.color.MaterialColors
import com.oentap.ledger.R
import com.oentap.ledger.core.ThemeAccent
import com.oentap.ledger.extra.ExtraBookCover
import com.oentap.ledger.ui.glass.GlassButton
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.DropdownEntry
import top.yukonga.miuix.kmp.basic.DropdownItem
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.menu.WindowIconDropdownMenu
import top.yukonga.miuix.kmp.theme.Colors
import top.yukonga.miuix.kmp.theme.LocalContentColor
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.theme.darkColorScheme
import top.yukonga.miuix.kmp.theme.lightColorScheme

@Composable
fun LedgerTheme(content: @Composable () -> Unit) {
    val context = LocalContext.current
    val dark = isSystemInDarkTheme()
    val colors = remember(context, LocalConfiguration.current, ThemeAccent.revision) {
        ledgerColors(context, dark)
    }
    MiuixTheme(colors = colors) {
        // 底部弹窗和独立 ComposeView 没有 Scaffold 提供默认前景色。
        CompositionLocalProvider(LocalContentColor provides colors.onSurface, content = content)
    }
}

/** Miuix 的主按钮、选中项、滑块和强调容器使用与 XML 相同的明暗色对。 */
private fun ledgerColors(context: Context, dark: Boolean): Colors {
    val base = if (dark) darkColorScheme() else lightColorScheme()
    val primary = Color(ThemeAccent.primary(context))
    val onPrimary = Color(ThemeAccent.onPrimary(context))
    val container = Color(ThemeAccent.primaryContainer(context))
    val onContainer = Color(ThemeAccent.onPrimaryContainer(context))
    val colors = base.copy(
        primary = primary, onPrimary = onPrimary,
        primaryVariant = primary, onPrimaryVariant = onPrimary,
        primaryContainer = container, onPrimaryContainer = onContainer,
        tertiaryContainer = container, onTertiaryContainer = onContainer,
        tertiaryContainerVariant = container,
        disabledPrimary = container, disabledOnPrimary = onContainer.copy(alpha = .65f),
        disabledPrimaryButton = container, disabledOnPrimaryButton = onContainer.copy(alpha = .65f),
        disabledPrimarySlider = container, sliderKeyPointForeground = lerp(primary, onPrimary, .32f)
    )
    if (!ThemeAccent.dynamic(context)) return colors

    // 弹窗和悬浮窗也可以从应用上下文创建，显式使用同一份系统色板。
    val themed = ContextThemeWrapper(context, ThemeAccent.overlay(context))
    fun color(attr: Int) = Color(MaterialColors.getColor(themed, attr, "LedgerTheme"))
    val surface = color(MaterialAttr.colorSurface)
    val onSurface = color(MaterialAttr.colorOnSurface)
    val muted = color(MaterialAttr.colorOnSurfaceVariant)
    val high = color(MaterialAttr.colorSurfaceContainerHigh)
    val highest = color(MaterialAttr.colorSurfaceContainerHighest)
    return colors.copy(
        background = surface, onBackground = onSurface, onBackgroundVariant = muted,
        surface = surface, onSurface = onSurface,
        surfaceVariant = color(MaterialAttr.colorSurfaceVariant), onSurfaceSecondary = muted,
        onSurfaceVariantSummary = muted, onSurfaceVariantActions = muted,
        surfaceContainer = color(MaterialAttr.colorSurfaceContainer), onSurfaceContainer = onSurface,
        onSurfaceContainerVariant = muted,
        surfaceContainerHigh = high, onSurfaceContainerHigh = onSurface,
        surfaceContainerHighest = highest, onSurfaceContainerHighest = onSurface,
        secondary = high, onSecondary = onSurface,
        secondaryVariant = highest, onSecondaryVariant = onSurface,
        secondaryContainer = color(MaterialAttr.colorSecondaryContainer),
        onSecondaryContainer = color(MaterialAttr.colorOnSecondaryContainer),
        outline = color(MaterialAttr.colorOutline), dividerLine = color(MaterialAttr.colorOutlineVariant)
    )
}

fun ComposeView.ledgerContent(content: @Composable () -> Unit) {
    setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
    setContent { LedgerTheme { content() } }
}

@Composable
internal fun LedgerAddButton(
    backdrop: Backdrop,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    onLongClick: (() -> Unit)? = null,
    label: String = stringResource(R.string.shortcut_create)
) {
    GlassButton(
        onClick = onClick,
        onLongClick = onLongClick,
        backdrop = backdrop,
        modifier = modifier.size(64.dp),
        surfaceColor = MiuixTheme.colorScheme.primary.copy(alpha = .96f)
    ) {
        Icon(painterResource(R.drawable.ot_add), label,
            Modifier.size(34.dp), tint = MiuixTheme.colorScheme.onPrimary)
    }
}

@Composable
fun RoundAction(icon: Int, label: String, action: () -> Unit) {
    Box(Modifier.size(44.dp).clip(CircleShape).background(MiuixTheme.colorScheme.surfaceContainer)
        .clickable(onClick = action), contentAlignment = Alignment.Center) {
        Icon(painterResource(icon), label, Modifier.size(22.dp), tint = MiuixTheme.colorScheme.onSurface)
    }
}

@Composable
fun BookHeader(book: String, onMenu: () -> Unit, onBook: () -> Unit, onSearch: () -> Unit, onBackup: () -> Unit) {
    LedgerHeader(book, onMenu, onBook) {
        RoundAction(R.drawable.ot_search, "搜索账单", onSearch)
        RoundAction(R.drawable.ot_cloud, "备份与恢复", onBackup)
    }
}

@Composable
internal fun LedgerHeader(
    title: String,
    onNavigate: () -> Unit,
    onBook: (() -> Unit)?,
    back: Boolean = false,
    showDropdown: Boolean = onBook != null,
    actions: @Composable RowScope.() -> Unit
) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(9.dp)) {
        if (back) RoundAction(R.drawable.ot_back, "返回", onNavigate)
        else RoundAction(R.drawable.ot_menu, "打开菜单", onNavigate)
        val selectBook = if (onBook == null) Modifier else Modifier.clickable(onClick = onBook)
        Row(Modifier.weight(1f).clip(RoundedCornerShape(16.dp)).then(selectBook)
            .padding(horizontal = 3.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            BasicText(title, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false),
                style = TextStyle(color = MiuixTheme.colorScheme.onSurface, fontWeight = FontWeight.SemiBold),
                autoSize = TextAutoSize.StepBased(minFontSize = 16.sp, maxFontSize = 23.sp))
            if (showDropdown) Icon(painterResource(R.drawable.ot_down), null, Modifier.size(20.dp), tint = MiuixTheme.colorScheme.onSurface)
        }
        actions()
    }
}

@Composable
internal fun AccountHeader(onMenu: () -> Unit, onBook: (() -> Unit)?, onAction: (Int) -> Unit) {
    LedgerHeader(stringResource(R.string.menu_account), onMenu, onBook) {
        RoundAction(R.drawable.ot_add, stringResource(R.string.account_add)) { onAction(R.id.action_add) }
        RoundAction(R.drawable.ot_pie, stringResource(R.string.account_action_show_chart)) { onAction(R.id.action_chart) }
        val menu = DropdownEntry(items = listOf(
            DropdownItem(text = stringResource(R.string.account_sort_search), onClick = { onAction(R.id.action_search) }),
            DropdownItem(text = stringResource(R.string.account_hidden_menu), onClick = { onAction(R.id.action_show_hidden) }),
            DropdownItem(text = stringResource(R.string.account_sort_manage), onClick = { onAction(R.id.action_sort_manage) }),
            DropdownItem(text = stringResource(R.string.account_sort_expand), onClick = { onAction(R.id.action_expand) })
        ))
        Box(Modifier.size(44.dp).background(MiuixTheme.colorScheme.surfaceContainer, CircleShape), Alignment.Center) {
            WindowIconDropdownMenu(entry = menu) {
                Icon(painterResource(R.drawable.ot_more), "更多账户操作", Modifier.size(22.dp),
                    tint = MiuixTheme.colorScheme.onSurface)
            }
        }
    }
}

@Composable
internal fun BookArtwork(cover: String?, modifier: Modifier, fallback: Int = R.drawable.oentap_azure) {
    AndroidView(factory = { ImageView(it).apply { scaleType = ImageView.ScaleType.CENTER_CROP } },
        update = { image ->
            val art = ExtraBookCover.artwork(cover, fallback)
            if (art == null) ExtraBookCover.load(image.context, cover, image)
            else Glide.with(image).load(art).centerCrop().into(image)
        }, modifier = modifier)
}

/** The amounts are always drawn above the sampled cover, never into the blur layer. */
@Composable
fun BalanceCard(
    amounts: List<Pair<String, String>>,
    hidden: Boolean,
    onToggle: () -> Unit,
    onOpen: () -> Unit,
    cover: String? = null,
    darkText: Boolean = !isSystemInDarkTheme(),
    artwork: Int = R.drawable.oentap_azure
) {
    val light = darkText
    val text = if (light) Color(0xFF0C2551) else Color.White
    val accent = MiuixTheme.colorScheme.primary
    val glass = if (light) lerp(Color.White, accent, .04f) else lerp(Color.Black, accent, .21f)
    val overlay = if (light) lerp(Color.White, accent, .12f) else lerp(Color.Black, accent, .20f)
    val backdrop = rememberLayerBackdrop()
    val shape = RoundedCornerShape(23.dp)
    Box(Modifier.fillMaxWidth().clip(shape).border(1.dp, Color.White.copy(if (light) .65f else .18f), shape)
        .clickable(onClick = onOpen)) {
        Box(Modifier.matchParentSize().layerBackdrop(backdrop).background(overlay)) {
            BookArtwork(cover, Modifier.fillMaxSize(), artwork)
            Box(Modifier.fillMaxSize().background(Brush.horizontalGradient(listOf(
                overlay.copy(if (light) .71f else .97f), overlay.copy(if (light) .32f else .82f),
                overlay.copy(if (light) .03f else .35f)))))
        }
        Column(Modifier.padding(start = 11.dp, end = 11.dp, top = 2.dp, bottom = 10.dp)) {
            Row(Modifier.padding(start = 9.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(amounts[0].first, color = text.copy(.80f), fontSize = 14.sp, fontWeight = FontWeight.Medium)
                Box(Modifier.size(38.dp).clip(CircleShape).clickable(onClick = onToggle), Alignment.Center) {
                    Icon(painterResource(if (hidden) R.drawable.ot_eye_off else R.drawable.ot_eye),
                        if (hidden) "显示金额" else "隐藏金额", Modifier.size(19.dp), tint = text.copy(.77f))
                }
            }
            val value = amounts[0].second
            Text(value, Modifier.padding(start = 8.dp, bottom = 9.dp), color = text,
                fontSize = when { value.length > 14 -> 22.sp; value.length > 10 -> 27.sp; else -> 33.sp },
                fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            val capsule = RoundedCornerShape(15.dp)
            Row(Modifier.fillMaxWidth().drawBackdrop(
                backdrop = backdrop, shape = { capsule }, effects = {
                    vibrancy()
                    blur(10.dp.toPx())
                    lens(12.dp.toPx(), 15.dp.toPx())
                }, shadow = null,
                onDrawSurface = { drawRect(glass.copy(if (Build.VERSION.SDK_INT < 31) .84f else .56f)) }
            ).border(1.dp, Color.White.copy(if (light) .52f else .15f), capsule)
                .padding(vertical = 7.dp), verticalAlignment = Alignment.CenterVertically) {
                for (index in 1..2) {
                    if (index == 2) Spacer(Modifier.height(24.dp).width(1.dp).background(text.copy(.13f)))
                    val amount = amounts[index]
                    Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                        Text(amount.first, color = text.copy(.75f), fontSize = 12.sp)
                        Text(amount.second, color = text, maxLines = 1,
                            overflow = TextOverflow.Ellipsis, fontSize = if (amount.second.length > 11) 13.sp else 17.sp,
                            fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }
    }
}

@Composable
fun FirstEntry(onCreate: () -> Unit, onImport: () -> Unit) {
    val colors = MiuixTheme.colorScheme
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(22.dp)).background(colors.surfaceContainer)) {
        Row(Modifier.fillMaxWidth().clickable(onClick = onCreate).padding(horizontal = 18.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            Image(painterResource(R.drawable.oentap_logo), null, Modifier.size(46.dp))
            Column(Modifier.weight(1f)) {
                Text("记下第一笔", fontSize = 18.sp, fontWeight = FontWeight.Medium)
                Text("记录收入、支出或转账", color = colors.onSurfaceVariantSummary, fontSize = 14.sp)
            }
            Icon(painterResource(R.drawable.ot_arrow), null, Modifier.size(18.dp), tint = colors.onSurfaceVariantSummary)
        }
        Spacer(Modifier.fillMaxWidth().padding(horizontal = 18.dp).height(1.dp).background(colors.onSurface.copy(.07f)))
        Row(Modifier.fillMaxWidth().clickable(onClick = onImport).padding(horizontal = 18.dp, vertical = 13.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Icon(painterResource(R.drawable.ot_archive), null, Modifier.size(21.dp), tint = colors.primary)
            Text("导入账单", fontSize = 16.sp, color = colors.primary, modifier = Modifier.weight(1f))
            Icon(painterResource(R.drawable.ot_arrow), null, Modifier.size(18.dp), tint = colors.onSurfaceVariantSummary)
        }
    }
}
