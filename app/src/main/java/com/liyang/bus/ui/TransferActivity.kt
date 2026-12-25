package com.liyang.bus.ui

import android.content.Intent
import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.lifecycleScope
import com.liyang.bus.api.BusApi
import com.liyang.bus.util.AppLogger
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.InfiniteProgressIndicator
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextField
import top.yukonga.miuix.kmp.theme.ColorSchemeMode
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.theme.ThemeController
import com.liyang.bus.ui.component.MiuixPageScaffold

/**
 * 换乘路线规划（#6）。
 * 溧阳行 searchTransit 已 404，改用客户端全量线路索引：
 * 首次查询约 10 秒建索引（磁盘缓存 7 天），之后秒算。
 * 支持：直达 + 一次换乘（取总站数最少）。
 */
class TransferActivity : AppCompatActivity() {

    private val from = mutableStateOf("")
    private val to = mutableStateOf("")
    private val fromCandidates = mutableStateOf<List<String>>(emptyList())
    private val toCandidates = mutableStateOf<List<String>>(emptyList())
    private val planning = mutableStateOf(false)
    private val buildingIndex = mutableStateOf(false)
    private val routes = mutableStateOf<List<BusApi.TransferRoute>>(emptyList())
    private val searched = mutableStateOf(false)
    private var planJob: Job? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)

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
                TransferScreen(
                    from = from.value,
                    to = to.value,
                    fromCandidates = fromCandidates.value,
                    toCandidates = toCandidates.value,
                    onFromChange = { v -> from.value = v; refreshCandidates() },
                    onToChange = { v -> to.value = v; refreshCandidates() },
                    onPickFrom = { from.value = it; refreshCandidates() },
                    onPickTo = { to.value = it; refreshCandidates() },
                    onSwap = {
                        val t = from.value; from.value = to.value; to.value = t
                        refreshCandidates()
                    },
                    onPlan = ::doPlan,
                    planning = planning.value,
                    buildingIndex = buildingIndex.value,
                    routes = routes.value,
                    searched = searched.value,
                    onRouteClick = { lineId, lineName ->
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
    }

    private fun refreshCandidates() {
        planJob?.cancel()
        lifecycleScope.launch {
            val fc = try { BusApi.stationNameCandidates(from.value.trim()) } catch (_: Exception) { emptyList() }
            val tc = try { BusApi.stationNameCandidates(to.value.trim()) } catch (_: Exception) { emptyList() }
            fromCandidates.value = fc
            toCandidates.value = tc
        }
    }

    private fun doPlan() {
        val f = from.value.trim()
        val t = to.value.trim()
        if (f.isEmpty() || t.isEmpty()) return
        if (f == t) {
            routes.value = emptyList()
            searched.value = true
            return
        }
        planning.value = true
        searched.value = false
        routes.value = emptyList()
        planJob = lifecycleScope.launch {
            val cacheFile = java.io.File(filesDir, "transfer_index.json")
            val hasCache = cacheFile.exists()
            if (!hasCache) buildingIndex.value = true
            val r = try {
                BusApi.planTransfer(f, t, cacheFile)
            } catch (e: Exception) {
                AppLogger.log("Transfer", "planTransfer FAILED: ${e.message}")
                emptyList()
            }
            buildingIndex.value = false
            if (isFinishing) return@launch
            routes.value = r
            planning.value = false
            searched.value = true
            AppLogger.log("Transfer", "plan $f -> $t = ${r.size} routes")
        }
    }
}

@Composable
private fun TransferScreen(
    from: String,
    to: String,
    fromCandidates: List<String>,
    toCandidates: List<String>,
    onFromChange: (String) -> Unit,
    onToChange: (String) -> Unit,
    onPickFrom: (String) -> Unit,
    onPickTo: (String) -> Unit,
    onSwap: () -> Unit,
    onPlan: () -> Unit,
    planning: Boolean,
    buildingIndex: Boolean,
    routes: List<BusApi.TransferRoute>,
    searched: Boolean,
    onRouteClick: (lineId: String, lineName: String) -> Unit,
) {
    val primary = MiuixTheme.colorScheme.primary
    val primaryIsLight = 0.299f * primary.red + 0.587f * primary.green + 0.114f * primary.blue > 0.6f
    MiuixPageScaffold(title = "换乘路线规划", onBack = {}) { padding, scrollBehavior ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .nestedScroll(scrollBehavior.nestedScrollConnection),
            contentPadding = PaddingValues(
                top = padding.calculateTopPadding(),
                bottom = 24.dp,
            ),
        ) {
            item(key = "from") {
                StationField(
                    label = "起点站",
                    value = from,
                    candidates = if (from.isNotEmpty()) fromCandidates else emptyList(),
                    onChange = onFromChange,
                    onPick = onPickFrom,
                )
            }
            item(key = "swap") {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 4.dp, bottom = 4.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(10.dp))
                            .background(MiuixTheme.colorScheme.primary.copy(alpha = 0.12f))
                            .clickable(onClick = onSwap)
                            .padding(horizontal = 14.dp, vertical = 6.dp),
                    ) {
                        Text(
                            text = "⇅ 起终点对调",
                            style = MiuixTheme.textStyles.footnote1,
                            color = MiuixTheme.colorScheme.primary,
                        )
                    }
                }
            }
            item(key = "to") {
                StationField(
                    label = "终点站",
                    value = to,
                    candidates = if (to.isNotEmpty()) toCandidates else emptyList(),
                    onChange = onToChange,
                    onPick = onPickTo,
                )
            }
            item(key = "plan-btn") {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 8.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(MiuixTheme.colorScheme.primary)
                        .clickable(enabled = !planning, onClick = onPlan)
                        .padding(vertical = 13.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = if (planning) "规划中…" else "查询路线",
                        style = MiuixTheme.textStyles.body2,
                        color = if (primaryIsLight) Color(0xFF222222) else Color.White,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }
            item(key = "hint") {
                Text(
                    text = "基于全市线路数据本地计算：直达 / 一次换乘 / 两次换乘（总站数最少）",
                    style = MiuixTheme.textStyles.footnote1,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    modifier = Modifier.padding(horizontal = 24.dp, vertical = 4.dp),
                )
            }
            when {
                planning && buildingIndex -> item(key = "status") {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 32.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            InfiniteProgressIndicator()
                            Spacer(modifier = Modifier.height(12.dp))
                            Text(
                                text = "首次使用：正在加载全市线路数据（约 10 秒，只此一次）",
                                style = MiuixTheme.textStyles.footnote1,
                                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                            )
                        }
                    }
                }
                planning -> item(key = "status") {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 32.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        InfiniteProgressIndicator()
                    }
                }
                else -> {
                    if (searched && routes.isEmpty()) {
                        item(key = "status") {
                            Text(
                                text = "未找到直达或一次换乘路线",
                                style = MiuixTheme.textStyles.body2,
                                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 24.dp),
                            )
                        }
                    }
                    routes.forEachIndexed { idx, route ->
                        item(key = "route-$idx") {
                            TransferRouteCard(
                                route = route,
                                onClick = { onRouteClick(route.legs.first().lineId, route.legs.first().lineName) },
                            )
                        }
                    }
                }
            }
        }
    }
}

/** 起/终点输入框 + 候选站点 */
@Composable
private fun StationField(
    label: String,
    value: String,
    candidates: List<String>,
    onChange: (String) -> Unit,
    onPick: (String) -> Unit,
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 4.dp),
    ) {
        Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp)) {
            Text(
                text = label,
                style = MiuixTheme.textStyles.footnote1,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
            )
            Spacer(modifier = Modifier.height(6.dp))
            TextField(
                value = value,
                onValueChange = onChange,
                modifier = Modifier.fillMaxWidth(),
                label = "输入站名",
                useLabelAsPlaceholder = true,
                singleLine = true,
            )
            if (candidates.isNotEmpty()) {
                Spacer(modifier = Modifier.height(8.dp))
                candidates.forEach { name ->
                    Text(
                        text = "· $name",
                        style = MiuixTheme.textStyles.footnote1,
                        color = if (name == value) MiuixTheme.colorScheme.primary
                        else MiuixTheme.colorScheme.onSurface,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .clickable { onPick(name) }
                            .padding(vertical = 6.dp, horizontal = 4.dp),
                    )
                }
            }
        }
    }
}

/** 路线卡：直达单段 / 换乘双段 */
@Composable
private fun TransferRouteCard(
    route: BusApi.TransferRoute,
    onClick: () -> Unit,
) {
    val direct = route.transferStation == null
    val transfers = route.legs.size - 1
    val transferText = if (route.transferStations.size >= 2)
        "在 ${route.transferStations.joinToString("、")} 换乘"
    else if (route.transferStation != null) "在 ${route.transferStation} 换乘" else ""
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 4.dp),
        onClick = onClick,
    ) {
        Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = if (direct) "直达" else "换乘 $transfers 次",
                    style = MiuixTheme.textStyles.footnote1,
                    color = Color.White,
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .background(
                            if (direct) MiuixTheme.colorScheme.primary
                            else MiuixTheme.colorScheme.onSurfaceVariantSummary
                        )
                        .padding(horizontal = 8.dp, vertical = 4.dp),
                )
                Spacer(modifier = Modifier.size(8.dp))
                Text(
                    text = buildString {
                        append("共 ${route.totalStops} 站")
                        if (route.estMinutes > 0) append(" · 约 ${route.estMinutes} 分钟")
                    },
                    style = MiuixTheme.textStyles.footnote1,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                )
                if (!direct) {
                    Spacer(modifier = Modifier.weight(1f))
                    Text(
                        text = transferText,
                        style = MiuixTheme.textStyles.footnote1,
                        color = MiuixTheme.colorScheme.primary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            route.legs.forEachIndexed { i, leg ->
                Spacer(modifier = Modifier.height(8.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = leg.lineName,
                        style = MiuixTheme.textStyles.body2,
                        color = MiuixTheme.colorScheme.primary,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.width(88.dp),
                    )
                    Text(
                        text = "${leg.fromStation} → ${leg.toStation} · ${leg.stops} 站",
                        style = MiuixTheme.textStyles.footnote1,
                        color = MiuixTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }
    }
}
