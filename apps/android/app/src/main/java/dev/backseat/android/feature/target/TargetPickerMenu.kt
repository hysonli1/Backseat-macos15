package dev.backseat.android.feature.target

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import dev.backseat.android.data.BackseatApi
import dev.backseat.android.data.MacApp
import dev.backseat.android.ui.theme.IosPickerMenu
import dev.backseat.android.ui.theme.IosPickerOption
import dev.backseat.android.ui.theme.IosRowChevron
import dev.backseat.android.ui.theme.IosSettingsRow
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

private const val FOLLOW_MAC_LABEL = "跟随 Mac 前台应用"

/**
 * 设置页「输入到」的 iOS Picker 行：右侧当前值 + 上下双箭头，点击弹出锚定在行旁的菜单。
 *
 * 和原 `TargetPickerDialog` 使用同一套 `/api/apps` / `/api/target` 协议，但展开形态改为
 * iOS Settings 的 Picker 菜单：顶部「跟随前台应用」，后面是 Mac 正在运行的 App，当前项打勾；
 * 加载中/失败时菜单内显示状态，失败项可点重试。选择成功后立即写回 Mac 并回调 [onSelected]。
 */
@Composable
fun TargetPickerMenu(
    api: BackseatApi,
    host: String,
    port: Int,
    token: String,
    currentTarget: String,
    onSelected: (bundle: String, name: String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val scope = rememberCoroutineScope()
    var expanded by remember { mutableStateOf(false) }
    var apps by remember { mutableStateOf<List<MacApp>?>(null) }
    var loading by remember { mutableStateOf(false) }
    var loadError by remember { mutableStateOf<String?>(null) }
    var refreshKey by remember { mutableIntStateOf(0) }
    var current by remember(currentTarget) { mutableStateOf(currentTarget) }
    var submitting by remember { mutableStateOf<String?>(null) }
    var submitError by remember { mutableStateOf<String?>(null) }
    var rowWidthPx by remember { mutableIntStateOf(0) }
    val density = LocalDensity.current
    val menuWidth = 280.dp
    val offsetX = with(density) { maxOf(0.dp, rowWidthPx.toDp() - menuWidth) }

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
    val currentApp = allApps.firstOrNull { it.bundle == current }
    val currentLabel = when {
        current.isEmpty() -> FOLLOW_MAC_LABEL
        currentApp != null -> currentApp.name
        else -> current
    }
    val options = buildList {
        add(IosPickerOption("", FOLLOW_MAC_LABEL))
        allApps.forEach { add(IosPickerOption(it.bundle, it.name)) }
    }
    val menuError = submitError ?: loadError

    fun choose(bundle: String) {
        if (submitting != null) return
        scope.launch {
            submitting = bundle
            submitError = null
            try {
                api.setTarget(host, port, token, bundle)
                current = bundle
                expanded = false
                onSelected(bundle, allApps.firstOrNull { it.bundle == bundle }?.name ?: FOLLOW_MAC_LABEL)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                submitError = e.message?.takeIf { it.isNotBlank() } ?: "切换目标 App 失败"
            } finally {
                submitting = null
            }
        }
    }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .onSizeChanged { rowWidthPx = it.width },
    ) {
        IosSettingsRow(
            title = "输入到",
            value = if (submitting != null) "正在切换…" else currentLabel,
            onClick = {
                submitError = null
                expanded = true
            },
            chevron = IosRowChevron.Picker,
        )
        IosPickerMenu(
            expanded = expanded,
            onDismissRequest = {
                if (submitting == null) expanded = false
            },
            options = options,
            selectedKey = current,
            onSelect = { bundle -> choose(bundle) },
            loading = loading || submitting != null,
            loadingLabel = if (submitting != null) "正在切换…" else "正在读取…",
            error = menuError,
            onRetry = {
                submitError = null
                refreshKey += 1
            },
            menuWidth = menuWidth,
            offsetX = offsetX,
        )
    }
}
