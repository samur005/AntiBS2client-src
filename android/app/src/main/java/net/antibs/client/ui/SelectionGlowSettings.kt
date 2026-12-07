package net.antibs.client.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import net.antibs.client.data.SelectionGlowStyle

/** «Выделение списков» — L-line of the Home server-list canvas and of menu cards: style, speed, colour, on/off toggles. */
@Composable
internal fun SelectionGlowPage(vm: AppViewModel, onBack: () -> Unit) {
    val st by vm.state.collectAsState()
    val p = st.adv.selectionGlow
    fun set(f: (SelectionGlowStyle) -> SelectionGlowStyle) {
        vm.setAdv { it.copy(selectionGlow = f(it.selectionGlow)) }
    }
    val accent = Accent.current
    SettingsScaffold("Выделение списков", onBack) {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 24.dp)) {
            HintText("Светящаяся линия в цвет акцента вдоль левого и нижнего края списка серверов (карточка подписки в свёрнутом виде, вся раскрытая группа — в раскрытом) и карточек меню. Выбранный сервер отмечается только лёгкой подсветкой фона. «Классическая рамка» возвращает прежний вид.")
            SettingsCard("Где показывать") {
                SwitchRow("L-линия у списка серверов", p.serversLine, subtitle = "Вокруг группы подписки на главном экране") { v -> set { it.copy(serversLine = v) } }
                SwitchRow("L-линия в меню", p.menusLine, subtitle = "Карточки настроек, магазина и инструментов — спокойная линия без бегущего блика") { v -> set { it.copy(menusLine = v) } }
            }
            SettingsCard("Просмотр") {
                SelectionGlowPreview(p)
            }
            SettingsCard("Стиль") {
                Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    SelectionGlowStyle.styleOptions.chunked(2).forEach { row ->
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            row.forEach { (id, label) ->
                                val on = SelectionGlowStyle.normalizeStyle(p.style) == id
                                FilterChip(selected = on, onClick = { set { it.copy(style = id) } }, label = { Text(label, maxLines = 1, fontSize = 13.sp, modifier = Modifier.fillMaxWidth(), textAlign = androidx.compose.ui.text.style.TextAlign.Center) }, modifier = Modifier.weight(1f))
                            }
                        }
                    }
                }
                HintText("«Бегущий блик» — яркий блик бежит по линии сверху вниз и вдоль низа (по умолчанию). «Пульсация» — мягкое дыхание свечения. «Без анимации» — статичная линия. Анимация не проигрывается, если в системе включено «Убрать анимацию» или приложение в фоне.")
            }
            val animated = SelectionGlowLogic.isAnimatedStyle(p)
            SettingsCard("Скорость") {
                Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        SelectionGlowStyle.speedOptions.forEach { (id, label) ->
                            val on = SelectionGlowStyle.normalizeSpeed(p.speed) == id
                            FilterChip(selected = on, enabled = animated, onClick = { set { it.copy(speed = id) } }, label = { Text(label, maxLines = 1) }, modifier = Modifier.weight(1f))
                        }
                    }
                }
            }
            SettingsCard("Цвет") {
                SwatchRow(
                    selected = SelectionGlowStyle.normalizeColor(p.color).let { if (it == "accent") "auto" else it },
                    extras = listOf(SelectionGlowStyle.COLOR_AUTO to accent),
                    onPick = { v -> set { it.copy(color = v) } },
                )
                Text(
                    SelectionGlowLogic.colorLabel(p.color),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 13.sp,
                    modifier = Modifier.padding(start = 20.dp, end = 20.dp, bottom = 10.dp),
                )
            }
        }
    }
}

private val previewSub = net.antibs.client.data.Subscription(
    id = "preview", url = "https://example.com/sub", title = "🇪🇺 Основная подписка",
    upload = 3L shl 30, download = 9L shl 30, total = 150L shl 30, expireEpoch = 1_798_000_000,
)

/** Preview: the server-list canvas (expanded subscription group, second server selected) + a menu card. */
@Composable
internal fun SelectionGlowPreview(p: SelectionGlowStyle) {
    val ok = Color(0xFF22C55E)
    Column(Modifier.padding(horizontal = 12.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        androidx.compose.runtime.CompositionLocalProvider(LocalSelectionGlow provides p) {
            Text("Список серверов", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp)
            ServerListCanvas {
                SubCard(previewSub, realServers = 3, refreshing = false, pinging = false, nowSec = 1_762_732_800, expanded = true,
                    onToggle = {}, onRefresh = {}, onPing = {}, onDelete = {}, onCopy = {})
                ServerCanvasDivider()
                ServerRow(flag = "🇩🇪", title = "Франкфурт", subtitle = "", badge = "VLESS Reality", ping = "41 мс", pingColor = ok, selected = false, compact = false, onClick = {})
                ServerCanvasDivider()
                ServerRow(flag = "🇫🇮", title = "Финляндия", subtitle = "", badge = "VLESS Reality", ping = "92 мс", pingColor = ok, selected = true, compact = false, onClick = {})
            }
            Text("Меню", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp)
            SettingsCard {
                NavRow("Тема оформления", "Тёмная", dropdown = true) {}
                RowDivider()
                NavRow("Стиль оформления", "Классический", dropdown = true) {}
            }
        }
    }
}
