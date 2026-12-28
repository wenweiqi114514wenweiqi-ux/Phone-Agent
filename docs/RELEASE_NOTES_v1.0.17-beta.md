# PhoneAgent 1.0.17-beta 说明

> versionCode 101 / versionName 1.0.17-beta  
> 最新更新（2026-12-28）：去掉上下文 40 条条数门禁（改由 token 预算控制）、工具选择参考最近 4 条用户消息、命令输出截断 2000→4000 字符。

## vc101：上下文不再按条数截断

- 去掉 `recentByConversation(…, 40)` 的 40 条消息门禁：历史只由 token 预算（charBudget）决定，SQL 兜底上限放宽到 5000 行，避免短消息/工具流水提前把对话截死
- 工具选择参考最近 4 条用户消息（原 2 条），更不漏上下文里的工具名
- 命令输出写入上下文/库的单条截断 2000 → 4000 字符
- 单测 28 通过 / 2 跳过 / 0 失败

## vc95–vc100：修复与体验（摘要）

- **流式与思考**：终端风流式打印 + 中途深度思考保留，不再流式结束即丢弃
- **应用图标**：纯几何 SVG 转 PNG 的新图标
- **模型配置页重写**：添加模型只需 API Key 与 URL，可拉取模型列表、测试连通性
- **长对话流失与切页重复渲染**：上下文窗口取最新消息、切换 Tab 不重复渲染底部消息
- **全量修复三轮审计的 25 项问题**：执行通道超时/死锁与截断、shell 逐参数单引号转义、下载取消与进度落库、原生 tool_calls 协议与 toolCallId 列、更新包签名比对、API Key Keystore 加密存储、参数 schema 类型校验、Markdown 渲染拆分与记忆化等
- **错误日志降噪**：模型/网络/配置类错误与预览控制台提示记 ENV，不再计入「软件问题」
- **全局界面优化**：气泡收窄、复制按钮、思考档位中文化、二级页去双层标题、设置分组、工具页统计胶囊、提示移至顶部

## vc92：本地模型接入修复

### 明文 HTTP 被系统拦截（本次主修）

现象：接入局域网模型服务（MLC-LLM / Ollama / LM Studio）时报
`CLEARTEXT communication to 192.168.x.x not permitted by network security policy`。

原因：Android 9+ 默认禁止明文 HTTP，而项目此前没有 `networkSecurityConfig`，
Base URL 填 `http://` 一律被 OkHttp 在建立连接前拦下。

修复：

- 新增 `res/xml/network_security_config.xml` 并在 Manifest 挂载，允许明文 HTTP。
- 安全边界改到 App 层 `EndpointGuard`：`http://` 只允许本机 / 私有网段
  （127、10、172.16-31、192.168、169.254、100.64/10、`*.local`、单段主机名），
  指向公网域名或公网 IP 的 `http://` 直接拒绝并提示改用 `https://`。
- 同一个月的路由器 IP、热点网关、Tailscale 地址都能直接连，不需要改代码。

### 本地模型接入体验

- **API Key 可留空**：本地服务不校验 Key 时不再强制填写，也不再发送空的 `Authorization` 头。
- **自动补协议**：Base URL 直接写 `192.168.1.5:9090/v1` 也行，保存时补 `http://`；
  误粘 `/v1/chat/completions` 会自动退回 `/v1`。
- **新增「本地 / 局域网模型」模板**，预填示例地址与 8192 上下文。
- **上下文长度自动带出**：`/models` 返回里的 `max_model_len`（vLLM）、
  `meta.n_ctx_train`（llama.cpp）等字段会被读取，选中模型时自动填进「最大上下文」。
- **上下文过大警告**：本地端点填超过 16384 时红字提醒，避免 Qwen2.5-1.5B 这类
  小模型被 131072 的上下文直接拒绝。
- **错误信息可执行**：CLEARTEXT、连不上、超时、DNS、401/403、404 少写 `/v1`、
  400 超上下文、400 不支持 tools，都翻译成中文排查步骤，不再只抛原始异常。

已知限制：本地极小模型（1.5B 级）工具调用能力弱，Agent 多步任务效果有限，
建议用来验证连通性、纯对话与小文件处理。

## 运行时组件

### Python 运行时（原有）

- 内置离线包，默认自动准备；arm64 + Root/Shizuku + 所有文件访问权限。
- 安装位置 `/data/local/tmp/phoneagent/opt/python`，约 70 MB。

### FFmpeg + ffprobe（创作者特殊组件，默认关闭）

- **不随 APK 分发，不自动下载**；普通用户不需要安装，也不占安装包体积。
- 设置 → 测试性功能 → 测试组件 → 打开「FFmpeg + ffprobe」开关 → 选择 `ffmpeg-arm64.zip` 导入。
- 组件包要求：arm64 静态 `ffmpeg` + `ffprobe`；当前提供的包为 FFmpeg 7.0.2，zip 约 49 MB，解压后约 102 MB。
- 当前包 SHA-256：`e397725482e366cbe9271e90d5427e93c4d599d24ab85e2756ac74310b83ab5e`
- 安装位置 `/data/local/tmp/phoneagent/opt/ffmpeg/current`，同时在 `$ROOT/bin` 建立 `ffmpeg` / `ffprobe` 软链。
- 安装前检查 arm64、执行通道、文件权限与至少 160 MB 空间；组件包解压超过 200 MB 会中止。
- 许可证：GPLv3（包内附 `GPLv3.txt`）；只建议创作者在需要转码、抽帧、剪辑、音频提取时启用。
- Agent 只有在开关打开且自检 READY 时才会收到 FFmpeg 能力提示，避免普通用户被引导下载大包。

### PDF 工具包（内置）

无需下载、无需 Shell，随 APK 提供。新增工具：

- `pdf_info`：页数、是否加密、标题、作者、大小
- `pdf_text`：按页提取文本，可直接返回或写入 txt
- `pdf_merge`：多个 PDF 合并
- `pdf_split`：按页码拆成单页 PDF
- `pdf_to_images`：按页渲染 PNG（默认 2.0 倍，约 144dpi）

### 压缩包工具包（内置）

无需下载、无需 Shell。除原有 `file_zip` / `file_unzip` / `file_zip_list` 外新增：

- `archive_create`：zip / tar / tar.gz / tar.bz2 / 7z
- `archive_extract`：上述格式解压，带路径穿越与 symlink 防护
- `archive_list`：列条目，先看清结构再解压

### 图片工具包（内置）

无需下载、无需 Shell。新增：

- `image_info`：尺寸、格式、大小
- `image_convert`：jpg / png / webp 转格式
- `image_resize`：按宽或高等比缩放
- `image_crop`：裁剪
- `image_compress`：压到指定 KB

## Markdown 表格修复

用户反馈表格里仍会出现 `|`、`---`、`**` 等符号。修复点：

- 表格单元格改为走 inline 渲染：`**加粗**`、反引号代码不再原样显示。
- 识别无首尾竖线的表格（`A | B` 换行 `--- | ---`）。
- 流式输出阶段也按表格规则切块，表格不会再先以 `| --- |` 原文出现、结束后才突然变表格。
- 表格解析支持转义 `\|` 与行内代码里的竖线，避免一列被拆成两列。
- 未闭合的 `**` / 反引号不再把符号本身漏给用户。

新增 `MarkdownTableTest` 4 项与 `ArchiveToolKitTest` 1 项，覆盖上述规则与 zip/tar.gz/7z 往返。

## 验证

- 单测：21 项通过，0 失败，2 项原有跳过。
- 构建：`assembleDebug` 成功。
- APK：约 95 MB（新增 PDFBox-Android、commons-compress 与 xz 依赖）。
- 签名：Android Debug，证书 SHA-256 `e55b1dd03e1b45a6a423114ecca8fc3c514e8fe3990110e2de543facb78182fc`，与 vc90 一致，可覆盖安装。

## 已知限制

- FFmpeg 包只提供 arm64；x86 设备不可用。
- FFmpeg 组件需要 Root 或 Shizuku + 所有文件访问权限；普通用户不启用时完全不参与。
- PDF 文本提取对扫描件无效（没有 OCR 层）；需要 OCR 时先用 `ocr_image`。
- 压缩包工具包不处理加密 ZIP / 分卷压缩包；加密 ZIP 请先用其他工具解密。
