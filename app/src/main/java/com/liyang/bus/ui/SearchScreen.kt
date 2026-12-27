package com.liyang.bus.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import com.liyang.bus.R
import com.liyang.bus.api.BusApi
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.InfiniteProgressIndicator
import top.yukonga.miuix.kmp.basic.ScrollBehavior
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextField
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.Car
import top.yukonga.miuix.kmp.icon.symbol.SearchBoxClear
import top.yukonga.miuix.kmp.symbol.Symbol
import top.yukonga.miuix.kmp.theme.MiuixTheme
import com.liyang.bus.ui.component.MiuixPageScaffold

/**
 * 搜索页内容：搜索框 + 结果（站点卡 → 线路卡）。
 * 字号规范：线路名 body2 SemiBold / 经停站 footnote1 / 站名 body2。
 */
@Composable
fun SearchScreen(
    query: String,
    searching: Boolean,
    results: List<BusApi.StationResult>,
    stationGroups: List<BusApi.StationGroup>,
    onQueryChange: (String) -> Unit,
    onLineClick: (lineId: String, lineName: String, siteId: String) -> Unit,
    onStationClick: (stationName: String) -> Unit,
) {
    MiuixPageScaffold(title = "搜索", onBack = {}) { padding, scrollBehavior ->
        // 搜索框 + 结果列表
        Column(modifier = Modifier.fillMaxSize()) {
            SearchBox(
                query = query,
                onQueryChange = onQueryChange,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp)
                    .padding(top = padding.calculateTopPadding() + 8.dp),
            )

            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .nestedScroll(scrollBehavior.nestedScrollConnection),
                contentPadding = PaddingValues(bottom = 24.dp),
            ) {
                if (query.isBlank()) {
                    item {
                        Text(
                            text = "输入线路名或站名，支持模糊搜索",
                            style = MiuixTheme.textStyles.footnote1,
                            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                            modifier = Modifier.padding(start = 20.dp, top = 16.dp),
                        )
                    }
                } else if (searching) {
                    item {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 32.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            InfiniteProgressIndicator()
                        }
                    }
                } else if (results.isEmpty()) {
                    item {
                        Text(
                            text = "没有找到相关线路或站点",
                            style = MiuixTheme.textStyles.body2,
                            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                            textAlign = TextAlign.Center,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 20.dp, vertical = 32.dp),
                        )
                    }
                } else {
                    val showStation = stationGroups.isNotEmpty()
                    val byLine = LinkedHashMap<String, MutableList<BusApi.StationResult>>()
                    for (r in results) byLine.getOrPut(r.lineId) { mutableListOf() }.add(r)
                    if (showStation) {
                        item(key = "station-title") {
                            Text(
                                text = "站点",
                                style = MiuixTheme.textStyles.footnote1,
                                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                                modifier = Modifier.padding(start = 20.dp, top = 12.dp, bottom = 2.dp),
                            )
                        }
                        items(stationGroups, key = { "st-${it.stationName}" }) { g ->
                            StationGroupCard(group = g, onStationClick = onStationClick)
                        }
                    }
                    if (byLine.isNotEmpty()) {
                        item(key = "line-title") {
                            Text(
                                text = "线路",
                                style = MiuixTheme.textStyles.footnote1,
                                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                                modifier = Modifier
                                    .padding(start = 20.dp, top = if (showStation) 12.dp else 12.dp, bottom = 2.dp),
                            )
                        }
                    }
                    items(byLine.toList(), key = { it.first }) { (lineId, items) ->
                        LineSearchCard(
                            items = items,
                            onLineClick = onLineClick,
                        )
                    }
                }
            }
        }
    }
}

@Suppress("DEPRECATION") // miuix TextField 的 String 重载
@Composable
private fun SearchBox(
    query: String,
    onQueryChange: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    Card(modifier = modifier) {
        TextField(
            value = query,
            onValueChange = onQueryChange,
            modifier = Modifier.fillMaxWidth(),
            label = "搜索线路 / 站点",
            useLabelAsPlaceholder = true,
            singleLine = true,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            trailingIcon = {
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
            },
        )
    }
}

/** 搜索结果站点卡：站名 + 途经线路数，点击进入站点页看全部线路（#1） */
@Composable
private fun StationGroupCard(
    group: BusApi.StationGroup,
    onStationClick: (stationName: String) -> Unit,
) {
    val lineNames = group.lines.map { it.lineName }.take(8).joinToString("、")
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 4.dp),
        onClick = { onStationClick(group.stationName) },
    ) {
        Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = group.stationName,
                    style = MiuixTheme.textStyles.body2,
                    color = MiuixTheme.colorScheme.onSurface,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(modifier = Modifier.weight(1f))
                Text(
                    text = "${group.lines.size} 路途经",
                    style = MiuixTheme.textStyles.footnote1,
                    color = MiuixTheme.colorScheme.primary,
                )
            }
            if (lineNames.isNotEmpty()) {
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = lineNames,
                    style = MiuixTheme.textStyles.footnote1,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/** 搜索结果线路卡：线路名 body2 + 经停站 footnote1（字号已收紧） */
@Composable
private fun LineSearchCard(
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
        Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Image(
                    painter = painterResource(R.drawable.ic_bus),
                    contentDescription = null,
                    colorFilter = ColorFilter.tint(MiuixTheme.colorScheme.primary),
                    modifier = Modifier.size(18.dp),
                )
                Spacer(modifier = Modifier.size(10.dp))
                Text(
                    text = first.lineName,
                    style = MiuixTheme.textStyles.body2,
                    color = MiuixTheme.colorScheme.onSurface,
                    fontWeight = FontWeight.SemiBold,
                )
            }
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = if (items.size > 1) "经过: $viaNames" else first.siteName,
                style = MiuixTheme.textStyles.footnote1,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
