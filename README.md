# 小雨课程表 (Xiaoyu Schedule) Android v5

基于 **Tauri 2 + Kotlin + Jetpack Compose (Material 3)** 构建的小雨课程表 Android 客户端，加载在线 Web 端 [https://xykcb.pylin.cn/](https://xykcb.pylin.cn/)，并提供原生系统适配、文件下载/导出兼容、断点续传自更新器及原生 APP 设置页。

## 技术栈

- **外层容器**: Tauri 2
- **Android 原生层**: Kotlin + Jetpack Compose + Material 3 + AndroidX WebKit（桌面小组件采用原生 `RemoteViews` XML 布局）
- **Web 目标地址**: `https://xykcb.pylin.cn/`
- **更新配置地址**: `https://api.pylin.cn/xykcb_config.json`

## JS 桥接约定 (`window.XYKCBApp`)

WebView 启动时会自动注入 `window.XYKCBApp`（只读冻结对象）：

- `window.XYKCBApp.isApp`: `true`
- `window.XYKCBApp.platform`: `"android"`
- `window.XYKCBApp.versionName`: 当前应用版本名
- `window.XYKCBApp.versionCode`: 当前应用版本号
- `window.XYKCBApp.packageName`: 应用包名 (`cn.pylin.xykcb`)
- `window.XYKCBApp.openSettings()`: 打开原生 Jetpack Compose 设置页
- `window.XYKCBApp.checkUpdate()`: 触发检查应用更新
- `window.XYKCBApp.getAppInfo()`: 返回 `{ platform, versionName, versionCode, packageName }`
- `window.XYKCBApp.syncAppearance(themeMode, brandHex, language)`: 同步主题、品牌色与语言到原生壳与小组件
- `window.XYKCBApp.joinQQGroup(groupKey, groupNumber)`: 唤起手机 QQ 加入指定群，未安装时复制群号并提示
- `window.__xykcbHandleBack()`: 原生返回键优先交由 Web 端关闭弹窗/路由回退
- `window.__xykcbShowExitHint(durationMs)`: 触发 Web 端“再按一次返回将退出”轻量提示

## 构建与测试

应用版本名与版本号（`version` / `bundle.android.versionCode`）统一维护在 `src-tauri/tauri.conf.json` 中。

```bash
export ANDROID_HOME="$HOME/Library/Android/sdk"
export NDK_HOME="$HOME/Library/Android/sdk/ndk/27.2.12479018"

# 安装 CLI 依赖
npm install

# 构建 Release APK (arm64 + armv7)
npx tauri android build --apk --target aarch64 armv7

# 运行 Android JVM 单元测试与 Lint
cd src-tauri/gen/android && ./gradlew :app:testUniversalDebugUnitTest :app:lintUniversalDebug -x rustBuildArm64Debug -x rustBuildArmDebug
```
