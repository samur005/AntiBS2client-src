package net.antibs.client.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.TrafficStats
import android.net.VpnService
import android.os.Build
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.net.Network
import net.antibs.client.engine.AutoReconnectPolicy
import net.antibs.client.engine.SpeedNet
import net.antibs.client.engine.TunnelProbe
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledThreadPoolExecutor
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit
import net.antibs.client.MainActivity
import net.antibs.client.R
import net.antibs.client.data.EngineKind
import net.antibs.client.data.ServerEntry
import net.antibs.client.data.WgConfig
import net.antibs.client.data.XrayConfigBuilder
import net.antibs.client.data.ProtocolSupport
import net.antibs.client.engine.AppStore
import net.antibs.client.engine.ConnState
import net.antibs.client.engine.QwdttEngine
import net.antibs.client.engine.SingBoxEngine
import net.antibs.client.engine.MieruEngine
import net.antibs.client.engine.MihomoEngine
import net.antibs.client.engine.LogTailer
import net.antibs.client.data.AdvancedSettings
import net.antibs.client.data.Cidr
import net.antibs.client.data.XrayProfile
import android.net.ConnectivityManager
import android.net.IpPrefix
import java.net.InetAddress
import java.net.InetSocketAddress
import net.antibs.client.engine.VpnState
import net.antibs.client.engine.VpnStatus
import net.antibs.client.engine.XrayCore
import net.antibs.client.ui.UiLogic
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import kotlin.concurrent.thread

/**
 * Device-wide VPN: TUN → hev-socks5-tunnel (userspace tun2socks) → local SOCKS → Xray-core,
 * or (setting «Xray TUN») TUN fd → Xray's own tun inbound. «Режим: Прокси» runs Xray inbounds only (no TUN).
 * Helper engines (sing-box / mieru / mihomo) sit behind loopback SOCKS slots that Xray dials.
 * For qWDTT profiles Xray's proxy outbound is a WireGuard tunnel to the local qWDTT client process.
 */
class AntiBSVpnService : VpnService() {

    private var tun: ParcelFileDescriptor? = null
    private var statsThread: Thread? = null
    @Volatile private var running = false
    private var currentEntry: ServerEntry? = null
    /** 1.0.19: hosts behind outbounds b-0, b-1, … when the current entry is a balancer / auto-select. */
    @Volatile private var balancerMembers: List<ServerEntry> = emptyList()
    /** 1.0.34: the panel's auto-select JSON is running — its balancer pick is read from the Xray API. */
    @Volatile private var jsonAuto: net.antibs.client.engine.JsonAutoPick? = null
    /** 1.0.36: sticky auto-select (ping all → pin fastest → check pinned every 30 s → fail over). */
    private class PinSetup(val apiPort: Int, val balancerTag: String, val probes: Map<String, Int>,
                           val names: Map<String, String>, val protocols: Map<String, String>)
    @Volatile private var pinSetup: PinSetup? = null
    private var autoThread: Thread? = null
    private val sessionGate = Any()
    private var session = 0
    @Volatile private var wanted = false
    @Volatile private var destroyed = false
    @Volatile private var latestStartId = 0
    private val policy = AutoReconnectPolicy()
    private var tick: ScheduledFuture<*>? = null
    private var targetId: String? = null
    @Volatile private var connecting = false
    private var reconnectEnabled = false
    private var probeGen: Int? = null
    private var nextProbeAt = 0L
    private var waitingMessage = ""

    @Volatile private var watchdog: net.antibs.client.engine.ConnectWatchdog? = null
    private fun request(want: Boolean): Int = synchronized(sessionGate) { wanted = want; ++session }
    private fun advance(gen: Int): Int? = synchronized(sessionGate) {
        if (!wanted || destroyed || gen != session) null else ++session
    }
    private fun isCurrent(gen: Int): Boolean = synchronized(sessionGate) { gen == session && wanted && !destroyed }
    private fun cancelIfCurrent(gen: Int): Int? = synchronized(sessionGate) {
        if (!wanted || destroyed || gen != session) null else { wanted = false; ++session }
    }
    private fun generation(): Int = synchronized(sessionGate) { session }
    private fun canAutoConnect(adv: AdvancedSettings): Boolean = !RevokeGuard.holdingNow(this) &&
        (adv.mode == "proxy" || VpnService.prepare(this) == null)
    private fun releaseStopped(gen: Int, id: Int) {
        synchronized(sessionGate) {
            if (session != gen || wanted) return
            try { stopForeground(STOP_FOREGROUND_REMOVE) } catch (_: Throwable) {}
            stopSelfResult(id)
        }
        VpnTileService.refresh(this)
    }
    private fun post(action: () -> Unit) { try { control.execute { action() } } catch (_: java.util.concurrent.RejectedExecutionException) {} }
    private fun physicalNetwork(): Network? = runCatching {
        getSystemService(ConnectivityManager::class.java)?.let { SpeedNet.physicalNetwork(it) }
    }.getOrNull()
    private fun now() = SystemClock.elapsedRealtime()


    override fun onCreate() {
        super.onCreate()
        net.antibs.client.engine.ClientPresence.get(this)
        // Observe the *physical* network, not the VPN's virtual default-network identity.
        tick = control.scheduleWithFixedDelay({
            if (!destroyed) try { recoveryTick() } catch (_: Exception) { /* next tick retries observation */ }
        }, 1, 2, TimeUnit.SECONDS)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        latestStartId = startId
        when (intent?.action) {
            ACTION_CONNECT -> {
                RevokeGuard.clear(this)   // explicit connect; automatic paths check the guard before sending CONNECT
                val gen = request(true)
                startForegroundCompat("Подключение…")
                post { beginIntent(gen) }
            }
            ACTION_DISCONNECT -> {
                val gen = request(false) // invalidate delayed probes and callbacks immediately
                post { disconnect(gen) }
            }
            else -> if (!wanted) stopSelf()
        }
        return START_NOT_STICKY // never resurrect a request after OS process death without a new CONNECT intent
    }

    override fun onRevoke() {
        val gen = request(false)
        VpnState.log("VPN отключён системой: включена другая VPN-программа")
        RevokeGuard.mark(this)
        val notify = runCatching { AppStore(this).snapshot().adv.revokeNotify }.getOrDefault(true)
        post {
            if (generation() != gen) return@post
            disconnect(gen, "Включена другая VPN-программа")
            if (notify) RevokeGuard.notifyRevoked(this)
        }
        // VpnService's default onRevoke immediately stops the service. Defer our stop to the
        // serialized disconnect instead, so teardown and the DISCONNECTED status are not skipped.
    }

    override fun onDestroy() {
        val cleanup = wanted || running || connecting
        request(false)
        destroyed = true
        tick?.cancel(false)
        if (cleanup) post { policy.stop(); stopAll() }
        super.onDestroy()
    }

    private fun beginIntent(gen: Int) {
        if (!isCurrent(gen)) return
        val st = AppStore(this)
        val entry = st.selectedServer()
        targetId = entry?.id
        currentEntry = entry
        reconnectEnabled = st.snapshot().adv.autoReconnect
        probeGen = null
        nextProbeAt = 0L
        connecting = false
        waitingMessage = ""
        val key = physicalNetwork()?.toString()
        val wait = reconnectEnabled && key == null && entry != null
        policy.begin(key, now(), wait)
        if (wait) {
            stopAll()
            currentEntry = entry
            waiting(gen, "Ожидание сети…")
        } else performConnect(gen)
    }

    private fun waiting(gen: Int, message: String) {
        if (!isCurrent(gen) || waitingMessage == message) return
        waitingMessage = message
        val entry = currentEntry
        VpnState.set(VpnStatus(ConnState.CONNECTING, serverName = entry?.name.orEmpty(),
            protocol = entry?.let { UiLogic.protocolGroup(it) }.orEmpty(), message = message))
        startForegroundCompat(message)
    }

    /** All restarts, native starts/stops, asynchronous helper callbacks and failures run on one control worker. */
    private fun recoveryTick() {
        val gen = generation()
        if (!isCurrent(gen)) return
        val adv = AppStore(this).snapshot().adv
        val key = physicalNetwork()?.toString()
        if (!adv.autoReconnect) {
            if (reconnectEnabled && policy.waiting && !running && !connecting) finishError(gen, "Автопереподключение отключено")
            reconnectEnabled = false
            policy.begin(key, now(), false)
            return
        }
        if (!reconnectEnabled) { policy.begin(key, now(), false); reconnectEnabled = true }
        // Another VPN may acquire permission before onRevoke is delivered. Never fight it.
        // Query ownership through prepare(): activeNetwork can briefly retain our old VPN after
        // a controlled TUN teardown, so it must not be used to identify a foreign VPN.
        if (!canAutoConnect(adv)) {
            val stopGen = cancelIfCurrent(gen) ?: return
            disconnect(stopGen, "VPN отключён системой")
            return
        }
        policy.networkChanged(key, now())
        if (!connecting && policy.canAttempt(now())) {
            val next = advance(gen) ?: return
            policy.takeAttempt()
            waitingMessage = ""
            VpnState.log("автопереподключение: повторное подключение")
            performConnect(next)
            return
        }
        if (!running && !connecting && policy.waiting) {
            waiting(gen, if (key == null) "Ожидание сети…" else "Автопереподключение…")
            return
        }
        if (!running || connecting || policy.waiting || key == null || probeGen != null || probeBusy.get() || now() < nextProbeAt) return
        val port = net.antibs.client.data.LocalProxy.port(adv)
        val url = adv.pingUrl.takeIf { candidate ->
            runCatching { java.net.URI(candidate).let { it.host != null && it.scheme.lowercase() in listOf("http", "https") } }.getOrDefault(false)
        } ?: AdvancedSettings.DEFAULT_PING_URL
        val method = UiLogic.tunnelPingMethod(adv.pingType)
        val timeout = adv.pingTimeoutSec.coerceIn(2, 15) * 1000
        val custom = currentEntry?.xray?.protocol == "custom"
        val auto = pinSetup != null
        // The probe is through the existing SOCKS inbound, not the raw physical path. Its bounded I/O must not
        // block manual disconnect or concurrent network observations; results of stale sessions are discarded.
        if (!probeBusy.compareAndSet(false, true)) return
        probeGen = gen
        probes.execute {
            val result = try { runCatching { TunnelProbe.check(port, url, method, timeout) }.getOrNull() }
                finally { probeBusy.set(false) }
            post {
                if (probeGen == gen) probeGen = null
                if (!isCurrent(gen) || !running || physicalNetwork()?.toString() != key ||
                    !AppStore(this).snapshot().adv.autoReconnect) return@post
                nextProbeAt = now() + AutoReconnectPolicy.PROBE_PERIOD_MS
                // A custom JSON with no SOCKS inbound cannot be safely judged by this probe.
                if (custom && result == TunnelProbe.Result.NoInbound) return@post
                policy.probe(result is TunnelProbe.Result.Ok, now(), auto)
                if (policy.waiting) VpnState.log("автопереподключение: туннель не отвечает")
            }
        }
    }

    private fun finishError(gen: Int, message: String) {
        val id = latestStartId
        val stoppedGen = cancelIfCurrent(gen) ?: return
        connecting = false
        policy.stop()
        stopAll()
        if (generation() != stoppedGen || wanted) return
        VpnState.set(VpnStatus(ConnState.ERROR, serverName = currentEntry?.name.orEmpty(), message = message))
        releaseStopped(stoppedGen, id)
    }

    private fun failAttempt(gen: Int, message: String) {
        if (!isCurrent(gen)) return
        val adv = AppStore(this).snapshot().adv
        if (!adv.autoReconnect || !canAutoConnect(adv)) {
            finishError(gen, message)
            return
        }
        // The actual session is no longer live, but its intentional target remains armed until disconnect.
        val next = advance(gen) ?: return
        connecting = false
        stopAll()
        waitingMessage = ""
        policy.failed(now())
        waiting(next, if (physicalNetwork() == null) "Ожидание сети…" else "Автопереподключение…")
    }

    private fun performConnect(gen: Int) {
        try { connect(gen) }
        catch (e: Throwable) {
            if (isCurrent(gen)) {
                VpnState.log("ошибка: ${e.message}")
                failAttempt(gen, e.message ?: "ошибка")
            }
        }
    }

    private fun connect(gen: Int) {
        if (!isCurrent(gen)) return
        connecting = true
        waitingMessage = ""
        XrayCore.installCertPins()
        val switching = running
        if (switching) {
            VpnState.update { it.copy(state = ConnState.CONNECTING, message = "Переключение…") }
            VpnState.log("переключение сервера")
        }
        stopAll()
        if (!isCurrent(gen)) return
        val store = AppStore(this)
        val snap = store.snapshot()
        // 1.0.8: no auto-select mode; AppStore normalizes the selection to a real host.
        val entry = targetId?.let { id -> store.servers().firstOrNull { it.id == id } }
        if (!isCurrent(gen)) return
        if (entry == null) { finishError(gen, "Сервер не выбран или удалён"); return }
        val a = snap.adv
        VpnState.log("опции: mux=${snap.mux} frag=${snap.fragmentation} noise=${a.noise} ip=${snap.ipType} lan=${snap.allowLan} bypass=${snap.bypassLan} " +
            "режим=${a.mode} туннель=${if (snap.xrayTun) "Xray TUN" else "hev-socks5"} mtu=${a.tunMtu} per-app=${a.perAppMode}" +
            (activeRouting(snap)?.let { " маршрутизация=«${it.name}»" } ?: ""))
        currentEntry = entry
        probeGen = null
        val protocol = UiLogic.protocolGroup(entry)
        balancerMembers = emptyList()
        jsonAuto = null
        pinSetup = null
        VpnState.set(VpnStatus(ConnState.CONNECTING, serverName = entry.name, protocol = protocol, message = if (switching) "Переключение…" else "Подключение…"))
        VpnState.log("подключение к «${entry.name}» ($protocol)")
        // 1.0.53: no connection within 5 s (e.g. no network) → stop everything, «Ошибка подключения»
        // 2.0.4: the 5 s budget killed SSTP mid-LCP on mobile networks (TCP+TLS+HTTP+SSTP+LCP+auth+IPCP are ~8 RTTs).
        // Tunnels with their own handshake get their own budget; their engines time out with a specific error first.
        val wdMs = when (entry.xray?.protocol?.lowercase()) {
            "sstp" -> 65_000L
            "zerotier" -> 95_000L
            "openvpn", "l2tp", "pptp", "ikev2", "ipsec" -> 45_000L
            else -> net.antibs.client.engine.ConnectWatchdog.TIMEOUT_MS
        }
        watchdog = net.antibs.client.engine.ConnectWatchdog(wdMs) {
            val expiredGen = advance(gen) ?: return@ConnectWatchdog
            post {
                if (!isCurrent(expiredGen)) return@post
                val stage = VpnState.detail.value
                val msg = net.antibs.client.engine.ConnectWatchdog.MESSAGE + " за ${wdMs / 1000} с" + (stage?.let { " — $it" } ?: "")
                VpnState.log("нет подключения: $msg")
                failAttempt(expiredGen, msg)
            }
        }.start()
        try {
            when (entry.engine) {
                EngineKind.XRAY -> {
                    val reason = entry.xray?.unsupportedReason
                    if (!reason.isNullOrBlank()) { finishError(gen, reason); return }
                    if (entry.xray != null && !ProtocolSupport.isRunnable(entry.xray!!.protocol)) {
                        finishError(gen, ProtocolSupport.unsupportedReason(entry.xray!!.protocol)
                            ?: "Протокол ${entry.xray!!.protocol} не поддерживается"); return
                    }
                    val dns = SingBoxEngine.underlyingDns(this)
                    var all = store.servers()
                    var target = entry
                    if (a.resolveServers) {
                        all = all.map { resolveEntry(it) }
                        target = all.firstOrNull { it.id == entry.id } ?: resolveEntry(entry)
                    }
                    ensureSocksPort(store)
                    var o = opts(store)
                    val panelAuto = net.antibs.client.data.AutoSelect.isJsonAuto(target)
                    val ownAuto = net.antibs.client.data.AutoSelect.isSubscriptionAuto(target)
                    if (panelAuto) o = o.copy(apiPort = net.antibs.client.engine.XrayApi.freePort())
                    val plan0 = XrayConfigBuilder.plan(target, all, o, singBoxDns = dns)
                    var xrayCfg = plan0.xray
                    VpnState.log("движок: ${plan0.engineLabel}")
                    if (panelAuto || ownAuto) {
                        // 1.0.36: the balancer stays exactly as configured; the app only adds per-member probe inbounds
                        // + the API and pins the chosen member with OverrideBalancerTarget.
                        val cfgObj = net.antibs.client.engine.AutoPin.parse(xrayCfg)
                        val balTag = cfgObj?.let { net.antibs.client.engine.AutoPin.firstBalancerTag(it) }
                        val tags = if (cfgObj != null && balTag != null) net.antibs.client.engine.AutoPin.balancerMembers(cfgObj, balTag) else emptyList()
                        if (balTag != null && tags.isNotEmpty()) {
                            val api = o.apiPort.takeIf { it > 0 } ?: net.antibs.client.engine.XrayApi.freePort()
                            val probes = tags.associateWith { net.antibs.client.engine.XrayApi.freePort() }.filterValues { it > 0 }
                            xrayCfg = net.antibs.client.engine.AutoPin.withProbes(xrayCfg, api, probes, o.socksUser, o.socksPass)
                            val names: Map<String, String> = if (panelAuto) net.antibs.client.data.AutoSelect.liveNames(target, all) else {
                                val m = XrayConfigBuilder.balancerMembers(target, all, o.autoExclude)
                                tags.mapNotNull { t -> net.antibs.client.engine.BalancerPick.indexOf(t)?.let { i -> m.getOrNull(i)?.let { t to it.name } } }.toMap()
                            }
                            pinSetup = PinSetup(api, balTag, probes, names, net.antibs.client.engine.JsonAutoPick.outboundProtocols(xrayCfg))
                            VpnState.log("автовыбор: ${if (panelAuto) "конфиг панели как есть" else "свой балансировщик"} («$balTag», серверов ${tags.size}), закрепление по пингу")
                        }
                    } else {
                        balancerMembers = XrayConfigBuilder.balancerMembers(target, all, o.autoExclude)
                        if (balancerMembers.isNotEmpty()) VpnState.log("балансировщик (leastPing): серверов ${balancerMembers.size}")
                    }
                    val plan = plan0.copy(xray = xrayCfg)
                    if (plan.singBox != null) {
                        startSingBox(plan.singBox, plan.singBoxSlots.map { it.port }, entry.name, gen)
                    }
                    plan.mieruInstances.forEach { (cfg, port) -> startMieru(cfg, port, entry.name, gen) }
                    if (plan.mihomo != null) startMihomo(plan.mihomo, plan.mihomoPorts, entry.name, gen)
                    plan.olcInstances.forEach { (prof, port) -> startOlcrtc(prof, port, store.snapshot().qwdttDns, entry.name, gen) }
                    plan.vpnInstances.forEach { (prof, port) -> startClassicVpn(prof, port, entry.name, gen) }
                    startXray(plan.xray, entry.name, protocol, gen)
                }
                EngineKind.QWDTT -> startQwdtt(store, entry, protocol, gen)
            }
        } catch (e: Throwable) {
            if (!isCurrent(gen)) return
            VpnState.log("ошибка: ${e.message}")
            if (e is PermanentConnectionError) finishError(gen, e.message ?: "ошибка") else failAttempt(gen, e.message ?: "ошибка")
        }
    }

    /**
     * 2.0.43: the SOCKS port is chosen once and stored. If another app holds it now:
     *  - «Зафиксировать логин, пароль и порт» on (default) → the connection fails with a clear message, nothing changes;
     *  - off → a new free port is picked, saved (Settings → Inbounds shows it) and reported.
     * Login and password are never changed here.
     */
    private class PermanentConnectionError(message: String) : IllegalStateException(message)

    private fun ensureSocksPort(store: AppStore) {
        val lp = net.antibs.client.data.LocalProxy
        var first = true
        val isFree: (Int) -> Boolean = { p ->
            lp.isPortFree(p) || (first && run { first = false; Thread.sleep(500); lp.isPortFree(p) }) // our previous core may still be releasing it
        }
        when (val r = lp.resolvePort(store.snapshot().adv, isFree = isFree)) {
            is net.antibs.client.data.LocalProxy.PortCheck.Ok -> Unit
            is net.antibs.client.data.LocalProxy.PortCheck.BusyLocked -> {
                val msg = net.antibs.client.data.I18n.t("socks_port_busy_locked", r.port)
                VpnState.log("SOCKS-порт ${r.port} занят другим приложением — порт зафиксирован, подключение отменено")
                VpnState.notice(msg)
                throw PermanentConnectionError(msg)
            }
            is net.antibs.client.data.LocalProxy.PortCheck.Reassigned -> {
                store.update { it.copy(adv = it.adv.copy(socksPort = r.port)) }
                VpnState.log("SOCKS-порт ${r.old} занят другим приложением — выбран ${r.port}")
                VpnState.notice(net.antibs.client.data.I18n.t("socks_port_reassigned", r.old, r.port))
            }
        }
    }

    private fun activeRouting(s: net.antibs.client.engine.AppState) =
        s.adv.activeRoutingId?.let { id -> s.adv.routingProfiles.firstOrNull { it.id == id } }

    private fun useXrayTun(s: net.antibs.client.engine.AppState) = s.xrayTun && s.adv.mode != "proxy"

    private fun opts(store: AppStore): XrayConfigBuilder.Options {
        val s = store.snapshot()
        val a = s.adv
        val routing = activeRouting(s)?.let { r ->
            // a downloaded geo file that's gone (cleared data) → fall back to the stock files for those refs
            fun ok(f: String) = f.isNotBlank() && File(filesDir, f).length() > 0
            r.copy(geoipFile = r.geoipFile.takeIf { ok(it) }.orEmpty(), geositeFile = r.geositeFile.takeIf { ok(it) }.orEmpty())
        }
        XrayCore.prepareAssets(this)
        val geoBundled = net.antibs.client.engine.GeoFiles.bundledTags(this)
        if (routing != null && geoBundled != null) {
            val dropped = routing.rules.mapNotNull { r -> r.value.takeIf { net.antibs.client.data.GeoDat.resolve(it, routing, geoBundled) == null } }
            if (dropped.isNotEmpty()) VpnState.log("маршрутизация «${routing.name}»: нет в geo-файлах, пропущено: ${dropped.joinToString()}")
        }
        val xtun = useXrayTun(s)
        val uids = HashMap<String, Int>()
        if (routing != null && xtun) {
            routing.rules.filter { it.kind == "process" }.forEach { r ->
                val pkg = r.value.trim().substringAfter(':', r.value.trim())
                if (pkg.toIntOrNull() == null) try {
                    uids[pkg] = packageManager.getApplicationInfo(pkg, 0).uid
                } catch (_: Exception) { VpnState.log("маршрутизация: приложение $pkg не найдено") }
            }
        } else if (routing != null && routing.rules.any { it.kind == "process" }) {
            VpnState.log("маршрутизация: правила по приложениям работают только с Xray TUN — пропущены")
        }
        val logDir = File(filesDir, "logs").apply { mkdirs() }
        return XrayConfigBuilder.Options(
            socksPort = net.antibs.client.data.LocalProxy.port(a),
            socksUser = if (net.antibs.client.data.LocalProxy.hasAuth(a)) a.socksUser else "",
            socksPass = if (net.antibs.client.data.LocalProxy.hasAuth(a)) a.socksPass else "",
            bypassLan = s.bypassLan,
            mux = s.mux,
            fragmentation = s.fragmentation,
            ipType = s.ipType,
            allowLan = s.allowLan,
            sniffing = a.sniffing,
            logLevel = a.logLevel.takeIf { it in setOf("none", "error", "warning", "info", "debug") } ?: "warning",
            adv = a,
            xrayTun = xtun,
            logDir = logDir.absolutePath,
            routing = routing,
            packageUids = uids,
            geoBundled = geoBundled,
            autoExclude = s.autoExcludeIds.toSet(),
            geoExtra = net.antibs.client.engine.BlockFiles.geoExtra(this),
        ).also {
            if (net.antibs.client.data.TrafficPresets.active(a)) {
                VpnState.log("правила трафика: «${net.antibs.client.data.TrafficPresets.title(a.trafficPreset)}»" +
                    (if (routing != null) " — профиль маршрутизации «${routing.name}» не применяется" else ""))
            }
        }
    }

    /** «Резолвить адреса серверов»: dial by IP, keep the hostname as SNI / Host so TLS still verifies. */
    private fun resolveEntry(e: ServerEntry): ServerEntry {
        val p = e.xray ?: return e
        // 2.0.3: in-process SSTP/ZeroTier take SNI/host from the original hostname — never replace it with an IP
        if (p.protocol in setOf("chain", "balancer", "custom", "wireguard", "sstp", "zerotier", "openvpn", "l2tp", "pptp", "ikev2")) return e
        val host = p.server
        if (host.isBlank() || host == "—" || host.matches(Regex("""^\d{1,3}(\.\d{1,3}){3}$""")) || host.contains(':')) return e
        return try {
            val ip = InetAddress.getAllByName(host).firstOrNull { it is java.net.Inet4Address }?.hostAddress
                ?: InetAddress.getByName(host).hostAddress ?: return e
            val tls = p.security == "tls" || p.security == "reality" || p.protocol in setOf("hysteria", "hysteria1", "tuic", "anytls", "naive", "http3", "trusttunnel", "shadowquic")
            val q: XrayProfile = p.copy(
                server = ip,
                sni = if (tls) (p.sni?.ifBlank { null } ?: host) else p.sni,
                host = if (p.network in setOf("ws", "httpupgrade", "xhttp", "h2") && p.host.isNullOrBlank()) host else p.host,
            )
            e.copy(xray = q)
        } catch (_: Exception) { e }
    }

    private fun startQwdtt(store: AppStore, entry: ServerEntry, protocol: String, gen: Int) {
        val p = entry.qwdtt!!
        val st = store.snapshot()
        val engine = QwdttEngine(
            ctx = this, profile = p, globalHashes = st.vkHashes,
            dns = net.antibs.client.engine.QwdttOptions.goDnsArg(st.qwdttDns, st.qwdttDnsCustom),
            obfs = net.antibs.client.engine.QwdttOptions.normalizeCall(st.qwdttObfs),
            turnTcp = st.qwdttTurnTcp,
            authMode = st.qwdttAuth,
            globalWorkers = st.qwdttWorkers,
            onWgConfig = { wg ->
                post {
                    if (!isCurrent(gen)) return@post
                    try { startXray(XrayConfigBuilder.forQwdtt(wg, opts(store)), entry.name, protocol, gen) }
                    catch (e: Throwable) {
                        if (!isCurrent(gen)) return@post
                        VpnState.log("ошибка Xray: ${e.message}")
                        failAttempt(gen, e.message ?: "ошибка")
                    }
                }
            },
            onFatal = { msg -> handleEngineExit(gen, msg) },
        )
        QwdttEngine.current = engine
        engine.start()
    }

    private fun handleEngineExit(gen: Int, message: String) {
        post {
            if (!isCurrent(gen) || (!running && !connecting)) return@post
            VpnState.log(message)
            if (message.startsWith("qWDTT: ошибка авторизации") || message.startsWith("qWDTT: сессия MAX истекла")) {
                finishError(gen, message) // an explicit login is required, not an automatic retry
            } else failAttempt(gen, message)
        }
    }

    private fun startMieru(config: String, port: Int, name: String, gen: Int) {
        if (!isCurrent(gen)) return
                val engine = MieruEngine(this, config, port)
        engine.onExit = { msg -> handleEngineExit(gen, msg) }
        MieruEngine.register(engine)
        engine.start()
        if (!isCurrent(gen)) { engine.stop() }
    }

    /** 1.0.41: olcRTC helper (libolcrtc.so) behind loopback SOCKS [port]. */
    private fun startOlcrtc(p: net.antibs.client.data.XrayProfile, port: Int, dnsKey: String, name: String, gen: Int) {
        if (!isCurrent(gen)) return
        val engine = net.antibs.client.engine.OlcrtcEngine(this, p, port, net.antibs.client.engine.OlcrtcEngine.dnsFor(dnsKey))
        engine.onExit = { msg -> handleEngineExit(gen, msg) }
        net.antibs.client.engine.OlcrtcEngine.register(engine)
        engine.start()
        if (!isCurrent(gen)) engine.stop()
    }

    /** 1.0.41: OpenVPN / OpenConnect helper (libvpnstack.so) behind loopback SOCKS [port]. */
    private fun startClassicVpn(p: net.antibs.client.data.XrayProfile, port: Int, name: String, gen: Int) {
        if (!isCurrent(gen)) return
        if (p.protocol == net.antibs.client.data.PacketVpnConfig.SSTP || p.protocol == net.antibs.client.data.PacketVpnConfig.ZEROTIER) {
            // 2.0.1: SSTP / ZeroTier in-process → libvpnstack.so «pkt» SOCKS [port]
            val pe = net.antibs.client.engine.PacketVpnEngine(this, p, port)
            pe.onExit = { msg -> handleEngineExit(gen, msg) }
            net.antibs.client.engine.PacketVpnEngine.register(pe)
            pe.start(if (p.protocol == net.antibs.client.data.PacketVpnConfig.ZEROTIER) 90_000 else 60_000)
            if (!isCurrent(gen)) pe.stop()
            return
        }
        val engine = net.antibs.client.engine.ClassicVpnEngine(this, p, port)
        engine.onExit = { msg -> handleEngineExit(gen, msg) }
        net.antibs.client.engine.ClassicVpnEngine.register(engine)
        engine.start()
        if (!isCurrent(gen)) engine.stop()
    }

    private fun startMihomo(config: String, ports: List<Int>, name: String, gen: Int) {
        if (!isCurrent(gen)) return
        MihomoEngine.current?.stop()
        val engine = MihomoEngine(this, config, ports)
        engine.onExit = { msg -> handleEngineExit(gen, msg) }
        MihomoEngine.current = engine
        engine.start()
        if (!isCurrent(gen)) { engine.stop(); MihomoEngine.current = null; return }
    }

    private fun startSingBox(config: String, ports: List<Int>, name: String, gen: Int) {
        if (!isCurrent(gen)) return
        SingBoxEngine.current?.stop()
        val engine = SingBoxEngine(this, config, ports)
        engine.onExit = { msg -> handleEngineExit(gen, msg) }
        SingBoxEngine.current = engine
        engine.start()
        if (!isCurrent(gen)) { engine.stop(); SingBoxEngine.current = null; return }
    }

    private fun startLogTail() {
        LogTailer.current?.stop()
        val dir = File(filesDir, "logs")
        val files = listOf(File(dir, "xray-error.log") to "[xray]", File(dir, "xray-access.log") to "[xray-access]")
        files.forEach { (f, _) -> try { f.writeText("") } catch (_: Exception) {} }
        LogTailer.current = LogTailer(files).also { it.start() }
    }

    private val processFinder = object : libv2ray.ProcessFinder {
        override fun findProcessByConnection(network: String?, srcIP: String?, srcPort: Long, destIP: String?, destPort: Long): Long {
            if (Build.VERSION.SDK_INT < 29) return -1
            return try {
                val cm = getSystemService(ConnectivityManager::class.java)
                val proto = if (network == "udp") android.system.OsConstants.IPPROTO_UDP else android.system.OsConstants.IPPROTO_TCP
                cm.getConnectionOwnerUid(proto, InetSocketAddress(srcIP, srcPort.toInt()), InetSocketAddress(destIP, destPort.toInt())).toLong()
            } catch (_: Throwable) { -1 }
        }
    }

    // 2.0.15 (ABS AdBlockCounter): access log of «block-ads» hits, drained by the stats loop
    @Volatile private var adLog: File? = null
    @Volatile private var adLogOwn = true
    private var adOff = 0L

    private fun withAdCounter(config: String): String {
        adLog = null
        return try {
            val obj = kotlinx.serialization.json.Json.parseToJsonElement(config) as? kotlinx.serialization.json.JsonObject ?: return config
            if (!net.antibs.client.data.AdBlockCounter.configCounts(obj)) return config
            val own = File(File(filesDir, "logs").apply { mkdirs() }, net.antibs.client.data.AdBlockCounter.LOG_NAME)
            val (out, path) = net.antibs.client.data.AdBlockCounter.withAccessLog(obj, own.absolutePath)
            if (path == null) return config
            net.antibs.client.data.AdBlockCounter.markMeasured(File(filesDir, net.antibs.client.data.AdBlockCounter.COUNTS_NAME))
            val f = File(path)
            adLogOwn = f.absolutePath == own.absolutePath
            if (adLogOwn) try { own.writeText("") } catch (_: Throwable) {}
            adOff = if (adLogOwn) 0L else f.length()
            adLog = f
            // encodeToString keeps types (bool/number); JsonObject.toString() is fine too, but be explicit
            kotlinx.serialization.json.Json.encodeToString(kotlinx.serialization.json.JsonObject.serializer(), out)
        } catch (_: Throwable) { config }
    }

    private fun drainAdLog() {
        val f = adLog ?: return
        try {
            val (off, n) = net.antibs.client.data.AdBlockCounter.drain(f, adOff, truncate = adLogOwn)
            adOff = off
            if (n > 0) net.antibs.client.data.AdBlockCounter.add(File(filesDir, net.antibs.client.data.AdBlockCounter.COUNTS_NAME), n)
        } catch (_: Throwable) {}
    }

    private fun startXray(config0: String, name: String, protocol: String, gen: Int) {
        if (!isCurrent(gen)) return
        val config = withAdCounter(config0)
        val snap = AppStore(this).snapshot()
        val a = snap.adv
        val proxyOnly = a.mode == "proxy"
        val xtun = useXrayTun(snap)
        startLogTail()
        if (proxyOnly) {
            XrayCore.start(this, config)
            if (!isCurrent(gen)) { XrayCore.stop(); return }
            VpnState.log("[xray] ${XrayCore.version()}")
            VpnState.log("режим прокси: SOCKS 127.0.0.1:${a.socksPort}" + (if (a.httpInbound) ", HTTP 127.0.0.1:${a.httpPort}" else "") + " (без VPN-интерфейса)")
        } else if (xtun) {
            // Xray TUN: open the interface first, Xray reads the fd itself (gvisor stack, process routing available)
            val pfd = openTun(a)
            if (!isCurrent(gen)) { try { pfd.close() } catch (_: Throwable) {}; return }
            tun = pfd
            XrayCore.start(this, config, tunFd = pfd.fd, finder = processFinder)
            if (!isCurrent(gen)) { XrayCore.stop(); return }
            VpnState.log("[xray] ${XrayCore.version()} · TUN fd=${pfd.fd} mtu=${a.tunMtu}")
        } else {
            XrayCore.start(this, config)
            if (!isCurrent(gen)) { XrayCore.stop(); return }
            VpnState.log("[xray] ${XrayCore.version()}")
            val pfd = openTun(a)
            if (!isCurrent(gen)) {
                try { pfd.close() } catch (_: Throwable) {}
                XrayCore.stop()
                return
            }
            tun = pfd
            val cfg = File(filesDir, "hev-socks5-tunnel.yaml")
            val port = net.antibs.client.data.LocalProxy.port(a)
            val auth = net.antibs.client.data.LocalProxy.hasAuth(a)
            cfg.writeText(TProxyService.buildConfig(port, a.tunMtu.coerceIn(1280, 9000), "10.10.14.1", "fc00::10:10:14:1",
                if (auth) a.socksUser else "", if (auth) a.socksPass else ""))
            if (!TProxyService.TProxyStartService(cfg.absolutePath, pfd.fd)) throw IllegalStateException("hev-socks5-tunnel не запустился")
        }
        val stale = synchronized(sessionGate) {
            if (!wanted || destroyed || gen != session || watchdog?.established() == false) true else {
                running = true
                false
            }
        }
        if (stale) { stopAll(); return }
        connecting = false
        waitingMessage = ""
        nextProbeAt = now() + AutoReconnectPolicy.PROBE_PERIOD_MS
        startForegroundCompat("Подключено: $name")
        VpnState.set(VpnStatus(ConnState.CONNECTED, serverName = name, protocol = protocol, since = System.currentTimeMillis(), message = "Подключено"))
        VpnState.log("подключено")
        pinSetup?.let { startAutoPin(it, name, gen) }
        startStats()
    }

    private fun openTun(a: AdvancedSettings): ParcelFileDescriptor {
        val mtu = a.tunMtu.coerceIn(1280, 9000)
        val b = Builder()
            .setSession("AntiBS2client")
            .setMtu(mtu)
            .addAddress("10.10.14.1", 30)
            .addAddress("fc00::10:10:14:1", 126)
        // 2.0.43: announce the underlying network's resolvers (not 1.1.1.1/8.8.8.8, a VPN tell); queries still go
        // into the tunnel and Xray's port-53 rule answers them through its own DNS.
        val tunDns = net.antibs.client.data.TunDns.forTun(SingBoxEngine.underlyingDnsServers(this))
        tunDns.forEach { d -> try { b.addDnsServer(d) } catch (e: Exception) { VpnState.log("DNS туннеля $d пропущен: ${e.message}") } }
        VpnState.log("DNS туннеля: ${tunDns.joinToString()}")
        // «Исключённые маршруты»
        val excluded = a.excludedRoutes.mapNotNull { it.trim().ifEmpty { null } }
        val v4Excluded = excluded.mapNotNull { Cidr.parseV4(it) }
        if (excluded.isNotEmpty() && Build.VERSION.SDK_INT >= 33) {
            b.addRoute("0.0.0.0", 0).addRoute("::", 0)
            excluded.forEach { r ->
                try {
                    val ip = r.substringBefore('/')
                    val len = r.substringAfter('/', if (ip.contains(':')) "128" else "32").toInt()
                    b.excludeRoute(IpPrefix(InetAddress.getByName(ip), len))
                } catch (e: Exception) { VpnState.log("исключённый маршрут «$r» пропущен: ${e.message}") }
            }
            VpnState.log("исключено маршрутов: ${excluded.size}")
        } else if (v4Excluded.isNotEmpty()) {
            val routes = Cidr.complement(v4Excluded)
            routes.forEach { b.addRoute(it.toString().substringBefore('/'), it.prefix) }
            b.addRoute("::", 0)
            VpnState.log("исключено IPv4-маршрутов: ${v4Excluded.size} (маршрутов в VPN: ${routes.size})")
        } else {
            b.addRoute("0.0.0.0", 0).addRoute("::", 0)
        }
        if (Build.VERSION.SDK_INT >= 29) b.setMetered(false)
        // «Блок привязки к туннелю» off → apps may bind sockets to the underlying network (Builder.allowBypass)
        if (!a.tunnelBindBlock) b.allowBypass()
        // Per-app proxy (addAllowed / addDisallowed can't be mixed; AntiBS itself always bypasses)
        val ruInstalled = if (!a.ruAppsOn) emptyList() else net.antibs.client.data.RuApps.effective(a.ruAppsAdded.toSet(), a.ruAppsRemoved.toSet())
            .filter { pkg -> pkg != packageName && runCatching { packageManager.getApplicationInfo(pkg, 0); true }.getOrDefault(false) }
        val plan = net.antibs.client.data.PerApp.plan(a.perAppMode, a.perAppInclude, a.perAppBypass, packageName, a.ruAppsOn, ruInstalled)
        var allowedOk = 0
        plan.allowed.forEach { pkg -> try { b.addAllowedApplication(pkg); allowedOk++ } catch (_: Exception) { VpnState.log("per-app: $pkg не найдено") } }
        if (plan.allowed.isNotEmpty() && allowedOk == 0) throw IllegalStateException("Ни одно приложение из списка «ВКЛ» не установлено")
        plan.disallowed.forEach { pkg -> try { b.addDisallowedApplication(pkg) } catch (_: Exception) { VpnState.log("per-app: $pkg не найдено") } }
        if (plan.note.isNotEmpty()) VpnState.log(plan.note)
        return b.establish() ?: throw IllegalStateException("Не удалось создать VPN-интерфейс")
    }

    /** 1.0.40: last status text, so the traffic updates keep it as the title line. */
    @Volatile private var notifText: String = ""

    private fun buildNotification(text: String, sub: String?): Notification {
        val pi = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val stop = PendingIntent.getService(this, 1, Intent(this, AntiBSVpnService::class.java).setAction(ACTION_DISCONNECT), PendingIntent.FLAG_IMMUTABLE)
        val b = Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_vpn)
            .setContentTitle("AntiBS2client")
            .setContentText(if (sub != null) "$text · $sub" else text)
            .setContentIntent(pi)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .addAction(Notification.Action.Builder(null, "Отключить", stop).build())
        if (sub != null) b.setStyle(Notification.BigTextStyle().bigText("$text\n$sub"))
        return b.build()
    }

    private fun startForegroundCompat(text: String) {
        val nm = getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= 26) {
            nm.createNotificationChannel(NotificationChannel(CHANNEL, "VPN", NotificationManager.IMPORTANCE_LOW))
        }
        notifText = text
        val n = buildNotification(text, null)
        if (Build.VERSION.SDK_INT >= 34) startForeground(NOTIF_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        else startForeground(NOTIF_ID, n)
        VpnTileService.refresh(this)
    }

    /** 1.0.40: «Трафик в уведомлении». */
    private fun updateTrafficNotification(mode: String) {
        val st = VpnState.status.value
        if (st.state != ConnState.CONNECTED) return
        val line = UiLogic.notificationTraffic(mode, st.downSpeed + st.directDownSpeed, st.upSpeed + st.directUpSpeed,
            st.downBytes + st.directDownBytes, st.upBytes + st.directUpBytes) ?: return
        try { getSystemService(NotificationManager::class.java).notify(NOTIF_ID, buildNotification(notifText, line)) } catch (_: Exception) { }
    }

    private fun startStats() {
        statsThread = thread(name = "vpn-stats", isDaemon = true) {
            var prevT = System.currentTimeMillis()
            var prevDevRx = TrafficStats.getTotalRxBytes()
            var prevDevTx = TrafficStats.getTotalTxBytes()
            var loggedSource = false
            val members = balancerMembers
            val pick = if (members.isNotEmpty()) net.antibs.client.engine.BalancerPick() else null
            val ja = jsonAuto
            val jaTraffic = HashMap<String, Long>()
            var tick = 0
            var adTick = 0
            val nAdv = AppStore(this).snapshot().adv
            val nMode = nAdv.notifTraffic
            val nEvery = nAdv.notifRefreshSec.coerceIn(1, 30)
            var nTick = 0
            while (running) {
                try { Thread.sleep(1000) } catch (_: InterruptedException) { break }
                if (!running) break
                if (++adTick % 3 == 0) drainAdLog()
                val delta = XrayCore.queryTrafficDelta()
                var up = delta.proxyUp
                var down = delta.proxyDown
                var dUp = delta.directUp
                var dDown = delta.directDown
                val devRx = TrafficStats.getTotalRxBytes()
                val devTx = TrafficStats.getTotalTxBytes()
                if (!delta.fromXray && devRx != TrafficStats.UNSUPPORTED.toLong() && devTx != TrafficStats.UNSUPPORTED.toLong()) {
                    // Approximation: blue stays the VPN counters (unknown here → 0) and red is
                    // device total minus whatever we already counted as VPN this tick.
                    val rx = (devRx - prevDevRx).coerceAtLeast(0)
                    val tx = (devTx - prevDevTx).coerceAtLeast(0)
                    val vpnSum = up + down
                    val rest = (rx + tx - vpnSum).coerceAtLeast(0)
                    dDown = rx.coerceAtMost(rest)
                    dUp = (rest - dDown).coerceAtLeast(0)
                }
                prevDevRx = devRx
                prevDevTx = devTx
                if (!loggedSource) {
                    loggedSource = true
                    VpnState.log(if (delta.fromXray) "трафик: Xray proxy/direct" else "трафик: оценка TrafficStats (direct ≈ устройство − VPN)")
                }
                val now = System.currentTimeMillis()
                val dt = (now - prevT).coerceAtLeast(1) / 1000.0
                var s = VpnState.status.value
                if (pick != null && delta.balancer.isNotEmpty()) {
                    pick.add(delta.balancer)?.let { tag ->
                        net.antibs.client.engine.BalancerPick.indexOf(tag)?.let { members.getOrNull(it) }?.let { m ->
                            VpnState.log("автовыбор: «${m.name}» (${UiLogic.protocolGroup(m)})")
                            s = s.copy(pickName = m.name, pickProtocol = UiLogic.protocolGroup(m))
                        }
                    }
                }
                if (ja != null) {
                    delta.balancer.forEach { (k, v) -> jaTraffic[k] = (jaTraffic[k] ?: 0L) + v }
                    // first look right away, then every 3 s
                    if (tick++ % 3 == 0) net.antibs.client.engine.XrayApi.balancerTargets(ja.apiPort, ja.balancerTag)?.let { targets ->
                        ja.update(targets, jaTraffic)?.let { tag ->
                            val name = ja.nameOf(tag)
                            val proto = ja.protocols[tag]?.let { net.antibs.client.ui.Format.protocolLabel(it) }.orEmpty()
                            val delay = net.antibs.client.engine.XrayApi.outboundStatus(ja.apiPort)?.firstOrNull { it.tag == tag }?.delayMs
                            VpnState.log("автовыбор (Xray): «$name» [$tag]" + (delay?.takeIf { it > 0 }?.let { ", $it мс" } ?: ""))
                            s = s.copy(pickName = name, pickProtocol = proto)
                        }
                    }
                }
                val picked = s
                // 1.0.36: atomic update — the auto-pin thread may set pickName concurrently
                VpnState.update { c -> c.copy(
                    upBytes = c.upBytes + up, downBytes = c.downBytes + down,
                    upSpeed = (up / dt).toLong(), downSpeed = (down / dt).toLong(),
                    directUpBytes = c.directUpBytes + dUp, directDownBytes = c.directDownBytes + dDown,
                    directUpSpeed = (dUp / dt).toLong(), directDownSpeed = (dDown / dt).toLong(),
                    pickName = if (picked.pickName != c.pickName && pick != null) picked.pickName else c.pickName,
                    pickProtocol = if (picked.pickProtocol != c.pickProtocol && pick != null) picked.pickProtocol else c.pickProtocol,
                ) }
                prevT = now
                if (nMode != "off" && ++nTick % nEvery == 0) updateTrafficNotification(nMode)
            }
        }
    }

    private fun startAutoPin(p: PinSetup, entryName: String, gen: Int) {
        val a = AppStore(this).snapshot().adv
        val url = a.pingUrl.ifBlank { AdvancedSettings.DEFAULT_PING_URL }
        val timeout = (a.pingTimeoutSec.coerceIn(5, 10)) * 1000
        val pin = net.antibs.client.engine.AutoPin(p.probes.keys.toList())
        fun alive() = running && isCurrent(gen)
        fun label(tag: String) = net.antibs.client.data.AutoSelect.cleanLabel(p.names[tag] ?: p.protocols[tag]?.let { net.antibs.client.ui.Format.protocolLabel(it) } ?: tag, "Сервер")
        fun sweep(): Map<String, Long> {
            val pool = java.util.concurrent.Executors.newFixedThreadPool(6)
            try {
                val fut = p.probes.mapValues { (_, port) -> pool.submit<Long> { net.antibs.client.engine.XrayApi.probe(port, url, timeout) } }
                return fut.mapValues { (_, f) -> try { f.get() } catch (_: Exception) { -1L } }
            } finally { pool.shutdownNow() }
        }
        autoThread = thread(name = "auto-pin", isDaemon = true) {
            try {
                Thread.sleep(800)
                var first = true
                while (alive()) {
                    if (pin.needsSweep) {
                        val r = sweep()
                        if (!alive()) break
                        val ok = r.filterValues { it > 0 }
                        VpnState.log("автовыбор: пинг всех — отвечают ${ok.size}/${r.size}" +
                            (ok.entries.sortedBy { it.value }.take(3).joinToString(prefix = " (", postfix = ")") { "${label(it.key)} ${it.value} мс" }.takeIf { ok.isNotEmpty() } ?: ""))
                        val prev = pin.pinned
                        val next = pin.onSweep(r)
                        if (next != null) {
                            val done = net.antibs.client.engine.XrayApi.overrideBalancer(p.apiPort, p.balancerTag, next)
                            val lbl = label(next)
                            VpnState.log("автовыбор: закреплён «$lbl» [$next] ${r[next]} мс" + if (done) "" else " — API не принял, работает стратегия балансировщика")
                            VpnState.update { it.copy(pickName = lbl, pickProtocol = p.protocols[next]?.let { pr -> net.antibs.client.ui.Format.protocolLabel(pr) }.orEmpty()) }
                            startForegroundCompat("Подключено: ${UiLogic.liveHostTitle(entryName, lbl, true)}")
                            if (!first || prev != null) VpnState.notice("Автовыбор: переключено на ${UiLogic.liveHostTitle(entryName, lbl, true).removeSuffix(" · авто")}")
                        } else if (pin.pinned == null || pin.needsSweep) {
                            VpnState.log("автовыбор: ни один сервер не ответил — повтор через ${net.antibs.client.engine.AutoPin.CHECK_SEC} с")
                        }
                        first = false
                    }
                    Thread.sleep(net.antibs.client.engine.AutoPin.CHECK_SEC * 1000L)
                    if (!alive() || pin.needsSweep) continue
                    val tag = pin.pinned ?: continue
                    var step = pin.onCheck(net.antibs.client.engine.XrayApi.probe(p.probes[tag]!!, url, timeout) > 0)
                    if (step == net.antibs.client.engine.AutoPin.Step.RECHECK && alive()) {
                        VpnState.log("автовыбор: «${label(tag)}» не ответил — повторная проверка")
                        step = pin.onCheck(net.antibs.client.engine.XrayApi.probe(p.probes[tag]!!, url, timeout) > 0)
                    }
                    if (step == net.antibs.client.engine.AutoPin.Step.SWEEP) VpnState.log("автовыбор: «${label(tag)}» недоступен — ищу замену")
                }
            } catch (_: InterruptedException) {}
        }
    }

    private fun stopAll() {
        running = false
        drainAdLog(); adLog = null
        watchdog?.cancel()
        statsThread?.interrupt()
        autoThread?.interrupt(); autoThread = null
        try { TProxyService.TProxyStopService() } catch (_: Throwable) {}
        try { tun?.close() } catch (_: Throwable) {}
        tun = null
        XrayCore.stop()
        SingBoxEngine.current?.stop(); SingBoxEngine.current = null
        MieruEngine.stopAll()
        net.antibs.client.engine.OlcrtcEngine.stopAll()
        net.antibs.client.engine.ClassicVpnEngine.stopAll()
        net.antibs.client.engine.PacketVpnEngine.stopAll()
        MihomoEngine.current?.stop(); MihomoEngine.current = null
        LogTailer.current?.stop(); LogTailer.current = null
        QwdttEngine.current?.stop(); QwdttEngine.current = null
    }

    private fun disconnect(gen: Int, message: String = "") {
        if (generation() != gen || wanted) return
        val id = latestStartId
        connecting = false
        policy.stop()
        targetId = null
        VpnState.update { it.copy(state = ConnState.DISCONNECTING) }
        stopAll()
        if (generation() != gen || wanted) return
        VpnState.set(VpnStatus(ConnState.DISCONNECTED, message = message))
        VpnState.log("отключено")
        releaseStopped(gen, id)
    }

    companion object {
        const val ACTION_CONNECT = "net.antibs.client.CONNECT"
        const val ACTION_DISCONNECT = "net.antibs.client.DISCONNECT"
        // Native engine singletons are process-wide; serializing across service instances prevents late cleanup
        // from an old service destroying a newly started VPN.
        private val control = ScheduledThreadPoolExecutor(1) { r -> Thread(r, "vpn-control").apply { isDaemon = true } }
        private val probeBusy = java.util.concurrent.atomic.AtomicBoolean(false)
        private val probes = Executors.newSingleThreadExecutor { r -> Thread(r, "vpn-health").apply { isDaemon = true } }
        private const val CHANNEL = "antibs_vpn"
        private const val NOTIF_ID = 1

        fun connect(ctx: Context) {
            val i = Intent(ctx, AntiBSVpnService::class.java).setAction(ACTION_CONNECT)
            if (Build.VERSION.SDK_INT >= 26) ctx.startForegroundService(i) else ctx.startService(i)
        }

        fun disconnect(ctx: Context) {
            ctx.startService(Intent(ctx, AntiBSVpnService::class.java).setAction(ACTION_DISCONNECT))
        }

        /** For debugging/tests: serialized selected entry. */
        @Suppress("unused")
        fun entryJson(e: ServerEntry): String = Json.encodeToString(e)

        @Suppress("unused")
        fun wgFromText(t: String): WgConfig? = WgConfig.parse(t)
    }
}
