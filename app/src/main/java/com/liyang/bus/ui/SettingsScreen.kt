package com.liyang.bus.ui

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.unit.dp
import com.liyang.bus.util.IslandNotificationHelper
import com.liyang.bus.util.NotificationHelper
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.ScrollBehavior
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.blur.Backdrop
import top.yukonga.miuix.kmp.glass.GlassDropdownPreference
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.Info
import top.yukonga.miuix.kmp.icon.symbol.Settings
import top.yukonga.miuix.kmp.overlay.OverlayDialog
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.preference.SwitchPreference
import top.yukonga.miuix.kmp.symbol.Symbol
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.utils.overScrollVertical

/** 设置页状态（MainActivity 从 ly_bus_prefs 装载） */
data class SettingsUiState(
    val islandSupported: Boolean = false,
    val notifyIsland: Boolean = false,
    val islandDismissMode: String = "30",   // "10" / "30" / "manual"
    val notifyBar: Boolean = true,
    val notifyFloat: Boolean = true,
    val notifyToast: Boolean = true,
    val vibrateLong: Boolean = false,
    val reminderThreshold: Int = 1,
)

/** 设置页回调（MainActivity 实现：写 prefs + 权限引导 + 实战预览） */
data class SettingsCallbacks(
    val onIslandToggle: (Boolean) -> Unit,
    val onIslandDismissModePick: (String) -> Unit,
    val onBarToggle: (Boolean) -> Unit,
    val onFloatToggle: (Boolean) -> Unit,
    val onToastToggle: (Boolean) -> Unit,
    val onVibrateLongToggle: (Boolean) -> Unit,
    val onThresholdPick: (Int) -> Unit,
)

private val IslandDismissModes = listOf(
    "10" to "10秒自动收起",
    "30" to "30秒自动收起",
    "manual" to "手动收起",
)

private val ThresholdOptions = listOf("1站", "2站", "3站")

/**
 * 设置 Tab（第 3 页）：参考「您是哪位领导」通知设置——
 * 到站提醒分四种通知渠道（超级岛/悬浮窗/通知栏/Toast）独立开关 + 提醒提前量 + 关于。
 */
@Composable
fun SettingsTab(
    padding: PaddingValues,
    scrollBehavior: ScrollBehavior,
    backdrop: Backdrop?,
    state: SettingsUiState,
    callbacks: SettingsCallbacks,
) {
    var aboutVisible by remember { mutableStateOf(false) }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .overScrollVertical()
            .nestedScroll(scrollBehavior.nestedScrollConnection),
        contentPadding = PaddingValues(
            top = padding.calculateTopPadding(),
            bottom = padding.calculateBottomPadding() + 88.dp,
        ),
    ) {
        item(key = "sec-notify") {
            Text(
                text = "到站提醒",
                style = MiuixTheme.textStyles.footnote1,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                modifier = Modifier.padding(start = 20.dp, top = 8.dp, bottom = 2.dp),
            )
        }

        item(key = "card-notify") {
            Card(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 12.dp),
            ) {
                if (state.islandSupported) {
                    SwitchPreference(
                        title = "超级岛通知",
                        summary = "系统实时活动/超级岛显示到站信息（Android 15+）：小米显示在顶部灵动岛，其他品牌显示为系统实时通知，点击岛本体收起",
                        checked = state.notifyIsland,
                        onCheckedChange = callbacks.onIslandToggle,
                    )
                    if (state.notifyIsland) {
                        val dismissIndex = IslandDismissModes
                            .indexOfFirst { it.first == state.islandDismissMode }
                            .coerceAtLeast(0)
                        GlassDropdownPreference(
                            title = "超级岛收起方式",
                            items = IslandDismissModes.map { it.second },
                            selectedIndex = dismissIndex,
                            summary = "手动模式：岛不会自动消失，点击岛本体收起",
                            backdrop = backdrop,
                            onSelectedIndexChange = { index ->
                                callbacks.onIslandDismissModePick(IslandDismissModes[index].first)
                            },
                        )
                    }
                }
                SwitchPreference(
                    title = "通知栏提醒",
                    summary = "在通知栏显示到站信息，带震动，可在通知中心查看",
                    checked = state.notifyBar,
                    onCheckedChange = callbacks.onBarToggle,
                )
                SwitchPreference(
                    title = "悬浮窗提醒",
                    summary = "屏幕顶部弹出悬浮窗并震动（需悬浮窗权限）",
                    checked = state.notifyFloat,
                    onCheckedChange = callbacks.onFloatToggle,
                )
                SwitchPreference(
                    title = "Toast弹窗提醒",
                    summary = "屏幕底部弹出提示，几秒后自动消失",
                    checked = state.notifyToast,
                    onCheckedChange = callbacks.onToastToggle,
                )
                SwitchPreference(
                    title = "长震动",
                    summary = "到站提醒时以单次长震动（1.2秒）提醒，适合地铁/嘈杂环境；关闭为短震动三连",
                    checked = state.vibrateLong,
                    onCheckedChange = callbacks.onVibrateLongToggle,
                )
                val thresholdIndex = (state.reminderThreshold - 1).coerceIn(0, ThresholdOptions.size - 1)
                GlassDropdownPreference(
                    title = "提前几站提醒",
                    items = ThresholdOptions,
                    selectedIndex = thresholdIndex,
                    summary = "车辆距所选站点该距离时开始提醒",
                    backdrop = backdrop,
                    onSelectedIndexChange = { index ->
                        callbacks.onThresholdPick(index + 1)
                    },
                )
            }
        }

        item(key = "sec-about") {
            Text(
                text = "关于",
                style = MiuixTheme.textStyles.footnote1,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                modifier = Modifier.padding(start = 20.dp, top = 16.dp, bottom = 2.dp),
            )
        }

        item(key = "card-about") {
            Card(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 12.dp),
            ) {
                ArrowPreference(
                    title = "关于应用",
                    onClick = { aboutVisible = true },
                    startAction = {
                        Symbol(
                            symbol = MiuixIcons.Symbol.Info,
                            contentDescription = "关于",
                            tint = MiuixTheme.colorScheme.onSurface,
                            modifier = Modifier.size(22.dp),
                        )
                    },
                )
            }
        }
    }

    if (aboutVisible) {
        val ctx = androidx.compose.ui.platform.LocalContext.current
        val info = ctx.packageManager.getPackageInfo(ctx.packageName, 0)
        OverlayDialog(
            show = aboutVisible,
            title = "关于溧阳公交",
            onDismissRequest = { aboutVisible = false },
        ) {
            Text(
                text = "版本 v${info.versionName}（${info.versionCode}）\n数据来源：溧行车公交实时数据\n到站提醒支持：超级岛 / 悬浮窗 / 通知栏 / Toast",
                style = MiuixTheme.textStyles.body2,
                color = MiuixTheme.colorScheme.onSurfaceSecondary,
            )
        }
    }
}
