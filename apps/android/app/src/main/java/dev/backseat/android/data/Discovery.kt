package dev.backseat.android.data

import android.content.Context
import android.content.pm.PackageManager
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.buffer
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.util.ArrayDeque

/**
 * 通过 mDNS 发现到的、已经解析出 HTTP 地址的 Mac 端 Backseat。
 *
 * @property name Bonjour 服务实例名（Mac 的本地主机名）。
 * @property host 局域网地址：优先 IPv4；没有可用的 IPv4 时回退到全局/ULA IPv6。
 * 不使用回环、链路本地和组播地址（带 scope 的 IPv6 链路本地地址无法交给 OkHttp 使用）。
 * @property port Mac 端 HTTP API 端口（通常是 8787），不是 Bonjour 服务注册的 WebSocket 端口。
 */
data class DiscoveredMac(
    val name: String,
    val host: String,
    val port: Int,
)

/** 一轮 mDNS 发现的事件。 */
sealed interface DiscoveryEvent {
    /** 找到一台已解析完成、可以直接交给 [BackseatApi] 的 Mac。 */
    data class Found(val mac: DiscoveredMac) : DiscoveryEvent

    /**
     * 本轮发现无法开始或无法继续（NsdManager 不可用、权限被拒、启动失败等）。
     * [permissionDenied] 为 true 表示是系统权限导致；[errorCode] 是 NsdManager 的原始错误码（如果有）。
     * 发出 [Failed] 之后 Flow 立即结束，不会再发 [Completed]。
     */
    data class Failed(
        val message: String,
        val permissionDenied: Boolean = false,
        val errorCode: Int? = null,
    ) : DiscoveryEvent

    /** 扫描窗口（timeoutMs）正常结束。之前已经通过 [Found] 发出所有解析成功的 Mac。 */
    data object Completed : DiscoveryEvent
}

/**
 * Backseat Mac 端的 mDNS / DNS-SD 发现（Android [NsdManager]）。
 *
 * Mac 端 InputSocket.swift 在 WebSocket 端口上注册 Bonjour 服务：
 * - type: `_backseat._tcp.`
 * - TXT: `port=<HTTP 端口>`（HTTP = WebSocket 端口 - 1，默认 8787）
 *
 * 发现流程：`discoverServices` → `onServiceFound` → 串行 `resolveService`（Android 的 resolve
 * 同一时刻只能有一个，遇到 `FAILURE_ALREADY_ACTIVE` 会退避重试）→ 读取地址、TXT 端口与
 * 解析端口（TXT 缺失时回退为 `resolveInfo.port - 1`）→ 发出 [DiscoveredMac]。
 *
 * 权限：
 * - `INTERNET`（AndroidManifest 已有，普通权限）：NsdManager 的唯一硬性要求。
 * - `CHANGE_WIFI_MULTICAST_STATE`（AndroidManifest 新增，普通权限，无运行时弹窗）：仅在扫描期间
 *   持有 [WifiManager.MulticastLock]，避免部分厂商的 Wi-Fi 休眠/省电策略直接丢掉组播响应。
 * - Android 13–16 上 **不需要** `NEARBY_WIFI_DEVICES`：AOSP `NsdService` 只校验 `INTERNET`，
 *   该权限限制的是 Wi-Fi Direct / Aware / RTT / 扫描等 Wi-Fi API，NsdManager 不在其中。
 *   因此这里不声明、也不申请它，避免一个没有实际用途的“附近设备”授权弹窗；如果厂商系统仍然
 *   抛出 SecurityException，会以 [DiscoveryEvent.Failed]（`permissionDenied = true`）返回，不崩溃。
 * - 面向未来：Android 17（API 37）起，targetSdk ≥ 37 或清单里声明了
 *   `ACCESS_LOCAL_NETWORK` 的应用使用 NsdManager 需要该运行时权限。当前工程 targetSdk 35 且没有
 *   声明它，所以不受影响；[missingRuntimePermissions] 会在需要时把它返回给调用方去申请。
 *
 * 用法：
 * ```kotlin
 * val discovery = remember { MacDiscovery(context) }
 * LaunchedEffect(Unit) {
 *     discovery.discover(timeoutMs = 8_000).collect { mac -> /* 展示 mac.name / mac.host:mac.port */ }
 * }
 * ```
 *
 * 生命周期：所有发现入口都是冷流；达到超时、正常结束或收集方取消（例如离开页面）时，会在
 * `finally` 中停止 NsdManager 发现/解析、移除所有延时回调并释放 MulticastLock，不需要手动清理。
 * 同一进程内的多轮发现用共享的 [Mutex] 串行化，避免并发 `discoverServices` 触发
 * `FAILURE_ALREADY_ACTIVE`。已发出的 [DiscoveryEvent.Found] 不会撤回（onServiceLost 只影响之后的
 * 重新解析）；消费方如需去重可按 `host:port` 处理。
 *
 * 线程模型：流主体运行在 `Dispatchers.Main.immediate`；NsdManager 回调线程因系统版本而异，
 * 统一 post 回主线程后再修改状态，所有状态只在主线程访问。
 */
class MacDiscovery(context: Context) {
    private val appContext: Context = context.applicationContext
    private val mainHandler = Handler(Looper.getMainLooper())
    private val nsdManager: NsdManager? = runCatching {
        appContext.getSystemService(Context.NSD_SERVICE) as? NsdManager
    }.getOrNull()
    private val wifiManager: WifiManager? = runCatching {
        appContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
    }.getOrNull()

    /** 本机是否有可用的 [NsdManager]（个别精简系统会没有 NSD 服务）。 */
    val isSupported: Boolean get() = nsdManager != null

    /**
     * 当前系统/目标版本下发现功能还需要申请的运行时权限；没有需要申请的就返回空列表。
     *
     * 到 Android 16（API 36）为止始终为空（见类注释）。Android 17+ 上，如果应用 targetSdk ≥ 37
     * 或者清单里声明了 `ACCESS_LOCAL_NETWORK`，则返回尚未授予的该权限，调用方用
     * `ActivityResultContracts.RequestPermission` 申请即可。当前工程（targetSdk 35、未声明）不会触发。
     */
    fun missingRuntimePermissions(): List<String> {
        if (Build.VERSION.SDK_INT < API_ANDROID_17) return emptyList()
        if (!localNetworkPermissionRequired()) return emptyList()
        val granted = ContextCompat.checkSelfPermission(appContext, PERMISSION_ACCESS_LOCAL_NETWORK) ==
            PackageManager.PERMISSION_GRANTED
        return if (granted) emptyList() else listOf(PERMISSION_ACCESS_LOCAL_NETWORK)
    }

    /**
     * 发现事件流（带状态）。收集时开启一轮新发现，行为见类注释。
     * 找到的 Mac 以 [DiscoveryEvent.Found] 发出；[timeoutMs] 到达后发 [DiscoveryEvent.Completed] 并结束。
     *
     * @param timeoutMs 本轮扫描窗口，默认 [DEFAULT_TIMEOUT_MS]。会取至少 1ms。
     */
    fun discoveryEvents(timeoutMs: Long = DEFAULT_TIMEOUT_MS): Flow<DiscoveryEvent> =
        channelFlow {
            sessionMutex.withLock {
                runSession(timeoutMs.coerceAtLeast(1L)) { event -> trySend(event) }
            }
        }.buffer(Channel.UNLIMITED).flowOn(Dispatchers.Main.immediate)

    /**
     * 只发找到的 Mac 的简化流：在一轮扫描窗口内每解析出一台就发一个 [DiscoveredMac]，到时结束。
     * 权限被拒或 NsdManager 不可用时不会抛异常，只会拿不到任何元素后结束；需要错误提示时请用
     * [discoveryEvents]。收集方取消时自动停止发现。
     */
    fun discover(timeoutMs: Long = DEFAULT_TIMEOUT_MS): Flow<DiscoveredMac> =
        discoveryEvents(timeoutMs)
            .filterIsInstance<DiscoveryEvent.Found>()
            .map { it.mac }

    /** 便捷方法：跑满一轮 [timeoutMs]，返回这轮收集到的所有 Mac（按发现顺序）。 */
    suspend fun discoverOnce(timeoutMs: Long = DEFAULT_TIMEOUT_MS): List<DiscoveredMac> =
        discover(timeoutMs).toList()

    private suspend fun runSession(timeoutMs: Long, emit: (DiscoveryEvent) -> Unit) {
        val nsd = nsdManager
        if (nsd == null) {
            emit(DiscoveryEvent.Failed("这台设备没有可用的 mDNS 服务（NsdManager 不可用），请手动填写 Mac 地址"))
            return
        }
        if (missingRuntimePermissions().isNotEmpty()) {
            emit(DiscoveryEvent.Failed("缺少发现局域网设备所需的运行时权限", permissionDenied = true))
            return
        }
        Session(nsd, emit).run(timeoutMs)
    }

    private fun localNetworkPermissionRequired(): Boolean {
        if (appContext.applicationInfo.targetSdkVersion >= API_ANDROID_17) return true
        return declaresLocalNetworkPermission()
    }

    @Suppress("DEPRECATION")
    private fun declaresLocalNetworkPermission(): Boolean = runCatching {
        val info = appContext.packageManager.getPackageInfo(
            appContext.packageName,
            PackageManager.GET_PERMISSIONS,
        )
        info.requestedPermissions?.contains(PERMISSION_ACCESS_LOCAL_NETWORK) == true
    }.getOrDefault(false)

    // ---- 解析结果 → DiscoveredMac ----

    private fun NsdServiceInfo.toDiscoveredMac(fallbackName: String?): DiscoveredMac? {
        val resolvedName = serviceName?.trim().orEmpty()
        val name = when {
            resolvedName.isNotEmpty() -> resolvedName
            !fallbackName.isNullOrBlank() -> fallbackName.trim()
            else -> "Backseat Mac"
        }
        val host = pickLanHost() ?: return null
        val port = pickHttpPort() ?: return null
        return DiscoveredMac(name = name, host = host, port = port)
    }

    @Suppress("DEPRECATION")
    private fun NsdServiceInfo.lanAddresses(): List<InetAddress> {
        val modern = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            hostAddresses.orEmpty()
        } else {
            emptyList()
        }
        if (modern.isNotEmpty()) return modern
        return listOfNotNull(host)
    }

    private fun NsdServiceInfo.pickLanHost(): String? {
        val candidates = lanAddresses().filter { address ->
            !address.isAnyLocalAddress &&
                !address.isLoopbackAddress &&
                !address.isMulticastAddress &&
                !address.isLinkLocalAddress
        }
        val chosen = candidates.filterIsInstance<Inet4Address>().firstOrNull()
            ?: candidates.filterIsInstance<Inet6Address>().firstOrNull()
            ?: return null
        val raw = chosen.hostAddress?.trim().orEmpty()
        // 正常非链路本地地址不会带 %scope；防御性去掉，返回纯地址文本。
        return raw.substringBefore('%').takeIf { it.isNotEmpty() }
    }

    private fun NsdServiceInfo.pickHttpPort(): Int? {
        val attrs = attributes.orEmpty()
        val txt = attrs.entries.firstOrNull { it.key.equals(TXT_PORT_KEY, ignoreCase = true) }?.value
        if (txt != null) {
            val parsed = String(txt, Charsets.UTF_8).trim().toIntOrNull()
            if (parsed != null && parsed in 1..65535) return parsed
        }
        // 兼容不带 TXT 的旧 Mac：Bonjour 服务注册在 WebSocket 端口上，HTTP 端口 = 该端口 - 1。
        val fallback = port - 1
        return fallback.takeIf { it in 1..65535 }
    }

    /**
     * 一轮发现的会话。只在主线程创建/运行；NsdManager 的回调统一 post 回主线程后处理。
     */
    private inner class Session(
        private val nsd: NsdManager,
        private val emit: (DiscoveryEvent) -> Unit,
    ) {
        private val callbackToken = Any()
        private val finished = CompletableDeferred<Unit>()
        private val queue = ArrayDeque<NsdServiceInfo>()
        private val queuedNames = HashSet<String>()
        private val emittedNames = HashSet<String>()
        private val retryCounts = HashMap<String, Int>()

        private var resolving = false
        private var currentResolveListener: NsdManager.ResolveListener? = null
        private var stopNeeded = false
        private var startAttempts = 0
        private var multicastLock: WifiManager.MulticastLock? = null

        @Volatile
        private var stopped = false

        private val discoveryListener = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(regType: String) {
                Log.d(TAG, "开始发现 $regType")
            }

            override fun onServiceFound(service: NsdServiceInfo) {
                onMain { handleServiceFound(service) }
            }

            override fun onServiceLost(service: NsdServiceInfo) {
                onMain { handleServiceLost(service) }
            }

            override fun onDiscoveryStopped(serviceType: String) {
                Log.d(TAG, "停止发现 $serviceType")
            }

            override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {
                onMain { handleStartFailed(serviceType, errorCode) }
            }

            override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) {
                Log.w(TAG, "停止发现失败：$serviceType，错误码 $errorCode")
            }
        }

        suspend fun run(timeoutMs: Long) {
            try {
                acquireMulticastLock()
                startDiscovery()
                val endedEarly = withTimeoutOrNull(timeoutMs) { finished.await() } != null
                if (!endedEarly) {
                    emit(DiscoveryEvent.Completed)
                }
            } finally {
                teardown()
            }
        }

        private fun acquireMulticastLock() {
            val wm = wifiManager ?: return
            try {
                val lock = wm.createMulticastLock("backseat-mdns")
                lock.setReferenceCounted(false)
                lock.acquire()
                multicastLock = lock
            } catch (e: Exception) {
                // 没有 Wi-Fi（纯以太网）或 OEM 限制时忽略：系统 NSD 仍可工作。
                Log.w(TAG, "无法获取 MulticastLock，继续使用系统 NSD：${e.message}")
            }
        }

        private fun releaseMulticastLock() {
            val lock = multicastLock ?: return
            multicastLock = null
            runCatching { if (lock.isHeld) lock.release() }
                .onFailure { Log.d(TAG, "释放 MulticastLock 失败：${it.message}") }
        }

        private fun startDiscovery() {
            if (stopped) return
            try {
                nsd.discoverServices(SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, discoveryListener)
                stopNeeded = true
            } catch (e: SecurityException) {
                failSession(
                    message = "没有权限发现局域网里的 Mac：${e.message ?: "SecurityException"}",
                    permissionDenied = true,
                )
            } catch (e: Exception) {
                Log.w(TAG, "discoverServices 调用失败", e)
                failSession("无法开始 mDNS 发现：${e.message ?: e.javaClass.simpleName}")
            }
        }

        private fun handleStartFailed(serviceType: String, errorCode: Int) {
            Log.w(TAG, "开始发现失败：$serviceType，错误码 $errorCode")
            // 启动失败后系统不会再为该监听器回调，重试前不调用 stopServiceDiscovery。
            stopNeeded = false
            if (errorCode == NsdManager.FAILURE_ALREADY_ACTIVE && startAttempts < MAX_START_RETRIES) {
                startAttempts += 1
                mainHandler.postAtTime(
                    { if (!stopped) startDiscovery() },
                    callbackToken,
                    SystemClock.uptimeMillis() + START_RETRY_DELAY_MS * startAttempts,
                )
                return
            }
            val message = when (errorCode) {
                NsdManager.FAILURE_ALREADY_ACTIVE -> "另一个 mDNS 发现正在进行中，请稍后重试"
                FAILURE_PERMISSION_DENIED -> "系统拒绝了 mDNS 发现权限（错误码 $errorCode）"
                else -> "无法开始 mDNS 发现（错误码 $errorCode）"
            }
            failSession(
                message = message,
                permissionDenied = errorCode == FAILURE_PERMISSION_DENIED,
                errorCode = errorCode,
            )
        }

        private fun handleServiceFound(service: NsdServiceInfo) {
            val type = service.serviceType?.trim().orEmpty()
            if (type.isNotEmpty() &&
                !type.equals(SERVICE_TYPE, ignoreCase = true) &&
                !type.equals(SERVICE_TYPE.trimEnd('.'), ignoreCase = true)
            ) {
                Log.d(TAG, "忽略非 Backseat 服务：$type")
                return
            }
            val name = service.serviceName?.trim().orEmpty()
            if (name.isEmpty()) return
            val key = name.lowercase()
            if (key in emittedNames || key in queuedNames) return
            queuedNames += key
            queue.addLast(service)
            pumpResolveQueue()
        }

        private fun handleServiceLost(service: NsdServiceInfo) {
            val name = service.serviceName?.trim().orEmpty()
            if (name.isEmpty()) return
            val key = name.lowercase()
            emittedNames -= key
            queuedNames -= key
            retryCounts -= key
            val remaining = queue.filter { !it.serviceName?.trim().equals(name, ignoreCase = true) }
            if (remaining.size != queue.size) {
                queue.clear()
                queue.addAll(remaining)
            }
        }

        private fun pumpResolveQueue() {
            if (stopped || resolving) return
            val request = queue.pollFirst() ?: return
            val key = request.serviceName?.trim().orEmpty().lowercase()
            resolving = true
            val listener = object : NsdManager.ResolveListener {
                override fun onResolveFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {
                    onMain { handleResolveFailed(request, key, errorCode) }
                }

                override fun onServiceResolved(serviceInfo: NsdServiceInfo) {
                    onMain { handleResolved(request, key, serviceInfo) }
                }
            }
            currentResolveListener = listener
            try {
                @Suppress("DEPRECATION")
                nsd.resolveService(request, listener)
            } catch (e: SecurityException) {
                resolving = false
                currentResolveListener = null
                queuedNames -= key
                failSession(
                    message = "解析 Mac 服务被系统拒绝：${e.message ?: "SecurityException"}",
                    permissionDenied = true,
                )
            } catch (e: Exception) {
                resolving = false
                currentResolveListener = null
                queuedNames -= key
                Log.w(TAG, "resolveService 调用失败：${request.serviceName}", e)
                pumpResolveQueue()
            }
        }

        private fun handleResolveFailed(request: NsdServiceInfo, key: String, errorCode: Int) {
            resolving = false
            currentResolveListener = null
            if (errorCode == FAILURE_PERMISSION_DENIED) {
                queuedNames -= key
                failSession(
                    message = "系统拒绝了 mDNS 解析权限（错误码 $errorCode）",
                    permissionDenied = true,
                    errorCode = errorCode,
                )
                return
            }
            val attempts = retryCounts.getOrDefault(key, 0)
            if (errorCode == NsdManager.FAILURE_ALREADY_ACTIVE && attempts < MAX_RESOLVE_RETRIES) {
                // Android 的 resolveService 同一时刻通常只能有一个在途；另一轮解析（或其他 App）占用时退避重试。
                retryCounts[key] = attempts + 1
                queue.addFirst(request)
                mainHandler.postAtTime(
                    { if (!stopped) pumpResolveQueue() },
                    callbackToken,
                    SystemClock.uptimeMillis() + RESOLVE_RETRY_DELAY_MS * (attempts + 1),
                )
                return
            }
            queuedNames -= key
            retryCounts -= key
            Log.w(TAG, "解析服务失败：${request.serviceName}，错误码 $errorCode")
            pumpResolveQueue()
        }

        private fun handleResolved(request: NsdServiceInfo, key: String, info: NsdServiceInfo) {
            resolving = false
            currentResolveListener = null
            queuedNames -= key
            retryCounts -= key
            val mac = info.toDiscoveredMac(fallbackName = request.serviceName)
            if (mac == null) {
                Log.w(TAG, "服务 ${info.serviceName} 已解析，但没有可用的局域网地址或端口")
            } else if (key !in emittedNames) {
                emittedNames += key
                emit(DiscoveryEvent.Found(mac))
            }
            pumpResolveQueue()
        }

        private fun failSession(message: String, permissionDenied: Boolean = false, errorCode: Int? = null) {
            if (stopped) return
            stopped = true
            emit(DiscoveryEvent.Failed(message = message, permissionDenied = permissionDenied, errorCode = errorCode))
            finished.complete(Unit)
        }

        private fun onMain(block: () -> Unit) {
            if (stopped) return
            mainHandler.postAtTime(
                { if (!stopped) block() },
                callbackToken,
                SystemClock.uptimeMillis(),
            )
        }

        private fun teardown() {
            stopped = true
            mainHandler.removeCallbacksAndMessages(callbackToken)
            queue.clear()
            queuedNames.clear()
            emittedNames.clear()
            retryCounts.clear()
            resolving = false
            val listener = currentResolveListener
            currentResolveListener = null
            if (listener != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                runCatching { nsd.stopServiceResolution(listener) }
                    .onFailure { Log.d(TAG, "stopServiceResolution：${it.message}") }
            }
            if (stopNeeded) {
                stopNeeded = false
                runCatching { nsd.stopServiceDiscovery(discoveryListener) }
                    .onFailure { Log.w(TAG, "stopServiceDiscovery 失败：${it.message}") }
            }
            releaseMulticastLock()
        }
    }

    companion object {
        private const val TAG = "BackseatDiscovery"

        /** Mac 端 Bonjour 服务类型（与 mac/Sources/backseat/InputSocket.swift 的 `_backseat._tcp` 对应）。 */
        const val SERVICE_TYPE = "_backseat._tcp."

        /** TXT 记录里携带 HTTP 端口（不是 WebSocket 端口）的键。 */
        const val TXT_PORT_KEY = "port"

        /** 单轮扫描默认时长。 */
        const val DEFAULT_TIMEOUT_MS = 8_000L

        private const val API_ANDROID_17 = 37
        private const val PERMISSION_ACCESS_LOCAL_NETWORK = "android.permission.ACCESS_LOCAL_NETWORK"

        /** NsdManager.FAILURE_PERMISSION_DENIED：API 37 新增（compileSdk 35 里还没有该常量）。 */
        private const val FAILURE_PERMISSION_DENIED = 7

        private const val MAX_START_RETRIES = 2
        private const val START_RETRY_DELAY_MS = 300L
        private const val MAX_RESOLVE_RETRIES = 3
        private const val RESOLVE_RETRY_DELAY_MS = 200L

        /**
         * 进程内共享：NsdManager 对同类型服务同一时刻只允许一个发现；不同 MacDiscovery 实例之间
         * 也串行，避免互相触发 FAILURE_ALREADY_ACTIVE。
         */
        private val sessionMutex = Mutex()
    }
}
