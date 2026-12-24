package dev.backseat.android.feature.target

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.BasicAlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.backseat.android.data.BackseatApi
import dev.backseat.android.data.MacApp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/** 「跟随前台应用」这一项在 UI 上显示的名字，也是选中它时回调的 name。 */
const val FOLLOW_FOREGROUND_LABEL = "跟随前台应用"

/**
 * 目标 App 选择对话框（Material3）。
 *
 * 打开后通过 [BackseatApi.apps] 读取 Mac 上正在运行的普通 App（`GET /api/apps`），支持：
 * - 搜索过滤（App 名称 / bundle ID，大小写不敏感）；
 * - 「跟随前台应用」（bundle 为空）与固定 App 列表，RadioButton 标出当前选择；
 * - 点击某一项后调用 [BackseatApi.setTarget]（`POST /api/target`，bundle 为空即恢复跟随前台），
 *   成功后调用 [onSelected]（固定 App 时 name 为 App 名，跟随前台时为 [FOLLOW_FOREGROUND_LABEL]）；
 * - 刷新 / 重试 / 错误展示；加载期间和保存期间禁用列表项，失败不会改变当前选择。
 *
 * 关于「当前选择」的数据来源：打开时先用传入的 [currentTarget] 显示，`/api/apps` 返回后以 Mac
 * 端返回的 `target` 为准（Mac 是唯一事实来源）；之后每次选择成功也会更新。若当前固定目标已经
 * 不在运行中 App 列表里，会在列表中额外显示一行，避免「当前固定 App 看不到」。
 *
 * 选择成功后本组件不会自动关闭：由调用方在 [onSelected] 里更新状态并决定是否收起对话框；
 * 如果调用方保持打开，列表会立即显示新的当前选择。用户在保存请求进行中关闭对话框时，
 * 未完成的 UI 协程会被取消，但请求可能已经到达 Mac——再次打开时仍以 Mac 返回的 target 为准。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TargetPickerDialog(
    api: BackseatApi,
    host: String,
    port: Int,
    token: String,
    currentTarget: String,
    onSelected: (bundle: String, name: String) -> Unit,
    onDismiss: () -> Unit,
) {
    BasicAlertDialog(onDismissRequest = onDismiss) {
        TargetPicker(
            api = api,
            host = host,
            port = port,
            token = token,
            currentTarget = currentTarget,
            onSelected = onSelected,
            onDismiss = onDismiss,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

/**
 * 可嵌入（不强制 Dialog 容器）的目标 App 选择器本体：自带圆角 Surface 与纵向滚动，
 * 适合直接放进底部弹层、设置页或平板双栏的右栏。
 *
 * @param onDismiss 非空时在底部显示「关闭」按钮（[TargetPickerDialog] 会传入）。
 *
 * 其它参数与行为见 [TargetPickerDialog]。
 */
@Composable
fun TargetPicker(
    api: BackseatApi,
    host: String,
    port: Int,
    token: String,
    currentTarget: String,
    onSelected: (bundle: String, name: String) -> Unit,
    modifier: Modifier = Modifier,
    onDismiss: (() -> Unit)? = null,
) {
    val scope = rememberCoroutineScope()

    // null = 首次加载还没结果（区别于「加载成功但列表为空」）。
    var apps by remember { mutableStateOf<List<MacApp>?>(null) }
    var loading by remember { mutableStateOf(true) }
    var loadError by remember { mutableStateOf<String?>(null) }
    var refreshKey by remember { mutableIntStateOf(0) }

    // 先用调用方传入的选择，加载成功后以 Mac 返回的 target 为准。
    var current by remember(currentTarget) { mutableStateOf(currentTarget) }
    var query by rememberSaveable { mutableStateOf("") }

    // 正在提交的目标（"" 表示「跟随前台应用」）；null 表示没有提交在途。
    var submitting by remember { mutableStateOf<String?>(null) }
    var submitError by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(host, port, token, refreshKey) {
        loading = true
        loadError = null
        try {
            val result = api.apps(host, port, token)
            apps = result.apps
            current = result.target
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            loadError = e.message?.takeIf { it.isNotBlank() } ?: "无法读取 Mac 上的 App 列表"
        } finally {
            loading = false
        }
    }

    val allApps = remember(apps) {
        apps.orEmpty()
            .filter { it.bundle.isNotBlank() }
            .distinctBy { it.bundle }
            .map { app -> if (app.name.isBlank()) app.copy(name = app.bundle) else app }
    }
    val needle = query.trim()
    val filteredApps = remember(allApps, needle) {
        if (needle.isEmpty()) {
            allApps
        } else {
            allApps.filter { app ->
                app.name.contains(needle, ignoreCase = true) ||
                    app.bundle.contains(needle, ignoreCase = true)
            }
        }
    }
    val currentApp = allApps.firstOrNull { it.bundle == current }
    val currentLabel = when {
        current.isEmpty() -> FOLLOW_FOREGROUND_LABEL
        currentApp != null -> currentApp.name
        else -> current
    }
    val pinnedNotRunning = current.isNotEmpty() && currentApp == null
    val pinnedVisible = pinnedNotRunning && (needle.isEmpty() || current.contains(needle, ignoreCase = true))
    val rowsEnabled = !loading && submitting == null

    fun choose(bundle: String, name: String) {
        if (submitting != null) return
        scope.launch {
            submitting = bundle
            submitError = null
            try {
                api.setTarget(host, port, token, bundle)
                current = bundle
                onSelected(bundle, name)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                submitError = e.message?.takeIf { it.isNotBlank() } ?: "切换目标 App 失败"
            } finally {
                submitting = null
            }
        }
    }

    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.extraLarge,
        color = MaterialTheme.colorScheme.surface,
        tonalElevation = 6.dp,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 20.dp),
        ) {
            Text(
                text = "目标 App",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text = "选择语音和文字要发送到的 App。列表来自 Mac 上正在运行的应用。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(12.dp))

            CurrentTargetCard(label = currentLabel, bundle = current)
            Spacer(Modifier.height(12.dp))

            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                placeholder = { Text("搜索 App 名称或 bundle ID") },
                shape = RoundedCornerShape(12.dp),
            )
            Spacer(Modifier.height(8.dp))

            when {
                apps == null && loading -> InitialLoading()
                apps == null && loadError != null -> InitialError(
                    message = loadError.orEmpty(),
                    onRetry = { refreshKey++ },
                    retryEnabled = !loading,
                )
                else -> {
                    if (loadError != null) {
                        InlineError(
                            message = loadError.orEmpty(),
                            onRetry = { refreshKey++ },
                            retryEnabled = !loading && submitting == null,
                        )
                        Spacer(Modifier.height(4.dp))
                    }

                    TargetOptionRow(
                        title = FOLLOW_FOREGROUND_LABEL,
                        subtitle = "发送到 Mac 当前前台 App",
                        selected = current.isEmpty(),
                        enabled = rowsEnabled,
                        saving = submitting == "",
                        onClick = { choose("", FOLLOW_FOREGROUND_LABEL) },
                    )

                    if (pinnedVisible) {
                        TargetOptionRow(
                            title = current,
                            subtitle = "当前固定目标 · 当前不在 Mac 的运行中 App 列表里",
                            selected = true,
                            enabled = rowsEnabled,
                            saving = submitting == current,
                            onClick = { choose(current, currentLabel) },
                        )
                    }

                    if (filteredApps.isNotEmpty()) {
                        filteredApps.forEach { app ->
                            TargetOptionRow(
                                title = app.name,
                                subtitle = app.bundle,
                                selected = app.bundle == current,
                                enabled = rowsEnabled,
                                saving = submitting == app.bundle,
                                onClick = { choose(app.bundle, app.name) },
                            )
                        }
                    } else if (needle.isNotEmpty()) {
                        EmptyListHint(
                            text = "没有匹配「$needle」的运行中 App",
                            actionLabel = "清空搜索",
                            onAction = { query = "" },
                        )
                    } else if (allApps.isEmpty()) {
                        EmptyListHint(
                            text = "Mac 上暂时没有列出的运行中 App，可稍后刷新。",
                            actionLabel = "刷新",
                            onAction = { refreshKey++ },
                            actionEnabled = !loading && submitting == null,
                        )
                    }
                }
            }

            submitError?.let { message ->
                Spacer(Modifier.height(8.dp))
                Text(
                    text = "切换失败：$message",
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.fillMaxWidth(),
                )
            }

            Spacer(Modifier.height(8.dp))
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            Spacer(Modifier.height(4.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TextButton(
                    onClick = { refreshKey++ },
                    enabled = !loading && submitting == null,
                ) {
                    if (loading && apps != null) {
                        CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp)
                        Spacer(Modifier.width(6.dp))
                    }
                    Text(
                        when {
                            loading && apps == null -> "加载中…"
                            apps == null -> "重试"
                            else -> "刷新列表"
                        },
                    )
                }
                Spacer(Modifier.weight(1f))
                if (onDismiss != null) {
                    TextButton(onClick = onDismiss) { Text("关闭") }
                }
            }
        }
    }
}

@Composable
private fun CurrentTargetCard(label: String, bundle: String) {
    val muted = MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.75f)
    Surface(
        color = MaterialTheme.colorScheme.secondaryContainer,
        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
        shape = RoundedCornerShape(12.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(horizontal = 12.dp, vertical = 10.dp)) {
            Text("当前目标", style = MaterialTheme.typography.labelSmall, color = muted)
            Spacer(Modifier.height(2.dp))
            Text(
                text = label,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.SemiBold,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (bundle.isNotEmpty()) {
                Text(
                    text = bundle,
                    style = MaterialTheme.typography.labelSmall,
                    color = muted,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun TargetOptionRow(
    title: String,
    subtitle: String?,
    selected: Boolean,
    enabled: Boolean,
    saving: Boolean,
    onClick: () -> Unit,
) {
    val container = if (selected) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent
    val dimmed = !enabled && !saving
    val titleColor = when {
        dimmed -> MaterialTheme.colorScheme.onSurface.copy(alpha = 0.45f)
        selected -> MaterialTheme.colorScheme.onSecondaryContainer
        else -> MaterialTheme.colorScheme.onSurface
    }
    val subtitleColor = when {
        dimmed -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.45f)
        selected -> MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.8f)
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 2.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(container)
            .selectable(
                selected = selected,
                enabled = enabled,
                role = Role.RadioButton,
                onClick = onClick,
            )
            .heightIn(min = 48.dp)
            .padding(horizontal = 8.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (saving) {
            Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
            }
        } else {
            RadioButton(selected = selected, onClick = null, enabled = enabled)
        }
        Spacer(Modifier.width(6.dp))
        Column(Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyLarge,
                color = titleColor,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (!subtitle.isNullOrBlank()) {
                Spacer(Modifier.height(1.dp))
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = subtitleColor,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (selected && !saving) {
            Text(
                text = "当前",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.primary,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(start = 6.dp),
            )
        }
    }
}

@Composable
private fun InitialLoading() {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 140.dp)
            .padding(vertical = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        CircularProgressIndicator(Modifier.size(28.dp), strokeWidth = 3.dp)
        Spacer(Modifier.height(12.dp))
        Text(
            text = "正在读取 Mac 上的 App…",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun InitialError(message: String, onRetry: () -> Unit, retryEnabled: Boolean) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 20.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = "加载 App 列表失败",
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.error,
        )
        Spacer(Modifier.height(4.dp))
        Text(
            text = message,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(10.dp))
        Button(onClick = onRetry, enabled = retryEnabled) { Text("重试") }
    }
}

@Composable
private fun InlineError(message: String, onRetry: () -> Unit, retryEnabled: Boolean) {
    Surface(
        color = MaterialTheme.colorScheme.errorContainer,
        contentColor = MaterialTheme.colorScheme.onErrorContainer,
        shape = RoundedCornerShape(12.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier.padding(start = 12.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "刷新失败：$message",
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.weight(1f),
            )
            TextButton(onClick = onRetry, enabled = retryEnabled) { Text("重试") }
        }
    }
}

@Composable
private fun EmptyListHint(
    text: String,
    actionLabel: String,
    onAction: () -> Unit,
    actionEnabled: Boolean = true,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 18.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(4.dp))
        TextButton(onClick = onAction, enabled = actionEnabled) { Text(actionLabel) }
    }
}
