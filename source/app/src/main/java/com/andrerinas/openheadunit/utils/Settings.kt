package com.andrerinas.openheadunit.utils

import android.annotation.SuppressLint
import android.content.ComponentName
import android.content.Context
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.location.Location
import android.os.Build
import com.andrerinas.openheadunit.aap.MediaKeyRoutingPolicy
import com.andrerinas.openheadunit.aap.VideoFaultInjector
import com.andrerinas.openheadunit.decoder.DeviceMemoryProfile
import com.andrerinas.openheadunit.aap.PlaybackFocusPolicy
import com.andrerinas.openheadunit.aap.protocol.proto.Control
import com.andrerinas.openheadunit.connection.UsbDeviceCompat

/**
 * Default sunrise/sunset reference point: **成都市双流区** (30.5728 N, 103.9235 E).
 *
 * Upstream shipped `32.0864169, 34.7557871` (Haifa, the original author's location) as the
 * fallback for both `lastKnownLocation` and the fixed sunrise point. That is not a harmless
 * placeholder here: `TwilightCalculator` produces **absolute UTC** sunrise/sunset instants for
 * the given meridian and compares them against the current time, so evaluating Beijing
 * (116.4 E) at 34.8 E shifts day/night by roughly (116.4-34.8)/15 ≈ 5.4 hours — Beijing 18:00
 * sunset would be judged as midday. And in ICCOA/CarWith mode nothing ever writes
 * `lastKnownLocation` (only `AapBroadcastReceiver` does, from a phone-forwarded Android Auto
 * location), so that stale value is what AUTO would silently use, with no log line at all.
 *
 * A Chengdu point is a sane default for the cars this fork targets, but note it is still only a
 * guess about *this* vehicle's position: `IccoaNightSourcePolicy` therefore refuses to trust AUTO
 * unless there is a live fix or the user deliberately enabled the fixed point.
 */
const val DEFAULT_SUN_LATITUDE = 30.5728
const val DEFAULT_SUN_LONGITUDE = 103.9235

class Settings(private val context: Context) {

    private val _prefs: SharedPreferences? by lazy {
        try {
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        } catch (e: Exception) {
            null
        }
    }

    private val prefs: SharedPreferences
        get() = _prefs ?: throw IllegalStateException("SharedPreferences in credential encrypted storage are not available until after user is unlocked")

    fun isConnectingDevice(deviceCompat: UsbDeviceCompat): Boolean {
        val allowDevices = prefs.getStringSet("allow-devices", null) ?: return false
        return allowDevices.contains(deviceCompat.uniqueName)
    }

    var allowedDevices: Set<String>
        get() = prefs.getStringSet("allow-devices", HashSet<String>())!!
        set(devices) {
            prefs.edit().putStringSet("allow-devices", devices).apply()
        }

    /** 首页投屏模式（CarLink / CarLife / CarPlay），持久化跨重启保留。 */
    var projectionMode: String
        get() = prefs.getString("projection_mode", ProjectionMode.CARLINK.name)!!
        set(value) {
            prefs.edit().putString("projection_mode", value).apply()
        }

    var networkAddresses: Set<String>
        get() = prefs.getStringSet("network-addresses", HashSet<String>())!!
        set(addrs) {
            prefs.edit().putStringSet("network-addresses", addrs).apply()
        }

    var bluetoothAddress: String
        get() = prefs.getString("bt-address", "")!!
        set(value) = prefs.edit().putString("bt-address", value).apply()

    var lastKnownLocation: Location
        get() {
            val latitudeBits = prefs.getLong("last-loc-latitude", DEFAULT_SUN_LATITUDE.toRawBits())
            val longitudeBits = prefs.getLong("last-loc-longitude", DEFAULT_SUN_LONGITUDE.toRawBits())

            val location = Location("")
            location.latitude = java.lang.Double.longBitsToDouble(latitudeBits)
            location.longitude = java.lang.Double.longBitsToDouble(longitudeBits)
            return location
        }
        set(location) {
            prefs.edit()
                .putLong("last-loc-latitude", location.latitude.toRawBits())
                .putLong("last-loc-longitude", location.longitude.toRawBits())
                // 打上「真的写过」的戳：读出来的默认值是内置成都坐标，不能当作用户位置用。
                // 日出日落用它做最后一级兜底之前必须先看这一位（见 SunriseLocationPolicy）。
                .putBoolean("last-loc-user-set", true)
                .apply()
        }

    /**
     * 存储位置是否<b>真的被写入过</b>（而不是内置默认值）。
     *
     * <p>ICCOA/CarWith 运行下唯一会写 {@link #lastKnownLocation} 的是 AA 的手机转发接收器，
     * 所以这里通常是 {@code false} —— 那就意味着"没有可用坐标"，日出日落应当回退深色，
     * 而不是拿内置成都坐标算出一个偏掉几十分钟的时刻。
     */
    val hasUserSunLocation: Boolean
        get() = prefs.getBoolean("last-loc-user-set", false)

    var resolutionId: Int
        get() = prefs.getInt("resolutionId", 0)
        set(value) = prefs.edit().putInt("resolutionId", value).apply()

    // Flag to determine if the projection should stretch and ignore aspect ratio to fill the screen
    var stretchToFill: Boolean
        get() = prefs.getBoolean("stretch_to_fill", true)
        set(value) { prefs.edit().putBoolean("stretch_to_fill", value).apply() }

    // Forced scale for older devices (SurfaceView fix)
    var forcedScale: Boolean
        get() = prefs.getBoolean("forced_scale", false)
        set(value) { prefs.edit().putBoolean("forced_scale", value).apply() }

    // HUD Mode (Horizontal flip for windshield reflection)
    var hudMirroring: Boolean
        get() = prefs.getBoolean("hud_mirroring", false)
        set(value) { prefs.edit().putBoolean("hud_mirroring", value).apply() }

    var useMeasuredTouchSurface: Boolean
        get() = prefs.getBoolean("use_measured_touch_surface", true)
        set(value) { prefs.edit().putBoolean("use_measured_touch_surface", value).apply() }

    // UI Scale percentage for Home
    var uiScaleHomePercent: Int
        get() = prefs.getInt("ui-scale-home-percent", 100)
        set(value) { prefs.edit().putInt("ui-scale-home-percent", value).apply() }

    // UI Scale percentage for Settings
    var uiScaleSettingsPercent: Int
        get() = prefs.getInt("ui-scale-settings-percent", 100)
        set(value) { prefs.edit().putInt("ui-scale-settings-percent", value).apply() }

    var micSampleRate: Int
        get() = prefs.getInt("mic-sample-rate", 16000)
        set(sampleRate) {
            prefs.edit().putInt("mic-sample-rate", sampleRate).apply()
        }

    var useGpsForNavigation: Boolean
        get() = prefs.getBoolean("gps-navigation", true)
        set(value) {
            prefs.edit().putBoolean("gps-navigation", value).apply()
        }

    var bydNavigationEnabled: Boolean
        get() = prefs.getBoolean("byd-navigation-enabled", false)
        set(value) { prefs.edit().putBoolean("byd-navigation-enabled", value).apply() }

    // ---------------------------------------------------------------- instrument cluster mirror
    //
    // A sampled copy of the Android Auto picture drawn on the BYD cluster's projection display.
    // Off by default: it only does anything on a unit whose cluster is exposed as a public
    // presentation display, and a second screenful of video is not free.
    //
    // The defaults below are the values the geometry was measured at. Only [clusterMapEnabled] is
    // surfaced in the settings screen; everything else is stored here so an owner can tune it from a
    // settings backup — or with `adb shell` — without a rebuild, while the geometry is still being
    // confirmed on real firmwares.

    var clusterMapEnabled: Boolean
        get() = prefs.getBoolean("cluster-map-enabled", false)
        set(value) { prefs.edit().putBoolean("cluster-map-enabled", value).apply() }

    /**
     * Which part of the cluster display the mirror may use.
     *
     * AUTO is per-firmware (see `ClusterDisplayPolicy.viewport`) and is the only value that is safe
     * everywhere, because covering the stock instrument panels hides the speed and gear read-outs.
     */
    var clusterMapViewport: ClusterViewportMode
        get() {
            val value = prefs.getInt("cluster-map-viewport", ClusterViewportMode.AUTO.value)
            return ClusterViewportMode.fromInt(value) ?: ClusterViewportMode.AUTO
        }
        set(mode) { prefs.edit().putInt("cluster-map-viewport", mode.value).apply() }

    /**
     * When the mirror is allowed to be on.
     *
     * `ALWAYS` is the original behaviour. The other two follow the navigation channel, which is the
     * only part of Android Auto that can say whether a map is on screen and whether it is guiding a
     * route; the mirror itself sees nothing but pixels. See `ClusterTriggerPolicy` for the rules.
     */
    var clusterMapTrigger: ClusterTrigger
        get() {
            val value = prefs.getInt("cluster-map-trigger", ClusterTrigger.ALWAYS.value)
            return ClusterTrigger.fromInt(value) ?: ClusterTrigger.ALWAYS
        }
        set(mode) { prefs.edit().putInt("cluster-map-trigger", mode.value).apply() }

    /** Exact display name to use, or "" for the automatic preference order. */
    var clusterMapDisplayName: String
        get() = prefs.getString("cluster-map-display-name", "") ?: ""
        set(value) { prefs.edit().putString("cluster-map-display-name", value).apply() }

    /** Display id to pin, or -1 for the automatic order. Only consulted among usable displays. */
    var clusterMapDisplayId: Int
        get() = prefs.getInt("cluster-map-display-id", -1)
        set(value) { prefs.edit().putInt("cluster-map-display-id", value).apply() }

    /**
     * Skip the Presentation carrier and always launch a host activity instead.
     *
     * Exists because `Presentation` is not guaranteed to composite on every firmware; DiPlay's
     * working DiLink 4.0 build uses an activity on the display for exactly this reason.
     */
    var clusterMapUseHostActivity: Boolean
        get() = prefs.getBoolean("cluster-map-host-activity", false)
        set(value) { prefs.edit().putBoolean("cluster-map-host-activity", value).apply() }

    /**
     * Mirror frame rate. The phone's stream is sampled, never re-decoded, so this caps the CPU and
     * GPU cost of the copy and nothing else.
     */
    var clusterMapFps: Int
        get() = prefs.getInt("cluster-map-fps", 10)
        set(value) { prefs.edit().putInt("cluster-map-fps", value.coerceIn(1, 30)).apply() }

    var clusterMapZoomPercent: Int
        get() = prefs.getInt("cluster-map-zoom-percent", 100)
        set(value) { prefs.edit().putInt("cluster-map-zoom-percent", value.coerceIn(10, 400)).apply() }

    var clusterMapPanXPercent: Int
        get() = prefs.getInt("cluster-map-pan-x-percent", 0)
        set(value) { prefs.edit().putInt("cluster-map-pan-x-percent", value.coerceIn(-100, 100)).apply() }

    var clusterMapPanYPercent: Int
        get() = prefs.getInt("cluster-map-pan-y-percent", 0)
        set(value) { prefs.edit().putInt("cluster-map-pan-y-percent", value.coerceIn(-100, 100)).apply() }

    /**
     * Source crop as percentages of the phone's frame.
     *
     * Shrinking it is how "only the map, not Android Auto's own bars" is expressed; the crop is taken
     * before the fit, so it does not interact with [clusterMapZoomPercent].
     */
    var clusterMapSourceLeftPercent: Float
        get() = prefs.getFloat("cluster-map-src-left-percent", 0f)
        set(value) { prefs.edit().putFloat("cluster-map-src-left-percent", value.coerceIn(0f, 99f)).apply() }

    var clusterMapSourceTopPercent: Float
        get() = prefs.getFloat("cluster-map-src-top-percent", 0f)
        set(value) { prefs.edit().putFloat("cluster-map-src-top-percent", value.coerceIn(0f, 99f)).apply() }

    var clusterMapSourceRightPercent: Float
        get() = prefs.getFloat("cluster-map-src-right-percent", 100f)
        set(value) { prefs.edit().putFloat("cluster-map-src-right-percent", value.coerceIn(1f, 100f)).apply() }

    var clusterMapSourceBottomPercent: Float
        get() = prefs.getFloat("cluster-map-src-bottom-percent", 100f)
        set(value) { prefs.edit().putFloat("cluster-map-src-bottom-percent", value.coerceIn(1f, 100f)).apply() }

    /** false = whole crop visible, bars on the short axis; true = fill the viewport and clip. */
    var clusterMapCenterCrop: Boolean
        get() = prefs.getBoolean("cluster-map-center-crop", false)
        set(value) { prefs.edit().putBoolean("cluster-map-center-crop", value).apply() }

    var showNavigationNotifications: Boolean
        get() = prefs.getBoolean("show-navigation-notifications", false)
        set(value) {
            prefs.edit().putBoolean("show-navigation-notifications", value).apply()
        }

    /** Mirror phone now-playing (title, artist, duration, art) in the system media session. */
    var syncMediaSessionWithAaMetadata: Boolean
        get() = prefs.getBoolean(KEY_SYNC_MEDIA_SESSION_AA_METADATA, false)
        set(value) {
            prefs.edit().putBoolean(KEY_SYNC_MEDIA_SESSION_AA_METADATA, value).apply()
        }

    var nightMode: NightMode
        get() {
            val value = prefs.getInt("night-mode", 0)
            val mode = NightMode.fromInt(value)
            return mode!!
        }
        set(nightMode) {
            prefs.edit().putInt("night-mode", nightMode.value).apply()
        }

    var nightModeThresholdLux: Int
        get() = prefs.getInt("night-mode-threshold-lux", 100)
        set(value) {
            prefs.edit().putInt("night-mode-threshold-lux", value).apply()
        }

    var nightModeThresholdBrightness: Int
        get() = prefs.getInt("night-mode-threshold-brightness", 100)
        set(value) {
            prefs.edit().putInt("night-mode-threshold-brightness", value).apply()
        }

    var keyCodes: MutableMap<Int, Int>
        get() {
            val set = prefs.getStringSet("key-codes", mutableSetOf())!!
            val map = mutableMapOf<Int, Int>()
            set.forEach {
                val codes = it.split("-")
                map[codes[0].toInt()] = codes[1].toInt()
            }
            return map
        }
        set(codesMap) {
            val list: List<String> = codesMap.map { "${it.key}-${it.value}" }
            prefs.edit().putStringSet("key-codes", list.toSet()).apply()
        }

    var exporterLogLevel: LogExporter.LogLevel
        get() = LogExporter.LogLevel.entries.getOrElse(prefs.getInt(KEY_LOG_LEVEL, LogExporter.LogLevel.INFO.ordinal)) { LogExporter.LogLevel.INFO }
        set(value) { prefs.edit().putInt(KEY_LOG_LEVEL, value.ordinal).apply() }

    enum class LogSource {
        LOGCAT,
        APPLOG_FILE
    }

    enum class LogLocation {
        DEFAULT,
        DOWNLOADS
    }

    var logSource: LogSource
        get() = LogSource.entries.getOrElse(prefs.getInt(KEY_LOG_SOURCE, LogSource.LOGCAT.ordinal)) { LogSource.LOGCAT }
        set(value) { prefs.edit().putInt(KEY_LOG_SOURCE, value.ordinal).apply() }

    var logLocation: LogLocation
        get() = LogLocation.entries.getOrElse(prefs.getInt(KEY_LOG_LOCATION, LogLocation.DEFAULT.ordinal)) { LogLocation.DEFAULT }
        set(value) { prefs.edit().putInt(KEY_LOG_LOCATION, value.ordinal).apply() }

    /** Whether log capture should be active across restarts. Default: false (disabled). */
    var exporterCaptureEnabled: Boolean
        get() = prefs.getBoolean(KEY_LOG_CAPTURE_ENABLED, false)
        set(value) { prefs.edit().putBoolean(KEY_LOG_CAPTURE_ENABLED, value).apply() }
    val logLevel: Int get() = exporterLogLevel.logLevel

    var viewMode: ViewMode
        get() {
            val stored = if (prefs.contains("view-mode")) prefs.getInt("view-mode", -1) else null
            val value = com.andrerinas.openheadunit.view.ProjectionRendererPolicy.resolve(stored, Build.MODEL)
            return ViewMode.fromInt(value) ?: ViewMode.TEXTURE
        }
        set(viewMode) {
            prefs.edit().putInt("view-mode", viewMode.value).apply()
        }

    var screenOrientation: ScreenOrientation
        get() {
            val value = prefs.getInt(KEY_SCREEN_ORIENTATION, 0)
            return ScreenOrientation.fromInt(value) ?: ScreenOrientation.SYSTEM
        }
        set(orientation) {
            prefs.edit().putInt(KEY_SCREEN_ORIENTATION, orientation.value).apply()
        }

    /**
     * 首页界面自身的强制方向（2026-12-03 用户要求「旋转显示」按钮）。
     *
     * 与 [screenOrientation] 分工不同：那个只决定**投屏画布的上报序**，从不转 App 界面；
     * 这个决定 App 界面（MainActivity / 投屏页）到底横着还是竖着。
     *
     * 旋转按钮两处一起写，保证「界面转过去了、画面还是老方向」这种错位不会发生。
     *
     * 取值：0 = 跟随系统，1 = 强制横屏，2 = 强制竖屏。
     */
    var homeOrientation: Int
        get() = prefs.getInt(KEY_HOME_ORIENTATION, 0)
        set(value) {
            prefs.edit().putInt(KEY_HOME_ORIENTATION, value).apply()
        }

    /**
     * 投屏页方向（2026-12-04 用户要求「可以配置持久化」）：0 = 跟随启动页
     * （即 [homeOrientation]），1 = 横向显示，2 = 竖向显示。
     *
     * 默认 0：投屏跟随首页「旋转显示」按钮的档位；手动选过 1/2 后投屏页独立锁定，
     * 之后再按首页旋转按钮也不覆盖（要回跟随就在设置里改回来）。
     */
    var projectionOrientation: Int
        get() = prefs.getInt(KEY_PROJECTION_ORIENTATION, 0)
        set(value) {
            prefs.edit().putInt(KEY_PROJECTION_ORIENTATION, value).apply()
        }

    var pixelAspectRatioE4: Int
        get() = prefs.getInt("pixel-aspect-ratio-e4", 10000) // Default 10000 = 1.0 (square pixels)
        set(value) {
            prefs.edit().putInt("pixel-aspect-ratio-e4", value).apply()
        }

    var staticBSSID: String?
        get() = try { prefs.getString("static-bssid", "0") } catch (e: Exception) { "0" } // Default 0 for Auto
        set(value) {
            prefs.edit().putString("static-bssid", value).apply()
        }

    var fakeSpeed: Boolean
        get() = prefs.getBoolean("fake_speed", true)
        set(value) {
            prefs.edit().putBoolean("fake_speed", value).apply()
        }

    var gestureHintShown: Boolean
        get() = prefs.getBoolean("gesture_hint_shown", false)
        set(value) {
            prefs.edit().putBoolean("gesture_hint_shown", value).apply()
        }

    // One-time notice telling users the app is being rebranded. Shown once on the home screen.
    // The key is versioned on purpose: an earlier build could spend the original flag behind the
    // onboarding wizard without the notice ever being seen, so a new key lets the corrected
    // notice reach everyone once, including users who still carry the old flag.
    var renameNoticeShown: Boolean
        get() = prefs.getBoolean("rename_notice_shown_v2", false)
        set(value) {
            prefs.edit().putBoolean("rename_notice_shown_v2", value).apply()
        }

    // Custom Insets (Screen Margins)
    var insetLeft: Int
        get() = prefs.getInt("inset-left", 0)
        set(value) { prefs.edit().putInt("inset-left", value).apply() }

    var insetTop: Int
        get() = prefs.getInt("inset-top", 0)
        set(value) { prefs.edit().putInt("inset-top", value).apply() }

    var insetRight: Int
        get() = prefs.getInt("inset-right", 0)
        set(value) { prefs.edit().putInt("inset-right", value).apply() }

    var insetBottom: Int
        get() = prefs.getInt("inset-bottom", 0) // DiLink fullscreen is handled by BydFullscreen (no letterbox inset)
        set(value) { prefs.edit().putInt("inset-bottom", value).apply() }

    // Cached Surface Dimensions (used to avoid mismatch flicker on next start)
    var cachedSurfaceWidth: Int
        get() = prefs.getInt("cached-surface-width", 0)
        set(value) { prefs.edit().putInt("cached-surface-width", value).apply() }

    var cachedSurfaceHeight: Int
        get() = prefs.getInt("cached-surface-height", 0)
        set(value) { prefs.edit().putInt("cached-surface-height", value).apply() }

    var cachedSurfaceSettingsHash: Int
        get() = prefs.getInt("cached-surface-settings-hash", 0)
        set(value) { prefs.edit().putInt("cached-surface-settings-hash", value).apply() }

    // Legacy Margins (can be removed later if unused)
    var marginLeft: Int
        get() = prefs.getInt("margin-left", 0)
        set(value) { prefs.edit().putInt("margin-left", value).apply() }

    var marginTop: Int
        get() = prefs.getInt("margin-top", 0)
        set(value) { prefs.edit().putInt("margin-top", value).apply() }

    var marginRight: Int
        get() = prefs.getInt("margin-right", 0)
        set(value) { prefs.edit().putInt("margin-right", value).apply() }

    var marginBottom: Int
        get() = prefs.getInt("margin-bottom", 0)
        set(value) { prefs.edit().putInt("margin-bottom", value).apply() }

    var fullscreenMode: FullscreenMode
        get() {
            // Migration logic
            if (!prefs.contains("fullscreen-mode") && prefs.contains("start-in-fullscreen-mode")) {
                val old = prefs.getBoolean("start-in-fullscreen-mode", true)
                val migrated = if (old) FullscreenMode.IMMERSIVE else FullscreenMode.NONE
                prefs.edit().putInt("fullscreen-mode", migrated.value).apply()
                return migrated
            }
            val value = prefs.getInt("fullscreen-mode", FullscreenMode.IMMERSIVE.value)
            return FullscreenMode.fromInt(value) ?: FullscreenMode.IMMERSIVE
        }
        set(value) { prefs.edit().putInt("fullscreen-mode", value.value).apply() }

    @Deprecated("Use fullscreenMode instead")
    var startInFullscreenMode: Boolean
        get() = fullscreenMode != FullscreenMode.NONE
        set(value) { fullscreenMode = if (value) FullscreenMode.IMMERSIVE else FullscreenMode.NONE }

    var forceSoftwareDecoding: Boolean
        get() = prefs.getBoolean("force-software-decoding", false)
        set(value) { prefs.edit().putBoolean("force-software-decoding", value).apply() }

    var softwareVideoDecoder: SoftwareVideoDecoder
        get() {
            val value = prefs.getInt("software-video-decoder", SoftwareVideoDecoder.BUNDLED_FFMPEG.value)
            return SoftwareVideoDecoder.fromInt(value) ?: SoftwareVideoDecoder.BUNDLED_FFMPEG
        }
        set(value) { prefs.edit().putInt("software-video-decoder", value.value).apply() }

    /**
     * Deliberately corrupts the projected video stream, for testing the reassembler's failure paths.
     *
     * Off, and meant to stay off. The artifact reports this exists for come from units we do not
     * have, and a healthy rig never produces the conditions that cause them - so without this there
     * is no way to show a fix works except to wait for a reporter's next drive. Every injected fault
     * is logged, so a log captured with this left on cannot be mistaken for a log of a real fault.
     */
    var debugVideoFaultInjection: VideoFaultInjector.Mode
        get() {
            if (!com.andrerinas.openheadunit.BuildConfig.DEBUG) return VideoFaultInjector.Mode.OFF
            val value = prefs.getInt("debug-video-fault-injection", VideoFaultInjector.Mode.OFF.value)
            return VideoFaultInjector.Mode.fromInt(value) ?: VideoFaultInjector.Mode.OFF
        }
        set(value) { prefs.edit().putInt("debug-video-fault-injection", value.value).apply() }

    /**
     * Overrides how much memory the video pipeline believes this device has.
     *
     * Null means measure it. Set, it lets a well-provisioned rig run the constrained path, which is
     * otherwise only reachable on hardware we do not have. Stored by name rather than by ordinal so
     * reordering the enum cannot silently change what a stored value means.
     */
    var debugForceMemoryProfile: DeviceMemoryProfile?
        get() = DeviceMemoryProfile.fromName(prefs.getString("debug-force-memory-profile", null))
        set(value) { prefs.edit().putString("debug-force-memory-profile", value?.name).apply() }

    /**
     * 「Ask for 5 GHz」——本 App 里**唯一**的 5G 开关，关掉它就是原来调试项
     * 「Force WiFi Direct onto 2.4 GHz」的替代（该调试项已删除，避免两个反向开关互相打架）。
     * 四条路都吃它：
     *
     * - **车载热点（AP，AA 路）**：开 = 热点先试 5 GHz、2.4 GHz 仅作回退（[com.andrerinas.openheadunit.aap.SoftApBandPolicy]
     *   的频段顺序由它驱动）；关 = 只按 2.4 GHz 起热点，不请求 5G。
     * - **Wi-Fi Direct（AA 路，全版本）**：开 = Android 10+ 经受支持的频段请求要 5 GHz（落在 2.4G
     *   的组会被拆掉重建），Android 9 及以下经隐藏 `setWifiP2pChannels` 请求 5G 工作信道（见
     *   [com.andrerinas.openheadunit.aap.P2pOperatingChannelPolicy]，请求是禁用频率表：P2P 固件
     *   撑不起 5G GO 的车机不会回落 2.4G 而是建不出组，bring-up 会清掉限制重试一次）；
     *   关 = Android 10+ 直接按 2.4 GHz 频段建组且不重建，Android 9 及 below 不做任何信道请求。
     * - **CarWith（ICCOA 路，不限系统版本）**：开 = 建组前经 [com.qplay.app.IccoaFiveGhzGate] 请求
     *   5G 信道，组建起后读实际频率，落在 2.4G 就停机（UCar SDK 会自行复位信道，只能尽力而为）；
     *   关 = 不偏置不校验。
     *
     * 默认关。历史：本项原名 `p2pLegacyFiveGhz`（键 `p2p-legacy-5ghz`），曾只覆盖 Wi-Fi Direct
     * 的 legacy 路（Android 10+ 恒 5G、由独立的调试开关强制 2.4）；2026-10-24 起语义扩展为全路
     * 统一开关并吸收该调试项。存储键迁移到 `ask-five-ghz`，读取时回退旧键，写入后清除旧键。
     */
    var askFiveGhz: Boolean
        get() = prefs.getBoolean("ask-five-ghz", prefs.getBoolean("p2p-legacy-5ghz", false))
        set(value) {
            prefs.edit().putBoolean("ask-five-ghz", value).remove("p2p-legacy-5ghz").apply()
        }

    /**
     * Asks for UNII-3 (channel 149) instead of UNII-1 (channel 36) when [askFiveGhz] is on.
     *
     * Both are non-DFS and channel 36 is what the reference implementations use, so this exists only
     * for a regulatory domain that refuses the lower range. Applies wherever a 5 GHz **channel** is
     * requested: the Wi-Fi Direct legacy request (API < 29, [com.andrerinas.openheadunit.aap.P2pOperatingChannelPolicy])
     * and the ICCOA pre-group bias on any Android version ([com.qplay.app.IccoaFiveGhzGate]). The
     * car hotspot's and Android 10+'s band requests choose a band only (5 GHz vs 2.4 GHz) and have
     * no channel choice, so this item cannot reach them.
     *
     * 存储键同 [askFiveGhz] 迁移到 `ask-five-ghz-upper`（旧键 `p2p-legacy-5ghz-upper` 回退后清除）。
     */
    var askFiveGhzUpperBand: Boolean
        get() = prefs.getBoolean("ask-five-ghz-upper", prefs.getBoolean("p2p-legacy-5ghz-upper", false))
        set(value) {
            prefs.edit().putBoolean("ask-five-ghz-upper", value).remove("p2p-legacy-5ghz-upper").apply()
        }

    /**
     * Asks the decoder for low-latency mode, through whichever key its vendor understands.
     *
     * Off by default, and it stays off until a log from a real device shows a component accepting the
     * key - which is this project's standing rule about vendor MediaFormat keys, written after
     * KEY_PRIORITY and KEY_OPERATING_RATE were both measured being rejected outright. The configure
     * ladder is what makes turning it on cheap to try: a rejected key now costs one retry instead of
     * the session. See [com.andrerinas.openheadunit.decoder.DecoderConfigLadder].
     */
    var debugVideoLowLatency: Boolean
        get() = prefs.getBoolean("debug-video-low-latency", false)
        set(value) { prefs.edit().putBoolean("debug-video-low-latency", value).apply() }

    /** One in this many of the targeted messages is faulted. See [debugVideoFaultInjection]. */
    var debugVideoFaultRate: Int
        get() = prefs.getInt("debug-video-fault-rate", VideoFaultInjector.DEFAULT_RATE)
        set(value) {
            prefs.edit()
                .putInt("debug-video-fault-rate", value.coerceIn(VideoFaultInjector.MIN_RATE, VideoFaultInjector.MAX_RATE))
                .apply()
        }

    /**
     * Stop injecting after this many faults, or 0 to keep going for the whole session.
     *
     * What a bounded run buys is the second half of the measurement: a stream that is still being
     * corrupted stays broken no matter what the recovery code does, so only a run that stops can
     * show whether the picture comes back. See [VideoFaultInjector.budget].
     */
    var debugVideoFaultBudget: Int
        get() = prefs.getInt("debug-video-fault-budget", VideoFaultInjector.UNLIMITED_BUDGET)
        set(value) {
            prefs.edit()
                .putInt("debug-video-fault-budget", value.coerceAtLeast(VideoFaultInjector.UNLIMITED_BUDGET))
                .apply()
        }

    var rightHandDrive: Boolean
        get() = prefs.getBoolean("right-hand-drive", false)
        set(value) { prefs.edit().putBoolean("right-hand-drive", value).apply() }

    // Vehicle info settings (sent to phone during Android Auto handshake)
    var vehicleDisplayName: String
        // Cosmetic: the phone shows this in its connection history and on the Android Auto
        // welcome screen. It is not the reported manufacturer, which stays "Google" unless
        // the user picks a real car brand — see the car step in OnboardingActivity.
        get() = prefs.getString("vehicle-display-name", "DiAuto")!!
        set(value) { prefs.edit().putString("vehicle-display-name", value).apply() }

    var vehicleMake: String
        get() = prefs.getString("vehicle-make", "Google")!!
        set(value) { prefs.edit().putString("vehicle-make", value).apply() }

    var vehicleModel: String
        get() = prefs.getString("vehicle-model", "Desktop Head Unit")!!
        set(value) { prefs.edit().putString("vehicle-model", value).apply() }

    var vehicleYear: String
        get() = prefs.getString("vehicle-year", "2025")!!
        set(value) { prefs.edit().putString("vehicle-year", value).apply() }

    var vehicleId: String
        get() = prefs.getString("vehicle-id", "headlessunit-001")!!
        set(value) { prefs.edit().putString("vehicle-id", value).apply() }

    var headUnitMake: String
        get() = prefs.getString("head-unit-make", "Google")!!
        set(value) { prefs.edit().putString("head-unit-make", value).apply() }

    var headUnitModel: String
        get() = prefs.getString("head-unit-model", "Desktop Head Unit")!!
        set(value) { prefs.edit().putString("head-unit-model", value).apply() }

    // 0 = Manual, 1 = Auto (Headunit Server), 2 = Helper (Wifi Launcher), 3 = Native AA
    var wifiConnectionMode: Int
        get() {
            // Migration: Check if old helper boolean exists
            if (prefs.contains("wifi-launcher-mode")) {
                val old = prefs.getBoolean("wifi-launcher-mode", false)
                val newMode = if (old) 2 else 1
                prefs.edit().putInt("wifi-connection-mode", newMode).remove("wifi-launcher-mode").apply()
                return newMode
            }
            // Migration: Check if native-aa-wireless was true
            if (prefs.getBoolean("native-aa-wireless", false)) {
                prefs.edit().putInt("wifi-connection-mode", 3).remove("native-aa-wireless").apply()
                return 3
            }
            return prefs.getInt("wifi-connection-mode", 3) // Native Android Auto; no companion app
        }
        set(value) { prefs.edit().putInt("wifi-connection-mode", value).apply() }

    var videoCodec: String
        get() = prefs.getString("video-codec", "Auto")!!
        set(value) { prefs.edit().putString("video-codec", value).apply() }

    var fpsLimit: Int
        get() = prefs.getInt("fps-limit", 60)
        set(value) { prefs.edit().putInt("fps-limit", value).apply() }

    var hasAcceptedDisclaimer: Boolean
        get() = prefs.getBoolean("has-accepted-disclaimer", false)
        set(value) { prefs.edit().putBoolean("has-accepted-disclaimer", value).apply() }

    var hasCompletedSetupWizard: Boolean
        get() = prefs.getBoolean("has-completed-setup-wizard", false)
        set(value) { prefs.edit().putBoolean("has-completed-setup-wizard", value).apply() }

    // Version of the onboarding flow the user has already seen. When this is lower than
    // CURRENT_ONBOARDING_VERSION the wizard is shown again (so upgraders see new steps once).
    // Migration: users who finished the old dialog wizard are treated as having seen version 1.
    var onboardingVersion: Int
        get() {
            if (!prefs.contains("onboarding-version") &&
                prefs.getBoolean("has-completed-setup-wizard", false)) {
                return 1
            }
            return prefs.getInt("onboarding-version", 0)
        }
        set(value) { prefs.edit().putInt("onboarding-version", value).apply() }

    // One-shot: the wizard changed the rendering backend, so on the next projection we ask the user
    // to confirm the picture is visible (a wrong renderer can leave a black screen while audio still
    // works, and a broken SurfaceView cannot be detected automatically). See issue #767.
    var pendingRendererConfirm: Boolean
        get() = prefs.getBoolean("pending-renderer-confirm", false)
        set(value) { prefs.edit().putBoolean("pending-renderer-confirm", value).apply() }

    // How the user primarily connects. Drives which options are surfaced in the Basic tab
    // (e.g. cable users do not see the Wireless Connection group there). UNSET shows everything.
    var primaryConnection: ConnectionKind
        get() = ConnectionKind.fromInt(prefs.getInt("primary-connection", ConnectionKind.NATIVE_AA.value))
        set(value) { prefs.edit().putInt("primary-connection", value.value).apply() }

    /**
     * The connection types the user actually uses (multi-select). Drives which settings are shown.
     * Empty = nothing chosen yet, so everything is shown. Migrated once from the legacy
     * single-choice [primaryConnection].
     */
    var connectionModes: Set<ConnectionMode>
        get() {
            val stored = prefs.getStringSet("connection-modes", null)
            if (stored != null) return stored.mapNotNull { ConnectionMode.fromKey(it) }.toSet()
            val migrated = migrateLegacyConnectionModes()
            connectionModes = migrated
            return migrated
        }
        set(value) {
            prefs.edit().putStringSet("connection-modes", value.map { it.key }.toSet()).apply()
        }

    private fun migrateLegacyConnectionModes(): Set<ConnectionMode> = when (primaryConnection) {
        ConnectionKind.USB_CABLE, ConnectionKind.USB_WIRELESS_ADAPTER -> setOf(ConnectionMode.USB)
        ConnectionKind.WIFI, ConnectionKind.NATIVE_AA -> setOf(ConnectionMode.WIFI)
        ConnectionKind.SELF_MODE -> setOf(ConnectionMode.SELF)
        ConnectionKind.ALL -> setOf(ConnectionMode.USB, ConnectionMode.WIFI)
        ConnectionKind.UNSET -> emptySet()
    }

    /** Whether USB-related settings should be shown (empty selection shows everything). */
    fun showsUsb(): Boolean = connectionModes.isEmpty() || ConnectionMode.USB in connectionModes
    /** Whether WiFi/wireless settings should be shown (empty selection shows everything). */
    fun showsWifi(): Boolean = connectionModes.isEmpty() || ConnectionMode.WIFI in connectionModes
    /** The external-GPS choice only applies when a phone is connected; false only for Self-only. */
    fun showsExternalGps(): Boolean = showsUsb() || showsWifi()

    var autoConnectLastSession: Boolean
        get() = prefs.getBoolean("auto-connect-last-session", true)
        set(value) { prefs.edit().putBoolean("auto-connect-last-session", value).apply() }

    var autoConnectSingleUsbDevice: Boolean
        get() = prefs.getBoolean("auto-connect-single-usb", false)
        set(value) { prefs.edit().putBoolean("auto-connect-single-usb", value).apply() }

    var lastConnectionType: String
        get() = prefs.getString("last-connection-type", "")!!
        set(value) { prefs.edit().putString("last-connection-type", value).apply() }

    var lastConnectionIp: String
        get() = prefs.getString("last-connection-ip", "")!!
        set(value) { prefs.edit().putString("last-connection-ip", value).apply() }

    var lastConnectionUsbDevice: String
        get() = prefs.getString("last-connection-usb-device", "")!!
        set(value) { prefs.edit().putString("last-connection-usb-device", value).apply() }

    fun saveLastConnection(type: String, ip: String = "", usbDevice: String = "") {
        lastConnectionType = type
        lastConnectionIp = ip
        lastConnectionUsbDevice = usbDevice
    }

    fun clearLastConnection() {
        lastConnectionType = ""
        lastConnectionIp = ""
        lastConnectionUsbDevice = ""
    }

    var enableAudioSink: Boolean
        get() = prefs.getBoolean("enable-audio-sink", true)
        set(value) { prefs.edit().putBoolean("enable-audio-sink", value).apply() }

    /** BYD manages A2DP outside Android's normal Bluetooth profile reporting. */
    var musicViaBluetooth: Boolean
        get() = prefs.getBoolean("music-via-bluetooth", Build.MODEL == "DiLink5.1")
        set(value) { prefs.edit().putBoolean("music-via-bluetooth", value).apply() }

    val effectivePlaybackFocusMode: PlaybackFocusPolicy.Mode
        get() = if (musicViaBluetooth) PlaybackFocusPolicy.Mode.NEVER else playbackFocusMode

    @Suppress("DEPRECATION")
    val displayRefreshRate: Float
        get() = (context.getSystemService(Context.WINDOW_SERVICE) as android.view.WindowManager)
            .defaultDisplay.refreshRate

    var staticAudioFocus: Boolean
        get() = prefs.getBoolean("static-audio-focus", false)
        set(value) { prefs.edit().putBoolean("static-audio-focus", value).apply() }

    // Whether AA playback takes system audio focus, so another local player (typically the car
    // radio) pauses while it runs. AUTO skips it when a Bluetooth media link is up, because the
    // A2DP sink answers our focus grab by pausing the phone that is feeding us. See
    // PlaybackFocusPolicy for the whole story; ALWAYS and NEVER are the manual overrides.
    var playbackFocusMode: PlaybackFocusPolicy.Mode
        get() = PlaybackFocusPolicy.Mode.fromInt(
            prefs.getInt("playback-focus-mode", PlaybackFocusPolicy.Mode.AUTO.value)
        )
        set(value) { prefs.edit().putInt("playback-focus-mode", value.value).apply() }

    // Whether the physical media buttons reach Android Auto, or are left to the Bluetooth side that
    // may already act on the same press — two consumers of one button skip two tracks. See
    // MediaKeyRoutingPolicy. ALWAYS is the stored zero value so an unset preference keeps the
    // behaviour every existing install has.
    var mediaKeyRouting: MediaKeyRoutingPolicy.Mode
        get() = MediaKeyRoutingPolicy.Mode.fromInt(
            prefs.getInt("media-key-routing", MediaKeyRoutingPolicy.Mode.ALWAYS.value)
        )
        set(value) { prefs.edit().putInt("media-key-routing", value.value).apply() }

    // =====================================================================
    // iCAR03 定制项（本 fork 新增）
    // =====================================================================

    /**
     * iCAR03 方控：投屏期间用前台 MediaSession 接管方向盘媒体键并转发到手机
     * （SteeringWheelKeyForwarder）。默认开——WeCar ROM 把方控媒体键派给系统里
     * 最近活跃的 MediaSession，而 QPlay 在 ICCOA-only 清理后已不再持有任何
     * MediaSession，不接管就等于没有方控。
     */
    var steeringWheelMediaKeys: Boolean
        get() = prefs.getBoolean("steering-wheel-media-keys", true)
        set(value) { prefs.edit().putBoolean("steering-wheel-media-keys", value).apply() }

    /**
     * CAN 方控键值（2026-12-13 用户要求开放填写）。
     *
     * 注意这是**奇瑞 CAN 语义的键码，不是 Android KeyEvent 键码**：CAN 163 是「上一首」，
     * 而 Android 的 163 恰好是 KEYCODE_MEDIA_NEXT，直接透传会左右反掉，所以必须显式映射。
     * 默认值是 iCAR03 实车实测（2026-11-16）。其它奇瑞车型若键码不同，可在
     * 「方向盘按键」页按侦听到的值改；非奇瑞车机没有 com.chery.virtualcarservice，
     * 这条路绑不上，应改用该页的 Android 键码映射（按下即捕获）。
     *
     * 填 0 表示该功能不接管（收到对应键值只记日志、不转发）。
     */
    var canKeyPrevious: Int
        get() = prefs.getInt("can-key-previous", 163)
        set(value) { prefs.edit().putInt("can-key-previous", value).apply() }

    var canKeyNext: Int
        get() = prefs.getInt("can-key-next", 165)
        set(value) { prefs.edit().putInt("can-key-next", value).apply() }

    var canKeyPlayPause: Int
        get() = prefs.getInt("can-key-play-pause", 28)
        set(value) { prefs.edit().putInt("can-key-play-pause", value).apply() }

    /**
     * IccoaManager 的低端车机偏好文件（`mi_auto_lowend`）。投屏帧率/HEVC 由 SDK 初始化
     * （buildConfig）读取，故意与主 settings 分家：SDK 在 Application 早期初始化，
     * 届时可能还没有任何 UI 去触碰主 prefs。
     */
    private val lowendPrefs: SharedPreferences
        get() = context.getSharedPreferences(LOWEND_PREFS_NAME, Context.MODE_PRIVATE)

    /** 投屏帧率（15..60）。默认 60（iCAR03 实测可跑；低端车机可回 30 换音频余量）。 */
    var castFps: Int
        get() = lowendPrefs.getInt("cast_fps", 60)
        set(value) { lowendPrefs.edit().putInt("cast_fps", value.coerceIn(15, 60)).apply() }

    /**
     * 投屏逻辑 DPI（0..640）。0 = 自动（车机真实密度，钳 120..640）。
     * 手机按这个值缩放 CarLink UI —— 调低则排布更密、组件更多（用户反馈「原版」更紧凑好看），
     * 调高则更稀疏。SDK 初始化时读取，重启应用后生效。
     */
    var castDpi: Int
        get() = lowendPrefs.getInt("cast_dpi", 0)
        set(value) { lowendPrefs.edit().putInt("cast_dpi", value.coerceIn(0, 640)).apply() }

    /** 投屏视频编码：true=H.265/HEVC（更省带宽），false=H.264。默认开，车机解码吃力可关。 */
    var castHevc: Boolean
        get() = lowendPrefs.getBoolean("cast_hevc", true)
        set(value) { lowendPrefs.edit().putBoolean("cast_hevc", value).apply() }

    /**
     * 投屏分辨率档：0 = 2K（默认，协商画布等比放大到长边 2560，手机端按更高分辨率编码、
     * 车机缩放显示）；1 = 1080p（长边 1920，面板原生直报）；2 = 720p（长边 1280，低带宽 /
     * 低端车机降档用）。改档重连生效（会话内切换 = 断开当前会话）。与 castFps 同家（SDK init 时经
     * buildConfig 读取）。
     *
     * 键名带 2：初版 0=1080p/1=720p，砍 720p 换 2K 时改语义并换键，避免老安装里
     * 存的 1（=720p）被新语义误读成 1080p。与 IccoaManager.PREF_CAST_RESOLUTION 同字面量。
     */
    var castResolution: Int
        get() = lowendPrefs.getInt("cast_resolution2", 0)
        set(value) { lowendPrefs.edit().putInt("cast_resolution2", value.coerceIn(0, 2)).apply() }

    /**
     * 有线档打断自动恢复（2026-12-17）：微信提示音等把手机音乐暂停后，车机自动补发
     * PLAY 恢复播放（判定见 WiredAutoResumePolicy）。仅有线档生效 —— 无线/热点音乐走
     * 独立通道，本就不受提示音影响。默认开。与 IccoaManager 同键同文件（mi_auto_lowend）。
     */
    var wiredAutoResume: Boolean
        get() = lowendPrefs.getBoolean("wired_auto_resume", true)
        set(value) { lowendPrefs.edit().putBoolean("wired_auto_resume", value).apply() }

    var separateAudioStreams: Boolean
        get() = prefs.getBoolean("separate-audio-streams", false)
        set(value) { prefs.edit().putBoolean("separate-audio-streams", value).apply() }

    var micInputSource: Int
        get() = prefs.getInt("mic-input-source", 0) // Default: DEFAULT
        set(value) { prefs.edit().putInt("mic-input-source", value).apply() }

    var audioLatencyMultiplier: Int
        get() = prefs.getInt("audio-latency-multiplier", 8)
        set(value) { prefs.edit().putInt("audio-latency-multiplier", value).apply() }

    // Chunks the audio thread may hold before it starts dropping, or 0 for no limit. Bounded by
    // default: with no limit a link that stalls for a few hundred milliseconds hands over the
    // backlog in one burst and every chunk of it is played, so audio ends up running that far
    // behind the picture and never catches up. Dropping instead costs a moment of sound and keeps
    // the two together. 0 remains selectable for anyone who prefers the gap-free audio.
    //
    // The bound has to clear the window we hand the phone, or we drop sound the protocol told it
    // to send: AapControl advertises max_unacked 30 for wireless audio, so a burst that size is
    // legal and must fit. A chunk is one AAP message and its duration follows the channel's
    // config: around 20ms on 48kHz stereo media, several times that on the 16kHz mono guidance
    // channel, so this cannot be stated in milliseconds from here.
    var audioQueueCapacity: Int
        get() = prefs.getInt("audio-queue-capacity", 50)
        set(value) { prefs.edit().putInt("audio-queue-capacity", value).apply() }

    var useAacAudio: Boolean
        get() = prefs.getBoolean("use-aac-audio", false)
        set(value) { prefs.edit().putBoolean("use-aac-audio", value).apply() }

    var micEchoCanceler: Boolean
        get() = prefs.getBoolean("mic-echo-canceler", false)
        set(value) { prefs.edit().putBoolean("mic-echo-canceler", value).apply() }

    // Attach dummy Equalizer effect to AudioTrack/AudioMixer session to force HW DSP hardware routing
    var attachHwDspEqualizer: Boolean
        get() = prefs.getBoolean("attach_hw_dsp_equalizer", false)
        set(value) { prefs.edit().putBoolean("attach_hw_dsp_equalizer", value).apply() }

    var micNoiseSuppressor: Boolean
        get() = prefs.getBoolean("mic-noise-suppressor", false)
        set(value) { prefs.edit().putBoolean("mic-noise-suppressor", value).apply() }

    var micAutoGainControl: Boolean
        get() = prefs.getBoolean("mic-auto-gain-control", false)
        set(value) { prefs.edit().putBoolean("mic-auto-gain-control", value).apply() }

    var useNativeSsl: Boolean
        get() = prefs.getBoolean("use-native-ssl", false)
        set(value) { prefs.edit().putBoolean("use-native-ssl", value).apply() }

    var autoStartSelfMode: Boolean
        get() = prefs.getBoolean("auto-start-self-mode", false)
        set(value) { prefs.edit().putBoolean("auto-start-self-mode", value).apply() }

    var autoStartOnUsb: Boolean
        get() = prefs.getBoolean("auto-start-on-usb", false)
        set(value) { prefs.edit().putBoolean("auto-start-on-usb", value).apply() }

    var autoStartOnBoot: Boolean
        get() = prefs.getBoolean("auto-start-on-boot", true)
        set(value) { prefs.edit().putBoolean("auto-start-on-boot", value).apply() }

    var autoStartOnScreenOn: Boolean
        get() = prefs.getBoolean("auto-start-on-screen-on", false)
        set(value) { prefs.edit().putBoolean("auto-start-on-screen-on", value).apply() }

    var autoStartOnWifi: Boolean
        get() = prefs.getBoolean("auto-start-on-wifi", false)
        set(value) { prefs.edit().putBoolean("auto-start-on-wifi", value).apply() }

    var autoStartWifiSsid: String
        get() = prefs.getString("auto-start-wifi-ssid", "")!!
        set(value) { prefs.edit().putString("auto-start-wifi-ssid", value).apply() }

    /** 「插线自动拉起」总开关（2026-12-17 起真正生效，此前该偏好没有任何实际效果）。 */
    var listenForUsbDevices: Boolean
        get() = prefs.getBoolean("listen-for-usb-devices", true)
        set(value) { prefs.edit().putBoolean("listen-for-usb-devices", value).apply() }

    /**
     * USB 自动拉起忽略列表（0.7.17）：插线自动拉起改成 CarLink 同款「按设备类别匹配」后，
     * U 盘之类也会拉起应用；在这里登记的设备（"vid:pid" 小写十六进制，如 "0781:5583"）
     * 插上时不跳转、不打扰。设置 → 自动连接 → USB 拉起忽略列表 里勾选。
     */
    var ignoredUsbDevices: Set<String>
        get() = prefs.getStringSet("usb-ignore-devices", emptySet()) ?: emptySet()
        set(value) { prefs.edit().putStringSet("usb-ignore-devices", value).apply() }

    fun isUsbDeviceIgnored(vendorId: Int, productId: Int): Boolean =
        String.format(java.util.Locale.US, "%04x:%04x", vendorId, productId) in ignoredUsbDevices

    var showToastMessages: Boolean
        get() = prefs.getBoolean("show-toast-messages", true)
        set(value) { prefs.edit().putBoolean("show-toast-messages", value).apply() }

    var reopenOnReconnection: Boolean
        get() = prefs.getBoolean("reopen-on-reconnection", true)
        set(value) { prefs.edit().putBoolean("reopen-on-reconnection", value).apply() }

    var autoConnectPriorityOrder: List<String>
        get() {
            val stored = prefs.getString("auto-connect-priority-order", null)
            val order = if (stored.isNullOrEmpty()) {
                DEFAULT_AUTO_CONNECT_ORDER.toMutableList()
            } else {
                stored.split(",").toMutableList()
            }
            // Migration safety: append any missing methods at end
            for (method in DEFAULT_AUTO_CONNECT_ORDER) {
                if (method !in order) {
                    order.add(method)
                }
            }
            // Remove unknown methods
            order.retainAll(DEFAULT_AUTO_CONNECT_ORDER)
            return order
        }
        set(value) {
            prefs.edit().putString("auto-connect-priority-order", value.joinToString(",")).apply()
        }

    var autoStartBluetoothDeviceMacs: Set<String>
        get() {
            var macs = prefs.getStringSet("auto-start-bt-macs", null)
            if (macs == null) {
                val legacyMac = prefs.getString("auto-start-bt-mac", "") ?: ""
                macs = if (legacyMac.isNotEmpty()) setOf(legacyMac) else emptySet()
                prefs.edit().putStringSet("auto-start-bt-macs", macs).apply()
            }
            return macs
        }
        set(value) {
            prefs.edit().putStringSet("auto-start-bt-macs", value).apply()
        }

    var autoStartBluetoothDeviceName: String
        get() = prefs.getString("auto-start-bt-name", "")!!
        set(value) { prefs.edit().putString("auto-start-bt-name", value).apply() }

    var autoStartBluetoothDeviceMac: String
        get() = autoStartBluetoothDeviceMacs.firstOrNull() ?: ""
        set(value) {
            val current = autoStartBluetoothDeviceMacs.toMutableSet()
            if (value.isNotEmpty()) {
                current.add(value)
            } else {
                current.clear()
            }
            autoStartBluetoothDeviceMacs = current
        }

    var appLanguage: String
        get() = LocaleHelper.preference(context)
        set(value) { LocaleHelper.save(context, value) }

    var mediaVolumeOffset: Int
        get() = prefs.getInt("media-volume-offset", 0)
        set(value) { prefs.edit().putInt("media-volume-offset", value).apply() }

    var assistantVolumeOffset: Int
        get() = prefs.getInt("assistant-volume-offset", 0)
        set(value) { prefs.edit().putInt("assistant-volume-offset", value).apply() }

    var navigationVolumeOffset: Int
        get() = prefs.getInt("navigation-volume-offset", 0)
        set(value) { prefs.edit().putInt("navigation-volume-offset", value).apply() }

    // Custom loading screen
    var loadingScreenMediaPath: String
        get() = prefs.getString("loading-screen-media-path", "")!!
        set(value) { prefs.edit().putString("loading-screen-media-path", value).apply() }

    var loadingScreenMediaType: String
        get() = prefs.getString("loading-screen-media-type", "")!!
        set(value) { prefs.edit().putString("loading-screen-media-type", value).apply() }

    var loadingScreenShowText: Boolean
        get() = prefs.getBoolean("loading-screen-show-text", false)
        set(value) { prefs.edit().putBoolean("loading-screen-show-text", value).apply() }

    var loadingScreenKeepAspectRatio: Boolean
        get() = prefs.getBoolean("loading-screen-keep-aspect-ratio", true)
        set(value) { prefs.edit().putBoolean("loading-screen-keep-aspect-ratio", value).apply() }

    var loadingScreenLoopVideo: Boolean
        get() = prefs.getBoolean("loading-screen-loop-video", true)
        set(value) { prefs.edit().putBoolean("loading-screen-loop-video", value).apply() }

    var loadingScreenScalePercent: Int
        get() = prefs.getInt("loading-screen-scale-percent", 100)
        set(value) { prefs.edit().putInt("loading-screen-scale-percent", value).apply() }

    @SuppressLint("ApplySharedPref")
    fun commit() {
        prefs.edit().commit()
    }

    @SuppressLint("ApplySharedPref")
    fun reset() {
        prefs.edit().clear().commit()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            syncAutoStartOnBootToDeviceStorage(context, false)
            syncAutoStartOnScreenOnToDeviceStorage(context, false)
            syncAutoStartOnUsbToDeviceStorage(context, false)
            syncAutoStartOnWifiToDeviceStorage(context, false)
            syncListenForUsbDevicesToDeviceStorage(context, true)
            syncAutoStartBtMacToDeviceStorage(context, "")
        }
    }

    enum class Resolution(val id: Int, val resName: String, val width: Int, val height: Int, val codec: Control.Service.MediaSinkService.VideoConfiguration.VideoCodecResolutionType?) {
        AUTO(0, "Auto",0, 0, null),
        _800x480(1, "480p", 800, 480, Control.Service.MediaSinkService.VideoConfiguration.VideoCodecResolutionType._800x480),
        _1280x720(2, "720p", 1280, 720, Control.Service.MediaSinkService.VideoConfiguration.VideoCodecResolutionType._1280x720),
        _1920x1080(3, "1080p", 1920, 1080, Control.Service.MediaSinkService.VideoConfiguration.VideoCodecResolutionType._1920x1080),
        _2560x1440(4, "1440p (2K)", 2560, 1440, Control.Service.MediaSinkService.VideoConfiguration.VideoCodecResolutionType._2560x1440),
        _3840x2160(5, "2160p (4K)", 3840, 2160, Control.Service.MediaSinkService.VideoConfiguration.VideoCodecResolutionType._3840x2160);

        companion object {
            private val map = values().associateBy(Resolution::id)
            fun fromId(id: Int) = map[id]
            val allRes: Array<String>
                get() = values().map { it.resName }.toTypedArray()
            val allResolutions: Array<Resolution>
                get() = values()
        }
    }

    enum class SoftwareVideoDecoder(val value: Int) {
        DEVICE_MEDIACODEC(0),
        BUNDLED_FFMPEG(1);

        companion object {
            private val map = values().associateBy(SoftwareVideoDecoder::value)
            fun fromInt(value: Int) = map[value]
        }
    }

    enum class ConnectionKind(val value: Int) {
        UNSET(-1),
        USB_CABLE(0),
        USB_WIRELESS_ADAPTER(1),
        WIFI(2),
        NATIVE_AA(3),
        SELF_MODE(4),
        ALL(5);

        val isWireless: Boolean
            get() = this == USB_WIRELESS_ADAPTER || this == WIFI || this == NATIVE_AA

        /** Whether USB-only settings should be hidden for this connection choice. */
        fun hidesUsb(): Boolean = this == WIFI || this == NATIVE_AA || this == SELF_MODE

        /** Whether WiFi/Bluetooth settings should be hidden for this connection choice.
         * (Bluetooth is used to bridge WiFi, so it counts as WiFi scope.) */
        fun hidesWifi(): Boolean = this == USB_CABLE || this == USB_WIRELESS_ADAPTER || this == SELF_MODE

        companion object {
            private val map = values().associateBy(ConnectionKind::value)
            fun fromInt(value: Int) = map[value] ?: UNSET
        }
    }

    /** A connection type the user can pick in the multi-select (USB, WiFi or Self Mode). */
    enum class ConnectionMode(val key: String) {
        USB("usb"), WIFI("wifi"), SELF("self");

        companion object {
            fun fromKey(k: String) = values().firstOrNull { it.key == k }
        }
    }

    enum class NightMode(val value: Int) {
        AUTO(0),
        DAY(1),
        NIGHT(2),
        MANUAL_TIME(3),
        LIGHT_SENSOR(4),
        SCREEN_BRIGHTNESS(5),
        CAR_SIGNAL(6),
        LOCATION(7);

        companion object {
            private val map = NightMode.values().associateBy(NightMode::value)
            fun fromInt(value: Int) = map[value]
        }
    }

    var nightModeManualStart: Int
        get() = prefs.getInt("night-mode-manual-start", 1140) // Default 19:00 (19 * 60)
        set(value) {
            prefs.edit().putInt("night-mode-manual-start", value).apply()
        }

    var nightModeManualEnd: Int
        get() = prefs.getInt("night-mode-manual-end", 420) // Default 07:00 (7 * 60)
        set(value) {
            prefs.edit().putInt("night-mode-manual-end", value).apply()
        }

    // Shared fixed point used as the sunrise/sunset reference when [useFixedSunriseLocation]
    // is on. Used by BOTH the app theme (AppTheme.AUTO_SUNRISE) and the Android Auto night
    // mode (NightMode.AUTO) so head units without GPS still compute correct day/night.
    // Defaults mirror lastKnownLocation - see DEFAULT_SUN_LATITUDE / DEFAULT_SUN_LONGITUDE
    // for why those are Chengdu and not upstream's Haifa.
    var useFixedSunriseLocation: Boolean
        get() = prefs.getBoolean("use-fixed-sun-location", false)
        set(value) { prefs.edit().putBoolean("use-fixed-sun-location", value).apply() }

    var fixedSunriseLatitude: Double
        get() = java.lang.Double.longBitsToDouble(
            prefs.getLong("fixed-sun-latitude", DEFAULT_SUN_LATITUDE.toRawBits())
        )
        set(value) {
            prefs.edit().putLong("fixed-sun-latitude", value.toRawBits()).apply()
        }

    var fixedSunriseLongitude: Double
        get() = java.lang.Double.longBitsToDouble(
            prefs.getLong("fixed-sun-longitude", DEFAULT_SUN_LONGITUDE.toRawBits())
        )
        set(value) {
            prefs.edit().putLong("fixed-sun-longitude", value.toRawBits()).apply()
        }


    // Suppresses the "internet required" notice before opening the map picker once the
    // user has chosen "don't show again".
    var hideMapInternetNotice: Boolean
        get() = prefs.getBoolean("hide-map-internet-notice", false)
        set(value) { prefs.edit().putBoolean("hide-map-internet-notice", value).apply() }

    // User-defined places (Home, Garage, ...) for the "Location (by area)" theme mode.
    var geofenceLocations: List<com.andrerinas.openheadunit.location.GeofenceLocation>
        get() = com.andrerinas.openheadunit.location.GeofenceLocation.listFromJson(
            prefs.getString("geofence-locations", "[]")
        )
        set(value) {
            val json = com.andrerinas.openheadunit.location.GeofenceLocation.listToJson(value)
            prefs.edit().putString("geofence-locations", json).apply()
        }

    // Appearance to use in "Location (by area)" mode when outside every saved place.
    var locationOutsideNight: Boolean
        get() = prefs.getBoolean("location-outside-night", false)
        set(value) { prefs.edit().putBoolean("location-outside-night", value).apply() }

    // App Theme independent threshold/time settings (separate from Night Mode)
    var appThemeThresholdLux: Int
        get() = prefs.getInt("app-theme-threshold-lux", 100)
        set(value) { prefs.edit().putInt("app-theme-threshold-lux", value).apply() }

    var appThemeThresholdBrightness: Int
        get() = prefs.getInt("app-theme-threshold-brightness", 100)
        set(value) { prefs.edit().putInt("app-theme-threshold-brightness", value).apply() }

    var appThemeManualStart: Int
        get() = prefs.getInt("app-theme-manual-start", 1140)
        set(value) { prefs.edit().putInt("app-theme-manual-start", value).apply() }

    var appThemeManualEnd: Int
        get() = prefs.getInt("app-theme-manual-end", 420)
        set(value) { prefs.edit().putInt("app-theme-manual-end", value).apply() }
    var showFpsCounter: Boolean
        get() = prefs.getBoolean("show-fps-counter", false)
        set(value) {
            prefs.edit().putBoolean("show-fps-counter", value).apply()
        }

    companion object {
        const val PREFS_NAME = "settings"

        /** IccoaManager 使用的低端车机偏好文件名（cast_fps / cast_hevc / transport / ap_reuse）。 */
        const val LOWEND_PREFS_NAME = "mi_auto_lowend"

        const val CONNECTION_TYPE_WIFI = "wifi"
        const val CONNECTION_TYPE_USB = "usb"
        const val CONNECTION_TYPE_NEARBY = "nearby"

        /** SharedPreferences key; also used by [AapService] for change listener. */
        const val KEY_SYNC_MEDIA_SESSION_AA_METADATA = "sync-media-session-aa-metadata"

        /** SharedPreferences key; also used by [AapService] for change listener. */
        const val KEY_LOG_LEVEL = "log-level"
        const val KEY_LOG_SOURCE = "log-source"
        const val KEY_LOG_LOCATION = "log-location"
        /** Persist whether log capture should be active across restarts. */
        const val KEY_LOG_CAPTURE_ENABLED = "log-capture-enabled"

        const val KEY_MEDIA_VOLUME_OFFSET = "media-volume-offset"
        const val KEY_ASSISTANT_VOLUME_OFFSET = "assistant-volume-offset"
        const val KEY_NAVIGATION_VOLUME_OFFSET = "navigation-volume-offset"

        const val AUTO_CONNECT_LAST_SESSION = "last-session"
        const val AUTO_CONNECT_SELF_MODE = "self-mode"
        const val AUTO_CONNECT_SINGLE_USB = "single-usb"

        val DEFAULT_AUTO_CONNECT_ORDER = listOf(
            AUTO_CONNECT_LAST_SESSION,
            AUTO_CONNECT_SELF_MODE,
            AUTO_CONNECT_SINGLE_USB
        )

        private const val DEVICE_PREFS_NAME = "settings_device_protected"
        private const val KEY_AUTO_START_ON_BOOT = "auto-start-on-boot"

        /**
         * Reads auto-start-on-boot from device-protected storage (API 24+),
         * falling back to regular prefs on older devices.
         * Safe to call during locked boot when credential storage is unavailable.
         */
        fun isAutoStartOnBootEnabled(context: Context): Boolean {
            val prefs = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                val deviceContext = context.createDeviceProtectedStorageContext()
                deviceContext.getSharedPreferences(DEVICE_PREFS_NAME, Context.MODE_PRIVATE)
            } else {
                context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            }
            return prefs.getBoolean(KEY_AUTO_START_ON_BOOT, false)
        }

        /**
         * Syncs the auto-start-on-boot value to device-protected storage.
         * Call this whenever the user saves settings.
         */
        fun syncAutoStartOnBootToDeviceStorage(context: Context, enabled: Boolean) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                val deviceContext = context.createDeviceProtectedStorageContext()
                deviceContext.getSharedPreferences(DEVICE_PREFS_NAME, Context.MODE_PRIVATE)
                    .edit()
                    .putBoolean(KEY_AUTO_START_ON_BOOT, enabled)
                    .apply()
            }
        }

        private const val KEY_BOOT_LOOP_STRIKES = "boot-loop-strikes"
        private const val KEY_WIRELESS_PAUSED_BY_BOOT_LOOP = "wireless-paused-by-boot-loop"

        /**
         * The device-protected store, which is readable at LOCKED_BOOT_COMPLETED — before the user
         * has unlocked, and so before ordinary preferences exist. The boot-loop counters have to
         * live here for the same reason the auto-start flags do: they are read and written by
         * [com.andrerinas.openheadunit.app.BootCompleteReceiver] on a device that has just booted.
         */
        private fun bootPrefs(context: Context) =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                context.createDeviceProtectedStorageContext()
                    .getSharedPreferences(DEVICE_PREFS_NAME, Context.MODE_PRIVATE)
            } else {
                context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            }

        /** Consecutive boot-started runs that did not last. See `aap/BootLoopPolicy`. */
        fun getBootLoopStrikes(context: Context): Int = try {
            bootPrefs(context).getInt(KEY_BOOT_LOOP_STRIKES, 0)
        } catch (e: Exception) {
            AppLog.d("Settings: Could not read the boot-loop strike count: ${e.message}")
            0
        }

        fun setBootLoopStrikes(context: Context, strikes: Int) {
            try {
                bootPrefs(context).edit().putInt(KEY_BOOT_LOOP_STRIKES, strikes).apply()
            } catch (e: Exception) {
                AppLog.d("Settings: Could not store the boot-loop strike count: ${e.message}")
            }
        }

        /**
         * Whether wireless bring-up is currently paused because it looked like it was crashing the
         * device. Sticky on purpose: cleared when the user opens the app, not by surviving a run,
         * so the cycle ends outright instead of resuming every few boots.
         */
        fun isWirelessPausedByBootLoop(context: Context): Boolean = try {
            bootPrefs(context).getBoolean(KEY_WIRELESS_PAUSED_BY_BOOT_LOOP, false)
        } catch (e: Exception) {
            AppLog.d("Settings: Could not read the boot-loop pause flag: ${e.message}")
            false
        }

        fun setWirelessPausedByBootLoop(context: Context, paused: Boolean) {
            try {
                bootPrefs(context).edit()
                    .putBoolean(KEY_WIRELESS_PAUSED_BY_BOOT_LOOP, paused)
                    .apply()
            } catch (e: Exception) {
                AppLog.d("Settings: Could not store the boot-loop pause flag: ${e.message}")
            }
        }

        /** Both counters back to their defaults, for when the user is present and can act. */
        fun clearBootLoopState(context: Context) {
            if (getBootLoopStrikes(context) == 0 && !isWirelessPausedByBootLoop(context)) return
            AppLog.i("Settings: Clearing the boot-loop guard — the app was opened by hand.")
            setBootLoopStrikes(context, 0)
            setWirelessPausedByBootLoop(context, false)
        }

        private const val KEY_AUTO_START_ON_SCREEN_ON = "auto-start-on-screen-on"

        /**
         * Reads auto-start-on-screen-on from device-protected storage (API 24+),
         * falling back to regular prefs on older devices.
         * Safe to call during locked boot when credential storage is unavailable.
         */
        fun isAutoStartOnScreenOnEnabled(context: Context): Boolean {
            val prefs = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                val deviceContext = context.createDeviceProtectedStorageContext()
                deviceContext.getSharedPreferences(DEVICE_PREFS_NAME, Context.MODE_PRIVATE)
            } else {
                context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            }
            return prefs.getBoolean(KEY_AUTO_START_ON_SCREEN_ON, false)
        }

        fun syncAutoStartOnScreenOnToDeviceStorage(context: Context, enabled: Boolean) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                val deviceContext = context.createDeviceProtectedStorageContext()
                deviceContext.getSharedPreferences(DEVICE_PREFS_NAME, Context.MODE_PRIVATE)
                    .edit()
                    .putBoolean(KEY_AUTO_START_ON_SCREEN_ON, enabled)
                    .apply()
            }
        }

        private const val KEY_AUTO_START_ON_USB = "auto-start-on-usb"
        const val KEY_SCREEN_ORIENTATION = "screen-orientation"

        /** 首页强制方向（0 跟随系统 / 1 横屏 / 2 竖屏），见 [homeOrientation]。 */
        const val KEY_HOME_ORIENTATION = "home-orientation"

        /** 投屏页方向（0 跟随启动页 / 1 横向 / 2 竖向），见 [projectionOrientation]。 */
        const val KEY_PROJECTION_ORIENTATION = "projection-orientation"
        private const val KEY_LISTEN_FOR_USB_DEVICES = "listen-for-usb-devices"
        private const val KEY_AUTO_START_BT_MAC = "auto-start-bt-mac"
        private const val KEY_AUTO_START_BT_MACS = "auto-start-bt-macs"

        /**
         * Reads auto-start-on-usb from device-protected storage (API 24+),
         * falling back to regular prefs on older devices.
         * Safe to call during locked boot when credential storage is unavailable.
         */
        fun isAutoStartOnUsbEnabled(context: Context): Boolean {
            val prefs = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                val deviceContext = context.createDeviceProtectedStorageContext()
                deviceContext.getSharedPreferences(DEVICE_PREFS_NAME, Context.MODE_PRIVATE)
            } else {
                context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            }
            return prefs.getBoolean(KEY_AUTO_START_ON_USB, false)
        }

        fun syncAutoStartOnUsbToDeviceStorage(context: Context, enabled: Boolean) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                val deviceContext = context.createDeviceProtectedStorageContext()
                deviceContext.getSharedPreferences(DEVICE_PREFS_NAME, Context.MODE_PRIVATE)
                    .edit()
                    .putBoolean(KEY_AUTO_START_ON_USB, enabled)
                    .apply()
            }
        }

        private const val KEY_AUTO_START_ON_WIFI = "auto-start-on-wifi"
        private const val KEY_AUTO_START_WIFI_SSID = "auto-start-wifi-ssid"

        fun isAutoStartOnWifiEnabled(context: Context): Boolean {
            val prefs = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                val deviceContext = context.createDeviceProtectedStorageContext()
                deviceContext.getSharedPreferences(DEVICE_PREFS_NAME, Context.MODE_PRIVATE)
            } else {
                context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            }
            return prefs.getBoolean(KEY_AUTO_START_ON_WIFI, false)
        }

        fun syncAutoStartOnWifiToDeviceStorage(context: Context, enabled: Boolean) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                val deviceContext = context.createDeviceProtectedStorageContext()
                deviceContext.getSharedPreferences(DEVICE_PREFS_NAME, Context.MODE_PRIVATE)
                    .edit()
                    .putBoolean(KEY_AUTO_START_ON_WIFI, enabled)
                    .apply()
            }
        }

        fun getAutoStartWifiSsid(context: Context): String {
            val prefs = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                val deviceContext = context.createDeviceProtectedStorageContext()
                deviceContext.getSharedPreferences(DEVICE_PREFS_NAME, Context.MODE_PRIVATE)
            } else {
                context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            }
            return prefs.getString(KEY_AUTO_START_WIFI_SSID, "") ?: ""
        }

        fun syncAutoStartWifiSsidToDeviceStorage(context: Context, ssid: String) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                val deviceContext = context.createDeviceProtectedStorageContext()
                deviceContext.getSharedPreferences(DEVICE_PREFS_NAME, Context.MODE_PRIVATE)
                    .edit()
                    .putString(KEY_AUTO_START_WIFI_SSID, ssid)
                    .apply()
            }
        }

        fun isListenForUsbDevicesEnabled(context: Context): Boolean {
            val prefs = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                val deviceContext = context.createDeviceProtectedStorageContext()
                deviceContext.getSharedPreferences(DEVICE_PREFS_NAME, Context.MODE_PRIVATE)
            } else {
                context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            }
            return prefs.getBoolean(KEY_LISTEN_FOR_USB_DEVICES, true) // Default is TRUE
        }

        fun syncListenForUsbDevicesToDeviceStorage(context: Context, enabled: Boolean) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                val deviceContext = context.createDeviceProtectedStorageContext()
                deviceContext.getSharedPreferences(DEVICE_PREFS_NAME, Context.MODE_PRIVATE)
                    .edit()
                    .putBoolean(KEY_LISTEN_FOR_USB_DEVICES, enabled)
                    .apply()
            }
        }


        fun setUsbAttachedActivityEnabled(context: Context, enabled: Boolean) {
            // UsbAttachedActivity（AA USB 自启）已随 AA 栈移除；此函数曾为空壳。
            // 2026-12-17 接上真正的插线拉起总开关：清单里 USB 过滤器别名 UsbAttachAlias 的
            // 启停（0.7.17 起默认启用，插 U 盘/SD 卡也会拉起应用，用户此前没有任何 UI 入口关掉）。
            // 状态由 PackageManager 持久化（重启记忆、卸载才清除），与「监听 USB 设备」开关联动；
            // 停用组件不会清掉系统里已勾的「默认使用」，再打开即恢复零弹窗。
            // 单一事实源在 UsbAutoConnect（组件名构造与日志都在那边），这里只是转发。
            com.qplay.hicar.UsbAutoConnect.setEnabled(context, enabled)
        }

        /**
         * Reads the Bluetooth auto-start MAC from device-protected storage (API 24+),
         * falling back to regular prefs on older devices.
         */
        fun getAutoStartBtMac(context: Context): String {
            val macs = getAutoStartBtMacs(context)
            if (macs.isNotEmpty()) {
                return macs.first()
            }
            val prefs = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                val deviceContext = context.createDeviceProtectedStorageContext()
                deviceContext.getSharedPreferences(DEVICE_PREFS_NAME, Context.MODE_PRIVATE)
            } else {
                context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            }
            return prefs.getString(KEY_AUTO_START_BT_MAC, "") ?: ""
        }

        fun syncAutoStartBtMacToDeviceStorage(context: Context, mac: String) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                val deviceContext = context.createDeviceProtectedStorageContext()
                deviceContext.getSharedPreferences(DEVICE_PREFS_NAME, Context.MODE_PRIVATE)
                    .edit()
                    .putString(KEY_AUTO_START_BT_MAC, mac)
                    .apply()
            }
        }

        fun getAutoStartBtMacs(context: Context): Set<String> {
            val prefs = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                val deviceContext = context.createDeviceProtectedStorageContext()
                deviceContext.getSharedPreferences(DEVICE_PREFS_NAME, Context.MODE_PRIVATE)
            } else {
                context.getSharedPreferences("settings", Context.MODE_PRIVATE)
            }
            var macs = prefs.getStringSet(KEY_AUTO_START_BT_MACS, null)
            if (macs == null) {
                val legacyMac = prefs.getString(KEY_AUTO_START_BT_MAC, "") ?: ""
                macs = if (legacyMac.isNotEmpty()) setOf(legacyMac) else emptySet()
            }
            return macs
        }

        fun syncAutoStartBtMacsToDeviceStorage(context: Context, macs: Set<String>) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                val deviceContext = context.createDeviceProtectedStorageContext()
                deviceContext.getSharedPreferences(DEVICE_PREFS_NAME, Context.MODE_PRIVATE)
                    .edit()
                    .putStringSet(KEY_AUTO_START_BT_MACS, macs)
                    .apply()
            }
        }

        val MicSampleRates = listOf(8000, 16000, 24000, 32000, 44100, 48000) // Changed to List

        fun getNextMicSampleRate(currentRate: Int): Int {
            val currentIndex = MicSampleRates.indexOf(currentRate)
            return if (currentIndex != -1 && currentIndex < MicSampleRates.size - 1) {
                MicSampleRates[currentIndex + 1]
            } else {
                MicSampleRates.first() // Loop back to first if at end or not found
            }
        }

        // NightMode is now an enum, so we can iterate its values directly
    }

    enum class ViewMode(val value: Int) {
        SURFACE(0),
        TEXTURE(1),
        GLES(2);

        companion object {
            private val map = values().associateBy(ViewMode::value)
            fun fromInt(value: Int) = map[value]
        }
    }

    /** Which area of the cluster display the mirror may occupy; see `ClusterDisplayPolicy`. */
    enum class ClusterViewportMode(val value: Int) {
        AUTO(0),
        MAP_BAND(1),
        SIDE_CARD(2),
        FULL_BLEED(3);

        companion object {
            private val map = values().associateBy(ClusterViewportMode::value)
            fun fromInt(value: Int) = map[value]
        }
    }

    /**
     * When the cluster mirror may be on. The three tiers nest, so `NAV_ONLY` is the strictest and
     * `ALWAYS` imposes no condition at all; see `ClusterTriggerPolicy`.
     */
    enum class ClusterTrigger(val value: Int) {
        ALWAYS(0),
        CRUISE_AND_NAV(1),
        NAV_ONLY(2);

        companion object {
            private val map = values().associateBy(ClusterTrigger::value)
            fun fromInt(value: Int) = map[value]
        }
    }

    /**
     * 屏幕方向设置。**只作用于互联投屏的画布上报序**（见
     * [com.qplay.app.ScreenSizePolicy]），不转 App 自身界面 ——  App 方向跟随系统，
     * 因此这里不再需要 ActivityInfo 方向常量。
     *
     * <p>六档全部保留：AUTO / *_REVERSE 是历史设置值（备份导入 / 旧版残留）的落点，
     * [fromInt] 要靠它们解析；投屏语义上经 [normalizeForUi] 塌缩成三档。
     */
    enum class ScreenOrientation(val value: Int) {
        SYSTEM(0),
        AUTO(1),
        LANDSCAPE(2),
        LANDSCAPE_REVERSE(3),
        PORTRAIT(4),
        PORTRAIT_REVERSE(5);

        /**
         * 归一到 UI 三档：跟随系统 / 横屏 / 竖屏。
         *
         * <p>方向设置**只作用于互联投屏的画布上报序**，不转 App 自身界面，因此
         * AUTO（感应器）与 SYSTEM 同为「透传当前窗口」、REVERSE 与正向同为横/竖序，
         * 六档在投屏语义上塌缩成三档。历史设置值（备份导入/旧版残留）经此归一后显示与
         * 协商行为都与手动选三档一致。
         */
        fun normalizeForUi(): ScreenOrientation = when (this) {
            SYSTEM, AUTO -> SYSTEM
            LANDSCAPE, LANDSCAPE_REVERSE -> LANDSCAPE
            PORTRAIT, PORTRAIT_REVERSE -> PORTRAIT
        }

        companion object {
            private val map = values().associateBy(ScreenOrientation::value)
            fun fromInt(value: Int) = map[value]

            /** 方向设置对话框暴露的三档，顺序即显示顺序。 */
            val UI_CHOICES = listOf(SYSTEM, LANDSCAPE, PORTRAIT)
        }
    }

    enum class FullscreenMode(val value: Int) {
        NONE(0),
        IMMERSIVE(1),
        STATUS_ONLY(2),
        IMMERSIVE_WITH_NOTCH(3);

        companion object {
            private val map = values().associateBy(FullscreenMode::value)
            fun fromInt(value: Int) = map[value]
        }
    }

    enum class AppTheme(val value: Int) {
        AUTOMATIC(0),
        CLEAR(1),
        DARK(2),
        EXTREME_DARK(3),
        AUTO_SUNRISE(4),
        MANUAL_TIME(5),
        LIGHT_SENSOR(6),
        SCREEN_BRIGHTNESS(7),
        CAR_SIGNAL(8),
        LOCATION(9);

        companion object {
            private val map = values().associateBy(AppTheme::value)
            fun fromInt(value: Int) = map[value] ?: AUTOMATIC
        }
    }

    var monochromeIcons: Boolean
        get() = prefs.getBoolean("monochrome-icons", false)
        set(value) { prefs.edit().putBoolean("monochrome-icons", value).apply() }

    var useExtremeDarkMode: Boolean
        get() = prefs.getBoolean("use-extreme-dark-mode", false)
        set(value) { prefs.edit().putBoolean("use-extreme-dark-mode", value).apply() }

    var useGradientBackground: Boolean
        get() = prefs.getBoolean("use-gradient-background", false)
        set(value) { prefs.edit().putBoolean("use-gradient-background", value).apply() }

    var aaMonochromeEnabled: Boolean
        get() = prefs.getBoolean("aa-monochrome-enabled", false)
        set(value) { prefs.edit().putBoolean("aa-monochrome-enabled", value).apply() }

    var aaDesaturationLevel: Int
        get() = prefs.getInt("aa-desaturation-level", 100)
        set(value) { prefs.edit().putInt("aa-desaturation-level", value).apply() }

    var appTheme: AppTheme
        get() {
            val value = prefs.getInt("app-theme", 0)
            return AppTheme.fromInt(value) ?: AppTheme.AUTOMATIC
        }
        set(theme) {
            prefs.edit().putInt("app-theme", theme.value).apply()
        }

    var enableRotary: Boolean
        get() = prefs.getBoolean("enable-rotary", false)
        set(value) { prefs.edit().putBoolean("enable-rotary", value).apply() }

    var killOnDisconnect: Boolean
        get() = prefs.getBoolean("kill-on-disconnect", false)
        set(value) { prefs.edit().putBoolean("kill-on-disconnect", value).apply() }

    // 「自动开启热点」（auto-enable-hotspot）已随开关一起移除（2026-10-30）：该功能从未实现，
    // 且热点开关的所有权交还用户 —— 见 ConnectionSetupFragment 里的说明。

    var waitForWifiBeforeWifiDirect: Boolean
        get() = prefs.getBoolean("wait-for-wifi-before-wifi-direct", false)
        set(value) { prefs.edit().putBoolean("wait-for-wifi-before-wifi-direct", value).apply() }

    var waitForWifiTimeout: Int
        get() = prefs.getInt("wait-for-wifi-timeout", 10)
        set(value) { prefs.edit().putInt("wait-for-wifi-timeout", value).apply() }

    // 0 = Common Wifi (NSD), 1 = Wifi Direct P2P, 2 = Nearby Devices, 3 = Phone Hotspot (Host), 4 = Headunit Hotspot (Passive)
    var helperConnectionStrategy: Int
        get() = prefs.getInt("helper-connection-strategy", 2) // Default to Nearby Devices (2)
        set(value) = prefs.edit().putInt("helper-connection-strategy", value).apply()

    var lastNearbyDeviceName: String
        get() = prefs.getString("last-nearby-device-name", "")!!
        set(value) = prefs.edit().putString("last-nearby-device-name", value).apply()

    var bluetoothManagerServiceName: String
        get() = prefs.getString("bluetooth-manager-service-name", "bluetooth_manager")!!
        set(value) = prefs.edit().putString("bluetooth-manager-service-name", value).apply()

    // Which network the Native AA mode (wifiConnectionMode 3) puts the phone on.
    // 0 = WiFi Direct, 1 = car hotspot. Legacy local-hotspot value 2 migrates to 1.
    //
    // Deliberately not folded into helperConnectionStrategy: that setting belongs to mode 2 and
    // means something different in every one of its five values. A wireless mode that reuses
    // another mode's selector is how the two call sites of the old usesWifiDirect() drifted apart.
    var nativeApTransport: Int
        get() {
            // 2026-11-29 用户决策：默认 Wi-Fi 直连（0），车载热点降为备选。
            val stored = prefs.getInt("native-ap-transport", 0)
            return if (stored == 2) {
                prefs.edit().putInt("native-ap-transport", 1).apply()
                1
            } else stored
        }
        set(value) = prefs.edit().putInt("native-ap-transport", if (value == 2) 1 else value).apply()

    /**
     * 用户在主页/连接设置页选的「连接方式」偏好是否为 **USB 有线**（iCAR03，2026-11-17；
     * 2026-11-26 起不再只是展示）。
     *
     * <p>0.2.9 起这个键是**通道门禁的事实源**：`IccoaManager` 在每一条广播出口
     * （init 首次广播 / reAdvertise / 看门狗 / 兜底广播）都读它，true 时车机全程静默、
     * 只保留 USB 检测 —— 否则重启后广播恢复，小米 CarWith 又会把无线会话连回来。
     * 默认 false = 无线。
     */
    var usbLinkPreferred: Boolean
        get() = prefs.getBoolean("usb-link-preferred", false)
        set(value) = prefs.edit().putBoolean("usb-link-preferred", value).apply()

    /**
     * CarLife 通道：true = USB 有线（AOA），false = 无线（CarLife+ 同一局域网）。
     *
     * <p>刻意与 [usbLinkPreferred] 分开存储：CarLink 的无线建立在 ICCOA 的 BLE / WLAN 直连 /
     * 车机热点上，CarLife+ 的无线则要求手机与车机在同一网段（手机开热点车机连，或反过来），
     * 两套网络前提不同，共用一个开关会把「CarLink 选了有线」误当成「CarLife 也要有线」。
     * 默认 true 保留 0.8.5 的 USB 有线行为，老用户升级后不会被静默切到无线。
     *
     * TS7 定制（r4，2026-12-21）：默认改为 false（无线）。这台车机的 ICCOA/CarLink 走不通
     * ——SDK 只允许「车机开热点/车机当 P2P GO」，手机端不肯 JOIN，每次都死在 10003；
     * 而 CarLife 无线的拓扑正好是「车机当 STA 连手机热点」，不需要任何建组。
     * 所以本机的默认通道改成 CarLife 无线，启动页一进来就是可用的那一档。
     */
    var carlifeWired: Boolean
        get() = prefs.getBoolean("carlife-wired", false)
        set(value) = prefs.edit().putBoolean("carlife-wired", value).apply()

    // Whether the Native AA handshake opens with a WifiVersionRequest (Type 4), as real head units
    // and the OEM ZLink app do, instead of going straight to WifiStartRequest.
    //
    // Off by default, deliberately: this is the only change on this route that alters what a unit
    // with a working setup puts on the wire, and the version it announces is a guess — no capture
    // of a real head unit's Type 4 has been decoded. A phone under test answered that guess with
    // status=-8 and completed the handshake anyway, so the exchange is survivable on at least one
    // Gearhead, but "survivable on one" is not a default. Left as an opt-in until a reporter whose
    // unit broke on Android Auto 17.4 confirms it helps, since fixing that is the only reason to
    // send it at all.
    var nativeWifiVersionExchange: Boolean
        get() = prefs.getBoolean("native-wifi-version-exchange", false)
        set(value) = prefs.edit().putBoolean("native-wifi-version-exchange", value).apply()

    // Manual fallback for dual-radio head units whose second radio isn't discoverable via
    // ServiceManager.listServices() at all. Empty = disabled (rely on automatic discovery only).
    var manualSecondaryBluetoothServiceName: String
        get() = prefs.getString("manual-secondary-bt-service-name", "")!!
        set(value) = prefs.edit().putString("manual-secondary-bt-service-name", value).apply()

    // Which interface hosts the head unit's access point. Empty = work it out from the interface
    // list. Worth having because every other implementation of this protocol either creates the AP
    // itself or is told the name: aa-proxy-rs has an `iface` setting, the Pi dongles pin wlan0 in
    // hostapd.conf, and ZLink carries an ap_NIC_name field. We are the only one reading an AP we
    // did not create, so we are the only one that has to guess.
    var hotspotInterface: String
        get() = prefs.getString("hotspot-interface", "")!!
        set(value) = prefs.edit().putString("hotspot-interface", value).apply()

    // Manual override for the head unit's own access point, used first by
    // SoftApCredentialsProvider when nativeApTransport == 1. Empty = read the system's hotspot
    // configuration instead. Worth having because getSoftApConfiguration() is reflection over a
    // non-public API and can simply refuse on a locked-down API 30+ device.
    var hotspotSsid: String
        get() = prefs.getString("hotspot-ssid", "")!!
        set(value) = prefs.edit().putString("hotspot-ssid", value).apply()

    var hotspotPassword: String
        get() = prefs.getString("hotspot-password", "")!!
        set(value) = prefs.edit().putString("hotspot-password", value).apply()

    // Set once this device has failed to bring its own access point back up after the app took it
    // down, which is the only way to find out that it cannot — no API answers the question in
    // advance. From then on a user exit leaves the hotspot alone; see UserExitHotspotPolicy.
    // Persisted rather than kept in memory because the answer is a property of the hardware and does
    // not change between runs, and the price of re-learning it is somebody's hotspot each time.
    var hotspotTeardownProvenUnsafe: Boolean
        get() = prefs.getBoolean("hotspot-teardown-proven-unsafe", false)
        set(value) = prefs.edit().putBoolean("hotspot-teardown-proven-unsafe", value).apply()

    var useLibusb: Boolean
        get() = prefs.getBoolean("use-libusb", false)
        set(value) = prefs.edit().putBoolean("use-libusb", value).apply()

    /** 半透明悬浮球：单击回 QPlay 首页，双击回桌面，长按回最近投屏。需要「显示在其他应用上层」权限。 */
    var floatingBallEnabled: Boolean
        get() = prefs.getBoolean("floating-ball-enabled", false)
        set(value) = prefs.edit().putBoolean("floating-ball-enabled", value).apply()

    /**
     * 投屏页下滑/返回键直达系统桌面，默认开。
     * 关掉则回到旧行为：先回 QPlay 主页再回桌面。
     */
    var projectionSwipeToDesktop: Boolean
        get() = prefs.getBoolean("projection-swipe-to-desktop", true)
        set(value) = prefs.edit().putBoolean("projection-swipe-to-desktop", value).apply()

}
