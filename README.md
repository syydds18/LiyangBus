<div align="center">

# 🚌 溧阳公交

**一款简洁实用的溧阳市实时公交查询 Android 应用**

[![Android](https://img.shields.io/badge/Android-8.0%2B-green?logo=android)](https://developer.android.com/about/versions/oreo)
[![Kotlin](https://img.shields.io/badge/Kotlin-2.2-blue?logo=kotlin)](https://kotlinlang.org)
[![Compose](https://img.shields.io/badge/UI-Jetpack%20Compose-purple?logo=jetpack)](https://developer.android.com/jetpack/compose)
[![License: MIT](https://img.shields.io/badge/License-MIT-yellow.svg)](LICENSE)

</div>

---

## ✨ 功能特性

| 功能 | 说明 |
|------|------|
| 📡 **实时公交** | WebSocket 实时车辆位置：下一班剩余站数/距离、第二辆车位置、车厢拥挤度 |
| 🔔 **多路到站提醒** | 多条线路同时提醒，四渠道独立开关（超级岛/通知栏/悬浮窗/Toast），可选长震动 |
| 🚏 **双模式提醒** | 等车模式（来车自动重新提醒）/ 车上模式（锁定所乘车牌，到目的站前提醒下车） |
| ⭐ **收藏线路** | 按「线路+方向」收藏，首页色块各方向独立显示下一班状态 |
| 🔍 **线路/站点搜索** | 线路编号、站名模糊搜索，300ms 防抖即时响应 |
| 📍 **附近站点** | 基于 GPS 定位自动推荐周边站点及经停线路 |
| 🏛️ **站点详情** | 某站点经过的全部线路、首末班时间、该站下一班信息（本地换乘索引） |
| 🔄 **换乘查询** | 客户端换乘索引规划，支持直达/一次换乘/两次换乘，附预计耗时 |
| 📅 **全天时刻表** | 双向全天发车时刻，高亮最近一班，共 N 班统计 |
| 📢 **线路公告** | 线路调整通知，红点未读提示 |
| 🚗 **车牌号显示** | 实时显示运营车辆车牌号（苏D 前缀自动归一化） |
| 🌙 **深色模式** | 完整适配系统深色主题，MUIX 液态玻璃风格界面 |
| 🧪 **调试模式** | 关于应用连点 6 次解锁，支持模拟站点/自定义坐标定位 |

## 🛠️ 技术栈

- **语言** — Kotlin 2.2.10
- **UI** — Jetpack Compose + [MUIX](https://github.com/kyant0/Miuix) 液态玻璃风格（顶栏/弹窗/导航胶囊）
- **架构** — Compose Activity + Kotlin Coroutines（每「线路+方向」一个 WebSocket 会话）
- **实时数据** — OkHttp WebSocket（40s 心跳，断线自动重连）+ HTTP 查询接口
- **构建** — AGP 9.2.1 / Gradle (Kotlin DSL)，JDK 17

## 📡 数据来源

本应用的公交数据来自 **溧阳行** 公共交通信息平台（溧阳市客运有限公司）：

> 🔗 [https://www.ly-xing.com](https://www.ly-xing.com)

线路、站点、发车时刻、实时车辆位置等数据均由该平台匿名接口提供，无需登录。

## 📥 下载安装

### 方式一：下载 APK

前往 [Releases](https://github.com/syydds18/LiyangBus/releases) 页面下载最新版本 APK 安装包（debug 签名，直接安装即可）。

### 方式二：源码编译

```bash
# 克隆仓库
git clone https://github.com/syydds18/LiyangBus.git
cd LiyangBus

# 命令行构建
./gradlew assembleDebug

# APK 输出路径
# app/build/outputs/apk/debug/app-debug.apk
```

**环境要求：** JDK 17，Android Studio 或命令行均可

## 📋 版本信息

- **当前版本：** v2.2.0 (versionCode 8)
- **包名：** `com.liyang.bus`
- **最低 SDK：** 26 (Android 8.0)
- **目标 SDK：** 34 (Android 14)

## 🤝 参与贡献

欢迎提交 Issue 和 Pull Request！

1. Fork 本仓库
2. 创建功能分支 (`git checkout -b feature/your-feature`)
3. 提交更改 (`git commit -m 'Add your feature'`)
4. 推送到分支 (`git push origin feature/your-feature`)
5. 提交 Pull Request

## 📄 开源许可

本项目基于 [MIT License](LICENSE) 开源。

```
MIT License

Copyright (c) 2025 LiyangBus

Permission is hereby granted, free of charge, to any person obtaining a copy
of this software and associated documentation files (the "Software"), to deal
in the Software without restriction, including without limitation the rights
to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
copies of the Software, and to permit persons to whom the Software is
furnished to do so, subject to the following conditions:

The above copyright notice and this permission notice shall be included in all
copies or substantial portions of the Software.

THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE
SOFTWARE.
```
