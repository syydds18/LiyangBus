package com.liyang.bus.ui.component

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.ScrollBehavior
import top.yukonga.miuix.kmp.basic.MiuixScrollBehavior
import top.yukonga.miuix.kmp.basic.TopAppBar
import top.yukonga.miuix.kmp.basic.rememberTopAppBarState
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.Back
import top.yukonga.miuix.kmp.symbol.Symbol
import top.yukonga.miuix.kmp.theme.MiuixTheme

/**
 * 二级页面公共骨架：MiuixTheme 内的 Scaffold + TopAppBar（大标题+返回键）。
 *
 * ⚠️ MUIX 0.9.5-rc04 的 TopAppBarLayout 根节点挂了
 * `pointerInput { detectTapGestures { } }`（源码 TopAppBar.kt "Consume click"），
 * 放进 `actions` 槽的按钮点击会被吞掉（rc06 同样存在）。
 * 因此右上角工具行不走 actions 槽，以 overlay 叠在 content 顶部右侧，
 * 视觉效果与顶栏工具行一致，点击链路落在普通 clickable 上。
 */
@Composable
fun MiuixPageScaffold(
    title: String,
    onBack: () -> Unit,
    bottomBar: @Composable () -> Unit = {},
    topActions: @Composable () -> Unit = {},
    content: @Composable (PaddingValues, ScrollBehavior) -> Unit,
) {
    val scrollBehavior = MiuixScrollBehavior(rememberTopAppBarState())
    val statusBarTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    Box(modifier = Modifier.fillMaxSize()) {
        Scaffold(
            topBar = {
                TopAppBar(
                    title = title,
                    largeTitle = title,
                    color = MiuixTheme.colorScheme.surface,
                    scrollBehavior = scrollBehavior,
                    navigationIcon = {
                        IconButton(onClick = onBack) {
                            Symbol(
                                symbol = MiuixIcons.Symbol.Back,
                                contentDescription = "返回",
                                tint = MiuixTheme.colorScheme.onSurface,
                            )
                        }
                    },
                )
            },
            bottomBar = bottomBar,
        ) { padding -> content(padding, scrollBehavior) }
        // 右上角工具行：必须画在 Scaffold（含 topBar）之上——
        // Scaffold 的 topBar 会盖在 content 上，content 内的 overlay 会被 bar 背景遮挡
        Row(
            modifier = Modifier
                .align(Alignment.TopEnd)
                // 实测：+2dp 时图标 ink 中心比大标题高约 13px（≈5dp），+7dp 后两者同高
                .padding(top = statusBarTop + 7.dp)
                .padding(end = 16.dp),
        ) {
            topActions()
        }
    }
}
