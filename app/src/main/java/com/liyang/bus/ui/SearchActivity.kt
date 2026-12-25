package com.liyang.bus.ui

import android.content.Intent
import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.lifecycleScope
import com.liyang.bus.api.BusApi
import com.liyang.bus.util.AppLogger
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.theme.ColorSchemeMode
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.theme.ThemeController

/**
 * 独立搜索页（二级页）：MiuixPageScaffold + 搜索框 + 结果列表。
 * 从首页功能行"搜索线路 / 站点"进入（领导 app SearchActivity 同款结构）。
 */
class SearchActivity : AppCompatActivity() {

    private val query = mutableStateOf("")
    private val searching = mutableStateOf(false)
    private val results = mutableStateOf<List<BusApi.StationResult>>(emptyList())
    private var searchJob: Job? = null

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

                SearchScreen(
                    query = query.value,
                    searching = searching.value,
                    results = results.value,
                    onQueryChange = ::onQueryChange,
                    onLineClick = { lineId, lineName, siteId ->
                        startActivity(
                            Intent(this, LineDetailActivity::class.java).apply {
                                putExtra("lineId", lineId)
                                putExtra("lineName", lineName)
                                putExtra("stream", "0")
                                putExtra("siteId", siteId)
                            }
                        )
                    },
                )
            }
        }
    }

    private fun onQueryChange(value: String) {
        query.value = value
        searchJob?.cancel()
        if (value.isBlank()) {
            results.value = emptyList()
            searching.value = false
            return
        }
        searchJob = lifecycleScope.launch {
            delay(400)
            doSearch()
        }
    }

    private fun doSearch() {
        val q = query.value.trim()
        if (q.isEmpty()) return
        searching.value = true
        searchJob = lifecycleScope.launch {
            val r = try {
                BusApi.search(q)
            } catch (e: Exception) {
                AppLogger.log("Search", "search failed: ${e.message}")
                emptyList()
            }
            results.value = r
            searching.value = false
        }
    }
}
