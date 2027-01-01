package app.seb3thehacker.gearslip.carplay.net

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.wifi.WifiNetworkSpecifier
import android.os.SystemClock
import app.seb3thehacker.gearslip.carplay.bt.AdapterMode
import app.seb3thehacker.gearslip.carplay.util.Bg
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/**
 * 用车机热点承载 CarPlay 流量。
 *
 * **两种入网方式（2026-10-22 起默认静默命令行）**：
 *  - 静默路径（默认，见 `SessionController.joinCarWifiSilently`）：Shizuku 执行
 *    `cmd wifi connect-network`，系统直接把热点连上（**0 弹窗**），随后
 *    [bindCurrentWifi] 用**不带 specifier** 的 `requestNetwork` 捕获 `Network` 句柄并绑定。
 *  - [joinCarPlayNetwork]：`WifiNetworkSpecifier` 应用专属网络——静默路径不可用时的兜底。
 *    网络只对本进程可见（不保存、不成为默认网络），但首次加入会弹系统确认框。
 *
 * 关键点：
 *  - 请求不带 `NET_CAPABILITY_INTERNET`，系统不会因「无互联网」拆连接；
 *  - 两条路径都必须 `bindProcessToNetwork` 后再建 socket / 注册 mDNS——mDNS 广播
 *    (`NsdManager.registerService`) 没有 Network 参数，只能跟随进程默认网络；
 *  - SSID 必须精确匹配（热点名可能带空格/中文）：静默路径用 `cmd wifi status` 核对。
 */
class WifiCarPlayConnector(
    private val context: Context,
    private val log: (String) -> Unit,
) {
    /** 应用专属网络的连接结果。 */
    sealed interface JoinResult {
        /** 已连接并绑定到本进程；[network] 可用于 NSD/端点判断。 */
        data class Joined(
            val network: Network,
        ) : JoinResult

        /** 系统未允许（用户拒绝/热点不在范围/超时）。可重试。 */
        data object Unavailable : JoinResult

        /** 该安全类型无法用 WifiNetworkSpecifier 表达（WEP）——调用方走旧路径。 */
        data object Unsupported : JoinResult
    }

    private val connectivityManager =
        context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager

    private val callback = AtomicReference<ConnectivityManager.NetworkCallback?>(null)

    val currentNetwork: Network? get() = boundNetwork.get()
    private val boundNetwork = AtomicReference<Network?>(null)

    /**
     * Whether the bound network still exists. A car that loses power takes its Wi-Fi with it, and
     * onLost doesn't always come; reusing that network then fails every socket with ENONET.
     */
    val isBoundNetworkAlive: Boolean
        get() {
            val network = boundNetwork.get() ?: return false
            return runCatching { connectivityManager.getNetworkCapabilities(network) != null }.getOrDefault(false)
        }

    /**
     * 应用专属网络被系统断开（热点关闭/离开范围）时回调。会话层据此提示用户；
     * 空实现 = 不关心（例如手动绑定路径）。
     */
    @Volatile
    var onNetworkLost: ((ssid: String) -> Unit)? = null

    /**
     * 当前绑定网络的网关地址（车机热点场景 = 车机 IP）。
     * mDNS 发现失败时的兜底路径。
     */
    fun gatewayAddress(): String? {
        val network = boundNetwork.get() ?: return null
        // Wireless adapters (smartBox) run a router-less DHCP network: no default route, so
        // the "gateway = car" fallback would be null. Use the DHCP server (= the box) first.
        if (AdapterMode.active) {
            val choice = adapterFallbackHost()
            log("WiFi: adapter fallback host ${choice?.let { "${it.host} (${it.source})" } ?: "unavailable (no DHCP server/gateway)"}")
            return choice?.host
        }
        return try {
            connectivityManager
                .getLinkProperties(network)
                ?.routes
                ?.firstOrNull { it.isDefaultRoute }
                ?.gateway
                ?.hostAddress
        } catch (_: Exception) {
            null
        }
    }

    /** DHCP server of the bound network (the box itself on a wireless adapter's Wi-Fi). */
    fun dhcpServerAddress(): String? = AdapterNetwork.dhcpServer(connectivityManager, boundNetwork.get())

    /**
     * Adapter-mode host when mDNS gave nothing usable: DHCP server → [invitePeer] (source address
     * of the box's `GET /ctrl-int/1/connect`) → default-route gateway.
     */
    fun adapterFallbackHost(invitePeer: String? = null): EndpointHosts.AdapterHost? =
        AdapterNetwork.fallbackHost(connectivityManager, boundNetwork.get(), invitePeer)

    /**
     * 本机在当前绑定网络上的 IPv4 地址（如 10.174.189.57）。
     * 用于 mDNS 结果过滤：手机双归属（连车机热点 + 自己开热点共享给电脑）时，
     * mDNS 会跨网发现电脑的 AirPlay 接收器——非本网段地址一律不是车机。
     */
    fun localIpv4Address(): String? {
        val network = boundNetwork.get() ?: return null
        return try {
            connectivityManager
                .getLinkProperties(network)
                ?.linkAddresses
                ?.mapNotNull { it.address.hostAddress }
                ?.firstOrNull { it.contains('.') && !it.contains(':') }
                ?.substringBefore('/')
        } catch (_: Exception) {
            null
        }
    }

    /**
     * 本机在当前绑定网络上的全部 IPv6 地址。
     *
     * mDNS 结果的网段验收用：奥迪 4xxx 的 `_airplay._tcp` 常只发链路本地 IPv6，
     * 旧过滤只按 IPv4 前缀判定，会把车机本身也当成「非本网段」丢掉（2026-10-19）。
     */
    fun localIpv6Addresses(): List<String> {
        val network = boundNetwork.get() ?: return emptyList()
        return try {
            connectivityManager
                .getLinkProperties(network)
                ?.linkAddresses
                ?.mapNotNull { it.address.hostAddress }
                ?.filter { it.contains(':') }
                ?.map { it.substringBefore('%').substringBefore('/') }
                .orEmpty()
        } catch (_: Exception) {
            emptyList()
        }
    }

    /**
     * 用应用专属网络（`WifiNetworkSpecifier`）加入车机热点——**静默路径不可用时的兜底**。
     * 首次加入会弹一次系统确认框；网络不保存、不成为默认网络。
     *
     * 阻塞直到连接成功/系统拒绝/超时（内部 200ms 分片，[isCancelled] 可即时退出）。
     * 成功后进程网络已绑定，调用方可直接注册 mDNS / 建 socket。
     *
     * 安全类型映射按 0x5703（xcertplay Iap2WirelessSecurity）：
     * 0=NONE 1=WEP 2=WPA/WPA2 3=WPA3 过渡 4=WPA3 仅。
     * WEP 无对应 API（返回 [JoinResult.Unsupported]，调用方走旧路径）。
     */
    fun joinCarPlayNetwork(
        ssid: String,
        passphrase: String,
        securityType: Int,
        /** The channel the car named in 0x5703, or null: see [CarWifiChannel]. */
        channel: Int? = null,
        timeoutMillis: Long = 120_000L,
        isCancelled: () -> Boolean = { false },
        /** 首窗无回调时的快速探测（毫秒级 shell 往返 + ≤3s 绑定，必须不阻塞重发）。 */
        quickFallback: (() -> Network?)? = null,
        /** 重发窗也无回调后的深度兜底（connect-network，10s 量级——本轮窗口已过，为下一轮省时间）。 */
        deepFallback: (() -> Network?)? = null,
    ): JoinResult {
        val specifier =
            buildSpecifier(ssid, passphrase, securityType, CarWifiChannel.preferredMhz(channel))
                ?: return JoinResult.Unsupported
        release()
        val request =
            NetworkRequest
                .Builder()
                .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
                .setNetworkSpecifier(specifier)
                .build()
        // 等待节奏按「车机窗口」设计（2026-10-23 奥迪 3315 真机日志定谳）：0x4301 后
        // 车机 ~15s 拆 BT、~21s 后 AirPlay 服务窗关闭（晚到即 ECONNREFUSED，BT 再健康
        // 也无法激活）——从 0x5703 起算的入网预算只有 ~9-14s。 specifier 挂起形态下
        // （「系统已保存该 SSID + 部分 ROM（Android 16/小米实测）」或 forget→request
        // 紧邻操作，请求**永久 pending** 零回调）各阶段的预算：
        //  ① 首窗 5s（正常入网实测 0.03~3s；5s 零回调即挂起特征）；
        //  ② 快速探测（quickFallback：系统已自己连上该 SSID 则直接绑定，≤3s）；
        //  ③ 重发 specifier（实测挂起后 release→重发 1.6s 即入网——**被验证有效的
        //     恢复手段，必须紧跟探测**），20s 窗；
        //  ④ 深度兜底（deepFallback：connect-network 直连，10s 量级）——本轮窗口必然
        //     已过，价值是让手机先挂上热点，下一轮（车机 0.17s 即重连 BT）走「已连着」近路。
        // 旧 20s 首窗的教训：第 1 轮首窗没走完车机就拆链（15.2s），排在首窗**之后**的
        // 任何兜底都轮不到执行；第 2 轮 20s+1.6s=21.6s 入网时 7000 端口已拒绝连接。
        // 已知代价：首次连接的系统授权弹窗若被用户攥过 5s，本轮请求会被撤回重发、
        // 弹窗重出一次——一次性 UX 代价，远小于整车连接失败。
        // Without fallbacks (Gearslip has no Shizuku paths) the 5 s cut only hurts: Android often
        // takes 4-5 s to scan before it associates, and withdrawing the request then drops a
        // join in progress, closes the approval dialog under the driver's finger, and leaves the
        // resend stuck (seen 2026-12-10). One request for the whole timeout instead.
        val hasFallbacks = quickFallback != null || deepFallback != null
        val firstWindowMs = if (hasFallbacks) minOf(timeoutMillis, 5_000L) else timeoutMillis
        val secondWindowMs = minOf(timeoutMillis - firstWindowMs, 20_000L).coerceAtLeast(0)
        val unavailable = AtomicBoolean(false)
        var network = requestAndAwait(ssid, request, firstWindowMs, isCancelled, unavailable)
        // 系统明确拒绝（onUnavailable：用户拒了授权框/热点不在范围）后重发无意义，
        // 只会再拒一次——与挂起（零回调）必须区分开。
        if (network == null && !isCancelled() && !unavailable.get() && secondWindowMs > 0) {
            release()
            if (!isCancelled()) {
                // 快速兜底成功 = 已绑定到车机热点（系统自动重连的场景），直接返回；
                // 对「系统已保存并连着热点」的车型重发 specifier 只会再挂（已保存
                // SSID 正是挂起条件之一），短路是正确行为。
                quickFallback?.invoke()?.let { fallback ->
                    log("WiFi: quick fallback join succeeded ($fallback) - skipping specifier resend")
                    return JoinResult.Joined(fallback)
                }
            }
            if (!isCancelled()) {
                log(
                    "WiFi: no callback in first ${firstWindowMs / 1000}s window - specifier may be stuck, " +
                        "resending request (a resend joined in 1.6s in tests)",
                )
                network = requestAndAwait(ssid, request, secondWindowMs, isCancelled, unavailable)
            }
            if (network == null && !isCancelled() && !unavailable.get()) {
                release()
                if (!isCancelled()) {
                    deepFallback?.invoke()?.let { fallback ->
                        log("WiFi: deep fallback join succeeded ($fallback)")
                        return JoinResult.Joined(fallback)
                    }
                }
            }
        }
        if (network == null) {
            log(
                if (hasFallbacks) {
                    "WiFi: joining \"$ssid\" failed (first window ${firstWindowMs / 1000}s + " +
                        "resend window ${secondWindowMs / 1000}s + two fallbacks)"
                } else {
                    "WiFi: joining \"$ssid\" failed (no network in ${firstWindowMs / 1000}s)"
                },
            )
            release()
            return JoinResult.Unavailable
        }
        return JoinResult.Joined(network)
    }

    /** 发起一次 requestNetwork 并等待到窗口结束/成功/取消；调用方负责 release。 */
    private fun requestAndAwait(
        ssid: String,
        request: NetworkRequest,
        timeoutMillis: Long,
        isCancelled: () -> Boolean,
        unavailable: AtomicBoolean,
    ): Network? {
        val latch = CountDownLatch(1)
        val result = AtomicReference<Network?>(null)
        val newCallback =
            object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) {
                    val bound = connectivityManager.bindProcessToNetwork(network)
                    boundNetwork.set(network)
                    result.set(network)
                    log("WiFi: joined app-only network \"$ssid\" ($network bindProcessToNetwork=$bound) - other apps unaffected")
                    logWifiState("after joining")
                    logAdapterLink(network)
                    latch.countDown()
                }

                override fun onUnavailable() {
                    log("WiFi: system didn't allow joining \"$ssid\" (user declined or hotspot out of range)")
                    latch.countDown()
                }

                override fun onLost(network: Network) {
                    if (boundNetwork.compareAndSet(network, null)) {
                        connectivityManager.bindProcessToNetwork(null)
                        log("WiFi: app-only network \"$ssid\" disconnected ($network)")
                        onNetworkLost?.invoke(ssid)
                    }
                }
            }
        // 先撤上一任回调：快速兜底的 bindCurrentWifi 与本请求共用 callback 槽位，
        // 直接覆盖会让旧 callback 滞留在 ConnectivityManager 里直到 disconnect。
        callback.getAndSet(null)?.let {
            runCatching { connectivityManager.unregisterNetworkCallback(it) }
        }
        callback.set(newCallback)
        val accepted =
            try {
                connectivityManager.requestNetwork(request, newCallback)
                true
            } catch (error: Exception) {
                log("WiFi: app-only network request failed (${error.message}) - may need location permission or unsupported by system")
                false
            }
        if (!accepted) return null
        val deadline = SystemClock.uptimeMillis() + timeoutMillis
        while (SystemClock.uptimeMillis() < deadline) {
            if (isCancelled()) return null
            try {
                if (latch.await(200, TimeUnit.MILLISECONDS)) break
            } catch (_: InterruptedException) {
                return null
            }
        }
        return result.get()
    }

    /** 构造 specifier；WEP 或参数不合法返回 null（走旧路径）。 */
    private fun buildSpecifier(
        ssid: String,
        passphrase: String,
        securityType: Int,
        preferredMhz: Int?,
    ): WifiNetworkSpecifier? {
        return try {
            val builder = WifiNetworkSpecifier.Builder().setSsid(ssid)
            when (securityType) {
                // 开放热点：无密码
                0 -> Unit
                // WEP：WifiNetworkSpecifier 无对应 API（现代车机不再使用）
                1 -> return null
                // WPA/WPA2 与 WPA3 过渡模式：过渡模式 AP 同时接受 WPA2-PSK
                2, 3 -> {
                    if (passphrase.isEmpty()) return null
                    builder.setWpa2Passphrase(passphrase)
                }
                // WPA3 仅
                4 -> {
                    if (passphrase.isEmpty()) return null
                    builder.setWpa3Passphrase(passphrase)
                }
                // 未知类型：按有密码的 WPA2 尝试（比直接放弃更可能成功）
                else -> {
                    if (passphrase.isEmpty()) return null
                    builder.setWpa2Passphrase(passphrase)
                }
            }
            preferredMhz?.let { preferChannel(builder, ssid, it) }
            builder.build()
        } catch (error: Exception) {
            log("WiFi: building app-only network specifier failed (${error.message})")
            null
        }
    }

    /**
     * Steers Android to the access point on the car's own channel. A car can send one name on both
     * bands, and Android takes whichever it hears louder, usually 2.4 GHz. Not setBand: Android
     * turns down every request that has it.
     */
    private fun preferChannel(
        builder: WifiNetworkSpecifier.Builder,
        ssid: String,
        mhz: Int,
    ) {
        // Android joins from scans up to 30 s old before it looks at the channel below.
        val seen =
            try {
                val now = SystemClock.elapsedRealtime()
                (context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? android.net.wifi.WifiManager)
                    ?.scanResults
                    ?.filter { now - it.timestamp / 1000 < SCAN_FRESH_MILLIS }
                    ?.map { CarWifiChannel.AccessPoint(it.SSID.orEmpty(), it.BSSID.orEmpty(), it.frequency) }
                    .orEmpty()
            } catch (_: SecurityException) {
                emptyList()
            }
        val bssid = CarWifiChannel.pick(seen, ssid, mhz)
        if (bssid != null) builder.setBssid(android.net.MacAddress.fromString(bssid))
        if (android.os.Build.VERSION.SDK_INT >= 34) builder.setPreferredChannelsFrequenciesMhz(intArrayOf(mhz))
        log("WiFi: asking for the car's own channel, $mhz MHz (${if (bssid != null) "seen in a recent scan" else "not in a recent scan"})")
    }

    private companion object {
        const val SCAN_FRESH_MILLIS = 25_000L
    }

    /**
     * 绑定「当前已连接的 WiFi」——静默命令行连网成功后用它捕获 `Network` 句柄。
     *
     * 请求**不带 specifier**（只声明 TRANSPORT_WIFI、移除 INTERNET），所以系统不会弹
     * 任何确认框，也会把刚连上的车机 WiFi 立刻回调过来。热点无互联网时系统可能不把它
     * 设为默认网络，必须显式 bindProcessToNetwork，我们的 socket / mDNS 才会走 WiFi。
     * 带看门狗：WiFi 未连接时 requestNetwork 会无限静默挂起——5 秒无果给出明确指引
     * （请求保持挂起，用户加入热点后仍会自动完成绑定并回调）。
     */
    fun bindCurrentWifi(
        /** 绑定目标热点的 SSID——断开通知（[onNetworkLost]）需要它；未知则传 null（不断开通知）。 */
        ssidHint: String? = null,
        onResult: (Boolean) -> Unit = {},
    ) {
        release()
        val request =
            NetworkRequest
                .Builder()
                .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
                .removeCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                .build()
        // 网络回调线程与 Bg 看门狗线程并发读写——原子标志保证可见性与单次投递
        val reported =
            java.util.concurrent.atomic
                .AtomicBoolean(false)
        val newCallback =
            object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) {
                    boundNetwork.set(network)
                    val bound = connectivityManager.bindProcessToNetwork(network)
                    log("WiFi: bound current WiFi network $network bindProcessToNetwork=$bound")
                    logAdapterLink(network)
                    if (reported.compareAndSet(false, true)) onResult(true)
                }

                override fun onUnavailable() {
                    log("WiFi: no WiFi connection available - join the receiver's hotspot in system settings first")
                    if (reported.compareAndSet(false, true)) onResult(false)
                }

                override fun onLost(network: Network) {
                    if (boundNetwork.compareAndSet(network, null)) {
                        // 熄火/离开范围：解绑进程网络，否则所有 socket 继续指向死网络；
                        // 并通知会话层（英雄卡不能停在「已连接」）。
                        // 与 specifier 路径同语义：兜底入网（bindCurrentWifi）是奥迪 3315
                        // 的主路径，不转发 onLost 会停在假「已连接」拖到心跳超时才死
                        // （2026-10-23 审阅定谳）。
                        connectivityManager.bindProcessToNetwork(null)
                        log("WiFi: bound WiFi network disconnected ($network)")
                        ssidHint?.let { onNetworkLost?.invoke(it) }
                    }
                }
            }
        callback.set(newCallback)
        connectivityManager.requestNetwork(request, newCallback)
        // 提示性看门狗（**不决定成败**）：requestNetwork 在「手机尚未连上 WiFi」时
        // 会一直挂起，等系统关联+DCHP 完成才回调 onAvailable——实测用户手动加入
        // 热点时可达 10s+。这里只在 5s 时给用户一句指引，超时判定由调用方的
        // WIFI_BIND_WAIT_S 负责；不要在这里取消请求（回调晚到仍会正确绑定）。
        Bg.run("wifi-bind-watchdog") {
            try {
                Thread.sleep(5_000)
            } catch (_: InterruptedException) {
                return@run
            }
            if (!reported.get()) {
                log(
                    "WiFi: not bound after 5s (phone may not be on the hotspot yet) - " +
                        "join the receiver hotspot in Settings > WLAN, binding then completes automatically",
                )
            }
        }
    }

    /**
     * Adapter-mode diagnostic: the box's network has no default route and no internet, which is
     * expected (binding doesn't require either); log what the host fallback will have to work with.
     */
    private fun logAdapterLink(network: Network) {
        if (!AdapterMode.active) return
        val dhcp = AdapterNetwork.dhcpServer(connectivityManager, network)
        val gateway = AdapterNetwork.defaultGateway(connectivityManager, network)
        log("WiFi: adapter link dhcpServer=${dhcp ?: "none"} defaultGateway=${gateway ?: "none (router-less, expected)"}")
    }

    /**
     * One line per Wi-Fi network Android has up, plus whether the phone can hold two at once. A
     * car link that shares the radio with home Wi-Fi on another channel shows up here as two
     * networks on different frequencies. Never logs names: these logs get attached to bug reports.
     */
    fun logWifiState(whenText: String) {
        try {
            val wifiManager = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? android.net.wifi.WifiManager
            val concurrency =
                if (android.os.Build.VERSION.SDK_INT >= 31) {
                    wifiManager?.isStaConcurrencyForLocalOnlyConnectionsSupported
                } else {
                    null
                }
            val networks =
                connectivityManager.allNetworks.mapNotNull { network ->
                    val caps = connectivityManager.getNetworkCapabilities(network) ?: return@mapNotNull null
                    if (!caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) return@mapNotNull null
                    val frequency = (caps.transportInfo as? android.net.wifi.WifiInfo)?.frequency
                    val role = if (network == boundNetwork.get()) "car" else "other"
                    val internet = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                    "$role ${frequency ?: "?"}MHz internet=$internet"
                }
            log("WiFi: state $whenText - staConcurrencyLocalOnly=$concurrency, wifi networks up: ${networks.ifEmpty { listOf("none") }}")
        } catch (error: Exception) {
            log("WiFi: state $whenText - couldn't read (${error.message})")
        }
    }

    fun release() {
        callback.getAndSet(null)?.let {
            runCatching { connectivityManager.unregisterNetworkCallback(it) }
        }
        if (boundNetwork.getAndSet(null) != null) {
            connectivityManager.bindProcessToNetwork(null)
        }
    }
}
