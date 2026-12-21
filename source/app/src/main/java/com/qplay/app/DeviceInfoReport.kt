package com.qplay.app

import android.app.ActivityManager
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.content.Context
import android.os.Build
import android.util.DisplayMetrics
import android.view.WindowManager
import com.andrerinas.openheadunit.utils.DiagnosticJournal
import com.andrerinas.openheadunit.utils.LogFilesHelper
import com.andrerinas.openheadunit.utils.Settings
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * 「查看设备信息」页的数据源。
 *
 * <p>0.3.10：用户反馈车机「装得上但打开就崩溃」时，开发者需要一份能一眼看清兼容性的
 * 快照。这份报表刻意做成**纯文本、可复制、可分享、可截图**，不落盘、不含任何凭据
 * （热点名/密码、MAC、IP、协议内容一律不采集），车机用户直接截图或点「复制」发给开发者。
 *
 * <p>与 {@link DiagnosticReport} 的区别：那个导出的是**运行日志**（上万行），
 * 这个只给**设备画像 + 兼容性结论 + 最近一次崩溃堆栈**（约 50 行），用于第一轮分诊。
 */
object DeviceInfoReport {

    private const val CRASH_PREVIEW_LINES = 18

    /** 「最近连接会话」段落只读日志文件尾部多少字节。 */
    private const val TAIL_BYTES = 256 * 1024

    /** 连接诊断最多带多少行（设备信息整体保持可截图/可复制）。 */
    private const val CONNECTION_PREVIEW_LINES = 30

    fun build(context: Context): String {
        val app = context.applicationContext
        val sb = StringBuilder()
        fun line(key: String, value: Any?) {
            sb.append(key.padEnd(16)).append(": ").append(value?.toString() ?: "-").append('\n')
        }
        fun section(title: String) {
            sb.append('\n').append("[").append(title).append("]\n")
        }

        val process64 = try {
            Build.VERSION.SDK_INT >= 23 && android.os.Process.is64Bit()
        } catch (t: Throwable) {
            false
        }
        val abis = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            Build.SUPPORTED_ABIS.joinToString(",")
        } else {
            @Suppress("DEPRECATION")
            "${Build.CPU_ABI},${Build.CPU_ABI2}"
        }

        // 原生库实况：直接读 nativeLibraryDir 里每个 .so 的 ELF 头，判定实际装载的是
        // 32 位还是 64 位库 —— 这比 Build.SUPPORTED_ABIS 更能反映「这台车到底跑哪套」。
        val nativeDir = try { app.applicationInfo.nativeLibraryDir } catch (t: Throwable) { null }
        val nativeLibs = try {
            nativeDir?.let { File(it).listFiles { f -> f.name.endsWith(".so") }?.toList() }
                ?.sortedBy { it.name } ?: emptyList()
        } catch (t: Throwable) {
            emptyList()
        }
        val libSummary = nativeLibs.joinToString(" ") { "${it.name}(${elfClass(it)})" }.ifEmpty { "none" }
        val sink = nativeLibs.firstOrNull { it.name == "libovmsink.so" }
        val usbio = nativeLibs.firstOrNull { it.name == "libusbio.so" }
        val libsOk = sink != null && usbio != null
        val bitnessMatch = when {
            sink == null -> "unknown"
            process64 == (elfClass(sink) == "ELF64") -> "OK"
            else -> "MISMATCH (进程位数与 so 位数不一致)"
        }

        val pkg = try { app.packageManager.getPackageInfo(app.packageName, 0) } catch (t: Throwable) { null }
        val versionName = pkg?.versionName ?: "?"
        val versionCode = if (pkg != null) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) pkg.longVersionCode else @Suppress("DEPRECATION") pkg.versionCode.toLong()
        } else -1L

        sb.append("QPlay device info  |  generated ")
            .append(SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())).append('\n')
        sb.append("================================================\n")
        // 首屏一行速览：截图时哪怕只截到顶部也够用。
        line("QUICK", "$versionName ($versionCode) | Android ${Build.VERSION.RELEASE} API ${Build.VERSION.SDK_INT} | "
                + (if (process64) "64-bit" else "32-bit") + " | abi=$abis | libs=" + (if (libsOk) "OK" else "MISSING"))

        // —— 顶部速览（0.8.15）：小屏车机翻页费劲、群友只能拍照 —— 关键结论集中在前几行，
        // 一张截图拍完即可分诊；详细数据仍在下方各区块。
        val bridge = try {
            com.andrerinas.openheadunit.App.provide(app).icocaBridge
        } catch (t: Throwable) { null }
        val initResult = try { bridge?.manager?.sdkInitResult } catch (_: Throwable) { null }
        val initError = try { bridge?.manager?.sdkInitError } catch (_: Throwable) { null }
        line("sdkInitResult", when (initResult) {
            null, -100 -> "not started (SDK 未初始化)"
            1 -> "SUCCESS ★"
            -1 -> "init threw (UnsatisfiedLinkError / SecurityException?)"
            -2 -> "init() returned false"
            -3 -> "shim load failed: ${initError ?: "?"}"
            else -> "FAILED errCode=$initResult"
        })
        line("advertiseArmed", bridge?.isAdvertiseArmed() ?: false)
        line("sdkAdvertise", statusLine(BleAdvertiseStatus.sdkResult, BleAdvertiseStatus.sdkResultAt))
        line("hotspotGateNow", bridge?.hotspotGateNoteNow() ?: "pass")
        line("transport", if (ApReusePrefs.transport(app) == "ap") "车载热点 (AP)" else "WLAN 直连 (P2P)")
        line("next", "详情看下方 BLE / Compatibility / USB 各区块；或「复制全部」发群")

        section("App")
        line("version", "$versionName ($versionCode)")
        line("package", app.packageName)
        line("buildType", if (com.andrerinas.openheadunit.BuildConfig.DEBUG) "debug" else "release")

        section("System")
        line("android", "${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})")
        line("buildDisplay", Build.DISPLAY)

        section("Hardware")
        line("model", Build.MODEL)
        line("product", Build.PRODUCT)

        section("CPU / ABI")
        line("process64", process64)
        line("nativeLibs", libSummary)
        line("bitnessMatch", bitnessMatch)

        section("Bluetooth / BLE")
        // issue #2（0.6.8）：「手机搜不到车机」的分诊数据。CarLink 发现靠 BLE 广播
        // （UUID 0xFCFB），与 WiFi 无关 —— 这里把芯片能力与最近一次广播的真实结果
        // 直接摄进报告，不用再去翻上万行日志。
        val bt = try {
            (app.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager)?.adapter
        } catch (t: Throwable) { null }
        if (bt == null) {
            line("bluetooth", "no adapter")
        } else {
            line("btEnabled", try { bt.isEnabled } catch (t: Throwable) { "? ($t)" })
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
                line("multipleAdv", try { bt.isMultipleAdvertisementSupported } catch (t: Throwable) { "? ($t)" })
                line("leAdvertiser", try {
                    if (bt.bluetoothLeAdvertiser != null) "available"
                    else "NULL (芯片不支持 BLE 广播或权限缺失)"
                } catch (t: Throwable) { "? ($t)" })
                line("offloadedFilter", try { bt.isOffloadedFilteringSupported } catch (t: Throwable) { "? ($t)" })
            } else {
                line("bleApi", "n/a (API<21)")
            }
            line("extendedAdv", if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                try { bt.isLeExtendedAdvertisingSupported } catch (t: Throwable) { "? ($t)" }
            } else "n/a (API<26)")
        }
        line("fallbackAdv", statusLine(BleAdvertiseStatus.fallbackResult, BleAdvertiseStatus.fallbackResultAt))
        line("fallbackRunning", BleAdvertiseStatus.fallbackRunning)
        // 0.7.13（MTK 8321 报障实测教训）：旧的 hotspotGate 只读 sticky 记录（上次广播尝试时的判定），
        // 用户开热点后不刷新 —— 报告出现「界面显示已就绪 + gateNote 车机热点未开启」的自相矛盾，
        // 分诊时误导。现在三行拆开：建网方式 / 此刻实时闸判定 / 上次广播尝试时的闸判定；
        // advertiseArmed 用于区分「手机没连是因为还没人点连接」和「点了被拦」。
        line("hotspotGateLastTry", BleAdvertiseStatus.gateNote ?: "pass")
        line("bleSelfTest", BleAdvertiseStatus.selfTestNote ?: "-")
        line("bleHint", "发现靠 BLE 广播(0xFCFB)，与 WiFi 无关；leAdvertiser=NULL 或错误码 5 = 芯片硬件限制")

        // 【TS7 适配】P2P 建链的物理前提。10003（无线建链失败）在这些车机上只剩三种本因：
        // 射频没开 / ROM 没有 Wi-Fi Direct / 上一次的残留组没清干净 —— 这四行直接分开，不用再猜。
        section("Wi-Fi / P2P")
        line("wifi", P2pSelfHeal.wifiStateText(app))
        line("p2pFeature", P2pSelfHeal.p2pFeatureText(app))
        line("p2pGroup", P2pSelfHeal.groupText())
        line("wifiHint", "P2P 要求 Wi-Fi 已开 + 车机热点关闭 + 不同时连别的 Wi-Fi（单射频 STA+P2P 并发会瞬败）；"
                + "本版在无线失败后会自动清残留组")

        section("Compatibility verdict")
        line("sdkInit", if (Build.VERSION.SDK_INT >= 23) "ALLOWED (API>=23)"
                else "ATTEMPTED (API<23: libqatfork.so atfork shim)")
        // init 结果已提到顶部速览（sdkInitResult），此处不再重复。
        line("base64Shim", if (Build.VERSION.SDK_INT < 26) "ACTIVE (API<26: java.util.Base64 compat)"
                else "not needed (API>=26)")
        line("p2p5g", if (process64) "allowed (64-bit process)" else "2.4G only (32-bit process)")
        line("nativeLibs", when {
            !libsOk -> "MISSING -> SDK init will fail"
            bitnessMatch != "OK" -> "MISMATCH -> check installed ABI variant"
            else -> "OK"
        })
        line("hint", "SDK init needs API 23+ (API<23 via atfork shim); API<26 uses Base64 shim; 32-bit forces 2.4G.")

        section("USB")
        // 0.7.16（QQ 群报障「OPPO 车联有线死活检测不到」，用户反证同车同口的 CarPlay 与魔改版
        // CarLink 都能用 → 物理层排除）：CarLink 有线认线靠 AOAConnectThread 每秒读
        // UsbManager.getDeviceList()，这条链路没跑起来时日志里连一行都没有，与「车机根本没枚举
        // 到手机」完全同形，两种处置截然不同。这里把此刻实况摄进报告（纯读取、不动也不申请 USB
        // 权限）：先看 deviceCount，再看三条入口各自在不在跑，最后看每台设备的 hasPermission
        // （无权限 = 系统看见了、但应用碰不到）。
        val usbManager = try {
            app.getSystemService(Context.USB_SERVICE) as? android.hardware.usb.UsbManager
        } catch (t: Throwable) {
            null
        }
        line("usbLinkPref", try {
            com.andrerinas.openheadunit.App.provide(app).settings.usbLinkPreferred
        } catch (t: Throwable) { "? ($t)" })
        line("usbIgnore", try {
            com.andrerinas.openheadunit.App.provide(app).settings.ignoredUsbDevices
        } catch (t: Throwable) { emptySet<String>() }.let { s ->
            if (s.isEmpty()) "none" else s.sorted().joinToString(",")
        })
        line("usbHostFeature", try {
            app.packageManager.hasSystemFeature(android.content.pm.PackageManager.FEATURE_USB_HOST)
        } catch (t: Throwable) { "? ($t)" })
        line("usbioLoad", try {
            System.loadLibrary("usbio")
            "OK"
        } catch (t: Throwable) {
            "FAIL (${t.javaClass.simpleName}) -> 有线档降级为不可用"
        })
        line("plugMonitor", UsbPlugMonitor.registeredAt.let { at ->
            if (at > 0L) "registered @" + SimpleDateFormat("HH:mm:ss", Locale.US).format(Date(at))
            else "NOT registered (AapService 未运行)"
        })
        // CarLink 有线的 AOA 栈在注入的 SDK dex 里（com.ucar.connect.aoa.*），CarLife 有线用的是
        // 本仓自带 com.baidu.carlifevehicle.connect.* —— 0.7.16 首版读错栈：CarLink 有线待机时
        // SDK 侧轮询明明是活的（journal 里 UCar_AOAConnectThread Created），报告却显示 false，
        // 会把排查引向「轮询没起」。SDK 类不在编译期 classpath，只能按类名反射；接收器实例
        // 不挂在 AOAHostSetup 上（这个构建它自带 mRegistered 标志），要在几个候选类里扫。
        val sdkAoa = sdkAoaState()
        line("sdkAoa", when {
            sdkAoa == null -> "n/a (SDK 未注入)"
            else -> "receiver=${sdkAoa.first} poller=${sdkAoa.second}  ← CarLink 有线认线就看这两个"
        })
        line("clAoaReceiver", try {
            com.baidu.carlifevehicle.connect.AOAHostSetup.getInstance().isUsbReceiverRegistered()
        } catch (t: Throwable) { "? ($t)" })
        line("clAoaPoller", try {
            com.baidu.carlifevehicle.connect.AOAConnectManager.getInstance().isConnectThreadRunning()
        } catch (t: Throwable) { "? ($t)" })
        val usbDevices = try {
            usbManager?.deviceList?.values?.toList() ?: emptyList()
        } catch (t: Throwable) {
            emptyList()
        }
        line("deviceCount", usbDevices.size)
        if (usbDevices.isEmpty()) {
            line("note", "插着线仍为 0 → 车机系统没枚举到手机；不是 QPlay 过滤问题，查口/线/手机 USB 模式")
        } else {
            usbDevices.sortedBy { it.deviceName }.forEachIndexed { i, d ->
                val perm = try {
                    usbManager?.hasPermission(d)?.toString() ?: "?"
                } catch (t: Throwable) { "?" }
                val aoa = if (d.vendorId == 0x18D1) " AOA配件" else ""
                line("usb$i", "${d.deviceName} vid=0x%04X pid=0x%04X class=%d perms=%s%s"
                    .format(d.vendorId, d.productId, d.deviceClass, perm, aoa))
            }
        }

        section("Last crash")
        val crashDir = try { CrashCollector.crashDir(app) } catch (t: Throwable) { null }
        val crashes = try {
            crashDir?.listFiles { f -> f.name.startsWith("crash-") && f.name.endsWith(".txt") }
                ?.sortedByDescending { it.lastModified() } ?: emptyList()
        } catch (t: Throwable) { emptyList() }
        line("crashReports", crashes.size)
        if (crashes.isEmpty()) {
            line("note", "no crash report recorded")
        } else {
            val newest = crashes.first()
            line("newest", newest.name)
            sb.append('\n')
            val content = try { newest.readText(Charsets.UTF_8) } catch (t: Throwable) { "(unreadable)" }
            val lines = content.lines()
            lines.take(CRASH_PREVIEW_LINES).forEach { sb.append(it).append('\n') }
            if (lines.size > CRASH_PREVIEW_LINES) sb.append("... (${lines.size - CRASH_PREVIEW_LINES} more lines)\n")
        }

        section("Last connection session")
        // 0.7.10：用户反馈「设备信息里没有连接失败的原因」——把最近日志的连接相关行摄出来。
        // 0.7.11 修正数据源：0.7.10 只读 HUR_Log 文件，而那要用户手动开启「日志文件」捕获，
        // 报障用户实测（截图）不开就永远是 none，诊断段落空转。DiagnosticJournal 是无条件
        // 记录的环形日志（AppLog 每行 i/d/w/e 都进，内存 12000 行 + 磁盘 4MB），认证/握手/
        // 通道的行永远在里面——所以这里 journal 优先，报障用户什么都不用设置。
        // HUR_Log（用户开启捕获时才有）退为最后回退源。
        // logDir/logFile 保留：开发者需要完整日志时，用户照 logDir 路径就能找到。
        val logDir = try { LogFilesHelper.resolveLogDirectory(app) } catch (t: Throwable) { null }
        val logFile = logDir?.let {
            try {
                it.listFiles { f -> f.name.startsWith(LogFilesHelper.LOG_FILE_PREFIX) }
                    ?.sortedByDescending { it.lastModified() }?.firstOrNull()
            } catch (t: Throwable) { null }
        }
        line("logDir", logDir?.absolutePath ?: "unknown")
        if (logFile == null) {
            line("logFile", "none (未开启日志文件捕获)")
        } else {
            line("logFile", "${logFile.name} (${logFile.length() / 1024} KB)")
        }

        fun isConnectionLine(l: String): Boolean = l.contains("认证失败") || l.contains("Peer(") ||
                l.contains("Local(") || l.contains("握手") || l.contains("通道") || l.contains("蓝牙地址") ||
                l.contains("deviceId") || l.contains("认证子通道") || l.contains("回连") ||
                l.contains("Ended(") || l.contains("连接失败") || l.contains("第 ")

        // 1) journal 内存环形缓冲：无条件记录，不碰磁盘，UI 线程安全。
        val memHits = try {
            DiagnosticJournal.recentSnapshot().map(::formatJournalLine).filter(::isConnectionLine)
        } catch (t: Throwable) { emptyList() }
        // 2) 进程重启后内存为空：读 journal 落盘文件尾部（不整读 4MB）。
        val diskFile = try { DiagnosticJournal.currentDiskFile() } catch (t: Throwable) { null }
        val diskHits = if (memHits.isEmpty() && diskFile != null && diskFile.isFile) {
            try {
                readTail(diskFile, TAIL_BYTES).lines().map(::formatJournalLine).filter(::isConnectionLine)
            } catch (t: Throwable) { emptyList() }
        } else emptyList()
        // 3) 最后回退：用户开了日志文件捕获时 HUR_Log 是最完整来源。
        val fileHits = if (memHits.isEmpty() && diskHits.isEmpty() && logFile != null) {
            try { readTail(logFile, TAIL_BYTES).lines().filter(::isConnectionLine) } catch (t: Throwable) { emptyList() }
        } else emptyList()

        val hits = when {
            memHits.isNotEmpty() -> memHits
            diskHits.isNotEmpty() -> diskHits
            else -> fileHits
        }
        line("source", when {
            memHits.isNotEmpty() -> "journal (无条件记录)"
            diskHits.isNotEmpty() -> "journal current.log"
            fileHits.isNotEmpty() -> logFile!!.name
            else -> "none"
        })
        if (hits.isEmpty()) {
            line("note", "没有连接相关记录（连接还没发生过）")
        } else {
            hits.takeLast(CONNECTION_PREVIEW_LINES).forEach { l -> sb.append(l).append('\n') }
            if (hits.size > CONNECTION_PREVIEW_LINES) {
                sb.append("... (${hits.size - CONNECTION_PREVIEW_LINES} more matched lines)\n")
            }
        }

        // SDK 自己的日志行（EasyLog 前缀 UCar_ / easylog_）：init 失败这类死因行会被
        // 连接行顶出尾部预览 —— 单独 grep 一节放报告尾部，init 现场直接可见。
        // SDK 自己的日志行（EasyLog 前缀 UCar_ / easylog_）+ 我们自己的 init 链路行
        // （qatfork 加载 / 配置构造 / getInstance / onInit 回调 / init 挂起看门狗）：
        // init 现场完整可见，不被连接行顶掉。
        val sdkHits = try {
            DiagnosticJournal.recentSnapshot().map(::formatJournalLine)
                .filter { l -> l.contains("UCar_") || l.contains("easylog_") || l.contains("UCarProtocol")
                        || l.contains("qatfork") || l.contains("shim") || l.contains("加载失败")
                        || l.contains("配置构造") || l.contains("getInstance") || l.contains("onInit")
                        || l.contains("SDK init") || l.contains("启动（ICCOA") }
                .takeLast(16)
        } catch (t: Throwable) { emptyList() }
        if (sdkHits.isNotEmpty()) {
            section("SDK journal lines (init 现场)")
            sdkHits.forEach { l -> sb.append(l).append('\n') }
        }

        val bridgeV = try {
            com.andrerinas.openheadunit.App.provide(app).icocaBridge
        } catch (t: Throwable) { null }
        val initResultV = try { bridgeV?.manager?.sdkInitResult } catch (_: Throwable) { null }
        val initErrorV = try { bridgeV?.manager?.sdkInitError } catch (_: Throwable) { null }
        val verdictLine = "sdkInitResult=" + when (initResultV) {
            null, -100 -> "not started"
            1 -> "SUCCESS ★"
            -1 -> "init threw"
            -2 -> "init() returned false"
            -3 -> "shim load failed: ${initErrorV ?: "?"}"
            else -> "FAILED errCode=$initResultV"
        } + " | advertiseArmed=" + (bridgeV?.isAdvertiseArmed() ?: false) +
            " | transport=" + (if (ApReusePrefs.transport(app) == "ap") "AP" else "P2P")

        sb.append('\n').append("--- end of device info ---\n")
        // 页脚结论回显：小屏翻页拍不全时，拍到哪都能看到结论（顶部 Quick verdict 同源）。
        sb.append("[结论速记] ").append(verdictLine).append('\n')
        return sb.toString()
    }

    /**
     * SDK 单例（AOAConnectManager / AOAHostSetup）探测：先试 getInstance()，没有就找
     * 「静态字段且类型是自身」的兜底（SDK 构建差异下 getInstance 可能被改名/内联）。
     */
    private fun singletonOf(cls: Class<*>): Any = try {
        cls.getMethod("getInstance").invoke(null)
    } catch (_: Throwable) {
        cls.declaredFields.firstOrNull { f ->
            java.lang.reflect.Modifier.isStatic(f.modifiers) && f.type == cls
        }?.let { it.isAccessible = true; it.get(null) }
            ?: throw NoSuchMethodException("${cls.name}.getInstance")
    }

    /**
     * CarLink 有线（ICCOA 注入 dex 里 com.ucar.connect.aoa.*）的认线栈实况。
     *
     * @return null = SDK 未注入/类名漂移；first = 接收器是否注册（null = 实例不可达，
     * 以 SDK 日志 registerReceiver 为准）；second = 扫描轮询线程是否活着。
     */
    private fun sdkAoaState(): Pair<Boolean?, Boolean>? = try {
        val mgrCls = Class.forName("com.ucar.connect.aoa.AOAConnectManager")
        val mgr = singletonOf(mgrCls)
        val thread = mgrCls.getDeclaredField("mAOAConnectThread").let {
            it.isAccessible = true; it.get(mgr) as? Thread
        }
        val hostCls = Class.forName("com.ucar.connect.aoa.AOAHostSetup")
        val host = singletonOf(hostCls)
        val holders = mutableListOf(mgr to mgrCls, host to hostCls)
        try {
            val cmCls = Class.forName("com.ucar.connect.ConnectManager")
            holders.add(singletonOf(cmCls) to cmCls)
        } catch (_: Throwable) {
        }
        Pair(receiverRegistered(holders), thread?.isAlive == true)
    } catch (t: Throwable) {
        null
    }

    /**
     * SDK 的 AOAAccessoryReceiver 实例不固定挂在哪个类上（AOAHostSetup 里没有）：
     * 先在候选类的实例字段里按类型扫，找不到再扫静态字段；找到后优先读它自带的
     * mRegistered 标志（这个构建的接收器自己记录注册状态）。
     */
    private fun receiverRegistered(holders: List<Pair<Any, Class<*>>>): Boolean? {
        val rxType = "com.ucar.connect.aoa.AOAAccessoryReceiver"
        var rx: Any? = null
        for ((inst, cls) in holders) {
            for (f in cls.declaredFields) {
                if (f.type.name == rxType) {
                    f.isAccessible = true
                    (f.get(inst) as? Any)?.let { rx = it }
                }
            }
        }
        if (rx == null) {
            for (name in listOf(rxType, "com.ucar.connect.aoa.AOAHostSetup",
                            "com.ucar.connect.aoa.AOAConnectManager", "com.ucar.connect.ConnectManager")) {
                val c = try {
                    Class.forName(name)
                } catch (_: Throwable) {
                    continue
                }
                for (f in c.declaredFields) {
                    if (f.type.name == rxType && java.lang.reflect.Modifier.isStatic(f.modifiers)) {
                        f.isAccessible = true
                        (f.get(null) as? Any)?.let { rx = it }
                    }
                }
            }
        }
        val instance = rx ?: return null
        return try {
            instance.javaClass.getDeclaredField("mRegistered").let {
                it.isAccessible = true
                it.get(instance) as? Boolean ?: true
            }
        } catch (_: Throwable) {
            true   // 找不到 mRegistered：实例存在就当已注册
        }
    }

    /** 只读文件尾部 [size] 字节：日志上万行，连接失败往往在最后，整份读太浪费。 */
    private fun readTail(file: File, size: Int): String = try {
        if (file.length() <= size.toLong()) {
            file.readText(Charsets.UTF_8)
        } else {
            java.io.FileInputStream(file).use { input ->
                input.skip(file.length() - size)
                val buf = ByteArray(size)
                var read = 0
                while (read < size) {
                    val n = input.read(buf, read, size - read)
                    if (n < 0) break
                    read += n
                }
                String(buf, 0, read, Charsets.UTF_8)
            }
        }
    } catch (t: Throwable) {
        ""
    }

    /**
     * journal 行的原始格式是 "<epochMillis> [<priority>] <message>"——机器可读但人眼不行。
     * 转成 "MM-dd HH:mm:ss [级别字母] 消息"；格式对不上（旧版本/手工文件）就原样返回。
     */
    private fun formatJournalLine(line: String): String {
        val sp = line.indexOf(' ')
        val br = line.indexOf(']')
        if (sp <= 0 || br <= sp + 2) return line
        val ts = line.substring(0, sp).toLongOrNull() ?: return line
        val level = when (line.substring(sp + 2, br).trim().toIntOrNull()) {
            2 -> "V"; 3 -> "D"; 4 -> "I"; 5 -> "W"; 6 -> "E"; 7 -> "A"; else -> "?"
        }
        val time = SimpleDateFormat("MM-dd HH:mm:ss", Locale.US).format(Date(ts))
        return "$time [$level] " + line.substring(br + 1).trim()
    }

    /** 广播状态行：结论 + 发生时刻；还没记录过时如实说「未开始投屏」。 */
    private fun statusLine(result: String?, at: Long): String {
        if (result == null) return "no record yet"
        val time = SimpleDateFormat("HH:mm:ss", Locale.US).format(Date(at))
        return "$result @$time"
    }

    /** 只读 ELF 头 5 字节，判断 so 是 32/64 位，避免把整个库读进内存。 */
    private fun elfClass(file: File): String = try {
        file.inputStream().use { input ->
            val h = ByteArray(5)
            var read = 0
            while (read < 5) {
                val n = input.read(h, read, 5 - read)
                if (n < 0) break
                read += n
            }
            if (read == 5 && h[0] == 0x7f.toByte() && h[1] == 'E'.code.toByte() &&
                h[2] == 'L'.code.toByte() && h[3] == 'F'.code.toByte()
            ) {
                when (h[4].toInt()) { 1 -> "ELF32"; 2 -> "ELF64"; else -> "ELF?" }
            } else "?"
        }
    } catch (t: Throwable) {
        "?"
    }
}
