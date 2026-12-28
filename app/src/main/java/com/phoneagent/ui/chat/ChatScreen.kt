package com.phoneagent.ui.chat

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.togetherWith
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.Slider
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.blur
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewmodel.compose.viewModel
import com.phoneagent.data.MessageEntity
import com.phoneagent.data.SettingsRepository
import com.phoneagent.data.WorkspaceRepository
import com.phoneagent.di.AppContainer
import com.phoneagent.llm.AgentThought
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.Dispatchers
import androidx.compose.material3.IconButton
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.runtime.produceState
import androidx.compose.runtime.withFrameNanos
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.foundation.Image
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.draw.clip
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem

/** 待发送附件：与入库结构一致（name/mime/size/path）。 */
private typealias AttachmentUi = com.phoneagent.data.AttachmentMeta

/** 底部面板类型。 */
private enum class SheetKind { WORKSPACE, MODELS, MODEL, TOOLS, CONTEXT, ATTACH }

/**
 * 聊天页（原生 Material3）：
 * 消息列表 + 底部快捷 chips + 输入行 + 底部弹出面板 + 对话框。
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun ChatScreen(
    modifier: Modifier = Modifier,
    container: AppContainer,
    conversationId: String,
) {
    val viewModel: ChatViewModel = viewModel(
        key = "chat_$conversationId",
        factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T =
                ChatViewModel(container, conversationId) as T
        },
    )
    val state by viewModel.state.collectAsState()

    val listState = rememberSaveable(saver = LazyListState.Saver) { LazyListState() }
    // 输入框内容走 ViewModel：切会话/旋转/切页都不会丢
    val input = state.draft
    fun setInput(v: String) = viewModel.updateDraft(v)
    var sheet by remember { mutableStateOf<SheetKind?>(null) }
    var showNewWs by remember { mutableStateOf(false) }
    var showManageWs by remember { mutableStateOf(false) }
    var editWs by remember { mutableStateOf<WorkspaceRepository.Workspace?>(null) }

    // ---- 附件（拍照 / 相册 / 文件，最多 3 个） ----
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val scope = rememberCoroutineScope()
    var attachments by remember { mutableStateOf<List<AttachmentUi>>(emptyList()) }
    var attachHint by remember { mutableStateOf<String?>(null) }
    var cameraFile by remember { mutableStateOf<java.io.File?>(null) }

    fun addAttachment(item: AttachmentUi) {
        if (attachments.size >= 3) {
            attachHint = "最多添加 3 个附件"
            return
        }
        attachments = attachments + item
        attachHint = null
    }

    fun importUri(uri: android.net.Uri) {
        scope.launch {
            val item = withContext(Dispatchers.IO) {
                runCatching {
                    val name = queryDisplayName(ctx, uri) ?: "file_${System.currentTimeMillis()}"
                    // 落到当前会话目录（或用户显式绑定的共享工作区），不再塞进 filesDir。
                    val target = viewModel.attachmentTarget(name)
                    ctx.contentResolver.openInputStream(uri)?.use { ins ->
                        target.outputStream().use { outs -> ins.copyTo(outs) }
                    }
                    AttachmentUi(
                        name = target.name,
                        path = target.absolutePath,
                        mime = ctx.contentResolver.getType(uri) ?: guessMime(target.name),
                        size = target.length(),
                    )
                }.getOrNull()
            }
            if (item == null) attachHint = "读取文件失败，换一个试试" else addAttachment(item)
        }
    }

    val cameraLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.TakePicture()
    ) { ok ->
        val f = cameraFile
        if (ok && f != null && f.exists()) {
            scope.launch {
                val saved = withContext(Dispatchers.IO) {
                    runCatching {
                        val target = viewModel.attachmentTarget(f.name)
                        f.copyTo(target, overwrite = true)
                        f.delete()
                        AttachmentUi(
                            name = target.name,
                            path = target.absolutePath,
                            mime = "image/jpeg",
                            size = target.length(),
                        )
                    }.getOrNull() ?: AttachmentUi(
                        name = f.name,
                        path = f.absolutePath,
                        mime = "image/jpeg",
                        size = f.length(),
                    )
                }
                addAttachment(saved)
            }
        }
    }
    val galleryLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.GetContent()
    ) { uri -> uri?.let { importUri(it) } }
    val fileLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri -> uri?.let { importUri(it) } }

    fun takePhoto() {
        val dir = java.io.File(ctx.cacheDir, "attachments").apply { mkdirs() }
        val f = java.io.File(dir, "IMG_${System.currentTimeMillis()}.jpg")
        cameraFile = f
        val uri = androidx.core.content.FileProvider.getUriForFile(
            ctx, "${ctx.packageName}.fileprovider", f
        )
        cameraLauncher.launch(uri)
    }

    // 只在自己贴底时跟随；用户真实上滑后停止跟随。
    var followTail by rememberSaveable { mutableStateOf(true) }
    // 区分“用户滚的”和“程序滚的”：程序滚到底不能反过来改用户状态。
    var programmaticScroll by remember { mutableStateOf(false) }
    // “回答已完成”小按钮：只有正常完成且用户不在底部时才显示。
    var showFinishedButton by remember { mutableStateOf(false) }
    var lastSeenCompletionAt by remember { mutableStateOf(0L) }

    LaunchedEffect(listState) {
        // 程序滚动真正停稳后才清标志：避免 scrollToItem 返回后仍在 settling 时
        // 被用户滚动判定误当成"用户上滑"而关掉跟随（#27）。
        snapshotFlow { listState.isScrollInProgress }.collect { scrolling ->
            if (!scrolling) programmaticScroll = false
        }
    }

    LaunchedEffect(listState) {
        // 只在“用户自己滚动”的开始/结束改跟随状态。
        // 内容变长也会让 canScrollForward 变化，不能拿它直接判断“用户离开了底部”。
        var userScrollActive = false
        snapshotFlow {
            listState.isScrollInProgress to listState.canScrollBackward
        }.collect { (scrolling, canBackward) ->
            if (scrolling) {
                if (!programmaticScroll) {
                    userScrollActive = true
                    // 已经在底部、且上方还有内容，手指一滑就先停跟随。
                    if (canBackward) followTail = false
                }
            } else if (userScrollActive) {
                userScrollActive = false
                if (!programmaticScroll) {
                    // 滚动结束再看落点：到最底才恢复跟随。
                    followTail = !listState.canScrollForward
                    if (followTail) showFinishedButton = false
                }
            }
        }
    }

    // 本轮正常完成：如果用户不在底部，弹“回答已完成”；在底部就继续跟随。
    LaunchedEffect(state.roundCompletedAt, followTail) {
        if (state.roundCompletedAt > lastSeenCompletionAt) {
            lastSeenCompletionAt = state.roundCompletedAt
            if (!followTail) showFinishedButton = true
        }
        if (followTail) showFinishedButton = false
    }

    val mdRadius = container.settings.markdownRadius

    // 消息操作：重新输入 / 重新思考，都要先确认（会截断这段之后的消息）
    var confirmEdit by remember { mutableStateOf<MessageEntity?>(null) }
    var confirmRegen by remember { mutableStateOf<MessageEntity?>(null) }

    Column(modifier = modifier.fillMaxSize()) {
        val groups = groupMessages(state.messages)
        val lastLen = state.messages.lastOrNull()?.content?.length ?: 0
        val latestThought = state.thoughts.lastOrNull()
        val showToolStatus = state.sending && state.streamingText.isNotEmpty() &&
            latestThought != null &&
            latestThought.type in setOf("tool_call", "tool_call_delta", "progress", "command")
        val liveItemCount = if (state.sending) 1 else 0

        // 贴底跟随：只有用户还在底部时才滚到最新；用户上滑后绝不再拽回去。
        val itemCount = groups.size + liveItemCount
        val thoughtLen = state.thoughts.sumOf { it.content.length } + state.streamingText.length
        LaunchedEffect(itemCount, lastLen / 40, thoughtLen / 32) {
            if (!followTail || itemCount == 0) return@LaunchedEffect
            programmaticScroll = true
            listState.scrollToItem(itemCount - 1, Int.MAX_VALUE)
        }

        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            if (groups.isEmpty() && !state.sending) {
                item { GreetingCarousel(onPick = { setInput(it) }) }
            }
            items(groups, key = { it.key }) { group ->
                GroupRow(
                    group = group,
                    mdRadius = mdRadius,
                    stats = state.answerStats,
                    shouldAnimate = { viewModel.shouldAnimate(it) },
                    onEditUser = { confirmEdit = it },
                    onRegenerate = { confirmRegen = it },
                )
            }
            if (state.sending) {
                val statusText = when {
                    state.streamingText.isNotEmpty() && !showToolStatus -> null
                    latestThought?.type == "progress" -> latestThought.content
                    latestThought != null && latestThought.type in setOf("tool_call", "tool_call_delta", "command") ->
                        "使用了 ${latestThought.toolName ?: latestThought.content.take(20)} · 执行中"
                    else -> "思考中…"
                }
                item {
                    StreamingTerminal(
                        reasoning = state.streamingReasoning,
                        text = state.streamingText,
                        showReasoning = container.settings.showReasoning,
                        statusText = statusText,
                        progressPercent = state.thoughts.lastOrNull { it.type == "progress" }?.percent,
                    )
                }
            }
        }

        androidx.compose.animation.AnimatedVisibility(
            visible = showFinishedButton,
            enter = fadeIn() + slideInVertically { it / 3 },
            exit = fadeOut() + slideOutVertically { it / 3 },
            modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 10.dp),
        ) {
            Surface(
                onClick = {
                    showFinishedButton = false
                    followTail = true
                    scope.launch {
                        programmaticScroll = true
                        listState.scrollToItem(maxOf(0, itemCount - 1), Int.MAX_VALUE)
                    }
                },
                shape = RoundedCornerShape(50),
                color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.9f),
            ) {
                Text(
                    text = "回答已完成 ↓",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                )
            }
        }
        }

        // 错误提示条
        if (state.error != null) {
            Card(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "错误：${state.error}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onErrorContainer,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(onClick = { viewModel.retry() }) { Text("重试") }
                    TextButton(onClick = { viewModel.clearError() }) { Text("关闭") }
                }
            }
        }

        // AI 提问选项区
        val pendingQuestion = state.pendingQuestion
        if (pendingQuestion != null) {
            Card(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.secondaryContainer,
                ),
            ) {
                Column(modifier = Modifier.padding(12.dp)) {
                    Text(pendingQuestion, style = MaterialTheme.typography.bodyMedium)
                    if (state.pendingOptions.isNotEmpty()) {
                        FlowRow(
                            modifier = Modifier.padding(top = 8.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            state.pendingOptions.forEach { opt ->
                                Button(onClick = { viewModel.respondQuestion(opt) }) { Text(opt) }
                            }
                        }
                    }
                }
            }
        }

        // 底部输入坞：快捷设置、附件、输入框和发送键收在同一块面板里，
        // 和页面的背景色分开层次，不再是一行行散落在背景上。
        Surface(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp),
            color = MaterialTheme.colorScheme.surface,
            contentColor = MaterialTheme.colorScheme.onSurface,
            shape = RoundedCornerShape(
                topStart = 22.dp,
                topEnd = 22.dp,
                bottomStart = 18.dp,
                bottomEnd = 18.dp,
            ),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            tonalElevation = 0.dp,
        ) {
        Column {
        // 快捷 chips 行
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 10.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            FilterChip(
                selected = state.workspacePath != null,
                onClick = { sheet = SheetKind.WORKSPACE },
                label = { Text(if (state.workspacePath != null) "工作区" else "自由模式") },
            )
            AssistChip(
                onClick = { sheet = SheetKind.MODELS },
                label = { Text("模型 · ${state.activeModelName?.take(10) ?: "未配置"}") },
            )
            FilterChip(
                selected = state.deepThinking,
                onClick = { sheet = SheetKind.MODEL },
                label = {
                    Text(
                        if (state.deepThinking) "思考 · ${thinkingLabel(state.thinkingLevel)} · ${fmtCtx(state.contextLength)}"
                        else "思考与上下文"
                    )
                },
            )
            AssistChip(onClick = { sheet = SheetKind.TOOLS }, label = { Text("工具") })
            AssistChip(onClick = { sheet = SheetKind.CONTEXT }, label = { Text("上下文") })
        }

        // 待发送附件：仅文件名 + 类型 + 大小 + 右上角叉，无预览
        if (attachments.isNotEmpty() || attachHint != null) {
            Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp)) {
                androidx.compose.foundation.layout.FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    attachments.forEach { a ->
                        AttachmentChip(a) {
                            attachments = attachments.filterNot { it.path == a.path }
                        }
                    }
                }
                if (attachHint != null) {
                    Text(
                        text = attachHint!!,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.padding(top = 2.dp),
                    )
                }
            }
        }

        if (state.queued) {
            Text(
                text = "已排队 · 当前回答结束后自动发送",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.60f),
                modifier = Modifier.padding(start = 20.dp, bottom = 2.dp),
            )
        }

        // 输入行
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp),
            verticalAlignment = Alignment.Bottom,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            IconButton(onClick = { sheet = SheetKind.ATTACH }) {
                Icon(Icons.Filled.Add, contentDescription = "添加附件")
            }
            OutlinedTextField(
                value = input,
                onValueChange = { setInput(it) },
                modifier = Modifier.weight(1f),
                placeholder = {
                    Text(if (pendingQuestion != null) "回复 AI 的问题…" else "说点什么，或让我操作手机…")
                },
                // 打字时最多长到 6 行，超出内部滚动；回车即发送（和 ChatGPT 一致）
                maxLines = 6,
                shape = RoundedCornerShape(18.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedContainerColor = MaterialTheme.colorScheme.background,
                    unfocusedContainerColor = MaterialTheme.colorScheme.background,
                    disabledContainerColor = MaterialTheme.colorScheme.background,
                    focusedTextColor = MaterialTheme.colorScheme.onBackground,
                    unfocusedTextColor = MaterialTheme.colorScheme.onBackground,
                    focusedPlaceholderColor = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.52f),
                    unfocusedPlaceholderColor = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.52f),
                    focusedBorderColor = MaterialTheme.colorScheme.primary,
                    unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant,
                    cursorColor = MaterialTheme.colorScheme.primary,
                ),
                keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(
                    imeAction = androidx.compose.ui.text.input.ImeAction.Send,
                ),
                keyboardActions = androidx.compose.foundation.text.KeyboardActions(
                    onSend = {
                        if (state.sending) {
                            // 生成中回车 → 排队，不打断当前回答
                            if (input.isNotBlank() || attachments.isNotEmpty()) {
                                viewModel.send(input, attachments)
                                setInput("")
                                attachments = emptyList()
                                attachHint = null
                            }
                        } else if (pendingQuestion != null) {
                            viewModel.respondQuestion(input)
                            setInput("")
                        } else if (input.isNotBlank() || attachments.isNotEmpty()) {
                            viewModel.send(input, attachments)
                            setInput("")
                            attachments = emptyList()
                            attachHint = null
                        }
                    }
                ),
            )
            if (state.sending) {
                // 生成中：同一个位置变成"停止"，输入框仍然可以继续打字
                FilledIconButton(
                    onClick = { viewModel.stop() },
                    colors = androidx.compose.material3.IconButtonDefaults.filledIconButtonColors(
                        containerColor = MaterialTheme.colorScheme.errorContainer,
                        contentColor = MaterialTheme.colorScheme.onErrorContainer,
                    ),
                ) {
                    Box(
                        modifier = Modifier
                            .size(11.dp)
                            .background(
                                MaterialTheme.colorScheme.onErrorContainer,
                                androidx.compose.foundation.shape.RoundedCornerShape(2.dp),
                            ),
                    )
                }
            } else {
                FilledIconButton(
                    onClick = {
                        if (pendingQuestion != null) {
                            viewModel.respondQuestion(input)
                            setInput("")
                        } else {
                            viewModel.send(input, attachments)
                            setInput("")
                            attachments = emptyList()
                            attachHint = null
                        }
                    },
                    enabled = input.isNotBlank() || attachments.isNotEmpty(),
                    colors = androidx.compose.material3.IconButtonDefaults.filledIconButtonColors(
                        containerColor = MaterialTheme.colorScheme.primaryContainer,
                        contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                        disabledContainerColor = MaterialTheme.colorScheme.surfaceVariant,
                        disabledContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                    ),
                ) {
                    Icon(Icons.AutoMirrored.Filled.Send, contentDescription = "发送")
                }
            }
        }
        }
        }
    }

    // 重新输入 / 重新思考都要先确认：它们会截断这段之后的对话
    confirmEdit?.let { msg ->
        AlertDialog(
            onDismissRequest = { confirmEdit = null },
            title = { Text("重新输入这条消息？") },
            text = { Text("这条消息之后的对话会被删除，原文会回到输入框，改完再发。") },
            confirmButton = {
                TextButton(onClick = {
                    confirmEdit = null
                    viewModel.editUserMessage(msg.id)
                }) { Text("继续") }
            },
            dismissButton = {
                TextButton(onClick = { confirmEdit = null }) { Text("取消") }
            },
        )
    }
    confirmRegen?.let { msg ->
        AlertDialog(
            onDismissRequest = { confirmRegen = null },
            title = { Text("重新思考这条回答？") },
            text = { Text("这条回答之后的对话会被删除，然后重新生成一次。") },
            confirmButton = {
                TextButton(onClick = {
                    confirmRegen = null
                    viewModel.regenerate(msg.id)
                }) { Text("重新生成") }
            },
            dismissButton = {
                TextButton(onClick = { confirmRegen = null }) { Text("取消") }
            },
        )
    }

    // 底部弹出面板
    val currentSheet = sheet
    if (currentSheet != null) {
        ModalBottomSheet(onDismissRequest = { sheet = null }) {
            Column(modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp)) {
                when (currentSheet) {
                    SheetKind.WORKSPACE -> WorkspaceSheet(
                        path = state.workspacePath,
                        readonly = state.workspaceReadonly,
                        conversationPath = state.conversationWorkspacePath,
                        workspaceList = state.workspaceList,
                        onSelectConversation = { sheet = null; viewModel.useConversationWorkspace() },
                        onSelect = { name, ro -> sheet = null; viewModel.selectWorkspace(name, ro) },
                        onClear = { sheet = null; viewModel.clearWorkspace() },
                        onNew = { showNewWs = true },
                        onManage = { showManageWs = true },
                    )
                    SheetKind.ATTACH -> AttachSheet(
                        onCamera = { sheet = null; takePhoto() },
                        onGallery = { sheet = null; galleryLauncher.launch("image/*") },
                        onFile = { sheet = null; fileLauncher.launch(arrayOf("*/*")) },
                    )
                    SheetKind.MODELS -> ModelPickerSheet(
                        models = state.models,
                        activeId = state.activeModelId,
                        activeName = state.activeModelName,
                        onSelect = { id ->
                            viewModel.selectModel(id)
                            sheet = null
                        },
                        onManage = { sheet = null },
                    )
                    SheetKind.MODEL -> ModelSheet(
                        deepThinking = state.deepThinking,
                        thinkingLevel = state.thinkingLevel,
                        contextLength = state.contextLength,
                        maxContext = state.activeMaxContext,
                        onToggle = viewModel::setDeepThinking,
                        onLevel = viewModel::setThinkingLevel,
                        onContext = viewModel::setContextLength,
                    )
                    SheetKind.TOOLS -> ToolsSheet()
                    SheetKind.CONTEXT -> ContextSheet(usage = state.usage)
                }
                Spacer(Modifier.height(24.dp))
            }
        }
    }

    // 高危操作确认
    val pending = state.pendingCommand
    if (pending != null) {
        AlertDialog(
            onDismissRequest = { viewModel.respondConfirm(false) },
            title = { Text("高危操作确认") },
            text = {
                Column {
                    Text("工具：${pending.tool.name}")
                    Text("风险：${if (state.pendingRisk?.name == "HIGH") "高（需确认）" else "低"}")
                    pending.tool.commandTemplate?.let { tpl ->
                        Text(
                            text = tpl,
                            style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier
                                .padding(top = 8.dp)
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(8.dp))
                                .background(MaterialTheme.colorScheme.surfaceVariant)
                                .padding(8.dp),
                        )
                    }
                }
            },
            confirmButton = { TextButton(onClick = { viewModel.respondConfirm(true) }) { Text("允许") } },
            dismissButton = { TextButton(onClick = { viewModel.respondConfirm(false) }) { Text("拒绝") } },
        )
    }

    if (showNewWs) {
        NewWorkspaceDialog(
            existingNames = state.workspaceList.map { it.name },
            onConfirm = { name, path, ro -> showNewWs = false; viewModel.saveWorkspace(name, path, ro) },
            onDismiss = { showNewWs = false },
        )
    }
    if (showManageWs) {
        ManageWorkspaceDialog(
            workspaceList = state.workspaceList,
            currentPath = state.workspacePath,
            onSelect = { name, ro -> showManageWs = false; viewModel.selectWorkspace(name, ro) },
            onEdit = { ws -> showManageWs = false; editWs = ws },
            onDelete = viewModel::deleteWorkspace,
            onNew = { showManageWs = false; showNewWs = true },
            onDismiss = { showManageWs = false },
        )
    }
    editWs?.let { ws ->
        EditWorkspaceDialog(
            current = ws,
            existingNames = state.workspaceList.map { it.name }.filter { it != ws.name },
            onConfirm = { name, path, ro ->
                editWs = null
                viewModel.updateWorkspace(ws.name, name, path, ro)
            },
            onDismiss = { editWs = null },
        )
    }
}

// ================= 消息渲染 =================

private data class GroupRow(
    val key: String,
    val user: MessageEntity?,
    val steps: List<MessageEntity>,
    val answer: MessageEntity?,
    /** 助手提交的交付物消息：单独成块，不会被后续回答覆盖 */
    val cards: List<MessageEntity> = emptyList(),
)

/** 按回合分组：用户提问 / 工具步骤 / 最终回答。 */
private fun groupMessages(messages: List<MessageEntity>): List<GroupRow> {
    val result = mutableListOf<GroupRow>()
    var user: MessageEntity? = null
    val steps = mutableListOf<MessageEntity>()
    val cards = mutableListOf<MessageEntity>()
    var answer: MessageEntity? = null

    fun flush() {
        if (user != null || steps.isNotEmpty() || answer != null || cards.isNotEmpty()) {
            val key = user?.id ?: cards.firstOrNull()?.id ?: steps.firstOrNull()?.id
                ?: answer?.id ?: "g${result.size}"
            result += GroupRow(key, user, steps.toList(), answer, cards.toList())
        }
        user = null
        steps.clear()
        cards.clear()
        answer = null
    }

    messages.forEach { msg ->
        val isStep = msg.role == "assistant" &&
            ((msg.command != null && msg.status != null) || msg.content.startsWith("步骤"))
        val isCard = msg.role == "assistant" && !isStep &&
            com.phoneagent.data.AttachmentCodec.decode(msg.attachments).any { it.submitted }
        when {
            msg.role == "user" -> {
                flush()
                user = msg
            }
            msg.role == "system" -> {
                flush()
                result += GroupRow(msg.id, null, emptyList(), msg)
            }
            isStep -> steps += msg
            isCard -> cards += msg
            else -> answer = msg
        }
    }
    flush()
    return result
}

@Composable
private fun GroupRow(
    group: GroupRow,
    mdRadius: Int,
    stats: Map<String, AnswerStats>,
    shouldAnimate: (String) -> Boolean,
    onEditUser: (MessageEntity) -> Unit = {},
    onRegenerate: (MessageEntity) -> Unit = {},
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        group.user?.let { UserBubble(it, onEdit = { onEditUser(it) }) }
        if (group.steps.isNotEmpty()) StepsCollapsed(group.steps)
        group.cards.forEach { card ->
            if (card.content.isBlank() || card.content.startsWith("已把 ")) {
                Spacer(Modifier.size(if (group.steps.isNotEmpty()) 14.dp else 6.dp))
                SubmissionCards(
                    com.phoneagent.data.AttachmentCodec.decode(card.attachments).filter { it.submitted }
                )
            } else {
                AssistantBubble(card, mdRadius, stats[card.id], shouldAnimate(card.id))
            }
        }
        // 卡片块与正文之间：正常段落间隙，别贴在一起
        if (group.cards.isNotEmpty() && group.answer != null) {
            Spacer(Modifier.size(14.dp))
        }
        group.answer?.let {
            if (it.role == "system") {
                SystemLine(it.content)
            } else {
                AssistantBubble(
                    it, mdRadius, stats[it.id], shouldAnimate(it.id),
                    onRegenerate = { onRegenerate(it) },
                )
            }
        }
    }
}

/** 旧版本把附件清单拼进了正文；渲染时裁掉，只留用户原话。 */
private val legacyAttachmentBlock = Regex("\\n\\n\\[用户附件\\] 共 (\\d+) 个[\\s\\S]*")

@Composable
private fun UserBubble(msg: MessageEntity, onEdit: () -> Unit = {}) {
    val atts = remember(msg.attachments) {
        com.phoneagent.data.AttachmentCodec.decode(msg.attachments)
    }
    val legacyMatch = remember(msg.content) { legacyAttachmentBlock.find(msg.content) }
    val text = remember(msg.content, legacyMatch) {
        if (legacyMatch != null) msg.content.substring(0, legacyMatch.range.first) else msg.content
    }
    val legacyCount = remember(legacyMatch) { legacyMatch?.groupValues?.getOrNull(1)?.toIntOrNull() }
    Column(modifier = Modifier.fillMaxWidth()) {
    BoxWithConstraints(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterEnd) {
        val maxBubble = maxWidth * 0.86f
        Surface(
            color = MaterialTheme.colorScheme.surface,
            contentColor = MaterialTheme.colorScheme.onSurface,
            shape = bubbleShape(tailAtEnd = true),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            // 短消息按内容收窄，长消息最多占 86% 宽，不再每条都拉成整行输入框
            modifier = Modifier.widthIn(max = maxBubble),
        ) {
            Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)) {
                if (text.isNotBlank()) {
                    Text(
                        text = text,
                        style = MaterialTheme.typography.bodyLarge,
                        modifier = Modifier.padding(horizontal = 2.dp),
                    )
                }
                if (atts.isNotEmpty()) {
                    if (text.isNotBlank()) Spacer(Modifier.height(8.dp))
                    AttachmentPreviewList(atts)
                } else if (legacyCount != null && legacyCount > 0) {
                    if (text.isNotBlank()) Spacer(Modifier.height(6.dp))
                    Text(
                        text = "📎 ${legacyCount} 个附件（旧消息，不再显示预览）",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.outline,
                    )
                }
            }
        }
    }
    // 用户消息下方：复制 + 重新输入（低亮小图标，不打扰正文）
    Row(
        modifier = Modifier.fillMaxWidth().padding(top = 2.dp),
        horizontalArrangement = Arrangement.End,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val ctx = androidx.compose.ui.platform.LocalContext.current
        MessageAction(text = "复制") {
            val cm = ctx.getSystemService(android.content.Context.CLIPBOARD_SERVICE)
                as android.content.ClipboardManager
            cm.setPrimaryClip(android.content.ClipData.newPlainText("message", text))
            android.widget.Toast.makeText(ctx, "已复制", android.widget.Toast.LENGTH_SHORT).show()
        }
        Spacer(Modifier.width(10.dp))
        IconButton(
            onClick = onEdit,
            modifier = Modifier.size(28.dp),
        ) {
            Icon(
                Icons.Filled.Edit,
                contentDescription = "重新输入",
                tint = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.60f),
                modifier = Modifier.size(15.dp),
            )
        }
    }
    }
}

/** 消息下方的一枚小操作（文字形态，低亮）。 */
@Composable
private fun MessageAction(text: String, onClick: () -> Unit) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.60f),
        modifier = Modifier
            .clickable { onClick() }
            .padding(horizontal = 4.dp, vertical = 2.dp),
    )
}

/** 附件一眼可见：图片给缩略图，其它给文件卡（名称 + 类型 + 大小），不再显示路径。 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AttachmentPreviewList(list: List<com.phoneagent.data.AttachmentMeta>) {
    val images = list.filter { it.isImage }
    val files = list.filterNot { it.isImage }
    Column {
        if (images.isNotEmpty()) {
            androidx.compose.foundation.layout.FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                images.forEach { AttachmentThumb(it) }
            }
        }
        files.forEachIndexed { index, f ->
            if (index > 0 || images.isNotEmpty()) Spacer(Modifier.height(6.dp))
            AttachmentFileCard(f)
        }
    }
}

@Composable
private fun AttachmentThumb(item: com.phoneagent.data.AttachmentMeta) {
    val bitmap by produceState<android.graphics.Bitmap?>(null, item.path) {
        value = withContext(Dispatchers.IO) {
            runCatching {
                val bounds = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
                android.graphics.BitmapFactory.decodeFile(item.path, bounds)
                var sample = 1
                while (bounds.outWidth / sample > 320 || bounds.outHeight / sample > 320) sample *= 2
                android.graphics.BitmapFactory.decodeFile(
                    item.path,
                    android.graphics.BitmapFactory.Options().apply { inSampleSize = sample },
                )
            }.getOrNull()
        }
    }
    val shape = RoundedCornerShape(10.dp)
    Box(
        modifier = Modifier
            .size(92.dp)
            .clip(shape)
            .background(MaterialTheme.colorScheme.surfaceVariant),
        contentAlignment = Alignment.Center,
    ) {
        val bmp = bitmap
        if (bmp != null) {
            Image(
                bitmap = bmp.asImageBitmap(),
                contentDescription = item.name,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize().clip(shape),
            )
        } else {
            Text("图片", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.outline)
        }
    }
}

@Composable
private fun AttachmentFileCard(item: com.phoneagent.data.AttachmentMeta) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .padding(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(34.dp)
                .clip(RoundedCornerShape(8.dp))
                .background(MaterialTheme.colorScheme.primaryContainer),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = extLabel(item.name),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onPrimaryContainer,
                fontWeight = FontWeight.SemiBold,
            )
        }
        Spacer(Modifier.width(8.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = item.name,
                style = MaterialTheme.typography.labelMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = typeLabel(item.mime, item.name) + " · " + sizeLabel(item.size),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.outline,
            )
        }
    }
}

private fun extLabel(name: String): String {
    val ext = name.substringAfterLast('.', "").uppercase()
    return ext.ifBlank { "FILE" }.take(4)
}

@Composable
private fun SystemLine(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.55f),
        modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
    )
}

/** 工具步骤：一张独立的过程卡，默认折叠，点击展开明细。 */
@Composable
private fun StepsCollapsed(steps: List<MessageEntity>) {
    var expanded by remember { mutableStateOf(false) }
    val failed = steps.count { it.status == "error" || it.status == "refused" || it.status == "skipped" }

    Surface(
        color = MaterialTheme.colorScheme.surface,
        contentColor = MaterialTheme.colorScheme.onSurface,
        shape = MaterialTheme.shapes.large,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
    ) {
        Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { expanded = !expanded },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier = Modifier
                        .size(7.dp)
                        .background(
                            if (failed > 0) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                            RoundedCornerShape(50),
                        ),
                )
                Text(
                    text = "执行记录 · ${steps.size} 步",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.padding(start = 8.dp),
                )
                if (failed > 0) {
                    Text(
                        text = " · $failed 失败",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
                Spacer(Modifier.weight(1f))
                Text(
                    text = if (expanded) "收起" else "展开",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    text = if (expanded) "▴" else "▾",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(start = 4.dp),
                )
            }

            AnimatedVisibility(
                visible = expanded,
                enter = expandVertically(animationSpec = tween(260)) + fadeIn(animationSpec = tween(200)),
                exit = shrinkVertically(animationSpec = tween(200)) + fadeOut(animationSpec = tween(140)),
            ) {
                Column(modifier = Modifier.fillMaxWidth().padding(top = 8.dp)) {
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    steps.forEachIndexed { index, step ->
                        if (index > 0) {
                            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                        }
                        val ok = step.status == "ok"
                        val mark = when (step.status) {
                            "ok" -> "✓"
                            "skipped", "pending" -> "⤼"
                            else -> "✕"
                        }
                        Row(
                            modifier = Modifier.padding(vertical = 7.dp),
                            verticalAlignment = Alignment.Top,
                        ) {
                            Text(
                                text = mark,
                                style = MaterialTheme.typography.labelSmall,
                                color = when {
                                    ok -> MaterialTheme.colorScheme.primary
                                    step.status == "skipped" || step.status == "pending" ->
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    else -> MaterialTheme.colorScheme.error
                                },
                            )
                            Column(modifier = Modifier.padding(start = 8.dp)) {
                                Text(
                                    text = displayCommand(step),
                                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                                    color = MaterialTheme.colorScheme.onSurface,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                val detail = step.result ?: step.content
                                if (detail.isNotBlank() && detail != step.command) {
                                    Text(
                                        text = detail.trim().replace("\n", " ").take(80) +
                                            if (detail.trim().length > 80) "…" else "",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.padding(top = 2.dp),
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

/** 步骤行标题：命令名 + 精简参数。 */
private fun displayCommand(step: MessageEntity): String {
    val cmd = step.command?.trim()
    if (cmd.isNullOrBlank()) {
        return step.content.removePrefix("步骤").trim().take(60).ifBlank { "（无命令）" }
    }
    return cmd.replace("\n", " ").take(72)
}

@Composable
private fun AssistantBubble(
    msg: MessageEntity,
    mdRadius: Int,
    stats: AnswerStats?,
    animate: Boolean,
    onRegenerate: () -> Unit = {},
) {
    // 用 rememberSaveable：气泡一旦显示过，切 Tab 回来恢复为已显示，绝不重放入场动画
    var shown by rememberSaveable(msg.id) { mutableStateOf(!animate) }
    LaunchedEffect(msg.id) { if (animate) shown = true }

    AnimatedVisibility(
        visible = shown,
        enter = if (animate) {
            fadeIn(animationSpec = tween(420)) +
                slideInVertically(animationSpec = tween(420), initialOffsetY = { it / 12 })
        } else {
            EnterTransition.None
        },
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            // Agent 标识：让回答和普通聊天消息区分开，靠左对齐，形成固定阅读起点。
            Row(
                modifier = Modifier.padding(bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier = Modifier
                        .size(22.dp)
                        .background(MaterialTheme.colorScheme.primaryContainer, RoundedCornerShape(50)),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = "A",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                        fontWeight = FontWeight.Bold,
                    )
                }
                Text(
                    text = "Agent",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.62f),
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(start = 8.dp),
                )
            }
            // 交付物卡片（助手提交的文件）
            val submitted = remember(msg.attachments) {
                com.phoneagent.data.AttachmentCodec.decode(msg.attachments).filter { it.submitted }
            }
            if (submitted.isNotEmpty()) {
                SubmissionCards(submitted)
                if (msg.content.isNotBlank()) Spacer(Modifier.size(14.dp))
            }
            // 思考过程放在回答上方，终端风低亮度等宽字体，默认展开、可收起
            if (!msg.reasoning.isNullOrBlank()) ReasoningCollapsed(msg.reasoning)
            // 无卡片、无背景、无边框：文字直接落在页面上
            // 长按可选中，调系统文字工具栏（复制/全选/分享）
            SelectionContainer {
                MarkdownContent(msg.content, mdRadius)
            }
            if (stats != null || msg.content.isNotBlank()) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    stats?.let { s ->
                        Text(
                            text = buildString {
                                append("用时 ")
                                append(String.format(java.util.Locale.US, "%.1f", s.elapsedMs / 1000f))
                                append("s · 输出 ")
                                append(s.completionTokens)
                                append(" tok")
                                if (s.promptTokens > 0) {
                                    append(" · 输入 ")
                                    append(s.promptTokens)
                                    append(" tok")
                                }
                                if (s.estimated) append("（约）")
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.60f),
                            modifier = Modifier.weight(1f),
                        )
                    } ?: Spacer(Modifier.weight(1f))
                    // 这条回答的操作：复制 / 重新思考（只在这一轮结束后出现，流式中不显示）
                    if (msg.content.isNotBlank()) {
                        val ctx = LocalContext.current
                        MessageAction(text = "复制") {
                            val cm = ctx.getSystemService(android.content.Context.CLIPBOARD_SERVICE)
                                as android.content.ClipboardManager
                            cm.setPrimaryClip(
                                android.content.ClipData.newPlainText("message", msg.content)
                            )
                            android.widget.Toast.makeText(
                                ctx, "已复制", android.widget.Toast.LENGTH_SHORT
                            ).show()
                        }
                        IconButton(
                            onClick = onRegenerate,
                            modifier = Modifier.size(30.dp),
                        ) {
                            Icon(
                                Icons.Filled.Refresh,
                                contentDescription = "重新思考",
                                tint = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.60f),
                                modifier = Modifier.size(16.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ReasoningCollapsed(reasoning: String) {
    // 默认展开：思考过程不随流式结束被丢弃，按终端风低亮度等宽字体留在回答上方
    var expanded by remember { mutableStateOf(true) }
    Column(modifier = Modifier.fillMaxWidth().padding(top = 6.dp)) {
        TextButton(
            onClick = { expanded = !expanded },
            contentPadding = PaddingValues(horizontal = 0.dp, vertical = 4.dp),
        ) {
            Text(
                text = if (expanded) "收起思考过程" else "展开思考过程",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.60f),
            )
        }
        if (expanded) {
            Text(
                text = reasoning.trim(),
                style = MaterialTheme.typography.bodySmall.copy(
                    fontFamily = FontFamily.Monospace,
                    lineHeight = 18.sp,
                ),
                color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.55f),
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

/**
 * 流式输出区：终端风（对齐 DSH 终端里的 AI 输出）。
 *
 * - 深度思考：等宽小字、低亮度，逐段出现；正文开始后仍留在上方，不再被丢弃；
 * - 正文：等宽纯文本原样打印（不解析 Markdown），打字机逐字追加，光标跟在末尾；
 * - 状态行：思考中 / 正在用的工具，等宽一行。
 */
@Composable
private fun StreamingTerminal(
    reasoning: String,
    text: String,
    showReasoning: Boolean,
    statusText: String?,
    progressPercent: Int? = null,
) {
    val cursor = rememberInfiniteTransition(label = "caret")
    val caretAlpha by cursor.animateFloat(
        initialValue = 1f,
        targetValue = 0.15f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 620),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "caretAlpha",
    )

    Column(modifier = Modifier.fillMaxWidth()) {
        if (showReasoning && reasoning.isNotBlank()) {
            Text(
                text = reasoning.trimEnd(),
                style = MaterialTheme.typography.bodySmall.copy(
                    fontFamily = FontFamily.Monospace,
                    lineHeight = 18.sp,
                ),
                color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.55f),
                modifier = Modifier.fillMaxWidth(),
            )
            if (text.isNotEmpty() || statusText != null) Spacer(Modifier.height(10.dp))
        }
        if (statusText != null) {
            Text(
                text = "› $statusText",
                style = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace),
                color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.62f),
                modifier = Modifier.fillMaxWidth(),
            )
            // 下载进度条：有百分比时画一条可视化进度，不再只有一行文本
            if (progressPercent != null && progressPercent in 0..99) {
                androidx.compose.material3.LinearProgressIndicator(
                    progress = { progressPercent / 100f },
                    modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
                )
            }
            if (text.isNotEmpty()) Spacer(Modifier.height(8.dp))
        }
        if (text.isNotEmpty()) {
            StreamingAnswer(text, caretAlpha)
        }
    }
}

/**
 * 流式正文（终端风）：等宽字体 + 原样纯文本，不解析 Markdown，
 * 逐字追加、光标跟在最后一个字符后面；回答结束后再回到正常气泡排版。
 */
@Composable
private fun StreamingAnswer(text: String, caretAlpha: Float) {
    val latest by rememberUpdatedState(text)
    var shown by remember { mutableIntStateOf(0) }

    // 打字机：16ms 一帧往前推，落后越多追得越快，长段落不会明显滞后于生成
    LaunchedEffect(Unit) {
        while (true) {
            val full = latest
            if (shown > full.length) shown = 0
            if (shown < full.length) {
                val backlog = full.length - shown
                val step = when {
                    backlog > 320 -> backlog / 2
                    backlog > 80 -> 12
                    backlog > 24 -> 5
                    else -> 1
                }
                shown += step.coerceAtMost(backlog)
            }
            kotlinx.coroutines.delay(16)
        }
    }

    val visible = text.take(shown.coerceAtMost(text.length))
    Text(
        text = buildAnnotatedString {
            append(visible)
            withStyle(SpanStyle(color = MaterialTheme.colorScheme.primary.copy(alpha = caretAlpha))) {
                append("\u258D")
            }
        },
        style = MaterialTheme.typography.bodyMedium.copy(
            fontFamily = FontFamily.Monospace,
            lineHeight = 21.sp,
        ),
        color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.92f),
        modifier = Modifier.fillMaxWidth(),
    )
}

/** 一行小字、低亮度的动作提示。 */
@Composable
private fun ActionLine(text: String) {
    Row(
        modifier = Modifier.padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .padding(end = 7.dp)
                .height(5.dp)
                .width(5.dp)
                .background(
                    MaterialTheme.colorScheme.primary.copy(alpha = 0.45f),
                    RoundedCornerShape(3.dp),
                ),
        )
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.62f),
        )
    }
}

/**
 * 空状态：按当前时段轮播的问候句。
 * 切换动画为「模糊滚动」——新句从下方带着模糊升起并逐渐清晰，旧句向上带模糊淡出。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun GreetingCarousel(onPick: (String) -> Unit = {}) {
    val lines = remember {
        val hour = java.time.LocalTime.now().hour
        greetingLines(hour)
    }
    var cur by remember { mutableIntStateOf(0) }
    var prev by remember { mutableIntStateOf(-1) }
    val anim = remember { Animatable(1f) }

    LaunchedEffect(Unit) {
        while (true) {
            kotlinx.coroutines.delay(4200)
            prev = cur
            cur = (cur + 1) % lines.size
            anim.snapTo(0f)
            anim.animateTo(1f, animationSpec = tween(durationMillis = 1000))
        }
    }

    Column(
        modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = "PHONE AGENT",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.primary,
            fontWeight = FontWeight.SemiBold,
        )
        Box(
            modifier = Modifier.fillMaxWidth().height(150.dp),
            contentAlignment = Alignment.Center,
        ) {
            if (prev >= 0) {
                val p = lines[prev % lines.size]
                Text(
                    text = p,
                    style = MaterialTheme.typography.headlineSmall,
                    color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.68f * (1f - anim.value)),
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                    modifier = Modifier
                        .padding(horizontal = 24.dp)
                        .graphicsLayer {
                            translationY = -anim.value * 36f
                            alpha = (1f - anim.value).coerceIn(0f, 1f)
                        }
                        .softBlur((1f - anim.value) * 9f),
                )
            }
            Text(
                text = lines[cur],
                style = MaterialTheme.typography.headlineSmall,
                color = MaterialTheme.colorScheme.onBackground,
                textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                modifier = Modifier
                    .padding(horizontal = 20.dp)
                    .graphicsLayer {
                        translationY = (1f - anim.value) * 44f
                        alpha = anim.value.coerceIn(0f, 1f)
                    }
                    .softBlur((1f - anim.value) * 10f),
            )
        }
        Text(
            text = "可以让它读文件、跑命令、生成文档，也可以直接聊。",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.62f),
            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
            modifier = Modifier.padding(horizontal = 24.dp),
        )
        FlowRow(
            modifier = Modifier.fillMaxWidth().padding(start = 4.dp, end = 4.dp, top = 14.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            listOf(
                "看看这台手机",
                "写个 Python 脚本",
                "做一份 Word 文档",
                "整理最近的文件",
            ).forEach { prompt ->
                AssistChip(onClick = { onPick(prompt) }, label = { Text(prompt) })
            }
        }
    }
}

/** API 31+ 才真正应用模糊；低版本自动降级为纯位移淡入。 */
private fun Modifier.softBlur(radiusDp: Float): Modifier =
    if (android.os.Build.VERSION.SDK_INT >= 31 && radiusDp > 0.4f) {
        this.blur(radiusDp.dp)
    } else {
        this
    }

/** 按时段准备问候句，每次进入随机起点，循环播放。 */
private fun greetingLines(hour: Int): List<String> = when (hour) {
    in 5..8 -> listOf(
        "这么早就醒了？",
        "早上好，今天有什么安排？",
        "先去吃点东西吧，我在这儿等着。",
        "今天想要做点什么？",
        "早，需要我帮你查天气吗？",
        "新的一天，要不要先列个清单？",
        "早晨效率最高，趁现在做点正事？",
        "早上好，昨天的事还想接着弄吗？",
    )
    in 9..11 -> listOf(
        "上午好，今天想干点什么？",
        "有什么卡住的，说出来我看看。",
        "今天想要做点什么？",
        "上午的时间最值钱，先处理难的？",
        "需要我帮你整理文件吗？",
        "要不要先把今天的任务过一遍？",
        "有什么要查的，直接说。",
        "上午好，灵感来了吗？",
    )
    in 12..13 -> listOf(
        "中午了，吃了吗？",
        "午休前想让我做点什么？",
        "中午好，要不要设个提醒？",
        "这个点别太拼，先歇会儿。",
        "今天想要做点什么？",
        "需要我帮你看看日程吗？",
        "吃完饭容易困，来点轻的活？",
        "中午好，有什么顺手能办的？",
    )
    in 14..17 -> listOf(
        "下午好，今天做点什么？",
        "午后容易犯困，要不要放首歌？",
        "有什么卡住的，我们一起拆一下。",
        "今天想要做点什么？",
        "下午好，进度怎么样了？",
        "需要我帮你把文件收一下吗？",
        "这个点适合处理琐事，交给我？",
        "要不要我帮你查点资料？",
    )
    in 18..22 -> listOf(
        "晚上好，今天过得怎么样？",
        "晚上好，灵感大爆发了？",
        "这个点适合整理今天的事，要我帮你总结吗？",
        "今天想要做点什么？",
        "晚上好，想聊点什么？",
        "需要我帮你清一下手机空间吗？",
        "忙了一天，先歇会儿再说。",
        "晚上好，明天的安排要不要先定下来？",
    )
    else -> listOf(
        "还没睡？",
        "夜深了，别熬太久。",
        "这个点找我，是有什么放不下的事？",
        "今天想要做点什么？",
        "深夜好，需要我帮你做点什么？",
        "安静的时段，适合想点事情。",
        "如果只是睡不着，我陪你聊两句。",
        "早点休息，明天再弄也不迟。",
    )
}

// ================= 底部面板内容 =================

@Composable
private fun WorkspaceSheet(
    path: String?,
    readonly: Boolean,
    conversationPath: String?,
    workspaceList: List<WorkspaceRepository.Workspace>,
    onSelectConversation: () -> Unit,
    onSelect: (String, Boolean) -> Unit,
    onClear: () -> Unit,
    onNew: () -> Unit,
    onManage: () -> Unit,
) {
    Text("工作区", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
    Text(
        text = if (path != null) "当前：$path${if (readonly) "（只读）" else ""}"
        else "当前：自由模式（文件路径不受限制）",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.outline,
        modifier = Modifier.padding(top = 4.dp),
    )
    Spacer(Modifier.height(8.dp))
    if (conversationPath != null) {
        ListItem(
            colors = ListItemDefaults.colors(containerColor = Color.Transparent),
            headlineContent = { Text("本会话目录", style = MaterialTheme.typography.titleSmall) },
            supportingContent = {
                Text(
                    conversationPath,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.outline,
                )
            },
            trailingContent = { if (path == conversationPath) Icon(Icons.Filled.Check, contentDescription = null) },
            modifier = Modifier.clickable { onSelectConversation() },
        )
    }
    ListItem(
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        headlineContent = { Text("自由模式", style = MaterialTheme.typography.titleSmall) },
        supportingContent = {
            Text(
                "不限制文件操作路径",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.outline,
            )
        },
        trailingContent = { if (path == null) Icon(Icons.Filled.Check, contentDescription = null) },
        modifier = Modifier.clickable { onClear() },
    )
    workspaceList.forEach { ws ->
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
        ListItem(
            colors = ListItemDefaults.colors(containerColor = Color.Transparent),
            headlineContent = { Text(ws.name, style = MaterialTheme.typography.titleSmall) },
            supportingContent = {
                Text(
                    ws.path + if (ws.readonly) "（只读）" else "",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.outline,
                )
            },
            trailingContent = { if (path == ws.path) Icon(Icons.Filled.Check, contentDescription = null) },
            modifier = Modifier.clickable { onSelect(ws.name, ws.readonly) },
        )
    }
    Row(modifier = Modifier.padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        TextButton(onClick = onNew) { Text("新建") }
        TextButton(onClick = onManage) { Text("管理") }
    }
}

/**
 * 模型设置面板：思考强度 + 上下文长度。
 * 设计上不使用任何「框」：无卡片边框、无输入框，只有文字行与分隔线。
 */
/** 聊天页快速切换模型。 */
@Composable
private fun ModelPickerSheet(
    models: List<com.phoneagent.data.ModelProfile>,
    activeId: String?,
    activeName: String?,
    onSelect: (String) -> Unit,
    onManage: () -> Unit,
) {
    Text("切换模型", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
    Text(
        text = if (activeName != null) "当前：$activeName" else "当前没有可用模型",
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.outline,
        modifier = Modifier.padding(top = 2.dp),
    )
    if (models.isEmpty()) {
        Text(
            "还没有添加任何模型，先去设置里添加一个。",
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.padding(top = 12.dp),
        )
        TextButton(onClick = onManage) { Text("知道了") }
    } else {
        Column(modifier = Modifier.padding(top = 8.dp)) {
            models.forEach { p ->
                ListItem(
                    colors = androidx.compose.material3.ListItemDefaults.colors(
                        containerColor = androidx.compose.ui.graphics.Color.Transparent,
                    ),
                    leadingContent = {
                        androidx.compose.material3.RadioButton(
                            selected = p.id == activeId,
                            onClick = { onSelect(p.id) },
                        )
                    },
                    headlineContent = { Text(p.name, style = MaterialTheme.typography.titleSmall) },
                    supportingContent = {
                        Text(
                            "${p.model} · 上限 ${fmtCtx(p.maxContext)}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.outline,
                        )
                    },
                    modifier = Modifier.clickable { onSelect(p.id) },
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ModelSheet(
    deepThinking: Boolean,
    thinkingLevel: String,
    contextLength: Int,
    maxContext: Int,
    onToggle: (Boolean) -> Unit,
    onLevel: (String) -> Unit,
    onContext: (Int) -> Unit,
) {
    Text("模型设置", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
    Text(
        "只影响本次对话的请求参数",
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.outline,
        modifier = Modifier.padding(top = 2.dp),
    )

    // ---- 深度思考 ----
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 16.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text("深度思考", style = MaterialTheme.typography.bodyLarge)
            Text(
                "先推理再回答，需要模型支持 reasoning",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.outline,
            )
        }
        Switch(
            checked = deepThinking,
            onCheckedChange = { on ->
                onToggle(on)
                if (on && thinkingLevel == "OFF") onLevel("LOW")
            },
        )
    }

    // ---- 思考强度（纯文字选择，无框） ----
    Text(
        "思考强度",
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.outline,
        modifier = Modifier.padding(top = 12.dp),
    )
    FlowRow(
        modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(20.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        listOf("OFF" to "关闭", "LOW" to "低", "MIDDLE" to "中", "MAX" to "高").forEach { (lv, cn) ->
            val selected = thinkingLevel == lv
            Column(
                modifier = Modifier.clickable { onLevel(lv) },
            ) {
                Text(
                    text = if (selected) "$cn · $lv" else "$cn · $lv",
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                    color = if (selected) MaterialTheme.colorScheme.primary
                    else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.55f),
                )
                Box(
                    modifier = Modifier
                        .padding(top = 2.dp)
                        .height(2.dp)
                        .width(if (selected) 28.dp else 0.dp)
                        .background(MaterialTheme.colorScheme.primary, RoundedCornerShape(1.dp)),
                )
            }
        }
    }

    // ---- 上下文长度（滑块，9 档） ----
    val options = SettingsRepository.CONTEXT_OPTIONS
    val currentIndex = options.indexOfLast { it <= contextLength }.coerceAtLeast(0)
    var sliderIndex by remember(currentIndex) { mutableFloatStateOf(currentIndex.toFloat()) }
    val selectedTokens = options[sliderIndex.toInt().coerceIn(0, options.lastIndex)]
    val effective = minOf(selectedTokens, maxContext)

    Row(
        modifier = Modifier.fillMaxWidth().padding(top = 18.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            "上下文长度",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.outline,
        )
        Spacer(Modifier.weight(1f))
        Text(
            fmtCtx(selectedTokens),
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.primary,
        )
    }
    Slider(
        value = sliderIndex,
        onValueChange = { sliderIndex = it },
        valueRange = 0f..options.lastIndex.toFloat(),
        steps = (options.size - 2).coerceAtLeast(0),
        onValueChangeFinished = {
            onContext(options[sliderIndex.toInt().coerceIn(0, options.lastIndex)])
        },
        modifier = Modifier.fillMaxWidth(),
    )
    Row(modifier = Modifier.fillMaxWidth()) {
        Text("4K", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.outline)
        Spacer(Modifier.weight(1f))
        Text("1M", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.outline)
    }
    Text(
        text = "当前模型上限 ${fmtCtx(maxContext)}" +
            if (selectedTokens > maxContext) "，超出部分不会生效（实际按 $effective token 裁剪）" else "，未超出模型上限",
        style = MaterialTheme.typography.labelSmall,
        color = if (selectedTokens > maxContext) MaterialTheme.colorScheme.error
        else MaterialTheme.colorScheme.outline,
        modifier = Modifier.padding(top = 4.dp),
    )
    Text(
        "越大能带越多历史，但更慢更贵；超出部分会被自动裁剪",
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.outline,
        modifier = Modifier.padding(top = 2.dp),
    )
}

/** 思考档位：内部值 OFF/LOW/MIDDLE/MAX → 界面中文。 */
private fun thinkingLabel(level: String): String = when (level) {
    "OFF" -> "关闭"
    "LOW" -> "低"
    "MIDDLE" -> "中"
    "MAX" -> "高"
    else -> level
}

private fun fmtCtx(tokens: Int): String = when {
    tokens >= 1_000_000 -> "${tokens / 1_000_000}M"
    tokens >= 1024 -> "${tokens / 1024}K"
    else -> "$tokens"
}

@Composable
private fun ToolsSheet() {
    Text("工具", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
    Text(
        "内置工具覆盖：文件操作、应用管理、屏幕输入、系统信息、网络请求、OCR 识别、" +
            "文件与系统设置、后台保活。\n\n在「工具」页可查看全部工具并启用/禁用。",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(top = 6.dp),
    )
}

@Composable
private fun ContextSheet(usage: com.phoneagent.llm.TokenUsage) {
    Text("上下文用量", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
    Text(
        "最近一次请求的 token 统计",
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.outline,
        modifier = Modifier.padding(top = 2.dp),
    )
    Column(
        modifier = Modifier.padding(top = 10.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        UsageRow("输入", "${usage.promptTokens} tok")
        UsageRow("输出", "${usage.completionTokens} tok")
        UsageRow("缓存命中", "${(usage.cacheRatio * 100).toInt()}%")
        UsageRow("合计", "${usage.totalTokens} tok")
    }
}

@Composable
private fun UsageRow(label: String, value: String) {
    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(
            label,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.weight(1f))
        Text(
            value,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurface,
        )
    }
}

// ================= 工作区对话框 =================

@Composable
private fun NewWorkspaceDialog(
    existingNames: List<String>,
    onConfirm: (String, String, Boolean) -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    var name by remember { mutableStateOf("") }
    var path by remember { mutableStateOf("/sdcard/AgentWork") }
    var readOnly by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    val folderPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            try {
                context.contentResolver.takePersistableUriPermission(
                    uri,
                    android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION or
                        android.content.Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
                )
            } catch (_: Exception) {
            }
            val resolved = uriToFilePath(uri)
            if (resolved != null) {
                path = resolved
                error = null
            } else {
                error = "无法解析该目录，请手动输入路径"
            }
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("新建工作区") },
        text = {
            Column {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("名称") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = path,
                    onValueChange = { path = it },
                    label = { Text("根目录") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                )
                OutlinedButton(
                    onClick = { folderPicker.launch(null) },
                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                ) { Text("选择文件夹（系统选择器）") }
                if (error != null) {
                    Text(
                        error!!,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.padding(top = 4.dp),
                    )
                }
                Row(
                    modifier = Modifier.padding(top = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Checkbox(checked = readOnly, onCheckedChange = { readOnly = it })
                    Text("只读（禁止写入/删除/下载）", style = MaterialTheme.typography.bodySmall)
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = name.isNotBlank() && path.isNotBlank() && name !in existingNames,
                onClick = { onConfirm(name.trim(), path.trim(), readOnly) },
            ) { Text("创建") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}

@Composable
private fun ManageWorkspaceDialog(
    workspaceList: List<WorkspaceRepository.Workspace>,
    currentPath: String?,
    onSelect: (String, Boolean) -> Unit,
    onEdit: (WorkspaceRepository.Workspace) -> Unit,
    onDelete: (String) -> Unit,
    onNew: () -> Unit,
    onDismiss: () -> Unit,
) {
    var menuFor by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Column {
                Text("管理工作区")
                Text(
                    text = "点一项直接切换；右侧 ⋮ 可编辑或删除",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.outline,
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
        },
        text = {
            Column(modifier = Modifier.fillMaxWidth()) {
                if (workspaceList.isEmpty()) {
                    Text(
                        "还没有工作区。点下面的「新建工作区」选一个文件夹即可。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.outline,
                    )
                }
                workspaceList.forEach { ws ->
                    val inUse = currentPath != null && currentPath == ws.path
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .clickable { onSelect(ws.name, ws.readonly) }
                            .padding(vertical = 8.dp, horizontal = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    text = ws.name,
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.SemiBold,
                                )
                                if (inUse) {
                                    Spacer(Modifier.width(6.dp))
                                    Surface(
                                        color = MaterialTheme.colorScheme.primary.copy(alpha = 0.12f),
                                        shape = RoundedCornerShape(50),
                                    ) {
                                        Text(
                                            text = "使用中",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.primary,
                                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp),
                                        )
                                    }
                                }
                                if (ws.readonly) {
                                    Spacer(Modifier.width(6.dp))
                                    Surface(
                                        color = MaterialTheme.colorScheme.outline.copy(alpha = 0.12f),
                                        shape = RoundedCornerShape(50),
                                    ) {
                                        Text(
                                            text = "只读",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.outline,
                                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp),
                                        )
                                    }
                                }
                            }
                            Text(
                                text = ws.path,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.outline,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.padding(top = 2.dp),
                            )
                        }
                        Box {
                            IconButton(
                                onClick = { menuFor = ws.name },
                                modifier = Modifier.size(36.dp),
                            ) {
                                Icon(
                                    Icons.Filled.MoreVert,
                                    contentDescription = "更多",
                                    tint = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.60f),
                                )
                            }
                            DropdownMenu(
                                expanded = menuFor == ws.name,
                                onDismissRequest = { menuFor = null },
                            ) {
                                DropdownMenuItem(
                                    text = { Text("编辑名称 / 路径 / 只读") },
                                    onClick = { menuFor = null; onEdit(ws) },
                                )
                                DropdownMenuItem(
                                    text = { Text("删除", color = MaterialTheme.colorScheme.error) },
                                    onClick = { menuFor = null; onDelete(ws.name) },
                                )
                            }
                        }
                    }
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onNew) { Text("新建工作区") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("关闭") } },
    )
}

/** SAF content:// Uri → 真实路径（主存储 / 可插拔卷）。 */
private fun uriToFilePath(uri: android.net.Uri): String? {
    return try {
        if (uri.authority == "com.android.externalstorage.documents") {
            val docId = android.provider.DocumentsContract.getTreeDocumentId(uri)
            val parts = docId.split(":")
            val volume = parts[0]
            val relative = if (parts.size > 1) parts[1] else ""
            if (volume.equals("primary", true)) "/storage/emulated/0/$relative"
            else "/storage/$volume/$relative"
        } else null
    } catch (_: Exception) {
        null
    }
}

// ================= Markdown =================


/** 气泡形状：跟随主题圆角，仅在尾巴一侧收窄。 */
@Composable
private fun bubbleShape(tailAtEnd: Boolean): androidx.compose.ui.graphics.Shape {
    val base = MaterialTheme.shapes.large
    return if (tailAtEnd) {
        RoundedCornerShape(
            topStart = base.topStart,
            topEnd = base.topEnd,
            bottomStart = base.bottomStart,
            bottomEnd = androidx.compose.foundation.shape.CornerSize(8.dp),
        )
    } else {
        RoundedCornerShape(
            topStart = base.topStart,
            topEnd = base.topEnd,
            bottomStart = androidx.compose.foundation.shape.CornerSize(8.dp),
            bottomEnd = base.bottomEnd,
        )
    }
}

/** 待发送附件的紧凑卡片：文件名 + 类型/大小 + 右上角 ×，无预览。 */
@Composable
private fun AttachmentChip(item: AttachmentUi, onRemove: () -> Unit) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceVariant,
        shape = MaterialTheme.shapes.medium,
    ) {
        Box {
            Column(
                modifier = Modifier.padding(start = 10.dp, end = 22.dp, top = 6.dp, bottom = 6.dp),
            ) {
                Text(
                    text = item.name,
                    style = MaterialTheme.typography.labelMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.widthIn(max = 150.dp),
                )
                Text(
                    text = typeLabel(item.mime, item.name) + " · " + sizeLabel(item.size),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.outline,
                    modifier = Modifier.padding(top = 1.dp),
                )
            }
            Text(
                text = "✕",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.outline,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .clickable(onClick = onRemove)
                    .padding(horizontal = 6.dp, vertical = 3.dp),
            )
        }
    }
}

/** 添加附件面板：三行平铺，无卡片无边框。 */
@Composable
private fun AttachSheet(onCamera: () -> Unit, onGallery: () -> Unit, onFile: () -> Unit) {
    Text("添加附件", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
    Text(
        text = "最多 3 个；只显示文件名与类型，不预览",
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.outline,
        modifier = Modifier.padding(top = 2.dp),
    )
    Spacer(Modifier.height(8.dp))
    listOf(
        Triple("拍照", "调用系统相机，拍摄后自动压缩为 JPEG", onCamera),
        Triple("从相册选择", "选一张图片发给模型看", onGallery),
        Triple("添加文件", "文本 / 代码 / PDF / 文档等任意文件", onFile),
    ).forEach { (title, desc, action) ->
        ListItem(
            colors = ListItemDefaults.colors(containerColor = Color.Transparent),
            headlineContent = { Text(title, style = MaterialTheme.typography.titleSmall) },
            supportingContent = {
                Text(
                    desc,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.outline,
                )
            },
            modifier = Modifier.clickable(onClick = action),
        )
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
    }
}

private fun queryDisplayName(ctx: android.content.Context, uri: android.net.Uri): String? =
    runCatching {
        ctx.contentResolver.query(uri, null, null, null, null)?.use { c ->
            val idx = c.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
            if (idx >= 0 && c.moveToFirst()) c.getString(idx) else null
        }
    }.getOrNull()

private fun guessMime(name: String): String = when (name.substringAfterLast('.', "").lowercase()) {
    "jpg", "jpeg" -> "image/jpeg"
    "png" -> "image/png"
    "webp" -> "image/webp"
    "pdf" -> "application/pdf"
    "txt", "md", "json", "kt", "java", "py", "sh", "log", "csv" -> "text/plain"
    "doc", "docx" -> "application/msword"
    else -> "application/octet-stream"
}

private fun typeLabel(mime: String, name: String): String = when {
    mime.startsWith("image/") -> "图片"
    mime == "application/pdf" -> "PDF"
    mime.startsWith("text/") -> "文本"
    mime.contains("word") -> "Word"
    else -> name.substringAfterLast('.', "文件").uppercase()
}

private fun sizeLabel(bytes: Long): String = when {
    bytes >= 1024 * 1024 -> String.format(java.util.Locale.US, "%.1fMB", bytes / 1024f / 1024f)
    bytes >= 1024 -> "${bytes / 1024}KB"
    else -> "${bytes}B"
}

/** 编辑已有工作区：名称 / 根目录 / 只读，保存即生效（改名会同步会话绑定）。 */
@Composable
private fun EditWorkspaceDialog(
    current: WorkspaceRepository.Workspace,
    existingNames: List<String>,
    onConfirm: (String, String, Boolean) -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    var name by remember(current.name) { mutableStateOf(current.name) }
    var path by remember(current.path) { mutableStateOf(current.path) }
    var readOnly by remember(current.readonly) { mutableStateOf(current.readonly) }
    var error by remember { mutableStateOf<String?>(null) }

    val folderPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            try {
                context.contentResolver.takePersistableUriPermission(
                    uri,
                    android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION or
                        android.content.Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
                )
            } catch (_: Exception) {
            }
            val resolved = uriToFilePath(uri)
            if (resolved != null) {
                path = resolved
                error = null
            } else {
                error = "无法解析该目录，请手动输入路径"
            }
        }
    }

    val nameTaken = name.trim() in existingNames

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("编辑工作区") },
        text = {
            Column {
                OutlinedTextField(
                    value = name,
                    onValueChange = { if (it.length <= 24) name = it },
                    label = { Text("名称") },
                    singleLine = true,
                    isError = nameTaken,
                    supportingText = if (nameTaken) {
                        { Text("名称已被占用") }
                    } else null,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = path,
                    onValueChange = { path = it },
                    label = { Text("根目录") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                )
                OutlinedButton(
                    onClick = { folderPicker.launch(null) },
                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                ) { Text("选择文件夹（系统选择器）") }
                if (error != null) {
                    Text(
                        text = error!!,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.padding(top = 4.dp),
                    )
                }
                Row(
                    modifier = Modifier.padding(top = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Checkbox(checked = readOnly, onCheckedChange = { readOnly = it })
                    Text("只读（禁止写入/删除/下载）", style = MaterialTheme.typography.bodySmall)
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = name.isNotBlank() && path.isNotBlank() && !nameTaken,
                onClick = { onConfirm(name.trim(), path.trim(), readOnly) },
            ) { Text("保存") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}
