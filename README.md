# MD Reader · 黑金版

> 一款轻量、离线、无广告的 Android 本地 Markdown 阅读器。  
> 黑金毛玻璃界面 · 一键复制原文与修改内容 · 可直接设为 `.md` 默认打开应用。

**Copyright © 2026 YG (GitHub: [@yzzdiao](https://github.com/yzzdiao)) — 保留所有权利。**  
源码可见，个人非商业使用免费；**商业使用需获得书面授权**，详见 [LICENSE](LICENSE)。

---

## ✨ 功能特性

| 分类 | 说明 |
| --- | --- |
| 界面 | 曜石黑金配色（带暖金光晕 + 冷调微光的“光感黑”）、苹果风格设计、毛玻璃顶栏 / 底部悬浮胶囊 / 弹出面板 |
| 排版 | 标题、加粗、斜体、行内代码、代码块、引用、有序/无序列表、任务列表、表格、分隔线、链接、图片、删除线、高亮、YAML front matter |
| 阅读 | 目录跳转、全文搜索高亮与上下跳转、字号调节（12–26px）、最近打开、本机文件浏览器 |
| 复制 | 阅读页一键「复制」原 md；编辑页同时提供「复制原文」与「复制修改后」 |
| 编辑 | 阅读页一键进入编辑，支持直接修改并保存；写回失败时自动存副本到 `Download/DSH-Go/编辑副本/` |
| 文件关联 | 支持 `.md` / `.markdown` / `.mdown` / `.mkd` 以及 `text/markdown` 等 MIME；可设为默认打开应用 |
| 全屏适配 | 真正的 edge-to-edge：内容铺满到屏幕底部，透明系统栏，自动避让手势导航条与软键盘 |
| 隐私 | 100% 本地运行，**不申请网络权限**，无统计、无广告、无第三方 SDK |

## 📱 安装

1. 下载仓库中的预构建安装包：[`dist/MDReader-1.3.apk`](dist/MDReader-1.3.apk)  
   或下载 GitHub Releases 中的 APK。
2. 在手机上打开 APK 安装（允许“安装未知来源应用”）。
3. 安装后打开「MD 阅读器」：
   - 点「打开 Markdown 文件」从手机选择 `.md` 文件；
   - 或在首页直接按目录浏览本机 `.md` 文件。

### 设为默认打开方式

- 在任意文件管理器 / 微信 / 浏览器中点开 `.md` 文件 → 在「打开方式」中选择 **MD 阅读器** → 勾选「始终」。
- 如果之前已经给 `.md` 选过别的默认应用：系统设置 → 应用 → 默认应用 → 打开链接/文件类型 → 找到 Markdown / 文本文件 改为「MD 阅读器」。

## 📖 使用说明

- **阅读页**：顶部为毛玻璃标题栏（返回 / 标题）；底部悬浮胶囊依次为「目录 / 搜索 / Aa 字号 / 复制 / 编辑」。
- **复制原文**：点底部「复制」即可把当前 Markdown 原文放入剪贴板。
- **编辑与保存**：点「编辑」进入编辑页，可直接修改文本；底部有「复制原文」「复制修改后」两个按钮；点右上角「保存」写回原文件，写入失败时自动保存副本到 `Download/DSH-Go/编辑副本/`。
- **搜索**：点「搜索」输入关键词，实时高亮全部匹配并以橙色标出当前项，`↑` / `↓` 切换。
- **目录**：自动提取文档标题，按层级缩进显示，点击平滑滚动定位。
- **字号**：点「Aa」打开设置面板，`A−` / `A+` 实时调节并自动记住。

## 🛠 构建

本项目**不依赖 Gradle**，使用纯命令行构建（aapt2 + javac + D8 + jarsigner），便于学习与审阅。

### 环境要求

- JDK 17（`javac` / `java` / `jarsigner` / `keytool`）
- Android SDK build-tools 中的 `aapt2`
- `android.jar`（任意 API ≥ 21 的 Android 平台库即可，仓库开发时用 API 16 的 android.jar 编译并通过反射兼容新 API）
- R8 的 `r8.jar`（使用其中的 `com.android.tools.r8.D8`）

### 构建

```bash
# 可选：通过环境变量指定工具路径
export TOOLS=/path/to/tools
export ANDROID_JAR=/path/to/android.jar
export R8_JAR=/path/to/r8.jar
export CORELIB_JAR=/path/to/corelib.jar    # 可选

# 可选：指定签名（不指定则自动生成/使用 ~/.android/debug.keystore）
export KEYSTORE=/path/to/release.keystore
export KEY_ALIAS=your-alias
export KEY_PASS=your-password

bash build.sh
# 产物：dist/MDReader.apk
```

也可以直接使用已配好的脚本路径（按需修改脚本顶部默认值）：

```bash
TOOLS=/root/apkbuild/tools bash build.sh
```

### 验证

```bash
aapt dump badging dist/MDReader.apk
aapt dump xmltree dist/MDReader.apk AndroidManifest.xml   # 确认 android.max_aspect = 4.0
jarsigner -verify dist/MDReader.apk
```

## 📁 项目结构

```
md-reader/
├── AndroidManifest.xml                 # Manifest：权限、文件关联、NoActionBar 主题、max_aspect
├── build.sh                            # 无 Gradle 构建脚本（aapt2 + javac + D8 + jarsigner + 对齐）
├── make_icon.py                        # 用 Pillow 生成 512×512 应用图标
├── res/drawable/ic_launcher.png        # 应用图标
├── src/com/dsh/mdreader/
│   ├── MainActivity.java               # 主界面：首页、阅读页、编辑页、沉浸式适配、文件读写
│   └── MarkdownRenderer.java           # 零依赖 Markdown → HTML 渲染器
├── docs/使用说明.md                     # 面向用户的使用说明
├── dist/MDReader-1.3.apk               # 预构建安装包
├── LICENSE                             # 版权与授权声明
└── README.md
```

## 🧩 技术要点

### 1. 零依赖 Markdown 渲染器（`MarkdownRenderer.java`）

- 逐行状态机解析：YAML front matter、ATX / Setext 标题、围栏代码块、引用、表格、嵌套列表、任务列表、分隔线、段落；
- 行内解析：先保护行内代码，再整体 HTML 转义，最后处理图片、链接、自动链接、粗体、斜体、删除线、高亮；
- 输出 `Result{ html, title, frontMatter, headings, lineCount }`，`headings` 用于目录跳转；
- 链接协议白名单（拦截 `javascript:` 等），相对路径图片自动转为 `file://` 绝对地址。

### 2. WebView 阅读页与原生联动

- `MainActivity` 将 Markdown 渲染为完整 HTML，通过 `loadDataWithBaseURL` 加载到 WebView；
- 顶栏 / 底部胶囊 / 面板全部由**内联 CSS**实现，使用 `backdrop-filter` 毛玻璃；
- 页面按钮通过自定义协议 `mdreader://copy|edit|back|font?size=N` 回调原生（`shouldOverrideUrlLoading` 拦截），无需 JS Bridge；
- 搜索与目录在网页内用原生 JS 完成，无额外依赖。

### 3. Android 全屏与底部安全区（重点）

- 使用 `Theme.DeviceDefault.Light.NoActionBar` 去掉系统黑色 ActionBar；
- `android.max_aspect = 4.0`：解除 `targetSdk < 24` 在现代长屏手机上的 16:9 letterbox 黑边；
- `setDecorFitsSystemWindows(false)`（API 30+，反射）或 `SYSTEM_UI_FLAG_LAYOUT_*`（旧 API）实现 edge-to-edge；
- 状态栏/导航栏透明，关闭导航栏对比度遮罩，深色背景固定使用浅色系统图标；
- 通过 `View$OnApplyWindowInsetsListener` 获取系统栏与 IME insets：
  - 原生首页/编辑页把 insets 作为 padding；
  - WebView 页面将 insets 写入 CSS 变量 `--sat/--sab/--sal/--sar`，顶栏 `padding-top: var(--sat)`，底部胶囊 `bottom: calc(20px + var(--sab))`，键盘弹出时面板同样自动上移。

### 4. 文件读写

- `ACTION_VIEW` 关联：支持 `file://` 与 `content://` URI；
- 通过 `ContentResolver.openOutputStream(uri, "wt")` 优先回写原文件，失败则回退到原路径，仍失败则保存副本到 `Download/DSH-Go/编辑副本/`；
- 最近打开记录保存在 SharedPreferences（最多 20 条）。

## 🔐 权限说明

| 权限 | 用途 |
| --- | --- |
| `READ_EXTERNAL_STORAGE` | 读取本机 `.md` 文件（文件浏览器与外部打开） |
| `WRITE_EXTERNAL_STORAGE` | 编辑后保存回原文件或写入编辑副本 |

不申请网络、定位、相机、通讯录等任何其他权限。所有文件均只在本机处理。

## 📋 版本记录

- **v1.3**（versionCode 4）
  - 修复底部安全区：新增 `android.max_aspect=4.0` 解除 16:9 letterbox，真正全屏铺满并避让手势条 / 键盘
  - 全新黑金高级配色：光感黑背景（暖金光晕 + 冷调微光）+ 香槟金点缀
  - 顶栏、底部胶囊、面板升级毛玻璃质感
- **v1.2**（versionCode 3）
  - 苹果风界面重构；新增毛玻璃、底部悬浮胶囊、阅读设置面板、编辑保存等功能
- **v1.1**（versionCode 2）
  - 新增「复制原文 / 复制修改后」、编辑模式、目录与搜索面板、夜间模式
- **v1.0**（versionCode 1）
  - 首个版本：Markdown 渲染、文件关联、目录、字号、搜索、最近记录、本机文件浏览

## 📄 版权与授权

```
Copyright (c) 2026 YG. All rights reserved.
```

- 个人学习、研究、自用免费；
- **未经作者书面许可，不得用于商业用途**（销售、付费分发、广告变现、商业产品捆绑等）；
- 商业授权请联系 GitHub: [@yzzdiao](https://github.com/yzzdiao)；
- 完整条款见 [LICENSE](LICENSE)。
