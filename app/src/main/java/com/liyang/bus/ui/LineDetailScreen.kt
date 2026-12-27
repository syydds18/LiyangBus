package com.liyang.bus.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import com.liyang.bus.R
import com.liyang.bus.api.BusApi
import kotlinx.coroutines.delay
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.CardDefaults
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.InfiniteProgressIndicator
import top.yukonga.miuix.kmp.basic.MiuixScrollBehavior
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.ScrollBehavior
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.Alarm
import top.yukonga.miuix.kmp.icon.symbol.ArrowDown
import top.yukonga.miuix.kmp.icon.symbol.Car
import top.yukonga.miuix.kmp.icon.symbol.Date
import top.yukonga.miuix.kmp.icon.symbol.MapAlbum
import top.yukonga.miuix.kmp.icon.symbol.Share
import top.yukonga.miuix.kmp.icon.symbol.Unstar
import top.yukonga.miuix.kmp.icon.symbol.Starred
import top.yukonga.miuix.kmp.overlay.OverlayDialog
import top.yukonga.miuix.kmp.symbol.Symbol
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.utils.PressFeedbackType
import top.yukonga.miuix.kmp.utils.overScrollVertical
import com.liyang.bus.ui.component.MiuixPageScaffold
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.PaddingValues as LPaddingValues

/** 详情页状态（LineDetailActivity 持有，本文件只渲染） */
data class DetailUiState(
    val loading: Boolean = true,
    val error: String? = null,
    val lineInfo: BusApi.LineInfo? = null,
    val stations: List<BusApi.LineStation> = emptyList(),
    val stream: String = "0",
    val selectedSiteId: String = "",
    val busPositions: List<BusApi.BusPosition> = emptyList(),
    val nearest: BusApi.NearestBus? = null,
    val isFavorite: Boolean = false,
    val reminderActive: Boolean = false,
)

@Composable
fun LineDetailScreen(
    state: DetailUiState,
    onBack: () -> Unit,
    onDirectionToggle: () -> Unit,
    onStationClick: (siteId: String) -> Unit,
    onBannerReminderClick: () -> Unit,
    onFavoriteToggle: () -> Unit,
    onShare: () -> Unit,
    onMap: () -> Unit,
    onTimetable: () -> Unit,
    timetableVisible: Boolean,
    timetableTimes: List<BusApi.BusTimeEntry>,
    timetableLoading: Boolean,
    onTimetableDismiss: () -> Unit,
    thresholdDialogVisible: Boolean,
    reminderThreshold: Int,
    reminderMode: Int,
    onReminderConfigConfirm: (mode: Int, threshold: Int) -> Unit,
    onReminderConfigDismiss: () -> Unit,
    onReminderOff: () -> Unit,
) {
    val info = state.lineInfo
    MiuixPageScaffold(
        title = info?.lineName ?: "线路详情",
        onBack = onBack,
        topActions = {
            ActionIcon(
                symbol = MiuixIcons.Symbol.MapAlbum,
                contentDescription = "路线图",
                onClick = onMap,
            )
        },
    ) { padding, scrollBehavior ->
        when {
            state.loading -> {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(padding),
                    contentAlignment = Alignment.Center,
                ) {
                    InfiniteProgressIndicator()
                }
            }
            state.error != null -> {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(padding)
                        .padding(32.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    Text(
                        text = state.error!!,
                        style = MiuixTheme.textStyles.body2,
                        color = Color(0xFFFF4444),
                        textAlign = TextAlign.Center,
                    )
                    TextButton(
                        text = "重试",
                        onClick = onBack,
                        modifier = Modifier.padding(top = 16.dp),
                        colors = ButtonDefaults.textButtonColorsPrimary(),
                    )
                }
            }
            else -> {
                val currentStream = state.stream
                val filtered = state.stations
                    .filter { it.stream.toString() == currentStream }
                    .sortedBy { it.orderNo }
                val directionText = when (currentStream) {
                    "0" -> "▶ ${info?.startSiteName} → ${info?.endSiteName}"
                    else -> "◀ ${info?.startSiteName1} → ${info?.endSiteName1}"
                }
                val firstTime = if (currentStream == "0") info?.firstTime1.orEmpty() else info?.firstTime2.orEmpty()
                val lastTime = if (currentStream == "0") info?.lastTime1.orEmpty() else info?.lastTime2.orEmpty()

                Box(modifier = Modifier.fillMaxSize()) {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxSize()
                        .nestedScroll(scrollBehavior.nestedScrollConnection)
                        .overScrollVertical(),
                    contentPadding = LPaddingValues(
                        top = padding.calculateTopPadding(),
                        bottom = padding.calculateBottomPadding() + 16.dp,
                    ),
                ) {
                    item(key = "direction") {
                        DirectionCard(
                            directionText = directionText,
                            firstTime = firstTime,
                            lastTime = lastTime,
                            price = info?.price.orEmpty(),
                            vehicleAmount = info?.vehicleAmount ?: 0,
                            onClick = onDirectionToggle,
                        )
                    }
                    // 目标站提示：点任意站点即可切换（等车=所在站 / 车上=目的站）
                    if (state.selectedSiteId.isNotEmpty()) {
                        item(key = "at-station") {
                            val atName = state.stations
                                .find { it.siteId == state.selectedSiteId }
                                ?.siteName
                            if (atName != null) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 24.dp, vertical = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(
                                        text = buildString {
                                            append(
                                                if (reminderMode == com.liyang.bus.util.NotificationHelper.MODE_RIDE)
                                                    "目的地："
                                                else "所在站："
                                            )
                                            append(atName).append(" · 点站点切换")
                                        },
                                        style = MiuixTheme.textStyles.footnote1,
                                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        }
                    }
                    val nearest = state.nearest
                    if (nearest != null && state.selectedSiteId.isNotEmpty()) {
                        item(key = "nearest") {
                            NearestBusCard(
                                distance = nearest.distance,
                                stationsAway = nearest.stationsAway,
                                comfort = state.busPositions
                                    .find { it.siteId == state.selectedSiteId }
                                    ?.status,
                                reminderActive = state.reminderActive,
                                onReminderClick = onBannerReminderClick,
                            )
                        }
                    }
                    item(key = "stations-title") {
                        Text(
                            text = "站点（${filtered.size}）· 点击站点查看距离",
                            style = MiuixTheme.textStyles.footnote1,
                            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                            modifier = Modifier.padding(start = 20.dp, top = 10.dp, bottom = 2.dp),
                        )
                    }
                    items(filtered.size, key = { i -> "st-${filtered[i].siteId}-$i" }) { i ->
                        val st = filtered[i]
                        StationRow(
                            station = st,
                            orderNo = i + 1,
                            selected = st.siteId == state.selectedSiteId,
                            bus = state.busPositions.find { it.siteId == st.siteId },
                            onClick = { onStationClick(st.siteId) },
                        )
                    }
                }
                // 右下角悬浮球：时刻表 + 收藏 + 分享（原顶栏按钮）
                Column(
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(
                            end = 20.dp,
                            bottom = padding.calculateBottomPadding() + 12.dp,
                        ),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    FloatingBall(
                        symbol = MiuixIcons.Symbol.Date,
                        contentDescription = "时刻表",
                        onClick = onTimetable,
                    )
                    FloatingBall(
                        // 收藏状态用"实心 vs 描边"区分，不用颜色
                        // 注意 MUIX 命名反直觉: Unstar=实心星, Starred=描边星
                        symbol = if (state.isFavorite) MiuixIcons.Symbol.Unstar else MiuixIcons.Symbol.Starred,
                        contentDescription = if (state.isFavorite) "取消收藏" else "收藏",
                        onClick = onFavoriteToggle,
                    )
                    FloatingBall(
                        symbol = MiuixIcons.Symbol.Share,
                        contentDescription = "分享",
                        onClick = onShare,
                    )
                }
                }
            }
        }

        // 弹窗必须组合在 MiuixPageScaffold 的 content 内：
        // MUIX 的 OverlayDialog 依赖 Scaffold 提供的 LocalDialogStates 渲染，
        // 放在 Scaffold 外时状态会注册到一个无人渲染的列表（rc04 行为）。
        val dialogDirection = when (state.stream) {
            "0" -> (state.lineInfo?.startSiteName ?: "").let {
                if (it.isEmpty()) "" else "去程"
            }
            else -> (state.lineInfo?.startSiteName1 ?: "").let {
                if (it.isEmpty()) "" else "回程"
            }
        }
        TimetableDialog(
            visible = timetableVisible,
            times = timetableTimes,
            loading = timetableLoading,
            onDismiss = onTimetableDismiss,
            directionText = dialogDirection,
        )
        ReminderConfigDialog(
            visible = thresholdDialogVisible,
            threshold = reminderThreshold,
            mode = reminderMode,
            targetStationName = state.stations
                .find { it.siteId == state.selectedSiteId }?.siteName.orEmpty(),
            hasActive = state.reminderActive,
            onConfirm = onReminderConfigConfirm,
            onDismiss = onReminderConfigDismiss,
            onOff = onReminderOff,
        )
    }
}

// ==================== 子组件 ====================

@Composable
private fun ActionIcon(
    symbol: top.yukonga.miuix.kmp.symbol.VariableSymbol,
    contentDescription: String,
    onClick: () -> Unit,
    active: Boolean = false,
    onLongClick: (() -> Unit)? = null,
) {
    val interaction = remember { MutableInteractionSource() }
    val activeTint = MiuixTheme.colorScheme.primary
    IconButton(onClick = onClick) {
        if (onLongClick != null) {
            Symbol(
                symbol = symbol,
                contentDescription = contentDescription,
                tint = if (active) activeTint else MiuixTheme.colorScheme.onSurface,
                modifier = Modifier.combinedClickable(
                    interactionSource = interaction,
                    indication = null,
                    onClick = onClick,
                    onLongClick = onLongClick,
                ),
            )
        } else {
            Symbol(
                symbol = symbol,
                contentDescription = contentDescription,
                tint = if (active) activeTint else MiuixTheme.colorScheme.onSurface,
            )
        }
    }
}

/** 右下角悬浮球：圆形底 + 图标；active 时图标高亮（收藏选中态） */
@Composable
private fun FloatingBall(
    symbol: top.yukonga.miuix.kmp.symbol.VariableSymbol,
    contentDescription: String,
    onClick: () -> Unit,
    active: Boolean = false,
) {
    Box(
        modifier = Modifier
            .size(52.dp)
            .clip(CircleShape)
            .background(MiuixTheme.colorScheme.surfaceContainerHighest)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Symbol(
            symbol = symbol,
            contentDescription = contentDescription,
            tint = if (active) MiuixTheme.colorScheme.primary else MiuixTheme.colorScheme.onSurface,
            modifier = Modifier.size(24.dp),
        )
    }
}

/** 方向卡：点击切换去程/回程 */
@Composable
private fun DirectionCard(
    directionText: String,
    firstTime: String,
    lastTime: String,
    price: String,
    vehicleAmount: Int,
    onClick: () -> Unit,
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 4.dp),
        onClick = onClick,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                MarqueeText(
                    text = directionText,
                    modifier = Modifier.fillMaxWidth(),
                    style = MiuixTheme.textStyles.title3.copy(fontWeight = FontWeight.SemiBold),
                    color = MiuixTheme.colorScheme.onSurface,
                )
                Spacer(modifier = Modifier.height(4.dp))
                val meta = buildString {
                    append("首班 ${firstTime.ifEmpty { "--"}}　末班 ${lastTime.ifEmpty { "--"}}")
                    if (price.isNotEmpty()) append("　¥$price")
                    if (vehicleAmount > 0) append("　配车 $vehicleAmount 辆")
                }
                Text(
                    text = meta,
                    style = MiuixTheme.textStyles.footnote1,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/** 最近一班卡 */
@Composable
private fun NearestBusCard(
    distance: Int,
    stationsAway: Int,
    comfort: Int?,
    reminderActive: Boolean,
    onReminderClick: () -> Unit,
) {
    val dark = isSystemInDarkTheme()
    val mainColor = if (dark) Color(0xFFA5D6A7) else Color(0xFF2E7D32)
    val comfortColor = when (comfort) {
        0 -> if (dark) Color(0xFF81C784) else Color(0xFF2E7D32)
        1 -> if (dark) Color(0xFFFFCA28) else Color(0xFFF9A825)
        2 -> if (dark) Color(0xFFEF5350) else Color(0xFFD32F2F)
        else -> null
    }
    val distText = if (distance >= 1000) String.format("%.1fkm", distance / 1000.0) else "${distance}m"
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 4.dp),
        colors = CardDefaults.defaultColors(
            color = if (dark) Color(0xFF1D3527) else Color(0xFFDFFAE4)
        ),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Image(
                painter = painterResource(R.drawable.ic_bus),
                contentDescription = null,
                colorFilter = ColorFilter.tint(Color(0xFF4CAF50).copy(alpha = 0.7f)),
                modifier = Modifier.size(32.dp),
            )
            Spacer(modifier = Modifier.size(12.dp))
            Column {
                Text(
                    text = "最近一班",
                    style = MiuixTheme.textStyles.footnote1,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = "$distText · 距 $stationsAway 站",
                        style = MiuixTheme.textStyles.title3,
                        color = mainColor,
                        fontWeight = FontWeight.SemiBold,
                    )
                    if (comfortColor != null) {
                        Spacer(modifier = Modifier.size(6.dp))
                        Text(
                            text = when (comfort) {
                                0 -> "舒适"
                                1 -> "正常"
                                else -> "拥挤"
                            },
                            style = MiuixTheme.textStyles.footnote2,
                            color = comfortColor,
                            fontWeight = FontWeight.Medium,
                        )
                    }
                }
                if (reminderActive) {
                    Text(
                        text = "到站提醒已开启",
                        style = MiuixTheme.textStyles.footnote1,
                        color = mainColor.copy(alpha = 0.7f),
                    )
                }
            }
            Spacer(modifier = Modifier.weight(1f))
            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(999.dp))
                    .background(
                        if (reminderActive) Color(0xFF4CAF50)
                        else mainColor.copy(alpha = if (dark) 0.25f else 0.14f)
                    )
                    .clickable(onClick = onReminderClick)
                    .padding(horizontal = 12.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Symbol(
                    symbol = MiuixIcons.Symbol.Alarm,
                    contentDescription = "到站提醒",
                    tint = if (reminderActive) Color.White else mainColor,
                    modifier = Modifier.size(15.dp),
                )
                Spacer(modifier = Modifier.size(4.dp))
                Text(
                    text = "提醒",
                    style = MiuixTheme.textStyles.footnote1,
                    color = if (reminderActive) Color.White else mainColor,
                    fontWeight = FontWeight.Medium,
                )
            }
        }
    }
}

/** 站点行：序号 + 站名 + 车辆 chip */
@Composable
private fun StationRow(
    station: BusApi.LineStation,
    orderNo: Int,
    selected: Boolean,
    bus: BusApi.BusPosition?,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(
                if (selected) MiuixTheme.colorScheme.primary.copy(alpha = 0.12f) else Color.Transparent
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 20.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = "$orderNo",
            style = MiuixTheme.textStyles.footnote1,
            color = if (selected) MiuixTheme.colorScheme.primary
            else MiuixTheme.colorScheme.onSurfaceVariantSummary,
            modifier = Modifier.width(28.dp),
        )
        Text(
            text = station.siteName,
            style = MiuixTheme.textStyles.body1,
            color = MiuixTheme.colorScheme.onSurface,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            modifier = Modifier.weight(1f),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (bus != null) {
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(10.dp))
                    .background(MiuixTheme.colorScheme.primary.copy(alpha = 0.12f))
                    .padding(horizontal = 10.dp, vertical = 5.dp),
            ) {
                Text(
                    text = bus.carNo,
                    style = MiuixTheme.textStyles.footnote1,
                    color = MiuixTheme.colorScheme.primary,
                    fontWeight = FontWeight.Medium,
                )
            }
        }
    }
}

// ==================== 时刻表弹窗 ====================

private fun formatTime(busTime: String): String {
    val t = busTime.substringAfterLast(" ")
    val hm = t.split(":")
    return if (hm.size >= 2) "${hm[0]}:${hm[1]}" else t
}

private fun isPast(busTime: String): Boolean {
    return try {
        val t = busTime.substringAfterLast(" ")
        val hm = t.split(":")
        if (hm.size >= 2) {
            val h = hm[0].toInt()
            val m = hm[1].toInt()
            val now = java.util.Calendar.getInstance()
            val curH = now.get(java.util.Calendar.HOUR_OF_DAY)
            val curM = now.get(java.util.Calendar.MINUTE)
            h < curH || (h == curH && m < curM)
        } else false
    } catch (_: Exception) {
        false
    }
}

/** busTime（"YYYY-MM-DD HH:mm:ss"）→ 当日分钟数，解析失败返回 null */
private fun timeToMinutes(busTime: String): Int? {
    return try {
        val t = busTime.substringAfterLast(" ")
        val hm = t.split(":")
        if (hm.size >= 2) hm[0].toInt() * 60 + hm[1].toInt() else null
    } catch (_: Exception) {
        null
    }
}

@Composable
private fun TimetableDialog(
    visible: Boolean,
    times: List<BusApi.BusTimeEntry>,
    loading: Boolean,
    onDismiss: () -> Unit,
    directionText: String = "",
) {
    OverlayDialog(
        show = visible,
        title = if (directionText.isNotEmpty()) "时刻表 · $directionText" else "时刻表",
        onDismissRequest = onDismiss,
    ) {
        if (loading) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(200.dp),
                contentAlignment = Alignment.Center,
            ) {
                InfiniteProgressIndicator()
            }
        } else if (times.isEmpty()) {
            Text(
                text = "暂无时刻表数据",
                style = MiuixTheme.textStyles.body2,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 24.dp),
            )
        } else {
            val gridState = rememberLazyGridState()
            val now = java.util.Calendar.getInstance()
            val nowMin = now.get(java.util.Calendar.HOUR_OF_DAY) * 60 + now.get(java.util.Calendar.MINUTE)
            // 距当前时间最近的班次（绝对分钟差最小），夜里全过完则取末班
            val closestIdx = times.indices
                .mapNotNull { i -> timeToMinutes(times[i].busTime)?.let { m -> i to Math.abs(m - nowMin) } }
                .minByOrNull { it.second }?.first ?: -1
            LaunchedEffect(times) {
                if (closestIdx > 0) {
                    gridState.animateScrollToItem(closestIdx / 4)
                }
            }
            Column(modifier = Modifier.fillMaxWidth()) {
                // 高度自适应：网格按内容撑开（上限 360dp 后内部滚动），短时刻表不再留大段空白
                LazyVerticalGrid(
                    columns = GridCells.Fixed(4),
                    state = gridState,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 360.dp),
                    contentPadding = LPaddingValues(4.dp),
                ) {
                    items(times.size) { i ->
                        val entry = times[i]
                        val past = isPast(entry.busTime)
                        val isClosest = i == closestIdx
                        Box(
                            modifier = Modifier
                                .padding(3.dp)
                                .clip(RoundedCornerShape(6.dp))
                                .background(if (isClosest) MiuixTheme.colorScheme.primary else Color.Transparent)
                                .padding(vertical = 8.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = formatTime(entry.busTime),
                                style = if (isClosest) MiuixTheme.textStyles.body1 else MiuixTheme.textStyles.body2,
                                color = when {
                                    isClosest -> MiuixTheme.colorScheme.onPrimary
                                    past -> MiuixTheme.colorScheme.onSurfaceVariantSummary
                                    else -> MiuixTheme.colorScheme.primary
                                },
                                fontWeight = when {
                                    isClosest -> FontWeight.Bold
                                    past -> FontWeight.Normal
                                    else -> FontWeight.Medium
                                },
                            )
                        }
                    }
                }
                val closestLabel = if (closestIdx >= 0) "最近一班 ${formatTime(times[closestIdx].busTime)}　·　" else ""
                Text(
                    text = "${closestLabel}共 ${times.size} 班",
                    style = MiuixTheme.textStyles.footnote1,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 8.dp),
                    textAlign = TextAlign.Center,
                )
            }
        }
        TextButton(
            text = "关闭",
            onClick = onDismiss,
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 8.dp),
        )
    }
}

// ==================== 提醒设置弹窗（目标站 + 模式 + 提前几站） ====================

@Composable
private fun ReminderConfigDialog(
    visible: Boolean,
    threshold: Int,
    mode: Int,
    targetStationName: String,
    hasActive: Boolean,
    onConfirm: (mode: Int, threshold: Int) -> Unit,
    onDismiss: () -> Unit,
    onOff: () -> Unit,
) {
    var picked by remember { mutableStateOf(threshold) }
    var pickedMode by remember { mutableStateOf(mode) }
    LaunchedEffect(visible) {
        if (visible) {
            picked = threshold
            pickedMode = mode
        }
    }
    OverlayDialog(
        show = visible,
        title = "到站提醒设置",
        onDismissRequest = onDismiss,
    ) {
        Column(modifier = Modifier.padding(horizontal = 4.dp)) {
            // 目标站点（点站点弹出时已确定，铃铛长按打开用当前目标站）
            if (targetStationName.isNotEmpty()) {
                Text(
                    text = "提醒目标：$targetStationName",
                    style = MiuixTheme.textStyles.body2,
                    color = MiuixTheme.colorScheme.onSurfaceSecondary,
                    modifier = Modifier.padding(bottom = 4.dp),
                )
            }
            // 模式
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                listOf(
                    Triple(0, "等车", "车快到所选站点时提醒"),
                    Triple(1, "车上", "到目的站前提醒准备下车"),
                ).forEach { (m, label, desc) ->
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(10.dp))
                            .background(
                                if (pickedMode == m) MiuixTheme.colorScheme.primary.copy(alpha = 0.15f)
                                else MiuixTheme.colorScheme.primary.copy(alpha = 0.05f)
                            )
                            .clickable { pickedMode = m }
                            .padding(vertical = 10.dp, horizontal = 8.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Text(
                            text = label,
                            style = MiuixTheme.textStyles.body2,
                            color = if (pickedMode == m) MiuixTheme.colorScheme.primary
                            else MiuixTheme.colorScheme.onSurface,
                            fontWeight = if (pickedMode == m) FontWeight.SemiBold else FontWeight.Normal,
                        )
                        Text(
                            text = desc,
                            style = MiuixTheme.textStyles.footnote1,
                            color = MiuixTheme.colorScheme.onSurfaceSecondary,
                            textAlign = TextAlign.Center,
                        )
                    }
                }
            }
            // 提前几站
            Text(
                text = "提前几站提醒",
                style = MiuixTheme.textStyles.body2,
                color = MiuixTheme.colorScheme.onSurfaceSecondary,
                modifier = Modifier.padding(top = 16.dp),
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                listOf(1, 2, 3).forEach { n ->
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(10.dp))
                            .background(
                                if (picked == n) MiuixTheme.colorScheme.primary.copy(alpha = 0.15f)
                                else MiuixTheme.colorScheme.primary.copy(alpha = 0.05f)
                            )
                            .clickable { picked = n }
                            .padding(vertical = 12.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = "${n} 站",
                            style = MiuixTheme.textStyles.body2,
                            color = if (picked == n) MiuixTheme.colorScheme.primary
                            else MiuixTheme.colorScheme.onSurface,
                            fontWeight = if (picked == n) FontWeight.SemiBold else FontWeight.Normal,
                        )
                    }
                }
            }
            TextButton(
                text = "确定",
                onClick = { onConfirm(pickedMode, picked) },
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 12.dp),
                colors = ButtonDefaults.textButtonColorsPrimary(),
            )
            if (hasActive) {
                TextButton(
                    text = "关闭该线路提醒",
                    onClick = {
                        onDismiss()
                        onOff()
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 4.dp),
                )
            }
        }
    }
}

/**
 * 超长文本跑马灯：放得下就静态显示，放不下就匀速横向滚动展示完整内容，循环往复。
 * 用于方向卡"从哪到哪"（首末站名较长时不再省略号截断）。
 */
@Composable
private fun MarqueeText(
    text: String,
    modifier: Modifier = Modifier,
    style: TextStyle,
    color: Color,
) {
    var containerWidth by remember { mutableIntStateOf(0) }
    var textWidth by remember { mutableIntStateOf(0) }
    val offset = remember { Animatable(0f) }
    val density = LocalDensity.current.density
    val needMarquee = containerWidth > 0 && textWidth > containerWidth

    LaunchedEffect(text, needMarquee, containerWidth) {
        if (!needMarquee) {
            offset.snapTo(0f)
            return@LaunchedEffect
        }
        while (true) {
            offset.snapTo(0f)
            delay(1200) // 停顿片刻再开始滚动
            val distance = (textWidth - containerWidth).toFloat()
            val speed = 40f * density // 40dp/s
            val duration = ((distance / speed) * 1000f).toInt().coerceIn(1500, 15000)
            try {
                offset.animateTo(
                    targetValue = -distance,
                    animationSpec = tween(durationMillis = duration, easing = LinearEasing),
                )
            } catch (_: Exception) {
            }
            delay(900) // 滚完停顿，再回到开头
        }
    }

    Box(
        modifier = modifier
            .clip(RectangleShape) // 裁掉超出窗口的部分
            .onSizeChanged { containerWidth = it.width },
        contentAlignment = Alignment.CenterStart,
    ) {
        Text(
            text = text,
            modifier = Modifier
                // 放开宽度约束按单行自然宽度测量，onSizeChanged 才能拿到真实文本宽度
                .layout { measurable, constraints ->
                    val p = measurable.measure(constraints.copy(maxWidth = Constraints.Infinity))
                    layout(p.width, p.height) { p.place(0, 0) }
                }
                .onSizeChanged { textWidth = it.width }
                .graphicsLayer { translationX = offset.value },
            style = style,
            color = color,
            maxLines = 1,
        )
    }
}
