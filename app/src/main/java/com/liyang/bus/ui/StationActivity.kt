package com.liyang.bus.ui

import android.content.Intent
import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.lifecycleScope
import com.liyang.bus.R
import com.liyang.bus.FavoritesManager
import com.liyang.bus.api.BusApi
import com.liyang.bus.util.AppLogger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.InfiniteProgressIndicator
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.Car
import top.yukonga.miuix.kmp.icon.symbol.Unstar
import top.yukonga.miuix.kmp.symbol.Symbol
import top.yukonga.miuix.kmp.theme.ColorSchemeMode
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.theme.ThemeController
import com.liyang.bus.ui.component.MiuixPageScaffold

/**
 * 站点页（#1）：输入/搜索某站名 → 展示该站全部途经线路 + 每条线首末班 + 实时下一班。
 * 数据源 toLineSearch 的 stationPostionMsgs（与溧阳行站点页同源）。
 */
class StationActivity : AppCompatActivity() {

    private var stationName by mutableStateOf("")
    private var loading by mutableStateOf(true)
    private var groups by mutableStateOf<List<BusApi.StationGroup>>(emptyList())

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        stationName = intent.getStringExtra("stationName") ?: ""

        setContent {
            val baseStyles = MiuixTheme.textStyles
            val scaledStyles = baseStyles.copy(
                headline1 = baseStyles.headline1.copy(fontSize = 16.sp),
                body2 = baseStyles.body2.copy(fontSize = 13.sp),
            )
            MiuixTheme(
                controller = ThemeController(colorSchemeMode = ColorSchemeMode.System),
                textStyles = scaledStyles,
            ) {
                val isLight = !isSystemInDarkTheme()
                WindowInsetsControllerCompat(window, window.decorView).isAppearanceLightStatusBars = isLight
                WindowInsetsControllerCompat(window, window.decorView).isAppearanceLightNavigationBars = isLight
                StationScreen(
                    stationName = stationName,
                    loading = loading,
                    groups = groups,
                    onBack = { finish() },
                    onLineClick = { lineId, lineName ->
                        startActivity(
                            Intent(this, LineDetailActivity::class.java).apply {
                                putExtra("lineId", lineId)
                                putExtra("lineName", lineName)
                                putExtra("stream", "0")
                                putExtra("siteId", "")
                            }
                        )
                    },
                )
            }
        }

        AppLogger.log("Station", "onCreate station=$stationName")
        load()
    }

    private fun load() {
        loading = true
        lifecycleScope.launch {
            val g = try {
                withContext(Dispatchers.IO) { BusApi.getStationGroups(stationName) }
            } catch (e: Exception) {
                AppLogger.log("Station", "load FAILED: ${e.message}")
                emptyList()
            }
            groups = g
            loading = false
        }
    }
}

@Composable
private fun StationScreen(
    stationName: String,
    loading: Boolean,
    groups: List<BusApi.StationGroup>,
    onBack: () -> Unit,
    onLineClick: (lineId: String, lineName: String) -> Unit,
) {
    MiuixPageScaffold(title = "站点 · $stationName", onBack = onBack) { padding, scrollBehavior ->
        if (loading) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding),
                contentAlignment = Alignment.Center,
            ) {
                InfiniteProgressIndicator()
            }
            return@MiuixPageScaffold
        }
        if (groups.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = "该站点暂无线路数据",
                    style = MiuixTheme.textStyles.body2,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                )
            }
            return@MiuixPageScaffold
        }
        val allLines = groups.flatMap { g -> g.lines.map { g to it } }
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .nestedScroll(scrollBehavior.nestedScrollConnection),
            contentPadding = PaddingValues(
                top = padding.calculateTopPadding(),
                bottom = 24.dp,
            ),
        ) {
            if (groups.size > 1) {
                // 同名站点：分组标注
                items(groups, key = { it.stationName }) { g ->
                    Text(
                        text = "${g.stationName}（${g.lines.size} 路）",
                        style = MiuixTheme.textStyles.footnote1,
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                        modifier = Modifier.padding(start = 20.dp, top = 12.dp, bottom = 2.dp),
                    )
                }
            }
            items(allLines, key = { "${it.first.stationName}-${it.second.lineId}" }) { (g, line) ->
                StationLineCard(
                    line = line,
                    onClick = { onLineClick(line.lineId, line.lineName) },
                )
            }
        }
    }
}

/** 站点内的单条线路卡 */
@Composable
private fun StationLineCard(
    line: BusApi.StationLine,
    onClick: () -> Unit,
) {
    val theme = MiuixTheme
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 4.dp)
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick),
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
                    text = line.lineName,
                    style = MiuixTheme.textStyles.body2,
                    color = MiuixTheme.colorScheme.onSurface,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (line.isFav) {
                    // 收藏=实心星, 中性色(不用颜色区分状态)
                    Symbol(
                        symbol = MiuixIcons.Symbol.Unstar,
                        contentDescription = "已收藏",
                        tint = MiuixTheme.colorScheme.onSurface,
                        modifier = Modifier.size(16.dp),
                    )
                }
            }
            val meta = buildString {
                if (line.lineStart.isNotEmpty() && line.lineEnd.isNotEmpty()) {
                    append("${line.lineStart} → ${line.lineEnd}")
                }
                if (line.firstTime.isNotEmpty()) {
                    append(if (isNotEmpty()) "　" else "").append("首班 ${line.firstTime}")
                }
                if (line.lastTime.isNotEmpty()) {
                    append("　末班 ${line.lastTime}")
                }
            }
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = meta.ifEmpty { "途经本站" },
                style = MiuixTheme.textStyles.footnote1,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (line.nextBusText.isNotEmpty()) {
                Spacer(modifier = Modifier.height(6.dp))
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(10.dp))
                        .background(MiuixTheme.colorScheme.primary.copy(alpha = 0.12f))
                        .padding(horizontal = 10.dp, vertical = 5.dp),
                ) {
                    Text(
                        text = line.nextBusText,
                        style = MiuixTheme.textStyles.footnote1,
                        color = MiuixTheme.colorScheme.primary,
                        fontWeight = FontWeight.Medium,
                    )
                }
            }
        }
    }
}
