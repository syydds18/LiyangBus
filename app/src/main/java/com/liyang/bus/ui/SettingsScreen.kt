package com.liyang.bus.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import com.liyang.bus.api.BusApi
import com.liyang.bus.reminder.ReminderEntry
import com.liyang.bus.util.NotificationHelper
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.ScrollBehavior
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.basic.TextField
import top.yukonga.miuix.kmp.blur.Backdrop
import top.yukonga.miuix.kmp.glass.GlassDropdownPreference
import top.yukonga.miuix.kmp.overlay.OverlayDialog
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.preference.SwitchPreference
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
    val keepalive: Boolean = false,
    val reminderEntries: List<ReminderEntry> = emptyList(),
    // 调试模式（关于应用弹窗连点 6 次解锁）
    val debugMode: Boolean = false,
    val simEnabled: Boolean = false,
    val simLabel: String = "",
    val simCoords: String = "",
)

/** 设置页回调（MainActivity 实现：写 prefs + 权限引导 + 实战预览） */
data class SettingsCallbacks(
    val onIslandToggle: (Boolean) -> Unit,
    val onKeepaliveToggle: (Boolean) -> Unit,
    val onBatteryOptimizationClick: () -> Unit,
    val onIslandDismissModePick: (String) -> Unit,
    val onBarToggle: (Boolean) -> Unit,
    val onFloatToggle: (Boolean) -> Unit,
    val onToastToggle: (Boolean) -> Unit,
    val onVibrateLongToggle: (Boolean) -> Unit,
    val onReminderRemove: (Long) -> Unit = {},
    // 调试模式 / 模拟定位
    val onDebugUnlock: () -> Unit = {},
    val onDebugLock: () -> Unit = {},
    val onSimToggle: (Boolean) -> Unit = {},
    val onSimStationPick: (Double, Double, String) -> Unit = { _, _, _ -> },
    val onSimCoordsApply: (Double, Double) -> Unit = { _, _ -> },
)

private val IslandDismissModes = listOf(
    "10" to "10秒自动收起",
    "30" to "30秒自动收起",
    "manual" to "手动收起",
)

/**
 * 设置 Tab（第 2 页）：参考「您是哪位领导」通知设置——
 * 到站提醒分四种通知渠道（超级岛/悬浮窗/通知栏/Toast）独立开关 + 长震动 + 关于。
 * "提醒模式 / 提前几站 / 目标站点"统一在 线路详情→点站点 的提醒弹窗里设置（单一来源，避免冲突）。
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
    var confirmRemoveId by remember { mutableStateOf<Long?>(null) }
    var simStationVisible by remember { mutableStateOf(false) }
    var simCoordVisible by remember { mutableStateOf(false) }
    val confirmEntry = state.reminderEntries.firstOrNull { it.id == confirmRemoveId }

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
        item(key = "sec-reminders") {
            Text(
                text = "到站提醒管理",
                style = MiuixTheme.textStyles.footnote1,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                modifier = Modifier.padding(start = 20.dp, top = 8.dp, bottom = 2.dp),
            )
        }

        item(key = "card-reminders") {
            Card(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 12.dp),
            ) {
                if (state.reminderEntries.isEmpty()) {
                    ArrowPreference(
                        title = "暂无到站提醒",
                        summary = "进线路详情，点铃铛图标并点选目标站点后确定",
                    )
                } else {
                    state.reminderEntries.forEach { entry ->
                        ArrowPreference(
                            title = "${entry.lineName}（${if (entry.stream == "1") "回程" else "去程"}）",
                            summary = "目标：${entry.siteName} · ${NotificationHelper.modeLabel(entry.mode)} · 提前${entry.threshold}站",
                            onClick = { confirmRemoveId = entry.id },
                        )
                    }
                }
            }
        }

        item(key = "sec-keepalive") {
            Text(
                text = "保活机制",
                style = MiuixTheme.textStyles.footnote1,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                modifier = Modifier.padding(start = 20.dp, top = 8.dp, bottom = 2.dp),
            )
        }

        item(key = "card-keepalive") {
            Card(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 12.dp),
            ) {
                SwitchPreference(
                    title = "保活机制",
                    summary = "后台常驻，息屏/锁屏时仍能触发到站提醒；开启后通知栏会常驻一条保活通知",
                    checked = state.keepalive,
                    onCheckedChange = callbacks.onKeepaliveToggle,
                )
                if (state.keepalive) {
                    ArrowPreference(
                        title = "忽略电池优化",
                        summary = "到系统设置允许本应用后台运行，提醒更不易被系统杀",
                        onClick = callbacks.onBatteryOptimizationClick,
                    )
                }
            }
        }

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
                        summary = "系统实时活动显示到站信息（Android 15+），点击岛本体收起",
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
                )
            }
        }

        // 调试（关于弹窗连点 6 次解锁后显示）
        if (state.debugMode) {
            item(key = "sec-debug") {
                Text(
                    text = "调试",
                    style = MiuixTheme.textStyles.footnote1,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    modifier = Modifier.padding(start = 20.dp, top = 16.dp, bottom = 2.dp),
                )
            }
            item(key = "card-debug") {
                Card(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = 12.dp),
                ) {
                    SwitchPreference(
                        title = "模拟当前定位",
                        summary = "开启后首页附近站点、车上提醒绑车都按模拟坐标计算",
                        checked = state.simEnabled,
                        onCheckedChange = callbacks.onSimToggle,
                    )
                    if (state.simEnabled) {
                        ArrowPreference(
                            title = "模拟站点",
                            summary = if (state.simLabel.isNotEmpty()) "当前：${state.simLabel}" else "搜索站点，点选后设为模拟位置",
                            onClick = { simStationVisible = true },
                        )
                        ArrowPreference(
                            title = "自定义坐标",
                            summary = if (state.simCoords.isNotEmpty()) "当前：${state.simCoords}" else "手动输入经纬度",
                            onClick = { simCoordVisible = true },
                        )
                    }
                    TextButton(
                        text = "退出调试模式",
                        onClick = callbacks.onDebugLock,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 4.dp, bottom = 8.dp),
                        colors = ButtonDefaults.textButtonColorsPrimary(),
                    )
                }
            }
        }
    }

    if (aboutVisible) {
        val ctx = androidx.compose.ui.platform.LocalContext.current
        val info = ctx.packageManager.getPackageInfo(ctx.packageName, 0)
        // 连点 6 次（1.5 秒窗口内）解锁调试模式
        var tapCount by remember { mutableIntStateOf(0) }
        var lastTapAt by remember { mutableLongStateOf(0L) }
        OverlayDialog(
            show = aboutVisible,
            title = "关于溧阳公交",
            onDismissRequest = { aboutVisible = false },
        ) {
            Text(
                text = "版本 v${info.versionName}（${info.versionCode}）\n数据来源：溧行车公交实时数据\n到站提醒支持：超级岛 / 悬浮窗 / 通知栏 / Toast",
                style = MiuixTheme.textStyles.body2,
                color = MiuixTheme.colorScheme.onSurfaceSecondary,
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(
                        indication = null,
                        interactionSource = remember { MutableInteractionSource() },
                    ) {
                        val now = System.currentTimeMillis()
                        if (now - lastTapAt > 1500) tapCount = 0
                        lastTapAt = now
                        tapCount++
                        if (tapCount >= 6) {
                            tapCount = 0
                            aboutVisible = false
                            callbacks.onDebugUnlock()
                        }
                    },
            )
        }
    }

    if (confirmEntry != null) {
        OverlayDialog(
            show = confirmEntry != null,
            title = "关闭到站提醒",
            onDismissRequest = { confirmRemoveId = null },
        ) {
            Text(
                text = "关闭 ${confirmEntry.lineName}（${if (confirmEntry.stream == "1") "回程" else "去程"}）的到站提醒？",
                style = MiuixTheme.textStyles.body2,
                color = MiuixTheme.colorScheme.onSurfaceSecondary,
            )
            TextButton(
                text = "关闭提醒",
                onClick = {
                    val id = confirmRemoveId
                    confirmRemoveId = null
                    if (id != null) callbacks.onReminderRemove(id)
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 12.dp),
                colors = ButtonDefaults.textButtonColorsPrimary(),
            )
        }
    }

    // 调试：模拟站点选择
    if (state.debugMode && simStationVisible) {
        SimStationPickerDialog(
            onDismiss = { simStationVisible = false },
            onPick = { lat, lon, name ->
                simStationVisible = false
                callbacks.onSimStationPick(lat, lon, name)
            },
        )
    }

    // 调试：自定义坐标
    if (state.debugMode && simCoordVisible) {
        SimCoordDialog(
            initialText = state.simCoords,
            onDismiss = { simCoordVisible = false },
            onApply = { lat, lon ->
                simCoordVisible = false
                callbacks.onSimCoordsApply(lat, lon)
            },
        )
    }
}

/** 调试：搜索站点设为模拟位置（全量站点表客户端过滤，带坐标） */
@Composable
private fun SimStationPickerDialog(
    onDismiss: () -> Unit,
    onPick: (Double, Double, String) -> Unit,
) {
    var query by remember { mutableStateOf("") }
    var results by remember { mutableStateOf<List<BusApi.StationRow>>(emptyList()) }
    var searched by remember { mutableStateOf(false) }

    LaunchedEffect(query) {
        val q = query.trim()
        if (q.isEmpty()) {
            results = emptyList()
            return@LaunchedEffect
        }
        delay(300) // 简单防抖
        results = try {
            BusApi.searchStations(q)
        } catch (e: Exception) {
            emptyList()
        }
        searched = true
    }

    OverlayDialog(
        show = true,
        title = "模拟站点",
        onDismissRequest = onDismiss,
    ) {
        TextField(
            value = query,
            onValueChange = { query = it },
            modifier = Modifier.fillMaxWidth(),
            label = "输入站名",
            useLabelAsPlaceholder = true,
            singleLine = true,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        )
        LazyColumn(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 320.dp),
        ) {
            items(results, key = { "${it.id}-${it.direction}" }) { st ->
                ArrowPreference(
                    title = st.name,
                    summary = String.format("%.4f, %.4f", st.lat, st.lng),
                    onClick = { onPick(st.lat, st.lng, st.name) },
                )
            }
            if (searched && results.isEmpty()) {
                item {
                    Text(
                        text = "未找到相关站点",
                        style = MiuixTheme.textStyles.body2,
                        color = MiuixTheme.colorScheme.onSurfaceSecondary,
                        modifier = Modifier.padding(horizontal = 20.dp, vertical = 16.dp),
                    )
                }
            }
        }
    }
}

/** 调试：手动输入经纬度作为模拟位置 */
@Composable
private fun SimCoordDialog(
    initialText: String,
    onDismiss: () -> Unit,
    onApply: (Double, Double) -> Unit,
) {
    var text by remember { mutableStateOf(initialText) }
    var error by remember { mutableStateOf("") }
    val parts = text.split(",").map { it.trim() }
    val lat = parts.getOrNull(0)?.toDoubleOrNull()
    val lon = parts.getOrNull(1)?.toDoubleOrNull()

    OverlayDialog(
        show = true,
        title = "自定义坐标",
        onDismissRequest = onDismiss,
    ) {
        TextField(
            value = text,
            onValueChange = {
                text = it
                error = ""
            },
            modifier = Modifier.fillMaxWidth(),
            label = "纬度, 经度（例：31.5630, 119.4780）",
            useLabelAsPlaceholder = true,
            singleLine = true,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
        )
        if (error.isNotEmpty()) {
            Text(
                text = error,
                style = MiuixTheme.textStyles.body2,
                color = MiuixTheme.colorScheme.onSurfaceSecondary,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 8.dp, start = 4.dp),
            )
        }
        TextButton(
            text = "应用",
            onClick = {
                if (lat == null || lon == null || lat !in -90.0..90.0 || lon !in -180.0..180.0) {
                    error = "格式：纬度, 经度（数字，逗号分隔）"
                    return@TextButton
                }
                onApply(lat, lon)
            },
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 12.dp),
            colors = ButtonDefaults.textButtonColorsPrimary(),
        )
    }
}
