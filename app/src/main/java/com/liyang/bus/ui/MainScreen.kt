package com.liyang.bus.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.liyang.bus.FavLine
import com.liyang.bus.api.BusApi
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.CardDefaults
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.InfiniteProgressIndicator
import top.yukonga.miuix.kmp.basic.MiuixScrollBehavior
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.ScrollBehavior
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextField
import top.yukonga.miuix.kmp.basic.TopAppBar
import top.yukonga.miuix.kmp.basic.rememberTopAppBarState
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.ArrowDown
import top.yukonga.miuix.kmp.icon.symbol.Car
import top.yukonga.miuix.kmp.icon.symbol.Info
import top.yukonga.miuix.kmp.icon.symbol.Location
import top.yukonga.miuix.kmp.icon.symbol.Search
import top.yukonga.miuix.kmp.icon.symbol.SearchBoxClear
import top.yukonga.miuix.kmp.overlay.OverlayDialog
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.symbol.Symbol
import top.yukonga.miuix.kmp.symbol.VariableSymbol
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.utils.PressFeedbackType
import top.yukonga.miuix.kmp.utils.overScrollVertical
import com.liyang.bus.ui.component.BlurredBar
import com.liyang.bus.ui.component.rememberBlurBackdrop
import top.yukonga.miuix.kmp.blur.layerBackdrop
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.foundation.clickable

/** 数据源状态（绿=正常，橙=异常） */
data class MainDataStatus(
    val ok: Boolean = false,
    val title: String = "连接中…",
    val hint: String = "正在连接数据源",
)

data class MainUiState(
    val data: MainDataStatus = MainDataStatus(),
    val locationLabel: String = "定位中…",
    val locationOk: Boolean = false,
    val nearbyCount: Int = -1,
    val nearby: List<BusApi.StationResult> = emptyList(),
    val favorites: List<FavLine> = emptyList(),
)

/** 搜索状态 */
data class MainSearchState(
    val query: String = "",
    val searching: Boolean = false,
    val results: List<BusApi.StationResult> = emptyList(),
)

private val StatusGreen = Color(0xFF4CAF50)
private val StatusOrange = Color(0xFFFF9800)
private val StatusGreenBg = Color(0xFFDFFAE4)
private val StatusOrangeBg = Color(0xFFFFE5E3)
private val TextPrimaryColor = Color(0xFF2F3A32)
private val ChipOrange = Color(0xFFFF6900)

/**
 * 主界面：搜索 + 状态卡（三大色块）+ 收藏/附近站点/搜索结果
 */
@Composable
fun MainScreen(
    state: MainUiState,
    search: MainSearchState,
    onQueryChange: (String) -> Unit,
    onSearch: () -> Unit,
    expandedSiteId: String?,
    expandedLines: List<BusApi.LineResult>,
    onStationClick: (BusApi.StationResult) -> Unit,
    onStationLineClick: (lineId: String, lineName: String, siteId: String) -> Unit,
    onFavoriteClick: (FavLine) -> Unit,
    onNearbyClick: () -> Unit,
    onAbout: () -> Unit,
    aboutVisible: Boolean,
    aboutText: String,
    onAboutDismiss: () -> Unit,
) {
    val topAppBarState = rememberTopAppBarState()
    val scrollBehavior = MiuixScrollBehavior(topAppBarState)
    val backdrop = rememberBlurBackdrop(enableBlur = true)

    Scaffold(
        topBar = {
            BlurredBar(backdrop, blurActive = true) {
                TopAppBar(
                    title = "溧阳公交",
                    largeTitle = "溧阳公交",
                    color = if (backdrop != null) Color.Transparent else MiuixTheme.colorScheme.surface,
                    scrollBehavior = scrollBehavior,
                )
            }
        },
        contentWindowInsets = WindowInsets.navigationBars,
    ) { padding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .then(if (backdrop != null) Modifier.layerBackdrop(backdrop) else Modifier)
        ) {
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .overScrollVertical()
                    .nestedScroll(scrollBehavior.nestedScrollConnection),
                contentPadding = PaddingValues(
                    top = padding.calculateTopPadding(),
                    bottom = padding.calculateBottomPadding() + 16.dp,
                ),
            ) {
                item(key = "search") {
                    SearchBoxCard(search.query, onQueryChange, onSearch)
                }
                item(key = "status") {
                    StatusCardSection(state, onNearbyClick)
                }

                val inSearch = search.query.isNotBlank()
                if (inSearch) {
                    item(key = "search-title") {
                        SectionTitle(if (search.searching) "搜索中…" else "搜索结果")
                    }
                    if (search.searching) {
                        item(key = "search-loading") { LoadingRow() }
                    } else if (search.results.isEmpty()) {
                        item(key = "search-empty") { EmptyRow("没有找到相关线路或站点") }
                    } else {
                        val byLine = LinkedHashMap<String, MutableList<BusApi.StationResult>>()
                        for (r in search.results) byLine.getOrPut(r.lineId) { mutableListOf() }.add(r)
                        byLine.forEach { (lineId, items) ->
                            item(key = "line-$lineId") {
                                LineResultCard(items, onStationLineClick)
                            }
                        }
                    }
                } else {
                    if (state.favorites.isNotEmpty()) {
                        item(key = "fav-title") { SectionTitle("收藏线路") }
                        state.favorites.forEach { fav ->
                            item(key = "fav-${fav.lineId}") {
                                FavoriteLineRow(fav, onFavoriteClick)
                            }
                        }
                    }
                    item(key = "nearby-title") { SectionTitle("附近站点") }
                    if (state.nearby.isEmpty() && state.nearbyCount < 0) {
                        item(key = "nearby-loading") { LoadingRow() }
                    } else if (state.nearby.isEmpty()) {
                        item(key = "nearby-empty") { EmptyRow("附近暂无公交站点") }
                    } else {
                        val bySite = LinkedHashMap<String, MutableList<BusApi.StationResult>>()
                        for (s in state.nearby) bySite.getOrPut(s.siteId) { mutableListOf() }.add(s)
                        bySite.forEach { (siteId, items) ->
                            item(key = "station-$siteId") {
                                StationCard(
                                    site = items.first(),
                                    lines = if (siteId == expandedSiteId) expandedLines else emptyList(),
                                    expanded = siteId == expandedSiteId,
                                    onToggle = { onStationClick(items.first()) },
                                    onLineClick = { lineId, lineName -> onStationLineClick(lineId, lineName, siteId) },
                                )
                            }
                        }
                    }
                }

                item(key = "entries") {
                    Card(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp),
                    ) {
                        ArrowPreference(
                            title = "关于应用",
                            onClick = { onAbout() },
                            startAction = { EntryIcon(MiuixIcons.Symbol.Info) },
                        )
                    }
                }
                item(key = "footer") {
                    Text(
                        text = "溧阳公交 v2.0.0 · 数据来自溧阳e行",
                        style = MiuixTheme.textStyles.footnote1,
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 12.dp),
                    )
                }
            }
            // 关于入口由 onAbout 回调驱动 OverlayDialog
        }
        AboutDialog(visible = aboutVisible, text = aboutText, onDismiss = onAboutDismiss)
    }
}

// ==================== 子组件 ====================

@Suppress("DEPRECATION") // miuix TextField 的 String 重载
@Composable
private fun SearchBoxCard(
    query: String,
    onQueryChange: (String) -> Unit,
    onSearch: () -> Unit,
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 4.dp),
        insideMargin = PaddingValues(16.dp),
    ) {
        TextField(
            value = query,
            onValueChange = onQueryChange,
            modifier = Modifier.fillMaxWidth(),
            label = "搜索线路 / 站点",
            useLabelAsPlaceholder = true,
            singleLine = true,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { onSearch() }),
            trailingIcon = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (query.isNotEmpty()) {
                        Symbol(
                            symbol = MiuixIcons.Symbol.SearchBoxClear,
                            contentDescription = "清空",
                            tint = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                            modifier = Modifier
                                .clickable(
                                    interactionSource = remember { MutableInteractionSource() },
                                    indication = null,
                                ) { onQueryChange("") }
                                .padding(8.dp),
                        )
                    }
                    Symbol(
                        symbol = MiuixIcons.Symbol.Search,
                        contentDescription = "搜索",
                        tint = MiuixTheme.colorScheme.primary,
                        modifier = Modifier
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null,
                            ) { onSearch() }
                            .padding(8.dp),
                    )
                }
            },
        )
    }
}

/** 状态色块区（PhoneBook StatusCardSection 同款布局：数据源 + 定位 + 附近站点） */
@Composable
private fun StatusCardSection(state: MainUiState, onNearbyClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(12.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // 大方块：数据源连接状态
        DataStatusCard(
            ok = state.data.ok,
            title = state.data.title,
            hint = state.data.hint,
            modifier = Modifier
                .weight(1f)
                .aspectRatio(1f),
            onClick = {},
        )
        Column(
            modifier = Modifier
                .weight(1f)
                .aspectRatio(1f),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            StatCard(
                title = "位置",
                status = state.locationLabel,
                alert = !state.locationOk,
                modifier = Modifier.weight(1f),
            )
            StatCard(
                title = "附近站点",
                status = when {
                    state.nearbyCount < 0 -> "…"
                    else -> "${state.nearbyCount} 个 · 2.5km"
                },
                modifier = Modifier.weight(1f),
                onClick = onNearbyClick,
            )
        }
    }
}

/** 大状态卡（底色 + 右下大图标 + Tilt 按压） */
@Composable
private fun DataStatusCard(
    ok: Boolean,
    title: String,
    hint: String,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val statusColor = if (ok) StatusGreen else StatusOrange
    val statusBackground = if (ok) StatusGreenBg else StatusOrangeBg
    Card(
        modifier = modifier,
        colors = CardDefaults.defaultColors(color = statusBackground),
        pressFeedbackType = PressFeedbackType.Tilt,
        onClick = onClick,
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .offset(x = 20.dp, y = 20.dp),
                contentAlignment = Alignment.BottomEnd,
            ) {
                Symbol(
                    symbol = MiuixIcons.Symbol.Car,
                    contentDescription = null,
                    modifier = Modifier.size(136.dp),
                    tint = statusColor.copy(alpha = 0.35f),
                )
            }
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(16.dp),
                verticalArrangement = Arrangement.Top,
                horizontalAlignment = Alignment.Start,
            ) {
                Text(
                    text = "数据源",
                    style = MiuixTheme.textStyles.title3,
                    color = TextPrimaryColor,
                    fontWeight = FontWeight.SemiBold,
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = title,
                    style = MiuixTheme.textStyles.body2,
                    color = statusColor,
                    fontWeight = FontWeight.Medium,
                )
                Text(
                    text = hint,
                    style = MiuixTheme.textStyles.footnote1,
                    color = TextPrimaryColor.copy(alpha = 0.55f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/** 小状态卡 */
@Composable
private fun StatCard(
    title: String,
    status: String,
    modifier: Modifier = Modifier,
    alert: Boolean = false,
    onClick: (() -> Unit)? = null,
) {
    Card(
        modifier = modifier.fillMaxWidth(),
        pressFeedbackType = PressFeedbackType.Tilt,
        onClick = onClick ?: { /* Feedback only */ },
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(12.dp),
            verticalArrangement = Arrangement.Center,
        ) {
            Text(
                text = title,
                style = MiuixTheme.textStyles.footnote1,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
            )
            Text(
                text = status,
                style = MiuixTheme.textStyles.title3,
                color = if (alert) StatusOrange else MiuixTheme.colorScheme.onSurface,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 2.dp),
            )
        }
    }
}

@Composable
private fun SectionTitle(text: String) {
    Text(
        text = text,
        style = MiuixTheme.textStyles.footnote1,
        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
        modifier = Modifier.padding(start = 20.dp, top = 8.dp, bottom = 2.dp),
    )
}

@Composable
private fun LoadingRow() {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 24.dp),
        contentAlignment = Alignment.Center,
    ) {
        InfiniteProgressIndicator()
    }
}

@Composable
private fun EmptyRow(text: String) {
    Text(
        text = text,
        style = MiuixTheme.textStyles.body2,
        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 24.dp),
    )
}

/** 搜索结果线路卡：🚌 线路名 + 经停站 + 点击进详情 */
@Composable
private fun LineResultCard(
    items: List<BusApi.StationResult>,
    onLineClick: (lineId: String, lineName: String, siteId: String) -> Unit,
) {
    val first = items.first()
    val viaNames = items.map { it.siteName }.distinct().take(11).joinToString("、")
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 4.dp),
        onClick = { onLineClick(first.lineId, first.lineName, first.siteId) },
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Symbol(
                    symbol = MiuixIcons.Symbol.Car,
                    contentDescription = null,
                    tint = ChipOrange,
                    modifier = Modifier.size(20.dp),
                )
                Spacer(modifier = Modifier.size(8.dp))
                Text(
                    text = first.lineName,
                    style = MiuixTheme.textStyles.title3,
                    color = MiuixTheme.colorScheme.onSurface,
                    fontWeight = FontWeight.SemiBold,
                )
            }
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = if (items.size > 1) "经过: $viaNames" else first.siteName,
                style = MiuixTheme.textStyles.body2,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** 收藏线路行 */
@Composable
private fun FavoriteLineRow(fav: FavLine, onClick: (FavLine) -> Unit) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 4.dp),
        onClick = { onClick(fav) },
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Symbol(
                symbol = MiuixIcons.Symbol.Car,
                contentDescription = null,
                tint = ChipOrange,
                modifier = Modifier.size(22.dp),
            )
            Spacer(modifier = Modifier.size(10.dp))
            Text(
                text = fav.lineName,
                style = MiuixTheme.textStyles.body1,
                color = MiuixTheme.colorScheme.onSurface,
                fontWeight = FontWeight.Medium,
            )
        }
    }
}

/** 附近站点卡：站名 + 距离，展开后显示途经线路 chips */
@Composable
private fun StationCard(
    site: BusApi.StationResult,
    lines: List<BusApi.LineResult>,
    expanded: Boolean,
    onToggle: () -> Unit,
    onLineClick: (lineId: String, lineName: String) -> Unit,
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 4.dp),
        onClick = onToggle,
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Symbol(
                    symbol = MiuixIcons.Symbol.Location,
                    contentDescription = null,
                    tint = MiuixTheme.colorScheme.onSurfaceSecondary,
                    modifier = Modifier.size(22.dp),
                )
                Spacer(modifier = Modifier.size(10.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = site.siteName,
                        style = MiuixTheme.textStyles.title3,
                        color = MiuixTheme.colorScheme.onSurface,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = buildString {
                            append("${site.distance ?: 0}m 外")
                            append(" · ")
                            append(if (expanded) "收起" else "点击查看线路")
                        },
                        style = MiuixTheme.textStyles.footnote1,
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    )
                }
                Symbol(
                    symbol = MiuixIcons.Symbol.ArrowDown,
                    contentDescription = null,
                    tint = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    modifier = Modifier.size(16.dp),
                )
            }
            if (expanded) {
                Spacer(modifier = Modifier.height(10.dp))
                if (lines.isEmpty()) {
                    Text(
                        text = "暂无线路信息",
                        style = MiuixTheme.textStyles.body2,
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    )
                } else {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        lines.forEach { line ->
                            Box(
                                modifier = Modifier
                                    .clip(CircleShape)
                                    .background(MiuixTheme.colorScheme.primary.copy(alpha = 0.12f))
                                    .clickable(
                                        interactionSource = remember { MutableInteractionSource() },
                                        indication = null,
                                    ) { onLineClick(line.lineId, line.lineName) }
                                    .padding(horizontal = 14.dp, vertical = 7.dp),
                            ) {
                                Text(
                                    text = "🚌 ${line.lineName}",
                                    style = MiuixTheme.textStyles.body2,
                                    color = ChipOrange,
                                    fontWeight = FontWeight.Medium,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun EntryIcon(symbol: VariableSymbol) {
    Symbol(
        symbol = symbol,
        contentDescription = null,
        modifier = Modifier.size(24.dp),
        tint = MiuixTheme.colorScheme.onSurface,
    )
}

// ==================== 关于弹窗 ====================

@Composable
private fun AboutDialog(visible: Boolean, text: String, onDismiss: () -> Unit) {
    OverlayDialog(
        show = visible,
        title = "关于应用",
        onDismissRequest = onDismiss,
    ) {
        Column(modifier = Modifier.padding(horizontal = 4.dp)) {
            Text(
                text = text,
                style = MiuixTheme.textStyles.body2,
                color = MiuixTheme.colorScheme.onSurfaceSecondary,
            )
            top.yukonga.miuix.kmp.basic.TextButton(
                text = "确定",
                onClick = onDismiss,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 12.dp),
                colors = top.yukonga.miuix.kmp.basic.ButtonDefaults.textButtonColorsPrimary(),
            )
        }
    }
}
