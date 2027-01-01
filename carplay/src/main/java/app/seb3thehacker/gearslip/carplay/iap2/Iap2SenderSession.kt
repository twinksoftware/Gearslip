package app.seb3thehacker.gearslip.carplay.iap2

import app.seb3thehacker.gearslip.carplay.transport.Iap2LinkChannel
import app.seb3thehacker.gearslip.carplay.util.phoneLanguage
import java.io.IOException
import java.security.SecureRandom

/**
 * iAP2 发送端（iPhone 角色）控制会话：完整走通无线 CarPlay 的 bring-up 序列，
 * 最终从 0x5703 / 0x4301 解析出接收端热点与 AirPlay 端点 —— Phase 1 的 Go/No-Go 交付。
 *
 * 序列（对照 reference/xcertplay Iap2WirelessControlClient 的对端行为）：
 *   0x1D00 → 0x1D01 → 0x1D02（识别）
 *   0xAA00 → 0xAA01 → 0xAA02 → 0xAA03 → 0xAA05（MFi，跳过证书/签名校验）
 *   [配件发来 5 个订阅帧 + 0x6800 StartHID，回 0x6801]
 *   0x5702 → 0x5703（拿热点 SSID/密码/信道）
 *   0x4300 → 0x4301（拿 AirPlay 端口/公钥/无线参数）
 *   0x4E0D + 0x4E0E（通知无线可用与传输标识）
 */
class Iap2SenderSession(
    private val channel: Iap2LinkChannel,
    private val log: (String) -> Unit,
    /** 本机真实蓝牙 MAC（0x4300/0x4E0E 的传输标识与 _carplay-ctrl 广播的 id；真车会校验）。 */
    private val bluetoothMac: String = "02:00:00:00:00:00",
    /** 本机蓝牙名（0x4E09 设备信息）。 */
    private val deviceName: String = "iPhone",
    /**
     * 收到 0x5703（热点凭据）时回调 —— 主控须立即：绑定车机 WiFi + 广播
     * `_carplay-ctrl._tcp`（带真实蓝牙 MAC）。真车（Audi MIB3）流程：
     * 车机在 WiFi 上发现该服务并 `GET /ctrl-int/1/connect` 邀请手机，
     * **邀请被接受后才发 0x4301**；若等到 0x4301 之后才广播则双方互等死锁。
     */
    private val onWifiCredentials: ((WifiConfiguration) -> Unit)? = null,
    /**
     * 0x4301 在 Phase 1 结束后才到达时的回调（车机打开 CarPlay 窗口的晚信号）。
     *
     * 保活泵此前把所有消息都当心跳只记长度：Audi MMI 9310 实测 0x4301 在
     * Phase 1 结束后 **2 分 35 秒**才到（车机侧窗口刚开），被日志吞掉后我们
     * 没有发起 AirPlay 连接，车机等 15 秒无人连入便拆掉整条 RFCOMM——
     * 用户看到的就是「连上之后自动断开」。收到就必须交给主控热更新端点/重试配对。
     */
    private val onEndpointUpdate: ((CarPlayEndpoint) -> Unit)? = null,
    /**
     * 本进程已知的车机热点 SSID（上一轮 0x5703/0x4301 或已成功入网的那个）。
     *
     * 用途：本轮既没拿到 0x5703、8 秒内也没等到 0x4301 时，**不要直接拆链**——
     * 只要手机已经在（或知道）车机热点上，就可以合成 `airPlayPort=0` 的端点，
     * 让主控绑定当前网络后用 mDNS/网关继续等（晚到的 0x4301 仍会热更新端点）。
     * 2026-10-22 奥迪日志：手机第 2 轮起就在车机热点上，却因为「没有凭据」每轮
     * 8 秒自杀一次，把车机侧的邀请窗口反复清零。
     */
    private val knownCarSsid: (() -> String?)? = null,
    /**
     * 仅用于 MFi 挑战长度的按车机持久化记忆（[MfiLengthMemory]）。null = 只用进程内
     * 内存表（单测/纯 JVM），不影响协议流程。
     */
    private val context: android.content.Context? = null,
    /**
     * Adapter mode only: pause between link NORMAL and 0x1D00. The reference sender needed it
     * (IAP2_BOOTSTRAP_DELAY_MS=1000: "keeps the final link ACK separate from StartIdentification").
     */
    private val adapterIdentificationDelayMillis: Long = 1_000L,
) {
    /** 从 0x5703 + 0x4301 解析出的接收端信息。 */
    data class CarPlayEndpoint(
        val ssid: String,
        val passphrase: String,
        val channel: Int,
        val securityType: Int,
        val airPlayPort: Int,
        val deviceIdentifier: String?,
        val publicKey: String?,
        val sourceVersion: String?,
        val ipAddresses: List<String>,
        /**
         * `_airplay._tcp` TXT 的 features 位图（高 32 位已并入）。
         *
         * 关键位：bit38 `HK_PAIRING_AND_ENCRYPT` = 支持 HomeKit 配对/加密。
         * null = 未知（只有 0x4301、没发现 mDNS）——按「需要配对」处理，保持旧行为。
         * 参考实现用它区分三个时代的接收端：pre-HomeKit（CarPlay 210.81，无该位，
         * 只能 `et=NONE` 明文会话 + AES-CTR 屏幕流）/ 支持但可跳过（280 时代）/
         * 强制配对（现代）。2026-10-19 奥迪 4xxx（4851）连不上与这条分类直接相关。
         */
        val advertisedFeatures: Long? = null,
    )

    private var parser = Iap2Csm.Parser()

    /** The [Iap2LinkChannel.restarts] count this handshake runs on. */
    private var linkRestarts = 0

    private class LinkRestarted : IOException("the car started the link over")

    private fun checkNotRestarted() {
        if (channel.restarts != linkRestarts) throw LinkRestarted()
    }

    /** 刚解析、尚未分类的帧（到达顺序）。 */
    private val receivedFrames = ArrayDeque<Iap2Csm.Frame>()

    /**
     * [expectOrNull] 等待期间取到的「非预期」帧暂存区；[recvFrame] 优先从这里取。
     *
     * **必须与 [receivedFrames] 分开**：两者若混用，expectOrNull 把非目标帧塞回
     * 它自己下一轮优先读取的队列，就会同一帧反复取出—记录—塞回形成活锁
     * （2026-10-18 实测：车机 bring-up 期间发 0x5000 StartNowPlayingUpdates，
     * 日志以 ~1000 行/秒刷屏直到等待超时）。
     */
    private val pendingFrames = ArrayDeque<Iap2Csm.Frame>()

    /** 暂存区上限：车机订阅类消息可能在长等待期间持续到达，无上限会吃内存。 */
    private val maxPendingFrames = 256
    private var pendingOverflowLogged = false

    private val random = SecureRandom()

    /** 0x5703 解析结果（保活期间车机重发 0x5702 时需重新应答）。 */
    @Volatile
    private var wifi: WifiConfiguration? = null

    /** 最近一次晚到 0x4301 的端点指纹（车机周期重发相同内容时不重复打详情）。 */
    private var lastLateStartSessionSignature: Int? = null

    /**
     * 0x1D01 参数 6：车机声明「它可发送」的消息 ID 清单。
     * 用它判断 0x6800 (StartHID) / 0x4301 是否真的会来——声明里没有就不该盲等：
     * 奥迪实测只声明 0x5703/0xea03，旧流程因此在 0x4301 上空等 10s、StartHID 上空等 2s。
     */
    private var accessorySendIds: Set<Int> = emptySet()

    /** 0x1D01 参数 7：车机声明「它可接收」的消息 ID 清单。 */
    private var accessoryReceiveIds: Set<Int> = emptySet()

    /** 识别帧是否真的带了接收清单（空清单与「未提供」必须区分）。 */
    private var receiveListDeclared = false

    /**
     * 车机画像的 WiFi 代际判定（[ReceiverProfile.classify] 的输出，0x1D01 到达时算一次）。
     * WiFi 凭据交换的分派**只认它**，不要再用「清单里有没有 0x5702」直接判：
     * 奥迪 MMI 3315 的清单（发 2 项/收 5 项）不含 0x5702，但它实际完整支持
     * 0x5702→0x5703，且**要靠收到 0x5702 才把 AirPlay 服务拉起来**——按清单硬拦
     * 会走进「端口 7000 全程 ECONNREFUSED」的死局（2026-10-22 真车日志定谳）。
     */
    private var wifiGen: ReceiverProfile.WifiGen = ReceiverProfile.WifiGen.UNKNOWN

    /**
     * 车机链路代际（[ReceiverProfile.linkGenerationOf]，0x1D01 到达时算一次）。
     * CLASSIC_MIB3（奥迪 DELPHI 真车）= detect 后忽略 marker；
     * EVENT_LINK（其余/未知）= 按阈值升级控制通道协商。详见 [ReceiverProfile]。
     */
    var linkGeneration: ReceiverProfile.LinkGeneration = ReceiverProfile.LinkGeneration.EVENT_LINK
        private set

    /** 车机是否声明会发某消息；null = 未提供清单（未知，按保守策略等待）。 */
    private fun accessoryDeclaresSend(messageId: Int): Boolean? = if (accessorySendIds.isEmpty()) null else messageId in accessorySendIds

    /** 车机是否声明能收某消息；null = 未提供清单（未知，按保守策略继续）。 */
    private fun accessoryDeclaresReceive(messageId: Int): Boolean? = if (!receiveListDeclared) null else messageId in accessoryReceiveIds

    private companion object {
        /** How long a car may say nothing at all before this connection is given up. */
        const val SILENT_CAR_MS = 8_000L

        /** 等 StartHID 的窗口：xcertplay 会发（订阅后立即到），DiPlay 不发。 */
        const val HID_WAIT_NANOS = 2_000_000_000L

        /**
         * 等 0x4301 的短窗口（声明会发的测试台毫秒级应答；没声明的车机直接跳过）。
         * 只在「车机没给声明清单」时才会用满窗口——从 10s 收到 3s：真车整个
         * bring-up 只有几十秒预算，且实测应答都在毫秒级。
         */
        const val START_SESSION_WAIT_NANOS = 3_000_000_000L

        /**
         * 等 0x5703 的窗口。**短**：奥迪 MMI 3315 八轮实测 0x5702→0x5703 应答
         * 122/136/166/166/198/246/266/368ms，1.5s 有 4 倍余量；对不支持旧协议的
         * 车机（BMW iD9 走 NEW 分支压根不发）这一等也只是 1.5s，不拖累 bring-up。
         */
        const val WIFI_CONFIG_WAIT_NANOS = 1_500_000_000L

        /**
         * 新协议车机（没有 0x5703，AP 信息只在 0x4301 里）的等待窗口。
         * 这类车机必须先把热点信息给手机，手机才可能入网——窗口太短等于直接判死；
         * BMW iD9 实测整个 bring-up 在 10 秒量级，给 8 秒。
         */
        const val START_SESSION_WAIT_NEW_PROTOCOL_NANOS = 8_000_000_000L

        /**
         * 已知「静默过」的档位重试窗口。首次试探保留原窗口（可能是慢车机），
         * 但已经失败过一次的档位没必要再等满 6 秒——真 iPhone 应答在 100ms 级。
         */
        const val MFI_SILENT_RETRY_WINDOW_MS = 1_500L

        /** A Bolt needs one restart; more than this means the car isn't getting anywhere. */
        const val MAX_LINK_RESTARTS = 3

        /** 挑战档位（长度, 首次试探窗口）：顺序与窗口由 DiPlay/Audi 双端实测决定。 */
        private val MFI_ATTEMPTS = listOf(32 to 3_000L, 20 to 6_000L, 16 to 3_000L)

        /** 真车系接收端特征（0x1D01 name/model/manufacturer 子串，小写比对）。 */
        private val LEGACY_RECEIVER_MARKERS = listOf("audi", "delphi", "mib", "harman", "porsche")

        /** Adapter mode waits on the link only (~100 days; avoids nanoTime overflow). */
        const val ADAPTER_NO_DEADLINE_NANOS = 100L * 24 * 3_600 * 1_000_000_000L

        /** Adapter-mode MFi challenge order: the smartBox answers 20 B (reference field result). */
        private val ADAPTER_MFI_ORDER = listOf(20, 32, 16)
    }

    private fun isPlaceholderProtocol(name: String): Boolean = name.trimEnd('\u0000').endsWith(".noprotocol", ignoreCase = true)

    /** 从 0x1D01 提取接收端身份文本（name/model/manufacturer 小写拼接）——MFi 挑战长度选择用。 */
    private fun identityText(frame: Iap2Csm.Frame): String {
        val params = Iap2Csm.parseParams(frame.body).associateBy { it.id }
        return listOfNotNull(
            params[0]?.value?.asStringOrEmpty(),
            params[1]?.value?.asStringOrEmpty(),
            params[2]?.value?.asStringOrEmpty(),
        ).joinToString(" ").lowercase()
    }

    /** The car took the Bluetooth connection and then sent nothing at all. */
    class SilentCarException : IOException("the car took the connection but sent nothing")

    fun run(timeoutMillis: Long = 60_000L): CarPlayEndpoint {
        if (channel.adapterMode) return runAdapter()
        val readyDeadline = System.nanoTime() + timeoutMillis * 1_000_000L
        channel.allowPeerRestart(true)
        try {
            // A car that answers does so within a second, and one that says nothing for a few
            // seconds said nothing for a whole minute either, 13 times out of 13 (2023 Bolt).
            var ready = channel.awaitReady(minOf(SILENT_CAR_MS, timeoutMillis))
            if (!ready && channel.isAlive) {
                if (!channel.heardFromPeer) throw SilentCarException()
                ready = channel.awaitReady(remainingMillis(readyDeadline))
            }
            if (!ready) {
                throw IOException("iAP2 link negotiation timed out")
            }
            while (true) {
                try {
                    return runHandshake(System.nanoTime() + timeoutMillis * 1_000_000L)
                } catch (_: LinkRestarted) {
                    if (channel.restarts > MAX_LINK_RESTARTS) throw IOException("the car keeps starting the link over")
                    log("iap2 the car started the link over - running the handshake again on the new link")
                    resetForRestart()
                    // Messages are cut to the size the car's new link table allows, so wait for it.
                    if (!channel.awaitReady(SILENT_CAR_MS)) throw IOException("the car didn't open the link again")
                }
            }
        } finally {
            channel.allowPeerRestart(false)
        }
    }

    private fun resetForRestart() {
        linkRestarts = channel.restarts
        parser = Iap2Csm.Parser()
        receivedFrames.clear()
        pendingFrames.clear()
        greetingsSent = false
        lastLateStartSessionSignature = null
        accessorySendIds = emptySet()
        accessoryReceiveIds = emptySet()
        receiveListDeclared = false
    }

    private fun runHandshake(deadline: Long): CarPlayEndpoint {
        log("iap2 link ready peerMaxControl=${channel.peerMaxControlPayload()}")

        // ---- 识别 ----
        send(Iap2MessageIds.START_IDENTIFICATION)
        val identification = expect(Iap2MessageIds.IDENTIFICATION_INFORMATION, deadline)
        logIdentification(identification)
        send(Iap2MessageIds.IDENTIFICATION_ACCEPTED)
        log("iap2 tx=0x1d02 identification-accepted")

        // EA 协议解析（启动时机见下方 MFi 完成后——2026-10-11 DiPlay 实测：
        // 认证前发 0xEA00 会让测试台状态机停摆，不再回 0xAA01；奥迪对此不敏感）
        // GM cars list a placeholder, com.gm.noprotocol. An iPhone opens an accessory channel only
        // when an app needs one, and no app needs this one.
        val eaProtocols =
            parseEaProtocols(identification).filterNot { (_, name) ->
                isPlaceholderProtocol(name).also { if (it) log("iap2 EA protocol $name is a placeholder - not opening it") }
            }

        // ---- MFi（跳过校验：0xAA05 自报成功）----
        val identityText = identityText(identification)
        val legacyCar = LEGACY_RECEIVER_MARKERS.any { identityText.contains(it) }
        if (legacyCar) {
            log("iap2 identified as real car ($identityText) - MFi prefers 20B (real iPhone capture length; 32B unstable on real cars)")
        }
        send(Iap2MessageIds.MFI_REQUEST_CERTIFICATE)
        val certificate = expectCertificate(deadline)
        log("iap2 rx=0xaa01 certificate bytes=${certificate.body.size} (verification skipped)")
        // 挑战长度按接收端身份选择（2026-10-11 奥迪字节级实测修正）：
        //  - 真车系（Audi/Delphi MIB 等）：**20B 首试**。真 iPhone 实录（carplay-wifi-extractor
        //    client）与参考实现发送端都用 20B；奥迪对 20B 秒答。32B 先行会导致车机
        //    ACK 挑战帧后**整段静默**（不回 ACK、不回应答，会话变僵尸）——本日多轮实测，
        //    32B→20B 的会话全部卡死，20B→（记忆命中）的会话全部秒通。
        //  - 测试台 DiPlay（Carlinkit AuthV3 EC 身份）：**只接受精确 32B**，长度不符直接断链。
        // 全部无应答也不中止——我们不校验签名（0xAA05 自报），由 0x5702 是否应答判定放行。
        // The certificate's key type says which chip the car has, so it outranks the name list above.
        val certificateLength = MfiLengthMemory.lengthForCertificate(certificate.body)
        log("iap2 MFi challenge length by certificate key: ${certificateLength?.let { "${it}B" } ?: "unknown key type"}")
        runMfiChallenge(
            deadline,
            prefer20First = legacyCar,
            receiverKey = identityText,
            certificateLength = certificateLength,
        )
        send(Iap2MessageIds.MFI_AUTHENTICATION_SUCCEEDED)
        log("iap2 tx=0xaa05 authentication-succeeded (self-reported)")

        // ---- 设备状态问候（须紧跟 0xAA05：车机据此判定 accessory 就绪）----
        sendDeviceStateGreetings()

        // ---- EA 会话启动（MFi 认证完成后）----
        // 奥迪 0x1D01 声明 de.audi.mmicconnectdatatransfer / com.audi.cpp.eadata0/1
        // 三个 EA 协议；触摸 HID 相关数据经 EA 会话。认证前发送会噎死 DiPlay（见上）。
        for ((protocolId, name) in eaProtocols) {
            sendFireAndForget(
                Iap2MessageIds.EA_OPEN_SESSION,
                // param 1 = EA 协议名（UTF-8 字符串）；发成协议号时车机不回 0xEA03
                Iap2Csm.u8(0, protocolId) + Iap2Csm.string(1, name),
            )
            log("iap2 tx=0xea00 startEASession protocol=$protocolId name=$name")
        }
        // EA 会话状态（0xEA03）：短窗口确认，避免挤占后续 0x5703 的等待时间。
        if (eaProtocols.isNotEmpty() &&
            accessoryDeclaresSend(Iap2MessageIds.EA_SESSION_STATUS) != false
        ) {
            val status =
                expectOrNull(
                    Iap2MessageIds.EA_SESSION_STATUS,
                    wifiRescueDeadline(deadline, 500L),
                )
            if (status != null) {
                log("iap2 rx=0xea03 EA session opened (${status.body.size}B)")
            } else {
                log("iap2 0xea03 not received (EA session unconfirmed) - continuing WiFi exchange")
            }
        }

        // ---- 订阅与 HID：0x6800 是可选步骤 ----
        // xcertplay 在订阅后发 StartHID；DiPlay 删掉了这一步（订阅完直接等 0x5702）。
        // 因此这里只短暂等待：收到 0x6800 就应答 0x6801，2 秒内没等到就直接继续。
        awaitOptionalHid(deadline)

        // ---- WiFi 配置交换（两代协议）----
        // 旧协议（0x5702 → 0x5703）：手机请求，车机回 AP 明文。
        // 新协议（0x4300 → 0x4301）：**AP 信息由 0x4301 自带**（Addendum 新版的
        // WirelessCarPlayParams），BMW iD9 走这条。
        //
        // 分派依据 = [ReceiverProfile.wifiGen]，**不是**「清单里有没有声明 0x5702」：
        //  - NEW（两清单均 10+ 项仍无 0x57xx，BMW iD9 形态）→ 跳过 0x5702；
        //  - LEGACY（清单明写 0x5702/0x5703）→ 发；
        //  - UNKNOWN（清单稀疏或缺声明）→ **也发**。
        // UNKNOWN 必须发的实据（2026-10-22 奥迪 MMI 3315 真车日志）：它的可收清单
        // 只有 5 项、不含 0x5702，可是同一天同一台车，旧版本发 0x5702 后 122~368ms
        // 就回 0x5703、入网 30ms 后 AirPlay 7000 端口即可连通；而按「清单没声明就跳过」
        // 的那一版，4 轮会话一次 0x5702 都没发，车机 AirPlay 服务**始终没起来**
        // （45 次连接全部 ECONNREFUSED，_airplay._tcp 也没广播）。
        // 清单是「可实现的能力声明」，不完整的清单不能反证「不支持」——参考实现与
        // xcertplay 的车机侧都把 0x5702 列进无线清单，说明规范要求声明，但现实车机
        // 常漏写；车机对未声明消息照常 ACK（同日日志：0x4e0d/0x4e0b/0x4e0e 三条不在
        // 清单里，车机逐条 ack 到位）。
        val declaresReceiveWifi =
            accessoryDeclaresReceive(Iap2MessageIds.REQUEST_ACCESSORY_WIFI_CONFIGURATION)
        val declaresSendWifi = accessoryDeclaresSend(Iap2MessageIds.ACCESSORY_WIFI_CONFIGURATION)
        val legacyWifiExchange = wifiGen != ReceiverProfile.WifiGen.NEW
        if (!legacyWifiExchange) {
            log(
                "iap2 receiver profile is NEW (BMW iD9 style) - skipping 0x5702, AP info comes from 0x4301" +
                    " (lists declare rx=${declaresReceiveWifi ?: "unknown"} tx=${declaresSendWifi ?: "unknown"})",
            )
        } else if (declaresReceiveWifi == false || declaresSendWifi == false) {
            log(
                "iap2 lists don't declare 0x5702/0x5703 (rx=${declaresReceiveWifi ?: "unknown"} " +
                    "tx=${declaresSendWifi ?: "unknown"}) but profile is $wifiGen - still sending 0x5702" +
                    " (incomplete lists don't prove \"unsupported\"; head units usually handle undeclared messages)",
            )
        }
        val wifiFromExchange: WifiConfiguration? =
            if (!legacyWifiExchange) {
                null
            } else {
                send(Iap2MessageIds.REQUEST_ACCESSORY_WIFI_CONFIGURATION)
                // 0x5703 分段等待：先重发问候、再重发 0x5702，最后才放弃走 0x4300/0x4301。
                var wifiConfiguration =
                    expectOrNull(
                        Iap2MessageIds.ACCESSORY_WIFI_CONFIGURATION,
                        wifiRescueDeadline(deadline, 1_500L),
                    )
                if (wifiConfiguration == null) {
                    sendDeviceStateGreetings(force = true)
                    log("iap2 0x5703 not received in 1.5s - resending device state greetings, still waiting")
                    wifiConfiguration =
                        expectOrNull(
                            Iap2MessageIds.ACCESSORY_WIFI_CONFIGURATION,
                            wifiRescueDeadline(deadline, 1_300L),
                        )
                }
                if (wifiConfiguration == null) {
                    send(Iap2MessageIds.REQUEST_ACCESSORY_WIFI_CONFIGURATION)
                    log("iap2 0x5702 resent once (first got link ACK only)")
                    wifiConfiguration =
                        expectOrNull(Iap2MessageIds.ACCESSORY_WIFI_CONFIGURATION, deadline)
                }
                if (wifiConfiguration == null) {
                    log(
                        "iap2 0x5703 still missing after 3-stage rescue (greetings/0x5702 resend) - " +
                            "switching to 0x4300/0x4301 (new protocol carries AP info)",
                    )
                    null
                } else {
                    // 显式断言：上面按分段等待赋值过 3 次，避免依赖 var 的智能转换
                    val parsed = parseWifiConfiguration(wifiConfiguration!!)
                    log(
                        "iap2 rx=0x5703 ssid=${parsed.ssid} channel=${parsed.channel} " +
                            "security=${parsed.securityType} psk=${if (parsed.passphrase.isEmpty()) "(empty)" else "***"}",
                    )
                    // 真车死锁解药（参考实现实证）：车机在 WiFi 网络上发现手机的
                    // _carplay-ctrl._tcp 后主动发 GET /ctrl-int/1/connect 邀请，**邀请成功才发 0x4301**。
                    // 因此这里必须立即通知主控绑 WiFi + 广播 ctrl（带真实蓝牙 MAC 作 TXT id）。
                    onWifiCredentials?.invoke(parsed)
                    parsed
                }
            }

        // ---- 设备状态问候（0x4E0D/0x4E0A/0x4E09/0x4E0B → 0x4300）----
        // Audi MIB3 实测：缺这批消息时，车机对 0x4300 只回链路 ACK、不出 0x4301。
        // 幂等：0x5703 等待期间可能已提前发过（见 wifiRescueDeadline 处）。
        sendDeviceStateGreetings()

        // ---- CarPlay 会话启动 ----
        // 两种对端形态：
        //  - 测试台 DiPlay/部分车厂：收 0x4300 后回 0x4301（含 AirPlay 端口/IP/公钥）
        //  - Audi MIB3：识别清单只声明发送 0x5703/0xea03，**不认 0x4300、不发 0x4301**；
        //    AirPlay 端点走 WiFi 上的 mDNS（_airplay._tcp）。因此 0x4301 只给短窗口，
        //    超时返回无端点的 CarPlayEndpoint，由主控 mDNS 合成。
        // 0x4300 同样发后不管：2026-10-11 12:52 轮实测车机曾对它停止 ACK
        // （事件通道 SYN 洪水把它打懵的时段），链路看门狗险些再次自杀。
        sendFireAndForget(
            Iap2MessageIds.CARPLAY_AVAILABILITY,
            Iap2Csm.group(1, Iap2Csm.u8(0, 1), Iap2Csm.string(1, bluetoothMac)),
        )
        // 车机声明里没有 0x4301 就直接跳过等待（Audi 实测每轮白等 10s）：
        // 真 iPhone 对这类车机也不等——AirPlay 端点经 mDNS/网关合成。
        val declaresStartSession = accessoryDeclaresSend(Iap2MessageIds.CARPLAY_START_SESSION)
        // 没拿到 0x5703（新协议车机）时，0x4301 是**唯一**的 AP 信息来源——窗口给足；
        // 真有 0x5703 的旧协议车机保持 3 秒短窗口（应答都在毫秒级）。
        val startSessionWindow =
            if (wifiFromExchange == null) START_SESSION_WAIT_NEW_PROTOCOL_NANOS else START_SESSION_WAIT_NANOS
        var startSession: Iap2Csm.Frame? = null
        if (declaresStartSession == false) {
            log("iap2 head unit didn't declare sending 0x4301 - skipping wait (AirPlay endpoint via mDNS/gateway)")
        } else {
            // 车机可能只发 0x4301 而完全不回答 0x5702：发送后先等一轮，
            // 若这段时间里 0x4301 先到了（新协议的正常顺序），直接采用。
            startSession =
                expectOrNull(
                    Iap2MessageIds.CARPLAY_START_SESSION,
                    minOf(deadline, System.nanoTime() + startSessionWindow),
                )
        }
        val endpoint =
            if (startSession != null) {
                parseStartSession(startSession, wifiFromExchange)
            } else {
                // 不能断言「该车机不发」：Audi MMI 9310 声明会发、也确实发，只是晚到
                // 2 分 35 秒（2026-10-18 日志）。措辞必须保留「稍后可能补发」的预期，
                // 否则排查时会被这句话误导成「这条路对本车不通」。
                log(
                    if (declaresStartSession == true) {
                        "iap2 0x4301 not received within ${startSessionWindow / 1_000_000_000}s window" +
                            " (head unit declared it - may arrive later; receipt during keep-alive re-triggers pairing) - " +
                            "using mDNS/gateway for now"
                    } else {
                        "iap2 0x4301 not received (head unit didn't declare it; AirPlay endpoint via mDNS _airplay._tcp)"
                    },
                )
                if (wifiFromExchange != null) {
                    // 有 0x5703 的凭据、只是 0x4301 没到：端点交给 mDNS/网关合成
                    CarPlayEndpoint(
                        ssid = wifiFromExchange.ssid,
                        passphrase = wifiFromExchange.passphrase,
                        channel = wifiFromExchange.channel,
                        securityType = wifiFromExchange.securityType,
                        airPlayPort = 0,
                        deviceIdentifier = null,
                        publicKey = null,
                        sourceVersion = null,
                        ipAddresses = emptyList(),
                    )
                } else {
                    // 无 0x5703。三级兜底，前两级都不拆链：
                    // ① 已知热点（上一轮拿过/已入网过，2026-10-22 奥迪：第 2 轮起手机已在
                    //    车机热点上，空端点会让主控走 mDNS/网关，0x4301 晚到仍热更新）
                    val fallback = credentiallessEndpoint(knownCarSsid?.invoke())
                    if (fallback != null) {
                        log(
                            "iap2 no new credentials - continuing with known hotspot \"${fallback.ssid}\"" +
                                " (bind current network then mDNS/gateway; a late 0x4301 hot-updates the endpoint), keeping link",
                        )
                        fallback
                    } else if (declaresStartSession == true) {
                        // ② 新协议车机（GM/Cinemo、BMW iD9 同族：无 0x5702/0x5703，AP 信息只在
                        //    0x4301 里）声明会发但窗口内未到。凯迪拉克 CT5 实测（2026-10-21 日志）：
                        //    8s 窗口全空、拆链后 6 轮循环车机始终静默；但真 iPhone 忘掉热点仍能
                        //    无线连上——车机会发 0x4301（凭据经蓝牙推送），只是晚发/等前置条件。
                        //    奥迪 MMI 9310 先例：Phase 1 结束后 2 分 35 秒才发。**不拆链**：
                        //    返回空端点，主控进入等待态；晚到 0x4301 由保活泵经
                        //    handleLateStartSession → onEndpointUpdate 重新触发配对。
                        log(
                            "iap2 0x4301 missed window but head unit declared it - keeping link, empty endpoint, entering keep-alive; " +
                                "a late 0x4301 will re-trigger pairing (Audi MMI 9310 precedent: 2 min 35 s)",
                        )
                        CarPlayEndpoint(
                            ssid = "",
                            passphrase = "",
                            channel = 0,
                            securityType = 0,
                            airPlayPort = 0,
                            deviceIdentifier = null,
                            publicKey = null,
                            sourceVersion = null,
                            ipAddresses = emptyList(),
                        )
                    } else {
                        // ③ 一点线索都没有（连 SSID 都不知道、车机也没承诺），继续等只会空转。
                        throw IOException(
                            "No head unit hotspot credentials: neither 0x5702 nor 0x4301 gave AP info this round, " +
                                "and no known car hotspot in this process (re-select this phone on the head unit first)",
                        )
                    }
                }
            }
        if (startSession != null) {
            log(
                "iap2 rx=0x4301 airPlayPort=${endpoint.airPlayPort} " +
                    "device=${endpoint.deviceIdentifier} publicKey=${endpoint.publicKey?.take(16)}… " +
                    "srcvers=${endpoint.sourceVersion} ips=${endpoint.ipAddresses}",
            )
        }

        // 真机顺序：0x4301 之后回 0x4E0E（传输标识确认）。
        // Audi 实测：车机对该消息**接受但从不 ACK**（其余包毫秒级 ACK）——必须发后不管，
        // 否则重传看门狗在 +20s 把整条蓝牙链路杀掉（EA 会话/触摸载体随之丢失）。
        // With the transport id too, as the adapter burst sends it: the 320.17 receiver in a
        // "phonelink" head unit never ACKed the MAC-only form and reset its iAP2 link ~5 s later,
        // every session (2026-12-10), then its AirPlay side wound down and died ~40 s in.
        sendTransportIdentifier()
        log("iap2 0x4e0d/0x4e0e/0x4300 - Phase 1 done: got hotspot credentials and (possibly) AirPlay endpoint")

        // 后续（Phase 2）：加入热点 → mDNS 解析 _airplay._tcp → AirPlay 主会话。
        // 0x5703 缺席时 AP 信息来自 0x4301（已并入 endpoint）——保活期车机重发
        // 0x5703/0x4301 都要用它解析，不能留空。
        // 空端点（声明会发 0x4301 但窗口内未到）必须保持 wifi=null：否则保活期
        // parseStartSession 的 `ap = wifi ?: fromSession` 会用空凭据覆盖晚到 0x4301
        // 自带的 AP 信息，把唯一的凭据来源丢掉。
        if (endpoint.ssid.isNotEmpty()) {
            this.wifi =
                wifiFromExchange ?: WifiConfiguration(
                    ssid = endpoint.ssid,
                    passphrase = endpoint.passphrase,
                    channel = endpoint.channel,
                    securityType = endpoint.securityType,
                )
        }
        return endpoint
    }

    /**
     * Adapter-mode control session, ported from the field-tested reference sender
     * (Carlinkit path, smartBox-136F):
     * 0x1D00 → 0x1D01 → 0x1D02+0xAA00 → 0xAA01 → 0xAA02(20 B) → 0xAA03 → 0xAA05+0x5702 → 0x5703
     * → 0x4E0A/0x4E0B/0x4E0D/0x4E0E/0x4300. No deadlines: the box ends the link itself (it drops
     * Bluetooth after AirPlay's disableBluetooth), so this never times out on its own.
     */
    private fun runAdapter(): CarPlayEndpoint {
        val noDeadline = System.nanoTime() + ADAPTER_NO_DEADLINE_NANOS
        while (!channel.awaitReady(60_000L)) {
            if (!channel.isAlive) throw IOException("iAP2 link closed before the adapter finished link negotiation")
            log("ADAPTER: still waiting for the adapter's SYN / ACK (link held open)")
        }
        log(
            "ADAPTER: iap2 link ready peerMaxControl=${channel.peerMaxControlPayload()} - " +
                "waiting $adapterIdentificationDelayMillis ms before 0x1D00",
        )
        if (adapterIdentificationDelayMillis > 0) {
            try {
                Thread.sleep(adapterIdentificationDelayMillis)
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
                throw IOException("interrupted before 0x1D00")
            }
        }
        if (!channel.isAlive) throw IOException("iAP2 link closed before 0x1D00")

        send(Iap2MessageIds.START_IDENTIFICATION)
        log("ADAPTER: tx=0x1d00 StartIdentification")
        val identification = adapterExpect(Iap2MessageIds.IDENTIFICATION_INFORMATION, noDeadline)
        logIdentification(identification)
        send(Iap2MessageIds.IDENTIFICATION_ACCEPTED)
        send(Iap2MessageIds.MFI_REQUEST_CERTIFICATE)
        log("ADAPTER: tx=0x1d02 identification-accepted + 0xaa00 request certificate")
        val certificate = adapterExpect(Iap2MessageIds.MFI_CERTIFICATE, noDeadline)
        log("ADAPTER: rx=0xaa01 certificate bytes=${certificate.body.size} (verification skipped)")
        // The reference: "the smartBox answers 20 B" - 20 first whatever MfiLengthMemory says
        runMfiChallenge(noDeadline, receiverKey = identityText(identification), forcedOrder = ADAPTER_MFI_ORDER)
        send(Iap2MessageIds.MFI_AUTHENTICATION_SUCCEEDED)
        send(Iap2MessageIds.REQUEST_ACCESSORY_WIFI_CONFIGURATION)
        log("ADAPTER: tx=0xaa05 authentication-succeeded + 0x5702 request Wi-Fi configuration (no greetings first, no 0x6800 wait)")

        val wifiFrame = adapterExpect(Iap2MessageIds.ACCESSORY_WIFI_CONFIGURATION, noDeadline)
        val wifiConfiguration = parseWifiConfiguration(wifiFrame)
        this.wifi = wifiConfiguration
        log(
            "ADAPTER: rx=0x5703 ssid=${wifiConfiguration.ssid} channel=${wifiConfiguration.channel} " +
                "security=${wifiConfiguration.securityType} psk=${if (wifiConfiguration.passphrase.isEmpty()) "(empty)" else "***"}" +
                " - starting Wi-Fi join now, Bluetooth bootstrap continues",
        )
        // Queue the burst first (non-blocking), then hand off: the join starts while BT continues.
        sendAdapterBurst()
        onWifiCredentials?.invoke(wifiConfiguration)

        // 0x4301 may or may not come (the box's 0x1D01 declares only 0x5703); a later one is
        // handled by the keep-alive pump, a second 0x5703 is only logged there (no second burst).
        val startSession =
            if (accessoryDeclaresSend(Iap2MessageIds.CARPLAY_START_SESSION) == false) {
                log("ADAPTER: adapter doesn't declare 0x4301 - AirPlay endpoint via known SSID / mDNS / gateway")
                null
            } else {
                val received = expectOrNull(Iap2MessageIds.CARPLAY_START_SESSION, System.nanoTime() + START_SESSION_WAIT_NANOS)
                if (received == null) {
                    log("ADAPTER: no 0x4301 within ${START_SESSION_WAIT_NANOS / 1_000_000_000}s - using mDNS / gateway")
                }
                received
            }
        val endpoint =
            if (startSession != null) {
                parseStartSession(startSession, wifiConfiguration).also {
                    log("ADAPTER: rx=0x4301 airPlayPort=${it.airPlayPort} ips=${it.ipAddresses}")
                }
            } else {
                CarPlayEndpoint(
                    ssid = wifiConfiguration.ssid,
                    passphrase = wifiConfiguration.passphrase,
                    channel = wifiConfiguration.channel,
                    securityType = wifiConfiguration.securityType,
                    airPlayPort = 0,
                    deviceIdentifier = null,
                    publicKey = null,
                    sourceVersion = null,
                    ipAddresses = emptyList(),
                )
            }
        log("ADAPTER: Bluetooth bootstrap done - RFCOMM held open until the adapter drops it")
        return endpoint
    }

    /** Adapter-mode device-state burst after 0x5703, in the reference/iPhone order. */
    private fun sendAdapterBurst() {
        val transportId = AdapterTransportId.get(context)
        val language = phoneLanguage()
        send(Iap2MessageIds.DEVICE_LANGUAGE_UPDATE, Iap2Csm.string(0, language))
        val nowMillis = System.currentTimeMillis()
        val timezoneMinutes =
            java.util.TimeZone
                .getDefault()
                .getOffset(nowMillis) / 60_000
        send(
            Iap2MessageIds.DEVICE_TIME_UPDATE,
            Iap2Csm.param(0, u64Bytes(nowMillis / 1000L)) + Iap2Csm.u16(1, timezoneMinutes and 0xFFFF),
        )
        send(Iap2MessageIds.WIRELESS_CARPLAY_UPDATE, Iap2Csm.u8(0, 1))
        send(
            Iap2MessageIds.DEVICE_TRANSPORT_IDENTIFIER,
            Iap2Csm.string(0, bluetoothMac) + Iap2Csm.string(1, transportId),
        )
        send(
            Iap2MessageIds.CARPLAY_AVAILABILITY,
            Iap2Csm.group(1, Iap2Csm.u8(0, 1), Iap2Csm.string(1, bluetoothMac)),
        )
        log(
            "ADAPTER: tx burst 0x4e0a(lang=$language) 0x4e0b(tz=${timezoneMinutes}min) 0x4e0d(available=1) " +
                "0x4e0e(bt=$bluetoothMac udid=$transportId) 0x4300",
        )
    }

    private fun adapterExpect(
        messageId: Int,
        deadline: Long,
    ): Iap2Csm.Frame =
        expectOrNull(messageId, deadline)
            ?: throw IOException("iAP2 link closed while waiting for 0x${messageId.toString(16)} (adapter mode)")

    /**
     * Phase 2 过渡：bring-up 完成后保持链路打开，持续记录配件发来的控制消息
     * （如 0x4E0E 后重发的 0x5703、位置请求 0xFFFA 等），直到链路断开。
     * 真实无线 CarPlay 中这条控制通道与 AirPlay 会话并存于整个连接生命周期。
     */
    fun pumpIncomingForever() {
        log("SESSION keep-alive (link held open, logging accessory messages)")
        // 同一消息 ID 连续到达时限流：车机进入媒体播放后会周期性发 NowPlaying 更新，
        // 逐条打日志会把文件日志撑爆（文件超 2MB 直接删，等于丢掉真正有用的上下文）。
        var lastLoggedId = -1
        var repeatCount = 0
        while (true) {
            val frame = recvFrame(30_000L)
            if (frame == null) {
                if (!channel.isAlive) break
                continue
            }
            // 生命周期消息必须先于日志限流处理：0x4301 可能作为「车机刚打开 CarPlay
            // 窗口」的晚信号在 Phase 1 之后才到。若跟着限流逻辑走，它要么被当成
            // keep-alive 只记长度，要么因与上一条同 ID 被 continue 掉——两种都等于
            // 丢弃（2026-10-18 Audi MMI 9310「连上后 15 秒自动断开」的根因）。
            if (frame.messageId == Iap2MessageIds.CARPLAY_START_SESSION) {
                handleLateStartSession(frame)
            }
            if (frame.messageId == lastLoggedId) {
                repeatCount++
                if (repeatCount % 100 != 0) continue
            } else {
                if (repeatCount >= 99) {
                    log("iap2 previous 0x${lastLoggedId.toString(16)} repeated ${repeatCount + 1} times (rate-limited)")
                }
                lastLoggedId = frame.messageId
                repeatCount = 0
            }
            log(
                "iap2 rx=0x${frame.messageId.toString(16).padStart(4, '0')} " +
                    "(${Iap2MessageIds.nameOf(frame.messageId)}) keep-alive bytes=${frame.body.size}",
            )
        }
        log("SESSION keep-alive ended (link closed)")
    }

    /**
     * 保活期间收到 0x4301：解析成端点交给主控（配对窗口内热更新，或上一轮失败后重走）。
     * 没有 0x5703 缓存时（新协议车机：BMW iD9 只有 0x4301）AP 信息直接从 0x4301 的
     * 无线组解析——这正是这类车机唯一的凭据来源，不能像旧代码那样「无 0x5703 就忽略」。
     */
    private fun sendTransportIdentifier() {
        sendFireAndForget(
            Iap2MessageIds.DEVICE_TRANSPORT_IDENTIFIER,
            Iap2Csm.string(0, bluetoothMac) + Iap2Csm.string(1, AdapterTransportId.get(context)),
        )
    }

    private fun handleLateStartSession(frame: Iap2Csm.Frame) {
        val endpoint = parseStartSession(frame, wifi)
        if (wifi == null && endpoint.ssid.isNotEmpty()) {
            wifi =
                WifiConfiguration(
                    ssid = endpoint.ssid,
                    passphrase = endpoint.passphrase,
                    channel = endpoint.channel,
                    securityType = endpoint.securityType,
                )
            log("iap2 0x4301 carries AP info: ssid=${endpoint.ssid} - cached for later 0x5703/0x4301 reuse")
        }
        if (endpoint.ssid.isEmpty()) {
            log("iap2 rx=0x4301 (late) - no SSID parsed from wireless group, ignoring")
            return
        }
        // 车机可能周期性重发同一份 0x4301：详情只在端点变化时打，避免刷日志。
        if (endpoint.hashCode() != lastLateStartSessionSignature) {
            lastLateStartSessionSignature = endpoint.hashCode()
            log(
                "iap2 rx=0x4301 (late, after Phase 1) airPlayPort=${endpoint.airPlayPort} " +
                    "device=${endpoint.deviceIdentifier} publicKey=${endpoint.publicKey?.take(16)}… " +
                    "srcvers=${endpoint.sourceVersion} ips=${endpoint.ipAddresses}" +
                    " - handing to controller to hot-update endpoint/retry pairing",
            )
        }
        onEndpointUpdate?.invoke(endpoint)
    }

    // ---- 帧收发 ----

    /**
     * MFi 挑战应答：按「对端可接受的长度」依次尝试，每次失败（0xAA04 / 静默超时 / 断链）换下一档。
     * 基础顺序与窗口由两端实测决定（2026-10-09/10，缺一不可）：
     *  - **32B 优先**：测试台 DiPlay（Carlinkit AuthV3 EC 身份）**只接受精确 32B**，
     *    长度不对会直接断开链路（实测 70~350ms 内断链）；其应答快（~0.2s），3s 窗口足够。
     *  - **20B 次之**：真车 Audi MIB3 对 20B 秒答（参考实现/extractor 真车实录同款）；
     *    对 32B 的处置两种都出现过——10-09 静默不断链、10-11 拆链。
     *  - **16B 兜底**：部分旧配件。
     *
     * 顺序**以按车机持久化的记忆为准**（[MfiLengthMemory]，基线只作冷启动与兜底）：
     * 2026-10-19 奥迪 MMI 3315 实测 20B 静默 6 秒、32B 0.64 秒应答——只靠基线
     * 「真车都 20B 优先」每次连接都白等 6 秒。记忆命中后直接把上次成功的长度排第一。
     * 全部无应答时不抛异常直接返回——我们跳过签名校验，由后续 0x5702 是否获得应答
     * 判定对端是否放行（真车实测无应答后 0xaa05 仍可推进）。
     */
    private fun runMfiChallenge(
        deadline: Long,
        prefer20First: Boolean = false,
        receiverKey: String,
        /** Fixed length order that ignores [MfiLengthMemory] (adapter mode: 20 B first). */
        forcedOrder: List<Int>? = null,
        /** The length the car's certificate calls for, or null when its key type is unknown. */
        certificateLength: Int? = null,
    ) {
        val baselineLengths =
            if (prefer20First) {
                listOf(MFI_ATTEMPTS[1].first, MFI_ATTEMPTS[0].first, MFI_ATTEMPTS[2].first)
            } else {
                MFI_ATTEMPTS.map { it.first }
            }
        val windowOf = MFI_ATTEMPTS.associate { it.first to it.second }
        val memory = if (forcedOrder != null) MfiLengthMemory.Entry() else MfiLengthMemory.load(context, receiverKey)
        val order = forcedOrder ?: MfiLengthMemory.orderAttempts(baselineLengths, memory, certificateLength)
        if (!memory.isEmpty) {
            log(
                "iap2 MFi per head unit memory ($receiverKey): ${MfiLengthMemory.describe(memory)}" +
                    " → order this round ${order.joinToString("/")}B",
            )
        }
        for ((position, size) in order.withIndex()) {
            // 已知「静默过」的档位缩短窗口：它已经失败过一次，没必要再等满。
            val baseWindow = windowOf[size] ?: MFI_ATTEMPTS.last().second
            val windowMillis =
                if (size in memory.silent && size != memory.succeeded && size != certificateLength) {
                    minOf(baseWindow, MFI_SILENT_RETRY_WINDOW_MS)
                } else {
                    baseWindow
                }
            val challenge = ByteArray(size).also(random::nextBytes)
            send(Iap2MessageIds.MFI_REQUEST_CHALLENGE, Iap2Csm.param(0, challenge))
            log("iap2 tx=0xaa02 challenge=${size}B (attempt ${position + 1}, window ${windowMillis}ms)")
            val window = minOf(System.nanoTime() + windowMillis * 1_000_000L, deadline)
            var gotResponse = false
            var gotFailure = false
            while (true) {
                val remaining = (window - System.nanoTime()) / 1_000_000L
                if (remaining <= 0) break
                val frame = recvFrame(remaining)
                if (frame == null) {
                    if (!channel.isAlive) {
                        log("iap2 link dropped during MFi challenge (${size}B, peer rejects length) - recorded as rejected for this car")
                        // 硬拒绝：链路级证据，推翻「该长度=上次成功」的记忆（防误记锁死）
                        MfiLengthMemory.recordHardRejected(context, receiverKey, size)
                        return
                    }
                    continue
                }
                when (frame.messageId) {
                    Iap2MessageIds.MFI_RESPONSE -> {
                        log("iap2 rx=0xaa03 signature bytes=${frame.body.size} (verification skipped)")
                        gotResponse = true
                    }

                    Iap2MessageIds.MFI_AUTHENTICATION_FAILED -> {
                        log("iap2 rx=0xaa04 challenge ${size}B rejected")
                        gotFailure = true
                    }

                    else ->
                        log(
                            "iap2 rx=0x${frame.messageId.toString(16).padStart(4, '0')} " +
                                "(${Iap2MessageIds.nameOf(frame.messageId)})",
                        )
                }
                if (gotResponse || gotFailure) break
            }
            if (gotResponse) {
                MfiLengthMemory.recordSuccess(context, receiverKey, size)
                return
            }
            if (gotFailure) {
                MfiLengthMemory.recordRejected(context, receiverKey, size)
            } else if (position == 0) {
                // Only the first length's silence means anything: a wrong length can stop the car
                // answering at all, so silence after that says nothing about the later ones.
                MfiLengthMemory.recordSilent(context, receiverKey, size)
            }
            if (position < order.size - 1) {
                log("iap2 MFi ${size}B no response, retrying with ${order[position + 1]}B")
            } else {
                log("iap2 no MFi challenge answered - skipping verification, sending 0xaa05 (0x5702 decides if head unit accepts)")
            }
        }
    }

    /** 设备状态问候只发一次；[force] = true 时再发一轮（0x5703 等待期间的补救）。 */
    private var greetingsSent = false

    /**
     * 设备状态问候：0x4E0D 无线会话标识 / 0x4E0A 语言 / 0x4E09 设备名 /
     * 0x4E0B 设备时间 / 0x4E0C 设备 UUID。必须紧跟 0xAA05 发送。
     */
    private fun sendDeviceStateGreetings(force: Boolean = false) {
        if (greetingsSent && !force) return
        greetingsSent = true
        send(Iap2MessageIds.WIRELESS_CARPLAY_UPDATE, Iap2Csm.u8(0, 1))
        send(Iap2MessageIds.DEVICE_LANGUAGE_UPDATE, Iap2Csm.string(0, phoneLanguage()))
        send(Iap2MessageIds.DEVICE_INFORMATION_UPDATE, Iap2Csm.string(0, deviceName))
        val epochSeconds = System.currentTimeMillis() / 1000L
        val timezoneMinutes =
            java.util.TimeZone
                .getDefault()
                .getOffset(System.currentTimeMillis()) / 60_000
        send(
            Iap2MessageIds.DEVICE_TIME_UPDATE,
            Iap2Csm.param(0, u64Bytes(epochSeconds)) +
                Iap2Csm.u16(1, timezoneMinutes and 0xFFFF) +
                Iap2Csm.u8(2, 0),
        )
        send(
            Iap2MessageIds.DEVICE_UUID_UPDATE,
            Iap2Csm.string(0, deviceUuid()),
        )
        log(
            "iap2 tx=0x4e0d/0x4e0a/0x4e09/0x4e0b/0x4e0c device state greetings" +
                " (name=$deviceName mac=$bluetoothMac)",
        )
    }

    /** 分段等待用的截止时刻：取「整体 deadline」与「再等 millis 毫秒」的较小值。 */
    private fun wifiRescueDeadline(
        deadlineNanos: Long,
        millis: Long,
    ): Long = minOf(deadlineNanos, System.nanoTime() + millis * 1_000_000L)

    private fun send(
        messageId: Int,
        vararg body: ByteArray,
    ) {
        val joined =
            when (body.size) {
                0 -> ByteArray(0)
                1 -> body[0]
                else -> body.reduce { acc, bytes -> acc + bytes }
            }
        val frame = Iap2Csm.encode(messageId, joined)
        val limit = channel.peerMaxControlPayload() ?: (frame.size - 1).coerceAtLeast(1)
        var offset = 0
        while (offset < frame.size) {
            val end = minOf(offset + limit, frame.size)
            if (!channel.sendControl(frame.copyOfRange(offset, end), onRestart = linkRestarts)) {
                checkNotRestarted()
                throw IOException("iAP2 link closed while sending 0x${messageId.toString(16)}")
            }
            offset = end
        }
        log("iap2 tx=0x${messageId.toString(16).padStart(4, '0')}")
    }

    /** [send] 的发后不管变体：链路不因对端不 ACK 此消息而重传/死亡（见 0x4E0E）。 */
    private fun sendFireAndForget(
        messageId: Int,
        body: ByteArray,
    ) {
        val frame = Iap2Csm.encode(messageId, body)
        val limit = channel.peerMaxControlPayload() ?: (frame.size - 1).coerceAtLeast(1)
        var offset = 0
        while (offset < frame.size) {
            val end = minOf(offset + limit, frame.size)
            if (!channel.sendControl(frame.copyOfRange(offset, end), awaitAck = false, onRestart = linkRestarts)) {
                checkNotRestarted()
                throw IOException("iAP2 link closed while sending 0x${messageId.toString(16)}")
            }
            offset = end
        }
        log("iap2 tx=0x${messageId.toString(16).padStart(4, '0')} (fire-and-forget)")
    }

    /**
     * Waits for the certificate. Some cars send their chip's serial number first and hold the
     * certificate back until asked again, which an iPhone does once.
     */
    private fun expectCertificate(deadline: Long): Iap2Csm.Frame {
        var askedAgain = false
        while (true) {
            val frame =
                expectAnyOrNull(setOf(Iap2MessageIds.MFI_CERTIFICATE, Iap2MessageIds.MFI_AUTHENTICATION_SERIAL), deadline)
                    ?: throw IOException("Timed out waiting for 0x${Iap2MessageIds.MFI_CERTIFICATE.toString(16)}")
            if (frame.messageId == Iap2MessageIds.MFI_CERTIFICATE) return frame
            // The number itself identifies the car, so it stays out of the log.
            log("iap2 rx=0xaa06 authentication serial bytes=${frame.body.size}")
            if (!askedAgain) {
                askedAgain = true
                send(Iap2MessageIds.MFI_REQUEST_CERTIFICATE)
            }
        }
    }

    private fun expect(
        messageId: Int,
        deadline: Long,
    ): Iap2Csm.Frame =
        expectOrNull(messageId, deadline)
            ?: throw IOException("Timed out waiting for 0x${messageId.toString(16)}")

    /**
     * 同 [expect]，但超时返回 null（用于可选消息）。非预期帧进暂存区供后续消费。
     *
     * 只从 [receivedFrames] 读新帧，**不重读自己刚暂存的帧**：旧实现两者共用一个
     * 队列，非预期帧被塞回后立刻又被本函数取出，形成活锁（见 pendingFrames 注释）。
     * 目标帧若已在暂存区（早到），先从这里取，保证不漏。
     */
    private fun expectOrNull(
        messageId: Int,
        deadlineNanos: Long,
    ): Iap2Csm.Frame? = expectAnyOrNull(setOf(messageId), deadlineNanos)

    /** [expectOrNull] for whichever of [messageIds] comes first. */
    private fun expectAnyOrNull(
        messageIds: Set<Int>,
        deadlineNanos: Long,
    ): Iap2Csm.Frame? {
        pendingFrames.firstOrNull { it.messageId in messageIds }?.let {
            pendingFrames.remove(it)
            return it
        }
        while (true) {
            val remaining = (deadlineNanos - System.nanoTime()) / 1_000_000L
            if (remaining <= 0) return null
            val frame = recvNewFrame(remaining)
            if (frame == null) {
                if (!channel.isAlive) return null
                continue
            }
            if (frame.messageId in messageIds) return frame
            log(
                "iap2 rx=0x${frame.messageId.toString(16).padStart(4, '0')} " +
                    "(${Iap2MessageIds.nameOf(frame.messageId)}), unexpected, stashed for later",
            )
            pendingFrames += frame
            if (pendingFrames.size > maxPendingFrames) {
                pendingFrames.removeFirst()
                if (!pendingOverflowLogged) {
                    pendingOverflowLogged = true
                    log("iap2 unexpected-frame stash exceeded $maxPendingFrames - dropping oldest (too many subscription messages)")
                }
            }
        }
    }

    private fun awaitOptionalHid(deadline: Long) {
        // 声明清单里没有 StartHID 就不等（DiPlay/奥迪实测均不发，旧流程每轮白等 2s）。
        if (accessoryDeclaresSend(Iap2MessageIds.START_HID) == false) {
            log("iap2 head unit didn't declare 0x6800 StartHID - skipping 2s wait")
            return
        }
        val hidWindowNanos = minOf(System.nanoTime() + HID_WAIT_NANOS, deadline)
        while (true) {
            val remaining = (hidWindowNanos - System.nanoTime()) / 1_000_000L
            if (remaining <= 0) {
                log("iap2 no 0x6800 received (receiver doesn't send StartHID, continuing)")
                return
            }
            val frame = recvFrame(remaining)
            if (frame == null) {
                if (!channel.isAlive) return // 链路已死：交给后续 expect 报出明确错误
                continue
            }
            when (frame.messageId) {
                Iap2MessageIds.START_HID -> {
                    log("iap2 rx=0x6800 start-hid bytes=${frame.body.size}")
                    send(
                        Iap2MessageIds.DEVICE_HID_REPORT,
                        Iap2Csm.u16(0, 0),
                        Iap2Csm.param(1, byteArrayOf(0)),
                    )
                    return
                }

                else ->
                    log(
                        "iap2 rx=0x${frame.messageId.toString(16).padStart(4, '0')} " +
                            "(${Iap2MessageIds.nameOf(frame.messageId)})",
                    )
            }
        }
    }

    /**
     * 通用取帧（MFi 挑战 / HID 等待 / 保活泵）：优先消费暂存的非预期帧
     * （保持到达顺序：暂存 > 新解析），再读新帧。
     */
    private fun recvFrame(timeoutMillis: Long): Iap2Csm.Frame? {
        pendingFrames.firstOrNull()?.let {
            pendingFrames.removeFirst()
            return it
        }
        return recvNewFrame(timeoutMillis)
    }

    /** 只取新帧（先已解析队列、再读 socket）；绝不返回暂存区的帧。 */
    private fun recvNewFrame(timeoutMillis: Long): Iap2Csm.Frame? {
        checkNotRestarted()
        receivedFrames.firstOrNull()?.let {
            receivedFrames.removeFirst()
            return it
        }
        if (timeoutMillis <= 0) return null
        val bytes = channel.recvControl(timeoutMillis) ?: return null
        val frames = parser.offer(bytes)
        if (frames.isEmpty()) return null
        frames.forEachIndexed { index, frame -> if (index > 0) receivedFrames += frame }
        return frames.first()
    }

    // ---- 解析 ----

    /** 从 0x5703 解析出的热点凭据（收到后应立即绑 WiFi + 广播 _carplay-ctrl）。 */
    data class WifiConfiguration(
        val ssid: String,
        val passphrase: String,
        val channel: Int,
        val securityType: Int,
    )

    private fun parseWifiConfiguration(frame: Iap2Csm.Frame): WifiConfiguration {
        val params = Iap2Csm.parseParams(frame.body).associateBy { it.id }
        return WifiConfiguration(
            ssid = params[1]?.value?.asStringOrEmpty() ?: "",
            passphrase = params[2]?.value?.asStringOrEmpty() ?: "",
            securityType =
                params[3]
                    ?.value
                    ?.firstOrNull()
                    ?.toInt()
                    ?.and(0xFF) ?: 0,
            channel =
                params[4]
                    ?.value
                    ?.firstOrNull()
                    ?.toInt()
                    ?.and(0xFF) ?: 0,
        )
    }

    /**
     * 解析 0x4301。AP 信息有两种来源：
     *  - 已通过 0x5703 拿到（旧协议车机）→ 直接用；
     *  - 车机只在 0x4301 的无线组里给（新协议车机，如 BMW iD9）→ 从组内解析。
     *
     * 新协议无线组与 CarPlay Addendum 的 AccessoryWiFiConfigurationInformation 同构
     * （0/1=SSID/密码、2=信道、3=IP、4=安全类型），但个别实现从 1 起编号（本项目 0x5703
     * 解析即 1/2/3/4）——两种都兼容：前两个「非 IP」的 NUL 结尾字符串依次当 SSID/密码，
     * 单字节字段按取值范围归类。原始字节每次都打日志，真车实测后可直接校正。
     */
    private fun parseStartSession(
        frame: Iap2Csm.Frame,
        wifi: WifiConfiguration?,
    ): CarPlayEndpoint {
        val params = Iap2Csm.parseParams(frame.body).associateBy { it.id }
        val wirelessGroup = params[1]?.value
        val wireless = wirelessGroup?.let { Iap2Csm.parseParams(it) }
        val addresses =
            wireless
                ?.filter { it.id == 3 }
                ?.mapNotNull { param -> param.value.asStringOrEmpty()?.takeIf { it.isNotEmpty() } }
                .orEmpty()
        log(
            "iap2 0x4301 top-level params: " +
                params.entries.joinToString(" ") { (id, param) -> "#$id(${param.value.size}B)" },
        )
        if (wireless != null) {
            log(
                "iap2 0x4301 wireless group params: " +
                    wireless.joinToString(" ") { param ->
                        // Sizes only: one of these is the password.
                        "#${param.id}(${param.value.size}B)"
                    },
            )
        }
        val fromSession = wireless?.let { parseWirelessAp(it) }
        val ap = wifi ?: fromSession
        if (wifi == null && fromSession != null) {
            log(
                "iap2 0x4301 carries AP: ssid=${fromSession.ssid} channel=${fromSession.channel} " +
                    "security=${fromSession.securityType} psk=${if (fromSession.passphrase.isEmpty()) "(empty)" else "***"}",
            )
        }
        return CarPlayEndpoint(
            ssid = ap?.ssid ?: "",
            passphrase = ap?.passphrase ?: "",
            channel = ap?.channel ?: 0,
            securityType = ap?.securityType ?: 0,
            airPlayPort = params[2]?.value?.asU32() ?: 0,
            deviceIdentifier = params[3]?.value?.asStringOrEmpty(),
            publicKey = params[4]?.value?.asStringOrEmpty(),
            sourceVersion = params[5]?.value?.asStringOrEmpty(),
            ipAddresses = addresses,
        )
    }

    /**
     * 从 0x4301 的无线组里解析 AP 信息（新协议车机的唯一凭据来源）。
     *
     * 只取「不像 IP 地址」的 NUL 结尾字符串：第一个当 SSID、第二个当密码；
     * 单字节字段按取值范围归类（信道 1..196、安全类型 0..4），信道优先 id=2、
     * 其次 id=4/id=3 中不是安全类型的那个。解析不出来返回 null（调用方会报错并留日志）。
     */
    private fun parseWirelessAp(group: List<Iap2Csm.Param>): WifiConfiguration? {
        val ipv4 = Regex("^\\d{1,3}(\\.\\d{1,3}){3}$")
        val strings =
            group
                .sortedBy { it.id }
                .mapNotNull { param -> param.value.asStringOrEmpty() }
                .filter { it.isNotEmpty() && !ipv4.matches(it) && !it.contains(':') }
        val ssid = strings.getOrNull(0)?.takeIf { it.length <= 32 } ?: return null
        val passphrase = strings.getOrNull(1) ?: ""
        val singles = group.filter { it.value.size == 1 }.associate { it.id to (it.value[0].toInt() and 0xFF) }
        val security =
            singles[4]?.takeIf { it in 0..4 }
                ?: singles[3]?.takeIf { it in 0..4 }
                ?: 0
        val channel =
            singles[2]?.takeIf { it in 1..196 }
                ?: singles[4]?.takeIf { it in 1..196 && it != security }
                ?: singles[3]?.takeIf { it in 1..196 && it != security }
                ?: 0
        return WifiConfiguration(ssid = ssid, passphrase = passphrase, channel = channel, securityType = security)
    }

    /**
     * 从 0x1D01 的 ExternalAccessoryProtocol 组件（参数组 10/11/12）解析 EA 协议：
     * 子参数 0 = 协议号（u8）、1 = 协议名。对照 DiPlay 同款构造（u8(0,index)+string(1,name)+u8(2,0)）。
     */
    private fun parseEaProtocols(frame: Iap2Csm.Frame): List<Pair<Int, String>> {
        val out = ArrayList<Pair<Int, String>>()
        val params = Iap2Csm.parseParams(frame.body).associateBy { it.id }
        for (groupId in intArrayOf(10, 11, 12)) {
            val value = params[groupId]?.value ?: continue
            val sub = Iap2Csm.parseParams(value).associateBy { it.id }
            val protocolId =
                sub[0]
                    ?.value
                    ?.firstOrNull()
                    ?.toInt()
                    ?.and(0xFF) ?: continue
            val name = sub[1]?.value?.asStringOrEmpty() ?: "?"
            out += protocolId to name
            log("iap2 0x1d01 EA component[$groupId] protocol=$protocolId name=$name")
        }
        return out
    }

    private fun logIdentification(frame: Iap2Csm.Frame) {
        val params = Iap2Csm.parseParams(frame.body).associateBy { it.id }
        val name = params[0]?.value?.asStringOrEmpty()
        val model = params[1]?.value?.asStringOrEmpty()
        val manufacturer = params[2]?.value?.asStringOrEmpty()
        log("iap2 rx=0x1d01 head unit identity name=$name model=$model manufacturer=$manufacturer")
        // 参 6/7 = 车机声明「它会发送/它可接收」的消息 ID 清单。
        // 参 7（它可接收）直接告诉我们它是否认可 0x4300 —— 真车排查的关键证据。
        val sends = params[6]?.value?.asU16List()
        val receives = params[7]?.value?.asU16List()
        if (sends != null) {
            // 后续可选消息（0x6800/0x4301）按此清单判断是否会来，避免固定窗口空等
            accessorySendIds = sends.toSet()
            log("iap2 0x1d01 head unit send list(${sends.size})=" + sends.joinToString(" ") { "0x%04x".format(it) })
            log(
                "iap2 0x1d01 optional message declarations: StartHID(0x6800)=" +
                    (accessoryDeclaresSend(Iap2MessageIds.START_HID)?.let { if (it) "sends" else "no" } ?: "unknown") +
                    " CarPlayStartSession(0x4301)=" +
                    (accessoryDeclaresSend(Iap2MessageIds.CARPLAY_START_SESSION)?.let { if (it) "sends" else "no" } ?: "unknown"),
            )
        }
        if (receives != null) {
            // 车机能否收 0x5702 决定要不要走旧协议——不接受就必须走 0x4300/0x4301
            // （BMW iD9 的可收清单里没有 0x5702，旧流程因此每轮死等 0x5703 超时）。
            accessoryReceiveIds = receives.toSet()
            receiveListDeclared = true
            log("iap2 0x1d01 head unit receive list(${receives.size})=" + receives.joinToString(" ") { "0x%04x".format(it) })
            // 车机画像（信号收口点）：身份 + 双清单 → era/wifiGen 一行判定，
            // 依据随行——判错时从这里回溯是哪条信号误导（铁律：按能力不按品牌）
            val profile =
                ReceiverProfile.classify(
                    ReceiverProfile.Signals(
                        name = name,
                        model = model,
                        manufacturer = manufacturer,
                        sendIds = sends?.toSet(),
                        receiveIds = receives.toSet(),
                    ),
                )
            wifiGen = profile.wifiGen
            linkGeneration =
                ReceiverProfile.linkGenerationOf(
                    ReceiverProfile.Signals(
                        name = name,
                        model = model,
                        manufacturer = manufacturer,
                        sendIds = sends?.toSet(),
                        receiveIds = receives.toSet(),
                    ),
                )
            log("IAPLINK: link generation = $linkGeneration (AirPlay stage picks marker strategy from this)")
            log(ReceiverProfile.describe(profile))
            log(
                "iap2 0x1d01 protocol generation: request WiFi config(0x5702)=" +
                    (
                        accessoryDeclaresReceive(Iap2MessageIds.REQUEST_ACCESSORY_WIFI_CONFIGURATION)?.let {
                            if (it) "accepts" else "no"
                        } ?: "unknown"
                    ) +
                    " reply WiFi config(0x5703)=" +
                    (
                        accessoryDeclaresSend(Iap2MessageIds.ACCESSORY_WIFI_CONFIGURATION)?.let {
                            if (it) "sends" else "no"
                        } ?: "unknown"
                    ) +
                    " → this round " +
                    if (profile.wifiGen == ReceiverProfile.WifiGen.NEW) {
                        "skip 0x5702 (await 0x4301)"
                    } else {
                        "send 0x5702 (even with incomplete lists)"
                    },
            )
        }
        log("iap2 0x1d01 raw body=" + frame.body.joinToString("") { "%02x".format(it) })
    }

    private fun remainingMillis(deadlineNanos: Long): Long {
        val remaining = (deadlineNanos - System.nanoTime()) / 1_000_000L
        return remaining.coerceIn(0, 60_000L)
    }

    private fun u64Bytes(value: Long): ByteArray =
        ByteArray(8) { index ->
            (value ushr (8 * (7 - index))).toByte()
        }

    /** 设备 UUID：由蓝牙 MAC 确定性派生，跨会话稳定（车机按它标识设备）。 */
    private fun deviceUuid(): String =
        java.util.UUID
            .nameUUIDFromBytes(bluetoothMac.toByteArray())
            .toString()
            .uppercase()

    /**
     * NUL 结尾的 CSM 字符串。**必须去掉全部尾部 NUL，不能只去一个**：
     * Audi MMI 3315 实测把无线组里的地址字段填充到定长（IPv6 后跟 22 个 NUL、
     * IPv4 后跟 4 个），只去一个会得到 `"10.174.189.1\u0000\u0000\u0000\u0000"`。
     * 这种字符串 `contains('.')` 为真、`contains(':')` 为假，能通过所有「是不是
     * IPv4」的判断，但交给 `InetSocketAddress` 就成了
     * `Unable to resolve host "10.174.189.1"`（NUL 在日志里不可见，极难看出）——
     * 2026-10-18 实测：AirPlay 配对靠 mDNS 刷新端点侥幸成功，但视频数据端口与
     * keepAlive 仍用带 NUL 的地址，双双失败，会话 10 秒后被车机拆掉。
     */
    private fun ByteArray.asStringOrEmpty(): String? {
        if (isEmpty() || last() != 0.toByte()) return null
        var end = size
        while (end > 0 && this[end - 1] == 0.toByte()) end--
        return copyOf(end).decodeToString()
    }

    private fun ByteArray.asU32(): Int =
        if (size == 4) {
            ((this[0].toInt() and 0xFF) shl 24) or
                ((this[1].toInt() and 0xFF) shl 16) or
                ((this[2].toInt() and 0xFF) shl 8) or
                (this[3].toInt() and 0xFF)
        } else {
            0
        }

    /** 参 6/7 的消息清单：大端 u16 序列（识别帧里车机声明收/发能力用）。 */
    private fun ByteArray.asU16List(): List<Int>? {
        if (size < 2 || size % 2 != 0) return null
        return (0 until size step 2).map {
            ((this[it].toInt() and 0xFF) shl 8) or (this[it + 1].toInt() and 0xFF)
        }
    }
}

/**
 * 本轮没拿到任何 AP 凭据时的兜底端点；连 SSID 都不知道就返回 null（调用方报错）。
 *
 * 为什么必须有这条：车机的 ctrl 邀请可能要等 20 秒以上（真 iPhone 实录：入网
 * 21 秒后才 `StartSessionHost`），而 0x4301 甚至可能整轮不来（0x5702 已给了凭据的
 * 车机）。此时拆链等于把车机侧的等待计时清零，下一轮又从 0 开始。只要知道该连哪个
 * 热点，就该让主控按当前网络继续等。
 *
 * `airPlayPort = 0` + 空地址 = 「端点不自足」，主控必然先等 ctrl 邀请再解析
 * mDNS/网关，晚到的 0x4301 仍会热更新端点。
 */
internal fun credentiallessEndpoint(cachedSsid: String?): Iap2SenderSession.CarPlayEndpoint? {
    val ssid = cachedSsid?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    return Iap2SenderSession.CarPlayEndpoint(
        ssid = ssid,
        passphrase = "",
        channel = 0,
        securityType = 0,
        airPlayPort = 0,
        deviceIdentifier = null,
        publicKey = null,
        sourceVersion = null,
        ipAddresses = emptyList(),
    )
}
