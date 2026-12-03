package net.antibs.client.ui

import android.app.Activity
import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import net.antibs.client.deploy.DeployCatalog
import net.antibs.client.deploy.DeployKind
import net.antibs.client.deploy.DeployRequest
import net.antibs.client.deploy.DeployRunner
import net.antibs.client.deploy.HostKeyUntrustedException
import net.antibs.client.deploy.SshAuth
import net.antibs.client.engine.AppState
import net.antibs.client.vk.MaxAccountStore
import net.antibs.client.vk.MaxAuthActivity
import net.antibs.client.vk.VkAccountStore
import net.antibs.client.vk.VkAccountTurn
import net.antibs.client.vk.VkAuthActivity
import net.antibs.client.vk.VkHash

@Composable
internal fun DeployProtocolsPage(vm: AppViewModel, st: AppState, onBack: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var tick by remember { mutableIntStateOf(0) }
    val vk = remember(tick) { VkAccountStore.get(ctx).snapshot() }
    val max = remember(tick) { MaxAccountStore.get(ctx).snapshot() }
    val vkHashes = remember(tick) { VkAccountStore.get(ctx).hashes() }
    var dialog by remember { mutableStateOf<String?>(null) }
    var deployKind by remember { mutableStateOf<DeployKind?>(null) }
    var pendingUnlink by remember { mutableStateOf(false) }
    var generating by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("") }

    val vkLogin = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { res ->
        tick++
        if (res.resultCode == Activity.RESULT_OK) vm.message("Аккаунт VK привязан")
    }
    val maxLogin = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { res ->
        tick++
        if (res.resultCode == Activity.RESULT_OK) vm.message("Аккаунт MAX привязан")
    }

    fun modeLabel(v: String) = when (v) {
        "raw" -> "RAW"
        "direct" -> "Direct"
        "tcp" -> "TCP"
        "auto" -> "Автоматически"
        else -> "WG"
    }

    SettingsScaffold("Деплой протоколов", onBack) {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 24.dp)) {
            SettingsCard("Управление серверами") {
                DeployKind.entries.forEach { kind ->
                    NavRow(kind.title, subtitle = kind.subtitle) { deployKind = kind }
                }
                Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                    HintText("Официальные установщики скачиваются в момент деплоя и проверяются по SHA-256. Отмена обрывает SSH и не откатывает уже выполненные шаги. Пароли и ключи в журнал не пишутся.")
                }
            }
            SettingsCard("Режимы по умолчанию") {
                Column(Modifier.padding(horizontal = 16.dp, vertical = 6.dp)) {
                    HintText("Для новых и импортированных профилей, если ссылка режим не задаёт.")
                }
                NavRow("qWDTT", modeLabel(st.defaultQwdttMode), dropdown = true, subtitle = "По умолчанию WG. Клиент подключается как WireGuard-туннель.") { dialog = "qmode" }
                NavRow("WDTT на движке qWDTT", modeLabel(st.defaultWdttOnQwdttMode), dropdown = true, subtitle = "По умолчанию WG") { dialog = "wmode" }
                NavRow("CSQTT транспорт TURN", st.defaultCsqttTurn.uppercase(), dropdown = true, subtitle = "По умолчанию UDP. Клиент CSQTT в приложении пока не подключается.") { dialog = "cturn" }
                NavRow("CSQTT SRTP", if (st.defaultCsqttSrtp == "auto") "Автоматически" else st.defaultCsqttSrtp.uppercase(), dropdown = true, subtitle = "По умолчанию автоматически") { dialog = "csrtp" }
                NavRow("MRTT транспорт TURN", st.defaultMrttTurn.uppercase(), dropdown = true, subtitle = "По умолчанию UDP. Клиент MRTT в приложении пока не подключается.") { dialog = "mturn" }
            }
            SettingsCard("Привязка аккаунтов и хеши") {
                if (vk?.bound == true) {
                    val exp = if (vk.expired(System.currentTimeMillis())) " · срок токена истёк" else ""
                    NavRow("Аккаунт VK привязан", "id ${vk.userId}$exp", subtitle = "Изменить или отвязать") { dialog = "vkedit" }
                } else {
                    NavRow("Привязать VK", subtitle = "Вход в свой аккаунт для qWDTT (vk-turn)") {
                        vkLogin.launch(Intent(ctx, VkAuthActivity::class.java))
                    }
                }
                if (max.bound) {
                    NavRow("Аккаунт MAX привязан", max.groupId.ifBlank { "токен сохранён" }, subtitle = "Изменить или отвязать") { dialog = "maxedit" }
                } else {
                    NavRow("Привязать MAX", subtitle = "Вход на web.max.ru, токен хранится только на устройстве") {
                        maxLogin.launch(Intent(ctx, MaxAuthActivity::class.java))
                    }
                }
                NavRow(
                    "Хеши для новых профилей qWDTT / CSQTT / MRTT / WDTT Plus",
                    if (st.relayHashSource == "auto") "Авто" else "Вручную",
                    dropdown = true,
                    subtitle = if (st.relayHashSource == "auto") "Берутся из сгенерированных хешей аккаунта, если ссылка их не задаёт" else "Задаются вручную, если ссылка их не задаёт",
                ) { dialog = "hsrc" }
                if (st.relayHashSource == "auto") {
                    NavRow("Генерация хешей", "Хешей: ${vkHashes.size}", subtitle = "Создать новые хеши звонков VK (не больше ${VkHash.MAX_COUNT})") { dialog = "hgen" }
                    Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                        HintText("В режиме Авто повышенные риски бана аккаунта ВК, используйте на свой страх и риск.")
                    }
                }
                Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                    HintText("Токены VK и MAX хранятся в зашифрованном виде на устройстве и не попадают в копию настроек, журналы и экспорт. Для qWDTT при привязанном VK используется вход с аккаунта вместо анонимного.")
                    if (status.isNotBlank()) {
                        Spacer(Modifier.height(6.dp))
                        Text(status, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    if (generating) {
                        Spacer(Modifier.height(8.dp))
                        LinearProgressIndicator(Modifier.fillMaxWidth())
                    }
                }
            }
        }
    }

    when (dialog) {
        "qmode" -> ChoiceDialog("qWDTT", listOf("wg" to "WG", "raw" to "RAW", "direct" to "Direct"), st.defaultQwdttMode, { vm.setRelayPrefs(qwdttMode = it); dialog = null }, { dialog = null })
        "wmode" -> ChoiceDialog("WDTT на движке qWDTT", listOf("wg" to "WG", "raw" to "RAW", "direct" to "Direct"), st.defaultWdttOnQwdttMode, { vm.setRelayPrefs(wdttOnQwdttMode = it); dialog = null }, { dialog = null })
        "cturn" -> ChoiceDialog("CSQTT транспорт TURN", listOf("udp" to "UDP", "tcp" to "TCP"), st.defaultCsqttTurn, { vm.setRelayPrefs(csqttTurn = it); dialog = null }, { dialog = null })
        "csrtp" -> ChoiceDialog("CSQTT SRTP", listOf("auto" to "Автоматически", "on" to "Вкл", "off" to "Выкл"), st.defaultCsqttSrtp, { vm.setRelayPrefs(csqttSrtp = it); dialog = null }, { dialog = null })
        "mturn" -> ChoiceDialog("MRTT транспорт TURN", listOf("udp" to "UDP", "tcp" to "TCP"), st.defaultMrttTurn, { vm.setRelayPrefs(mrttTurn = it); dialog = null }, { dialog = null })
        "hsrc" -> ChoiceDialog("Хеши для новых профилей", listOf("manual" to "Вручную", "auto" to "Авто"), st.relayHashSource, { vm.setRelayPrefs(hashSource = it); dialog = null }, { dialog = null })
        "vkedit" -> AlertDialog(
            onDismissRequest = { dialog = null },
            title = { Text("Аккаунт VK") },
            text = { Text("Можно войти заново или отвязать аккаунт. Сохранённые хеши звонков при отвязке удаляются с устройства.") },
            confirmButton = {
                TextButton(onClick = { dialog = null; vkLogin.launch(Intent(ctx, VkAuthActivity::class.java)) }) { Text("Изменить") }
            },
            dismissButton = {
                Row {
                    TextButton(onClick = { pendingUnlink = true; dialog = null }) { Text("Отвязать") }
                    TextButton(onClick = { dialog = null }) { Text("Закрыть") }
                }
            },
        )
        "maxedit" -> AlertDialog(
            onDismissRequest = { dialog = null },
            title = { Text("Аккаунт MAX") },
            text = { Text("Токен MAX хранится только на этом устройстве.") },
            confirmButton = {
                TextButton(onClick = { dialog = null; maxLogin.launch(Intent(ctx, MaxAuthActivity::class.java)) }) { Text("Изменить") }
            },
            dismissButton = {
                Row {
                    TextButton(onClick = { MaxAccountStore.get(ctx).clear(); tick++; dialog = null; vm.message("Аккаунт MAX отвязан") }) { Text("Отвязать") }
                    TextButton(onClick = { dialog = null }) { Text("Закрыть") }
                }
            },
        )
        "hgen" -> AlertDialog(
            onDismissRequest = { if (!generating) dialog = null },
            title = { Text("Генерация хешей") },
            text = {
                Column {
                    Text("Сейчас сохранено: ${vkHashes.size}. Будет создано ещё ${st.relayHashCount}.")
                    Spacer(Modifier.height(8.dp))
                    Text("Количество новых хешей: ${st.relayHashCount}", fontSize = 13.sp)
                    Row {
                        listOf(1, 2, 3, 5).forEach { n ->
                            TextButton(onClick = { vm.setRelayPrefs(hashCount = n) }) { Text("$n") }
                        }
                    }
                    HintText("В режиме Авто повышенные риски бана аккаунта ВК, используйте на свой страх и риск.")
                }
            },
            confirmButton = {
                TextButton(
                    enabled = !generating && vk?.bound == true,
                    onClick = {
                        val token = VkAccountStore.get(ctx).token()
                        if (token.isNullOrBlank()) { vm.message("Сначала привяжите аккаунт VK"); return@TextButton }
                        generating = true
                        scope.launch {
                            val err = withContext(Dispatchers.IO) {
                                runCatching {
                                    val store = VkAccountStore.get(ctx)
                                    repeat(st.relayHashCount) {
                                        store.addHash(VkAccountTurn.generateHash(token))
                                    }
                                    if (st.relayHashSource == "auto") {
                                        val raw = store.hashListRaw()
                                        withContext(Dispatchers.Main) { vm.setQwdtt(vkHashes = raw) }
                                    }
                                }.exceptionOrNull()
                            }
                            generating = false
                            tick++
                            if (err != null) {
                                status = VkAccountTurn.scrub(err.message.orEmpty()).ifBlank { "Не удалось создать хеш" }
                            } else {
                                status = "Хеши обновлены"
                                dialog = null
                            }
                        }
                    },
                ) { Text("Создать") }
            },
            dismissButton = {
                TextButton(enabled = !generating, onClick = {
                    val token = VkAccountStore.get(ctx).token()
                    val list = VkAccountStore.get(ctx).hashes()
                    if (token.isNullOrBlank() || list.isEmpty()) { dialog = null; return@TextButton }
                    generating = true
                    scope.launch {
                        withContext(Dispatchers.IO) {
                            list.forEach { h ->
                                runCatching { if (h.callId.isNotBlank()) VkAccountTurn.forceFinish(token, h.callId) }
                            }
                            VkAccountStore.get(ctx).replaceHashes(emptyList())
                        }
                        generating = false
                        tick++
                        dialog = null
                        vm.message("Хеши удалены")
                    }
                }) { Text("Удалить все") }
            },
        )
    }

    if (pendingUnlink) {
        AlertDialog(
            onDismissRequest = { pendingUnlink = false },
            title = { Text("Отвязать аккаунт VK?") },
            text = { Text("Токен и сохранённые хеши будут удалены с устройства.") },
            confirmButton = {
                TextButton(onClick = {
                    VkAccountStore.get(ctx).clear()
                    pendingUnlink = false
                    tick++
                    vm.message("Аккаунт VK отвязан")
                }) { Text("Отвязать") }
            },
            dismissButton = { TextButton(onClick = { pendingUnlink = false }) { Text("Отмена") } },
        )
    }

    val kind = deployKind
    if (kind != null) {
        DeployDialog(
            kind = kind,
            onDismiss = { deployKind = null },
            onMessage = { vm.message(it) },
            onCopyLink = { link ->
                val clip = ctx.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                clip.setPrimaryClip(android.content.ClipData.newPlainText("link", link))
                vm.message("Ссылка скопирована")
            },
        )
    }
}

@Composable
private fun DeployDialog(
    kind: DeployKind,
    onDismiss: () -> Unit,
    onMessage: (String) -> Unit,
    onCopyLink: (String) -> Unit,
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var host by remember { mutableStateOf("") }
    var port by remember { mutableStateOf("22") }
    var user by remember { mutableStateOf("root") }
    var password by remember { mutableStateOf("") }
    var keyPem by remember { mutableStateOf("") }
    var sudo by remember { mutableStateOf("") }
    var peer by remember { mutableStateOf(DeployCatalog.Ports().peer.toString()) }
    var wg by remember { mutableStateOf(DeployCatalog.Ports().wg.toString()) }
    var local by remember { mutableStateOf(DeployCatalog.Ports().local.toString()) }
    var extra by remember { mutableStateOf(DeployCatalog.Ports().extra.toString()) }
    var web by remember { mutableStateOf(DeployCatalog.Ports().web.toString()) }
    var dns by remember { mutableStateOf("1.1.1.1,1.0.0.1") }
    var adminId by remember { mutableStateOf("") }
    var panelMode by remember { mutableStateOf("combined") }
    var ftMethod by remember { mutableStateOf("docker") }
    var ftBackend by remember { mutableStateOf("new") }
    var running by remember { mutableStateOf(false) }
    var percent by remember { mutableIntStateOf(0) }
    var step by remember { mutableStateOf("") }
    var log by remember { mutableStateOf("") }
    var resultLink by remember { mutableStateOf("") }
    var fingerprint by remember { mutableStateOf<String?>(null) }
    var runner by remember { mutableStateOf<DeployRunner?>(null) }
    val art = DeployCatalog.artifact(kind)

    val keyPicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        ctx.contentResolver.openInputStream(uri)?.use { keyPem = it.readBytes().toString(Charsets.UTF_8) }
    }

    fun start(trust: String? = null) {
        running = true
        resultLink = ""
        log = ""
        fingerprint = null
        val req = DeployRequest(
            kind = kind,
            auth = SshAuth(host.trim(), port.toIntOrNull() ?: 22, user.trim(), password.ifBlank { null }, keyPem.ifBlank { null }),
            sudoPassword = sudo.ifBlank { null },
            ports = DeployCatalog.Ports(
                peer = peer.toIntOrNull() ?: 56000,
                wg = wg.toIntOrNull() ?: 56001,
                local = local.toIntOrNull() ?: 56003,
                extra = extra.toIntOrNull() ?: 56002,
                ssh = port.toIntOrNull() ?: 22,
                web = web.toIntOrNull() ?: 8080,
            ),
            dns = dns,
            adminId = adminId,
            panelMode = panelMode,
            ftMethod = ftMethod,
            ftBackend = ftBackend,
            trustFingerprint = trust,
        )
        val r = DeployRunner(ctx, onLog = { line -> log = (log + line + "\n").takeLast(6000) }, onStep = { p, s -> percent = p; step = s })
        runner = r
        scope.launch {
            val outcome = try {
                withContext(Dispatchers.IO) { r.run(req) }
            } catch (e: HostKeyUntrustedException) {
                fingerprint = e.fingerprintSha256
                running = false
                return@launch
            } catch (e: Exception) {
                running = false
                onMessage(e.message ?: "Ошибка деплоя")
                return@launch
            }
            running = false
            log = (log + outcome.log).takeLast(8000)
            if (outcome.ok) {
                resultLink = outcome.link
                onMessage(outcome.message)
                step = outcome.message
                percent = 100
            } else {
                onMessage(outcome.message.ifBlank { "Деплой не выполнен" })
            }
        }
    }

    AlertDialog(
        onDismissRequest = { if (!running) onDismiss() },
        title = { Text("Деплой ${kind.title}") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(kind.subtitle, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (art.licenseNote.isNotBlank()) {
                    Spacer(Modifier.height(6.dp))
                    HintText(art.licenseNote)
                }
                if (art.unpinnedFollowUp.isNotBlank()) {
                    Spacer(Modifier.height(6.dp))
                    HintText(art.unpinnedFollowUp)
                }
                OutlinedTextField(host, { host = it }, label = { Text("Хост") }, modifier = Modifier.fillMaxWidth().padding(top = 6.dp), singleLine = true)
                OutlinedTextField(port, { port = it }, label = { Text("Порт SSH") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                OutlinedTextField(user, { user = it }, label = { Text("Пользователь") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                OutlinedTextField(password, { password = it }, label = { Text("Пароль SSH") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                OutlinedButton(onClick = { keyPicker.launch("*/*") }) { Text(if (keyPem.isBlank()) "Ключ SSH (файл)" else "Ключ выбран") }
                OutlinedTextField(sudo, { sudo = it }, label = { Text("Пароль sudo (если нужен)") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                OutlinedTextField(peer, { peer = it }, label = { Text("Порт peer") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                if (kind != DeployKind.WdttPanel) {
                    OutlinedTextField(wg, { wg = it }, label = { Text("Порт WG") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                }
                if (kind == DeployKind.Qwdtt || kind == DeployKind.WdttPlus) {
                    OutlinedTextField(local, { local = it }, label = { Text("Локальный порт") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                }
                if (kind == DeployKind.Mrtt) {
                    OutlinedTextField(web, { web = it }, label = { Text("Веб-порт") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                }
                if (kind == DeployKind.Qwdtt) {
                    OutlinedTextField(dns, { dns = it }, label = { Text("DNS") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                    OutlinedTextField(adminId, { adminId = it }, label = { Text("Admin ID (необязательно)") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                }
                if (kind == DeployKind.WdttPanel) {
                    NavRow("Режим", when (panelMode) { "panel" -> "Только панель"; "node" -> "Только нода"; else -> "Панель и нода" }, dropdown = true) {
                        panelMode = when (panelMode) { "combined" -> "panel"; "panel" -> "node"; else -> "combined" }
                    }
                }
                if (kind == DeployKind.FreeTurn) {
                    NavRow("Метод", ftMethod, dropdown = true) { ftMethod = if (ftMethod == "docker") "systemd" else "docker" }
                    NavRow("Backend", ftBackend, dropdown = true) { ftBackend = if (ftBackend == "new") "external" else "new" }
                }
                if (running || percent > 0) {
                    Spacer(Modifier.height(8.dp))
                    LinearProgressIndicator(progress = (percent / 100f).coerceIn(0f, 1f), modifier = Modifier.fillMaxWidth())
                    Text(step, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (fingerprint != null) {
                    Spacer(Modifier.height(8.dp))
                    HintText("Неизвестный ключ хоста:\n$fingerprint\nПроверьте отпечаток и подтвердите, если это ваш сервер.")
                }
                if (resultLink.isNotBlank()) {
                    Spacer(Modifier.height(8.dp))
                    Text("Ссылка получена. Она скопирована не будет, пока вы не нажмёте «Копировать».")
                    TextButton(onClick = { onCopyLink(resultLink) }) { Text("Копировать ссылку") }
                }
                if (log.isNotBlank()) {
                    Spacer(Modifier.height(8.dp))
                    Text(log.takeLast(1500), fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        },
        confirmButton = {
            when {
                fingerprint != null -> TextButton(onClick = { start(fingerprint) }) { Text("Доверять и продолжить") }
                running -> TextButton(onClick = { runner?.disconnect(); onMessage("Деплой отменён") }) { Text("Отменить") }
                else -> TextButton(onClick = { start() }, enabled = host.isNotBlank() && user.isNotBlank()) { Text("Установить") }
            }
        },
        dismissButton = { TextButton(onClick = { if (running) runner?.disconnect(); onDismiss() }) { Text("Закрыть") } },
    )
}
