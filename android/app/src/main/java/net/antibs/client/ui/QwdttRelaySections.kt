package net.antibs.client.ui

import android.app.Activity
import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material.icons.Icons
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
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
import net.antibs.client.engine.QwdttHashCheck
import net.antibs.client.engine.QwdttOptions
import net.antibs.client.vk.MaxAccountStore
import net.antibs.client.vk.MaxAuthActivity
import net.antibs.client.vk.VkAccountStore
import net.antibs.client.vk.VkAccountTurn
import net.antibs.client.vk.VkAuthActivity
import net.antibs.client.vk.VkHash

/*
 * Ядра и протоколы → qWDTT (VK TURN). Everything that used to live on the separate «Деплой протоколов»
 * page (VK/MAX accounts, hash source/generation, default modes, VPS deploy) is rendered here, once.
 */

/** Bumped after VK/MAX login or logout so every block re-reads the encrypted stores. */
private val relayTick = mutableIntStateOf(0)

/** VK and MAX account rows (login / status / change / logout) for the qWDTT card. */
@Composable
internal fun QwdttAccountRows(vm: AppViewModel, st: AppState) {
    val ctx = LocalContext.current
    val tick = relayTick.intValue
    val vk = remember(tick) { VkAccountStore.get(ctx).snapshot() }
    val max = remember(tick) { MaxAccountStore.get(ctx).snapshot() }
    var dialog by remember { mutableStateOf<String?>(null) }
    val auth = QwdttOptions.normalizeAuth(st.qwdttAuth)
    val vkLogin = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { res ->
        relayTick.intValue++
        if (res.resultCode == Activity.RESULT_OK) vm.message("Аккаунт VK привязан")
    }
    val maxLogin = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { res ->
        relayTick.intValue++
        if (res.resultCode == Activity.RESULT_OK) vm.message("Вход в MAX выполнен")
    }
    fun openVk() = vkLogin.launch(Intent(ctx, VkAuthActivity::class.java))
    fun openMax() = maxLogin.launch(Intent(ctx, MaxAuthActivity::class.java))

    val service = QwdttOptions.serviceOf(auth)
    if (service == QwdttOptions.SERVICE_VK) {
        val vkNeeded = if (auth == QwdttOptions.AUTH_ACCOUNT) " · нужен для режима «VK аккаунт»" else ""
        if (vk?.bound == true) {
            val exp = if (vk.expired(System.currentTimeMillis())) " · срок токена истёк" else ""
            NavRow("Аккаунт VK", "id ${vk.userId}$exp", subtitle = "Привязан. Изменить или отвязать") { dialog = "vkedit" }
        } else {
            NavRow("Аккаунт VK", "Войти", subtitle = "Вход в VK в приложении: хеши звонков и режим «VK аккаунт»$vkNeeded") { openVk() }
        }
    } else {
        when {
            max.bound && max.ready -> NavRow("Аккаунт MAX", max.groupId.ifBlank { "вход выполнен" },
                subtitle = "Сессия и устройство сохранены · используется для TURN. Изменить или выйти") { dialog = "maxedit" }
            max.bound -> NavRow("Аккаунт MAX", "Войти снова",
                subtitle = if (max.expired) "MAX отклонил сессию — войдите заново" else "Нужен повторный вход: не сохранён __oneme_device_id") { openMax() }
            else -> NavRow("Аккаунт MAX", "Войти",
                subtitle = "Нужен для сервиса «MAX»: вход на web.max.ru по номеру и SMS-коду") { openMax() }
        }
    }

    when (dialog) {
        "vkedit" -> AlertDialog(
            onDismissRequest = { dialog = null },
            title = { Text("Аккаунт VK") },
            text = { Text("Можно войти заново или отвязать аккаунт. Сохранённые хеши звонков при отвязке удаляются с устройства.") },
            confirmButton = { TextButton(onClick = { dialog = null; openVk() }) { Text("Изменить") } },
            dismissButton = {
                Row {
                    TextButton(onClick = { dialog = "vkunlink" }) { Text("Отвязать") }
                    TextButton(onClick = { dialog = null }) { Text("Закрыть") }
                }
            },
        )
        "vkunlink" -> AlertDialog(
            onDismissRequest = { dialog = null },
            title = { Text("Отвязать аккаунт VK?") },
            text = { Text("Токен и сохранённые хеши будут удалены с устройства.") },
            confirmButton = {
                TextButton(onClick = { VkAccountStore.get(ctx).clear(); relayTick.intValue++; dialog = null; vm.message("Аккаунт VK отвязан") }) { Text("Отвязать") }
            },
            dismissButton = { TextButton(onClick = { dialog = null }) { Text("Отмена") } },
        )
        "maxedit" -> AlertDialog(
            onDismissRequest = { dialog = null },
            title = { Text("Аккаунт MAX") },
            text = {
                Text("Токен сессии MAX и __oneme_device_id хранятся зашифрованными только на этом устройстве." +
                    (if (max.groupId.isNotBlank()) "\nГруппа/чат: ${max.groupId}" else "\nГруппа не выбрана — звонок создаётся без неё."))
            },
            confirmButton = { TextButton(onClick = { dialog = null; openMax() }) { Text("Войти заново") } },
            dismissButton = {
                Row {
                    TextButton(onClick = {
                        MaxAccountStore.get(ctx).clear()
                        runCatching { android.webkit.CookieManager.getInstance().removeAllCookies(null) }
                        runCatching { android.webkit.WebStorage.getInstance().deleteAllData() }
                        relayTick.intValue++; dialog = null; vm.message("Выход из MAX выполнен")
                    }) { Text("Выйти") }
                    TextButton(onClick = { dialog = null }) { Text("Закрыть") }
                }
            },
        )
    }
}

private fun statusColor(s: QwdttHashCheck.Status): Color = when (s) {
    QwdttHashCheck.Status.OK -> Color(0xFF2E9E5B)
    QwdttHashCheck.Status.CAPTCHA, QwdttHashCheck.Status.LIMITED, QwdttHashCheck.Status.NETWORK -> Color(0xFFD08A1C)
    else -> Color(0xFFD64545)
}

/** «VK-хеши»: manual hashes, save, check (per hash), hash source for new profiles and generation. */
@Composable
internal fun QwdttHashesCard(vm: AppViewModel, st: AppState) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val tick = relayTick.intValue
    val vk = remember(tick) { VkAccountStore.get(ctx).snapshot() }
    val vkHashes = remember(tick) { VkAccountStore.get(ctx).hashes() }
    var hashes by remember(st.vkHashes) { mutableStateOf(st.vkHashes) }
    var withSubs by remember { mutableStateOf(false) }
    var checking by remember { mutableStateOf(false) }
    val results = remember { mutableStateListOf<QwdttHashCheck.Result>() }
    var checkNote by remember { mutableStateOf("") }
    var creating by remember { mutableStateOf(false) }
    var genNote by remember { mutableStateOf("") }
    var dialog by remember { mutableStateOf<String?>(null) }
    var generating by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("") }
    val auth = QwdttOptions.normalizeAuth(st.qwdttAuth)
    val subHashes = remember(st.servers) {
        st.servers.filter { it.subscriptionId != null }.mapNotNull { it.qwdtt?.hashes }.joinToString(",")
            .split(Regex("[,;\\s]+")).map { it.trim() }.filter { it.isNotEmpty() }.distinct()
    }

    fun runCheck() {
        val list = QwdttHashCheck.collect(hashes, if (withSubs) subHashes else emptyList())
        results.clear()
        checkNote = ""
        if (auth == QwdttOptions.AUTH_MAX) {
            checkNote = "Проверяем, что сессия MAX выдаёт TURN."
        } else if (list.isEmpty()) {
            checkNote = "Нет хешей для проверки"
            return
        } else if (auth == QwdttOptions.AUTH_TEAMS) {
            checkNote = "Проверка гостем VK Calls (без входа). В режиме «VK Teams» туннель хеши не использует — они нужны для «VK аккаунт» и старых профилей."
        } else {
            checkNote = "Проверка через привязанный аккаунт VK."
        }
        checking = true
        val dns = QwdttOptions.goDnsArg(st.qwdttDns, st.qwdttDnsCustom)
        scope.launch {
            withContext(Dispatchers.IO) {
                if (auth == QwdttOptions.AUTH_MAX) {
                    val r = QwdttHashCheck.checkMax(ctx)
                    withContext(Dispatchers.Main) { results += r; relayTick.intValue++ }
                } else {
                    QwdttHashCheck.run(ctx, list, auth, dns) { r -> scope.launch(Dispatchers.Main) { results += r } }
                }
            }
            checking = false
            val ok = results.count { it.status == QwdttHashCheck.Status.OK }
            vm.message(if (auth == QwdttOptions.AUTH_MAX) results.lastOrNull()?.let { "Проверка MAX: ${it.label}" } ?: "Проверка MAX завершена"
                else "Проверка хешей: рабочих $ok из ${results.size}")
        }
    }

    val isMax = QwdttOptions.serviceOf(auth) == QwdttOptions.SERVICE_MAX
    if (isMax) {
        SettingsCard("Проверка MAX") {
            Column(Modifier.padding(horizontal = 16.dp, vertical = 10.dp)) {
                Text("Сервис «MAX» сам создаёт звонок в MAX — VK-хеши не используются и не показываются.",
                    fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(8.dp))
                OutlinedButton(onClick = { runCheck() }, enabled = !checking) { Text(if (checking) "Проверка…" else "Проверить MAX") }
                if (checking) {
                    Spacer(Modifier.height(6.dp))
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                }
                results.forEach { r ->
                    Spacer(Modifier.height(6.dp))
                    Text(r.label, fontSize = 13.sp, color = statusColor(r.status))
                    if (r.reason.isNotBlank()) Text(r.reason, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (checkNote.isNotBlank()) {
                    Spacer(Modifier.height(6.dp))
                    Text(checkNote, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    } else {
        SettingsCard("VK-хеши qWDTT") {
            Column(Modifier.padding(horizontal = 16.dp, vertical = 10.dp)) {
                OutlinedTextField(hashes, { hashes = it }, label = { Text("VK-хеши, если их нет в подписке") }, modifier = Modifier.fillMaxWidth())
                Spacer(Modifier.height(8.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Button(onClick = { vm.setQwdtt(vkHashes = hashes) }) { Text("Сохранить хеши") }
                    Spacer(Modifier.width(8.dp))
                    OutlinedButton(onClick = { runCheck() }, enabled = !checking) { Text(if (checking) "Проверка…" else "Проверить хеши") }
                }
                when (auth) {
                    QwdttOptions.AUTH_ACCOUNT -> {
                        Spacer(Modifier.height(6.dp))
                        OutlinedButton(enabled = !creating, onClick = {
                            val token = VkAccountStore.get(ctx).token()
                            val acc = VkAccountStore.get(ctx).snapshot()
                            if (token.isNullOrBlank() || acc == null) { genNote = "Аккаунт VK не привязан — войдите в карточке qWDTT выше"; return@OutlinedButton }
                            if (acc.expired(System.currentTimeMillis())) { genNote = "Срок токена VK истёк — войдите в аккаунт VK заново"; return@OutlinedButton }
                            creating = true
                            genNote = ""
                            scope.launch {
                                val res = withContext(Dispatchers.IO) {
                                    runCatching {
                                        val h = VkAccountTurn.generateHash(token)
                                        runCatching { VkAccountStore.get(ctx).addHash(h) } // keeps call_id so «Удалить все» can finish it
                                        h.hash
                                    }
                                }
                                creating = false
                                res.onSuccess { h ->
                                    hashes = VkHash.appendToField(hashes, h)
                                    vm.setQwdtt(vkHashes = hashes)
                                    relayTick.intValue++
                                    genNote = "Звонок создан, хеш добавлен: ${h.take(8)}…"
                                }.onFailure { e -> genNote = VkHash.friendlyStartError(e.message) }
                            }
                        }) { Text(if (creating) "Создание…" else "Сгенерировать хеш") }
                    }
                    QwdttOptions.AUTH_MAX -> Unit
                    else -> {
                        Spacer(Modifier.height(6.dp))
                        Text("Режим «VK Teams»: хеши не нужны — клиент сам создаёт звонок. Сгенерировать хеш можно в режиме «VK аккаунт».",
                            fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                if (genNote.isNotBlank()) {
                    Spacer(Modifier.height(4.dp))
                    Text(genNote, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (subHashes.isNotEmpty()) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(withSubs, { withSubs = it })
                        Text("Проверить и хеши из подписок (${subHashes.size})", fontSize = 13.sp)
                    }
                }
                if (checkNote.isNotBlank()) {
                    Spacer(Modifier.height(6.dp))
                    Text(checkNote, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (checking) {
                    Spacer(Modifier.height(6.dp))
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                }
                results.forEach { r ->
                    Spacer(Modifier.height(6.dp))
                    Row {
                        Text(r.short, fontSize = 13.sp, modifier = Modifier.width(118.dp))
                        Column {
                            Text(r.label, fontSize = 13.sp, color = statusColor(r.status))
                            if (r.reason.isNotBlank()) Text(r.reason, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
                if (!checking && results.any { it.status == QwdttHashCheck.Status.DEAD || it.status == QwdttHashCheck.Status.INVALID }) {
                    TextButton(onClick = {
                        val bad = results.filter { it.status == QwdttHashCheck.Status.DEAD || it.status == QwdttHashCheck.Status.INVALID }.map { it.hash }.toSet()
                        hashes = QwdttHashCheck.collect(hashes).filterNot { it in bad }.joinToString(",")
                        vm.setQwdtt(vkHashes = hashes)
                        vm.message("Нерабочие хеши убраны из поля")
                    }) { Text("Убрать нерабочие из поля") }
                }
            }
            RowDivider()
            NavRow(
                "Хеши для новых профилей qWDTT / WDTT Plus",
                if (st.relayHashSource == "auto") "Авто" else "Вручную",
                dropdown = true,
                subtitle = if (st.relayHashSource == "auto") "Берутся из сгенерированных хешей аккаунта, если ссылка их не задаёт" else "Задаются вручную, если ссылка их не задаёт",
            ) { dialog = "hsrc" }
            if (st.relayHashSource == "auto") {
                NavRow("Генерация хешей", "Хешей: ${vkHashes.size}", subtitle = "Создать новые хеши звонков VK (не больше ${VkHash.MAX_COUNT}). Нужен аккаунт VK") { dialog = "hgen" }
                Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                    HintText("В режиме Авто повышенные риски бана аккаунта ВК, используйте на свой страх и риск.")
                }
            }
            Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                HintText("Токены VK и MAX хранятся в зашифрованном виде на устройстве и не попадают в копию настроек, журналы и экспорт. Учётные данные TURN при проверке не показываются.")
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

    when (dialog) {
        "hsrc" -> ChoiceDialog("Хеши для новых профилей", listOf("manual" to "Вручную", "auto" to "Авто"), st.relayHashSource, { vm.setRelayPrefs(hashSource = it); dialog = null }, { dialog = null })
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
                    if (vk?.bound != true) Text("Сначала войдите в аккаунт VK (карточка qWDTT выше).", fontSize = 12.sp)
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
                                    repeat(st.relayHashCount) { store.addHash(VkAccountTurn.generateHash(token)) }
                                    if (st.relayHashSource == "auto") {
                                        val raw = store.hashListRaw()
                                        withContext(Dispatchers.Main) { vm.setQwdtt(vkHashes = raw) }
                                    }
                                }.exceptionOrNull()
                            }
                            generating = false
                            relayTick.intValue++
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
                            list.forEach { h -> runCatching { if (h.callId.isNotBlank()) VkAccountTurn.forceFinish(token, h.callId) } }
                            VkAccountStore.get(ctx).replaceHashes(emptyList())
                        }
                        generating = false
                        relayTick.intValue++
                        dialog = null
                        vm.message("Хеши удалены")
                    }
                }) { Text("Удалить все") }
            },
        )
    }
}

/** Default link modes and official VPS deploy (formerly «Деплой протоколов»). */
@Composable
internal fun QwdttDeployCards(vm: AppViewModel, st: AppState) {
    val ctx = LocalContext.current
    var dialog by remember { mutableStateOf<String?>(null) }
    var deployKind by remember { mutableStateOf<DeployKind?>(null) }
    fun modeLabel(v: String) = when (v) {
        "raw" -> "RAW"
        "direct" -> "Direct"
        "tcp" -> "TCP"
        "auto" -> "Автоматически"
        else -> "WG"
    }
    SettingsCard("Режимы по умолчанию") {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 6.dp)) {
            HintText("Для новых и импортированных профилей, если ссылка режим не задаёт.")
        }
        NavRow("qWDTT", modeLabel(st.defaultQwdttMode), dropdown = true, subtitle = "По умолчанию WG. Клиент подключается как WireGuard-туннель.") { dialog = "qmode" }
        NavRow("WDTT на движке qWDTT", modeLabel(st.defaultWdttOnQwdttMode), dropdown = true, subtitle = "По умолчанию WG") { dialog = "wmode" }
    }
    SettingsCard("Деплой на VPS") {
        DeployKind.entries.forEach { kind ->
            NavRow(kind.title, subtitle = kind.subtitle) { deployKind = kind }
        }
        Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
            HintText("Официальные установщики скачиваются в момент деплоя и проверяются по SHA-256. Отмена обрывает SSH и не откатывает уже выполненные шаги. Пароли и ключи в журнал не пишутся.")
        }
    }
    when (dialog) {
        "qmode" -> ChoiceDialog("qWDTT", listOf("wg" to "WG", "raw" to "RAW", "direct" to "Direct"), st.defaultQwdttMode, { vm.setRelayPrefs(qwdttMode = it); dialog = null }, { dialog = null })
        "wmode" -> ChoiceDialog("WDTT на движке qWDTT", listOf("wg" to "WG", "raw" to "RAW", "direct" to "Direct"), st.defaultWdttOnQwdttMode, { vm.setRelayPrefs(wdttOnQwdttMode = it); dialog = null }, { dialog = null })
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
    var showPassword by remember { mutableStateOf(false) }
    var keyPem by remember { mutableStateOf("") }
    var sudo by remember { mutableStateOf("") }
    var showSudo by remember { mutableStateOf(false) }
    var peer by remember { mutableStateOf(DeployCatalog.Ports().peer.toString()) }
    var wg by remember { mutableStateOf(DeployCatalog.Ports().wg.toString()) }
    var local by remember { mutableStateOf(DeployCatalog.Ports().local.toString()) }
    var extra by remember { mutableStateOf(DeployCatalog.Ports().extra.toString()) }
    var web by remember { mutableStateOf(DeployCatalog.Ports().web.toString()) }
    var dns by remember { mutableStateOf("1.1.1.1,1.0.0.1") }
    var adminId by remember { mutableStateOf("") }
    var panelMode by remember { mutableStateOf("combined") }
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
                OutlinedTextField(
                    password, { password = it },
                    label = { Text("Пароль SSH") },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    visualTransformation = if (showPassword) VisualTransformation.None else PasswordVisualTransformation(),
                    trailingIcon = {
                        IconButton(onClick = { showPassword = !showPassword }) {
                            Icon(if (showPassword) Icons.Filled.VisibilityOff else Icons.Filled.Visibility, contentDescription = null)
                        }
                    },
                )
                OutlinedButton(onClick = { keyPicker.launch("*/*") }) { Text(if (keyPem.isBlank()) "Ключ SSH (файл)" else "Ключ выбран") }
                OutlinedTextField(
                    keyPem, { keyPem = it },
                    label = { Text("Ключ SSH (или вставьте)") },
                    modifier = Modifier.fillMaxWidth().heightIn(max = 120.dp),
                    maxLines = 5,
                )
                OutlinedTextField(
                    sudo, { sudo = it },
                    label = { Text("Пароль sudo (если нужен)") },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    visualTransformation = if (showSudo) VisualTransformation.None else PasswordVisualTransformation(),
                    trailingIcon = {
                        IconButton(onClick = { showSudo = !showSudo }) {
                            Icon(if (showSudo) Icons.Filled.VisibilityOff else Icons.Filled.Visibility, contentDescription = null)
                        }
                    },
                )
                OutlinedTextField(peer, { peer = it }, label = { Text("Порт peer") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                if (kind != DeployKind.WdttPanel) {
                    OutlinedTextField(wg, { wg = it }, label = { Text("Порт WG") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                }
                if (kind == DeployKind.Qwdtt || kind == DeployKind.WdttPlus) {
                    OutlinedTextField(local, { local = it }, label = { Text("Локальный порт") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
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
                if (log.isNotBlank() || running) {
                    Spacer(Modifier.height(8.dp))
                    Text("Терминал", fontSize = 12.sp, fontWeight = FontWeight.Medium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .heightIn(min = 80.dp, max = 200.dp)
                            .background(Color(0xFF1A1A2E), RoundedCornerShape(8.dp))
                            .padding(8.dp)
                    ) {
                        val scroll = rememberScrollState()
                        LaunchedEffect(log) { scroll.animateScrollTo(scroll.maxValue) }
                        Text(
                            log.ifBlank { "Ожидание вывода..." },
                            fontSize = 10.sp,
                            fontFamily = FontFamily.Monospace,
                            color = Color(0xFF00FF88),
                            modifier = Modifier.verticalScroll(scroll),
                        )
                    }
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
