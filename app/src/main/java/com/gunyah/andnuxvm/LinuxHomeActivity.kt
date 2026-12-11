package com.gunyah.andnuxvm

import android.app.AlertDialog
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.TextUtils
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.animation.AlphaAnimation
import android.view.animation.Animation
import android.view.animation.AnimationSet
import android.view.animation.DecelerateInterpolator
import android.view.animation.ScaleAnimation
import android.animation.ValueAnimator
import android.widget.Button
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.gunyah.andnuxvm.core.NiceToast
import androidx.core.content.res.ResourcesCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import com.gunyah.andnuxvm.core.GunyahManager
import com.gunyah.andnuxvm.core.ToolchainService
import com.gunyah.andnuxvm.core.LinuxDistros
import com.gunyah.andnuxvm.core.LinuxIsoDownloadService
import com.gunyah.andnuxvm.core.IsoDownloadService
import com.gunyah.andnuxvm.core.AppUpdater
import com.gunyah.andnuxvm.core.UpdateService
import java.io.File

/**
 * AndnuxVM 主界面 v2 —— 终端风环形仪表盘。
 * 顶栏 + 四步指示器 + 环形进度 + 当前镜像卡(集成选版入口) + 状态驱动主按钮 + 快捷操作。
 * 复用 GunyahLauncher 已真机验证的全部底座：crosvm Gunyah 启动链、原生显示、
 * BootActivity 启动控制台、qemu-img 建盘、root 输入桥接。本页只负责流程编排与 UI。
 */
class LinuxHomeActivity : BaseActivity() {

    private val ui = Handler(Looper.getMainLooper())
    private val sp by lazy { getSharedPreferences("andnuxvm_vm", Context.MODE_PRIVATE) }

    // v3.0.80：iOS 观感字体 Inter（数字/拉丁近似 SF Pro，中文自动回退系统字体）
    private val FONT_REG: Typeface by lazy { ResourcesCompat.getFont(this, R.font.inter_regular) ?: Typeface.DEFAULT }
    private val FONT_MED: Typeface by lazy { ResourcesCompat.getFont(this, R.font.inter_medium) ?: Typeface.DEFAULT_BOLD }
    private val FONT_BOLD: Typeface by lazy { ResourcesCompat.getFont(this, R.font.inter_bold) ?: Typeface.DEFAULT_BOLD }

    private lateinit var root: LinearLayout
    private var pageRoot: FrameLayout? = null          // v3.1.03：最外层容器，设置页作为覆盖层叠上去
    private var envOverlay: View? = null                // v3.1.03：全屏设置覆盖层（替代 Dialog）
    private lateinit var stepsRow: LinearLayout
    private lateinit var ring: RingView
    private lateinit var ringIcon: TextView
    private lateinit var ringPct: TextView
    private lateinit var ringState: TextView
    private lateinit var ringSub: TextView
    private var btnFix: TextView? = null   // v3.0.61：openKylin 独立「修复」按钮（使用说明同行靠右）
    private lateinit var metaCard: LinearLayout
    private lateinit var metaName: TextView
    private lateinit var metaPick: TextView
    private lateinit var primaryBtn: Button
    private lateinit var metaHint: TextView
    private lateinit var hintCard: LinearLayout
    private var linuxGpuBtn: TextView? = null       // v3.0.87：Linux 当前镜像卡 GPU 按钮
    private var winGpuBtn: TextView? = null         // v3.0.87：Windows 启动模式卡 GPU 按钮
    private lateinit var quickRow: LinearLayout   // 从盘启动/停止 快捷行（RUNNING 态隐藏，避免与主按钮「停止虚拟机」重复）

    // ---- v3.0.68：底部固定 tab（Linux / Windows）----
    private enum class HomeTab { LINUX, WINDOWS }
    private var homeTab = HomeTab.LINUX
    private lateinit var tabLinux: TextView
    private lateinit var tabWindows: TextView
    private lateinit var linuxContainer: FrameLayout   // 包住原 ScrollView，Linux 页
    private lateinit var winContainer: FrameLayout     // Windows 页容器

    // ---- Windows 页控件 ----
    private lateinit var winStepsRow: LinearLayout
    private lateinit var winRing: RingView
    private lateinit var winRingIcon: TextView
    private lateinit var winRingPct: TextView
    private lateinit var winRingState: TextView
    private lateinit var winRingSub: TextView
    private lateinit var winPeName: TextView        // PE 启动盘名
    private lateinit var winIsoName: TextView       // 光盘 ISO 名
    private lateinit var winSysName: TextView       // 系统盘名
    private lateinit var winBootPe: TextView        // 启动目标：PE（v3.0.69 起不再显示，保留成员兼容旧逻辑）
    private lateinit var winBootSys: TextView       // 启动目标：系统盘（同上）
    private var winBootSegs: List<TextView>? = null  // v3.0.82：启动模式三态切换按钮（pe/system/iso）
    private lateinit var winPrimary: Button         // Windows 主按钮
    private lateinit var winQuickRow: LinearLayout  // Windows 快捷行
    private var winIsoDownloading = false
    private var winIsoPct = 0                    // Win11 ISO 下载百分比（v3.0.71：真实进度条）
    private var winIsoPhase = ""                 // v3.0.75：signing/downloading/publishing——区分签发/下载/保存阶段
    private var winListingSkus = false           // 正在获取 Win 版本列表：四段跑马灯
    private var winMarqueeIdx = 0
    private val winMarqueeRunnable = object : Runnable {
        override fun run() {
            if (!winListingSkus || !::winStepsRow.isInitialized) return
            winMarqueeIdx = (winMarqueeIdx + 1) % 4
            paintWinStepsMarquee()
            ui.postDelayed(this, 180)
        }
    }
    private var winSpinRunnable: Runnable? = null   // v3.0.71：获取列表期间圈圈旋转
    private var winVmRunning = false   // Windows VM 运行态缓存（异步检测，避免 UI 线程阻塞）

    private var dlReceiver: BroadcastReceiver? = null
    private var winIsoReceiver: BroadcastReceiver? = null
    private var tcReceiver: BroadcastReceiver? = null
    private lateinit var toolStatus: TextView
    private var distroDialog: AlertDialog? = null

    // 状态：idle / toolchain_dl / need_reboot / unsupported / downloading / ready / starting / running / dl_failed
    // POOL_SETUP：模块已装但大页池容量未达目标（如 5G），圈内引导「设置 + 重启」
    private enum class Phase { IDLE, TOOLCHAIN_DL, NEED_REBOOT, POOL_SETUP, UNSUPPORTED, DOWNLOADING, READY, STARTING, RUNNING, DL_FAILED }
    private var phase = Phase.IDLE
    private var current: LinuxDistros.Distro? = null
    private var deviceSupported = true   // 是否高通/Gunyah 设备（冷启动检测）
    private var lastToolPhase = Phase.IDLE // 工具链下载前的界面状态，下载完恢复
    // 下载失败态：记录失败原因与类型，供「点圈圈重试」使用（toolchain / iso）
    private var failMsg = ""
    private var failKind = ""
    private var failDistro: LinuxDistros.Distro? = null

    // 启动轮询：主界面内等待 UEFI，不再进控制台
    private var bootPolling = false
    private var bootStartAt = 0L
    // VM 运行状态检测代次：划后台/切页面会触发多个异步检测，只接受最新一次结果，
    // 避免旧结果迟到回写导致「停止虚拟机 / 启动安装」按钮来回闪跳。
    private var vmCheckSeq = 0
    // v3.0.16：状态切换防抖 + 淡入淡出，避免「停止虚拟机/启动安装」秒闪
    private var phaseSwitchRunnable: Runnable? = null
    // v3.0.67：openKylin 修复期间圈圈旋转动画的 Runnable
    private var fixSpinRunnable: Runnable? = null

    companion object {
        private const val K_ISO = "iso_path"
        private const val K_DISTRO = "iso_distro"
        private const val K_TARGET = "target_disk"
        private const val K_BOOTED = "booted_disk"
        private const val K_NEED_REBOOT = "need_reboot_after_module"  // 首次下载内核模块后待重启
        // v3.0.61：openKylin i8042 修复状态——按「修复目标路径」分别记，换系统/换盘自动重显
        private const val K_OK_FIXED_ISO = "ok_fixed_iso_path"        // 已修复的 ISO 路径
        private const val K_OK_FIXED_DISK = "ok_fixed_disk_path"      // 已修复的系统盘路径
        private const val K_OK_TIP_SHOWN = "ok_tip_shown_distro"      // v3.0.64：已提示过的 openKylin 选择标记（避免重复弹）
        private const val REQ_LOCAL_ISO = 7301   // 内嵌文件管理选择本地 ISO
        private const val CARD_GAP_DP = 12f      // 统一卡片间距：所有卡片之间一致，避免忽大忽小
        private const val WIN_GAP_DP = 8f        // v3.0.93：Windows 页紧凑间距（内容多，压高度让一屏放下）

        // ---- v3.0.68：Windows 页（WinPE 启动盘 / 光盘 ISO / 系统盘），独立 SP 键 ----
        private const val WSP_NAME = "andnuxvm_win"        // Windows 页专用 SharedPreferences，与 Linux 页隔离
        private const val W_PE = "win_pe_path"              // PE 启动盘（磁盘镜像）
        private const val W_ISO = "win_iso_path"            // 安装光盘 ISO
        private const val W_SYS = "win_sys_path"            // 系统盘 C 盘（成品/空白盘）
        private const val W_BOOT = "win_boot_target"        // 启动目标："pe" / "system" / "iso"
        private const val REQ_W_PE = 7310                   // 选择 PE 启动盘
        private const val REQ_W_ISO = 7311                  // 选择安装光盘 ISO
        private const val REQ_W_SYS = 7312                  // 选择系统盘
        // v3.0.86：vmpkg 备份/恢复镜像——Linux + Windows 共用
        private const val REQ_BK_PICK = 7320                 // 选择要备份的成品盘（qcow2/raw）
        private const val REQ_RESTORE_PICK = 7321            // 选择要恢复的 vmpkg 备份包
        // v3.0.87：显示模式（GPU）——Linux/Windows 各自独立
        private const val K_DISPLAY_MODE = "display_mode"    // Linux：simplefb(稳定) / iosdrm(GPU 3D·DRM)
        private const val W_DISPLAY_MODE = "win_display_mode"// Windows：simplefb / iosdrm
    }

    // v3.0.86：备份/恢复目标模式（linux / win），决定恢复到哪个 SP 的盘字段
    private var backupTarget = "linux"

    /** Windows 页专用 SP，与 Linux 页的 andnuxvm_vm 隔离，避免互相污染。 */
    private val wsp by lazy { getSharedPreferences(WSP_NAME, Context.MODE_PRIVATE) }

    // ---------------- 主题色：跟随宿主机系统深色/浅色 ----------------
    private val nightMode: Boolean
        get() = (resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK) ==
                android.content.res.Configuration.UI_MODE_NIGHT_YES
    private fun theme(light: String, dark: String): Int = Color.parseColor(if (nightMode) dark else light)

    // ================= v3.0.80 iOS27 干净卡片风 =================
    // 纯色清爽浅底 + 近实白卡片 + 近黑字体；点缀只用玫红橙，不再铺满光斑
    private val C_BG get() = theme("#F4F4F8", "#1C1C1E")          // 页面背景：iOS 系统灰 / 深灰
    private val C_PANEL get() = theme("#FFFFFF", "#2C2C2E")       // 卡片/弹框底：纯白 / 深灰
    private val C_LINE get() = theme("#E8E8ED", "#3A3A3C")        // 卡片细描边
    private val C_TXT get() = theme("#1C1C1E", "#F2F2F7")         // 主文字：近黑 / 白
    private val C_SUB get() = theme("#8E8E93", "#98989D")         // 次文字：iOS 灰
    private val C_CY get() = theme("#0FB89A", "#3FE0C8")          // 青绿点缀
    private val C_IN get() = theme("#7CC63C", "#A8E85C")          // 黄绿点缀
    private val C_DANGER get() = theme("#E11D48", "#FF6B8A")      // 危险红
    private val C_FAINT get() = theme("#A6B2C0", "#6F7E93")       // 页脚淡字
    private val C_TAG_BG get() = theme("#FFF0E6", "#3A2420")      // 标签底（暖橙）
    private val C_TAG_LINE get() = theme("#FFD6B8", "#6E4030")    // 标签描边（暖橙）
    private val C_BTN_TXT get() = theme("#1C1C1E", "#F2F2F7")     // 主按钮文字：近黑 / 白
    private val C_OK get() = theme("#18A06B", "#3FD192")          // 成功绿
    private val C_TRACK get() = theme("#EDEDF1", "#3A3A3C")       // 环形/步骤轨道：浅灰
    private val C_DIVIDER get() = theme("#E8E8ED", "#3A3A3C")     // 列表分隔线
    private val C_DANGER_BG get() = theme("#FDECEF", "#3A2028")   // 危险按钮底
    private val C_DANGER_LINE get() = theme("#F5C2CB", "#6E3340") // 危险按钮描边

    // ---- 卡片材质：近实白（低模糊）+ 淡描边 + 柔和落影（iOS27 干净卡片）----
    private val GLASS_FILL get() = if (nightMode) Color.argb(255, 44, 44, 46) else Color.argb(255, 255, 255, 255)
    private val GLASS_FILL_SOFT get() = if (nightMode) Color.argb(255, 40, 40, 42) else Color.argb(250, 250, 250, 252)
    private val GLASS_EDGE_TOP get() = if (nightMode) Color.argb(120, 90, 90, 96) else Color.argb(210, 232, 232, 237)
    private val GLASS_EDGE_BOT get() = if (nightMode) Color.argb(60, 70, 70, 76) else Color.argb(90, 225, 225, 232)
    private val GLASS_SHEEN get() = if (nightMode) Color.argb(20, 255, 255, 255) else Color.argb(80, 255, 255, 255)
    private val CARD_SHADOW get() = if (nightMode) Color.argb(90, 0, 0, 0) else Color.argb(24, 30, 30, 50)
    // 鲜艳强调色（仅点缀：进度环/选中 tab/状态字）
    private val C_TITLE get() = theme("#1C1C1E", "#F2F2F7")    // 标题：近黑 / 白
    private val C_VIVID1 get() = theme("#FF2D78", "#FF6B9D")   // 玫红
    private val C_VIVID2 get() = theme("#FF7A1A", "#FFA94D")   // 橙
    private val C_VIVID_OK get() = theme("#059669", "#34E5A0")  // 成功绿

    // v3.0.80：四步骤统一玫红→橙同色系（iOS27 克制点缀）——激活段实心渐变，未完成浅灰。
    // 每项 = [渐变起色, 渐变终色]。
    private val STEP_GRADS: Array<IntArray>
        get() = arrayOf(
            intArrayOf(theme("#FF7A1A", "#FFA94D"), theme("#FF8A3D", "#FFB86B")), // ① 选镜像：橙
            intArrayOf(theme("#FF5E8A", "#FF8FB0"), theme("#FF6B9D", "#FFA0BE")), // ② 下载：粉橙
            intArrayOf(theme("#FF2D78", "#FF6B9D"), theme("#F43F7E", "#FF7FA6")), // ③ 安装：玫红
            intArrayOf(theme("#EA2A6B", "#FF5E8A"), theme("#E11D48", "#FF7A9E")), // ④ 启动：深玫红
        )

    // v3.1.03：设置页覆盖层打开时，返回键先关闭覆盖层，不退出主界面
    override fun onBackPressed() {
        if (envOverlay != null) {
            pageRoot?.removeView(envOverlay)
            envOverlay = null
            return
        }
        super.onBackPressed()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        // 必须在 super.onCreate 前设置主题，否则窗口背景/弹框样式来不及应用
        setTheme(if (nightMode) R.style.Theme_App_Night else R.style.Theme_App_Light)
        super.onCreate(savedInstanceState)
        // v3.0.70 全局主题：状态栏/导航栏透明 + 内容延伸到系统栏下方（沉浸式），
        // 让液态玻璃底铺满全屏，杜绝顶部/底部白条。
        WindowCompat.setDecorFitsSystemWindows(window, false)
        window.statusBarColor = Color.TRANSPARENT
        window.navigationBarColor = Color.TRANSPARENT
        androidx.core.view.WindowInsetsControllerCompat(window, window.decorView).apply {
            isAppearanceLightStatusBars = !nightMode
            isAppearanceLightNavigationBars = !nightMode
        }
        root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.TRANSPARENT)   // v3.0.69：透出底层液态光斑
        }
        val linuxScroll = ScrollView(this).apply {
            setBackgroundColor(Color.TRANSPARENT)   // v3.0.69
            addView(root, ViewGroup.LayoutParams(MATCH, ViewGroup.LayoutParams.WRAP_CONTENT))
            isFillViewport = true
        }
        linuxContainer = FrameLayout(this).apply {
            setBackgroundColor(Color.TRANSPARENT)
            addView(linuxScroll, FrameLayout.LayoutParams(MATCH, MATCH))
        }

        // v3.0.68：Windows 页容器（内容由 buildWindowsPage 填充）
        winContainer = FrameLayout(this).apply {
            setBackgroundColor(Color.TRANSPARENT)
            visibility = View.GONE
        }

        // v3.0.70 全局液态玻璃：内容区（Linux/Windows 二选一）+ 底部悬浮 tab。
        // shell 透明，玻璃底铺满整个窗口（含状态栏/导航栏），不再有上下白条。
        val shell = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.TRANSPARENT)
        }
        val contentHolder = FrameLayout(this).apply {
            setBackgroundColor(Color.TRANSPARENT)
            addView(linuxContainer, FrameLayout.LayoutParams(MATCH, MATCH))
            addView(winContainer, FrameLayout.LayoutParams(MATCH, MATCH))
        }
        shell.addView(contentHolder, LinearLayout.LayoutParams(MATCH, 0, 1f))
        shell.addView(buildBottomTab())

        // 最底层玻璃光斑铺满全屏，内容叠其上；内容用系统栏 inset 避让，玻璃仍铺到栏后
        val pr = FrameLayout(this).apply {
            setBackgroundColor(Color.TRANSPARENT)
            addView(GlassBackdrop(this@LinuxHomeActivity, nightMode), FrameLayout.LayoutParams(MATCH, MATCH))
            addView(shell, FrameLayout.LayoutParams(MATCH, MATCH))
        }
        pageRoot = pr
        ViewCompat.setOnApplyWindowInsetsListener(pr) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            shell.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }
        setContentView(pr)

        buildHeader()
        buildSteps()
        buildRing()
        buildMetaCard()
        buildPrimaryButton()
        buildQuickActions()
        buildFoot()

        buildWindowsPage()   // v3.0.68：Windows 页 UI

        restorePhase()
        registerDownloadReceiver()
        registerWinIsoReceiver()   // v3.0.68：Windows 光盘 ISO 下载状态
        switchTab(HomeTab.LINUX)   // 默认 Linux tab
        // 冷启动统一检测：设备是否支持 → 是否待重启 → 工具链是否缺失
        bootCheckDevice()
        // v2.1.1：首次使用自动弹一次使用说明，避免新用户不知道怎么调功能
        if (!sp.getBoolean("help_seen", false)) {
            ui.postDelayed({
                if (!isFinishing && !isDestroyed) {
                    showHelpDialog()
                    sp.edit().putBoolean("help_seen", true).apply()
                }
            }, 600)
        }
        // v3.0.20：每次启动检测 GitHub Release 新版本（有更新才弹，静默失败）
        ui.postDelayed({ checkForUpdate() }, 900)
    }

    /** 系统深色/浅色切换时跟随重建 UI（配合 Manifest 的 configChanges="uiMode"）。 */
    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        recreate()
    }

    /**
     * 从显示器返回首页时，实时校正圈圈状态——不再只信启动时设置一次的静态文案。
     * 用 crosvm 进程为准：VM 实际在跑就显示「运行中」，已停止/崩溃就回落到就绪态。
     */
    override fun onResume() {
        super.onResume()
        refreshVmStatus()
        if (homeTab == HomeTab.WINDOWS) refreshWinVmStatus()
    }

    private fun refreshVmStatus() {
        val seq = ++vmCheckSeq
        Thread {
            var running = runCatching { GunyahManager.isVmRunning() }.getOrDefault(false)
            // v3.0.15：从任务栏划掉后台再回来时，进程刚被调度回来，pidof crosvm 可能
            // 瞬时读不到 → 误判「未运行」从而把按钮从「停止虚拟机」切成「启动安装」。
            // 首次读到未运行时延迟复检一次，两次都未运行才确认已停。
            if (!running) {
                Thread.sleep(500)
                running = runCatching { GunyahManager.isVmRunning() }.getOrDefault(false)
            }
            ui.post {
                if (isFinishing || isDestroyed || seq != vmCheckSeq) return@post
                when {
                    running && phase != Phase.RUNNING -> animateToPhase(Phase.RUNNING)
                    !running && phase == Phase.RUNNING ->
                        animateToPhase(if (sp.getString(K_ISO, "").isNullOrBlank()) Phase.IDLE else Phase.READY)
                    running && phase == Phase.RUNNING -> updateRunningMemory()  // 刷新真实内存显示
                }
            }
        }.start()
    }

    /**
     * v3.0.16：VM 状态校正走「淡出→切换→淡入」慢动画，取代瞬间硬切。
     * 切换前先短暂淡出整块内容，setPhase 后再淡入，连续触发时通过清除旧任务合并，
     * 这样即便检测偶有抖动，视觉上也是平滑过渡而不是秒闪。
     */
    private fun animateToPhase(target: Phase) {
        phaseSwitchRunnable?.let { ui.removeCallbacks(it) }
        val targets = listOfNotNull(
            if (::ringIcon.isInitialized) ringIcon else null,
            if (::ringPct.isInitialized) ringPct else null,
            if (::ringState.isInitialized) ringState else null,
            if (::ringSub.isInitialized) ringSub else null,
            if (::primaryBtn.isInitialized) primaryBtn else null,
            if (::quickRow.isInitialized) quickRow else null,
            if (::metaHint.isInitialized) metaHint else null,
        )
        // 淡出
        targets.forEach { v -> v.animate().cancel(); v.animate().alpha(0f).setDuration(160).start() }
        val r = Runnable {
            if (isFinishing || isDestroyed) return@Runnable
            setPhase(target)
            // 淡入（新 setPhase 可能改了 visibility，只淡入仍可见的）
            targets.forEach { v ->
                if (v.visibility == View.VISIBLE) {
                    v.alpha = 0f
                    v.animate().alpha(1f).setDuration(280).start()
                }
            }
        }
        phaseSwitchRunnable = r
        ui.postDelayed(r, 170)   // 等淡出完成再切内容
    }

    /** RUNNING 态副标题：显示真实内存（含降档情况），避免用户误以为固定 2G。 */
    private fun updateRunningMemory() {
        if (!::ringSub.isInitialized) return
        ringSub.text = "${current?.name ?: "系统"} · ${vmMemoryLabel()}"
    }

    /** 本次 VM 实际内存描述：读 mem_downgrade 标记，降档则标注，否则用配置值。 */
    private fun vmMemoryLabel(): String {
        val configured = runCatching { GunyahManager.loadConfig(this).memMB }.getOrDefault(6144)
        val dgFile = java.io.File(GunyahManager.privateDir(this), "mem_downgrade")
        val down = runCatching { if (dgFile.exists()) dgFile.readText().trim().toIntOrNull() else null }.getOrNull()
        val actual = if (down != null && down in 256..65536) down else configured
        val gb = if (actual % 1024 == 0) "${actual / 1024}G" else "%.1fG".format(actual / 1024f)
        return if (down != null && down < configured) "运行内存 $gb（已自动降档）" else "运行内存 $gb"
    }

    /**
     * 冷启动环境检测：
     * 1) 非高通/Gunyah 平台 → UNSUPPORTED，禁用启动；
     * 2) 已下载内核模块但还没重启（K_NEED_REBOOT）→ NEED_REBOOT 提示重启；
     * 3) 工具链缺失 → 启动带通知的下载（进度经广播联动环形圈）；
     * 4) 其余按镜像/安装盘状态恢复。
     */
    private fun bootCheckDevice() {
        Thread {
            // 设备支持检测：Gunyah 仅高通骁龙平台具备
            val soc = runCatching { GunyahManager.socInfo() }.getOrDefault("")
            val supported = isQualcommSoc(soc)
            // v3.0.7：旧版「只提示重启、从不真正安装」会留下脏状态——标记了待重启，
            // 但 /data/adb/modules 里根本没有模块。这里校验，脏状态直接清掉走安装流程。
            var needReboot = sp.getBoolean(K_NEED_REBOOT, false)
            if (needReboot && !runCatching { GunyahManager.hpModuleInstalled() }.getOrDefault(false)) {
                sp.edit().putBoolean(K_NEED_REBOOT, false).apply()
                needReboot = false
            }
            // 仅高通且非待重启时才查工具链/大页模块，避免 unsupported 设备做无谓扫描。
            // 模块缺失也算「未就绪」，会走 startIfNeeded 真正安装到 /data/adb/modules。
            val toolOk = if (supported && !needReboot) {
                val t = runCatching { GunyahManager.checkToolchain(this).ok }.getOrDefault(false)
                val h = runCatching { GunyahManager.hpModuleInstalled() }.getOrDefault(false)
                t && h
            } else true
            // v3.0.7：模块已装但 settings.prop 池容量仍低于目标档（如 5G）→ 圈内引导「设置 + 重启」。
            // 首次 installHpModule 里已设过池，这里主要覆盖「用户手动刷模块 / 换机 / 旧版残留」场景。
            val poolPending = if (supported && !needReboot && toolOk)
                runCatching { GunyahManager.poolSetupPending() }.getOrDefault(false)
            else false
            ui.post {
                deviceSupported = supported
                when {
                    !supported -> setPhase(Phase.UNSUPPORTED)
                    needReboot -> setPhase(Phase.NEED_REBOOT)
                    poolPending -> setPhase(Phase.POOL_SETUP)
                    ToolchainService.running -> {
                        // 开机时已开始下载、本页错过了广播：直接读服务静态状态恢复
                        lastToolPhase = Phase.IDLE
                        setPhase(Phase.TOOLCHAIN_DL)
                        ring.progress = ToolchainService.percent.toFloat(); ring.invalidate()
                        ringPct.text = "${ToolchainService.percent}%"
                    }
                    !toolOk -> {
                        lastToolPhase = Phase.IDLE
                        setPhase(Phase.TOOLCHAIN_DL)
                        ToolchainService.startIfNeeded(this)
                    }
                    else -> {
                        restorePhase()
                        // 冷启动若 VM 仍在跑（如从显示器杀掉页面后重进），校正圈圈为运行中。
                        // 统一走 refreshVmStatus（带代次 + 降级复检）：此处不再另起一路 pidof，
                        // 否则与 onResume 的检测竞争，会把按钮在「停止虚拟机/启动安装」间来回拉扯。
                        refreshVmStatus()
                    }
                }
            }
        }.start()
    }

    /** 是否高通平台（Gunyah 是高通 hypervisor，仅骁龙机型支持）。 */
    private fun isQualcommSoc(soc: String): Boolean {
        if (soc.isBlank()) return false
        val s = soc.lowercase()
        // 高通 SoC 编号 / 内部代号（lito、kona、elite、pineapple 等均为骁龙平台代号）
        val hit = listOf(
            "qualcomm", "qcom", "snapdragon", "kryo", "adreno", "msm", "sdm",
            "sm8", "sm7", "sm6", "sm4", "sdm8", "lito", "kona", "elite",
            "pineapple", "taro", "parasol", "bengal", "trinket", "holi", "atoll",
            "sm6150", "sm8250", "sm8350", "sm8450", "sm8550", "sm8650", "sm8750"
        )
        return hit.any { s.contains(it) } || s.matches(Regex("sc[0-9]{4}.*"))
    }

    // ---------------- 顶栏 ----------------
    // ============ v3.0.68：底部固定 tab（Linux / Windows）============
    private fun buildBottomTab(): LinearLayout {
        val d = resources.displayMetrics.density
        // v3.0.69：悬浮胶囊 tab——外层透明，内层玻璃胶囊四边 R 角 + 底部/左右微距，不贴边
        val wrap = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.TRANSPARENT)
            setPadding((14 * d).toInt(), (6 * d).toInt(), (14 * d).toInt(), (12 * d).toInt())
        }

        fun makeTab(label: String, tab: HomeTab): TextView = TextView(this).apply {
            text = label                       // v3.0.69：去掉 emoji 图标，纯文字
            textSize = 13f
            typeface = FONT_BOLD
            gravity = Gravity.CENTER
            setPadding((6 * d).toInt(), (11 * d).toInt(), (6 * d).toInt(), (11 * d).toInt())
            tag = tab
            setOnClickListener { switchTab(tab) }
        }
        tabLinux = makeTab("Linux", HomeTab.LINUX)
        tabWindows = makeTab("Windows", HomeTab.WINDOWS)

        val capsule = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            background = glass(24f, soft = false)
            setPadding((5 * d).toInt(), (5 * d).toInt(), (5 * d).toInt(), (5 * d).toInt())
            addView(tabLinux, LinearLayout.LayoutParams(0, MATCH, 1f))
            addView(tabWindows, LinearLayout.LayoutParams(0, MATCH, 1f))
        }
        wrap.addView(capsule, LinearLayout.LayoutParams(MATCH, WRAP))
        return wrap
    }

    private fun switchTab(tab: HomeTab) {
        homeTab = tab
        linuxContainer.visibility = if (tab == HomeTab.LINUX) View.VISIBLE else View.GONE
        winContainer.visibility = if (tab == HomeTab.WINDOWS) View.VISIBLE else View.GONE
        // v3.0.84：切回可见页后续上圈圈动画（GONE 期间 isShown=false 会停转）
        if (tab == HomeTab.LINUX && ::ring.isInitialized) ring.invalidate()
        if (tab == HomeTab.WINDOWS && ::winRing.isInitialized) winRing.invalidate()
        // v3.0.69：tab 高亮——选中=鲜艳蓝紫玻璃胶囊+白字；未选中=透明+次色字
        fun style(t: TextView, active: Boolean) {
            if (active) {
                t.background = glassPrimary(19f)
                t.setTextColor(Color.WHITE)
            } else {
                t.background = rounded(Color.TRANSPARENT, 19f)
                t.setTextColor(C_SUB)
            }
        }
        style(tabLinux, tab == HomeTab.LINUX)
        style(tabWindows, tab == HomeTab.WINDOWS)
        if (tab == HomeTab.WINDOWS) {
            refreshWinVmStatus()
            refreshWindowsUi()
            // v3.0.79：首次切到 Windows 页自动弹一次说明，避免新用户不会用
            if (!sp.getBoolean("win_help_seen", false)) {
                ui.postDelayed({
                    if (!isFinishing && !isDestroyed && homeTab == HomeTab.WINDOWS) {
                        showWinHelpDialog()
                        sp.edit().putBoolean("win_help_seen", true).apply()
                    }
                }, 500)
            }
        }
    }

    /** 异步检测 Windows VM 是否运行（不阻塞 UI 线程）。 */
    private fun refreshWinVmStatus(done: (() -> Unit)? = null) {
        Thread {
            val running = runCatching { GunyahManager.isVmRunning() }.getOrDefault(false)
            ui.post {
                if (isFinishing || isDestroyed) return@post
                winVmRunning = running
                if (::winRingState.isInitialized) refreshWindowsUi()
                done?.invoke()
            }
        }.start()
    }

    private fun buildHeader() {
        val d = resources.displayMetrics.density
        // v3.0.81：标题独占一行，副标题另起一行；「使用说明」/齿轮与标题文字精确垂直居中
        val gear = TextView(this).apply {
            text = "⚙"
            textSize = 17f
            setTextColor(C_TITLE)
            typeface = FONT_BOLD
            gravity = Gravity.CENTER
            background = glass(18f, soft = true)
            setPadding((10 * d).toInt(), (5 * d).toInt(), (10 * d).toInt(), (5 * d).toInt())
            setOnClickListener { showEnvDialog() }
        }
        val helpBtn = TextView(this).apply {
            text = "使用说明"
            textSize = 10.5f
            setTextColor(C_TXT)
            typeface = FONT_BOLD
            gravity = Gravity.CENTER
            background = glass(16f, soft = true)
            setPadding((9 * d).toInt(), (6 * d).toInt(), (9 * d).toInt(), (6 * d).toInt())
            setOnClickListener { showHelpDialog() }
        }
        // 第一行：标题 + 使用说明 + 齿轮，水平行内 CENTER_VERTICAL → 三者精确居中对齐
        val titleRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(TextView(this@LinuxHomeActivity).apply {
                text = "AndnuxVM"
                textSize = 21f
                setTextColor(C_TITLE)
                typeface = FONT_BOLD
            }, LinearLayout.LayoutParams(WRAP, WRAP).apply { weight = 1f })
            addView(helpBtn, LinearLayout.LayoutParams(WRAP, WRAP).apply { rightMargin = (8 * d).toInt() })
            addView(gear, LinearLayout.LayoutParams(WRAP, WRAP))
        }
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding((22 * d).toInt(), (10 * d).toInt(), (22 * d).toInt(), 0)
            addView(titleRow, LinearLayout.LayoutParams(MATCH, WRAP))
            addView(TextView(this@LinuxHomeActivity).apply {
                text = "ARM64 发行版 · 下载安装一体机"
                textSize = 10f
                setTextColor(C_SUB)
                setPadding(0, (3 * d).toInt(), 0, 0)
            }, LinearLayout.LayoutParams(WRAP, WRAP))
        }
        root.addView(header, MATCH to WRAP)
    }

    // ---------------- 分段进度卡片（选镜像/下载/安装/启动）----------------
    private fun buildSteps() {
        val d = resources.displayMetrics.density
        stepsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            background = glass(20f, soft = true)   // v3.0.69 液态玻璃
            setPadding((16 * d).toInt(), (13 * d).toInt(), (16 * d).toInt(), (12 * d).toInt())
        }
        val labels = arrayOf("选镜像", "下载", "安装", "启动")
        for (i in 0..3) {
            val seg = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, WRAP, 1f).apply {
                    if (i > 0) leftMargin = (6 * d).toInt()
                }
            }
            // 顶部色条
            val bar = View(this).apply {
                layoutParams = LinearLayout.LayoutParams(MATCH, (5 * d).toInt())
                tag = "bar"
            }
            // 圆点标志 + 文字
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, (8 * d).toInt(), 0, 0)
            }
            val mark = TextView(this).apply {
                text = "○"
                textSize = 11f
                typeface = FONT_BOLD
                setTextColor(C_SUB)
                tag = "mark"
            }
            val lab = TextView(this).apply {
                text = labels[i]
                textSize = 10.5f
                setTextColor(C_SUB)
                setPadding((4 * d).toInt(), 0, 0, 0)
                tag = "lab"
            }
            row.addView(mark)
            row.addView(lab)
            seg.addView(bar)
            seg.addView(row)
            stepsRow.addView(seg)
        }
        root.addView(stepsRow, cardParams(22f, CARD_GAP_DP, 22f))
        updateSteps(0)
    }

    private fun updateSteps(cur: Int) {
        val grads = STEP_GRADS
        for (i in 0 until stepsRow.childCount) {
            val seg = stepsRow.getChildAt(i) as LinearLayout
            val bar = seg.findViewWithTag<View>("bar")
            val mark = seg.findViewWithTag<TextView>("mark")
            val lab = seg.findViewWithTag<TextView>("lab")
            // v3.0.66：每一步用自己的色相（青/蓝/紫/粉金），完成态=实色渐变、当前态=实色渐变+实心点。
            val g = grads.getOrElse(i) { grads[grads.size - 1] }
            when {
                i < cur -> {
                    bar.background = roundedGradient(g, 3f)
                    mark.text = "✓"; mark.setTextColor(g[1])
                    lab.setTextColor(g[1]); lab.typeface = FONT_BOLD
                }
                i == cur -> {
                    bar.background = roundedGradient(g, 3f)
                    mark.text = "●"; mark.setTextColor(g[1])
                    lab.setTextColor(g[1]); lab.typeface = FONT_BOLD
                }
                else -> {
                    // 未完成：该步色相的暗淡版（低透明），既暗示"将是这个颜色"又不喧宾夺主
                    bar.background = rounded(C_TRACK, 3f)
                    mark.text = "○"; mark.setTextColor(C_SUB)
                    lab.setTextColor(C_SUB); lab.typeface = FONT_REG
                }
            }
        }
    }

    // ---------------- 环形仪表盘 ----------------
    private fun buildRing() {
        val d = resources.displayMetrics.density
        val size = (112 * d).toInt()   // v3.0.69：缩小圈圈，压缩到一屏
        ring = RingView(this, nightMode).apply { layoutParams = FrameLayout.LayoutParams(size, size, Gravity.CENTER) }
        ringIcon = TextView(this).apply {
            text = ""                  // v3.0.69：去图标，状态用文字表达
            textSize = 24f
            setTextColor(C_VIVID1)
            gravity = Gravity.CENTER
        }
        ringPct = TextView(this).apply {
            text = "0%"
            textSize = 28f
            setTextColor(C_TXT)
            typeface = FONT_BOLD
            gravity = Gravity.CENTER
            visibility = View.GONE
        }
        ringState = TextView(this).apply {
            text = "准备就绪"
            textSize = 13f
            setTextColor(C_TXT)     // v3.0.69：鲜艳状态字
            typeface = FONT_BOLD
            gravity = Gravity.CENTER
        }
        val center = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            addView(ringIcon)
            addView(ringPct)
            addView(ringState, LinearLayout.LayoutParams(WRAP, WRAP).apply { topMargin = (2 * d).toInt() })
        }
        val frame = FrameLayout(this).apply {
            addView(ring)
            addView(center, FrameLayout.LayoutParams(MATCH, MATCH, Gravity.CENTER))
            // 需重启/待设池态：点圆环引导重启或设置；下载失败态：点圆环重试；其他状态忽略
            setOnClickListener {
                if (phase == Phase.DL_FAILED) {
                    retryDownload()
                } else if (phase == Phase.NEED_REBOOT) {
                    showStyledConfirm(
                        "重启手机", "重启后内核大页模块才会在开机早期预留连续 2MB 大页池，确定现在重启？",
                        "立即重启", false, "↻",
                    ) { doReboot() }
                } else if (phase == Phase.POOL_SETUP) {
                    setupPoolAndReboot()
                }
            }
        }
        root.addView(frame, LinearLayout.LayoutParams(MATCH, size).apply {
            gravity = Gravity.CENTER_HORIZONTAL
            topMargin = (10 * d).toInt()
        })
        // 圈下方一行：副提示文字居中（v3.0.82：去掉重复的使用说明按钮，统一用头部那个）
        ringSub = TextView(this).apply {
            text = "点下方镜像卡片选择系统"
            textSize = 10.5f
            setTextColor(C_SUB)
            gravity = Gravity.CENTER
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        val subRow = FrameLayout(this).apply {
            addView(ringSub, FrameLayout.LayoutParams(MATCH, WRAP, Gravity.CENTER).apply {
                leftMargin = (90 * d).toInt(); rightMargin = (90 * d).toInt()
            })
            // v3.0.61：「修复」按钮——同使用说明一行，靠右侧；openKylin 且首次安装/从盘启动
            // 且尚未修复过时才显示，点一次持久写入 grub.cfg，修过/换其他系统自动隐藏。
            btnFix = TextView(this@LinuxHomeActivity).apply {
                text = "修复"                        // v3.0.69：去图标
                textSize = 10.5f
                setTextColor(Color.WHITE)
                typeface = FONT_BOLD
                gravity = Gravity.CENTER
                setPadding((12 * d).toInt(), (4 * d).toInt(), (12 * d).toInt(), (4 * d).toInt())
                background = android.graphics.drawable.LayerDrawable(arrayOf(
                    GradientDrawable().apply {
                        colors = intArrayOf(theme("#E86A7A", "#FF7A8A"), theme("#C7455C", "#E85570"))
                        orientation = GradientDrawable.Orientation.TL_BR
                        cornerRadius = 14f * d
                    },
                    GradientDrawable().apply {
                        setColor(Color.TRANSPARENT); cornerRadius = 14f * d
                        setStroke((1.2f * d).toInt().coerceAtLeast(1), GLASS_EDGE_TOP)
                    }
                ))
                setOnClickListener { onFixClick() }
                visibility = View.GONE
            }
            addView(btnFix, FrameLayout.LayoutParams(WRAP, WRAP, Gravity.END or Gravity.CENTER_VERTICAL).apply {
                rightMargin = (18 * d).toInt()
            })
        }
        root.addView(subRow, LinearLayout.LayoutParams(MATCH, WRAP).apply {
            topMargin = (2 * d).toInt()
        })
    }

    // ---------------- 当前镜像卡（集成选版入口） ----------------
    private fun buildMetaCard() {
        val d = resources.displayMetrics.density
        metaName = TextView(this).apply {
            text = "在线镜像下载/导入本地镜像"
            textSize = 13f
            setTextColor(C_TXT)
            typeface = FONT_BOLD
            maxWidth = (170 * d).toInt()
            ellipsize = TextUtils.TruncateAt.END
            setSingleLine(true)
        }
        metaPick = TextView(this).apply {
            text = "选择"
            textSize = 10.5f
            setTextColor(C_TXT)
            typeface = FONT_BOLD
            gravity = Gravity.CENTER
            background = whiteBtn(13f)
            setPadding((13 * d).toInt(), (6 * d).toInt(), (13 * d).toInt(), (6 * d).toInt())
        }
        val left = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(TextView(this@LinuxHomeActivity).apply {
                text = "当前镜像"
                textSize = 9.5f
                setTextColor(C_SUB)
            })
            addView(metaName, LinearLayout.LayoutParams(WRAP, WRAP).apply { topMargin = (4 * d).toInt() })
        }
        // v3.0.87：GPU 显示模式小按钮——与「选择」并排放在当前镜像卡右侧（方案 A）
        linuxGpuBtn = TextView(this).apply {
            text = displayModeLabel("linux"); textSize = 10.5f
            setTextColor(C_VIVID1); typeface = FONT_BOLD; gravity = Gravity.CENTER
            background = rounded(C_TAG_BG, 13f, C_TAG_LINE)
            setPadding((10 * d).toInt(), (6 * d).toInt(), (10 * d).toInt(), (6 * d).toInt())
            isClickable = true
            setOnClickListener { showDisplayModeDialog("linux") }
        }
        // 两张卡片统一规格：同宽（左右 22dp）、同最小高度 60dp、同款细线边框圆角
        val cardMinH = (60 * d).toInt()
        metaCard = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = glass(18f)
            setPadding((15 * d).toInt(), (10 * d).toInt(), (15 * d).toInt(), (10 * d).toInt())
            minimumHeight = cardMinH
            addView(left, LinearLayout.LayoutParams(0, WRAP, 1f))
            addView(linuxGpuBtn, LinearLayout.LayoutParams(WRAP, WRAP).apply { rightMargin = (6 * d).toInt() })
            addView(metaPick)
            setOnClickListener { showDistroDialog() }
        }
        root.addView(metaCard, cardParams(22f, CARD_GAP_DP, 22f))

        metaHint = TextView(this).apply {
            text = ""
            textSize = 10.5f
            setTextColor(C_SUB)
            gravity = Gravity.START or Gravity.CENTER_VERTICAL
        }
        // 安装盘/镜像信息卡：与上方「当前镜像」卡同款细线边框，同宽同高
        hintCard = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = glass(18f, soft = true)
            setPadding((15 * d).toInt(), (8 * d).toInt(), (15 * d).toInt(), (8 * d).toInt())
            minimumHeight = cardMinH
            addView(metaHint, LinearLayout.LayoutParams(0, WRAP, 1f))
        }
        root.addView(hintCard, cardParams(22f, CARD_GAP_DP, 22f))
    }

    // ---------------- 状态驱动主按钮 ----------------
    private fun buildPrimaryButton() {
        val d = resources.displayMetrics.density
        primaryBtn = Button(this).apply {
            text = ""
            textSize = 14.5f
            isAllCaps = false
            setTextColor(C_BTN_TXT)
            typeface = FONT_BOLD
            background = whiteBtn(18f)
            layoutParams = LinearLayout.LayoutParams(MATCH, (48 * d).toInt())
            visibility = View.GONE
            setOnClickListener { onPrimaryClick() }
        }
        root.addView(primaryBtn, cardParams(22f, CARD_GAP_DP, 22f))
    }

    private fun onPrimaryClick() = guardedClick {
        when (phase) {
            Phase.DOWNLOADING -> LinuxIsoDownloadService.cancel(this)
            Phase.READY -> startInstall()
            Phase.STARTING -> cancelBoot()
            Phase.RUNNING -> confirmStopVm()
            Phase.DL_FAILED -> retryDownload()
            Phase.POOL_SETUP -> setupPoolAndReboot()
            Phase.NEED_REBOOT -> {
                // 用户确认已重启：清除标记，重新检测设备与工具链后恢复界面
                sp.edit().putBoolean(K_NEED_REBOOT, false).apply()
                NiceToast.makeText(this, "正在重新检测环境…", Toast.LENGTH_SHORT).show()
                bootCheckDevice()
            }
            Phase.IDLE, Phase.TOOLCHAIN_DL, Phase.UNSUPPORTED -> showDistroDialog()
        }
    }

    /**
     * v3.0.7：主题化确认弹窗（停止 / 重启共用）。自定义 View 按钮不是系统 Button，
     * 媒体键/焦点导航不会触发，天然防误触录屏灵动岛。
     */
    private fun showStyledConfirm(
        title: String, message: String, confirmLabel: String,
        danger: Boolean, icon: String, onConfirm: () -> Unit,
    ) {
        val d = resources.displayMetrics.density
        val pad = { dp: Int -> (dp * d).toInt() }
        var dialog: AlertDialog? = null
        val accent = if (danger) C_DANGER else C_CY
        val accentBg = if (danger) C_DANGER_BG else C_TAG_BG
        val accentLine = if (danger) C_DANGER_LINE else C_TAG_LINE

        fun pill(label: String, primary: Boolean, onClick: () -> Unit): TextView = TextView(this).apply {
            text = label
            textSize = 14f
            typeface = FONT_BOLD
            gravity = Gravity.CENTER
            setPadding(0, pad(11), 0, pad(11))
            background = if (primary) rounded(accentBg, 12f, accentLine) else rounded(C_TRACK, 12f, C_LINE)
            setTextColor(if (primary) accent else C_TXT)
            isClickable = true
            setOnClickListener { dialog?.dismiss(); onClick() }
        }

        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = rounded(C_PANEL, 20f, C_LINE)
            setPadding(pad(22), pad(20), pad(22), pad(18))
            minimumWidth = pad(280)
        }
        val head = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        head.addView(TextView(this).apply {
            text = icon
            textSize = 16f
            setTextColor(accent)
            gravity = Gravity.CENTER
            background = rounded(accentBg, 10f, accentLine)
        }, LinearLayout.LayoutParams(pad(38), pad(38)).apply { rightMargin = pad(12) })
        head.addView(TextView(this).apply {
            text = title
            textSize = 18f
            setTextColor(C_TXT)
            typeface = FONT_BOLD
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        card.addView(head)
        card.addView(TextView(this).apply {
            text = message
            textSize = 13f
            setTextColor(C_SUB)
            setPadding(0, pad(14), 0, pad(2))
        })
        val btnRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, pad(18), 0, 0)
        }
        btnRow.addView(pill("取消", false) { }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
            rightMargin = pad(9)
        })
        btnRow.addView(pill(confirmLabel, true, onConfirm), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        card.addView(btnRow)
        dialog = AlertDialog.Builder(this).setView(card).setCancelable(true).create()
        dialog?.show()
    }

    private fun confirmStopVm() = showStyledConfirm(
        "停止虚拟机？", "将关闭当前正在运行的 Linux 虚拟机，未保存的内容可能丢失。",
        "停止", true, "■",
    ) { stopVm() }

    /** v3.0.7：真正执行 root 重启（供「需重启」「大页池设置」两处共用）。 */
    private fun doReboot() {
        Thread {
            runCatching { com.gunyah.andnuxvm.core.RootShell.exec("reboot >/dev/null 2>&1 & echo done", timeoutMs = 8000) }
        }.start()
        NiceToast.makeText(this, "正在重启…", Toast.LENGTH_SHORT).show()
    }

    /** v3.0.7：模块已装但池容量未达目标 → 圈内引导「设置 5G 池 + 重启」。 */
    private fun setupPoolAndReboot() = guardedClick {
        Thread {
            val targetMB = GunyahManager.poolTargetPagesByRam() * 2
            val (changed, msg) = GunyahManager.ensurePoolSizedFor(targetMB)
            ui.post {
                if (changed) {
                    showStyledConfirm(
                        "大页池已设置", "$msg\n\n需重启手机，开机早期才会预留连续 2MB 大页池。",
                        "立即重启", false, "↻",
                    ) { doReboot() }
                } else {
                    NiceToast.makeText(this@LinuxHomeActivity, msg, Toast.LENGTH_LONG).show()
                    if (msg.contains("已够")) bootCheckDevice()
                }
            }
        }.start()
    }

    // ==================== 应用自更新（GitHub Release → 下载 → ROOT 静默安装） ====================

    /** 每次启动检测一次更新：有新版本才弹框；无更新或网络失败都静默，不打扰用户。 */
    private fun checkForUpdate() {
        if (isFinishing || isDestroyed) return
        AppUpdater.check(this) { result ->
            if (isFinishing || isDestroyed) return@check
            if (result.state == AppUpdater.STATE_AVAILABLE) result.info?.let { showUpdateDialog(it) }
        }
    }

    /** 发现新版本：主题化卡片弹窗（版本 / 更新日志 / 大小 + 立即更新 / 跳过 / 稍后）。 */
    private fun showUpdateDialog(info: AppUpdater.UpdateInfo) {
        val d = resources.displayMetrics.density
        val pad = { dp: Int -> (dp * d).toInt() }
        val sizeText = if (info.size > 0) "%.1f MB".format(info.size / 1024f / 1024f) else "约 2.9 MB"

        var dialog: AlertDialog? = null
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = rounded(C_PANEL, 20f, C_LINE)
            setPadding(pad(20), pad(20), pad(20), pad(16))
            minimumWidth = pad(300)
        }
        card.addView(TextView(this).apply {
            text = "发现新版本 ${info.tag}"; textSize = 18f
            setTextColor(C_TXT); typeface = FONT_BOLD
        })
        card.addView(TextView(this).apply {
            text = "当前 ${BuildConfig.VERSION_NAME} → ${info.versionName}  ·  $sizeText"
            textSize = 11.5f; setTextColor(C_SUB); setPadding(0, pad(4), 0, 0)
        })
        card.addView(TextView(this).apply {
            text = "更新内容"; textSize = 13f; setTextColor(C_CY)
            typeface = FONT_BOLD; setPadding(0, pad(14), 0, pad(4))
        })
        val logScroll = ScrollView(this).apply {
            background = rounded(C_TRACK, 10f, C_LINE)
            setPadding(pad(10), pad(8), pad(10), pad(8))
        }
        logScroll.addView(TextView(this).apply {
            text = info.body.ifBlank { "· 修复若干问题，提升稳定性" }
            textSize = 12f; setTextColor(C_TXT); setLineSpacing(3f, 1.2f)
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        card.addView(logScroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, pad(200)))

        fun action(label: String, primary: Boolean): TextView = TextView(this).apply {
            text = label; textSize = 13.5f; typeface = FONT_BOLD
            gravity = Gravity.CENTER; isClickable = true
            setPadding(0, pad(11), 0, pad(11))
            background = if (primary) roundedGradient(intArrayOf(C_CY, C_IN), 12f)
                         else rounded(C_TRACK, 12f, C_LINE)
            setTextColor(if (primary) C_BTN_TXT else C_TXT)
        }
        val btnInstall = action("立即更新", true)
        val btnSkip = action("跳过此版本", false)
        val btnLater = action("稍后", false)
        card.addView(LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, pad(16), 0, 0)
            addView(btnInstall, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            addView(btnSkip, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { leftMargin = pad(8) })
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        card.addView(btnLater, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = pad(8) })

        dialog = AlertDialog.Builder(this).setView(card).setCancelable(true).create()
        dialog?.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        btnLater.setOnClickListener { dialog?.dismiss() }
        btnSkip.setOnClickListener {
            AppUpdater.skipThisVersion(this@LinuxHomeActivity, info.tag)
            dialog?.dismiss()
            NiceToast.makeText(this, "已跳过 ${info.tag}", Toast.LENGTH_SHORT).show()
        }
        btnInstall.setOnClickListener {
            dialog?.dismiss()
            showUpdateProgressDialog(info)
            UpdateService.start(this@LinuxHomeActivity, info)
        }
        dialog?.show()
    }

    /** 更新进度弹框：跟随 UpdateService 广播显示百分比 / 安装状态，完成后重启应用。 */
    private fun showUpdateProgressDialog(info: AppUpdater.UpdateInfo) {
        val d = resources.displayMetrics.density
        val pad = { dp: Int -> (dp * d).toInt() }

        var dialog: AlertDialog? = null
        val pctText = TextView(this).apply {
            text = "准备中…"; textSize = 28f; setTextColor(C_CY)
            typeface = FONT_BOLD; gravity = Gravity.CENTER
            setPadding(0, pad(18), 0, pad(6))
        }
        val pb = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply { max = 100 }
        val detail = TextView(this).apply {
            text = "正在连接更新服务器…"; textSize = 12f; setTextColor(C_SUB)
            gravity = Gravity.CENTER; setPadding(0, pad(10), 0, 0)
        }
        val btnCancel = TextView(this).apply {
            text = "取消更新"; textSize = 13.5f; setTextColor(C_TXT)
            typeface = FONT_BOLD; gravity = Gravity.CENTER; isClickable = true
            setPadding(0, pad(11), 0, pad(11)); background = rounded(C_TRACK, 12f, C_LINE)
        }
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = rounded(C_PANEL, 20f, C_LINE)
            setPadding(pad(22), pad(22), pad(22), pad(18))
            minimumWidth = pad(300)
            addView(TextView(this@LinuxHomeActivity).apply {
                text = "正在更新到 ${info.tag}"; textSize = 18f
                setTextColor(C_TXT); typeface = FONT_BOLD
            })
            addView(pctText)
            addView(pb, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, pad(10)))
            addView(detail)
            addView(btnCancel, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = pad(18) })
        }
        dialog = AlertDialog.Builder(this).setView(card).setCancelable(false).create()
        dialog?.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))

        val receiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context?, intent: Intent?) {
                if (intent == null || isFinishing || isDestroyed) return
                when (intent.getStringExtra("phase") ?: return) {
                    "downloading" -> {
                        val p = intent.getIntExtra("percent", 0)
                        pctText.text = "$p%"; pb.progress = p
                        detail.text = intent.getStringExtra("phaseMsg").takeUnless { it.isNullOrBlank() } ?: "正在下载更新包…"
                    }
                    "installing" -> {
                        pctText.text = "安装中"; pb.progress = 100
                        detail.text = "正在安装更新，请勿退出…"; btnCancel.isEnabled = false
                    }
                    "done" -> {
                        pctText.text = "完成"; pb.progress = 100
                        dialog?.dismiss(); restartAppAfterUpdate()
                    }
                    "cancelled" -> {
                        dialog?.dismiss(); NiceToast.makeText(this@LinuxHomeActivity, "已取消更新", Toast.LENGTH_SHORT).show()
                    }
                    "failed" -> {
                        val err = intent.getStringExtra("error") ?: "未知错误"
                        dialog?.dismiss(); NiceToast.makeText(this@LinuxHomeActivity, "更新失败：$err", Toast.LENGTH_LONG).show()
                    }
                }
            }
        }
        try { registerReceiver(receiver, IntentFilter(UpdateService.ACTION_STATE)) } catch (_: Exception) {}
        btnCancel.setOnClickListener {
            UpdateService.cancel(this@LinuxHomeActivity)
            NiceToast.makeText(this, "正在取消更新…", Toast.LENGTH_SHORT).show()
        }
        dialog?.setOnDismissListener { try { unregisterReceiver(receiver) } catch (_: Exception) {} }
        dialog?.show()
    }

    /** 安装完成后重启到冷启动页，让新版本生效。 */
    private fun restartAppAfterUpdate() {
        try {
            val i = packageManager.getLaunchIntentForPackage(packageName)?.apply {
                addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            if (i != null) { startActivity(i); Runtime.getRuntime().exit(0) }
        } catch (_: Exception) {}
    }

    /**
     * 下载失败态的「重试」：按失败类型重新触发。
     *  - toolchain：重新启动带通知的工具链下载服务（running 已由服务 finally 置 false）。
     *  - iso：用保存的发行版信息重新调用下载服务。
     */
    private fun retryDownload() {
        if (failKind == "iso" && failDistro != null) {
            val d = failDistro!!
            setPhase(Phase.DOWNLOADING)
            LinuxIsoDownloadService.start(this, d.url, d.fileName, d.id, "${d.name} ${d.edition}")
        } else {
            // 工具链（含首次下载失败）：重新启动下载服务
            setPhase(Phase.TOOLCHAIN_DL)
            lastToolPhase = Phase.IDLE
            ToolchainService.startIfNeeded(this)
        }
    }

    // ---------------- 快捷操作 ----------------
    private fun buildQuickActions() {
        val d = resources.displayMetrics.density
        quickRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
        }
        quickRow.addView(quickItem("▶", "从盘启动", C_CY) { guardedClick { startBootExisting() } })
        quickRow.addView(quickItem("■", "停止", C_DANGER) { guardedClick { confirmStopVm() } })
        root.addView(quickRow, cardParams(22f, CARD_GAP_DP, 22f))

        // 原生显示入口：直接进 guest 桌面（需 VM 已启动，未启动则提示）
        val displayBtn = Button(this).apply {
            text = "进入原生显示"               // v3.0.69：去图标
            textSize = 13.5f
            isAllCaps = false
            setTextColor(C_VIVID1)
            typeface = FONT_BOLD
            background = glass(18f, soft = true)
            layoutParams = LinearLayout.LayoutParams(MATCH, (42 * d).toInt())
            setOnClickListener {
                getSharedPreferences("native_disp", Context.MODE_PRIVATE).edit()
                    .putBoolean("fullscreen_mode", true).apply()
                startActivity(Intent(this@LinuxHomeActivity, VmDisplayActivity::class.java))
            }
        }
        root.addView(displayBtn, cardParams(22f, CARD_GAP_DP, 22f))
    }

    private fun quickItem(icon: String, label: String, color: Int, click: () -> Unit): LinearLayout {
        val d = resources.displayMetrics.density
        return LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            background = glass(18f, soft = true)     // v3.0.69
            layoutParams = LinearLayout.LayoutParams(0, WRAP, 1f).apply {
                rightMargin = if (label == "停止") 0 else (8 * d).toInt()
            }
            setPadding((4 * d).toInt(), (12 * d).toInt(), (4 * d).toInt(), (12 * d).toInt())
            // v3.0.69：去图标，改为一行鲜艳文字
            addView(TextView(this@LinuxHomeActivity).apply {
                text = label; textSize = 12f; setTextColor(color); gravity = Gravity.CENTER
                typeface = FONT_BOLD
            })
            setOnClickListener { click() }
        }
    }

    private fun buildFoot() {
        val d = resources.displayMetrics.density
        toolStatus = TextView(this).apply {
            text = "工具链：检测中…"
            textSize = 10f
            setTextColor(C_CY)
            gravity = Gravity.CENTER
            setPadding((16 * d).toInt(), (16 * d).toInt(), (16 * d).toInt(), (6 * d).toInt())
            setOnClickListener { refreshToolchainStatus() }
        }
        root.addView(toolStatus, MATCH to WRAP)
        root.addView(TextView(this).apply {
            text = "需 ROOT + Gunyah（高通机型） · 首次启动自动补齐工具链"
            textSize = 9.5f
            setTextColor(C_FAINT)
            gravity = Gravity.CENTER
            setPadding((16 * d).toInt(), (2 * d).toInt(), (16 * d).toInt(), (20 * d).toInt())
        }, MATCH to WRAP)
        refreshToolchainStatus()
    }

    /**
     * 打开 QQ 讨论组：用应用内 WebView 直接加载官方邀请页，
     * 不走系统 ACTION_VIEW，避免弹出「选择浏览器」消歧框。
     * 网页里的「加入群聊」会触发 mqqapi:// 协议，由 WebView 拦截后拉起 QQ 客户端申请加群。
     */
    private fun openQqGroup() {
        startActivity(Intent(this, QqGroupActivity::class.java).apply {
            putExtra(QqGroupActivity.EXTRA_URL, "https://qm.qq.com/q/2IZxV7hNWU")
        })
    }

    /** 异步检测工具链状态并更新底部状态行。 */
    private fun refreshToolchainStatus() {
        toolStatus.text = "工具链：检测中…"
        Thread {
            val ok = runCatching { GunyahManager.checkToolchain(this).ok }.getOrDefault(false)
            ui.post {
                if (phase == Phase.TOOLCHAIN_DL) return@post // 下载中隐藏底部，进度看环形圈
                toolStatus.text = if (ok) "✓ 工具链与内核模块已就绪" else "⟳ 工具链未就绪（点此重新下载）"
            }
        }.start()
    }

    // ---------------- 全功能使用说明弹框 ----------------
    private fun showHelpDialog() {
        val d = resources.displayMetrics.density
        val lines = listOf(
            "① 选镜像" to "点「当前镜像」卡 → 先选发行版，再选版本（最新/历史都有）。也可点右侧「本地镜像」用内置文件管理选自己下载的 ISO。文件浏览器下方有快捷目录、路径输入和「↑上级/取消」，点文件夹进入、点镜像文件即选中。",
            "② 下载" to "选版本后后台 16 线程断点续传，灵动岛/圆环显示进度。失败时圆环内点「点击重试」。",
            "③ 新建安装盘" to "点「▶ 启动光盘安装」，若还没有安装盘会自动引导新建（默认 linux-disk）。已存在的盘会直接复用，不会报错。",
            "④ 启动安装" to "装好镜像和安装盘后点「▶ 启动光盘安装」，等待进入 UEFI/GRUB 即自动进原生显示。首次会自动补齐工具链和内核模块。",
            "⑤ 引导菜单手势" to "GRUB 界面：手指上下快速滑动 = ↑/↓ 选项；任意处长按 1.1 秒 = 回车确认。进入系统后手势自动关闭，全程无提示、无需手动切换。",
            "⑥ 原生显示-键盘" to "从屏幕左边缘按住停留 1.5 秒 → 弹出内置键盘（不会触发系统返回）。键盘工具条可切输入模式/旋转/光标/上锁。",
            "⑦ 原生显示-鼠标" to "默认触摸板模式：单指滑动=移光标、轻点=左键、长按=右键、双指滑动=滚轮、双指轻点=唤起输入法、三指轻点=右键。",
            "⑧ 从盘启动" to "系统装完后点「从盘启动」直接进入已装好的系统；「停止」关闭虚拟机。",
            "⑨ 首次重启" to "第一次下载内核模块后需重启手机模块才生效，圆环会提示——点圆环即可 root 重启，重启后回来点「我已重启，继续」。",
            "⑩ 备份/恢复" to "选镜像弹窗标题栏点「备份恢复」：备份=把已装好的系统盘打包成 vmpkg（存 /sdcard/AndnuxVM/backups，可分享）；恢复=选 vmpkg 解包还原成系统盘并设为当前盘。换机/重装前记得先备份。",
            "⑪ GPU 显示" to "「当前镜像」卡右侧的「稳定/GPU 3D」按钮切换显示模式（重启 VM 生效）。默认「稳定 simplefb」不依赖驱动；装了 mesa-guest.deb（Mesa Turnip + virtio-gpu 驱动）后可切「GPU 3D·DRM」开 3D 加速。GPU 起不来会自动回退，不影响启动。",
            "⑫ 运行环境" to "仅高通骁龙 + Gunyah 设备支持；右上角 ⚙ 查看设备/工具链状态。",
            "⑬ openKylin 修复" to "openKylin（开放麒麟）内核在 Gunyah 下需注入一次兼容参数才能正常启动。选中该系统后，「使用说明」同一行右侧出现红色「⚙ 修复」按钮——点它一次（首次安装修 ISO、从盘启动修系统盘），修好后按钮自动消失、以后无需再点；若首次启动黑屏/卡住，先点此按钮再启动。其余系统无需修复。",
            "⑭ 自定义配置" to "右上角 ⚙ 设置页里打开「虚拟机自定义配置」开关，会弹出配置窗：CPU 1-8 核、运行内存 2048-8192MB 可用长条滑动调节，另有虚拟网卡、虚拟声卡、触摸直通、启动后自动全屏、优先引导（硬盘/光盘）。点「确定」保存（下次启动生效），点「取消」丢弃本次改动并关闭开关。默认关闭=自动配置（openKylin 会强制 4 核）；嫌默认卡就开启手动多分几个核心/内存。",
            "⑮ VNC 桌面" to "右上角 ⚙ 设置页里打开「启用 VNC 桌面」开关，重启 VM 后生效：虚拟机的画面会通过 VNC 对外提供。本机可用 VNC 客户端连 127.0.0.1:5905；同一 WiFi 下的电脑/其他手机可连「手机IP:5905」远程查看操作（手机IP 在 WiFi 设置里看）。默认关闭=用原生显示（本机直接看画面）。注意：开启后本机屏幕不再直接显示画面，需靠 VNC 客户端观看；开关状态会持久保存，点「启动」不会被自动关闭，不用了就关掉开关并重启 VM 恢复原生显示。",
        )
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = rounded(C_PANEL, 20f, C_LINE)
            setPadding((18 * d).toInt(), (16 * d).toInt(), (18 * d).toInt(), (8 * d).toInt())
            addView(TextView(this@LinuxHomeActivity).apply {
                text = "AndnuxVM 使用说明"; textSize = 17f; setTextColor(C_TXT)
                typeface = FONT_BOLD
                setPadding(0, 0, 0, (10 * d).toInt())
            })
            for ((i, pair) in lines.withIndex()) {
                addView(TextView(this@LinuxHomeActivity).apply {
                    text = pair.first; textSize = 12.5f; setTextColor(C_CY)
                    typeface = FONT_BOLD
                    setPadding(0, (9 * d).toInt(), 0, 0)
                })
                addView(TextView(this@LinuxHomeActivity).apply {
                    text = pair.second; textSize = 11.5f; setTextColor(C_TXT)
                    setPadding(0, (3 * d).toInt(), 0, 0)
                })
            }
        }
        val scroll = android.widget.ScrollView(this).apply { addView(box) }
        AlertDialog.Builder(this).setView(scroll)
            .setPositiveButton("知道了") { dialog, _ -> dialog.dismiss() }
            .setCancelable(true)
            .show()
    }

    // ---------------- Windows 页使用说明弹框 ----------------
    private fun showWinHelpDialog() {
        val d = resources.displayMetrics.density
        val lines = listOf(
            "① 准备三样东西" to "底部 Windows 页需要：① PE 启动盘镜像（.img/.qcow2，可点「导入」选本地）；② Win11 安装光盘 ISO（点「下载」走官方 ARM 版，或点「导入」选本地 ISO）；③ 系统盘 C 盘（点「新建」建空白盘，或「导入」现成成品镜像）。",
            "② 启动模式（三选一）" to "中间「启动模式」卡片可点选切换，共三种：①「PE 装系统」=PE盘+光盘+系统盘，走 PE 桌面装系统；②「系统盘直启」=直接进已装好的 Windows；③「ISO 光盘启动」=从 ISO 光盘直接引导（安装盘/PE光盘均可）。选中项高亮，切换后点大按钮即按该模式启动。",
            "③ 首次装系统" to "选「PE 装系统」，三盘齐备后点大按钮「从 PE 启动装系统」——只会从 PE 盘引导（ISO 安装源会自动挂成光驱数据盘、不抢启动）。进 PE 桌面后用安装器把 Win11 装到系统盘，装完系统盘里就有了 Windows。",
            "④ 以后日常启动" to "系统装好后切到「系统盘直启」，点大按钮直接进 Windows；想从光盘装系统/进 PE 时切到「ISO 光盘启动」即可，不用重装。",
            "⑤ 原生显示-键盘" to "从屏幕左边缘按住停留 1.5 秒 → 弹出内置键盘。键盘工具条可切输入模式/旋转/光标/上锁。",
            "⑥ 原生显示-鼠标" to "默认触摸板：单指滑动=移光标、轻点=左键、长按=右键、双指滑动=滚轮、双指轻点=唤起输入法、三指轻点=右键。",
            "⑦ 下载 Win11 ISO" to "点光盘行「下载」→ 选版本 → 连接微软服务签发直链后 16 线程下载，灵动岛/圆环同步进度。下载需联网（可能要海外出口），失败可点「导入」用自己下好的 ISO。",
            "⑧ 备份/恢复" to "系统盘行点「备份恢复」：备份=把装好的 Windows 系统盘打包成 vmpkg（存 /sdcard/AndnuxVM/backups，可分享/换机）；恢复=选 vmpkg 解包还原成系统盘并设为当前盘。装好系统后建议先备份一份。",
            "⑨ GPU 显示" to "「启动模式」卡片标题行右侧的「稳定/GPU 3D」按钮切换显示模式（重启 VM 生效）。默认「稳定 simplefb」不依赖驱动；Windows ARM 暂无现成整合显卡驱动，切「GPU 3D·DRM」需自行在 guest 内装驱动，未装时只有 2D/软件渲染甚至黑屏，会自动回退 stable。",
            "⑩ 运行环境" to "仅高通骁龙 + Gunyah 设备支持，需 ROOT。首次使用先到 Linux 页完成工具链补齐与重启模块。右上角 ⚙ 可查看设备/工具链状态。",
            "⑪ 自定义配置" to "右上角 ⚙ 设置页里打开「虚拟机自定义配置」开关，会弹出配置窗：CPU 1-8 核、运行内存 2048-8192MB 可用长条滑动调节，另有虚拟网卡、虚拟声卡、触摸直通、启动后自动全屏、优先引导（硬盘/光盘）。点「确定」保存（下次启动生效），点「取消」丢弃本次改动并关闭开关。默认关闭=自动配置；需要手动多分配核心/内存时开启。",
            "⑫ VNC 桌面" to "右上角 ⚙ 设置页里打开「启用 VNC 桌面」开关，重启 VM 后生效：Windows 画面通过 VNC 对外提供。本机 VNC 客户端连 127.0.0.1:5905；同一 WiFi 下的电脑/其他手机连「手机IP:5905」可远程查看操作（手机IP 在 WiFi 设置里看）。默认关闭=用原生显示。开启后本机屏幕不再直接显示画面，需靠 VNC 客户端观看；开关状态会持久保存，点「启动」不会被自动关闭，不用了关掉开关并重启 VM 恢复原生显示。",
        )
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = rounded(C_PANEL, 20f, C_LINE)
            setPadding((18 * d).toInt(), (16 * d).toInt(), (18 * d).toInt(), (8 * d).toInt())
            addView(TextView(this@LinuxHomeActivity).apply {
                text = "Windows 使用说明"; textSize = 17f; setTextColor(C_TXT)
                typeface = FONT_BOLD
                setPadding(0, 0, 0, (10 * d).toInt())
            })
            for (pair in lines) {
                addView(TextView(this@LinuxHomeActivity).apply {
                    text = pair.first; textSize = 12.5f; setTextColor(C_CY)
                    typeface = FONT_BOLD
                    setPadding(0, (9 * d).toInt(), 0, 0)
                })
                addView(TextView(this@LinuxHomeActivity).apply {
                    text = pair.second; textSize = 11.5f; setTextColor(C_TXT)
                    setPadding(0, (3 * d).toInt(), 0, 0)
                })
            }
        }
        val scroll = android.widget.ScrollView(this).apply { addView(box) }
        AlertDialog.Builder(this).setView(scroll)
            .setPositiveButton("知道了") { dialog, _ -> dialog.dismiss() }
            .setCancelable(true)
            .show()
    }

    // ---------------- 发行版两级弹框：发行版族 → 版本 ----------------
    private fun showDistroDialog() {
        if (!deviceSupported) {
            NiceToast.makeText(this, "此设备不支持 Gunyah 虚拟化，无法使用", Toast.LENGTH_LONG).show()
            return
        }
        val d = resources.displayMetrics.density
        val fams = LinuxDistros.families
        val list = android.widget.ListView(this).apply {
            divider = GradientDrawable().apply { setColor(C_DIVIDER) }
            dividerHeight = (1 * d).toInt()
            setPadding((12 * d).toInt(), (8 * d).toInt(), (12 * d).toInt(), (8 * d).toInt())
            adapter = object : android.widget.BaseAdapter() {
                override fun getCount() = fams.size
                override fun getItem(p: Int) = fams[p]
                override fun getItemId(p: Int) = p.toLong()
                override fun getView(p: Int, cv: View?, parent: ViewGroup?): View = familyListItem(fams[p])
            }
            setOnItemClickListener { _, _, pos, _ -> showVersionDialog(fams[pos]) }
        }
        val title = buildDialogTitle(
            titleText = "选择 ARM64 镜像",
            subText = "官方源直连 · 16 线程断点续传 · 支持最新版与历史版本",
            showLocal = true,
        )
        val maxListH = (minOf(fams.size * 66, 420) * d).toInt()
        showDistroBox(list, title, maxListH, "发行版均为官方源 · deepin/Ubuntu/Debian 提供多版本")
    }

    /** 第二级：某发行版的版本列表（最新版在前，历史版在后）。 */
    private fun showVersionDialog(family: LinuxDistros.Family) {
        val d = resources.displayMetrics.density
        val versions = LinuxDistros.byFamily(family.id)
        val list = android.widget.ListView(this).apply {
            divider = GradientDrawable().apply { setColor(C_DIVIDER) }
            dividerHeight = (1 * d).toInt()
            setPadding((12 * d).toInt(), (8 * d).toInt(), (12 * d).toInt(), (8 * d).toInt())
            adapter = object : android.widget.BaseAdapter() {
                override fun getCount() = versions.size
                override fun getItem(p: Int) = versions[p]
                override fun getItemId(p: Int) = p.toLong()
                override fun getView(p: Int, cv: View?, parent: ViewGroup?): View = distroListItem(versions[p])
            }
            setOnItemClickListener { _, _, pos, _ -> onDistroPicked(versions[pos]) }
        }
        val title = buildDialogTitle(
            titleText = "${family.name} · 选择版本",
            subText = family.note,
            showLocal = false,
            back = { showDistroDialog() },
        )
        val maxListH = (minOf(versions.size * 72, 440) * d).toInt()
        showDistroBox(list, title, maxListH, "「最新」为官方当前版本 · 其余为历史版本")
    }

    /** 弹窗通用标题行（可选左侧返回箭头、右侧本地镜像按钮）。 */
    private fun buildDialogTitle(
        titleText: String, subText: String, showLocal: Boolean, back: (() -> Unit)? = null,
    ): LinearLayout {
        val d = resources.displayMetrics.density
        return LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding((20 * d).toInt(), (18 * d).toInt(), (20 * d).toInt(), (14 * d).toInt())
            addView(LinearLayout(this@LinuxHomeActivity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                if (back != null) {
                    addView(TextView(this@LinuxHomeActivity).apply {
                        text = "‹"; textSize = 26f; setTextColor(C_CY)
                        setPadding(0, 0, (10 * d).toInt(), 0)
                        setOnClickListener { back() }
                    })
                }
                addView(TextView(this@LinuxHomeActivity).apply {
                    text = titleText; textSize = 17f; setTextColor(C_TXT); typeface = FONT_BOLD
                }, LinearLayout.LayoutParams(0, WRAP, 1f))
                if (showLocal) {
                    // v3.0.86：备份/恢复按钮——与「本地镜像」同一行、放在它前面
                    addView(TextView(this@LinuxHomeActivity).apply {
                        text = "备份恢复 ›"; textSize = 12f; setTextColor(C_VIVID1); typeface = FONT_BOLD
                        setPadding((10 * d).toInt(), (5 * d).toInt(), (10 * d).toInt(), (5 * d).toInt())
                        background = rounded(C_TAG_BG, 8f, C_TAG_LINE)
                        setOnClickListener { showBackupRestoreDialog("linux") }
                    }, LinearLayout.LayoutParams(WRAP, WRAP).apply { rightMargin = (6 * d).toInt() })
                    addView(TextView(this@LinuxHomeActivity).apply {
                        text = "本地镜像 ›"; textSize = 12f; setTextColor(C_CY); typeface = FONT_BOLD
                        setPadding((10 * d).toInt(), (5 * d).toInt(), (10 * d).toInt(), (5 * d).toInt())
                        background = rounded(C_TAG_BG, 8f, C_TAG_LINE)
                        setOnClickListener { pickLocalIso() }
                    })
                }
            }, LinearLayout.LayoutParams(MATCH, WRAP))
            addView(TextView(this@LinuxHomeActivity).apply {
                text = subText; textSize = 10.5f; setTextColor(C_SUB)
                setPadding(0, (4 * d).toInt(), 0, 0)
            })
        }
    }

    /** 把标题+列表+脚注装进统一白色圆角弹窗并显示。 */
    private fun showDistroBox(list: android.widget.ListView, title: View, maxListH: Int, foot: String) {
        runCatching { distroDialog?.dismiss() }
        val d = resources.displayMetrics.density
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = rounded(C_PANEL, 24f, C_LINE)
            addView(title)
            addView(list, LinearLayout.LayoutParams(MATCH, maxListH))
            addView(TextView(this@LinuxHomeActivity).apply {
                text = foot
                textSize = 9.5f; setTextColor(C_FAINT); gravity = Gravity.CENTER
                setPadding((12 * d).toInt(), (12 * d).toInt(), (12 * d).toInt(), (14 * d).toInt())
            })
        }
        val dialog = AlertDialog.Builder(this).setView(box).setCancelable(true).create()
        dialog.window?.setBackgroundDrawable(GradientDrawable().apply { setColor(Color.TRANSPARENT) })
        dialog.window?.setDimAmount(0.35f)
        distroDialog = dialog
        dialog.show()
    }

    /** 第一级列表项：发行版族长条。 */
    /** 发行版官方 logo 资源（drawable-nodpi 内的彩色图标）。 */
    private fun distroLogoRes(familyId: String): Int = when (familyId) {
        "ubuntu" -> R.drawable.distro_ubuntu
        "debian" -> R.drawable.distro_debian
        "deepin" -> R.drawable.distro_deepin
        "openkylin" -> R.drawable.distro_openeuler
        "openeuler" -> R.drawable.distro_openeuler
        "fedora" -> R.drawable.distro_fedora
        "kali" -> R.drawable.distro_kali
        "arch" -> R.drawable.distro_arch
        else -> R.drawable.distro_ubuntu
    }

    /** 生成一个承载发行版 logo 的 ImageView（彩色官方图标，居中留白）。 */
    private fun logoView(familyId: String): ImageView {
        val d = resources.displayMetrics.density
        return ImageView(this).apply {
            setImageResource(distroLogoRes(familyId))
            scaleType = ImageView.ScaleType.FIT_CENTER
            contentDescription = familyId
            layoutParams = LinearLayout.LayoutParams((38 * d).toInt(), (38 * d).toInt())
        }
    }

    private fun familyListItem(family: LinuxDistros.Family): View {
        val d = resources.displayMetrics.density
        val logo = logoView(family.id)
        val cnt = LinuxDistros.byFamily(family.id).size
        val mid = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_VERTICAL
            addView(TextView(this@LinuxHomeActivity).apply {
                text = family.name; textSize = 14f; setTextColor(C_TXT); typeface = FONT_BOLD
                maxLines = 1
            })
            addView(TextView(this@LinuxHomeActivity).apply {
                text = family.note; textSize = 9.5f; setTextColor(C_SUB)
                maxLines = 1; ellipsize = TextUtils.TruncateAt.END
                setPadding(0, (3 * d).toInt(), 0, 0)
            })
            layoutParams = LinearLayout.LayoutParams(0, WRAP, 1f).apply { leftMargin = (12 * d).toInt() }
        }
        val right = TextView(this).apply {
            text = "$cnt 版本 ›"; textSize = 10.5f; setTextColor(C_CY); gravity = Gravity.END or Gravity.CENTER_VERTICAL
        }
        return LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(Color.TRANSPARENT)
            setPadding((14 * d).toInt(), (12 * d).toInt(), (14 * d).toInt(), (12 * d).toInt())
            addView(logo); addView(mid)
            addView(right, LinearLayout.LayoutParams(WRAP, WRAP).apply { leftMargin = (8 * d).toInt() })
            layoutParams = android.widget.AbsListView.LayoutParams(MATCH, WRAP)
        }
    }

    // ==================== v3.0.87：显示模式（GPU 3D·DRM / 稳定 simplefb）====================
    /** 当前显示模式：linux 用 sp，win 用 wsp；默认稳定 simplefb。 */
    private fun displayModeOf(target: String): String {
        val raw = if (target == "win") (wsp.getString(W_DISPLAY_MODE, "simplefb") ?: "simplefb")
                  else (sp.getString(K_DISPLAY_MODE, "simplefb") ?: "simplefb")
        return if (raw == "iosdrm") "iosdrm" else "simplefb"
    }

    /** 显示模式按钮文字：稳定 / GPU 3D。 */
    private fun displayModeLabel(target: String): String =
        if (displayModeOf(target) == "iosdrm") "GPU 3D" else "稳定"

    /** 按所选显示模式给 Config 生成 displayMode/gpu 参数（三处启动配置共用）。 */
    private fun GunyahManager.Config.applyDisplayMode(target: String) {
        if (displayModeOf(target) == "iosdrm") {
            displayMode = "iosdrm"; gpu = true
        } else {
            displayMode = "simplefb"; gpu = false
        }
    }

    /** 点击 GPU 按钮：弹出 iOS27 风格两档切换弹窗。 */
    private fun showDisplayModeDialog(target: String) {
        val d = resources.displayMetrics.density
        val pad = { v: Int -> (v * d).toInt() }
        val isWin = target == "win"
        val cur = displayModeOf(target)
        var dialog: AlertDialog? = null

        val title = TextView(this).apply {
            text = "显示模式"; textSize = 18f; setTextColor(C_TXT); typeface = FONT_BOLD
        }
        val desc = TextView(this).apply {
            text = "选择 VM 的显示输出方式（重启 VM 生效）：\n" +
                   "• 稳定 simplefb：固件帧缓冲，不依赖系统显卡驱动，最稳，推荐日常。\n" +
                   "• GPU 3D·DRM：3D 加速通路，需在系统内装好显卡驱动才生效。\n\n" +
                   (if (isWin)
                       "⚠ Windows ARM 暂无现成整合驱动，未装时只有 2D/软件渲染或黑屏，会自动回退 simplefb。"
                       else
                       "💡 Linux 装 mesa-guest.deb（Mesa Turnip + virtio-gpu 驱动）后即可开启 3D。") +
                   "\nGPU 起不来会自动逐级回退，不影响稳定启动。"
            textSize = 11.5f; setTextColor(C_SUB); setLineSpacing(2f, 1.25f)
            setPadding(0, pad(10), 0, 0)
        }
        fun option(label: String, sub: String, value: String) = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val active = cur == value
            background = rounded(if (active) C_TAG_BG else C_TRACK, 14f,
                if (active) C_VIVID1 else C_LINE)
            setPadding(pad(14), pad(12), pad(14), pad(12))
            isClickable = true
            setOnClickListener {
                if (target == "win") wsp.edit().putString(W_DISPLAY_MODE, value).apply()
                else sp.edit().putString(K_DISPLAY_MODE, value).apply()
                dialog?.dismiss()
                refreshDisplayButtons()
                NiceToast.makeText(this@LinuxHomeActivity,
                    "显示模式已切换为：${if (value == "iosdrm") "GPU 3D·DRM" else "稳定 simplefb"}（重启 VM 生效）",
                    Toast.LENGTH_SHORT).show()
            }
            addView(TextView(this@LinuxHomeActivity).apply {
                text = label + (if (active) "  ✓" else ""); textSize = 13.5f
                setTextColor(if (active) C_VIVID1 else C_TXT); typeface = FONT_BOLD
            }, LinearLayout.LayoutParams(MATCH, WRAP))
            addView(TextView(this@LinuxHomeActivity).apply {
                text = sub; textSize = 10f; setTextColor(C_SUB)
                setPadding(0, pad(4), 0, 0)
            }, LinearLayout.LayoutParams(MATCH, WRAP))
        }
        val opts = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, pad(14), 0, 0)
            addView(option("稳定 simplefb", "固件帧缓冲 · 不依赖驱动 · 最稳", "simplefb"))
            addView(option("GPU 3D·DRM", "3D 加速 · 需系统内装显卡驱动", "iosdrm"),
                LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = pad(10) })
        }
        val cancel = TextView(this).apply {
            text = "取消"; textSize = 13f; setTextColor(C_SUB); typeface = FONT_BOLD
            gravity = Gravity.CENTER; setPadding(0, pad(14), 0, 0); isClickable = true
            setOnClickListener { dialog?.dismiss() }
        }
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = rounded(C_PANEL, 22f, C_LINE)
            setPadding(pad(20), pad(18), pad(20), pad(12))
            addView(title); addView(desc); addView(opts)
            addView(cancel, LinearLayout.LayoutParams(MATCH, WRAP))
        }
        dialog = AlertDialog.Builder(this).setView(box).setCancelable(true).create().also {
            it.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            it.show()
        }
    }

    /** 刷新两处 GPU 按钮文字（切换后调用）。 */
    private fun refreshDisplayButtons() {
        linuxGpuBtn?.text = displayModeLabel("linux")
        winGpuBtn?.text = displayModeLabel("win")
    }

    // ==================== v3.0.86：vmpkg 备份 / 恢复镜像 ====================
    // 复用 gunyahVM 的 VmpkgPacker/VmpkgExtractor（ZSTD 格式，兼容官方），
    // Linux 与 Windows 两个模式共用：备份成品盘→vmpkg，恢复 vmpkg→成品盘并设为当前系统盘。

    /** 备份/恢复统一入口：target=linux 时操作 Linux 安装盘，win 时操作 Windows 系统盘。 */
    private fun showBackupRestoreDialog(target: String) {
        backupTarget = target
        val d = resources.displayMetrics.density
        val pad = { v: Int -> (v * d).toInt() }
        val isWin = target == "win"
        val curDisk = if (isWin) (wsp.getString(W_SYS, "") ?: "") else (sp.getString(K_TARGET, "") ?: "")
        val curName = if (curDisk.isNotBlank()) java.io.File(curDisk).name else "未设置"

        var dialog: AlertDialog? = null
        val title = TextView(this).apply {
            text = "备份 / 恢复镜像"; textSize = 18f; setTextColor(C_TXT); typeface = FONT_BOLD
        }
        val sub = TextView(this).apply {
            text = if (isWin) "Windows 系统盘 · 当前：$curName"
                   else "Linux 安装盘 · 当前：$curName"
            textSize = 11f; setTextColor(C_SUB); setPadding(0, pad(6), 0, 0)
        }
        val desc = TextView(this).apply {
            text = "备份：把成品系统盘打包成 vmpkg（ZSTD 压缩，可分享/转移）。\n" +
                   "恢复：把 vmpkg 解包还原成系统盘并设为当前启动盘。"
            textSize = 11.5f; setTextColor(C_SUB); setLineSpacing(2f, 1.2f)
            setPadding(0, pad(12), 0, 0)
        }
        fun actionBtn(label: String, subTxt: String, click: () -> Unit) = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = whiteBtn(14f)
            setPadding(pad(14), pad(12), pad(14), pad(12))
            isClickable = true
            setOnClickListener { click() }
            addView(TextView(this@LinuxHomeActivity).apply {
                text = label; textSize = 14f; setTextColor(C_TXT); typeface = FONT_BOLD; gravity = Gravity.CENTER
            }, LinearLayout.LayoutParams(MATCH, WRAP))
            addView(TextView(this@LinuxHomeActivity).apply {
                text = subTxt; textSize = 10f; setTextColor(C_SUB); gravity = Gravity.CENTER
                setPadding(0, pad(4), 0, 0)
            }, LinearLayout.LayoutParams(MATCH, WRAP))
        }
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, pad(16), 0, 0)
            addView(actionBtn("备份当前系统", "打包为 vmpkg") { dialog?.dismiss(); startBackup() }, LinearLayout.LayoutParams(0, WRAP, 1f).apply { rightMargin = pad(6) })
            addView(actionBtn("恢复镜像", "解包 vmpkg") { dialog?.dismiss(); startRestore() }, LinearLayout.LayoutParams(0, WRAP, 1f).apply { leftMargin = pad(6) })
        }
        val cancel = TextView(this).apply {
            text = "取消"; textSize = 13f; setTextColor(C_SUB); typeface = FONT_BOLD
            gravity = Gravity.CENTER; setPadding(0, pad(12), 0, 0); isClickable = true
            setOnClickListener { dialog?.dismiss() }
        }
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = rounded(C_PANEL, 22f, C_LINE)
            setPadding(pad(20), pad(18), pad(20), pad(12))
            addView(title); addView(sub); addView(desc); addView(row)
            addView(cancel, LinearLayout.LayoutParams(MATCH, WRAP))
        }
        dialog = AlertDialog.Builder(this).setView(box).setCancelable(true).create().also {
            it.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            it.show()
        }
    }

    /** 触发备份：若当前盘已设置则直接用它打包，否则打开内嵌文件管理选成品盘。 */
    private fun startBackup() {
        val curDisk = if (backupTarget == "win") (wsp.getString(W_SYS, "") ?: "")
                      else (sp.getString(K_TARGET, "") ?: "")
        if (curDisk.isNotBlank() && java.io.File(curDisk).exists()) {
            doBackupToVmpkg(curDisk)
        } else {
            NiceToast.makeText(this, "请选择要备份的成品系统盘（qcow2/raw）", Toast.LENGTH_SHORT).show()
            runCatching {
                startActivityForResult(Intent(this, FilePickerActivity::class.java).putExtra("title", "选择要备份的成品系统盘"), REQ_BK_PICK)
            }.onFailure { NiceToast.makeText(this, "无法打开文件管理：${it.message}", Toast.LENGTH_LONG).show() }
        }
    }

    /** 触发恢复：打开内嵌文件管理选 vmpkg 备份包。 */
    private fun startRestore() {
        runCatching {
            startActivityForResult(Intent(this, FilePickerActivity::class.java).putExtra("title", "选择 vmpkg 备份镜像"), REQ_RESTORE_PICK)
        }.onFailure { NiceToast.makeText(this, "无法打开文件管理：${it.message}", Toast.LENGTH_LONG).show() }
    }

    /** iOS27 风格的进度弹窗，供打包/解包共用。 */
    private fun showVmpkgProgress(titleTxt: String): Pair<AlertDialog, Pair<ProgressBar, TextView>> {
        val d = resources.displayMetrics.density
        val pad = { v: Int -> (v * d).toInt() }
        val pb = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply { max = 100; progress = 0 }
        val status = TextView(this).apply { text = "准备中…"; textSize = 12f; setTextColor(C_SUB); setPadding(0, pad(10), 0, 0) }
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = rounded(C_PANEL, 22f, C_LINE)
            setPadding(pad(20), pad(20), pad(20), pad(18))
            minimumWidth = pad(280)
            addView(TextView(this@LinuxHomeActivity).apply {
                text = titleTxt; textSize = 16f; setTextColor(C_TXT); typeface = FONT_BOLD
            })
            addView(pb, LinearLayout.LayoutParams(MATCH, pad(10)).apply { topMargin = pad(16) })
            addView(status)
        }
        val dialog = AlertDialog.Builder(this).setView(card).setCancelable(false).create().also {
            it.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            it.show()
        }
        return dialog to (pb to status)
    }

    /** 打包成品盘为 vmpkg：落盘到 /sdcard/AndnuxVM/backups/，后台线程 + 进度弹窗。 */
    private fun doBackupToVmpkg(src: String) {
        val ui = Handler(Looper.getMainLooper())
        val name = java.io.File(src).name
        val (dialog, views) = showVmpkgProgress("备份为 vmpkg")
        Thread {
            val outDir = "/sdcard/AndnuxVM/backups"
            val outName = name.substringBeforeLast('.') + ".vmpkg"
            val result = com.gunyah.andnuxvm.core.VmpkgPacker.pack(
                src, "$outDir/$outName", name, filesDir.absolutePath
            ) { pct, text ->
                ui.post {
                    if (!dialog.isShowing) return@post
                    views.first.progress = pct.coerceIn(0, 100)
                    views.second.text = text
                }
            }
            ui.post {
                runCatching { if (dialog.isShowing) dialog.dismiss() }
                if (!result.ok) {
                    NiceToast.makeText(this, result.message, Toast.LENGTH_LONG).show()
                    return@post
                }
                val mb = result.size / 1024 / 1024
                NiceToast.makeText(this, "备份完成：${java.io.File(result.outPath).name}（${mb}MB）\n${result.outPath}", Toast.LENGTH_LONG).show()
            }
        }.start()
    }

    /** 解包 vmpkg 还原为系统盘，并按 backupTarget 设为当前启动盘。 */
    private fun doRestoreFromVmpkg(src: String) {
        val ui = Handler(Looper.getMainLooper())
        val (dialog, views) = showVmpkgProgress("恢复镜像")
        Thread {
            val destDir = "/sdcard/AndnuxVM/disks"
            val result = com.gunyah.andnuxvm.core.VmpkgExtractor.extract(
                src, destDir, filesDir.absolutePath
            ) { pct, text ->
                ui.post {
                    if (!dialog.isShowing) return@post
                    views.first.progress = pct.coerceIn(0, 100)
                    views.second.text = text
                }
            }
            ui.post {
                runCatching { if (dialog.isShowing) dialog.dismiss() }
                if (!result.ok) {
                    NiceToast.makeText(this, result.message, Toast.LENGTH_LONG).show()
                    return@post
                }
                val main = result.mainDisk
                if (main.isBlank() || !java.io.File(main.replace("/sdcard/", "/data/media/0/")).exists()) {
                    NiceToast.makeText(this, "vmpkg 里没有可用的磁盘镜像", Toast.LENGTH_LONG).show()
                    return@post
                }
                com.gunyah.andnuxvm.core.VmpkgExtractor.fixOwnership(main)
                if (backupTarget == "win") {
                    wsp.edit().putString(W_SYS, main).apply()
                    refreshWindowsUi()
                } else {
                    sp.edit().putString(K_TARGET, main).apply()
                    sp.edit().remove(K_OK_FIXED_DISK).remove(K_BOOTED).apply()
                    current = null
                    setPhase(Phase.READY)
                    refreshFixButton()
                }
                NiceToast.makeText(this, "已恢复并设为当前系统盘：${java.io.File(main).name}", Toast.LENGTH_LONG).show()
            }
        }.start()
    }

    /** 打开内嵌文件管理选择本地 ISO（不走系统 SAF）。 */
    private fun pickLocalIso() {
        runCatching { distroDialog?.dismiss() }
        distroDialog = null
        runCatching {
            startActivityForResult(Intent(this, FilePickerActivity::class.java), REQ_LOCAL_ISO)
        }.onFailure {
            NiceToast.makeText(this, "无法打开文件管理：${it.message}", Toast.LENGTH_LONG).show()
        }
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        // v3.0.86：vmpkg 备份/恢复——选成品盘打包 / 选备份包解包
        if (requestCode == REQ_BK_PICK || requestCode == REQ_RESTORE_PICK) {
            if (resultCode != RESULT_OK) return
            val vpath = data?.getStringExtra(FilePickerActivity.EXTRA_PATH) ?: return
            val vf = java.io.File(vpath)
            if (!vf.exists()) { NiceToast.makeText(this, "文件不存在：$vpath", Toast.LENGTH_LONG).show(); return }
            if (requestCode == REQ_BK_PICK) doBackupToVmpkg(vpath) else doRestoreFromVmpkg(vpath)
            return
        }
        // v3.0.68：Windows 页三盘导入（PE/光盘/系统盘）
        if (requestCode in setOf(REQ_W_PE, REQ_W_ISO, REQ_W_SYS)) {
            if (resultCode != RESULT_OK) return
            val wpath = data?.getStringExtra(FilePickerActivity.EXTRA_PATH) ?: return
            val wf = java.io.File(wpath)
            if (!wf.exists()) { NiceToast.makeText(this, "文件不存在：$wpath", Toast.LENGTH_LONG).show(); return }
            val key = when (requestCode) {
                REQ_W_PE -> W_PE; REQ_W_ISO -> W_ISO; REQ_W_SYS -> W_SYS; else -> W_PE
            }
            val label = when (requestCode) {
                REQ_W_PE -> "PE 启动盘"; REQ_W_ISO -> "安装光盘"; else -> "系统盘"
            }
            wsp.edit().putString(key, wf.absolutePath).apply()
            refreshWindowsUi()
            NiceToast.makeText(this, "$label 已选择：${wf.name}", Toast.LENGTH_LONG).show()
            return
        }
        if (requestCode != REQ_LOCAL_ISO || resultCode != RESULT_OK) return
        val path = data?.getStringExtra(FilePickerActivity.EXTRA_PATH) ?: return
        val f = java.io.File(path)
        if (!f.exists()) {
            NiceToast.makeText(this, "镜像文件不存在：$path", Toast.LENGTH_LONG).show()
            return
        }
        sp.edit().putString(K_ISO, f.absolutePath).putString(K_DISTRO, "local").apply()
        // v3.0.65：本地重选 ISO 同样作废旧修复/引导标记，确保修复按钮重新出现。
        sp.edit().remove(K_OK_FIXED_ISO).remove(K_BOOTED).apply()
        current = null
        metaName.text = f.name
        setPhase(Phase.READY)
        refreshFixButton()
        NiceToast.makeText(this, "已选择本地镜像：${f.name}", Toast.LENGTH_LONG).show()
        // v3.0.64：本地导入的 openKylin ISO 同样提示修复按钮用法（文件名兜底识别）。
        if (f.name.contains("openkylin", ignoreCase = true)) {
            showOpenKylinTipOnce("local_${f.name}")
        }
    }

    /** 本地是否已存在该发行版的 ISO（或多选记录指向它）。 */
    private fun isoDownloaded(distro: LinuxDistros.Distro): Boolean {
        val f = File(LinuxDistros.PUBLIC_ISO_DIR, distro.fileName)
        return f.exists() || sp.getString(K_ISO, "")?.endsWith(distro.fileName) == true
    }

    private fun distroListItem(distro: LinuxDistros.Distro): View {
        val d = resources.displayMetrics.density
        val downloaded = isoDownloaded(distro)
        val logo = logoView(distro.family)
        // 中间：名称 + 版本·简介
        val mid = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_VERTICAL
            addView(TextView(this@LinuxHomeActivity).apply {
                text = "${distro.name}  ${distro.edition}"; textSize = 13f
                setTextColor(C_TXT); typeface = FONT_BOLD
                maxLines = 1; ellipsize = TextUtils.TruncateAt.END
            })
            addView(TextView(this@LinuxHomeActivity).apply {
                text = if (distro.latest) "● ${distro.badge} · ${distro.note}" else "${distro.badge} · ${distro.note}"
                textSize = 9.5f
                setTextColor(if (distro.latest) C_OK else C_SUB)
                maxLines = 1; ellipsize = TextUtils.TruncateAt.END
                setPadding(0, (3 * d).toInt(), 0, 0)
            })
            layoutParams = LinearLayout.LayoutParams(0, WRAP, 1f).apply { leftMargin = (12 * d).toInt() }
        }
        // 右侧：大小 + 下载箭头
        val right = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER or Gravity.END
            addView(TextView(this@LinuxHomeActivity).apply {
                text = distro.sizeLabel; textSize = 10.5f; setTextColor(C_CY); typeface = FONT_BOLD
            })
            addView(TextView(this@LinuxHomeActivity).apply {
                text = if (downloaded) "已下载 ✓" else "下载 ›"
                textSize = 9.5f
                setTextColor(if (downloaded) C_OK else C_SUB)
                gravity = Gravity.END
                setPadding(0, (3 * d).toInt(), 0, 0)
            })
        }
        // 横向长条：无独立卡片背景，靠 ListView 分隔线分隔
        return LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(Color.TRANSPARENT)
            setPadding((14 * d).toInt(), (12 * d).toInt(), (14 * d).toInt(), (12 * d).toInt())
            addView(logo)
            addView(mid)
            addView(right, LinearLayout.LayoutParams(WRAP, WRAP).apply { leftMargin = (8 * d).toInt() })
            layoutParams = android.widget.AbsListView.LayoutParams(MATCH, WRAP)
        }
    }

    private fun onDistroPicked(distro: LinuxDistros.Distro) {
        runCatching { distroDialog?.dismiss() }
        distroDialog = null
        // 无直链的说明项（如 Arch ARM）：仅提示，不进入下载
        if (distro.url.isBlank()) {
            AlertDialog.Builder(this).setTitle("${distro.name} ${distro.edition}")
                .setMessage(distro.note)
                .setPositiveButton("知道了", null).show()
            return
        }
        current = distro
        // v3.0.64：选中 openKylin 时明确提示修复用法——否则别人不知道「⚙ 修复」按钮干什么。
        // 每次新选 openKylin 发行版弹一次（K_OK_TIP_SHOWN 记录是哪一个，避免下载/进度刷新重复弹）。
        if (distro.family.equals("openkylin", ignoreCase = true) || distro.id == "openkylin_3sp1") {
            showOpenKylinTipOnce(distro.id)
        }
        if (isoDownloaded(distro)) {
            useExistingIso(distro)
        } else {
            setPhase(Phase.DOWNLOADING)
            LinuxIsoDownloadService.start(this, distro.url, distro.fileName, distro.id, "${distro.name} ${distro.edition}")
        }
    }

    /**
     * v3.0.64：选择 openKylin 时提示「修复」按钮的用法。
     * 同一发行版只弹一次（记住 id；换版本/重装会再提醒），不影响下载/启动流程。
     */
    private fun showOpenKylinTipOnce(distroId: String) {
        if (sp.getString(K_OK_TIP_SHOWN, "") == distroId) return
        sp.edit().putString(K_OK_TIP_SHOWN, distroId).apply()
        showStyledConfirm(
            "openKylin 使用提示",
            "openKylin 内核在 Gunyah 下需注入一次兼容参数才能正常启动。\n\n" +
                "选好发行版后，首页底部「使用说明」同一行右侧会出现「修复」按钮——" +
                "点它一次即可（首次安装修 ISO、从盘启动修系统盘）。修好后按钮自动消失，以后无需再点，启动也快。\n\n" +
                "若首次启动黑屏/卡住，请先点该按钮再启动。",
            "知道了", false, "ⓘ",
        ) { /* 仅提示，无后续动作 */ }
    }

    // ---------------- 状态机 ----------------
    private fun setPhase(p: Phase) {
        phase = p
        // 下载态统一隐藏底部状态行（进度只在环形圈显示，避免重复）；其余状态恢复
        if (::toolStatus.isInitialized) {
            toolStatus.visibility = if (p == Phase.TOOLCHAIN_DL) View.GONE else View.VISIBLE
        }
        // RUNNING 态主按钮已是「停止虚拟机」，隐藏从盘启动/停止快捷行，避免出现两个「停止」入口
        if (::quickRow.isInitialized) {
            quickRow.visibility = if (p == Phase.RUNNING) View.GONE else View.VISIBLE
        }
        // v3.0.67：从"修复完成/失败"态恢复时，清掉修复态残留的转圈与绿/红文字色
        if (::ring.isInitialized) {
            ring.indeterminate = false
            ringState.setTextColor(C_TXT)   // v3.0.80：近黑状态字
            ringSub.setTextColor(C_SUB)
        }
        when (p) {
            Phase.IDLE -> {
                ring.progress = 0f; ring.invalidate()
                ringIcon.visibility = View.VISIBLE; ringIcon.text = "◈"; ringIcon.setTextColor(C_CY)
                ringPct.visibility = View.GONE
                ringState.text = "准备就绪"
                ringSub.text = "点下方镜像卡片下载或导入系统"
                metaName.text = "在线镜像下载/导入本地镜像"
                metaPick.text = "选择 ›"
                metaHint.text = ""
                metaHint.visibility = View.GONE
                primaryBtn.visibility = View.GONE
                updateSteps(0)
            }
            Phase.TOOLCHAIN_DL -> {
                ringIcon.visibility = View.GONE
                metaHint.visibility = View.GONE
                ringPct.visibility = View.VISIBLE
                ringState.text = "正在下载工具链"
                ringSub.text = "内核模块 · crosvm · 固件（通知栏同步进度）"
                metaPick.text = "准备中 ›"
                primaryBtn.visibility = View.GONE
                updateSteps(0)
            }
            Phase.NEED_REBOOT -> {
                ring.progress = 100f; ring.invalidate()
                ringIcon.visibility = View.VISIBLE; ringIcon.text = "↻"; ringIcon.setTextColor(C_CY)
                ringPct.visibility = View.GONE
                ringState.text = "需重启手机"
                ringSub.text = "点圆环立即重启 · 或点下方按钮（重启后内核模块才生效）"
                metaPick.text = "待重启 ›"
                metaHint.visibility = View.GONE
                primaryBtn.visibility = View.VISIBLE
                primaryBtn.text = "我已重启，继续"
                primaryBtn.setTextColor(C_BTN_TXT)
                primaryBtn.background = whiteBtn(18f)
                updateSteps(0)
            }
            Phase.POOL_SETUP -> {
                val targetGB = GunyahManager.poolTargetPagesByRam() * 2 / 1024
                ring.progress = 100f; ring.invalidate()
                ringIcon.visibility = View.VISIBLE; ringIcon.text = "◈"; ringIcon.setTextColor(C_CY)
                ringPct.visibility = View.GONE
                ringState.text = "大页池待设置"
                ringSub.text = "点圆环设置 ${targetGB}G 池并重启 · 大内存系统必需"
                metaPick.text = "待设置 ›"
                metaHint.visibility = View.GONE
                primaryBtn.visibility = View.VISIBLE
                primaryBtn.text = "设置 ${targetGB}G 池并重启"
                primaryBtn.setTextColor(C_BTN_TXT)
                primaryBtn.background = whiteBtn(18f)
                updateSteps(0)
            }
            Phase.UNSUPPORTED -> {
                ring.progress = 0f; ring.invalidate()
                ringIcon.visibility = View.VISIBLE; ringIcon.text = "⚠"; ringIcon.setTextColor(C_DANGER)
                ringPct.visibility = View.GONE
                ringState.text = "此设备不支持"
                ringSub.text = "未检测到 Gunyah 虚拟化支持，无法使用（需高通骁龙机型）"
                metaName.text = "设备不兼容"
                metaPick.text = "×"
                metaHint.visibility = View.GONE
                primaryBtn.visibility = View.GONE
                updateSteps(0)
            }
            Phase.DOWNLOADING -> {
                ringIcon.visibility = View.GONE
                metaHint.visibility = View.GONE
                ringPct.visibility = View.VISIBLE
                ringState.text = "正在下载镜像"
                ringSub.text = "${current?.name ?: ""} · 官方源直连"
                metaPick.text = "更换 ›"
                primaryBtn.visibility = View.VISIBLE
                primaryBtn.text = "取消下载"
                primaryBtn.setTextColor(C_DANGER)
                primaryBtn.background = whiteBtn(18f)
                updateSteps(1)
            }
            Phase.READY -> {
                ring.progress = 100f; ring.invalidate()
                ringIcon.visibility = View.VISIBLE; ringIcon.text = "✓"; ringIcon.setTextColor(C_CY)
                ringPct.visibility = View.GONE
                ringState.text = "镜像已就绪"
                ringSub.text = "校验通过，可开始安装"
                metaPick.text = "更换 ›"
                val targetPath = sp.getString(K_TARGET, "") ?: ""
                val targetName = targetPath.takeIf { it.isNotBlank() }?.let { File(it).name } ?: ""
                val isoPath = sp.getString(K_ISO, "") ?: ""
                val isoName = isoPath.takeIf { it.isNotBlank() }?.let { File(it).name } ?: ""
                metaHint.text = buildString {
                    if (targetName.isNotBlank()) append("安装盘：$targetName\n")
                    if (isoName.isNotBlank()) append("镜像：/sdcard/AndnuxVM/disks/ISO/$isoName")
                }
                metaHint.visibility = if (targetName.isNotBlank() || isoName.isNotBlank()) View.VISIBLE else View.GONE
                primaryBtn.visibility = View.VISIBLE
                primaryBtn.text = "启动光盘安装"
                primaryBtn.setTextColor(C_BTN_TXT)
                primaryBtn.background = whiteBtn(18f)
                updateSteps(2)
            }
            Phase.STARTING -> {
                // 圈内显示已等待秒数；提示固定「正在启动 请稍等...」
                ring.progress = 8f; ring.invalidate()
                ringIcon.visibility = View.GONE
                ringPct.visibility = View.VISIBLE
                ringPct.text = "0s"
                ringState.text = "正在启动 请稍等..."
                ringSub.text = "UEFI 初始化 → 加载系统 → 进入显示器"
                metaPick.text = "更换 ›"
                primaryBtn.visibility = View.VISIBLE
                primaryBtn.text = "取消启动"
                primaryBtn.setTextColor(C_DANGER)
                primaryBtn.background = whiteBtn(18f)
                updateSteps(3)
            }
            Phase.RUNNING -> {
                ring.progress = 100f; ring.invalidate()
                ringIcon.visibility = View.VISIBLE; ringIcon.text = "▶"; ringIcon.setTextColor(C_CY)
                ringPct.visibility = View.GONE
                ringState.text = "虚拟机运行中"
                ringSub.text = "${current?.name ?: "系统"} · ${vmMemoryLabel()}"
                metaPick.text = "更换 ›"
                primaryBtn.visibility = View.VISIBLE
                primaryBtn.text = "停止虚拟机"
                primaryBtn.setTextColor(C_DANGER)
                primaryBtn.background = whiteBtn(18f)
                updateSteps(3)
            }
            Phase.DL_FAILED -> {
                ring.progress = 0f; ring.invalidate()
                ringIcon.visibility = View.VISIBLE; ringIcon.text = "⟳"; ringIcon.setTextColor(C_DANGER)
                ringPct.visibility = View.GONE
                ringState.text = "下载失败"
                ringSub.text = "点圆环或下方按钮重试"
                metaPick.text = "重试 ›"
                metaHint.visibility = View.GONE
                primaryBtn.visibility = View.VISIBLE
                primaryBtn.text = "重试下载"
                primaryBtn.setTextColor(C_BTN_TXT)
                primaryBtn.background = whiteBtn(18f)
                updateSteps(if (failKind == "toolchain") 0 else 1)
            }
        }
        // v3.0.31 修复「夜间模式看不见百分比」：必须在 when(p) 之后恢复 alpha——
        // 之前放在 when 之前，ringPct 此时还是 GONE 被跳过，随后 when 里设为 VISIBLE
        // 但 alpha 仍停在 0（淡出动画留下的），表现为「VISIBLE 却完全透明看不见」。
        // 现在 visibility 已确定，遍历所有可见控件强制恢复不透明。
        if (::ringIcon.isInitialized) {
            listOf(ringIcon, ringPct, ringState, ringSub, primaryBtn, quickRow, metaHint).forEach { v ->
                if (v.visibility == View.VISIBLE && v.alpha != 1f) v.alpha = 1f
            }
        }
        // v3.0.69：去图标——普通状态圈内不显示符号，状态由文字表达（修复反馈的 ✓ 由 exitFixingUi 单独显示，2s 后到此被清除）
        if (::ringIcon.isInitialized) ringIcon.visibility = View.GONE
        // v3.0.80：百分比用近黑字，干净清晰
        ringPct.setTextColor(C_TXT)
        syncHintCard()
        // v3.0.61：openKylin 修复按钮随镜像/系统盘状态显隐
        refreshFixButton()
    }

    /** 安装盘/镜像信息卡跟随内容显隐，避免空卡片。 */
    private fun syncHintCard() {
        if (!::hintCard.isInitialized) return
        val hasText = metaHint.visibility == View.VISIBLE && metaHint.text.isNotBlank()
        hintCard.visibility = if (hasText) View.VISIBLE else View.GONE
    }

    private fun restorePhase() {
        val iso = sp.getString(K_ISO, "") ?: ""
        val booted = sp.getString(K_BOOTED, "") ?: ""
        val did = sp.getString(K_DISTRO, "") ?: ""
        if (did.isNotBlank()) current = LinuxDistros.byId(did)
        if (LinuxIsoDownloadService.running) {
            setPhase(Phase.DOWNLOADING)
        } else if (iso.isNotBlank()) {
            // 本地镜像（K_DISTRO=local 无发行版元数据）：直接显示文件名
            if (did == "local") metaName.text = java.io.File(iso).name
            else current?.let { metaName.text = "${it.name} ${it.edition}" }
            setPhase(if (booted.isNotBlank()) Phase.READY else Phase.READY)
        } else {
            setPhase(Phase.IDLE)
        }
    }

    // ---------------- 环境检测 ----------------
    // ================= v3.0.94：iOS 风格自定义配置控件 =================

    /** iOS 风格拨动开关：青绿=开 / 灰=关，白色圆钮。 */
    private inner class IosSwitch : View(this@LinuxHomeActivity) {
        var checked: Boolean = false
            set(value) { field = value; invalidate() }
        var onToggle: ((Boolean) -> Unit)? = null

        private val dm = resources.displayMetrics.density
        private fun dp(v: Float) = (v * dm).toInt()
        private val trackOn = GradientDrawable().apply { cornerRadius = dp(15f).toFloat(); setColor(C_CY) }
        private val trackOff = GradientDrawable().apply { cornerRadius = dp(15f).toFloat(); setColor(C_TRACK) }
        private val knob = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }

        override fun onMeasure(w: Int, h: Int) {
            setMeasuredDimension(dp(50f), dp(30f))
        }

        override fun onDraw(c: Canvas) {
            super.onDraw(c)
            val w = width; val h = height
            (if (checked) trackOn else trackOff).apply { setBounds(0, 0, w, h); draw(c) }
            val r = dp(12f).toFloat()
            val cx = if (checked) (w - dp(15f)).toFloat() else dp(15f).toFloat()
            c.drawCircle(cx, h / 2f, r, knob)
        }

        override fun onTouchEvent(e: MotionEvent): Boolean {
            if (e.actionMasked == MotionEvent.ACTION_UP) {
                checked = !checked
                onToggle?.invoke(checked)
                performClick()
            }
            return true
        }

        override fun performClick(): Boolean { super.performClick(); return true }
    }

    /** iOS 风格长条滑动：min..max，按 step 吸附，青绿已选段 + 白色圆钮。 */
    private inner class RangeSlider(
        private val min: Int,
        private val max: Int,
        private val step: Int,
    ) : View(this@LinuxHomeActivity) {
        var value: Int = min
            set(v) { field = v.coerceIn(min, max); invalidate() }
        var onValue: ((Int) -> Unit)? = null

        private val dm = resources.displayMetrics.density
        private fun dp(v: Float) = (v * dm).toInt()
        private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = C_TRACK; strokeCap = Paint.Cap.ROUND; strokeWidth = dp(7f).toFloat()
        }
        private val progressPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = C_CY; strokeCap = Paint.Cap.ROUND; strokeWidth = dp(7f).toFloat()
        }
        private val knobPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
        private val knobEdge = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = C_LINE; style = Paint.Style.STROKE; strokeWidth = dp(1.5f).toFloat()
        }

        override fun onMeasure(w: Int, h: Int) {
            setMeasuredDimension(
                if (w == MeasureSpec.EXACTLY) w else dp(240f),
                dp(34f),
            )
        }

        override fun onDraw(c: Canvas) {
            super.onDraw(c)
            val y = height / 2f
            val l = dp(10f).toFloat()
            val r = (width - dp(10f)).toFloat()
            c.drawLine(l, y, r, y, trackPaint)
            val px = l + (r - l) * ((value - min).toFloat() / (max - min).toFloat())
            if (px > l + 1f) c.drawLine(l, y, px, y, progressPaint)
            val rad = dp(9f).toFloat()
            c.drawCircle(px, y, rad, knobPaint)
            c.drawCircle(px, y, rad, knobEdge)
        }

        override fun onTouchEvent(e: MotionEvent): Boolean {
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE -> {
                    parent?.requestDisallowInterceptTouchEvent(true)
                    applyX(e.x)
                }
                MotionEvent.ACTION_UP -> { applyX(e.x); performClick() }
            }
            return true
        }

        private fun applyX(x: Float) {
            val l = dp(10f).toFloat()
            val r = (width - dp(10f)).toFloat()
            if (r <= l) return
            val ratio = ((x - l) / (r - l)).coerceIn(0f, 1f)
            val raw = min + ratio * (max - min)
            val snapped = (Math.round(raw / step.toFloat()) * step).coerceIn(min, max)
            if (snapped != value) { value = snapped; onValue?.invoke(value) }
            invalidate()
        }

        override fun performClick(): Boolean { super.performClick(); return true }
    }

    private fun showEnvDialog() {
        Thread {
            val gunyah = runCatching { GunyahManager.gunyahDevReady() }.getOrDefault(false)
            val tool = runCatching { GunyahManager.checkToolchain(this).ok }.getOrDefault(false)
            ui.post {
                val d = resources.displayMetrics.density
                val pad = { dp: Int -> (dp * d).toInt() }
                // v3.0.99：状态栏实际高度，给全屏页顶部留白，避免内容被状态栏压住
                val statusBarH = runCatching {
                    val id = resources.getIdentifier("status_bar_height", "dimen", "android")
                    if (id > 0) resources.getDimensionPixelSize(id) else 0
                }.getOrDefault(0)
                // v3.1.03：设置页改为叠在 pageRoot 上的全屏覆盖层，复用主界面沉浸式状态栏；
                // 不再用 Dialog（Dialog 有独立 window 边界/阴影，国产 ROM 上必然出现分隔线）。
                fun closeEnv() { pageRoot?.removeView(envOverlay); envOverlay = null }

                // 状态徽章：就绪绿 / 未就绪灰
                fun badge(ok: Boolean): TextView = TextView(this).apply {
                    text = if (ok) "● 就绪" else "○ 未就绪"
                    textSize = 11f
                    setTextColor(if (ok) C_OK else C_FAINT)
                    typeface = FONT_BOLD
                    background = rounded(if (ok) C_TAG_BG else C_TRACK, 9f, if (ok) C_OK else C_LINE)
                    setPadding(pad(9), pad(3), pad(9), pad(3))
                }
                fun statusRow(label: String, ok: Boolean): LinearLayout = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(0, pad(7), 0, pad(7))
                    addView(TextView(this@LinuxHomeActivity).apply {
                        text = label; textSize = 13f; setTextColor(C_TXT)
                    }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                    addView(badge(ok))
                }

                // v3.0.98：去掉包裹内容的白色大卡片 + 顶部图标/标题，内容直接铺在全屏页面上
                val card = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(0, pad(4), 0, 0)
                }

                // 运行状态
                card.addView(TextView(this).apply {
                    text = "运行环境"; textSize = 13f; setTextColor(C_CY); typeface = FONT_BOLD
                })
                card.addView(statusRow("Gunyah 设备", gunyah))
                card.addView(statusRow("工具链（crosvm / 固件）", tool))
                card.addView(TextView(this).apply {
                    text = "首次启动会自动联网补齐工具链与内核模块，需 ROOT + 高通机型。界面主题自动跟随系统深色/浅色。"
                    textSize = 11.5f; setTextColor(C_SUB)
                    setPadding(0, pad(8), 0, pad(4))
                })

                // SSH 终端入口：从宿主机连进 Linux guest 的命令行
                val sshRow = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(0, pad(10), 0, pad(4))
                    isClickable = true
                    setOnClickListener {
                        startActivity(Intent(this@LinuxHomeActivity, SshTerminalActivity::class.java))
                    }
                }
                sshRow.addView(TextView(this).apply {
                    text = "SSH 终端（连接 Linux 虚拟机）"; textSize = 12.5f; setTextColor(C_CY)
                    typeface = FONT_BOLD
                }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                sshRow.addView(TextView(this).apply {
                    text = "打开 ›"; textSize = 11.5f; setTextColor(C_CY)
                })
                card.addView(sshRow)

                // ================= v3.1.09：外部 VNC 桌面开关 =================
                // 打开后 crosvm VNC server 监听 0.0.0.0:5905，本机与局域网设备都能连。
                val vncOn = GunyahManager.loadConfig(this@LinuxHomeActivity).externalVnc
                val vncRow = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(0, pad(10), 0, pad(4))
                }
                val vncTitle = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                }
                vncTitle.addView(TextView(this@LinuxHomeActivity).apply {
                    text = "启用 VNC 桌面（外部可连接）"; textSize = 12.5f; setTextColor(C_TXT)
                }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                val vncSwitch = IosSwitch().apply { checked = vncOn }
                vncTitle.addView(vncSwitch)
                vncRow.addView(vncTitle)
                val vncHint = TextView(this@LinuxHomeActivity).apply {
                    text = if (vncOn) "已开启 · 本机 127.0.0.1:5905 或 手机IP:5905 可连接"
                           else "关闭 · 用原生显示（本机画面，外部不可连）"
                    textSize = 10.5f; setTextColor(C_SUB)
                    setPadding(0, pad(3), 0, 0)
                }
                vncRow.addView(vncHint)
                // 点整行也能切换（与开关一致）
                fun applyVnc(on: Boolean) {
                    GunyahManager.setExternalVnc(this@LinuxHomeActivity, on)
                    vncHint.text = if (on) "已开启 · 本机 127.0.0.1:5905 或 手机IP:5905 可连接"
                                   else "关闭 · 用原生显示（本机画面，外部不可连）"
                    NiceToast.makeText(
                        this@LinuxHomeActivity,
                        if (on) "VNC 桌面已开启，重启 VM 生效" else "已恢复原生显示，重启 VM 生效",
                        Toast.LENGTH_SHORT
                    ).show()
                }
                vncSwitch.onToggle = { on -> applyVnc(on) }
                vncRow.setOnClickListener {
                    vncSwitch.checked = !vncSwitch.checked
                    applyVnc(vncSwitch.checked)
                }
                card.addView(vncRow)

                // ================= v3.0.97：虚拟机自定义配置入口（标题行 + 开关，点开弹小窗） =================
                val cfgEnabled = GunyahManager.loadConfig(this@LinuxHomeActivity).customConfig
                val cfgEntry = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(0, pad(12), 0, pad(10))
                    isClickable = true
                }
                // v3.1.00：去掉开关下方的副标题提示，只留标题 + 开关
                cfgEntry.addView(TextView(this@LinuxHomeActivity).apply {
                    text = "虚拟机自定义配置"; textSize = 12.5f; setTextColor(C_TXT)
                }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                val cfgEntrySwitch = IosSwitch().apply { checked = cfgEnabled }
                cfgEntry.addView(cfgEntrySwitch)
                // v3.0.98：打开开关（或点整行）直接弹出配置小窗；确定才保存，取消则回退开关
                fun openConfig() {
                    showCustomConfigDialog(
                        onCancelled = {
                            cfgEntrySwitch.checked = false
                            cfgEntrySwitch.invalidate()
                        },
                        onConfirmed = {
                            cfgEntrySwitch.checked = true
                            cfgEntrySwitch.invalidate()
                        }
                    )
                }
                cfgEntry.setOnClickListener { openConfig() }
                cfgEntrySwitch.onToggle = { on ->
                    if (on) {
                        // 拨到开 → 弹配置窗（此时先不落盘，等确定）
                        openConfig()
                    } else {
                        GunyahManager.setCustomEnabled(this@LinuxHomeActivity, false)
                        NiceToast.makeText(this@LinuxHomeActivity, "已恢复自动配置", Toast.LENGTH_SHORT).show()
                    }
                }
                card.addView(cfgEntry)

                // 开发者信息卡
                val devCard = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    background = rounded(C_TAG_BG, 12f, C_TAG_LINE)
                    setPadding(pad(14), pad(12), pad(14), pad(12))
                    layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                        topMargin = pad(14)
                    }
                }
                devCard.addView(TextView(this).apply {
                    text = "开发者信息"; textSize = 12.5f; setTextColor(C_CY); typeface = FONT_BOLD
                })
                devCard.addView(TextView(this).apply {
                    text = "开发者：Hetianming（天明）"; textSize = 12f; setTextColor(C_TXT)
                    setPadding(0, pad(8), 0, 0)
                })
                // 酷安主页行：整行可点，跳转浏览器
                val coolapkRow = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(0, pad(9), 0, 0)
                    background = rounded(Color.TRANSPARENT, 8f)
                    isClickable = true
                    setOnClickListener {
                        runCatching {
                            startActivity(Intent(Intent.ACTION_VIEW,
                                android.net.Uri.parse("https://www.coolapk.com/u/2705572")))
                        }.onFailure { NiceToast.makeText(this@LinuxHomeActivity, "打开浏览器失败", Toast.LENGTH_SHORT).show() }
                    }
                }
                coolapkRow.addView(TextView(this).apply {
                    text = "酷安 ID：@菜鸟_曾经的天明"; textSize = 12f; setTextColor(C_CY)
                    typeface = FONT_BOLD
                    setPadding(0, 0, pad(6), 0)
                }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                coolapkRow.addView(TextView(this).apply {
                    text = "主页 ›"; textSize = 11.5f; setTextColor(C_CY)
                })
                devCard.addView(coolapkRow)
                // QQ 讨论组行：整行可点，直接拉起 QQ 客户端进群（透明底企鹅图标）
                val qqRow = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(0, pad(10), 0, 0)
                    isClickable = true
                    setOnClickListener { openQqGroup() }
                }
                qqRow.addView(ImageView(this).apply {
                    setImageResource(R.drawable.qq_icon)
                    scaleType = ImageView.ScaleType.FIT_CENTER
                    contentDescription = "QQ讨论组"
                }, LinearLayout.LayoutParams(pad(28), pad(28)).apply { rightMargin = pad(9) })
                qqRow.addView(TextView(this).apply {
                    text = "QQ 讨论组"; textSize = 12f; setTextColor(C_CY)
                    typeface = FONT_BOLD
                }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                qqRow.addView(TextView(this).apply {
                    text = "加入 ›"; textSize = 11.5f; setTextColor(C_CY)
                })
                devCard.addView(qqRow)
                card.addView(devCard)

                // v3.0.96：不再居中弹小窗，改成占满全屏的设置页（顶部带回返回栏）
                val scroll = ScrollView(this).apply {
                    overScrollMode = View.OVER_SCROLL_NEVER
                    addView(card, LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
                    ).apply { setMargins(pad(14), pad(8), pad(14), pad(30)) })
                }
                val page = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    setBackgroundColor(C_BG)
                }
                // 顶部返回栏：‹ 设置
                page.addView(LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    // v3.0.99：顶部让出状态栏高度，内容从状态栏下方开始
                    setPadding(pad(14), statusBarH + pad(8), pad(16), pad(10))
                    addView(TextView(this@LinuxHomeActivity).apply {
                        text = "‹"; textSize = 30f; setTextColor(C_CY)
                        setPadding(0, 0, pad(14), 0)
                        isClickable = true
                        setOnClickListener { closeEnv() }
                    })
                    addView(TextView(this@LinuxHomeActivity).apply {
                        text = "设置"; textSize = 17f; setTextColor(C_TXT); typeface = FONT_BOLD
                    })
                }, LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
                ))
                // v3.1.01：去掉返回栏与内容之间的分隔线，整页连成一片
                page.addView(scroll, LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f
                ))

                // v3.1.03 根因重构：设置页改为全屏覆盖层，直接叠在 pageRoot 上。
                // 背景 C_BG 用 MATCH_PARENT 铺满整个屏幕（含透明状态栏背后），
                // 状态栏因此与页面天然同色、连成一体，无任何分隔线；内容用 insets 避让状态栏图标。
                val overlay = FrameLayout(this).apply {
                    setBackgroundColor(C_BG)
                    layoutParams = FrameLayout.LayoutParams(MATCH, MATCH)
                    // 点击覆盖层空白处不穿透到主界面
                    isClickable = true
                }
                // 内容避让系统栏：把顶部状态栏高度注入返回栏，底部给导航栏留白
                ViewCompat.setOnApplyWindowInsetsListener(overlay) { _, insets ->
                    val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
                    page.setPadding(0, 0, 0, 0)
                    // page 第一个子 View 是返回栏，给它加 statusBar 顶部留白
                    (if (page.childCount > 0) page.getChildAt(0) else null)?.apply {
                        setPadding(paddingLeft, bars.top + pad(8), paddingRight, paddingBottom)
                    }
                    insets
                }
                overlay.addView(page, FrameLayout.LayoutParams(MATCH, MATCH))
                envOverlay = overlay
                pageRoot?.addView(overlay)
            }
        }.start()
    }

    // ================= v3.0.98：自定义配置独立小窗（开关拨到开时弹出，确定才保存） =================
    private fun showCustomConfigDialog(onCancelled: () -> Unit, onConfirmed: () -> Unit) {
        val cfg = GunyahManager.loadConfig(this@LinuxHomeActivity)
        val d = resources.displayMetrics.density
        val pad = { dp: Int -> (dp * d).toInt() }

        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = rounded(C_PANEL, 22f, C_LINE)
            setPadding(pad(20), pad(18), pad(20), pad(16))
        }
        card.addView(TextView(this).apply {
            text = "虚拟机自定义配置"; textSize = 16f; setTextColor(C_TXT); typeface = FONT_BOLD
        })
        card.addView(TextView(this).apply {
            text = "手动分配硬件资源，参数下次启动生效"
            textSize = 11f; setTextColor(C_SUB); setPadding(0, pad(3), 0, 0)
        })

        fun labelValueRow(label: String, valueTv: TextView): LinearLayout =
            LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, pad(12), 0, pad(1))
                addView(TextView(this@LinuxHomeActivity).apply {
                    text = label; textSize = 12.5f; setTextColor(C_TXT)
                }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                addView(valueTv)
            }

        val cpuValue = TextView(this).apply { textSize = 12.5f; setTextColor(C_CY); typeface = FONT_BOLD }
        val memValue = TextView(this).apply { textSize = 12.5f; setTextColor(C_CY); typeface = FONT_BOLD }
        val cpuSlider = RangeSlider(1, 8, 1).apply { value = cfg.cpus }
        val memSlider = RangeSlider(2048, 8192, 512).apply { value = cfg.memMB.coerceIn(2048, 8192) }
        cpuValue.text = "${cpuSlider.value} 核"
        memValue.text = "${memSlider.value} MB"

        card.addView(labelValueRow("CPU 核心数", cpuValue))
        card.addView(cpuSlider, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = pad(2) })
        card.addView(LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            addView(TextView(this@LinuxHomeActivity).apply {
                text = "1 核"; textSize = 10f; setTextColor(C_SUB)
            }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            addView(TextView(this@LinuxHomeActivity).apply {
                text = "8 核"; textSize = 10f; setTextColor(C_SUB); gravity = Gravity.END
            }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        })

        card.addView(labelValueRow("运行内存", memValue))
        card.addView(memSlider, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = pad(2) })
        card.addView(LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            addView(TextView(this@LinuxHomeActivity).apply {
                text = "2048 MB"; textSize = 10f; setTextColor(C_SUB)
            }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            addView(TextView(this@LinuxHomeActivity).apply {
                text = "8192 MB"; textSize = 10f; setTextColor(C_SUB); gravity = Gravity.END
            }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        })

        card.addView(View(this).apply {
            setBackgroundColor(C_DIVIDER)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 1
            ).apply { topMargin = pad(12); bottomMargin = pad(2) }
        })

        fun cfgSwitchRow(label: String, init: Boolean): IosSwitch {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, pad(8), 0, pad(8))
            }
            row.addView(TextView(this@LinuxHomeActivity).apply {
                text = label; textSize = 12.5f; setTextColor(C_TXT)
            }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            val sw = IosSwitch().apply { checked = init }
            row.addView(sw)
            card.addView(row)
            return sw
        }
        val netSw = cfgSwitchRow("虚拟网卡（联网）", cfg.network)
        val audioSw = cfgSwitchRow("虚拟声卡（音频）", cfg.audio)
        val touchSw = cfgSwitchRow("触摸直通（手势）", cfg.touchPassthrough)
        val displaySw = cfgSwitchRow("启动后自动全屏", cfg.autoDisplay)

        var bootOrder = if (cfg.bootOrder == "cdrom") "cdrom" else "disk"
        // v3.0.98：不再即时保存，参数先暂存，点「确定」才一次性落盘
        fun persistCfg() {
            GunyahManager.saveCustomConfig(
                this@LinuxHomeActivity, true,
                cpuSlider.value, memSlider.value,
                netSw.checked, audioSw.checked, displaySw.checked, touchSw.checked, bootOrder,
            )
        }
        val bootRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, pad(8), 0, pad(8))
        }
        bootRow.addView(TextView(this@LinuxHomeActivity).apply {
            text = "优先引导"; textSize = 12.5f; setTextColor(C_TXT)
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        val segDisk = TextView(this).apply { text = "硬盘"; textSize = 11.5f; typeface = FONT_BOLD; setPadding(pad(12), pad(5), pad(12), pad(5)) }
        val segCd = TextView(this).apply { text = "光盘"; textSize = 11.5f; typeface = FONT_BOLD; setPadding(pad(12), pad(5), pad(12), pad(5)) }
        fun paintBootSeg() {
            segDisk.background = rounded(if (bootOrder == "disk") C_CY else C_TRACK, 10f)
            segDisk.setTextColor(if (bootOrder == "disk") Color.WHITE else C_SUB)
            segCd.background = rounded(if (bootOrder == "cdrom") C_CY else C_TRACK, 10f)
            segCd.setTextColor(if (bootOrder == "cdrom") Color.WHITE else C_SUB)
        }
        segDisk.setOnClickListener { bootOrder = "disk"; paintBootSeg() }
        segCd.setOnClickListener { bootOrder = "cdrom"; paintBootSeg() }
        paintBootSeg()
        bootRow.addView(segDisk)
        bootRow.addView(segCd, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { leftMargin = pad(6) })
        card.addView(bootRow)

        card.addView(TextView(this).apply {
            text = "提示：开启后 openKylin 不再强制 4 核；CPU 建议 4-6 核，内存别超过大页池容量。"
            textSize = 10f; setTextColor(C_SUB); setPadding(0, pad(10), 0, 0)
        })

        cpuSlider.onValue = { v -> cpuValue.text = "$v 核" }
        memSlider.onValue = { v -> memValue.text = "$v MB" }

        var cfgDlg: AlertDialog? = null
        // v3.1.04：手动播放退出动画——卡片缩小淡出 + dim 遮罩同步淡出，结束后才 dismiss。
        // 不用 window 退出动画：Dialog.dismiss() 会立即移除 window 导致 exit 动画不播放（闪屏根因）。
        fun smoothDismiss() {
            val dlg = cfgDlg ?: return
            val scaleOut = ScaleAnimation(1f, 0.85f, 1f, 0.85f,
                Animation.RELATIVE_TO_SELF, 0.5f, Animation.RELATIVE_TO_SELF, 0.5f).apply {
                duration = 220
                interpolator = DecelerateInterpolator(1.5f)
                fillAfter = true
            }
            val fadeOut = AlphaAnimation(1f, 0f).apply { duration = 220; fillAfter = true }
            AnimationSet(true).apply { addAnimation(scaleOut); addAnimation(fadeOut) }
                .let { card.startAnimation(it) }
            // dim 遮罩从当前值平滑降到 0，避免瞬间消失闪屏
            val win = dlg.window
            val startDim = win?.attributes?.dimAmount ?: 0.32f
            if (win != null) {
                ValueAnimator.ofFloat(startDim, 0f).apply {
                    duration = 220
                    addUpdateListener { anim ->
                        val lp = win.attributes
                        lp.dimAmount = anim.animatedValue as Float
                        win.attributes = lp
                    }
                }.start()
            }
            card.postDelayed({ dlg.dismiss() }, 230)
        }
        // v3.0.98：取消 / 确定 两个按钮（iOS 风格：取消灰底、确定青绿）
        val btnBar = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val btnCancel = TextView(this).apply {
            text = "取消"; textSize = 13f; setTextColor(C_TXT); typeface = FONT_BOLD
            gravity = Gravity.CENTER
            background = rounded(C_TRACK, 11f)
            setPadding(0, pad(10), 0, pad(10))
            isClickable = true
            setOnClickListener {
                // 取消：不保存本次改动，关闭开关回设置页
                GunyahManager.setCustomEnabled(this@LinuxHomeActivity, false)
                onCancelled()
                smoothDismiss()
            }
        }
        val btnOk = TextView(this).apply {
            text = "确定"; textSize = 13f; setTextColor(Color.WHITE); typeface = FONT_BOLD
            gravity = Gravity.CENTER
            background = rounded(C_CY, 11f)
            setPadding(0, pad(10), 0, pad(10))
            isClickable = true
            setOnClickListener {
                // 确定：一次性保存参数并保持开关开启
                persistCfg()
                onConfirmed()
                smoothDismiss()
            }
        }
        btnBar.addView(btnCancel, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { rightMargin = pad(6) })
        btnBar.addView(btnOk, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { leftMargin = pad(6) })
        card.addView(btnBar, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = pad(16) })

        val scroll = ScrollView(this).apply { addView(card) }
        cfgDlg = AlertDialog.Builder(this)
            .setView(scroll)
            .setCancelable(false)   // 必须显式取消/确定，避免点外部导致开关状态与配置不一致
            .create()
        // v3.1.02：窗口级动画——第一帧就是缩小透明态，直接弹出；关闭时整窗连同 dim 一起淡出。
        // 用 setWindowAnimations 而非 card.post.startAnimation，杜绝"先放好再缩放"和关闭闪屏。
        cfgDlg?.window?.setWindowAnimations(R.style.ConfigPopupAnim)
        cfgDlg?.show()
    }

    private fun useExistingIso(distro: LinuxDistros.Distro) {
        val iso = File(LinuxDistros.PUBLIC_ISO_DIR, distro.fileName)
        val path = if (iso.exists()) iso.absolutePath else (sp.getString(K_ISO, "") ?: "")
        sp.edit().putString(K_ISO, path).putString(K_DISTRO, distro.id).apply()
        // v3.0.65：重新下载/重选 ISO → 原版无补丁，清掉旧 ISO 的修复标记，
        // 否则同一路径会命中"已修复"而隐藏按钮。同时系统也要重装，清掉旧引导标记。
        sp.edit().remove(K_OK_FIXED_ISO).remove(K_BOOTED).apply()
        current = distro
        metaName.text = "${distro.name} ${distro.edition}"
        setPhase(Phase.READY)
        refreshFixButton()   // v3.0.65：新 ISO 就绪后立即刷新修复按钮
        NiceToast.makeText(this, "已设为安装光盘：${File(path).name}", Toast.LENGTH_SHORT).show()
    }

    // ---------------- 建盘 ----------------
    /**
     * v3.0.82：iOS27 白卡风格输入弹框（建盘共用）。
     * @param primary 整宽主按钮；@param rowButtons 底部一行次按钮（如 创建 / 取消）。
     * 回调拿到 (名称, 容量GB)，点任意按钮自动关闭。
     */
    private fun showIosDiskDialog(
        title: String, nameDefault: String, sizeHint: String,
        primary: Pair<String, (String, Int) -> Unit>?,
        rowButtons: List<Pair<String, (String, Int) -> Unit>>,
    ) {
        val d = resources.displayMetrics.density
        val pad = { dp: Int -> (dp * d).toInt() }
        var dialog: AlertDialog? = null
        val et = android.widget.EditText(this).apply {
            setText(nameDefault); setTextColor(C_TXT); textSize = 15f
            background = rounded(C_TRACK, 12f, C_LINE)
            setPadding(pad(14), pad(12), pad(14), pad(12))
            setSelection(text.length)
            isSingleLine = true
        }
        val sizes = arrayOf("32 GB", "64 GB", "96 GB", "128 GB")
        var chosen = 64
        val sp = android.widget.Spinner(this).apply {
            adapter = android.widget.ArrayAdapter(this@LinuxHomeActivity, android.R.layout.simple_spinner_dropdown_item, sizes)
            setSelection(1)
            background = rounded(C_TRACK, 12f, C_LINE)
            setPadding(pad(12), pad(8), pad(12), pad(8))
            onItemSelectedListener = object : android.widget.AdapterView.OnItemSelectedListener {
                override fun onItemSelected(p: android.widget.AdapterView<*>?, v: View?, pos: Int, id: Long) {
                    chosen = intArrayOf(32, 64, 96, 128)[pos]
                }
                override fun onNothingSelected(p: android.widget.AdapterView<*>?) {}
            }
        }
        fun mkBtn(label: String, primaryBtn: Boolean, cb: (String, Int) -> Unit): TextView = TextView(this).apply {
            text = label; textSize = 14f; typeface = FONT_BOLD; gravity = Gravity.CENTER
            setTextColor(if (primaryBtn) C_BTN_TXT else C_TXT)
            background = if (primaryBtn) whiteBtn(14f) else rounded(C_TRACK, 14f, C_LINE)
            setPadding(pad(10), pad(12), pad(10), pad(12))
            isClickable = true
            setOnClickListener {
                val name = et.text.toString().ifBlank { nameDefault }
                dialog?.dismiss(); cb(name, chosen)
            }
        }
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = rounded(C_PANEL, 22f, C_LINE)
            setPadding(pad(22), pad(20), pad(22), pad(18))
            minimumWidth = pad(300)
            addView(TextView(this@LinuxHomeActivity).apply {
                text = title; textSize = 18f; setTextColor(C_TXT); typeface = FONT_BOLD
                setPadding(0, 0, 0, pad(16))
            })
            addView(TextView(this@LinuxHomeActivity).apply { text = "名称"; textSize = 12.5f; setTextColor(C_SUB) })
            addView(et, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = pad(7) })
            addView(TextView(this@LinuxHomeActivity).apply {
                text = sizeHint; textSize = 12.5f; setTextColor(C_SUB)
                setPadding(0, pad(14), 0, pad(7))
            })
            addView(sp, LinearLayout.LayoutParams(MATCH, WRAP))
            primary?.let { (label, cb) ->
                addView(mkBtn(label, true, cb), LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = pad(18) })
            }
            if (rowButtons.isNotEmpty()) {
                val row = LinearLayout(this@LinuxHomeActivity).apply {
                    orientation = LinearLayout.HORIZONTAL
                    setPadding(0, pad(10), 0, 0)
                }
                rowButtons.forEachIndexed { i, (label, cb) ->
                    row.addView(mkBtn(label, false, cb), LinearLayout.LayoutParams(0, WRAP, 1f).apply {
                        if (i > 0) leftMargin = pad(8)
                    })
                }
                addView(row, LinearLayout.LayoutParams(MATCH, WRAP))
            }
        }
        dialog = AlertDialog.Builder(this).setView(card).setCancelable(true).create()
        dialog?.show()
    }

    private fun showCreateDiskDialog() {
        showIosDiskDialog(
            title = "新建安装盘", nameDefault = "linux-disk",
            sizeHint = "容量（真实 qcow2 稀疏盘，实际占用更小）",
            primary = "创建并启动安装" to { name, size -> doCreateDisk(name, size, true) },
            rowButtons = listOf(
                "创建" to { name, size -> doCreateDisk(name, size, false) },
                "取消" to { _, _ -> },
            ),
        )
    }

    /** 建盘；launchAfter=true 且已有 ISO 时，建好后直接启动安装。 */
    private fun doCreateDisk(name: String, sizeGB: Int, launchAfter: Boolean) {
        NiceToast.makeText(this, "正在创建 $sizeGB GB 安装盘…", Toast.LENGTH_SHORT).show()
        Thread {
            val r = GunyahManager.createQcow2Disk(this, name, sizeGB)
            ui.post {
                if (isFinishing || isDestroyed) return@post
                r.fold(
                    onSuccess = { path ->
                        sp.edit().putString(K_TARGET, path).apply()
                        clearDiskFixMarks()   // v3.0.65：新盘作废旧引导/修复标记
                        metaHint.text = "安装盘：${File(path).name}"
                        metaHint.visibility = View.VISIBLE
                        syncHintCard()
                        refreshFixButton()     // v3.0.65：新盘后立即刷新修复按钮显隐
                        NiceToast.makeText(this, "安装盘已创建：$path", Toast.LENGTH_LONG).show()
                        if (launchAfter) {
                            if (sp.getString(K_ISO, "").isNullOrBlank()) {
                                NiceToast.makeText(this, "请先在「当前镜像」卡片选择/下载 ISO", Toast.LENGTH_LONG).show()
                            } else {
                                startInstall()
                            }
                        }
                    },
                    onFailure = { e -> AlertDialog.Builder(this).setTitle("建盘失败").setMessage(e.message ?: "未知错误").setPositiveButton("确定", null).show() },
                )
            }
        }.start()
    }

    private fun stopVm() {
        Thread {
            val (ok, msg) = GunyahManager.stop(this@LinuxHomeActivity)
            ui.post {
                NiceToast.makeText(this@LinuxHomeActivity, if (ok) "已停止" else "停止: $msg", Toast.LENGTH_SHORT).show()
                if (ok) setPhase(if (sp.getString(K_ISO, "").isNullOrBlank()) Phase.IDLE else Phase.READY)
            }
        }.start()
    }

    // ---------------- 启动链（原样保留） ----------------
    /**
     * root 下判断文件是否真实存在：/sdcard 与 /storage/emulated/0 都映射到 /data/media/0。
     * v3.0.11：从 startBootOnHome 的局部函数提取为成员方法，供 startInstall 提前校验安装盘/ISO。
     */
    private fun pathExists(p: String): Boolean {
        if (p.isBlank()) return false
        val rp = when {
            p.startsWith("/sdcard/") -> "/data/media/0/" + p.removePrefix("/sdcard/")
            p.startsWith("/storage/emulated/0/") -> "/data/media/0/" + p.removePrefix("/storage/emulated/0/")
            else -> p
        }
        return try {
            com.gunyah.andnuxvm.core.RootShell
                .exec("test -f '${rp.replace("'", "'\\''")}' && echo OK", timeoutMs = 5000)
                .stdout.contains("OK")
        } catch (t: Throwable) { false }
    }

    /**
     * 针对特定发行版的启动兼容配置（只动本字段，不改其它系统）。
     *
     * openKylin 3.0 SP1 用 2026 新内核，在 plymouth 后必现
     * KERNEL PANIC "Attempted to kill init! exitcode=0x0000000b"（=SIGSEGV 11），
     * GRUB 三个启动项（正常安装 / basic graphics / live）全部复现，说明不是
     * 安装介质或显卡模式问题，而是内核一初始化 virtio-net 就崩：
     * virtnet_open → swiotlb_map → __pi_memcpy_generic 段错误杀死 PID1
     * （与 CVE-2026-31600 同栈）。老发行版内核无此路径，故不受影响。
     *
     * 规避：仅对 openKylin 关闭 virtio-net（脚本不建 tap / 不下发 --net，
     * 彻底避开 virtnet_open），并把内存降到 3GB、vCPU 降到 2 减少新内核在
     * Gunyah 下的其它兼容风险。代价是该发行版安装阶段无网络（离线 ISO 安装
     * 不受影响），进系统后再按需单独处理。
     */
    private fun applyDistroCompat(cfg: GunyahManager.Config) {
        // v3.0.44：按用户要求关掉兼容模式的 Toast 提示（截图里那张卡片）。
        // 兼容配置本身必须保留——真正的落地在 GunyahManager.start() 里按镜像
        // 文件名兜底执行（内存 / CPU / prot=auto），不依赖这条提示。
        GunyahManager.applyOpenKylinCompat(cfg)
        // v3.0.63：修复 openKylin 从盘启动无网络。
        // 旧版 applyOpenKylinCompat 靠【文件名】识别，从盘启动时系统盘叫
        // linux-disk.qcow2（不含 openkylin）→ hit=false → 在 start() 里没机会开网，
        // 而 config.json 又被历史版本 saveConfig 写进了 network=false，于是每次启动
        // 都是"网络开关已关闭、CMD 无 --net"→ 客户机未检测到有线设备。
        // 这里用 K_DISTRO 存档（与修复按钮同一判断）在 UI 层强制开网，且本函数在两个
        // 启动入口（首次安装 / 从盘启动）的 saveConfig 之前调用 → 会把 network=true
        // 持久化进 config.json，startBootOnHome 再 loadConfig 读到的就是 true。
        if (isOpenKylinSelected()) cfg.network = true
    }

    // ---------------- v3.0.61：openKylin 独立「修复」按钮 ----------------
    /** 当前选中的系统是否 openKylin：发行版 id 或 ISO 文件名兜底（本地 ISO 存 local）。 */
    private fun isOpenKylinSelected(): Boolean {
        val did = sp.getString(K_DISTRO, "") ?: ""
        val iso = sp.getString(K_ISO, "") ?: ""
        return did == "openkylin_3sp1" || iso.contains("openkylin", ignoreCase = true)
    }

    /**
     * 修复目标：
     * - 已成功装过系统（K_BOOTED 存在且文件在）→ 从盘启动场景，修系统盘 grub.cfg；
     * - 否则（下载好 ISO、准备安装阶段）→ 修 ISO。
     * v3.0.65 关键修复：旧版把 K_TARGET（安装目标盘，装系统前就存在）也当修盘目标，
     * 导致「下载好 ISO 准备安装」时按钮指向系统盘；而该盘若被记为已修过 → 按钮隐藏，
     * 用户装完 openKylin 从头到尾都看不到修复按钮。安装阶段其实该修的是 ISO。
     * K_BOOTED 才是「系统真的装好了」的唯一标志（安装成功时才写）。
     */
    private fun fixTarget(): Pair<String, String>? {
        val booted = sp.getString(K_BOOTED, "")?.takeIf { it.isNotBlank() }
        if (!booted.isNullOrBlank() && pathExists(booted)) return "disk" to booted
        val iso = sp.getString(K_ISO, "") ?: ""
        if (iso.isNotBlank() && pathExists(iso)) return "iso" to iso
        return null
    }

    /**
     * v3.0.65：新建/重建安装盘后，作废一切与旧盘相关的引导与修复标记。
     * 全新 qcow2 没有 grub.cfg、更没有 i8042 补丁；若沿用旧盘的 K_BOOTED，
     * fixTarget 会误判成"从盘启动"→ 修错目标；若路径相同又命中 K_OK_FIXED_DISK，
     * 会误判"已修复"→ 按钮隐藏。故建盘成功时统一清掉这两个标记。
     */
    private fun clearDiskFixMarks() {
        sp.edit().remove(K_BOOTED).remove(K_OK_FIXED_DISK).apply()
    }

    /** 修复按钮显隐：openKylin + 有修复目标 + 该目标未修过 → 显示；否则隐藏。 */
    private fun refreshFixButton() {
        val v = btnFix ?: return
        if (!isOpenKylinSelected()) { v.visibility = View.GONE; return }
        val t = fixTarget() ?: run { v.visibility = View.GONE; return }
        val fixedKey = if (t.first == "disk") K_OK_FIXED_DISK else K_OK_FIXED_ISO
        val fixedPath = sp.getString(fixedKey, "") ?: ""
        val done = fixedPath == t.second
        v.visibility = if (done) View.GONE else View.VISIBLE
    }

    /** 点「修复」：确认后后台执行补丁，成功后记录路径并永久隐藏按钮。 */
    private fun onFixClick() {
        val t = fixTarget()
        if (t == null) { NiceToast.makeText(this, "请先选择 openKylin 镜像或系统盘", Toast.LENGTH_SHORT).show(); return }
        val (kind, path) = t
        val what = if (kind == "disk") "系统盘" else "安装镜像 ISO"
        showStyledConfirm(
            "修复 openKylin 启动",
            "将向$what 的 grub 启动行注入 i8042 兼容参数，只做一次，之后启动不再扫描、30 秒内进 UEFI。确定现在修复？",
            "立即修复", false, "⚙",
        ) {
            // v3.0.67：圈圈进入"修复中"态——旋转弧 + 文字提示，替代一闪而过的 Toast。
            enterFixingUi(what)
            Thread {
                val r = if (kind == "disk")
                    GunyahManager.patchOpenKylinSystemDisk(this, path)
                else
                    GunyahManager.patchOpenKylinIso(this, path)
                ui.post {
                    if (isFinishing || isDestroyed) return@post
                    if (r.first) {
                        val key = if (kind == "disk") K_OK_FIXED_DISK else K_OK_FIXED_ISO
                        sp.edit().putString(key, path).apply()
                        refreshFixButton()
                        // 修复完成：圈圈显示"修复完成"约 2 秒后恢复到当前 Phase 状态
                        exitFixingUi(true, what)
                    } else {
                        exitFixingUi(false, what, r.second)
                    }
                }
            }.start()
        }
    }

    /** v3.0.67：修复开始——圈圈显示旋转进度弧 + "正在修复，请稍等…"。 */
    private fun enterFixingUi(what: String) {
        if (!::ring.isInitialized) return
        stopFixSpin()
        ring.indeterminate = true
        ring.spin = 0f
        ring.invalidate()
        ringIcon.visibility = View.GONE
        ringPct.visibility = View.GONE
        ringState.text = "正在修复"
        ringSub.text = "正在修复$what，请稍等…"
        ringSub.setTextColor(C_CY)
        lateinit var step: Runnable
        step = Runnable {
            ring.spin = (ring.spin + 8f) % 360f
            ring.invalidate()
            ui.postDelayed(step, 40)
        }
        fixSpinRunnable = step
        ui.post(step)
    }

    /** v3.0.67：修复结束——停转圈，短暂显示结果，再恢复到当前 Phase 的圈圈状态。 */
    private fun exitFixingUi(ok: Boolean, what: String, err: String = "") {
        stopFixSpin()
        ring.indeterminate = false
        ring.progress = 100f
        ring.invalidate()
        ringIcon.visibility = View.VISIBLE
        ringIcon.text = if (ok) "✓" else "⚠"
        ringIcon.setTextColor(if (ok) C_OK else C_DANGER)
        ringPct.visibility = View.GONE
        ringState.text = if (ok) "修复完成" else "修复未成功"
        ringState.setTextColor(if (ok) C_OK else C_DANGER)
        ringSub.text = if (ok) "$what 已写入兼容参数" else "修复失败：$err"
        ringSub.setTextColor(C_SUB)
        NiceToast.makeText(this, if (ok) "修复完成：$what 已写入兼容参数" else "修复未成功：$err", Toast.LENGTH_LONG).show()
        // 2 秒后恢复圈圈到当前真实状态（修复是独立操作，不改 Phase）
        ui.postDelayed({
            if (isFinishing || isDestroyed) return@postDelayed
            setPhase(phase)
        }, 2000)
    }

    private fun stopFixSpin() {
        fixSpinRunnable?.let { ui.removeCallbacks(it) }
        fixSpinRunnable = null
    }

    private fun startInstall(skipDiskCheck: Boolean = false) {
        val iso = sp.getString(K_ISO, "") ?: ""
        if (iso.isBlank()) { NiceToast.makeText(this, "请先下载 ISO 或选择已有镜像", Toast.LENGTH_SHORT).show(); return }
        // v3.0.11：ISO 记录还在但文件已丢失 → 清掉并回到选镜像，别等到后台才硬拦截。
        if (!pathExists(iso)) {
            sp.edit().remove(K_ISO).apply()
            setPhase(Phase.IDLE)
            showDistroDialog()
            NiceToast.makeText(this, "镜像 ISO 已丢失，请重新下载或导入", Toast.LENGTH_LONG).show()
            return
        }

        val target = sp.getString(K_TARGET, "") ?: ""
        if (target.isBlank()) {
            NiceToast.makeText(this, "未检测到安装盘，请先新建安装盘", Toast.LENGTH_SHORT).show()
            showCreateDiskDialog()
            return
        }
        // v3.0.11：安装盘记录还在但文件已丢失 → 自动用原文件名重建（默认 64G）再继续启动，
        // 而不是等后台 startBootOnHome 检测后直接 fail 拦截。
        if (!skipDiskCheck && !pathExists(target)) {
            val diskName = File(target).name
            NiceToast.makeText(this, "安装盘 $diskName 已丢失，正在自动重建…", Toast.LENGTH_SHORT).show()
            Thread {
                val r = GunyahManager.createQcow2Disk(this@LinuxHomeActivity, diskName, 64)
                ui.post {
                    if (isFinishing || isDestroyed) return@post
                    r.fold(
                        onSuccess = { path ->
                            sp.edit().putString(K_TARGET, path).apply()
                            clearDiskFixMarks()   // v3.0.65：重建盘作废旧引导/修复标记
                            metaHint.text = "安装盘：${File(path).name}"
                            metaHint.visibility = View.VISIBLE
                            // skipDiskCheck=true：刚建好的盘直接信任，避免路径映射差异导致反复重建。
                            startInstall(skipDiskCheck = true)
                        },
                        onFailure = {
                            sp.edit().remove(K_TARGET).apply()
                            NiceToast.makeText(this@LinuxHomeActivity, "自动重建失败，请手动新建安装盘", Toast.LENGTH_LONG).show()
                            showCreateDiskDialog()
                        },
                    )
                }
            }.start()
            return
        }

        val diag = runCatching { GunyahManager.checkToolchain(this) }.getOrNull()
        if (diag != null && !diag.ok) {
            NiceToast.makeText(this, "工具链未就绪，正在补齐，请稍后重试", Toast.LENGTH_SHORT).show()
            Thread { runCatching { GunyahManager.ensureToolchain(this) } }.start()
            return
        }

        val cfg = GunyahManager.loadConfig(this).apply {
            // v3.1.06：自定义配置开启时保留用户设的 CPU/内存，不再用默认值覆盖。
            name = "linux_install"
            if (!customConfig) { memMB = 5120; cpus = 4 }
            resolution = "720x1584"
            // v3.1.10：用户开了外部 VNC 开关时保留 vnc 后端，别在启动时冲掉（群友反馈开关被自动关闭）
            if (!externalVnc) displayBackend = "android"
            pciUseToolchainCrosvm = true; audio = true
            applyDisplayMode("linux")
            cdRom = iso; bootDisk = target; bootDiskRo = false
            systemDisk = ""; dataDisk = ""; bootOrder = "disk"
        }
        applyDistroCompat(cfg)
        GunyahManager.saveConfig(this, cfg)
        startBootOnHome()
    }

    private fun startBootExisting() {
        val booted = sp.getString(K_BOOTED, "").takeUnless { it.isNullOrBlank() } ?: sp.getString(K_TARGET, "")
        if (booted.isNullOrBlank()) { NiceToast.makeText(this, "请先完成安装，或新建/选择系统盘", Toast.LENGTH_SHORT).show(); return }
        val cfg = GunyahManager.loadConfig(this).apply {
            // v3.1.06：自定义配置开启时保留用户设的 CPU/内存，不再用默认值覆盖。
            name = "linux"
            if (!customConfig) { memMB = 5120; cpus = 4 }
            resolution = "720x1584"
            // v3.1.10：用户开了外部 VNC 开关时保留 vnc 后端，别在启动时冲掉（群友反馈开关被自动关闭）
            if (!externalVnc) displayBackend = "android"
            pciUseToolchainCrosvm = true; audio = true
            applyDisplayMode("linux")
            cdRom = ""; bootDisk = ""; systemDisk = booted; systemDiskRo = false
            dataDisk = ""; bootOrder = "disk"
        }
        applyDistroCompat(cfg)
        GunyahManager.saveConfig(this, cfg)
        startBootOnHome()
    }

    /**
     * 无控制台启动：主界面进 STARTING（圈内显示秒数），后台下发启动脚本，
     * 并轮询 boot.log——检测到 UEFI 帧缓冲就绪即直接跳原生显示器；失败/超时回 READY。
     */
    private fun startBootOnHome() {
        if (!deviceSupported) {
            NiceToast.makeText(this, "此设备不支持 Gunyah 虚拟化，无法使用", Toast.LENGTH_LONG).show()
            return
        }
        if (sp.getBoolean(K_NEED_REBOOT, false)) {
            NiceToast.makeText(this, "请先重启手机使内核模块生效，再点「我已重启」", Toast.LENGTH_LONG).show()
            setPhase(Phase.NEED_REBOOT)
            return
        }
        // v3.0.8：每次重新开机启动 VM 都会经过 GRUB/UEFI，引导手势重置为开，
        // 进系统后由桌面操作自动关闭——全程无需手动切。
        getSharedPreferences("native_disp", Context.MODE_PRIVATE).edit()
            .putBoolean("fullscreen_mode", true)
            .putBoolean("grub_gesture_on", true)
            .apply()
        BootLaunchState.begin()
        val cfg = GunyahManager.loadConfig(this)
        // v3.0.63：最终兜底——这是真正传给 GunyahManager.start() 的 cfg。
        // 历史版本把 openKylin 的 network=false 写进了 config.json，loadConfig 读出的
        // 就是 false；core 层按文件名判断对从盘启动（linux-disk.qcow2）又不命中，
        // 导致 CMD 无 --net、客户机"未检测到有线设备"。这里用 K_DISTRO 存档强制开网。
        if (isOpenKylinSelected()) cfg.network = true
        runCatching {
            val priv = GunyahManager.privateDir(this)
            File(priv, "boot.log").writeText("")
            File(priv, com.gunyah.andnuxvm.core.BootLog.ROTATED_TAIL).delete()
        }
        bootStartAt = System.currentTimeMillis()
        bootPolling = true
        setPhase(Phase.STARTING)

        // ---- 后台下发启动（镜像检查 → 工具链 → start）----
        Thread {
            // v3.0.11：复用成员方法 pathExists（/sdcard → /data/media/0 映射），消除重复实现。
            val mainDisk = if (cfg.bootDisk.isNotBlank()) cfg.bootDisk else cfg.systemDisk
            when {
                mainDisk.isBlank() -> BootLaunchState.fail("未选择安装盘/系统盘")
                !pathExists(mainDisk) -> BootLaunchState.fail("安装盘文件不存在或已移动")
                cfg.cdRom.isNotBlank() && !pathExists(cfg.cdRom) -> BootLaunchState.fail("安装光盘 ISO 不存在或已移动")
                else -> {
                    val (tok, tmsg) = GunyahManager.ensureToolchain(this)
                    if (!tok) BootLaunchState.fail("工具链不齐 → $tmsg")
                    else {
                        val (ok, msg) = GunyahManager.start(this, cfg)
                        if (ok) BootLaunchState.launched() else BootLaunchState.fail(msg)
                    }
                }
            }
        }.start()

        // ---- 主界面轮询：更新秒数，检测 UEFI / 失败 / 超时 ----
        Thread {
            val logFile = File(GunyahManager.privateDir(this), "boot.log")
            val timeoutMs = 8 * 60 * 1000L
            while (bootPolling) {
                val elapsed = System.currentTimeMillis() - bootStartAt
                val txt = runCatching { if (logFile.exists()) logFile.readText(Charsets.UTF_8) else "" }.getOrDefault("")
                val uefiReady = txt.contains("检测到 uefi: UEFI 帧缓冲已就绪") ||
                    txt.contains("UEFI 帧缓冲已就绪")
                val crashed = txt.contains("启动失败") || txt.contains("[!!]") &&
                    (txt.contains("MEM_ACCEPT") || txt.contains("SHIM DIED") || txt.contains("gave up"))
                val preflightFail = BootLaunchState.failReason

                when {
                    uefiReady -> {
                        bootPolling = false
                        ui.post {
                            if (isFinishing || isDestroyed) return@post
                            // 安装模式：启动成功后把目标盘记为已引导
                            if (cfg.cdRom.isNotBlank()) {
                                sp.getString(K_TARGET, "")?.takeIf { it.isNotBlank() }
                                    ?.let { tgt ->
                                        sp.edit().putString(K_BOOTED, tgt).apply()
                                        // v3.0.65：重装后系统盘 grub.cfg 是全新生成的（无 i8042 补丁），
                                        // 必须清掉该盘的旧修复标记，否则首次从盘启动会因"路径已记=已修复"
                                        // 而隐藏修复按钮，用户又进不去系统。清掉后首次从盘启动会重新显示。
                                        if (sp.getString(K_OK_FIXED_DISK, "") == tgt) {
                                            sp.edit().remove(K_OK_FIXED_DISK).apply()
                                        }
                                    }
                            }
                            setPhase(Phase.RUNNING)
                            jumpToDisplay()
                        }
                        break
                    }
                    preflightFail != null || crashed || elapsed > timeoutMs -> {
                        bootPolling = false
                        val reason = preflightFail ?: if (elapsed > timeoutMs) "启动超时（8 分钟未进固件）" else "启动失败，请查看 boot.log"
                        ui.post {
                            if (isFinishing || isDestroyed) return@post
                            setPhase(Phase.READY)
                            NiceToast.makeText(this@LinuxHomeActivity, "启动失败：${reason.take(80)}", Toast.LENGTH_LONG).show()
                        }
                        break
                    }
                    else -> {
                        val sec = (elapsed / 1000).toInt()
                        ui.post {
                            if (isFinishing || isDestroyed || phase != Phase.STARTING) return@post
                            ringPct.text = "${sec}s"
                            // 环形进度随时间缓慢爬升（上限 90%），到 UEFI 后跳 100% 进显示器
                            ring.progress = minOf(90f, (8 + sec * 1.2f).toFloat())
                            ring.invalidate()
                        }
                    }
                }
                Thread.sleep(400)
            }
        }.start()
    }

    /** 取消启动：停轮询 + 停止 VM + 回到 READY。 */
    private fun cancelBoot() {
        bootPolling = false
        setPhase(Phase.READY)
        Thread { runCatching { GunyahManager.stop(this@LinuxHomeActivity) } }.start()
        NiceToast.makeText(this, "已取消启动", Toast.LENGTH_SHORT).show()
    }

    /** 直接进原生显示器（复刻 BootActivity.jumpDisplay）。 */
    private fun jumpToDisplay() {
        if (isFinishing || isDestroyed) return
        val cfg = GunyahManager.loadConfig(this)
        ConfigHolder.last = cfg.resolution.lowercase().replace('×', 'x').replace('*', 'x').let { r ->
            val w = r.substringBefore('x').toIntOrNull() ?: 720
            val h = r.substringAfter('x', "1584").toIntOrNull() ?: 1584
            Pair(w, h)
        }
        startActivity(Intent(this, VmDisplayActivity::class.java))
    }

    // ---------------- 下载状态广播 ----------------
    private fun registerDownloadReceiver() {
        dlReceiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context?, intent: Intent?) {
                if (intent?.action != LinuxIsoDownloadService.ACTION_STATE) return
                val phaseS = intent.getStringExtra("phase") ?: ""
                val pct = intent.getIntExtra("percent", 0)
                val msg = intent.getStringExtra("phaseMsg") ?: ""
                val err = intent.getStringExtra("error") ?: ""
                val path = intent.getStringExtra("path") ?: ""
                when (phaseS) {
                    "downloading", "publishing" -> {
                        if (phase != Phase.DOWNLOADING) setPhase(Phase.DOWNLOADING)
                        ring.progress = pct.toFloat(); ring.invalidate()
                        ringPct.text = "$pct%"
                        ringSub.text = msg.ifBlank { "8 线程下载中" }
                    }
                    "done" -> {
                        if (path.isNotBlank()) sp.edit().putString(K_ISO, path).apply()
                        current?.let { sp.edit().putString(K_DISTRO, it.id).apply(); metaName.text = "${it.name} ${it.edition}" }
                        setPhase(Phase.READY)
                        NiceToast.makeText(this@LinuxHomeActivity,
                            "下载完成，已存到 /sdcard/AndnuxVM 并设为安装光盘\n$path", Toast.LENGTH_LONG).show()
                    }
                    "cancelled" -> {
                        setPhase(Phase.IDLE)
                    }
                    "failed" -> {
                        failMsg = err.ifBlank { "镜像下载失败" }; failKind = "iso"
                        failDistro = current
                        setPhase(Phase.DL_FAILED)
                        NiceToast.makeText(this@LinuxHomeActivity, "下载失败：$failMsg（点圈圈重试）", Toast.LENGTH_LONG).show()
                    }
                }
            }
        }
        val f = IntentFilter(LinuxIsoDownloadService.ACTION_STATE)
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(dlReceiver, f, Context.RECEIVER_NOT_EXPORTED)
        else registerReceiver(dlReceiver, f)

        // 工具链下载状态：联动主界面环形圈 + 底部状态行 + 首次下载后提示重启
        tcReceiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context?, intent: Intent?) {
                if (intent?.action != ToolchainService.ACTION_STATE) return
                val pct = intent.getIntExtra("percent", 0)
                val m = intent.getStringExtra("msg") ?: ""
                val ok = intent.getBooleanExtra("ok", false)
                val running = intent.getBooleanExtra("running", false)
                if (!deviceSupported) return // 不支持的设备不响应工具链状态

                if (ok) {
                    // 下载完成（ok 优先，避免服务 running=true 时提前报完成导致圈卡100%）
                    toolStatus.visibility = View.VISIBLE
                    toolStatus.text = "✓ 工具链与内核模块已就绪"
                    // 仅首次装模块才提示重启；模块已存在则直接回到就绪态
                    val needReboot = intent.getBooleanExtra("need_reboot", ToolchainService.needReboot)
                    sp.edit().putBoolean(K_NEED_REBOOT, needReboot).apply()
                    if (needReboot) setPhase(Phase.NEED_REBOOT) else restorePhase()
                } else if (running) {
                    // 下载中：环形圈显示百分比；底部状态行隐藏，避免进度重复
                    if (phase != Phase.TOOLCHAIN_DL) {
                        lastToolPhase = phase
                        setPhase(Phase.TOOLCHAIN_DL)
                    }
                    ring.progress = pct.toFloat(); ring.invalidate()
                    ringPct.text = "$pct%"
                    ringSub.text = "内核模块 · crosvm · 固件"
                    toolStatus.visibility = View.GONE
                } else {
                    toolStatus.visibility = View.VISIBLE
                    toolStatus.text = "⚠ $m（点此重试）"
                    // 下载失败：进入失败态，圈圈显示「点击重试」（点圈圈或下方按钮均可重试）
                    failMsg = m; failKind = "toolchain"
                    if (phase == Phase.TOOLCHAIN_DL || phase == Phase.IDLE) setPhase(Phase.DL_FAILED)
                }
            }
        }
        val tf = IntentFilter(ToolchainService.ACTION_STATE)
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(tcReceiver, tf, Context.RECEIVER_NOT_EXPORTED)
        else registerReceiver(tcReceiver, tf)
    }

    override fun onDestroy() {
        runCatching { dlReceiver?.let { unregisterReceiver(it) } }
        runCatching { tcReceiver?.let { unregisterReceiver(it) } }
        runCatching { winIsoReceiver?.let { unregisterReceiver(it) } }
        super.onDestroy()
    }

    // ---------------- 环形进度 View（v3.0.82 炫酷动画版）----------------
    /**
     * 自驱动动画：进度条平滑缓动推进（不再瞬间跳变）+ 渐变辉光呼吸 + 进度头光点；
     * indeterminate 为带辉光的彗星弧持续旋转。Linux 下载与 Windows 圈圈共用，自动生效。
     */
    private class RingView(ctx: Context, private val night: Boolean) : View(ctx) {
        var progress = 0f                 // 目标进度 0..100
        var indeterminate = false
        var spin = 0f                     // 兼容外部旧驱动继续累加
        private var shown = 0f            // 平滑显示进度
        private var glowPhase = 0f        // 辉光呼吸相位
        private var scheduled = false     // 动画帧是否已排队，避免重复 post
        private val sw = 5 * ctx.resources.displayMetrics.density   // v3.0.84：描边调细（8→5）
        private val c1 get() = Color.parseColor(if (night) "#FF6B9D" else "#EA2A6B")
        private val c2 get() = Color.parseColor(if (night) "#FFA94D" else "#FF7A1A")

        private val bg = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE; strokeWidth = sw
            color = Color.parseColor(if (night) "#3A3A3C" else "#EDEDF1")
        }
        private val fg = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE; strokeWidth = sw; strokeCap = Paint.Cap.ROUND
        }
        private val halo = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE; strokeWidth = sw * 1.8f; strokeCap = Paint.Cap.ROUND
        }
        private val dot = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }

        private val tick = object : Runnable {
            override fun run() {
                scheduled = false
                if (shown < progress) {
                    shown += ((progress - shown) * 0.18f).coerceAtLeast(0.4f)
                    if (shown > progress) shown = progress
                } else if (shown > progress) {
                    shown -= ((shown - progress) * 0.18f).coerceAtLeast(0.4f)
                    if (shown < progress) shown = progress
                }
                // v3.0.84：全状态持续动效——转圈快转、其余慢转（待机光弧/就绪流光）
                spin = (spin + if (indeterminate) 5f else 0.9f) % 360f
                glowPhase = (glowPhase + 0.12f) % (kotlin.math.PI * 2).toFloat()
                invalidate()
                // 保持动画循环常驻（空闲也转待机光弧），detach 时自动停止
                schedule()
            }
        }

        private fun schedule() {
            // v3.0.84：只在自身可见时动效，切到别的 tab（父容器 GONE）自动停转省电
            if (scheduled || !isAttachedToWindow || !isShown) return
            scheduled = true
            postOnAnimation(tick)
        }

        /** 外部每次改 progress/indeterminate 后都会 invalidate——借机启动/续上动画循环。 */
        override fun invalidate() {
            super.invalidate()
            schedule()
        }

        override fun onAttachedToWindow() {
            super.onAttachedToWindow()
            schedule()
        }

        override fun onDetachedFromWindow() {
            scheduled = false
            removeCallbacks(tick)
            super.onDetachedFromWindow()
        }

        override fun onDraw(c: Canvas) {
            val cx = width / 2f; val cy = height / 2f
            if (width <= 0) return
            if (fg.shader == null) {
                fg.shader = LinearGradient(0f, 0f, width.toFloat(), height.toFloat(),
                    c1, c2, Shader.TileMode.CLAMP)
            }
            val r = kotlin.math.min(cx, cy) - sw * 1.6f
            c.drawCircle(cx, cy, r, bg)
            halo.shader = fg.shader
            if (indeterminate) {
                val sweep = 96f
                halo.alpha = (44 + (kotlin.math.sin(glowPhase) * 20f)).toInt().coerceIn(0, 255)
                c.drawArc(cx - r, cy - r, cx + r, cy + r, spin, sweep, false, halo)
                fg.alpha = 255
                c.drawArc(cx - r, cy - r, cx + r, cy + r, spin, sweep, false, fg)
                val head = Math.toRadians((spin + sweep).toDouble())
                val hx = cx + r * kotlin.math.cos(head).toFloat()
                val hy = cy + r * kotlin.math.sin(head).toFloat()
                dot.color = c2
                c.drawCircle(hx, hy, sw * 0.72f, dot)
            } else if (shown >= 99.5f) {
                // v3.0.84：就绪/完成——满圈渐变 + 流光点绕圈，让 Windows 就绪态也一直动
                fg.alpha = 255
                c.drawArc(cx - r, cy - r, cx + r, cy + r, -90f, 360f, false, fg)
                val a = Math.toRadians(spin.toDouble())
                val hx = cx + r * kotlin.math.cos(a).toFloat()
                val hy = cy + r * kotlin.math.sin(a).toFloat()
                halo.alpha = (60 + (kotlin.math.sin(glowPhase) * 24f)).toInt().coerceIn(0, 255)
                c.drawArc(cx - r, cy - r, cx + r, cy + r, spin - 26f, 26f, false, halo)
                dot.color = Color.WHITE
                c.drawCircle(hx, hy, sw * 0.8f, dot)
                dot.color = c2
                c.drawCircle(hx, hy, sw * 0.42f, dot)
            } else if (shown > 0f) {
                val sweep = 360f * shown / 100f
                val start = -90f
                halo.alpha = (48 + (kotlin.math.sin(glowPhase) * 22f)).toInt().coerceIn(0, 255)
                c.drawArc(cx - r, cy - r, cx + r, cy + r, start, sweep, false, halo)
                fg.alpha = 255
                c.drawArc(cx - r, cy - r, cx + r, cy + r, start, sweep, false, fg)
                // 进度头：白色光芯 + 橙色外圈
                val head = Math.toRadians((start + sweep).toDouble())
                val hx = cx + r * kotlin.math.cos(head).toFloat()
                val hy = cy + r * kotlin.math.sin(head).toFloat()
                dot.color = Color.WHITE
                c.drawCircle(hx, hy, sw * 0.66f, dot)
                dot.color = c2
                c.drawCircle(hx, hy, sw * 0.36f, dot)
            } else {
                // v3.0.84：空闲待机——一段光弧缓慢旋转 + 呼吸，空圈不再死板
                val sweep = 72f
                fg.alpha = (110 + (kotlin.math.sin(glowPhase) * 50f)).toInt().coerceIn(0, 255)
                c.drawArc(cx - r, cy - r, cx + r, cy + r, spin, sweep, false, fg)
                fg.alpha = 255
                val a = Math.toRadians((spin + sweep).toDouble())
                c.drawCircle(cx + r * kotlin.math.cos(a).toFloat(),
                    cy + r * kotlin.math.sin(a).toFloat(), sw * 0.5f, dot.apply { color = c1 })
            }
        }
    }

    // ==================== v3.0.68：Windows 页（WinPE / 光盘 / 系统盘）====================
    /** 构建 Windows 页：与 Linux 页同款风格（标题+四步+环形圈+卡片+主按钮+快捷行）。 */
    private fun buildWindowsPage() {
        val d = resources.displayMetrics.density
        val inner = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.TRANSPARENT)   // v3.0.69：透出液态光斑
            // v3.0.93：底部留白，避免最后一行贴底被系统导航栏截住
            setPadding(0, 0, 0, (10 * d).toInt())
        }
        val scroll = ScrollView(this).apply {
            setBackgroundColor(Color.TRANSPARENT)
            isFillViewport = true
            addView(inner, ViewGroup.LayoutParams(MATCH, ViewGroup.LayoutParams.WRAP_CONTENT))
        }
        winContainer.addView(scroll, FrameLayout.LayoutParams(MATCH, MATCH))

        // ---- 统一头部（v3.0.81：与 Linux 页完全同构，标题行内精确居中）----
        inner.addView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            // v3.0.93：头部顶距 12→8dp，省高度
            setPadding((22 * d).toInt(), (8 * d).toInt(), (22 * d).toInt(), 0)
            val titleRow = LinearLayout(this@LinuxHomeActivity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                addView(TextView(this@LinuxHomeActivity).apply {
                    text = "AndnuxVM"
                    textSize = 21f; setTextColor(C_TITLE); typeface = FONT_BOLD
                }, LinearLayout.LayoutParams(WRAP, WRAP).apply { weight = 1f })
                addView(TextView(this@LinuxHomeActivity).apply {
                    text = "使用说明"; textSize = 10.5f; setTextColor(C_TXT); typeface = FONT_BOLD
                    gravity = Gravity.CENTER; background = glass(16f, soft = true)
                    setPadding((9 * d).toInt(), (6 * d).toInt(), (9 * d).toInt(), (6 * d).toInt())
                    setOnClickListener { showWinHelpDialog() }
                }, LinearLayout.LayoutParams(WRAP, WRAP).apply { rightMargin = (8 * d).toInt() })
                addView(TextView(this@LinuxHomeActivity).apply {
                    text = "⚙"; textSize = 17f; setTextColor(C_TITLE); typeface = FONT_BOLD
                    gravity = Gravity.CENTER; background = glass(18f, soft = true)
                    setPadding((10 * d).toInt(), (5 * d).toInt(), (10 * d).toInt(), (5 * d).toInt())
                    setOnClickListener { showEnvDialog() }
                }, LinearLayout.LayoutParams(WRAP, WRAP))
            }
            addView(titleRow, LinearLayout.LayoutParams(MATCH, WRAP))
            addView(TextView(this@LinuxHomeActivity).apply {
                text = "ARM64 发行版 · WinPE 装系统 / 系统盘直启"
                textSize = 10f; setTextColor(C_SUB)
                setPadding(0, (3 * d).toInt(), 0, 0)
            }, LinearLayout.LayoutParams(WRAP, WRAP))
        }, LinearLayout.LayoutParams(MATCH, WRAP))

        // ---- 四步指示器：PE盘 / 光盘 / 系统盘 / 启动（玻璃卡）----
        winStepsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            background = glass(20f, soft = true)
            setPadding((16 * d).toInt(), (11 * d).toInt(), (16 * d).toInt(), (10 * d).toInt())
        }
        val steps = arrayOf("PE盘", "光盘", "系统盘", "启动")   // v3.0.69：去 ①②③④ 符号
        for (i in 0..3) {
            val seg = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, WRAP, 1f).apply { if (i > 0) leftMargin = (6 * d).toInt() }
            }
            val bar = View(this).apply {
                layoutParams = LinearLayout.LayoutParams(MATCH, (4 * d).toInt()); tag = "bar"
            }
            val lab = TextView(this).apply {
                text = steps[i]; textSize = 10f; setTextColor(C_SUB); tag = "lab"
                setPadding(0, (7 * d).toInt(), 0, 0)
            }
            seg.addView(bar); seg.addView(lab); winStepsRow.addView(seg)
        }
        inner.addView(winStepsRow, cardParams(22f, WIN_GAP_DP, 22f))

        // ---- 圈圈 + 状态（横排紧凑，去图标）----
        val ringSize = (78 * d).toInt()
        winRing = RingView(this, nightMode).apply {
            layoutParams = FrameLayout.LayoutParams(ringSize, ringSize, Gravity.CENTER)
        }
        winRingIcon = TextView(this).apply { text = ""; textSize = 22f; setTextColor(C_VIVID1); gravity = Gravity.CENTER }
        winRingPct = TextView(this).apply {
            text = "0%"; textSize = 22f; setTextColor(C_TXT); typeface = FONT_BOLD
            gravity = Gravity.CENTER; visibility = View.GONE
        }
        winRingState = TextView(this).apply {
            text = "Windows 就绪"; textSize = 13.5f; setTextColor(C_TXT); typeface = FONT_BOLD
        }
        winRingSub = TextView(this).apply { text = "三盘齐备即可启动"; textSize = 10.5f; setTextColor(C_SUB) }
        val statusCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.START or Gravity.CENTER_VERTICAL
            addView(winRingState)
            addView(winRingSub, LinearLayout.LayoutParams(WRAP, WRAP).apply { topMargin = (3 * d).toInt() })
        }
        // v3.0.71：百分比叠在圈圈中心
        val ringCenter = FrameLayout(this).apply {
            addView(winRing, FrameLayout.LayoutParams(ringSize, ringSize, Gravity.CENTER))
            addView(winRingPct, FrameLayout.LayoutParams(WRAP, WRAP, Gravity.CENTER))
        }
        val ringFrame = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            background = glass(20f, soft = true)
            setPadding((14 * d).toInt(), (8 * d).toInt(), (14 * d).toInt(), (8 * d).toInt())
            addView(ringCenter, LinearLayout.LayoutParams(ringSize, ringSize))
            addView(statusCol, LinearLayout.LayoutParams(0, WRAP, 1f).apply { leftMargin = (14 * d).toInt() })
        }
        inner.addView(ringFrame, cardParams(22f, WIN_GAP_DP, 22f))

        // ---- 三合一资源卡：一张玻璃卡内三行（PE盘 / 光盘 / 系统盘）----
        winPeName = TextView(this).apply { text = "未选择"; textSize = 10.5f; setTextColor(C_SUB); gravity = Gravity.END; maxLines = 1; ellipsize = TextUtils.TruncateAt.MIDDLE }
        winIsoName = TextView(this).apply { text = "未选择"; textSize = 10.5f; setTextColor(C_SUB); gravity = Gravity.END; maxLines = 1; ellipsize = TextUtils.TruncateAt.MIDDLE }
        winSysName = TextView(this).apply { text = "未选择"; textSize = 10.5f; setTextColor(C_SUB); gravity = Gravity.END; maxLines = 1; ellipsize = TextUtils.TruncateAt.MIDDLE }

        val triCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = glass(22f)
            setPadding((14 * d).toInt(), (4 * d).toInt(), (14 * d).toInt(), (4 * d).toInt())
        }
        triCard.addView(winTripleRow("PE 启动盘", "WinPE 磁盘镜像", winPeName, arrayOf("导入"), arrayOf({
            pickWinFile(REQ_W_PE, "选择 PE 启动盘镜像")
        })))
        triCard.addView(divider())
        triCard.addView(winTripleRow("安装光盘", "Win11 ISO · 导入/下载", winIsoName, arrayOf("下载", "导入"), arrayOf(
            { guardedClick { startWinIsoDownload() } },
            { pickWinFile(REQ_W_ISO, "选择安装光盘 ISO") }
        )))
        triCard.addView(divider())
        triCard.addView(winTripleRow("系统盘 C 盘", "成品镜像 / 新建空白盘", winSysName, arrayOf("新建", "备份恢复", "导入"), arrayOf(
            { guardedClick { showWinCreateDiskDialog() } },
            { guardedClick { showBackupRestoreDialog("win") } },
            { pickWinFile(REQ_W_SYS, "选择系统盘镜像") }
        )))
        inner.addView(triCard, cardParams(22f, WIN_GAP_DP, 22f))

        // ---- 启动模式：三态手动切换（PE装系统 / 系统盘直启 / ISO光盘启动）v3.0.82 ----
        val segLabels = arrayOf("PE 装系统", "系统盘直启", "ISO 光盘启动")
        val segTargets = arrayOf("pe", "system", "iso")
        val segs = ArrayList<TextView>()
        val segRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            background = glass(16f, soft = true)
            setPadding((4 * d).toInt(), (4 * d).toInt(), (4 * d).toInt(), (4 * d).toInt())
        }
        segTargets.forEachIndexed { i, target ->
            segs.add(TextView(this@LinuxHomeActivity).apply {
                text = segLabels[i]; textSize = 11.5f; typeface = FONT_BOLD; gravity = Gravity.CENTER
                setPadding((4 * d).toInt(), (9 * d).toInt(), (4 * d).toInt(), (9 * d).toInt())
                isClickable = true
                setOnClickListener { guardedClick { setWinBoot(target) } }
                segRow.addView(this, LinearLayout.LayoutParams(0, WRAP, 1f).apply { if (i > 0) leftMargin = (3 * d).toInt() })
            })
        }
        winBootSegs = segs
        inner.addView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = glass(18f, soft = true)
            setPadding((14 * d).toInt(), (11 * d).toInt(), (14 * d).toInt(), (11 * d).toInt())
            // v3.0.87：标题行——左侧标题 + 右侧 GPU 按钮（红框位置，高度与标题一致）
            addView(LinearLayout(this@LinuxHomeActivity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                addView(TextView(this@LinuxHomeActivity).apply {
                    text = "启动模式（点选切换）"; textSize = 11.5f; setTextColor(C_SUB); typeface = FONT_BOLD
                }, LinearLayout.LayoutParams(0, WRAP, 1f))
                winGpuBtn = TextView(this@LinuxHomeActivity).apply {
                    text = displayModeLabel("win"); textSize = 11f
                    setTextColor(C_VIVID1); typeface = FONT_BOLD; gravity = Gravity.CENTER
                    background = rounded(C_TAG_BG, 8f, C_TAG_LINE)
                    setPadding((9 * d).toInt(), (2 * d).toInt(), (9 * d).toInt(), (2 * d).toInt())
                    isClickable = true
                    setOnClickListener { showDisplayModeDialog("win") }
                }
                addView(winGpuBtn)
            }, LinearLayout.LayoutParams(MATCH, WRAP))
            addView(segRow, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = (10 * d).toInt() })
        }, cardParams(22f, WIN_GAP_DP, 22f))

        // ---- 主按钮（玻璃渐变）----
        winPrimary = Button(this).apply {
            text = "从 PE 启动"; textSize = 14.5f; isAllCaps = false; setTextColor(C_BTN_TXT)
            typeface = FONT_BOLD; background = whiteBtn(18f)
            layoutParams = LinearLayout.LayoutParams(MATCH, (46 * d).toInt())
            setOnClickListener { guardedClick { onWinPrimaryClick() } }
        }
        inner.addView(winPrimary, cardParams(22f, WIN_GAP_DP, 22f))

        // ---- 二合一快捷卡：一张玻璃卡内「原生显示 / 停止」----
        winQuickRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            background = glass(20f, soft = true)
            setPadding((5 * d).toInt(), (5 * d).toInt(), (5 * d).toInt(), (5 * d).toInt())
        }
        winQuickRow.addView(winQuickItem("进入原生显示", C_VIVID1) {
            getSharedPreferences("native_disp", Context.MODE_PRIVATE).edit().putBoolean("fullscreen_mode", true).apply()
            startActivity(Intent(this@LinuxHomeActivity, VmDisplayActivity::class.java))
        })
        winQuickRow.addView(winQuickItem("停止", C_DANGER) { guardedClick { winStopVm() } })
        inner.addView(winQuickRow, cardParams(22f, WIN_GAP_DP, 22f, 10f))

        // 进度秒数由 winRingState / winRingPct（下载态）表达；紧凑布局下圈圈作为状态指示
        updateWinSteps(0)
        refreshWindowsUi()
    }

    /** 三合一卡内的一行：标题 + 说明 + 文件名 + 若干小按钮。 */
    private fun winTripleRow(title: String, sub: String, nameView: TextView, labels: Array<String>, clicks: Array<() -> Unit>): LinearLayout {
        val d = resources.displayMetrics.density
        val left = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(TextView(this@LinuxHomeActivity).apply { text = title; textSize = 12f; setTextColor(C_TXT); typeface = FONT_BOLD })
            addView(TextView(this@LinuxHomeActivity).apply { text = sub; textSize = 9f; setTextColor(C_SUB); setPadding(0, (1 * d).toInt(), 0, 0) })
            addView(nameView, LinearLayout.LayoutParams(WRAP, WRAP).apply { topMargin = (2 * d).toInt() })
        }
        val btns = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        for (i in labels.indices) {
            val primary = i == labels.lastIndex
            btns.addView(TextView(this@LinuxHomeActivity).apply {
                text = labels[i]; textSize = 10f; typeface = FONT_BOLD; gravity = Gravity.CENTER
                setTextColor(if (primary) Color.WHITE else C_VIVID1)
                background = if (primary) glassPrimary(12f) else glass(12f, soft = true)
                setPadding((10 * d).toInt(), (5 * d).toInt(), (10 * d).toInt(), (5 * d).toInt())
                setOnClickListener { clicks.getOrNull(i)?.invoke() }
            }, LinearLayout.LayoutParams(WRAP, WRAP).apply { leftMargin = if (i == 0) 0 else (6 * d).toInt() })
        }
        return LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            // v3.0.93：卡片调矮——行内边距 9→5dp
            setPadding(0, (5 * d).toInt(), 0, (5 * d).toInt())
            addView(left, LinearLayout.LayoutParams(0, WRAP, 1f))
            addView(btns, LinearLayout.LayoutParams(WRAP, WRAP).apply { leftMargin = (8 * d).toInt() })
        }
    }

    private fun divider(): View {
        val d = resources.displayMetrics.density
        return View(this).apply {
            layoutParams = LinearLayout.LayoutParams(MATCH, 1)
            setBackgroundColor(theme("#E3E9F2", "#3A4453"))
        }
    }

    private lateinit var winPeCardRow: LinearLayout
    private lateinit var winIsoCardRow: LinearLayout
    private lateinit var winSysCardRow: LinearLayout

    /** 通用资源卡：标题 + 说明 + 当前文件名 + 导入按钮。返回构造好的卡片行。 */
    private fun winResourceCard(title: String, sub: String, nameView: TextView, action: String, onAction: () -> Unit): LinearLayout {
        val d = resources.displayMetrics.density
        val left = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(TextView(this@LinuxHomeActivity).apply { text = title; textSize = 12.5f; setTextColor(C_TXT); typeface = FONT_BOLD })
            addView(TextView(this@LinuxHomeActivity).apply { text = sub; textSize = 9.5f; setTextColor(C_SUB); setPadding(0, (3 * d).toInt(), 0, 0) })
            addView(nameView, LinearLayout.LayoutParams(WRAP, WRAP).apply { topMargin = (5 * d).toInt() })
        }
        val actionTv = TextView(this).apply {
            text = action; textSize = 10.5f; setTextColor(C_BTN_TXT); typeface = FONT_BOLD; gravity = Gravity.CENTER
            background = roundedGradient(intArrayOf(C_CY, C_IN), 12f)
            setPadding((11 * d).toInt(), (6 * d).toInt(), (11 * d).toInt(), (6 * d).toInt())
            setOnClickListener { onAction() }
        }
        return LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            background = rounded(C_PANEL, 15f, C_LINE)
            setPadding((15 * d).toInt(), (10 * d).toInt(), (15 * d).toInt(), (10 * d).toInt())
            minimumHeight = (62 * d).toInt()
            addView(left, LinearLayout.LayoutParams(0, WRAP, 1f))
            addView(actionTv, LinearLayout.LayoutParams(WRAP, WRAP).apply { leftMargin = (8 * d).toInt() })
        }
    }

    /** 光盘卡加「下载」按钮。 */
    private fun addWinDownloadButton(row: LinearLayout) {
        val d = resources.displayMetrics.density
        // actionTv 已是最后一个 child，在其左侧插入「下载」按钮
        val dl = TextView(this).apply {
            text = "下载"; textSize = 10.5f; setTextColor(C_TXT); typeface = FONT_BOLD; gravity = Gravity.CENTER
            background = rounded(C_TAG_BG, 12f, C_TAG_LINE)
            setPadding((11 * d).toInt(), (6 * d).toInt(), (11 * d).toInt(), (6 * d).toInt())
            setOnClickListener { guardedClick { startWinIsoDownload() } }
        }
        row.addView(dl, row.childCount - 1, LinearLayout.LayoutParams(WRAP, WRAP).apply { rightMargin = (6 * d).toInt() })
    }

    /** 系统盘卡加「新建」按钮。 */
    private fun addWinNewDiskButton(row: LinearLayout) {
        val d = resources.displayMetrics.density
        val nv = TextView(this).apply {
            text = "新建"; textSize = 10.5f; setTextColor(C_TXT); typeface = FONT_BOLD; gravity = Gravity.CENTER
            background = rounded(C_TAG_BG, 12f, C_TAG_LINE)
            setPadding((11 * d).toInt(), (6 * d).toInt(), (11 * d).toInt(), (6 * d).toInt())
            setOnClickListener { guardedClick { showWinCreateDiskDialog() } }
        }
        row.addView(nv, row.childCount - 1, LinearLayout.LayoutParams(WRAP, WRAP).apply { rightMargin = (6 * d).toInt() })
    }

    private fun winQuickItem(label: String, color: Int, click: () -> Unit): LinearLayout {
        val d = resources.displayMetrics.density
        return LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER
            setBackgroundColor(Color.TRANSPARENT)
            layoutParams = LinearLayout.LayoutParams(0, WRAP, 1f)
            setPadding((4 * d).toInt(), (10 * d).toInt(), (4 * d).toInt(), (10 * d).toInt())
            // v3.0.69：去图标，鲜艳文字
            addView(TextView(this@LinuxHomeActivity).apply {
                text = label; textSize = 12f; setTextColor(color); gravity = Gravity.CENTER; typeface = FONT_BOLD
            })
            setOnClickListener { click() }
        }
    }

    private fun updateWinSteps(cur: Int) {
        if (!::winStepsRow.isInitialized) return
        val grads = STEP_GRADS
        for (i in 0 until winStepsRow.childCount) {
            val seg = winStepsRow.getChildAt(i) as LinearLayout
            val bar = seg.findViewWithTag<View>("bar")
            val lab = seg.findViewWithTag<TextView>("lab")
            val g = grads.getOrElse(i) { grads[grads.size - 1] }
            when {
                i < cur -> { bar.background = roundedGradient(g, 3f); lab.setTextColor(g[1]); lab.typeface = FONT_BOLD }
                i == cur -> { bar.background = roundedGradient(g, 3f); lab.setTextColor(g[1]); lab.typeface = FONT_BOLD }
                else -> { bar.background = rounded(C_TRACK, 3f); lab.setTextColor(C_SUB); lab.typeface = FONT_REG }
            }
        }
    }

    // ==================== Windows 页功能逻辑 ====================
    /** v3.0.82：启动模式手动三态——读用户点选；首次未选时按现有盘给个合理默认。 */
    private fun winBootTarget(): String {
        val saved = wsp.getString(W_BOOT, "") ?: ""
        if (saved == "pe" || saved == "system" || saved == "iso") return saved
        // 首次默认：三盘齐备→PE，仅系统盘→直启，仅光盘→ISO，其余→PE
        val pe = wsp.getString(W_PE, "") ?: ""
        val iso = wsp.getString(W_ISO, "") ?: ""
        val sys = wsp.getString(W_SYS, "") ?: ""
        return when {
            pe.isNotBlank() && iso.isNotBlank() && sys.isNotBlank() -> "pe"
            sys.isNotBlank() -> "system"
            iso.isNotBlank() -> "iso"
            else -> "pe"
        }
    }

    private fun winBootLabel(target: String) = when (target) {
        "system" -> "系统盘直启"
        "iso" -> "ISO 光盘启动"
        else -> "PE 装系统"
    }

    private fun setWinBoot(target: String) {
        wsp.edit().putString(W_BOOT, target).apply()
        NiceToast.makeText(this, "启动模式已切换为：${winBootLabel(target)}", Toast.LENGTH_SHORT).show()
        refreshWindowsUi()
    }

    /** 刷新 Windows 页所有控件（选中态、文件名、圈圈、按钮）。 */
    private fun refreshWindowsUi() {
        if (!::winPeName.isInitialized) return
        val pe = wsp.getString(W_PE, "") ?: ""
        val iso = wsp.getString(W_ISO, "") ?: ""
        val sys = wsp.getString(W_SYS, "") ?: ""
        winPeName.text = if (pe.isNotBlank()) File(pe).name else "未选择"
        winIsoName.text = if (iso.isNotBlank()) File(iso).name else "未选择"
        winSysName.text = if (sys.isNotBlank()) File(sys).name else "未选择"

        // v3.0.82：启动模式三态切换——高亮当前选中段
        val target = winBootTarget()
        val segTargets = arrayOf("pe", "system", "iso")
        winBootSegs?.forEachIndexed { i, tv ->
            val on = segTargets.getOrNull(i) == target
            tv.background = if (on) glassPrimary(13f) else rounded(Color.TRANSPARENT, 13f)
            tv.setTextColor(if (on) C_BTN_TXT else C_SUB)
        }

        // 圈圈状态：按所选模式所需的盘判断就绪
        val ready = when (target) {
            "pe" -> pe.isNotBlank() && iso.isNotBlank() && sys.isNotBlank()
            "iso" -> iso.isNotBlank()
            else -> sys.isNotBlank()
        }
        val running = winVmRunning
        winRingIcon.visibility = View.GONE   // v3.0.69：去图标
        if (winListingSkus) {
            // v3.0.71：获取版本列表期间——圈圈转动 + 四段跑马灯（由定时器绘制，此处不碰步骤条）
            winRing.indeterminate = true; winRing.spin = 0f; startWinRingSpin(); winRing.invalidate()
            winRingPct.visibility = View.GONE
            winRingState.text = "正在获取 Win 下载列表"; winRingSub.text = "连接微软服务中，请稍候…"
        } else if (winIsoDownloading) {
            if (winIsoPhase == "signing") {
                // v3.0.75：签发官方直链阶段（下载之前）——转圈等待，绝不显示 100%
                winRing.indeterminate = true; winRing.spin = 0f; startWinRingSpin(); winRing.invalidate()
                winRingPct.visibility = View.GONE
                winRingState.text = "正在签发官方直链"; winRingSub.text = "连接微软服务器中，马上开始下载…"
            } else {
                // 真实进度条——圆弧按百分比推进，圈心数字同步；publishing 阶段为 100%
                winRing.indeterminate = false
                winRing.progress = winIsoPct.toFloat().coerceAtLeast(1f); winRing.invalidate()
                winRingPct.visibility = View.VISIBLE; winRingPct.text = "$winIsoPct%"
                winRingState.text = if (winIsoPhase == "publishing") "正在保存光盘镜像" else "正在下载 Win11 ISO"
                winRingSub.text = "灵动岛同步显示进度，完成后自动设为光盘"
            }
            updateWinSteps(1)
        } else if (running) {
            winRing.indeterminate = false; winRing.progress = 100f; winRing.invalidate()
            winRingPct.visibility = View.GONE
            winRingState.text = "Windows 运行中"; winRingSub.text = "点「进入原生显示」查看桌面"
            updateWinSteps(3)
        } else if (ready) {
            winRing.indeterminate = false; winRing.progress = 100f; winRing.invalidate()
            winRingPct.visibility = View.GONE
            winRingState.text = "就绪"; winRingSub.text = "可启动：${winBootLabel(target)}"
            updateWinSteps(3)
        } else {
            winRing.indeterminate = false; winRing.progress = 0f; winRing.invalidate()
            winRingPct.visibility = View.GONE
            winRingState.text = "Windows 就绪"
            winRingSub.text = when (target) {
                "pe" -> "导入 PE盘 + 光盘 + 系统盘后即可装系统"
                "iso" -> "导入或下载 ISO 光盘后即可从光盘启动"
                else -> "导入/新建系统盘后即可直启"
            }
            updateWinSteps(when { pe.isNotBlank() -> 1; iso.isNotBlank() -> 2; else -> 0 })
        }
        winPrimary.text = if (winIsoDownloading) "下载中，请稍候…" else when (target) {
            "pe" -> "从 PE 启动装系统"
            "iso" -> "从 ISO 光盘启动"
            else -> "从系统盘启动"
        }
        winPrimary.isEnabled = !winIsoDownloading
    }

    private fun pickWinFile(req: Int, title: String) {
        runCatching {
            startActivityForResult(Intent(this, FilePickerActivity::class.java).putExtra("title", title), req)
        }.onFailure { NiceToast.makeText(this, "无法打开文件管理：${it.message}", Toast.LENGTH_LONG).show() }
    }

    private fun onWinPrimaryClick() {
        if (winIsoDownloading) { NiceToast.makeText(this, "ISO 下载中，请稍候", Toast.LENGTH_SHORT).show(); return }
        if (runCatching { GunyahManager.isVmRunning() }.getOrDefault(false)) {
            confirmWinStop(); return
        }
        val target = winBootTarget()
        val pe = wsp.getString(W_PE, "") ?: ""
        val iso = wsp.getString(W_ISO, "") ?: ""
        val sys = wsp.getString(W_SYS, "") ?: ""
        when (target) {
            "pe" -> {
                if (pe.isBlank()) { NiceToast.makeText(this, "请先导入 PE 启动盘", Toast.LENGTH_LONG).show(); return }
                if (iso.isBlank()) { NiceToast.makeText(this, "请先导入或下载安装光盘 ISO", Toast.LENGTH_LONG).show(); return }
                if (sys.isBlank()) { NiceToast.makeText(this, "请先导入或新建系统盘 C 盘", Toast.LENGTH_LONG).show(); return }
            }
            "iso" -> {
                if (iso.isBlank()) { NiceToast.makeText(this, "请先导入或下载 ISO 光盘", Toast.LENGTH_LONG).show(); return }
            }
            else -> {
                if (sys.isBlank()) { NiceToast.makeText(this, "请先导入或新建系统盘 C 盘", Toast.LENGTH_LONG).show(); return }
            }
        }
        doWinBoot(pe, iso, sys, target)
    }

    /** 参考 MainActivity.configFor(MODE_WIN11) 构造 Config 并启动（无控制台，复用 Linux 的启动链）。 */
    private fun doWinBoot(pe: String, iso: String, sys: String, target: String) {
        if (!deviceSupported) { NiceToast.makeText(this, "此设备不支持 Gunyah 虚拟化，无法使用", Toast.LENGTH_LONG).show(); return }
        if (sp.getBoolean(K_NEED_REBOOT, false)) {
            NiceToast.makeText(this, "请先在 Linux 页完成重启使内核模块生效", Toast.LENGTH_LONG).show(); return
        }
        getSharedPreferences("native_disp", Context.MODE_PRIVATE).edit()
            .putBoolean("fullscreen_mode", true).putBoolean("grub_gesture_on", true).apply()
        BootLaunchState.begin()
        val cfg = GunyahManager.loadConfig(this).apply {
            // v3.1.06：自定义配置开启时保留用户设的 CPU/内存，不再用默认值覆盖。
            // 群友反馈「开 6 核开机还是 4 核」根因就在这里——旧代码无条件 cpus=4
            // 还 saveConfig 写回磁盘，把面板保存的值冲掉。
            name = "win11"
            if (!customConfig) { memMB = 6144; cpus = 4 }
            resolution = "720x1584"
            // v3.1.10：用户开了外部 VNC 开关时保留 vnc 后端，别在启动时冲掉（群友反馈开关被自动关闭）
            if (!externalVnc) displayBackend = "android"
            pciUseToolchainCrosvm = true; audio = true; network = true
            applyDisplayMode("win")
            // v3.0.88：三个模式严格对应各自的引导盘——
            // 固件对「挂到光盘位的 ISO」默认优先引导（SCSI CD-ROM 不带 bootindex），
            // 所以非光盘启动模式绝不能把 ISO 放 cdRom 位，否则会抢在 PE/系统盘前面启动。
            extraDisks.clear()
            when (target) {
                "pe" -> {
                    // PE 装系统：只有 PE 盘作引导盘(bootindex=1)；
                    // ISO 挪到数据盘位(识别为 ISO→SCSI CD-ROM，无 bootindex，PE 内可浏览安装源)；
                    // 系统盘作安装目标放 extraDisk(bootindex=10，最低，不抢引导)。
                    bootDisk = pe; bootDiskRo = false
                    cdRom = ""; systemDisk = ""; dataDisk = iso; bootOrder = "disk"
                    // v3.0.92：ISO 必须走 scsi-block 光驱，Windows PE 才认 ISO9660 安装源。
                    // 引导靠 PE 盘 bootindex=1 + 干净 NVRAM；光驱无 bootindex 按规范最低优先级。
                    // (v3.0.90/91 改裸盘虽不抢启动，但 PE 不认 ISO9660，用户看不到安装源，故回退。)
                    dataIsoAsDisk = false
                    if (sys.isNotBlank()) extraDisks.add(GunyahManager.ExtraDisk("系统盘", sys, ro = false))
                }
                "iso" -> {
                    // ISO 光盘启动：光盘作唯一引导(bootindex=1)；系统盘可选作数据盘(不抢引导)
                    bootDisk = ""; systemDisk = ""; cdRom = iso; dataDisk = ""; bootOrder = "cdrom"
                    if (sys.isNotBlank()) extraDisks.add(GunyahManager.ExtraDisk("系统盘", sys, ro = false))
                }
                else -> {
                    // 系统盘直启：只挂装好的 C 盘作引导，绝不挂 ISO
                    systemDisk = sys; systemDiskRo = false
                    bootDisk = ""; cdRom = ""; dataDisk = ""; bootOrder = "disk"
                }
            }
        }
        GunyahManager.saveConfig(this, cfg)
        runCatching {
            val priv = GunyahManager.privateDir(this)
            File(priv, "boot.log").writeText("")
            File(priv, com.gunyah.andnuxvm.core.BootLog.ROTATED_TAIL).delete()
        }
        winRingState.text = "正在启动 Windows"
        winRingSub.text = "UEFI 初始化 → 加载系统 → 进入显示器"
        winRing.indeterminate = true; winRing.invalidate()
        bootStartAt = System.currentTimeMillis()
        bootPolling = true

        // 后台下发
        Thread {
            val mainDisk = if (cfg.bootDisk.isNotBlank()) cfg.bootDisk
                else if (cfg.systemDisk.isNotBlank()) cfg.systemDisk
                else cfg.cdRom   // ISO 光盘启动：光盘即主启动介质
            // v3.0.89：只校验主引导盘——v3.0.88 曾对 dataDisk/extraDisks 全部校验，
            // 但 pathExists 对新建盘/下载 ISO 等路径会误判，导致三盘齐备仍被拦下无法启动。
            // 其余盘位交给 GunyahManager.start 内部处理，不再在 UI 层激进拦截。
            when {
                mainDisk.isBlank() -> BootLaunchState.fail("未选择 PE盘/系统盘/光盘")
                !pathExists(mainDisk) -> BootLaunchState.fail("启动盘文件不存在或已移动")
                else -> {
                    val (tok, tmsg) = GunyahManager.ensureToolchain(this)
                    if (!tok) BootLaunchState.fail("工具链不齐 → $tmsg")
                    else {
                        val (ok, msg) = GunyahManager.start(this, cfg)
                        if (ok) BootLaunchState.launched() else BootLaunchState.fail(msg)
                    }
                }
            }
        }.start()

        // 轮询：更新秒数 + 检测 UEFI / 失败 / 超时
        Thread {
            val logFile = File(GunyahManager.privateDir(this), "boot.log")
            val timeoutMs = 8 * 60 * 1000L
            while (bootPolling) {
                val elapsed = System.currentTimeMillis() - bootStartAt
                val txt = runCatching { if (logFile.exists()) logFile.readText(Charsets.UTF_8) else "" }.getOrDefault("")
                val uefiReady = txt.contains("UEFI 帧缓冲已就绪") || txt.contains("检测到 uefi: UEFI 帧缓冲已就绪")
                val crashed = txt.contains("启动失败") || (txt.contains("[!!]") &&
                    (txt.contains("MEM_ACCEPT") || txt.contains("SHIM DIED") || txt.contains("gave up")))
                val preflightFail = BootLaunchState.failReason
                when {
                    uefiReady -> {
                        bootPolling = false
                        ui.post { if (!isFinishing && !isDestroyed) { refreshWindowsUi(); jumpToDisplay() } }
                        break
                    }
                    preflightFail != null || crashed || elapsed > timeoutMs -> {
                        bootPolling = false
                        val reason = preflightFail ?: if (elapsed > timeoutMs) "启动超时" else "启动失败，请查看 boot.log"
                        ui.post {
                            if (!isFinishing && !isDestroyed) {
                                winRing.indeterminate = false
                                NiceToast.makeText(this@LinuxHomeActivity, "Windows 启动失败：${reason.take(80)}", Toast.LENGTH_LONG).show()
                                refreshWindowsUi()
                            }
                        }
                        break
                    }
                    else -> {
                        val sec = (elapsed / 1000).toInt()
                        ui.post {
                            if (!isFinishing && !isDestroyed && homeTab == HomeTab.WINDOWS) {
                                winRingIcon.visibility = View.GONE; winRingPct.visibility = View.VISIBLE
                                winRingPct.text = "${sec}s"
                            }
                        }
                    }
                }
                Thread.sleep(400)
            }
        }.start()
    }

    private fun confirmWinStop() = showStyledConfirm(
        "停止虚拟机", "确定停止当前 Windows 虚拟机？未保存的内容可能丢失。",
        "停止", true, "■",
    ) { winStopVm() }

    private fun winStopVm() {
        bootPolling = false
        Thread {
            val (ok, msg) = GunyahManager.stop(this@LinuxHomeActivity)
            ui.post {
                NiceToast.makeText(this@LinuxHomeActivity, if (ok) "已停止" else "停止: $msg", Toast.LENGTH_SHORT).show()
                refreshWindowsUi()
            }
        }.start()
    }

    /** 新建 Windows 系统盘（空白 qcow2）—— v3.0.82：iOS27 白卡风格，与 Linux 页同款。 */
    private fun showWinCreateDiskDialog() {
        showIosDiskDialog(
            title = "新建 Windows 系统盘", nameDefault = "win-disk",
            sizeHint = "容量（真实 qcow2 稀疏盘，实际占用更小）",
            primary = "创建系统盘" to { name, size -> doWinCreateDisk(name, size) },
            rowButtons = listOf("取消" to { _, _ -> }),
        )
    }

    private fun doWinCreateDisk(name: String, sizeGB: Int) {
        NiceToast.makeText(this, "正在创建 $sizeGB GB 系统盘…", Toast.LENGTH_SHORT).show()
        Thread {
            val r = GunyahManager.createQcow2Disk(this, name, sizeGB)
            ui.post {
                if (isFinishing || isDestroyed) return@post
                r.fold(
                    onSuccess = { path ->
                        wsp.edit().putString(W_SYS, path).apply()
                        refreshWindowsUi()
                        NiceToast.makeText(this, "系统盘已创建：$path", Toast.LENGTH_LONG).show()
                    },
                    onFailure = { e -> AlertDialog.Builder(this).setTitle("建盘失败").setMessage(e.message ?: "未知错误").setPositiveButton("确定", null).show() },
                )
            }
        }.start()
    }

    /** 在线下载 Win11 ARM ISO：异步 handshake → listSkus → 弹出版本列表 → 交给 IsoDownloadService。 */
    private fun startWinIsoDownload() {
        if (IsoDownloadService.running) { NiceToast.makeText(this, "已有 ISO 下载任务在进行", Toast.LENGTH_SHORT).show(); return }
        // v3.0.71：获取版本列表期间，顶部四段步骤条跑马灯 + 圈圈转动反馈
        winListingSkus = true
        winMarqueeIdx = -1
        ui.removeCallbacks(winMarqueeRunnable)
        ui.post(winMarqueeRunnable)
        refreshWindowsUi()
        Thread {
            val skus = runCatching {
                val sid = com.gunyah.andnuxvm.core.Win11IsoDownloader.handshake()
                com.gunyah.andnuxvm.core.Win11IsoDownloader.listSkus(sid)
            }.getOrNull()
            ui.post {
                if (isFinishing || isDestroyed) return@post
                winListingSkus = false
                ui.removeCallbacks(winMarqueeRunnable)
                refreshWindowsUi()
                if (skus.isNullOrEmpty()) {
                    AlertDialog.Builder(this).setTitle("获取版本失败")
                        .setMessage("无法连接微软下载服务，请检查网络（可能需要海外出口）。也可点「导入」选择本地 ISO。")
                        .setPositiveButton("知道了", null).show()
                    return@post
                }
                val labels = skus.map { "${it.label} · ${it.language}" }.toTypedArray()
                AlertDialog.Builder(this).setTitle("选择 Win11 ARM 版本").setItems(labels) { _, which ->
                    val sku = skus[which]
                    winIsoDownloading = true
                    winIsoPct = 0
                    winIsoPhase = "signing"    // v3.0.75：选完版本立即进入"签发"态，转圈等待，避免闪 100%
                    refreshWindowsUi()
                    IsoDownloadService.start(this@LinuxHomeActivity, sku.id, sku.label)
                }.setNegativeButton("取消", null).show()
            }
        }.start()
    }

    /** v3.0.71：获取版本列表期间四段步骤条跑马灯——当前段亮色渐变，其余暗轨道。 */
    private fun paintWinStepsMarquee() {
        if (!::winStepsRow.isInitialized) return
        val grads = STEP_GRADS
        for (i in 0 until winStepsRow.childCount) {
            val seg = winStepsRow.getChildAt(i) as LinearLayout
            val bar = seg.findViewWithTag<View>("bar")
            val lab = seg.findViewWithTag<TextView>("lab")
            val g = grads.getOrElse(i) { grads[grads.size - 1] }
            if (i == winMarqueeIdx) {
                bar.background = roundedGradient(g, 3f); lab.setTextColor(g[1]); lab.typeface = FONT_BOLD
            } else {
                bar.background = rounded(C_TRACK, 3f); lab.setTextColor(C_SUB); lab.typeface = FONT_REG
            }
        }
    }

    /** v3.0.71：Windows 圈圈旋转（获取列表期间），indeterminate 变 false 时自动停止。 */
    private fun startWinRingSpin() {
        winSpinRunnable?.let { ui.removeCallbacks(it) }
        lateinit var step: Runnable
        step = Runnable {
            if (!::winRing.isInitialized || !winRing.indeterminate) { winSpinRunnable = null; return@Runnable }
            winRing.spin = (winRing.spin + 8f) % 360f
            winRing.invalidate()
            ui.postDelayed(step, 40)
        }
        winSpinRunnable = step
        ui.post(step)
    }

    /** 注册 Win11 ISO 下载广播：进度更新 Windows 圈圈；完成自动设为光盘。 */
    private fun registerWinIsoReceiver() {
        winIsoReceiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context?, intent: Intent?) {
                if (intent?.action != IsoDownloadService.ACTION_STATE) return
                val phaseS = intent.getStringExtra("phase") ?: ""
                val pct = intent.getIntExtra("percent", 0)
                when (phaseS) {
                    "downloading", "publishing", "signing" -> {
                        winIsoDownloading = true
                        winIsoPhase = phaseS                 // v3.0.75：阶段驱动 UI，签发阶段转圈、保存阶段 100%
                        // v3.0.75 修复：signing 是下载之前的签发阶段，绝不能显示 100%；
                        // 只有 publishing（下载完成、搬到本地）才是 100%，downloading 用真实百分比。
                        winIsoPct = when (phaseS) {
                            "publishing" -> 100
                            "signing" -> 0
                            else -> pct
                        }
                        refreshWindowsUi()
                    }
                    "done" -> {
                        winIsoDownloading = false
                        winIsoPhase = ""
                        val path = intent.getStringExtra("path") ?: ""
                        if (path.isNotBlank()) wsp.edit().putString(W_ISO, path).apply()
                        refreshWindowsUi()
                        NiceToast.makeText(this@LinuxHomeActivity, "Win11 ISO 下载完成，已设为安装光盘", Toast.LENGTH_LONG).show()
                    }
                    "cancelled", "failed" -> {
                        winIsoDownloading = false
                        winIsoPhase = ""
                        refreshWindowsUi()
                        if (phaseS == "failed") NiceToast.makeText(this@LinuxHomeActivity, "ISO 下载失败，请重试或导入本地", Toast.LENGTH_LONG).show()
                    }
                }
            }
        }
        val f = IntentFilter(IsoDownloadService.ACTION_STATE)
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(winIsoReceiver, f, Context.RECEIVER_NOT_EXPORTED)
        else registerReceiver(winIsoReceiver, f)
    }

    // ---------------- UI 工具 ----------------
    private val MATCH = ViewGroup.LayoutParams.MATCH_PARENT
    private val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT

    private fun cardParams(left: Float, top: Float, right: Float, bottom: Float = 0f): LinearLayout.LayoutParams =
        LinearLayout.LayoutParams(MATCH, WRAP).apply {
            val d = resources.displayMetrics.density
            leftMargin = (left * d).toInt(); topMargin = (top * d).toInt()
            rightMargin = (right * d).toInt(); bottomMargin = (bottom * d).toInt()
        }

    private infix fun Int.to(other: Int): LinearLayout.LayoutParams = LinearLayout.LayoutParams(this, other)

    private fun rounded(color: Int, radiusDp: Float, stroke: Int = Color.TRANSPARENT): GradientDrawable =
        GradientDrawable().apply {
            setColor(color)
            cornerRadius = resources.displayMetrics.density * radiusDp
            setStroke((resources.displayMetrics.density * 1.6f).toInt().coerceAtLeast(1), stroke)
        }

    private fun roundedGradient(colors: IntArray, radiusDp: Float): GradientDrawable =
        GradientDrawable().apply {
            this.colors = colors
            orientation = GradientDrawable.Orientation.TL_BR
            cornerRadius = resources.displayMetrics.density * radiusDp
        }

    // ---- v3.0.80 iOS27 干净卡片工具 ----
    /** 卡片背景：近实白填充 + 淡描边 + 柔和落影（模拟 iOS 卡片的干净立体感，低模糊）。 */
    private fun glass(radiusDp: Float = 20f, soft: Boolean = false): android.graphics.drawable.Drawable {
        val d = resources.displayMetrics.density
        val fill = GradientDrawable().apply {
            setColor(if (soft) GLASS_FILL_SOFT else GLASS_FILL)
            cornerRadius = radiusDp * d
            setStroke((1f * d).toInt().coerceAtLeast(1), GLASS_EDGE_TOP)
        }
        // 落影层：略小的灰色圆角底，向下偏移 2dp 露出底边形成柔和阴影
        val shadow = GradientDrawable().apply {
            setColor(CARD_SHADOW)
            cornerRadius = radiusDp * d
        }
        return android.graphics.drawable.LayerDrawable(arrayOf(shadow, fill)).apply {
            setLayerInset(0, (1.5f * d).toInt(), (3f * d).toInt(), (1.5f * d).toInt(), 0)
            setLayerInset(1, 0, 0, 0, (2f * d).toInt())
        }
    }

    /** v3.0.80 主按钮：近实白底 + 细粉描边 + 淡粉落影 + 黑字（iOS27 预览同款）。 */
    private fun whiteBtn(radiusDp: Float = 18f): android.graphics.drawable.Drawable {
        val d = resources.displayMetrics.density
        val fill = GradientDrawable().apply {
            setColor(if (nightMode) Color.parseColor("#2C2C2E") else Color.WHITE)
            cornerRadius = radiusDp * d
            setStroke((1.2f * d).toInt().coerceAtLeast(1),
                Color.parseColor(if (nightMode) "#5A3A48" else "#FFD3E2"))
        }
        val shadow = GradientDrawable().apply {
            setColor(Color.parseColor(if (nightMode) "#3A1F2A" else "#FFC4D8"))
            cornerRadius = radiusDp * d
        }
        return android.graphics.drawable.LayerDrawable(arrayOf(shadow, fill)).apply {
            setLayerInset(0, (1.5f * d).toInt(), (4f * d).toInt(), (1.5f * d).toInt(), 0)
            setLayerInset(1, 0, 0, 0, (2f * d).toInt())
        }
    }

    /** 点缀渐变（玫红→橙）：仅用于进度环、选中 tab 等强调元素。 */
    private fun glassPrimary(radiusDp: Float = 18f): android.graphics.drawable.Drawable {
        val d = resources.displayMetrics.density
        return android.graphics.drawable.LayerDrawable(arrayOf(
            GradientDrawable().apply {
                colors = intArrayOf(C_VIVID1, C_VIVID2)
                orientation = GradientDrawable.Orientation.TL_BR
                cornerRadius = radiusDp * d
            },
            GradientDrawable().apply {
                setColor(Color.TRANSPARENT)
                cornerRadius = radiusDp * d
                setStroke((1.2f * d).toInt().coerceAtLeast(1), GLASS_EDGE_TOP)
            }
        ))
    }

    /** v3.0.80：纯色清爽背景，去掉浓光斑；只保留顶部一抹极淡色调让纯色不死板。 */
    private class GlassBackdrop(ctx: Context, private val night: Boolean) : View(ctx) {
        override fun onDraw(c: Canvas) {
            val w = width; val h = height
            if (w <= 0 || h <= 0) return
            c.drawColor(Color.parseColor(if (night) "#1C1C1E" else "#F4F4F8"))
            // 顶部极淡一层：浅底一抹冷白、深底一抹柔光，几乎不可见，只为层次感
            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = RadialGradient(w * 0.5f, 0f, h * 0.7f,
                    Color.parseColor(if (night) "#242428" else "#FFFFFF"),
                    Color.TRANSPARENT, Shader.TileMode.CLAMP)
            }
            c.drawRect(0f, 0f, w.toFloat(), h.toFloat(), paint)
        }
    }
}
