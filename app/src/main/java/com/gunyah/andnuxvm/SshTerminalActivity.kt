package com.gunyah.andnuxvm

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.gunyah.andnuxvm.core.NiceToast
import com.jcraft.jsch.ChannelShell
import com.jcraft.jsch.JSch
import com.jcraft.jsch.JSchException
import java.io.OutputStream
import java.nio.charset.StandardCharsets
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 内置 SSH 终端：从宿主机（本 APP）SSH 连进 AndnuxVM 里运行的 Linux guest。
 *
 * guest 通过 virtio-net 拿到 192.168.100.x（宿主机网关 192.168.100.1），
 * 只要 guest 里跑了 sshd，本页即可交互式操作 guest 的命令行。
 * 用 JSch 的 ChannelShell + PTY 实现真正交互式 shell（支持提示符、vim、top 等）。
 */
class SshTerminalActivity : Activity() {

    private val ui = Handler(Looper.getMainLooper())
    private val connected = AtomicBoolean(false)
    private var session: com.jcraft.jsch.Session? = null
    private var channel: ChannelShell? = null
    private var out: OutputStream? = null
    private var readThread: Thread? = null

    private lateinit var outView: TextView
    private lateinit var scroll: ScrollView
    private lateinit var input: EditText
    private lateinit var btnConnect: Button
    private lateinit var statusView: TextView
    private lateinit var etHost: EditText
    private lateinit var etPort: EditText
    private lateinit var etUser: EditText
    private lateinit var etPass: EditText
    private lateinit var formBox: LinearLayout

    private val prefs by lazy { getSharedPreferences("ssh_terminal", Context.MODE_PRIVATE) }
    private val d get() = resources.displayMetrics.density
    private fun pad(dp: Int) = (dp * d).toInt()

    // 终端配色（等宽绿字黑底，经典终端观感，深浅主题一致）
    private val termBg = Color.parseColor("#0B0F16")
    private val termFg = Color.parseColor("#C8E6C9")

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        title = "SSH 终端"

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#12161F"))
        }

        // ---- 连接表单 ----
        formBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#1E2430"))
            setPadding(pad(14), pad(12), pad(14), pad(12))
        }
        val formTitle = TextView(this).apply {
            text = "连接 Linux 虚拟机"
            textSize = 14f; setTextColor(Color.parseColor("#4FB0F5"))
            typeface = Typeface.DEFAULT_BOLD
            setPadding(0, 0, 0, pad(8))
        }
        formBox.addView(formTitle)

        val hostRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        etHost = editText("192.168.100.10", 1f)
        etPort = editText("22", 0f).apply { minimumWidth = pad(60) }
        hostRow.addView(label("地址"), LinearLayout.LayoutParams(pad(44), ViewGroup.LayoutParams.WRAP_CONTENT))
        hostRow.addView(etHost, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { rightMargin = pad(6) })
        hostRow.addView(etPort, LinearLayout.LayoutParams(pad(66), ViewGroup.LayoutParams.WRAP_CONTENT))
        formBox.addView(hostRow)

        val userRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(0, pad(6), 0, 0) }
        etUser = editText("root", 1f)
        etPass = editText("", 1f).apply { inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD }
        userRow.addView(label("用户"), LinearLayout.LayoutParams(pad(44), ViewGroup.LayoutParams.WRAP_CONTENT))
        userRow.addView(etUser, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { rightMargin = pad(6) })
        userRow.addView(label("密码"), LinearLayout.LayoutParams(pad(40), ViewGroup.LayoutParams.WRAP_CONTENT))
        userRow.addView(etPass, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        formBox.addView(userRow)

        statusView = TextView(this).apply {
            text = "提示：guest 需先安装并启动 sshd（见底部「sshd 安装引导」）"
            textSize = 11f; setTextColor(Color.parseColor("#93A0B4"))
            setPadding(0, pad(8), 0, 0)
        }
        formBox.addView(statusView)

        val btnRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, pad(10), 0, 0) }
        btnConnect = Button(this).apply {
            text = "连接"; textSize = 13f
            setBackgroundColor(Color.parseColor("#2E9FE0")); setTextColor(Color.WHITE)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            setOnClickListener { onConnect() }
        }
        btnRow.addView(btnConnect, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { rightMargin = pad(6) })
        val btnGuide = Button(this).apply {
            text = "sshd 安装引导"; textSize = 13f
            setBackgroundColor(Color.parseColor("#2A3442")); setTextColor(Color.parseColor("#C8D6E8"))
            setOnClickListener { showSshdGuide() }
        }
        btnRow.addView(btnGuide, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        formBox.addView(btnRow)
        root.addView(formBox, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        // ---- 终端输出区 ----
        outView = TextView(this).apply {
            text = ""
            textSize = 12.5f
            setTextColor(termFg)
            typeface = Typeface.MONOSPACE
            setTextIsSelectable(true)
            setPadding(pad(10), pad(10), pad(10), pad(10))
        }
        scroll = ScrollView(this).apply {
            setBackgroundColor(termBg)
            addView(outView)
        }
        root.addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f).apply { topMargin = pad(10) })

        // ---- 输入行 ----
        val inputRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(Color.parseColor("#1E2430"))
            setPadding(pad(10), pad(8), pad(10), pad(8))
        }
        input = EditText(this).apply {
            hint = "输入命令，回车发送…"
            textSize = 13f
            setTextColor(Color.WHITE)
            setHintTextColor(Color.parseColor("#6F7E93"))
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            imeOptions = EditorInfo.IME_ACTION_SEND
            setOnEditorActionListener { _, actionId, _ ->
                if (actionId == EditorInfo.IME_ACTION_SEND) { sendCommand(); true } else false
            }
            setOnKeyListener { _, keyCode, event ->
                if (keyCode == android.view.KeyEvent.KEYCODE_ENTER && event.action == android.view.KeyEvent.ACTION_DOWN) {
                    sendCommand(); true
                } else false
            }
        }
        inputRow.addView(input, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        val btnSend = Button(this).apply {
            text = "发送"; textSize = 12f
            setBackgroundColor(Color.parseColor("#2E9FE0")); setTextColor(Color.WHITE)
            setOnClickListener { sendCommand() }
        }
        inputRow.addView(btnSend, LinearLayout.LayoutParams(pad(72), ViewGroup.LayoutParams.WRAP_CONTENT).apply { leftMargin = pad(6) })
        root.addView(inputRow, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        setContentView(root)

        // 恢复上次配置
        etHost.setText(prefs.getString("host", "192.168.100.10"))
        etPort.setText(prefs.getString("port", "22"))
        etUser.setText(prefs.getString("user", "root"))
        etPass.setText(prefs.getString("pass", ""))
        appendLine("AndnuxVM SSH 终端就绪。")
        appendLine("1) 启动 Linux 虚拟机并确认 sshd 已运行")
        appendLine("2) 填入 guest 的 IP（默认 192.168.100.10）与用户密码")
        appendLine("3) 点「连接」，成功后即可在此敲命令操作 guest。")
    }

    private fun label(text: String) = TextView(this).apply {
        this.text = text; textSize = 12f; setTextColor(Color.parseColor("#93A0B4"))
    }

    private fun editText(hint: String, weight: Float): EditText = EditText(this).apply {
        this.hint = hint
        textSize = 13f
        setTextColor(Color.WHITE)
        setHintTextColor(Color.parseColor("#6F7E93"))
        setBackgroundColor(Color.parseColor("#12161F"))
        setPadding(pad(8), pad(7), pad(8), pad(7))
        isSingleLine = true
    }

    private fun onConnect() {
        if (connected.get()) { disconnect(); return }
        val host = etHost.text.toString().trim()
        val port = etPort.text.toString().trim().toIntOrNull() ?: 22
        val user = etUser.text.toString().trim()
        val pass = etPass.text.toString()
        if (host.isEmpty()) { NiceToast.makeText(this, "请输入 guest 的 IP", Toast.LENGTH_SHORT).show(); return }
        if (user.isEmpty()) { NiceToast.makeText(this, "请输入用户名", Toast.LENGTH_SHORT).show(); return }

        // 记住配置（密码仅本地保存，方便下次连接）
        prefs.edit().putString("host", host).putString("port", port.toString())
            .putString("user", user).putString("pass", pass).apply()

        btnConnect.isEnabled = false
        btnConnect.text = "连接中…"
        statusView.text = "正在连接 $host:$port …"
        appendLine("\n[SSH] 连接 $host:$port 作为 $user …")

        Thread {
            try {
                // v3.0.29 诊断：打印宿主机内核到 guest 的真实选路 + 策略规则，
                // 无论连接成败都能据此定位 NoRouteToHost 的根因。
                if (host.startsWith("192.168.100.")) {
                    val diag = com.gunyah.andnuxvm.core.RootShell.exec(
                        "echo '[route]'; ip route get $host 2>&1 | head -2; " +
                        "echo '[rules]'; ip rule 2>/dev/null | grep -E '192.168.100|200' | head -8; " +
                        "echo '[neigh]'; ip -4 neigh show dev gunybr0 2>/dev/null | head -6; " +
                        "echo '[fw]'; iptables -S OUTPUT 2>/dev/null | grep -iE '192.168.100|reject' | head -6",
                        timeoutMs = 6000
                    ).stdout.trim()
                    ui.post { appendLine("[诊断]\n$diag") }
                }
                val jsch = JSch()
                val s = jsch.getSession(user, host, port)
                s.setPassword(pass)
                s.setConfig("StrictHostKeyChecking", "no")
                s.timeout = 15000
                // v3.0.29：把 TCP socket 显式绑定到 guest 网关地址（192.168.100.1，
                // 配在 gunybr0/gunytap0 上）。网络脚本的策略路由 `to 192.168.100.0/24
                // lookup 200` 会让宿主机发往 guest 的包进 guest 出网表，源地址选错 →
                // NoRouteToHostException。绑定本地源 IP 后走确定的直连接口，绕过歧义。
                // 仅当目标是 192.168.x 网段的 guest 时绑定；公网地址不绑定。
                if (host.startsWith("192.168.100.")) {
                    // 连接前用 root 补一条最高优先级的直连规则，确保宿主机→guest 的包
                    // 走 bridge 而不是被 `to ... lookup 200` 拽进出网表。幂等，重复无害。
                    runCatching {
                        com.gunyah.andnuxvm.core.RootShell.exec(
                            "ip rule del to $host/32 lookup main pref 1000 2>/dev/null; " +
                            "ip rule add to $host/32 lookup main pref 1000 2>/dev/null; " +
                            // 静态 ARP：guest MAC 由网络脚本写死 52:54:00:12:34:56，
                            // 直接填进邻居表，绕过 ARP 广播无回应的问题（EHOSTUNREACH 根因）。
                            "ip neigh replace $host lladdr 52:54:00:12:34:56 dev gunybr0 nud permanent 2>/dev/null; " +
                            "ip neigh replace $host lladdr 52:54:00:12:34:56 dev gunytap0 nud permanent 2>/dev/null; " +
                            // 关闭 rp_filter：bridge/tap 非对称路径可能被内核反向校验丢包。
                            "echo 0 >/proc/sys/net/ipv4/conf/all/rp_filter 2>/dev/null; " +
                            "echo 0 >/proc/sys/net/ipv4/conf/gunybr0/rp_filter 2>/dev/null; " +
                            "echo 0 >/proc/sys/net/ipv4/conf/gunytap0/rp_filter 2>/dev/null; " +
                            "ip route flush cache 2>/dev/null",
                            timeoutMs = 8000
                        )
                    }
                    s.setSocketFactory(object : com.jcraft.jsch.SocketFactory {
                        override fun createSocket(h: String, p: Int): java.net.Socket {
                            val sock = java.net.Socket()
                            return try {
                                // 优先绑定网关地址走确定接口
                                sock.bind(java.net.InetSocketAddress("192.168.100.1", 0))
                                sock.connect(java.net.InetSocketAddress(h, p), 15000)
                                sock
                            } catch (bindErr: Exception) {
                                // 网关地址可能不在本地（网络降级/未启动），回退到普通 socket
                                val plain = java.net.Socket()
                                plain.connect(java.net.InetSocketAddress(h, p), 15000)
                                plain
                            }
                        }
                        override fun getInputStream(sock: java.net.Socket) = sock.getInputStream()
                        override fun getOutputStream(sock: java.net.Socket) = sock.getOutputStream()
                    })
                }
                s.connect()
                val ch = s.openChannel("shell") as ChannelShell
                ch.setPty(true)
                // 终端类型与尺寸：让 guest 的提示符/vim/top 正常渲染
                ch.setEnv("TERM", "xterm-256color")
                ch.setPtySize(80, 24, 640, 320)
                val inputStream = ch.inputStream
                val outputStream = ch.outputStream
                ch.connect()
                session = s
                channel = ch
                out = outputStream
                connected.set(true)

                ui.post {
                    btnConnect.isEnabled = true
                    btnConnect.text = "断开"
                    statusView.text = "● 已连接 $host — 在下方输入命令"
                    appendLine("[SSH] 连接成功。")
                }
                // 后台读 guest 输出
                val buf = ByteArray(8192)
                while (connected.get() && ch.isConnected && !ch.isEOF) {
                    val n = inputStream.read(buf)
                    if (n <= 0) break
                    val text = String(buf, 0, n, StandardCharsets.UTF_8)
                    ui.post { appendRaw(text) }
                }
                ui.post {
                    if (connected.get()) {
                        appendLine("\n[SSH] 连接已断开。")
                        resetUi()
                    }
                }
            } catch (e: JSchException) {
                val msg = e.message ?: "未知错误"
                ui.post {
                    btnConnect.isEnabled = true
                    btnConnect.text = "连接"
                    statusView.text = "连接失败：$msg"
                    appendLine("[SSH] 连接失败：$msg")
                    appendLine("[SSH] 常见原因：guest 未装/未启动 sshd、IP 不对、密码错误、guest 防火墙拦 22 端口。")
                    NiceToast.makeText(this@SshTerminalActivity, "连接失败：$msg", Toast.LENGTH_LONG).show()
                }
            } catch (e: Exception) {
                ui.post {
                    btnConnect.isEnabled = true
                    btnConnect.text = "连接"
                    statusView.text = "错误：${e.message}"
                    appendLine("[SSH] 错误：${e.message}")
                }
            }
        }.start()
    }

    private fun sendCommand() {
        val cmd = input.text.toString()
        if (cmd.isEmpty()) return
        input.setText("")
        if (!connected.get() || out == null) {
            appendLine("[提示] 尚未连接 SSH，命令未发送。")
            return
        }
        appendRaw("$cmd\n")
        try {
            out!!.write((cmd + "\n").toByteArray(StandardCharsets.UTF_8))
            out!!.flush()
        } catch (e: Exception) {
            appendLine("[SSH] 发送失败：${e.message}")
        }
    }

    private fun disconnect() {
        connected.set(false)
        try { channel?.disconnect() } catch (_: Throwable) { }
        try { session?.disconnect() } catch (_: Throwable) { }
        channel = null; session = null; out = null
        resetUi()
        appendLine("\n[SSH] 已手动断开。")
    }

    private fun resetUi() {
        connected.set(false)
        ui.post {
            btnConnect.isEnabled = true
            btnConnect.text = "连接"
            statusView.text = "提示：guest 需先安装并启动 sshd（见「sshd 安装引导」）"
        }
    }

    private fun appendLine(s: String) = appendRaw(s + "\n")

    private fun appendRaw(s: String) {
        outView.append(s)
        // 限制输出长度，避免长时间运行内存暴涨
        if (outView.text.length > 20000) {
            val keep = outView.text.substring(outView.text.length - 12000)
            outView.text = keep
        }
        scroll.post { scroll.fullScroll(View.FOCUS_DOWN) }
    }

    /** sshd 安装引导：分发行版命令 + 一键复制。 */
    private fun showSshdGuide() {
        val guide = """
【在 Linux 虚拟机里装 SSH 服务端】

1. 先进 Linux 图形界面，打开终端（Ctrl+Alt+T 或应用菜单里的 Terminal）。

2. 按你的发行版执行：

• Ubuntu / Debian / Kali / deepin：
  sudo apt update
  sudo apt install -y openssh-server
  sudo systemctl enable --now ssh

• Fedora / openEuler：
  sudo dnf install -y openssh-server
  sudo systemctl enable --now sshd

• Arch / Manjaro：
  sudo pacman -S openssh
  sudo systemctl enable --now sshd

3. 设 root 密码（若要用 root 登录）：
  sudo passwd root
  并编辑 /etc/ssh/sshd_config，把 PermitRootLogin 设为 yes 后重启：
  sudo systemctl restart ssh

4. 查 guest 的 IP：
  ip addr show   （找 192.168.100.x 那个地址）

5. 回到本页填入该 IP、用户、密码，点「连接」。

提示：guest 的 IP 由内置 DHCP 分配，范围 192.168.100.10-200。
        """.trimIndent()

        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#1E2430"))
            setPadding(pad(18), pad(16), pad(18), pad(16))
        }
        box.addView(TextView(this).apply {
            text = "sshd 安装引导"
            textSize = 16f; setTextColor(Color.parseColor("#4FB0F5")); typeface = Typeface.DEFAULT_BOLD
        })
        val tv = TextView(this).apply {
            text = guide
            textSize = 12.5f; setTextColor(Color.parseColor("#C8D6E8")); typeface = Typeface.MONOSPACE
            setPadding(0, pad(12), 0, pad(12))
        }
        val sv = ScrollView(this).apply { addView(tv) }
        box.addView(sv, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, pad(420)))
        val btnCopy = Button(this).apply {
            text = "复制全部命令"; textSize = 13f
            setBackgroundColor(Color.parseColor("#2E9FE0")); setTextColor(Color.WHITE)
            setOnClickListener {
                val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                cm.setPrimaryClip(ClipData.newPlainText("sshd guide", guide))
                NiceToast.makeText(this@SshTerminalActivity, "已复制到剪贴板", Toast.LENGTH_SHORT).show()
            }
        }
        box.addView(btnCopy, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        android.app.AlertDialog.Builder(this)
            .setView(box)
            .setPositiveButton("关闭", null)
            .show()
    }

    override fun onDestroy() {
        connected.set(false)
        try { channel?.disconnect() } catch (_: Throwable) { }
        try { session?.disconnect() } catch (_: Throwable) { }
        super.onDestroy()
    }
}
