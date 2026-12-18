package net.antibs.client.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import net.antibs.client.engine.ClientPresence

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun ClientPresenceSettings() {
    val context = LocalContext.current
    val client = remember(context) { ClientPresence.get(context) }
    val enabled by client.consent.collectAsState()
    val paired by client.paired.collectAsState()
    val scope = rememberCoroutineScope()
    var dialog by remember { mutableStateOf<String?>(null) }
    var input by remember { mutableStateOf("") }
    var error by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var counts by remember { mutableStateOf<ClientPresence.Counts?>(null) }

    fun enter(page: String) { input = ""; error = ""; counts = null; dialog = page }
    fun perform(block: suspend () -> Unit) {
        if (busy) return
        busy = true
        error = ""
        scope.launch {
            try { block() }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) { error = e.message ?: "Не удалось выполнить запрос." }
            finally { busy = false }
        }
    }
    fun toggle() {
        if (enabled) perform { client.revoke(); dialog = null }
        else enter("consent")
    }

    Row(Modifier.fillMaxWidth().combinedClickable(
        enabled = !busy, onClick = { toggle() }, onLongClick = { if (!paired) enter("pair") }
    ).padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text("Отправлять статус AntiBS2client")
            Text("Только состояние VPN. По умолчанию выключено.", style = MaterialTheme.typography.bodySmall)
        }
        Switch(checked = enabled, onCheckedChange = null)
    }
    if (paired) NavRow("Статистика AntiBS2client", subtitle = "Только для привязанного телефона") {
        enter("stats")
    }

    when (dialog) {
        "consent" -> AlertDialog(
            onDismissRequest = { if (!busy) enter("") },
            title = { Text("Отправлять статус VPN?") },
            text = { Column {
                Text("Когда VPN подключён, AntiBS2client раз в минуту отправляет статус на сервер AntiBS. Не передаются история трафика, выбранный сервер, HWID или номер телефона. Владелец видит только общие числа. Функцию можно выключить здесь. Для регистрации нужен вход в «Магазин».")
                if (error.isNotBlank()) Text(error, color = MaterialTheme.colorScheme.error)
            } },
            confirmButton = { TextButton(enabled = !busy, onClick = { perform { client.allow(); dialog = null } }) { Text("Разрешить") } },
            dismissButton = { TextButton(enabled = !busy, onClick = { enter("") }) { Text("Отмена") } },
        )
        "pair", "stats" -> {
            val pairing = dialog == "pair"
            AlertDialog(
                onDismissRequest = { if (!busy) enter("") },
                title = { Text(if (pairing) "Привязать телефон администратора" else "Статистика AntiBS2client") },
                text = { Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    val result = counts
                    if (result != null) {
                        Text("Онлайн: ${result.online}")
                        Text("Офлайн: ${result.offline}")
                        Text("В счётчик входят только установки, которые согласились отправлять статус и уже подключались.")
                    } else {
                        OutlinedTextField(
                            value = input,
                            onValueChange = { input = it.take(128) },
                            label = { Text(if (pairing) "Одноразовый код" else "Пароль") },
                            visualTransformation = PasswordVisualTransformation(),
                            singleLine = true,
                            enabled = !busy,
                        )
                    }
                    if (error.isNotBlank()) Text(error, color = MaterialTheme.colorScheme.error)
                } },
                confirmButton = { TextButton(enabled = !busy && (input.isNotEmpty() || counts != null), onClick = {
                    if (counts != null) enter("")
                    else {
                        val secret = input
                        input = ""
                        perform { if (pairing) { client.pair(secret); dialog = null } else counts = client.stats(secret) }
                    }
                }) { Text(if (counts != null) "Готово" else "Открыть") } },
                dismissButton = { TextButton(enabled = !busy, onClick = { enter("") }) { Text("Закрыть") } },
            )
        }
    }
}
