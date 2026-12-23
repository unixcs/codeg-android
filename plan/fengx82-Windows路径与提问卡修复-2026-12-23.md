# fengx.82 规划：Windows 服务器路径三连 bug + 提问卡全屏空白

日期：2026-12-23　分支：feat/agent-order-density　目标版本：v1.0.1-fengx.82（versionCode 131）

## 主人报的三个 bug（2026-12-23 截图）

1. **会话 → 右上角文件 → 浏览其他目录/子目录的 Markdown** → 全屏预览报
   「无法读取文件 / 所选文件夹不在这个工作区内」（路径 `D:\mnt\Projects\929\50-基建\个体户税务\…md`）。
2. **会话提问弹窗卡片**（pi select 全屏卡）正文只有一句问题，中间大片空白，选项钉在屏幕底。
3. **本会话产物的 Markdown**（`D:\mnt\Projects\929\ROUTE.md`）点击 → 提示「Path must be relative」。

## 根因（三连同源）

feng-1 是 Windows 服务器：目录列表/产物路径全部是 `\` 分隔 + `D:` 盘符前缀；
客户端所有路径判断按 POSIX `/` 与 `/`-绝对 写死：

- `resolveWorkspaceOpenTarget`（OpenWith.kt）：
  `candidate.startsWith("$root/")` 永不命中 → 落到「相对路径」分支，把
  **整串 Windows 绝对路径当 relative 发给服务器** → 服务器拒绝「Path must be relative」（bug 3）。
- `relPathOrNull` / `outsideRootRead`（FolderFilesView.kt）：
  同样的 `$root/` 前缀判断失败；`outsideRootRead` 还要求 `parent.startsWith("/")`
  （`D:\…` 不满足）→ 重根也无路 → 「所选文件夹不在这个工作区内」（bug 1）。
- `PermissionFullscreenDialog`（PermissionRequestCard.kt）：正文列 `Modifier.weight(1f)`
  默认 fill=true，一句问题撑满整屏，选项被顶到屏底（bug 2）。

## 修复设计

### A. 共享路径助手（OpenWith.kt，bug 1+3 核心）

```kotlin
/** 统一路径分隔符视图：Windows 服务器返回 `\` 路径，比较与取段前先归一成 `/`。 */
internal fun unifiedPath(path: String): String = path.replace('\\', '/')

/** 路径最后一段，`/` 与 `\` 都认（Windows 绝对路径没有 `/`，substringAfterLast('/') 会返回整串）。 */
internal fun lastPathSegment(path: String): String =
    path.substringAfterLast('/').substringAfterLast('\\')
```

`resolveWorkspaceOpenTarget` 重写：

1. `candidate`/`root` 先 `unifiedPath` 归一再做前缀判断（混合分隔符也命中）。
2. 命中工作区前缀 → relative = 归一后的剩余部分（**回传服务器的相对路径统一 `/`**：
   服务器穿越校验按 `/` 切分，Rust 在 Windows join 时两种分隔符都接受）；
   `rootPath` 保持服务器原样（`\` 形态，服务器自己报出来的）。
3. 新增 Windows 盘符绝对路径分支：`D:\…` 不在工作区内时重根到父目录，
   与 POSIX 分支对称；`D:/file.md` 这种盘根文件父目录取 `D:/`。
4. `isSafeRelativePath` 补拒 `.` 段（服务器本来就拒，客户端提前拦）。

`WorkspaceOpenTargetTest` 补 Windows 用例（嵌套/外部重根/盘根/穿越）。

### B. FolderFilesView（bug 1）

- `relPathOrNull`：归一后比较，命中回传 `/` 分隔 relative。
- `outsideRootRead`：归一后切父/名；绝对判定放宽为
  `parent.startsWith("/") || parent[1] == ':'`；盘根补 `/`。
- FilePreview 内 5 处 `absPath.substringAfterLast('/')` 文件名提取（媒体判定、
  open-with、分享、HTML 标题）→ `lastPathSegment(absPath)`。

### C. SessionDetailViewModel（bug 3 周边）

`openPathExternally` / `shareDocPreviewFile` / `openDocPreviewExternally` /
`openDocPreviewInBrowser` 四处 `path.substringAfterLast('/')` → `lastPathSegment(path)`
（Windows 产物路径原来会把整串路径当文件名/MIME 判定输入）。

### D. QuickSaveSheet（同款隐患，一次修掉）

`relPathOrNull` 与 FolderFilesView 版本同病，同步归一修复。

### E. 提问卡全屏空白（bug 2）

`PermissionFullscreenDialog` 正文列 `.weight(1f)` → `.weight(1f, fill = false)`：
内容短时列体收缩到内容高、选项紧随正文；内容长时仍占满剩余空间、选项钉底。
与 AskBottomSheet 已有的 fill=false 注释同款范式。

## 明确不做

- 目录导航/面包屑（FolderFilesView 321/326/327/882/937）：这些是客户端自建的
  `/` 分隔相对路径，浏览本来就好使，不动。
- 服务器端不动（feng-1 原生 server 对两种分隔符都能 join，本次纯客户端修）。
- LocalReportServer 不动（fengx.81 刚收口，输入的 rel 本来就归一）。

## 测试计划

- `WorkspaceOpenTargetTest`：Windows 嵌套产物保根、外部重根（含盘根）、
  混合分隔符、`\`/`..` 穿越拒绝；`lastPathSegment` 断言。
- 全量 `pnpm test` 由 CI Verify 承担（本机无 Java 环境，静态审查 + CI 是闸门）。

## 发版流程（固定流水线）

规划文档 → 两轮子代理对抗审查（P0/P1 修到过）→ bump versionCode 131 /
versionName 1.0.1-fengx.82 → CHANGELOG 顶部纯 tag 段 → 中文 commit →
push fork → Verify 绿 → tag `v1.0.1-fengx.82` → Release 双 APK 下到
`apk/fengx82/` + sha256 校验 → 中文汇报。

## 拍板结论

主人原话「把这第三个问题补充上，一并帮我修复」——三个 bug 一批全修，fengx.82 发版。
